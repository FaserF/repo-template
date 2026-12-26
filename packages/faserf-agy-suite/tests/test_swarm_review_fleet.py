"""Unit tests for HA integration static checks & multi-repo Fleet Wave review ledger."""

from __future__ import annotations

import json
from pathlib import Path

from swarm_review_fleet import (
    init_ledger,
    load_ledger,
    parse_fleet_manifest,
    plan_fleet_review,
    render_ledger_markdown,
    update_ledger_entry,
)
from swarm_review_ha_checks import has_ha_custom_ui, run_ha_integration_checks
from swarm_review_profiles import (
    ALL_PILLARS,
    build_live_prechecks,
    default_live_adapters,
    select_pillars_for_profile,
)


def _make_ha_repo(base: Path, *, with_ui: bool = True, complete: bool = False) -> Path:
    comp = base / "custom_components" / "demo"
    (comp / "translations").mkdir(parents=True)
    manifest = {"domain": "demo", "name": "Demo", "version": "1.0.0", "documentation": "https://github.com/o/r", "issue_tracker": "https://github.com/o/r/issues", "iot_class": "cloud_polling"}
    if complete:
        manifest.update({"quality_scale": "silver", "integration_type": "service"})
        (base / "hacs.json").write_text(json.dumps({"name": "Demo"}), encoding="utf-8")
        (comp / "diagnostics.py").write_text("from homeassistant.components.diagnostics import async_redact_data\nTO_REDACT = {'token'}\n", encoding="utf-8")
    (comp / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
    strings = {"config": {"step": {"user": {"data": {"host": "Host"}, "data_description": {"host": "Server hostname."} if complete else {}}}}}
    (comp / "strings.json").write_text(json.dumps(strings), encoding="utf-8")
    (comp / "translations" / "en.json").write_text(json.dumps(strings), encoding="utf-8")
    (comp / "translations" / "de.json").write_text(json.dumps({} if not complete else strings), encoding="utf-8")
    coord = (
        "from homeassistant.helpers.update_coordinator import UpdateFailed\n"
        + ("class UpdateFailedUnreachable(UpdateFailed): pass\n" if complete else "")
        + "async def run(hass):\n"
        + ("    return await async_load_component_manifest(hass)\n" if complete else "    return load_component_manifest()\n")
    )
    (comp / "coordinator.py").write_text(coord, encoding="utf-8")
    (comp / "config_flow.py").write_text("async def async_step_reconfigure(self): pass\n" if complete else "async def async_step_user(self): pass\n", encoding="utf-8")
    if with_ui:
        (comp / "demo-card.js").write_text("customElements.define('demo-card', class {});\n", encoding="utf-8")
    return base


def test_ha_integration_profile_and_pillars() -> None:
    assert "ha-integration-live-ops" in ALL_PILLARS
    sel_ui, _ = select_pillars_for_profile({"repo_type": "ha-integration", "has_ui": True}, "all")
    sel_hl, _ = select_pillars_for_profile({"repo_type": "ha-integration", "has_ui": False}, "all")
    assert "ha-integration-live-ops" in sel_ui and "ui-ux-motion" in sel_ui
    assert "ha-integration-live-ops" in sel_hl and "ui-ux-motion" not in sel_hl
    adapters = default_live_adapters({"modules": {"swarm_review": {"live_adapters": {"ha_dev": {"ssh_host": "devbox", "container_name": "ha-test", "prod_ssh_host": "prodbox"}}}}})
    pre = build_live_prechecks({"repo_type": "ha-integration", "archetypes": ["ha-integration"]}, adapters)
    assert any(p["id"] == "ha-dev-check-config" for p in pre)
    assert any(p["id"] == "ha-prod-logs-readonly" for p in pre)


def test_ha_integration_checks_detect_issues(tmp_path: Path) -> None:
    repo = _make_ha_repo(tmp_path / "ha-bad", with_ui=True, complete=False)
    assert has_ha_custom_ui(repo) is True
    signals: dict[str, list[str]] = {}
    run_ha_integration_checks(repo, signals)
    ha_hits = "\n".join(signals.get("ha-integration-live-ops") or [])
    doc_hits = "\n".join(signals.get("docs-readme") or [])
    bug_hits = "\n".join(signals.get("bugs-logic-flow") or [])
    assert "quality_scale" in ha_hits
    assert "diagnostics.py" in ha_hits
    assert "UpdateFailedUnreachable" in ha_hits
    assert "async_step_reconfigure" in ha_hits
    assert "data_description" in doc_hits
    assert "de.json" in doc_hits
    assert "load_component_manifest" in bug_hits


def test_fleet_manifest_waves_and_ledger(tmp_path: Path) -> None:
    r1 = _make_ha_repo(tmp_path / "ha-one", with_ui=False, complete=False)
    r2 = _make_ha_repo(tmp_path / "ha-two", with_ui=True, complete=True)
    _make_ha_repo(tmp_path / "ha-fork", with_ui=False, complete=False)
    manifest = tmp_path / "fleet.yml"
    manifest.write_text(
        "repos:\n"
        "  - name: ha-one\n    type: ha-integration\n    eco: ha\n"
        "  - name: ha-two\n    type: ha-integration\n    eco: ha\n"
        "  - name: ha-fork\n    type: ha-integration\n    fork: true\n",
        encoding="utf-8",
    )
    entries = parse_fleet_manifest(manifest)
    assert len(entries) == 3
    plan = plan_fleet_review(manifest, tmp_path, archetype="ha-integration", include_forks=False, wave_size=1)
    assert plan["total_repos"] == 2
    assert [w["repos"][0] for w in plan["waves"]] == ["ha-one", "ha-two"]
    ledger_path = tmp_path / "ledger.json"
    init_ledger(ledger_path, plan, title="Test Ledger")
    update_ledger_entry(ledger_path, "ha-one", status="pushed", counts={"P0": 1, "P1": 2}, fixed_counts={"P0": 1, "P1": 2}, ha_dev_verified=True, playwright_checked=False, commits=["abcdef1234567"], notes="fixed blocking IO")
    md = render_ledger_markdown(load_ledger(ledger_path))
    assert "1/2" in md and "ha-one" in md and "abcdef1" in md
    assert r1.exists() and r2.exists()
