"""Reliability tests for /fswarm timeout caps, MCPHub proxy, OmniRoute throttle & cooldowns."""

from __future__ import annotations

import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import fswarm_backends  # noqa: E402
import fswarm_features  # noqa: E402
import fswarm_orchestrator  # noqa: E402
import mcphub_proxy  # noqa: E402


def test_mcphub_proxy_does_not_retry_timeout(monkeypatch) -> None:
    calls = 0
    cfg = config_store.default_config()
    cfg["services"]["mcphub_url"] = "https://mcphub.example.invalid/mcp"
    monkeypatch.setattr(mcphub_proxy, "load_config", lambda: cfg)
    monkeypatch.setattr(mcphub_proxy, "get_service_token", lambda _s: "tok")
    monkeypatch.setattr(mcphub_proxy, "_ensure_session", lambda *_a, **_kw: "sid-1")

    def _timeout(*_a, **_kw):
        nonlocal calls
        calls += 1
        raise TimeoutError("timed out")

    monkeypatch.setattr(mcphub_proxy, "_post_json", _timeout)
    res = mcphub_proxy.call_mcphub_tool("demo-tool", {}, timeout_s=15)
    assert res["ok"] is False
    assert "timed out" in str(res["error"]).lower()
    assert calls == 1


def test_omniroute_balances_budget_so_fast_tier_runs(monkeypatch) -> None:
    seen: list[tuple[str, int]] = []

    def _fake_chat(_prompt: str, *, model: str, system: str = "", timeout: int = 30) -> str:
        seen.append((model, timeout))
        if model != "auto/fast":
            raise TimeoutError("The read operation timed out")
        return "No findings — checks clean"

    out = fswarm_backends.exec_omniroute(
        {"model_hint": "auto/smart", "prompt": "audit", "domain": "docs", "read_only": False},
        timeout_s=60,
        cfg=config_store.default_config(),
        chat_fn=_fake_chat,
    )
    assert "No findings" in out
    models = [m for m, _t in seen]
    assert models == ["auto/smart", "auto/coding", "auto/fast"]
    fast_timeout = dict(seen)["auto/fast"]
    assert fast_timeout >= 12

    seen_ro: list[str] = []
    out_ro = fswarm_backends.exec_omniroute(
        {"model_hint": "auto/smart", "prompt": "audit", "domain": "docs", "read_only": True},
        timeout_s=60,
        cfg=config_store.default_config(),
        chat_fn=lambda _p, *, model, **_kw: (seen_ro.append(model) or "No findings — clean"),
    )
    assert "No findings" in out_ro
    assert seen_ro == ["auto/fast"]


def test_backend_cooldown_and_half_open_probe(monkeypatch) -> None:
    health = fswarm_features.update_backend_health(
        {},
        [
            {"elapsed_ms": 30000, "attempts": [{"backend": "hermes", "ok": False, "error": "HTTP 504"}]},
            {"elapsed_ms": 4000, "attempts": [{"backend": "omniroute", "ok": True}]},
        ],
    )
    assert health["hermes"]["consecutive_fails"] == 1
    assert health["omniroute"]["consecutive_fails"] == 0
    assert fswarm_features.is_backend_in_cooldown("hermes", health) is True
    assert fswarm_features.is_backend_in_cooldown("hermes", health, now_ts=health["hermes"]["last_fail_ts"] + 301) is False
    assert fswarm_features.is_backend_in_cooldown("omniroute", health) is False

    cfg = config_store.default_config()
    calls: list[str] = []

    def _fake_exec(backend: str, _task: dict, **_kw):
        calls.append(backend)
        return True, f"ok:{backend}"

    monkeypatch.setattr(fswarm_orchestrator, "_load_state", lambda: {"runs": [], "backend_health": health})
    monkeypatch.setattr(fswarm_orchestrator, "_exec_backend", _fake_exec)
    res = fswarm_orchestrator.dispatch_fswarm(
        "audit",
        subtasks=[{
            "id": "p1", "title": "P", "prompt": "check", "domain": "research",
            "read_only": True, "fallback_chain": ["hermes", "omniroute", "local_flash"],
        }],
        cfg=cfg, force_mode="zero_host_dag", persist=False,
    )
    assert res["ok"] is True
    assert calls == ["omniroute"]
    assert res["results"][0]["attempts"][0] == {"backend": "hermes", "skipped": "cooldown"}


def test_omniroute_retry_and_fast_fail_timeout_marker() -> None:
    import fswarm_backends
    import fswarm_features

    assert fswarm_features.is_deterministic_infra_error("AGX task gt_1 timed out and was cancelled") is True
    calls: list[str] = []

    def _flaky_omni(_prompt: str, *, model: str, system: str = "", timeout: int = 30):
        calls.append(model)
        if len(calls) <= 3:
            raise TimeoutError("The read operation timed out")
        return "No findings — checks clean"

    out = fswarm_backends.exec_omniroute({"prompt": "audit", "model_hint": "auto/coding"}, timeout_s=30, chat_fn=_flaky_omni)
    assert "No findings" in out
    assert len(calls) == 4


def test_reorder_chain_decays_stale_failures_to_half_open() -> None:
    stale = {"agx": {"ok": 0, "fail": 3, "avg_ms": 0, "last_error": "HTTP 504", "last_fail_ts": 1000}}
    recent_order = fswarm_features.reorder_chain_by_health(["agx", "omniroute", "local_flash"], stale, now_ts=1200)
    assert recent_order[0] == "omniroute"
    # After 30m decay, agx returns to neutral tier instead of permanent exile
    decayed = {"agx": {"ok": 0, "fail": 3, "avg_ms": 0, "last_error": "HTTP 504", "last_fail_ts": 1000}, "hermes": {"ok": 0, "fail": 1, "avg_ms": 0, "last_error": "HTTP 504", "last_fail_ts": 2900}}
    decayed_order = fswarm_features.reorder_chain_by_health(["hermes", "agx", "local_flash"], decayed, now_ts=3000)
    assert decayed_order[0] == "agx"

