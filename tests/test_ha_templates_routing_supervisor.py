"""Unit tests for smart_task_router_base, agent_supervisor_base, and a2a_router_base."""

from __future__ import annotations

import sys
from pathlib import Path

PKG_SRC = (
    Path(__file__).resolve().parents[1] / "packages" / "faserf-ha-templates" / "src"
)
if str(PKG_SRC) not in sys.path:
    sys.path.insert(0, str(PKG_SRC))

from faserf_ha_templates.a2a_router_base import (  # noqa: E402
    build_fleet_agent_card,
    orchestrate_a2a_results,
    wrap_a2a_error,
)
from faserf_ha_templates.agent_supervisor_base import (  # noqa: E402
    RetryTracker,
    is_context_overflow,
    is_destructive_text,
    is_transient_error,
    should_auto_compact,
    should_auto_reply_idle,
)
from faserf_ha_templates.smart_task_router_base import (  # noqa: E402
    infer_workload_type,
    rank_candidates,
    score_candidate,
)


def test_infer_workload_type() -> None:
    assert infer_workload_type("Fix automation YAML in /config") == "ha"
    assert infer_workload_type("Run Gradle Android APK build") == "heavy_build_test"
    assert infer_workload_type("Debug Jellyfin reverse proxy") == "gateway_media"
    assert infer_workload_type("Benchmark Whisper on CUDA RTX") == "gpu"
    assert infer_workload_type("Explain status") == "quick"
    assert infer_workload_type("Add pagination helper function") == "general_code"
    assert infer_workload_type("anything", workload_type="gpu") == "gpu"
    assert infer_workload_type("anything", domain_hint="android") == "heavy_build_test"


def test_score_and_rank_candidates() -> None:
    oracle = {
        "id": "oracle",
        "name": "Oracle Gateway",
        "domains": ["gateway_media"],
        "tags": ["arm64_gateway"],
        "ram_free_mb": 3000,
        "cpu_load_pct": 80,
        "disk_free_gb": 40,
        "quota_pct": 70,
        "online": True,
        "active_tasks": 2,
    }
    dell_sleeping = {
        "id": "dell-worker",
        "name": "Dell Worker",
        "domains": ["heavy_build_test"],
        "ram_free_mb": 20000,
        "cpu_load_pct": 5,
        "disk_free_gb": 120,
        "quota_pct": 85,
        "online": False,
        "wake_supported": True,
    }
    gaming = {
        "id": "gaming-pc",
        "name": "Gaming PC",
        "domains": ["heavy_build_test", "gpu"],
        "tags": ["gaming"],
        "ram_free_mb": 24000,
        "cpu_load_pct": 5,
        "disk_free_gb": 200,
        "quota_pct": 100,
        "online": True,
    }
    exhausted = {
        "id": "tired-node",
        "domains": ["heavy_build_test"],
        "online": True,
        "quota_exhausted": True,
    }

    ranked = rank_candidates(
        [oracle, dell_sleeping, gaming, exhausted],
        "Run full pytest and docker build",
        auto_wake=True,
    )
    assert ranked["workload_type"] == "heavy_build_test"
    assert ranked["selected"] is not None
    assert ranked["selected"]["id"] == "dell-worker"
    assert ranked["selected"]["wake_required"] is True

    # Awake suitable peer beats sleeping peer
    dell_awake = dict(dell_sleeping, online=True)
    ranked_awake = rank_candidates(
        [dell_sleeping, dell_awake], "Run gradle build", auto_wake=True
    )
    assert ranked_awake["selected"]["id"] == "dell-worker"
    assert ranked_awake["selected"]["wake_required"] is False

    # Gaming node requires approval and is excluded unless explicitly targeted
    gaming_score = score_candidate(gaming, "gpu")
    assert gaming_score["approval_required"] is True
    assert gaming_score["eligible"] is False
    explicit = rank_candidates(
        [oracle, gaming], "Train pytorch model", target_node="gaming-pc"
    )
    assert explicit["selected"]["id"] == "gaming-pc"
    assert explicit["selected"]["approval_required"] is True

    # Thermal and battery penalties apply
    hot_bat = score_candidate(
        {
            "id": "laptop",
            "domains": ["general_code"],
            "online": True,
            "thermal_c": 85.0,
            "on_battery": True,
        },
        "general_code",
    )
    cool_ac = score_candidate(
        {
            "id": "laptop",
            "domains": ["general_code"],
            "online": True,
            "thermal_c": 45.0,
            "on_battery": False,
        },
        "general_code",
    )
    assert cool_ac["score"] - hot_bat["score"] == 20.0


def test_agent_supervisor_primitives() -> None:
    assert is_destructive_text("rm -rf /var/data") is True
    assert is_destructive_text("git push origin main --force") is True
    assert is_destructive_text("DROP TABLE users;") is True
    assert is_destructive_text("cat ~/.ssh/id_ed25519") is True
    assert is_destructive_text("git status && pytest -q") is False

    assert is_transient_error("HTTP 503 Service Unavailable") is True
    assert is_transient_error("ECONNRESET socket hang up") is True
    assert is_transient_error("SyntaxError: invalid syntax") is False

    assert is_context_overflow("413 Payload Too Large") is True
    assert is_context_overflow("context window exceeded") is True
    assert is_context_overflow("All tests passed") is False

    assert should_auto_compact(None) is False
    assert should_auto_compact(74.9) is False
    assert should_auto_compact(75.0) is True

    assert should_auto_reply_idle(None, 2000.0) is False
    assert should_auto_reply_idle(1000.0, 2799.0, idle_minutes=30.0) is False
    assert should_auto_reply_idle(1000.0, 2800.0, idle_minutes=30.0) is True

    tracker = RetryTracker()
    assert tracker.can_retry("job1", now_ts=100.0, max_retries=3, base_backoff=60.0)
    assert tracker.record_attempt("job1", now_ts=100.0) == 1
    assert not tracker.can_retry("job1", now_ts=159.0, max_retries=3, base_backoff=60.0)
    assert tracker.can_retry("job1", now_ts=160.0, max_retries=3, base_backoff=60.0)
    assert tracker.record_attempt("job1", now_ts=160.0) == 2
    assert not tracker.can_retry("job1", now_ts=279.0, max_retries=3, base_backoff=60.0)
    assert tracker.can_retry("job1", now_ts=280.0, max_retries=3, base_backoff=60.0)
    assert tracker.record_attempt("job1", now_ts=280.0) == 3
    assert not tracker.can_retry(
        "job1", now_ts=9999.0, max_retries=3, base_backoff=60.0
    )
    tracker.clear("job1")
    assert tracker.attempts("job1") == 0


def test_a2a_router_base_helpers() -> None:
    card = build_fleet_agent_card(
        name="fleet-router",
        description="HA Fleet A2A",
        url="https://example.com/a2a",
        version="2.0.0",
        peers=[
            {
                "id": "node-1",
                "name": "Node 1",
                "online": True,
                "url": "https://n1.example.com",
                "skills": [{"id": "ha", "name": "HA"}],
            },
            {
                "id": "node-2",
                "name": "Node 2",
                "online": False,
                "url": "https://n2.example.com",
                "skills": [{"id": "build", "name": "Build"}],
            },
        ],
    )
    assert card["protocolVersion"] == "0.2"
    assert card["metadata"]["fleet_size"] == 2
    assert card["metadata"]["online_peers"] == 1
    assert len(card["skills"]) == 2
    assert card["skills"][0]["peer"] == "node-1"

    best = orchestrate_a2a_results(
        [
            {"peer": "a", "ok": True, "score": 0.4, "result": "low"},
            {"peer": "b", "ok": True, "score": 0.9, "result": "high"},
            wrap_a2a_error("c", "timeout"),
        ],
        strategy="best",
    )
    assert best["ok"] is True
    assert best["result"] == "high"
    assert len(best["errors"]) == 1

    all_res = orchestrate_a2a_results(
        [
            {"peer": "a", "ok": True, "result": "ok1"},
            wrap_a2a_error("c", "down"),
        ],
        strategy="all",
    )
    assert all_res["ok"] is True
    assert all_res["succeeded_count"] == 1
    assert all_res["failed_count"] == 1

    none_ok = orchestrate_a2a_results([wrap_a2a_error("c", "down")], strategy="best")
    assert none_ok["ok"] is False
    assert none_ok["selected"] is None
