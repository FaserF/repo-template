"""Tests for unified lockstep-on-change monorepo release scoping."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT / "scripts") not in sys.path:
    sys.path.insert(0, str(ROOT / "scripts"))

from monorepo_release_scope import detect_changed_scopes, stamp_changed_scopes  # noqa: E402


def test_detect_changed_scopes_isolates_touched_packages() -> None:
    scopes = detect_changed_scopes(
        [
            "packages/faserf-agy-suite/scripts/swarm_pane.py",
            "packages/faserf-ha-templates/src/foo.py",
            "docs/README.md",
        ]
    )
    assert scopes["agy_suite"] is True
    assert scopes["ha_templates"] is True
    assert scopes["addon_sdk"] is False
    assert scopes["ai_core"] is False
    assert scopes["update_core"] is False
    assert scopes["ctl"] is False
    assert scopes["jellyfin_common"] is False
    assert scopes["desktop_packages"] is False
    assert scopes["frontend_packages"] is False
    assert scopes["android_packages"] is False
    assert scopes["go_packages"] is False


def test_stamp_changed_scopes_updates_only_changed_and_preserves_unchanged(tmp_path: Path) -> None:
    plugin_json = tmp_path / "packages/faserf-agy-suite/plugin.json"
    plugin_json.parent.mkdir(parents=True)
    plugin_json.write_text(json.dumps({"name": "faserf-agy-suite", "version": "1.4.2"}), encoding="utf-8")

    cfg_py = tmp_path / "packages/faserf-agy-suite/scripts/config_store.py"
    cfg_py.parent.mkdir(parents=True)
    cfg_py.write_text('DEFAULT = {"version": "1.4.2"}\n', encoding="utf-8")

    ha_toml = tmp_path / "packages/faserf-ha-templates/pyproject.toml"
    ha_toml.parent.mkdir(parents=True)
    ha_toml.write_text('[project]\nname = "faserf-ha-templates"\nversion = "9.2.1"\n', encoding="utf-8")

    scopes = detect_changed_scopes(["packages/faserf-agy-suite/plugin.json"])
    res = stamp_changed_scopes(tmp_path, "v11.5.0", scopes)

    assert res["version"] == "11.5.0"
    assert json.loads(plugin_json.read_text(encoding="utf-8"))["version"] == "11.5.0"
    assert '"version": "11.5.0"' in cfg_py.read_text(encoding="utf-8")
    assert 'version = "9.2.1"' in ha_toml.read_text(encoding="utf-8")
    assert "ha_templates" in res["skipped_scopes"]


def test_stamp_changed_scopes_rejects_bad_semver(tmp_path: Path) -> None:
    with pytest.raises(ValueError):
        stamp_changed_scopes(tmp_path, "not-a-version", {"agy_suite": True})
