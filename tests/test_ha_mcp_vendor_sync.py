"""Tests for centralized HA MCP vendoring check and sync script."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))

from ha_mcp_vendor_sync import check_ha_mcp_vendoring, sync_repo  # noqa: E402


def _make_ha_repo(tmp_path: Path, domain: str = "demo", mcp_server_text: str = "") -> Path:
    comp = tmp_path / "custom_components" / domain
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        json.dumps({"domain": domain, "requirements": []}), encoding="utf-8"
    )
    (comp / "mcp_server.py").write_text(
        mcp_server_text
        or "from .mcp_core import McpServerCore\nfrom .mcp_server_base import async_register_ha_mcp_view\n",
        encoding="utf-8",
    )
    return tmp_path


def test_missing_vendored_modules_flagged(tmp_path: Path) -> None:
    repo = _make_ha_repo(tmp_path)
    comp = repo / "custom_components" / "demo"
    errors = check_ha_mcp_vendoring(comp, "custom_components/demo")
    assert any("mcp_core.py" in e for e in errors)
    assert any("mcp_server_base.py" in e for e in errors)


def test_silent_disable_flagged(tmp_path: Path) -> None:
    repo = _make_ha_repo(
        tmp_path,
        mcp_server_text="async_register_ha_mcp_view = None\n",
    )
    comp = repo / "custom_components" / "demo"
    sync_repo(repo)
    errors = check_ha_mcp_vendoring(comp, "custom_components/demo")
    assert len(errors) == 1
    assert "async_register_ha_mcp_view = None" in errors[0]


def test_sync_populates_canonical_modules_and_passes(tmp_path: Path) -> None:
    repo = _make_ha_repo(tmp_path)
    actions = sync_repo(repo)
    assert len(actions) == 2
    comp = repo / "custom_components" / "demo"
    assert (comp / "mcp_core.py").is_file()
    assert (comp / "mcp_server_base.py").is_file()
    assert "from .mcp_core import" in (comp / "mcp_server_base.py").read_text(encoding="utf-8")
    assert check_ha_mcp_vendoring(comp, "custom_components/demo") == []
    # Idempotent second run
    assert sync_repo(repo) == []


def test_pinned_template_requirement_still_requires_vendoring(tmp_path: Path) -> None:
    repo = _make_ha_repo(tmp_path)
    comp = repo / "custom_components" / "demo"
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "demo", "requirements": ["faserf-ha-templates>=10.2.0"]}),
        encoding="utf-8",
    )
    errors = check_ha_mcp_vendoring(comp, "custom_components/demo")
    assert any("mcp_core.py" in e for e in errors)
    assert any("mcp_server_base.py" in e for e in errors)
