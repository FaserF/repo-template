"""Tests for scripts/ha_update_sync.py vendoring helper."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path

from scripts.ha_update_sync import sync_ha_update_base


@dataclass
class _Entry:
    name: str
    action: str
    note: str = ""


@dataclass
class _Changes:
    scripts: list[_Entry] = field(default_factory=list)


def test_sync_vendors_single_domain_and_skips_multi(tmp_path: Path) -> None:
    repo = tmp_path / "ha-demo"
    comp = repo / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "demo"}), encoding="utf-8"
    )
    (comp / "strings.json").write_text(json.dumps({}), encoding="utf-8")
    (comp / "translations").mkdir()
    (comp / "translations" / "en.json").write_text(json.dumps({}), encoding="utf-8")
    (comp / "translations" / "de.json").write_text(json.dumps({}), encoding="utf-8")

    changes = _Changes()
    tpl_root = Path(__file__).resolve().parents[1]
    sync_ha_update_base(repo, "ha-integration", {}, changes, _Entry, tpl_root)

    assert (comp / "update_base.py").is_file()
    assert (comp / "self_update_base.py").is_file()
    assert (comp / "faserf_update" / "__init__.py").is_file()
    assert (comp / "faserf_update" / "version.py").is_file()
    assert (comp / "faserf_update" / "providers" / "__init__.py").is_file()
    assert "restart_required" in (comp / "strings.json").read_text(encoding="utf-8")
    assert "restart_required" in (comp / "translations" / "de.json").read_text(
        encoding="utf-8"
    )
    assert any(e.action == "added" for e in changes.scripts)

    # Idempotent second run
    changes2 = _Changes()
    sync_ha_update_base(repo, "ha-integration", {}, changes2, _Entry, tpl_root)
    assert changes2.scripts == []

    # Multi-domain skipped with warning
    second = repo / "custom_components" / "other"
    second.mkdir()
    (second / "manifest.json").write_text(
        json.dumps({"domain": "other"}), encoding="utf-8"
    )
    changes3 = _Changes()
    sync_ha_update_base(repo, "ha-integration", {}, changes3, _Entry, tpl_root)
    assert changes3.scripts == []


def test_sync_rewrites_unvendored_self_update_import(tmp_path: Path) -> None:
    repo = tmp_path / "ha-fin"
    comp = repo / "custom_components" / "fin"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(json.dumps({"domain": "fin"}), encoding="utf-8")
    (comp / "update.py").write_text(
        "from faserf_ha_templates.self_update_base import async_setup_self_update\n",
        encoding="utf-8",
    )
    changes = _Changes()
    tpl_root = Path(__file__).resolve().parents[1]
    sync_ha_update_base(repo, "ha-integration", {}, changes, _Entry, tpl_root)
    assert (
        "from .self_update_base import async_setup_self_update"
        in (comp / "update.py").read_text(encoding="utf-8")
    )


def test_sync_enforces_hacs_json_repairs_and_ha_komodo(tmp_path: Path) -> None:
    repo = tmp_path / "ha-komodo"
    comp = repo / "custom_components" / "komodo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "komodo"}), encoding="utf-8"
    )
    (repo / "hacs.json").write_text(
        '{"name": "Komodo", "name": "Komodo", "zip_release": false}',
        encoding="utf-8",
    )
    changes = _Changes()
    tpl_root = Path(__file__).resolve().parents[1]
    sync_ha_update_base(repo, "ha-komodo", {}, changes, _Entry, tpl_root)

    hacs_raw = (repo / "hacs.json").read_text(encoding="utf-8")
    assert hacs_raw.count('"name"') == 1
    hacs = json.loads(hacs_raw)
    assert hacs["zip_release"] is True
    assert hacs["filename"] == "komodo.zip"

    repairs = (comp / "repairs.py").read_text(encoding="utf-8")
    assert "class ConfirmRepairFlow" in repairs
    assert 'issue_id.startswith("restart_required_")' in repairs
    assert 'step_id="confirm"' in repairs


def test_sync_sentinel_spec_and_opt_in_backup_base(tmp_path: Path) -> None:
    repo = tmp_path / "ha-sentinel"
    comp = repo / "custom_components" / "ha_sentinel"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "ha_sentinel"}), encoding="utf-8"
    )
    (comp / "feature.py").write_text("from .backup_base import async_write_backup_file\n", encoding="utf-8")
    changes = _Changes()
    tpl_root = Path(__file__).resolve().parents[1]
    sync_ha_update_base(repo, "ha-integration", {}, changes, _Entry, tpl_root)
    assert (comp / "shared_specs" / "update-policy-spec.json").is_file()
    assert (comp / "backup_base.py").is_file()
