"""Unified plugin catalog, state persistence, settings, repos, and sync service."""

from __future__ import annotations

import json
import logging
import os
import tempfile
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any, Protocol
from urllib.parse import urlparse

_LOGGER = logging.getLogger("faserf_hub_core.plugin_hub")
_ENC_PREFIX = "enc:"

SystemActionHandler = Callable[[str, dict[str, Any], dict[str, Any]], dict[str, Any]]


class PluginHubStorageBackend(Protocol):
    """Optional persistent backend protocol (e.g. SQLite/MariaDB)."""

    def load_state(self) -> dict[str, Any] | None: ...

    def save_state(self, state: dict[str, Any]) -> None: ...


class PluginHubSecretVault(Protocol):
    """Optional symmetric encryption vault protocol for plugin secrets."""

    def encrypt(self, plain: str) -> str: ...

    def decrypt(self, cipher: str) -> str: ...


def _default_state() -> dict[str, Any]:
    return {
        "installed": {},
        "enabled": {},
        "soft_uninstalled": [],
        "options": {},
        "secrets": {},
        "repos": [],
        "system_state": {},
        "updated_at": 0,
    }


def _atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(payload, indent=2, sort_keys=True) + "\n"
    fd, tmp_name = tempfile.mkstemp(prefix=".plugin_hub_", suffix=".tmp", dir=str(path.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(text)
        os.replace(tmp_name, path)
    except Exception:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)
        raise


def _read_json_file(path: Path | None) -> dict[str, Any]:
    if path is None or not path.is_file():
        return {}
    raw = json.loads(path.read_text(encoding="utf-8"))
    return raw if isinstance(raw, dict) else {}


def _is_valid_repo_url(url: str) -> bool:
    parsed = urlparse(url.strip())
    return parsed.scheme in {"https", "http"} and bool(parsed.netloc)


class PluginHubService:
    """Manages plugin catalog loading, persistent state, settings, repos, and fleet sync."""

    def __init__(
        self,
        plugins_dir: Path | str | None = None,
        state_file: Path | str | None = None,
        changelog_cache_file: Path | str | None = None,
        system_handlers: dict[str, SystemActionHandler] | None = None,
        storage_backend: PluginHubStorageBackend | None = None,
        secret_vault: PluginHubSecretVault | None = None,
    ) -> None:
        self._plugins_dir = Path(plugins_dir) if plugins_dir is not None else None
        self._state_file = Path(state_file) if state_file is not None else None
        self._storage_backend = storage_backend
        self._secret_vault = secret_vault
        self._warned_no_vault = False
        self._changelog_cache_file = (
            Path(changelog_cache_file)
            if changelog_cache_file is not None
            else (self._plugins_dir / "changelog-cache.json" if self._plugins_dir else None)
        )
        self._system_handlers: dict[str, SystemActionHandler] = dict(system_handlers or {})
        self._state: dict[str, Any] = self._load_state()
        if self._secret_vault is not None:
            self._encrypt_legacy_secrets()
        self._catalog: list[dict[str, Any]] = []
        self._changelogs: dict[str, Any] = {}
        self.reload_catalog()

    def _encrypt_legacy_secrets(self) -> None:
        if self._secret_vault is None:
            return
        changed = False
        secrets_map = self._state.get("secrets")
        if not isinstance(secrets_map, dict):
            return
        for slug, bucket in list(secrets_map.items()):
            if not isinstance(bucket, dict):
                continue
            for key, val in list(bucket.items()):
                if isinstance(val, str) and val and not val.startswith(_ENC_PREFIX):
                    bucket[key] = f"{_ENC_PREFIX}{self._secret_vault.encrypt(val)}"
                    changed = True
            secrets_map[slug] = bucket
        if changed:
            self._save_state()

    def _load_state(self) -> dict[str, Any]:
        base = _default_state()
        if self._storage_backend is not None:
            loaded = self._storage_backend.load_state()
            if not isinstance(loaded, dict):
                return base
        elif self._state_file is None or not self._state_file.is_file():
            return base
        else:
            loaded = _read_json_file(self._state_file)
        for key, default in base.items():
            if key in loaded and type(loaded[key]) is type(default):
                base[key] = loaded[key]
        return base

    def _save_state(self) -> None:
        self._state["updated_at"] = int(time.time() * 1000)
        if self._storage_backend is not None:
            self._storage_backend.save_state(self._state)
        elif self._state_file is not None:
            _atomic_write_json(self._state_file, self._state)

    def reload_catalog(self) -> list[dict[str, Any]]:
        repo_file = self._plugins_dir / "repository.json" if self._plugins_dir else None
        repo_data = _read_json_file(repo_file)
        raw_plugins = repo_data.get("plugins", [])
        self._catalog = [dict(p) for p in raw_plugins if isinstance(p, dict) and p.get("slug")]
        self._changelogs = _read_json_file(self._changelog_cache_file)
        return list(self._catalog)

    def _find_catalog_entry(self, slug: str) -> dict[str, Any] | None:
        clean = slug.strip().lower()
        for entry in self._catalog:
            if str(entry.get("slug", "")).strip().lower() == clean:
                return entry
        return None

    def _is_core_protected(self, slug: str) -> bool:
        entry = self._find_catalog_entry(slug)
        if not entry:
            return False
        return bool(entry.get("core_protected") is True or entry.get("removable") is False)

    def _merged_plugin(self, slug: str, entry: dict[str, Any] | None) -> dict[str, Any]:
        installed_map = self._state["installed"]
        enabled_map = self._state["enabled"]
        soft_set = set(self._state["soft_uninstalled"])
        base = dict(entry or {"slug": slug, "name": slug, "version": "0.0.0"})
        is_builtin = bool(base.get("builtin", False))
        installed_meta = installed_map.get(slug)
        is_soft_uninstalled = slug in soft_set
        is_installed = (installed_meta is not None or is_builtin) and not is_soft_uninstalled
        default_enabled = bool(base.get("default_enabled", True))
        enabled = bool(enabled_map.get(slug, default_enabled)) if is_installed else False
        if self._is_core_protected(slug):
            is_installed = True
            enabled = True
        version = str(
            (installed_meta or {}).get("version") or base.get("version") or "0.0.0"
        )
        changelog = self._changelogs.get(slug)
        return {
            **base,
            "slug": slug,
            "version": version,
            "latest_version": str(base.get("latest_version") or base.get("version") or version),
            "installed": is_installed,
            "enabled": enabled,
            "soft_uninstalled": is_soft_uninstalled,
            "core_protected": self._is_core_protected(slug),
            "health": "ok" if is_installed and enabled else ("disabled" if is_installed else "not_installed"),
            "settings_placement": base.get("settings_placement"),
            "schema": dict(base.get("schema") or {}),
            "options": dict(self._state["options"].get(slug) or base.get("options") or {}),
            "changelog": changelog,
        }

    def list_plugins(self) -> list[dict[str, Any]]:
        seen: set[str] = set()
        items: list[dict[str, Any]] = []
        for entry in self._catalog:
            slug = str(entry.get("slug", "")).strip().lower()
            if not slug or slug in seen:
                continue
            seen.add(slug)
            items.append(self._merged_plugin(slug, entry))
        for slug in sorted(self._state["installed"]):
            if slug not in seen:
                items.append(self._merged_plugin(slug, None))
        return items

    def get_catalog(
        self,
        channel: str | None = None,
        category: str | None = None,
    ) -> list[dict[str, Any]]:
        ch = channel.strip().lower() if channel else None
        cat = category.strip().lower() if category else None
        results: list[dict[str, Any]] = []
        for entry in self._catalog:
            if ch and str(entry.get("channel") or "stable").strip().lower() != ch:
                continue
            if cat and str(entry.get("category") or "").strip().lower() != cat:
                continue
            slug = str(entry.get("slug", "")).strip().lower()
            results.append(self._merged_plugin(slug, entry))
        return results

    def toggle_plugin(self, slug: str, enabled: bool) -> dict[str, Any]:
        clean = slug.strip().lower()
        if not clean:
            return {"ok": False, "error": "empty slug"}
        if not enabled and self._is_core_protected(clean):
            return {"ok": False, "slug": clean, "enabled": True, "error": "core_protected"}
        self._state["enabled"][clean] = bool(enabled)
        if enabled and clean in self._state["soft_uninstalled"]:
            self._state["soft_uninstalled"] = [s for s in self._state["soft_uninstalled"] if s != clean]
        self._save_state()
        return {"ok": True, "slug": clean, "enabled": bool(enabled)}

    def install_plugin(self, slug: str, source_url: str | None = None) -> dict[str, Any]:
        clean = slug.strip().lower()
        if not clean:
            return {"ok": False, "error": "empty slug"}
        entry = self._find_catalog_entry(clean)
        version = str((entry or {}).get("version") or "1.0.0")
        self._state["installed"][clean] = {
            "version": version,
            "source_url": source_url or (entry or {}).get("url"),
            "installed_at": int(time.time() * 1000),
        }
        self._state["enabled"][clean] = True
        if clean in self._state["soft_uninstalled"]:
            self._state["soft_uninstalled"] = [s for s in self._state["soft_uninstalled"] if s != clean]
        self._save_state()
        return {"ok": True, "slug": clean, "version": version, "installed": True, "enabled": True}

    def uninstall_plugin(self, slug: str, soft: bool = True) -> dict[str, Any]:
        clean = slug.strip().lower()
        if not clean:
            return {"ok": False, "error": "empty slug"}
        if self._is_core_protected(clean):
            return {"ok": False, "slug": clean, "error": "core_protected"}
        self._state["enabled"][clean] = False
        if soft:
            if clean not in self._state["soft_uninstalled"]:
                self._state["soft_uninstalled"].append(clean)
        else:
            self._state["installed"].pop(clean, None)
            self._state["soft_uninstalled"] = [s for s in self._state["soft_uninstalled"] if s != clean]
        self._save_state()
        return {"ok": True, "slug": clean, "soft": soft, "installed": False, "enabled": False}

    def get_settings(self, slug: str) -> dict[str, Any]:
        clean = slug.strip().lower()
        entry = self._find_catalog_entry(clean)
        schema = dict((entry or {}).get("schema") or {})
        defaults = dict((entry or {}).get("options") or {})
        stored = dict(self._state["options"].get(clean) or {})
        merged_options = {**defaults, **stored}
        configured_secrets = sorted(dict(self._state["secrets"].get(clean) or {}).keys())
        return {
            "slug": clean,
            "settings_placement": (entry or {}).get("settings_placement"),
            "schema": schema,
            "options": merged_options,
            "configured_secrets": configured_secrets,
        }

    def get_secret(self, slug: str, key: str) -> str | None:
        """Return a decrypted plugin secret for internal server-side use only."""
        clean = slug.strip().lower()
        bucket = self._state["secrets"].get(clean)
        if not isinstance(bucket, dict):
            return None
        raw = bucket.get(key)
        if not isinstance(raw, str) or not raw:
            return None
        if raw.startswith(_ENC_PREFIX):
            if self._secret_vault is None:
                _LOGGER.warning("Cannot decrypt secret %s.%s without a configured secret_vault", clean, key)
                return None
            try:
                return self._secret_vault.decrypt(raw[len(_ENC_PREFIX) :])
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("Failed to decrypt secret %s.%s: %s", clean, key, exc)
                return None
        return raw

    def update_settings(
        self,
        slug: str,
        options: dict[str, Any],
        secrets: dict[str, str] | None = None,
    ) -> dict[str, Any]:
        clean = slug.strip().lower()
        if not clean:
            return {"ok": False, "error": "empty slug"}
        current = dict(self._state["options"].get(clean) or {})
        current.update(options)
        self._state["options"][clean] = current
        if secrets:
            cur_secrets = dict(self._state["secrets"].get(clean) or {})
            for key, val in secrets.items():
                if val is None or val == "":
                    cur_secrets.pop(key, None)
                else:
                    plain = str(val)
                    if self._secret_vault is not None:
                        cur_secrets[key] = f"{_ENC_PREFIX}{self._secret_vault.encrypt(plain)}"
                    else:
                        if not self._warned_no_vault:
                            _LOGGER.warning(
                                "PluginHubService running without secret_vault; storing secret unencrypted for standalone mode"
                            )
                            self._warned_no_vault = True
                        cur_secrets[key] = plain
            self._state["secrets"][clean] = cur_secrets
        self._save_state()
        return {"ok": True, **self.get_settings(clean)}

    def add_repo(self, url: str) -> dict[str, Any]:
        clean = url.strip()
        if not _is_valid_repo_url(clean):
            return {"ok": False, "error": "invalid repository url"}
        if clean not in self._state["repos"]:
            self._state["repos"].append(clean)
            self._save_state()
        return {"ok": True, "url": clean, "repos": list(self._state["repos"])}

    def remove_repo(self, url: str) -> dict[str, Any]:
        clean = url.strip()
        existed = clean in self._state["repos"]
        if existed:
            self._state["repos"] = [r for r in self._state["repos"] if r != clean]
            self._save_state()
        return {"ok": True, "removed": existed, "repos": list(self._state["repos"])}

    def list_repos(self) -> list[str]:
        return list(self._state["repos"])

    def register_system_handler(self, slug: str, handler: SystemActionHandler) -> None:
        self._system_handlers[slug.strip().lower()] = handler

    def get_system_state(self, slug: str) -> dict[str, Any]:
        clean = slug.strip().lower()
        return dict(self._state["system_state"].get(clean) or {})

    def execute_action(
        self,
        slug: str,
        action: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        clean = slug.strip().lower()
        handler = self._system_handlers.get(clean)
        if handler is None:
            return {"ok": False, "slug": clean, "action": action, "error": "no_handler"}
        cur_state = self.get_system_state(clean)
        result = handler(action, dict(payload or {}), cur_state)
        if isinstance(result.get("state"), dict):
            self._state["system_state"][clean] = dict(result["state"])
            self._save_state()
        return {"ok": bool(result.get("ok", True)), "slug": clean, "action": action, **result}

    def sync_snapshot(self, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        if payload is not None:
            incoming_ts = int(payload.get("updated_at") or 0)
            local_ts = int(self._state.get("updated_at") or 0)
            if incoming_ts >= local_ts:
                for slug, enabled in (payload.get("enabled") or {}).items():
                    clean = str(slug).strip().lower()
                    if not enabled and self._is_core_protected(clean):
                        continue
                    self._state["enabled"][clean] = bool(enabled)
                for slug, meta in (payload.get("installed") or {}).items():
                    if isinstance(meta, dict):
                        self._state["installed"][str(slug).strip().lower()] = dict(meta)
                for slug, opts in (payload.get("options") or {}).items():
                    if isinstance(opts, dict):
                        clean = str(slug).strip().lower()
                        merged = dict(self._state["options"].get(clean) or {})
                        merged.update(opts)
                        self._state["options"][clean] = merged
                for repo in payload.get("repos") or []:
                    if isinstance(repo, str) and _is_valid_repo_url(repo) and repo not in self._state["repos"]:
                        self._state["repos"].append(repo)
                self._save_state()
        return {
            "updated_at": int(self._state.get("updated_at") or 0),
            "installed": dict(self._state["installed"]),
            "enabled": dict(self._state["enabled"]),
            "soft_uninstalled": list(self._state["soft_uninstalled"]),
            "options": dict(self._state["options"]),
            "repos": list(self._state["repos"]),
        }
