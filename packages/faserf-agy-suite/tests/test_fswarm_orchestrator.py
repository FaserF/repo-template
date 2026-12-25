"""Unit tests for configurable hybrid /fswarm orchestrator (no hardcoded host/profile names)."""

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


def _sample_cfg() -> dict:
    cfg = config_store.default_config()
    cfg["modules"]["fswarm"].update(
        {
            "paseo_provider": "demo/provider",
            "default_wake_tool": "demo-wake-node",
            "hermes_tool": "demo-hermes-delegate",
            "hermes_rag_tool": "demo-hermes-rag",
            "hermes_profiles": {"infra": "infra-profile", "ha": "ha-profile"},
            "approval_keywords": ["gpu", "cuda", "workstation", "gpu-box"],
        }
    )
    cfg["services"]["fleet_nodes"] = [
        {"name": "ha-node", "url": "http://127.0.0.1:17681", "role": "home-assistant", "domains": ["ha"], "capabilities": ["home-assistant"], "require_approval": False},
        {"name": "worker-1", "url": "http://127.0.0.1:17682", "role": "worker", "domains": ["heavy"], "capabilities": ["docker", "heavy"], "require_approval": False},
        {"name": "edge-vm", "url": "http://127.0.0.1:17683", "role": "primary-vm", "domains": ["infra"], "capabilities": ["infra"], "require_approval": False},
        {"name": "gpu-box", "url": "http://127.0.0.1:17684", "role": "workstation", "domains": [], "keywords": ["gpu-box"], "capabilities": ["gpu"], "require_approval": True},
    ]
    return cfg


def test_resolve_execution_mode_switches_on_low_quota_or_relay() -> None:
    cfg = _sample_cfg()
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=50) == "hybrid_native_swarm"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=12) == "zero_host_dag"
    cfg["modules"]["relay"]["mode"] = "omniroute"
    assert fswarm_orchestrator.resolve_execution_mode(cfg, local_quota_pct=90) == "zero_host_dag"


def test_plan_fswarm_configurable_nodes_and_word_boundaries(monkeypatch) -> None:
    cfg = _sample_cfg()
    monkeypatch.setattr(fswarm_orchestrator, "load_nodes", lambda: cfg["services"]["fleet_nodes"])
    plan = fswarm_orchestrator.plan_fswarm(
        "Update HA addon manifest.json; Run GPU benchmark on gpu-box; Triage logs; Refactor alpha schema and captcha form",
        cfg=cfg,
        local_quota_pct=80,
    )
    assert plan["mode"] == "hybrid_native_swarm"
    by_id = {t["id"]: t for t in plan["tasks"]}
    assert by_id["t1"]["primary_backend"] == "remote_a2a"
    assert by_id["t1"]["target_node"] == "ha-node"
    assert by_id["t1"]["fallback_chain"] == ["remote_a2a", "paseo", "hermes", "agx", "omniroute", "local_flash"]
    assert by_id["t2"]["requires_approval"] is True
    assert by_id["t2"]["target_node"] == "gpu-box"
    assert by_id["t3"]["primary_backend"] == "agx"
    assert by_id["t4"]["domain"] == "coding"


def test_resource_guard_allows_idle_high_load_ratio_and_blocks_busy_or_overload() -> None:
    idle_node = {
        "online": True,
        "running": False,
        "agents_running": 0,
        "quota_exhausted": False,
        "hardware": {"ram_free_mb": 19568, "cpu_load_pct": 100.0, "cpu_count": 4, "load_1m": 6.04},
    }
    fswarm_orchestrator._check_node_headroom("worker-1", "heavy", idle_node, max_load_ratio=4.0)

    busy_node = {**idle_node, "agents_running": 1}
    try:
        fswarm_orchestrator._check_node_headroom("worker-1", "coding", busy_node, max_load_ratio=4.0)
        raise AssertionError("Expected busy CPU guard to raise")
    except RuntimeError as exc:
        assert "busy" in str(exc)

    overloaded = {**idle_node, "hardware": {**idle_node["hardware"], "load_1m": 20.0}}
    try:
        fswarm_orchestrator._check_node_headroom("worker-1", "coding", overloaded, max_load_ratio=4.0)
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


def test_probe_node_status_short_circuits_on_timeout(monkeypatch) -> None:
    import fleet_client

    calls: list[str] = []

    def _fake_http(url: str, **_kw):
        calls.append(url)
        return 0, {"ok": False, "error": "timed out"}

    monkeypatch.setattr(fleet_client, "http_json", _fake_http)
    res = fleet_client._probe_node_status({"name": "n1", "url": "http://127.0.0.1:9999", "role": "worker", "require_approval": False}, "", 1.0)
    assert res["online"] is False
    assert calls == ["http://127.0.0.1:9999/api/status"]


def test_fleet_status_mcphub_first_and_fallback(monkeypatch) -> None:
    import fleet_client

    cfg = _sample_cfg()
    cfg["services"]["mcphub_url"] = "https://mcphub.example.invalid/mcp"
    cfg["modules"]["fleet"]["prefer_transport"] = "mcphub-first"
    cfg["modules"]["fswarm"]["fleet_status_tool"] = "demo-fleet-status"
    monkeypatch.setattr(fleet_client, "load_nodes", lambda: cfg["services"]["fleet_nodes"])
    monkeypatch.setattr(
        fleet_client,
        "call_mcphub_tool",
        lambda tool, _args, timeout_s=10: {
            "ok": True,
            "result": {
                "content": [
                    {
                        "type": "text",
                        "text": json.dumps(
                            {
                                "nodes": [
                                    {"name": "Worker One", "node": "worker-1", "online": True, "state": "idle", "acp_connected": True, "running": False}
                                ]
                            }
                        ),
                    }
                ]
            },
        },
    )
    nodes = fleet_client.fleet_status(cfg=cfg)
    worker = next(n for n in nodes if n["name"] == "worker-1")
    assert worker["online"] is True
    assert worker["transport"] == "mcphub"
    assert worker["domains"] == ["heavy"]
    assert any(n["name"] == "gpu-box" and n["require_approval"] for n in nodes)


def test_dispatch_fswarm_local_flash_honesty_and_subtasks(monkeypatch) -> None:
    cfg = _sample_cfg()
    cfg["modules"]["fswarm"]["backends"] = {"agx": False, "omniroute": False, "paseo": False, "hermes": False, "remote_a2a": False}
    res = fswarm_orchestrator.dispatch_fswarm(
        "fallback check",
        subtasks=[{"id": "s1", "title": "Audit", "prompt": "Audit logs", "domain": "research"}],
        cfg=cfg,
        force_mode="zero_host_dag",
        repo="org/repo",
        persist=False,
    )
    assert res["ok"] is False
    assert len(res["fallback_tasks"]) == 1
    item = res["results"][0]
    assert item["ok"] is False
    assert item["needs_local_fallback"] is True
    assert item["backend_used"] == "local_flash"


def test_select_online_node_skips_offline_and_approval_nodes() -> None:
    import fswarm_backends

    fleet_map = {
        "gpu-box": {"name": "gpu-box", "online": True, "require_approval": True, "domains": ["coding"]},
        "offline": {"name": "offline", "online": False, "require_approval": False, "domains": ["heavy"]},
        "worker-1": {"name": "worker-1", "online": True, "require_approval": False, "domains": ["heavy"], "transport": "mcphub", "running": False},
    }
    name, info = fswarm_backends.select_online_node("", "heavy", fleet_map)
    assert name == "worker-1"
    assert info["online"] is True


def test_exec_hermes_and_paseo_propagate_cfg_and_repo(monkeypatch) -> None:
    import fswarm_backends

    cfg = _sample_cfg()
    seen_hub: dict = {}

    def _fake_hub(tool, args, timeout_s=30):
        seen_hub["tool"] = tool
        seen_hub["args"] = args
        return {"ok": True, "result": {"answer": "done"}}

    out = fswarm_backends.exec_hermes({"domain": "infra", "prompt": "check"}, timeout_s=30, cfg=cfg, repo="org/demo", mcphub_fn=_fake_hub)
    assert seen_hub["tool"] == "demo-hermes-delegate"
    assert "[Repo: org/demo]" in seen_hub["args"]["prompt"]
    assert "done" in out

    seen_paseo: dict = {}

    def _fake_spawn(repo, prompt, **kw):
        seen_paseo.update({"repo": repo, "prompt": prompt, **kw})
        return {"id": "p1", "status": "completed"}

    fswarm_backends.exec_paseo({"title": "Fix", "prompt": "fix bug"}, timeout_s=30, cfg=cfg, repo="org/demo", spawn_fn=_fake_spawn, status_fn=lambda _i: {"status": "completed"})
    assert seen_paseo["repo"] == "org/demo"
    assert seen_paseo["provider"] == "demo/provider"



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
    assert paseo_client._extract_mcp_payload(res) == {"agents": [{"id": "a1"}]}


def test_hermes_configurable_profile_and_rag_fallback(monkeypatch) -> None:
    seen: list[tuple[str, dict]] = []

    def fake_mcp(tool: str, args: dict, *, timeout_s: int = 30):
        seen.append((tool, args))
        if tool == "demo-hermes-delegate":
            return {"ok": False, "error": "profile_unknown"}
        return {"ok": True, "result": {"rag_hits": [{"title": "doc"}]}}

    monkeypatch.setattr(fswarm_orchestrator, "call_mcphub_tool", fake_mcp)
    out = fswarm_orchestrator._exec_hermes({"domain": "infra", "prompt": "check status"}, timeout_s=10, cfg=_sample_cfg())
    assert seen[0] == ("demo-hermes-delegate", {"specialist": "infra-profile", "prompt": "check status", "async_mode": False, "mirror_to_telegram": False})
    assert seen[1][0] == "demo-hermes-rag"
    assert "rag_hits" in out


def test_dispatch_fswarm_fallback_cascade_and_state_persistence(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.setattr(fswarm_orchestrator, "fleet_status", lambda timeout=3.0: [])
    called: list[str] = []

    def fake_exec(backend: str, task: dict, *, auto_wake: bool, approved: bool, timeout_s: int, **_kw) -> tuple[bool, str]:
        called.append(backend)
        if backend in ("remote_a2a", "paseo", "hermes", "agx"):
            raise RuntimeError(f"{backend} offline")
        return True, f"handled by {backend}"

    monkeypatch.setattr(fswarm_orchestrator, "_exec_backend", fake_exec)
    res = fswarm_orchestrator.dispatch_fswarm("Update HA addon manifest.json", cfg=_sample_cfg(), local_quota_pct=50)
    assert res["ok"] is True
    assert res["results"][0]["backend_used"] == "omniroute"
    assert called == ["remote_a2a", "paseo", "hermes", "agx", "omniroute"]
    assert res["routing_summary"]["agy_host_offload_pct"] == 100.0
    saved = json.loads((tmp_path / "fswarm_state.json").read_text(encoding="utf-8"))
    assert saved["last_run"]["results"][0]["backend_used"] == "omniroute"


def test_quality_guard_agx_and_omniroute_hotswap() -> None:
    import fswarm_backends
    import fswarm_quality

    # Rejects safety refusal & no-filesystem deflection
    for bad in (
        "I cannot perform a security audit on this repository.",
        "I am unable to access local filesystem paths directly.",
        "",
    ):
        try:
            fswarm_quality.validate_backend_output("omniroute", bad)
            raise AssertionError(f"Expected rejection for: {bad!r}")
        except RuntimeError:
            pass

    # OmniRoute hot-swap skips refused model and succeeds on next model
    models_tried: list[str] = []

    def _fake_chat(prompt: str, *, model: str, system: str = "", timeout: int = 30):
        models_tried.append(model)
        if model == "auto/smart":
            return "I cannot perform a security audit."
        return "P1 foo.py:10: fix input validation"

    out = fswarm_backends.exec_omniroute({"prompt": "review", "model_hint": "auto/smart"}, timeout_s=20, chat_fn=_fake_chat)
    assert "P1 foo.py:10" in out
    assert models_tried == ["auto/smart", "auto/coding"]

    # AGX MCPHub-first polling handles running -> completed cleanly
    cfg = _sample_cfg()
    cfg["modules"]["fswarm"]["agx_tool"] = "agx-agx_relay_chat"
    cfg["modules"]["fswarm"]["agx_status_tool"] = "agx-agx_task_status"
    hub_calls: list[str] = []

    def _fake_agx_hub(tool: str, args: dict, timeout_s: int = 30):
        hub_calls.append(tool)
        if tool == "agx-agx_relay_chat":
            return {"ok": True, "result": {"structuredContent": {"status": "running", "task_id": "t-42"}}}
        return {"ok": True, "result": {"structuredContent": {"status": "completed", "display_text": "P2 bar.kt:5: add test"}}}

    agx_out = fswarm_backends.exec_agx({"id": "s1", "prompt": "audit"}, timeout_s=30, cfg=cfg, mcphub_fn=_fake_agx_hub)
    assert "P2 bar.kt:5" in agx_out
    assert hub_calls == ["agx-agx_relay_chat", "agx-agx_task_status"]


def test_official_swarm_features_sharding_copies_fork_and_strict_zero_host() -> None:
    cfg = _sample_cfg()
    cfg["modules"]["fswarm"]["strict_zero_host"] = True
    plan = fswarm_orchestrator.plan_fswarm(
        "shard test",
        subtasks=[
            {"id": "sec", "title": "Sec", "prompt": "Audit", "domain": "security", "tasks": ["app", "web"], "fork": "coordinator", "fork_context": "ctx"},
            {"id": "dup", "title": "Dup", "prompt": "Check", "domain": "docs", "n": 2, "workspace": "branch"},
        ],
        cfg=cfg,
        force_mode="zero_host_dag",
    )
    ids = [t["id"] for t in plan["tasks"]]
    assert ids == ["sec-1", "sec-2", "dup-1", "dup-2"]
    assert plan["tasks"][0]["fork"] == "coordinator"
    assert plan["tasks"][0]["shard"] == "app"
    assert plan["tasks"][2]["workspace"] == "branch"
    assert all("native_swarm" not in t["fallback_chain"] and "local_flash" not in t["fallback_chain"] for t in plan["tasks"])


def test_dispatch_fswarm_blocks_unapproved_gpu_node(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    cfg = _sample_cfg()
    monkeypatch.setattr(fswarm_orchestrator, "load_nodes", lambda: cfg["services"]["fleet_nodes"])
    res = fswarm_orchestrator.dispatch_fswarm("Run CUDA test on gpu-box", cfg=cfg, approved=False)
    assert res["ok"] is False
    assert res["results"][0]["blocked"] == "approval_required"


def test_readonly_audit_with_desktop_module_not_blocked_by_approval_gate() -> None:
    cfg = _sample_cfg()
    plan = fswarm_orchestrator.plan_fswarm(
        "audit",
        subtasks=[
            {
                "id": "sl-audit-docs-readme",
                "title": "Audit docs",
                "prompt": "Review docs\n\nGROUNDED REPO EVIDENCE:\nSubprojects: desktop(kotlin/desktop), gpu-box demo",
                "domain": "docs",
                "read_only": True,
            }
        ],
        cfg=cfg,
        force_mode="zero_host_dag",
    )
    assert plan["tasks"][0]["requires_approval"] is False
    assert plan["tasks"][0]["target_node"] == ""


def test_quality_guard_rejects_async_receipt_and_hermes_security_fallback(monkeypatch) -> None:
    import fswarm_backends
    import fswarm_quality

    monkeypatch.setattr(fswarm_orchestrator, "_load_state", lambda: {"runs": []})

    try:
        fswarm_quality.validate_backend_output("remote_a2a", {"ok": True, "entry_id": "01ABC"})
        raise AssertionError("Expected async dispatch receipt to be rejected")
    except RuntimeError as exc:
        assert "receipt" in str(exc)

    cfg = _sample_cfg()
    cfg["modules"]["fswarm"]["hermes_profiles"] = {"research": "qa-inspector", "infra": "infra-ops"}
    seen: list[str] = []

    def _fake_hub(tool: str, args: dict, timeout_s: int = 30):
        seen.append(str(args.get("specialist")))
        return {"ok": True, "result": {"answer": "No findings — checks clean"}}

    out = fswarm_backends.exec_hermes({"domain": "security", "prompt": "audit"}, timeout_s=20, cfg=cfg, mcphub_fn=_fake_hub)
    assert seen == ["qa-inspector"]
    assert "No findings" in out

    plan = fswarm_orchestrator.plan_fswarm(
        "audit",
        subtasks=[{"id": "sl-audit-bugs-logic-flow", "title": "Bugs", "prompt": "check", "domain": "coding", "read_only": True}],
        cfg=cfg,
        force_mode="zero_host_dag",
    )
    assert plan["tasks"][0]["fallback_chain"] == ["agx", "omniroute", "hermes", "local_flash"]

    # Reject raw RAG dump on code reviews & never call hermes_rag_tool fallback for security audits
    try:
        fswarm_quality.validate_backend_output("hermes", '{"ok": true, "backend": "pg19_halfvec_hnsw", "rag_hits": []}', reject_rag_dump=True)
        raise AssertionError("Expected raw RAG dump to be rejected on code review")
    except RuntimeError as exc:
        assert "RAG" in str(exc)

    rag_called: list[str] = []

    def _fake_hub_unknown(tool: str, args: dict, timeout_s: int = 30):
        rag_called.append(tool)
        return {"ok": False, "error": "Unknown specialist 'security'"}

    try:
        fswarm_backends.exec_hermes({"domain": "security", "prompt": "audit", "read_only": True}, timeout_s=20, cfg=cfg, mcphub_fn=_fake_hub_unknown)
        raise AssertionError("Expected Unknown specialist to raise instead of calling RAG")
    except RuntimeError:
        pass
    assert rag_called == ["demo-hermes-delegate"]


def test_agx_model_ladder_and_backend_health_telemetry() -> None:
    import fswarm_backends
    import fswarm_features

    cfg = _sample_cfg()
    cfg["modules"]["fswarm"].update({
        "agx_tool": "agx-agx_relay_chat",
        "agx_status_tool": "agx-agx_task_status",
        "agx_cancel_tool": "agx-agx_task_cancel",
        "agx_model": "neon",
        "agx_feature_mode": "chat",
        "agx_model_ladder": ["neon", "helium"],
    })
    models_seen: list[str] = []

    def _fake_agx_ladder(tool: str, args: dict, timeout_s: int = 30):
        models_seen.append(str(args.get("model")))
        if args.get("model") == "neon":
            return {"ok": True, "result": {"structuredContent": {"status": "failed", "errors": ["code=1061"]}}}
        return {"ok": True, "result": {"structuredContent": {"status": "completed", "display_text": "P2 a.py:1: ok"}}}

    out = fswarm_backends.exec_agx({"id": "t1", "prompt": "review"}, timeout_s=30, cfg=cfg, mcphub_fn=_fake_agx_ladder)
    assert "P2 a.py:1" in out
    assert models_seen == ["neon", "helium"]

    health = fswarm_features.update_backend_health(
        {},
        [
            {"elapsed_ms": 400, "attempts": [{"backend": "agx", "ok": False, "error": "1061"}, {"backend": "omniroute", "ok": True}]},
            {"elapsed_ms": 600, "attempts": [{"backend": "omniroute", "ok": True}]},
        ],
    )
    assert health["agx"]["fail"] == 1
    assert health["agx"]["last_error"] == "1061"
    assert health["omniroute"]["ok"] == 2
    assert health["omniroute"]["avg_ms"] == 500


def test_readonly_audit_chains_configurable(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    cfg = _sample_cfg()
    sec_plan = fswarm_orchestrator.plan_fswarm(
        "audit",
        subtasks=[{"id": "a-audit-security-guard", "title": "Sec", "prompt": "check", "domain": "security", "read_only": True}],
        cfg=cfg, force_mode="zero_host_dag",
    )
    assert sec_plan["tasks"][0]["fallback_chain"] == ["omniroute", "agx", "hermes", "local_flash"]
    cfg["modules"]["fswarm"]["readonly_audit_chains"] = {"security": ["agx", "omniroute"]}
    custom = fswarm_orchestrator.plan_fswarm(
        "audit",
        subtasks=[{"id": "a-audit-security-guard", "title": "Sec", "prompt": "check", "domain": "security", "read_only": True}],
        cfg=cfg, force_mode="zero_host_dag", strict_zero_host=True,
    )
    assert custom["tasks"][0]["fallback_chain"] == ["agx", "omniroute"]
