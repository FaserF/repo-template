"""Unit tests for hybrid /fswarm orchestrator (auto DAG switch, guards, MCPHub, Paseo, Hermes)."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import fswarm_orchestrator  # noqa: E402
import mcphub_proxy  # noqa: E402
import paseo_client  # noqa: E402


def test_resolve_execution_mode_switches_on_low_quota_or_relay() -> None:
    cfg = config_store.default_config()
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=50) == "hybrid_native_swarm"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=12) == "zero_host_dag"
    cfg["modules"]["relay"]["mode"] = "omniroute"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=90) == "zero_host_dag"


def test_plan_fswarm_word_boundaries_and_gates() -> None:
    cfg = config_store.default_config()
    plan = fswarm_orchestrator.plan_fswarm(
        "Update HA addon manifest.json; Run GPU benchmark on gaming pc; Triage logs; Refactor alpha schema and captcha form",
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
    assert by_id["t4"]["domain"] == "coding"


def test_resource_guard_allows_idle_high_load_ratio_and_blocks_busy_or_overload() -> None:
    idle_node = {
        "online": True,
        "running": False,
        "agents_running": 0,
        "quota_exhausted": False,
        "hardware": {"ram_free_mb": 19568, "cpu_load_pct": 100.0, "cpu_count": 4, "load_1m": 6.04},
    }
    fswarm_orchestrator._check_node_headroom("dell", "heavy", idle_node, max_load_ratio=4.0)

    busy_node = {**idle_node, "agents_running": 1}
    try:
        fswarm_orchestrator._check_node_headroom("dell", "coding", busy_node, max_load_ratio=4.0)
        raise AssertionError("Expected busy CPU guard to raise")
    except RuntimeError as exc:
        assert "busy" in str(exc)

    overloaded = {**idle_node, "hardware": {**idle_node["hardware"], "load_1m": 20.0}}
    try:
        fswarm_orchestrator._check_node_headroom("dell", "coding", overloaded, max_load_ratio=4.0)
        raise AssertionError("Expected load_1m guard to raise")
    except RuntimeError as exc:
        assert "load_1m" in str(exc)


def test_a2a_and_paseo_failures_trigger_fallback(monkeypatch) -> None:
    monkeypatch.setattr(
        fswarm_orchestrator,
        "a2a_call",
        lambda *_a, **_kw: {"result": {"id": "1", "ok": False, "status": {"state": "failed"}, "output": "boom"}},
    )
    monkeypatch.setattr(fswarm_orchestrator, "_find_node_url", lambda _t: "http://127.0.0.1:7681")
    try:
        fswarm_orchestrator._exec_remote_a2a(
            {"target_node": "", "domain": "coding", "prompt": "test"},
            auto_wake=False,
            approved=False,
            timeout_s=10,
        )
        raise AssertionError("Expected A2A failed result to raise")
    except RuntimeError as exc:
        assert "failed" in str(exc)

    monkeypatch.setattr(
        fswarm_orchestrator,
        "paseo_spawn",
        lambda *_a, **_kw: {"agentId": "abc", "status": "error"},
    )
    try:
        fswarm_orchestrator._exec_paseo({"title": "t", "prompt": "p"}, timeout_s=5)
        raise AssertionError("Expected Paseo error spawn to raise")
    except RuntimeError as exc:
        assert "error" in str(exc)


def test_mcphub_session_handshake_and_paseo_parser(monkeypatch) -> None:
    calls: list[tuple[str, str]] = []

    def fake_post(url: str, body: dict, *, token: str = "", session_id: str = "", timeout_s: int = 30):
        method = str(body.get("method"))
        calls.append((method, session_id))
        if method == "initialize":
            return 200, {"mcp-session-id": "sid-1"}, 'event: message\ndata: {"result":{"ok":true}}'
        if method == "notifications/initialized":
            return 202, {}, ""
        if session_id == "sid-1" and len([c for c in calls if c[0] == "tools/call"]) == 1:
            return 400, {}, '{"error":{"code":-32000,"message":"No valid session ID"}}'
        return 200, {}, '{"result":{"content":[{"type":"text","text":"agents_count=1\\n\\n{\\"agents\\":[{\\"id\\":\\"a1\\"}]}"}]}}'

    monkeypatch.setattr(mcphub_proxy, "load_config", lambda: {"services": {"mcphub_url": "https://example.invalid/mcp/"}})
    monkeypatch.setattr(mcphub_proxy, "get_service_token", lambda _s: "tok")
    monkeypatch.setattr(mcphub_proxy, "_post_json", fake_post)
    mcphub_proxy._SESSIONS.clear()

    res = mcphub_proxy.call_mcphub_tool("paseo-list_agents", {})
    assert res["ok"] is True
    assert calls[0] == ("initialize", "")
    assert calls[1] == ("notifications/initialized", "sid-1")
    payload = paseo_client._extract_mcp_payload(res)
    assert payload == {"agents": [{"id": "a1"}]}


def test_hermes_specialist_mapping(monkeypatch) -> None:
    seen: list[tuple[str, dict]] = []

    def fake_mcp(tool: str, args: dict, *, timeout_s: int = 30):
        seen.append((tool, args))
        return {"ok": True, "result": {"ok": True}}

    monkeypatch.setattr(fswarm_orchestrator, "call_mcphub_tool", fake_mcp)
    fswarm_orchestrator._exec_hermes({"domain": "infra", "prompt": "check komodo"}, timeout_s=10)
    assert seen[0][0] == "hermes-agent-hub-hermes_delegate_specialist"
    assert seen[0][1]["specialist"] == "infra-ops"
    assert seen[0][1]["async_mode"] is False
    assert seen[0][1]["mirror_to_telegram"] is False


def test_dispatch_fswarm_fallback_cascade_and_state_persistence(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.setattr(fswarm_orchestrator, "fleet_status", lambda timeout=3.0: [])
    called: list[str] = []

    def fake_exec(backend: str, task: dict, *, auto_wake: bool, approved: bool, timeout_s: int, **_kw) -> str:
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

    saved = json.loads((tmp_path / "fswarm_state.json").read_text(encoding="utf-8"))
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
