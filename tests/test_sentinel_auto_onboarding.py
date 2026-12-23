"""Tests for HA Sentinel auto-onboarding in repo-template scaffolding and fleet sync."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import yaml

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from fleet_sync.manifest import auto_register_missing_ha_repos  # noqa: E402
from scaffold_lib import append_repo_to_fleet_manifest, scaffold_repository  # noqa: E402


def test_scaffold_ha_integration_wires_sentinel_and_hacs(tmp_path: Path) -> None:
    """HA integration scaffold must emit hacs.json, discovery helper, and init hook."""
    payload = {
        "owner": "FaserF",
        "repo": "ha-example-device",
        "type": "ha-integration",
        "title": "Example Device",
        "tagline": "Test integration",
        "frontend_enabled": False,
        "categories": ["media_player"],
        "connectivity": ["network"],
        "integration_type": "device",
        "iot_class": "local_push",
    }
    written = scaffold_repository(tmp_path, payload, overwrite=True)

    comp_dir = tmp_path / "custom_components" / "example_device"
    assert (comp_dir / "ha_sentinel_discovery.py").is_file()
    assert "custom_components/example_device/ha_sentinel_discovery.py" in written

    init_text = (comp_dir / "__init__.py").read_text(encoding="utf-8")
    assert "async_register_with_ha_sentinel" in init_text
    assert "async_create_background_task" in init_text

    manifest = json.loads((comp_dir / "manifest.json").read_text(encoding="utf-8"))
    assert "ha_sentinel" in manifest["after_dependencies"]
    assert manifest["categories"] == ["media_player"]
    assert manifest["connectivity"] == ["network"]
    assert manifest["integration_type"] == "device"
    assert manifest["iot_class"] == "local_push"

    hacs = json.loads((tmp_path / "hacs.json").read_text(encoding="utf-8"))
    assert hacs["name"] == "Example Device"
    assert hacs["render_readme"] is True
    assert hacs["homeassistant"] == "2026.12.0"


def test_append_repo_to_fleet_manifest_sorted_and_idempotent(tmp_path: Path) -> None:
    """Appending to fleet.yml inserts alphabetically under ha-integration and is idempotent."""
    fleet_path = tmp_path / "fleet.yml"
    fleet_path.write_text(
        "version: 1\nowner: FaserF\nrepos:\n"
        "  - name: ha-alpha\n    type: ha-integration\n    eco: ha\n    language: Python\n"
        "  - name: ha-gamma\n    type: ha-integration\n    eco: ha\n    language: Python\n"
        "  - name: other-app\n    type: docker\n    eco: infra\n    language: Python\n",
        encoding="utf-8",
    )

    assert append_repo_to_fleet_manifest(fleet_path, "FaserF/ha-beta") is True
    assert append_repo_to_fleet_manifest(fleet_path, "ha-beta") is False

    parsed = yaml.safe_load(fleet_path.read_text(encoding="utf-8"))
    names = [r["name"] for r in parsed["repos"]]
    assert names == ["ha-alpha", "ha-beta", "ha-gamma", "other-app"]


def test_auto_register_missing_ha_repos_detects_manifests(tmp_path: Path) -> None:
    """Only missing repos with custom_components/*/manifest.json are registered."""
    fleet_path = tmp_path / "fleet.yml"
    fleet_path.write_text(
        "version: 1\nowner: FaserF\nrepos:\n"
        "  - name: ha-existing\n    type: ha-integration\n    eco: ha\n    language: Python\n",
        encoding="utf-8",
    )

    def fake_gh(cmd: list[str]) -> tuple[int, str, str]:
        url = cmd[-1]
        if url == "repos/FaserF/ha-new/contents/custom_components":
            return 0, json.dumps([{"type": "dir", "name": "new_comp"}]), ""
        if (
            url
            == "repos/FaserF/ha-new/contents/custom_components/new_comp/manifest.json"
        ):
            return 0, "{}", ""
        if url == "repos/FaserF/not-ha/contents/custom_components":
            return 1, "", "404"
        return 1, "", "unexpected"

    detected = auto_register_missing_ha_repos(
        ["FaserF/ha-new", "FaserF/not-ha"],
        manifest_path=fleet_path,
        gh_runner=fake_gh,
        apply=True,
    )
    assert detected == ["FaserF/ha-new"]

    parsed = yaml.safe_load(fleet_path.read_text(encoding="utf-8"))
    names = [r["name"] for r in parsed["repos"]]
    assert names == ["ha-existing", "ha-new"]
