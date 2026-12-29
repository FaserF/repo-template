"""Unit tests for PluginHubService."""

from __future__ import annotations

import json
from pathlib import Path

from faserf_hub_core import PluginHubService


def _seed_plugins_dir(tmp_path: Path) -> tuple[Path, Path]:
    plugins_dir = tmp_path / "plugins"
    plugins_dir.mkdir()
    repo = {
        "name": "Test Catalog",
        "plugins": [
            {
                "slug": "core-shell",
                "name": "Core Shell",
                "version": "2.0.0",
                "channel": "stable",
                "category": "system",
                "builtin": True,
                "core_protected": True,
                "default_enabled": True,
            },
            {
                "slug": "media-hub",
                "name": "Media Hub",
                "version": "1.2.0",
                "latest_version": "1.3.0",
                "channel": "stable",
                "category": "media",
                "builtin": True,
                "default_enabled": True,
                "settings_placement": {"targetGroup": "connections", "order": 120},
                "schema": {"quality": "list(low|high)", "autoplay": "bool"},
                "options": {"quality": "high", "autoplay": False},
            },
            {
                "slug": "labs-extra",
                "name": "Labs Extra",
                "version": "0.4.0",
                "channel": "edge",
                "category": "labs",
                "builtin": False,
                "default_enabled": False,
            },
        ],
    }
    (plugins_dir / "repository.json").write_text(json.dumps(repo), encoding="utf-8")
    (plugins_dir / "changelog-cache.json").write_text(
        json.dumps({"media-hub": "Added gapless playback"}),
        encoding="utf-8",
    )
    return plugins_dir, tmp_path / "state.json"


def test_catalog_toggle_install_uninstall_and_persistence(tmp_path: Path) -> None:
    plugins_dir, state_file = _seed_plugins_dir(tmp_path)
    svc = PluginHubService(plugins_dir=plugins_dir, state_file=state_file)

    assert len(svc.list_plugins()) == 3
    assert [p["slug"] for p in svc.get_catalog(channel="edge")] == ["labs-extra"]
    assert [p["slug"] for p in svc.get_catalog(category="media")] == ["media-hub"]

    # core_protected cannot be disabled or uninstalled
    assert svc.toggle_plugin("core-shell", False)["ok"] is False
    assert svc.uninstall_plugin("core-shell", soft=False)["ok"] is False

    # normal toggle + install + soft/hard uninstall
    assert svc.toggle_plugin("media-hub", False)["ok"] is True
    assert svc.install_plugin("labs-extra", source_url="https://example.invalid/labs")["ok"] is True
    assert svc.uninstall_plugin("labs-extra", soft=True)["soft"] is True

    reloaded = PluginHubService(plugins_dir=plugins_dir, state_file=state_file)
    by_slug = {p["slug"]: p for p in reloaded.list_plugins()}
    assert by_slug["media-hub"]["enabled"] is False
    assert by_slug["media-hub"]["changelog"] == "Added gapless playback"
    assert by_slug["labs-extra"]["soft_uninstalled"] is True

    assert reloaded.uninstall_plugin("labs-extra", soft=False)["ok"] is True
    by_slug2 = {p["slug"]: p for p in reloaded.list_plugins()}
    assert by_slug2["labs-extra"]["installed"] is False


def test_settings_secrets_redaction_and_repos(tmp_path: Path) -> None:
    plugins_dir, state_file = _seed_plugins_dir(tmp_path)
    svc = PluginHubService(plugins_dir=plugins_dir, state_file=state_file)

    res = svc.update_settings("media-hub", {"autoplay": True}, secrets={"api_token": "dummy-secret"})
    assert res["ok"] is True
    assert res["options"] == {"quality": "high", "autoplay": True}
    assert res["configured_secrets"] == ["api_token"]
    assert "dummy-secret" not in json.dumps(svc.get_settings("media-hub"))

    assert svc.add_repo("ftp://invalid.example/repo")["ok"] is False
    assert svc.add_repo("https://example.invalid/plugins")["ok"] is True
    assert svc.add_repo("https://example.invalid/plugins")["ok"] is True
    assert svc.list_repos() == ["https://example.invalid/plugins"]
    assert svc.remove_repo("https://example.invalid/plugins")["removed"] is True
    assert svc.list_repos() == []


def test_system_handlers_and_fleet_sync_snapshot(tmp_path: Path) -> None:
    plugins_dir, state_file = _seed_plugins_dir(tmp_path)
    svc = PluginHubService(plugins_dir=plugins_dir, state_file=state_file)

    assert svc.execute_action("themes", "apply")["error"] == "no_handler"

    def _theme_handler(action: str, payload: dict, state: dict) -> dict:
        next_state = {**state, "active": payload.get("theme", "dark"), "last_action": action}
        return {"ok": True, "state": next_state}

    svc.register_system_handler("themes", _theme_handler)
    act = svc.execute_action("themes", "apply", {"theme": "oled"})
    assert act["ok"] is True
    assert svc.get_system_state("themes") == {"active": "oled", "last_action": "apply"}

    snap = svc.sync_snapshot()
    future_ts = snap["updated_at"] + 5000
    merged = svc.sync_snapshot(
        {
            "updated_at": future_ts,
            "enabled": {"core-shell": False, "media-hub": False},
            "options": {"media-hub": {"autoplay": True}},
            "repos": ["https://example.invalid/fleet-repo"],
        }
    )
    assert merged["enabled"]["media-hub"] is False
    assert merged["enabled"].get("core-shell", True) is True
    assert merged["options"]["media-hub"]["autoplay"] is True
    assert "https://example.invalid/fleet-repo" in merged["repos"]


def test_storage_backend_and_secret_vault_zero_plaintext(tmp_path: Path) -> None:
    plugins_dir, _ = _seed_plugins_dir(tmp_path)
    store: dict[str, dict] = {}

    class _MemStorage:
        def load_state(self) -> dict | None:
            return json.loads(json.dumps(store["state"])) if "state" in store else None

        def save_state(self, state: dict) -> None:
            store["state"] = json.loads(json.dumps(state))

    class _TagVault:
        def encrypt(self, plain: str) -> str:
            return plain[::-1] + "::v1"

        def decrypt(self, cipher: str) -> str:
            assert cipher.endswith("::v1")
            return cipher[: -len("::v1")][::-1]

    storage = _MemStorage()
    vault = _TagVault()
    svc = PluginHubService(plugins_dir=plugins_dir, storage_backend=storage, secret_vault=vault)

    res = svc.update_settings("media-hub", {"autoplay": True}, secrets={"api_key": "top-secret-token"})
    assert res["ok"] is True
    assert res["configured_secrets"] == ["api_key"]
    assert "top-secret-token" not in json.dumps(svc.get_settings("media-hub"))
    assert "top-secret-token" not in json.dumps(store["state"])
    assert store["state"]["secrets"]["media-hub"]["api_key"].startswith("enc:")
    assert svc.get_secret("media-hub", "api_key") == "top-secret-token"

    # Reload from storage backend and verify decryption still works
    reloaded = PluginHubService(plugins_dir=plugins_dir, storage_backend=storage, secret_vault=vault)
    assert reloaded.get_secret("media-hub", "api_key") == "top-secret-token"
    assert reloaded.get_secret("media-hub", "missing") is None

    # Legacy plaintext secret in storage gets auto-encrypted on init
    store["state"]["secrets"]["media-hub"]["legacy_key"] = "legacy-plain"
    migrated = PluginHubService(plugins_dir=plugins_dir, storage_backend=storage, secret_vault=vault)
    assert "legacy-plain" not in json.dumps(store["state"])
    assert store["state"]["secrets"]["media-hub"]["legacy_key"].startswith("enc:")
    assert migrated.get_secret("media-hub", "legacy_key") == "legacy-plain"
