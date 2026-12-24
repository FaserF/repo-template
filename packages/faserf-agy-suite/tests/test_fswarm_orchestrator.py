"""Unit tests for hybrid /fswarm orchestrator (auto DAG switch, guards, fallback cascade)."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import fswarm_orchestrator  # noqa: E402


def test_resolve_execution_mode_switches_on_low_quota_or_relay() -> None:
    cfg = config_store.default_config()
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=50) == "hybrid_native_swarm"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=12) == "zero_host_dag"
    cfg["modules"]["relay"]["mode"] = "omniroute"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=90) == "zero_host_dag"


def test_plan_fswarm_routes_ha_and_gates_gaming_pc() -> None:
    cfg = config_store.default_config()
    plan = fswarm_orchestrator.plan_fswarm(
        "Update HA 2026.12 integration diagnostics; Run GPU benchmark on gaming pc; Triage logs",
        cfg=cfg,
        local_quota_pct=80,
    )
    assert plan["mode"] == "hybrid_native_swarm"
    by_id = {t["id"]: t for t in plan["tasks"]}
    assert by_id["t1"]["primary_backend"] == "remote_a2a"
    assert by_id["t1"]["target_node"] == "ha"
    assert by_id["t1"]["fallback_chain"] == ["remote_a2a", "paseo", "hermes", "omniroute", "local_flash"]
    assert by_id["t2"]["requires_approval"] is True
    assert by_id["t3"]["primary_backend"] == "omniroute"


def test_dispatch_fswarm_fallback_cascade_and_state_persistence(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    called: list[str] = []

    def fake_exec(backend: str, task: dict, *, auto_wake: bool, approved: bool, timeout_s: int) -> str:
        called.append(backend)
        if backend in ("remote_a2a", "paseo", "hermes"):
            raise RuntimeError(f"{backend} offline")
        return f"handled by {backend}"

    monkeypatch.setattr(fswarm_orchestrator, "_exec_backend", fake_exec)
    res = fswarm_orchestrator.dispatch_fswarm(
        "Update HA addon manifest.json",
        cfg=config_store.default_config(),
        local_quota_pct=50,
    )
    assert res["ok"] is True
    assert res["results"][0]["backend_used"] == "omniroute"
    assert called == ["remote_a2a", "paseo", "hermes", "omniroute"]

    state_file = tmp_path / "fswarm_state.json"
    assert state_file.is_file()
    saved = json.loads(state_file.read_text(encoding="utf-8"))
    assert saved["last_run"]["results"][0]["backend_used"] == "omniroute"


def test_dispatch_fswarm_blocks_unapproved_gaming_node(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    res = fswarm_orchestrator.dispatch_fswarm(
        "Run CUDA test on fabian-pc",
        cfg=config_store.default_config(),
        approved=False,
    )
    assert res["ok"] is False
    assert res["results"][0]["blocked"] == "approval_required"
