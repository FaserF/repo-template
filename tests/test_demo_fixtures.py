"""Tests for shared canonical demo-data.json fixture loader."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

_PKG_SRC = (
    Path(__file__).resolve().parents[1] / "packages" / "faserf-ha-templates" / "src"
)
if str(_PKG_SRC) not in sys.path:
    sys.path.insert(0, str(_PKG_SRC))

from faserf_ha_templates.demo_fixtures import (  # noqa: E402
    apply_demo_scenario,
    build_mock_hass_states,
    load_demo_fixture,
)


def test_load_demo_fixture_and_scenario(tmp_path: Path) -> None:
    fixtures_dir = tmp_path / "tests" / "fixtures"
    fixtures_dir.mkdir(parents=True)
    fixture_file = fixtures_dir / "demo-data.json"
    fixture_file.write_text(
        json.dumps(
            {
                "schema_version": 1,
                "domain": "demo_domain",
                "states": {
                    "sensor.demo_load": {
                        "entity_id": "sensor.demo_load",
                        "state": "25",
                        "attributes": {"unit_of_measurement": "%"},
                    }
                },
                "scenarios": {
                    "alert": {
                        "label": "High Load",
                        "states": {"sensor.demo_load": {"state": "95"}},
                    }
                },
            }
        ),
        encoding="utf-8",
    )

    loaded = load_demo_fixture(tmp_path)
    assert loaded["domain"] == "demo_domain"
    states = build_mock_hass_states(loaded)
    assert states["sensor.demo_load"]["state"] == "25"

    alert_data = load_demo_fixture(tmp_path, scenario="alert")
    assert alert_data["states"]["sensor.demo_load"]["state"] == "95"
    assert (
        alert_data["states"]["sensor.demo_load"]["attributes"]["unit_of_measurement"]
        == "%"
    )

    with pytest.raises(KeyError):
        apply_demo_scenario(loaded, "nonexistent")


def test_seed_demo_fixture_if_missing_non_destructive(tmp_path: Path) -> None:
    repo_root = Path(__file__).resolve().parents[1]
    if str(repo_root) not in sys.path:
        sys.path.insert(0, str(repo_root))
    from scripts.fleet_sync.models import SyncChangeSet
    from scripts.fleet_sync.repo_files import seed_demo_fixture_if_missing

    manifest_dir = tmp_path / "custom_components" / "demo_int"
    manifest_dir.mkdir(parents=True)
    (manifest_dir / "manifest.json").write_text(
        json.dumps({"domain": "demo_int", "name": "Demo Integration"}),
        encoding="utf-8",
    )

    changes = SyncChangeSet(repo_full_name="FaserF/ha-demo", repo_type="ha-integration")
    seed_demo_fixture_if_missing(tmp_path, "ha-integration", changes, repo_root)

    dst = tmp_path / "tests" / "fixtures" / "demo-data.json"
    assert dst.is_file()
    seeded = json.loads(dst.read_text(encoding="utf-8"))
    assert seeded["domain"] == "demo_int"
    assert seeded["integration_name"] == "Demo Integration"
    assert seeded["panel"]["element"] == "demo-int-panel"
    assert any(c.name == "tests/fixtures/demo-data.json" for c in changes.configs)

    # Non-destructive: custom edits must not be overwritten
    dst.write_text('{"custom": true}\n', encoding="utf-8")
    changes2 = SyncChangeSet(
        repo_full_name="FaserF/ha-demo", repo_type="ha-integration"
    )
    seed_demo_fixture_if_missing(tmp_path, "ha-integration", changes2, repo_root)
    assert json.loads(dst.read_text(encoding="utf-8")) == {"custom": True}
    assert not changes2.configs
