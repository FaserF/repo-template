# SPDX-License-Identifier: MIT
"""HA-integration-style SearchPluginRegistry discovering `facets: [search_provider]` plugins."""

from __future__ import annotations

import logging
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

log = logging.getLogger("faserf.search.registry")


@dataclass
class SearchPluginExtension:
    plugin_slug: str
    display_name: str
    enabled_by_default: bool = True
    priority: int = 50
    scopes: list[str] = field(default_factory=list)
    commands: list[dict[str, Any]] = field(default_factory=list)
    deep_search_targets: list[dict[str, Any]] = field(default_factory=list)
    synonyms: dict[str, list[str]] = field(default_factory=dict)
    supports_instant_answers: bool = False
    query_action: str | None = None
    kind: str = "plugin"

    def to_status_dict(self, enabled: bool) -> dict[str, Any]:
        return {
            "plugin_slug": self.plugin_slug,
            "display_name": self.display_name,
            "enabled": enabled,
            "priority": self.priority,
            "scopes": list(self.scopes),
            "commands": list(self.commands),
            "deep_search_targets": list(self.deep_search_targets),
            "supports_instant_answers": self.supports_instant_answers,
            "query_action": self.query_action,
            "kind": self.kind,
        }


def _parse_yaml(path: Path) -> dict[str, Any] | None:
    try:
        import yaml  # type: ignore[import-untyped]
    except ImportError:
        return None
    try:
        raw = yaml.safe_load(path.read_text(encoding="utf-8"))
        return raw if isinstance(raw, dict) else None
    except (OSError, ValueError) as exc:
        log.debug("Failed to parse plugin manifest %s: %s", path, exc)
        return None


class SearchPluginRegistry:
    """Thread-safe in-memory registry for Universal Search plugin extensions."""

    def __init__(self, disabled_slugs: set[str] | None = None) -> None:
        self._extensions: dict[str, SearchPluginExtension] = {}
        self._enabled: dict[str, bool] = {
            str(s).strip().lower(): False for s in (disabled_slugs or set()) if str(s).strip()
        }

    def register(self, ext: SearchPluginExtension) -> None:
        slug = ext.plugin_slug.strip().lower()
        if not slug:
            raise ValueError("plugin_slug must not be empty")
        ext.plugin_slug = slug
        self._extensions[slug] = ext
        if slug not in self._enabled:
            self._enabled[slug] = ext.enabled_by_default

    def unregister(self, plugin_slug: str) -> bool:
        return self._extensions.pop(plugin_slug.strip().lower(), None) is not None

    def set_enabled(self, plugin_slug: str, enabled: bool) -> None:
        self._enabled[plugin_slug.strip().lower()] = bool(enabled)

    def is_enabled(self, plugin_slug: str) -> bool:
        slug = plugin_slug.strip().lower()
        if slug in self._enabled:
            return self._enabled[slug]
        ext = self._extensions.get(slug)
        return ext.enabled_by_default if ext is not None else False

    def disabled_slugs(self) -> list[str]:
        return sorted(slug for slug, on in self._enabled.items() if not on)

    def active_providers(self) -> list[SearchPluginExtension]:
        return sorted(
            (ext for slug, ext in self._extensions.items() if self.is_enabled(slug)),
            key=lambda e: (-e.priority, e.plugin_slug),
        )

    def list_extensions(self) -> list[dict[str, Any]]:
        return [
            ext.to_status_dict(self.is_enabled(slug))
            for slug, ext in sorted(self._extensions.items(), key=lambda kv: (-kv[1].priority, kv[0]))
        ]

    def merged_synonyms(self) -> dict[str, list[str]]:
        out: dict[str, set[str]] = {}
        for ext in self.active_providers():
            for key, vals in ext.synonyms.items():
                k = str(key).strip().lower()
                if not k:
                    continue
                bucket = out.setdefault(k, set())
                for v in vals:
                    cv = str(v).strip().lower()
                    if cv:
                        bucket.add(cv)
        return {k: sorted(v) for k, v in out.items()}

    def discover_from_plugins_dir(self, plugins_dir: Path, *, exclude_slugs: set[str] | None = None) -> int:
        """Scan `plugins_dir/*/config.yaml` and register manifests declaring `facets: [search_provider]`."""
        if not plugins_dir.is_dir():
            return 0
        excluded = {s.lower() for s in (exclude_slugs or {"universal-search"})}
        discovered = 0
        for child in sorted(plugins_dir.iterdir()):
            cfg_path = child / "config.yaml"
            if not child.is_dir() or not cfg_path.is_file():
                continue
            data = _parse_yaml(cfg_path)
            if not data:
                continue
            slug = str(data.get("slug") or child.name).strip().lower()
            if not slug or slug in excluded:
                continue
            facets = data.get("facets") or []
            caps = data.get("capabilities") or []
            if "search_provider" not in facets and "search_provider" not in caps and not isinstance(data.get("search"), dict):
                continue
            spec = data.get("search") if isinstance(data.get("search"), dict) else {}
            scopes = [str(s) for s in (spec.get("scopes") or []) if str(s).strip()]
            commands = [c for c in (spec.get("commands") or []) if isinstance(c, dict)]
            targets = [t for t in (spec.get("deep_search_targets") or []) if isinstance(t, dict)]
            synonyms_raw = spec.get("synonyms") if isinstance(spec.get("synonyms"), dict) else {}
            synonyms = {str(k): [str(v) for v in vs] for k, vs in synonyms_raw.items() if isinstance(vs, list)}
            self.register(
                SearchPluginExtension(
                    plugin_slug=slug,
                    display_name=str(spec.get("display_name") or data.get("name") or slug),
                    enabled_by_default=bool(spec.get("enabled_by_default", data.get("default_enabled", True))),
                    priority=int(spec.get("priority", 50)),
                    scopes=scopes,
                    commands=commands,
                    deep_search_targets=targets,
                    synonyms=synonyms,
                    supports_instant_answers=bool(spec.get("supports_instant_answers", False)),
                    query_action=str(spec["query_action"]) if spec.get("query_action") else None,
                    kind=str(data.get("kind") or "plugin"),
                )
            )
            discovered += 1
        return discovered

    def serialize_state(self) -> dict[str, Any]:
        active = self.active_providers()
        return {
            "active_count": len(active),
            "active_slugs": [e.plugin_slug for e in active],
            "disabled_slugs": self.disabled_slugs(),
            "extensions": self.list_extensions(),
            "synonyms": self.merged_synonyms(),
        }
