"""Regression tests for /autopilot hardening fixes (Wave 2)."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from unittest.mock import MagicMock, patch

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

import autopilot_compact  # noqa: E402
import autopilot_config  # noqa: E402
import autopilot_discovery  # noqa: E402
import autopilot_engine  # noqa: E402
import autopilot_git_ci  # noqa: E402
import autopilot_hooks  # noqa: E402
import autopilot_memory  # noqa: E402
import autopilot_quota  # noqa: E402
import autopilot_sanity  # noqa: E402
import mcp_autopilot_handlers  # noqa: E402


def test_parse_autopilot_args_comma_areas_and_domain_boundaries() -> None:
    spec = autopilot_config.parse_autopilot_args(
        "/autopilot 2h area:packages/faserf-agy-suite,packages/faserf-scrum-core Modernize code and neutralize fixture author uid"
    )
    assert spec["focus_areas"] == ["packages/faserf-agy-suite", "packages/faserf-scrum-core"]
    assert "optimizations" in spec["domains"] and "new-features" in spec["domains"]
    # Short aliases must not false-match substrings like neutral/fixture/author/uid, so defaults stay intact
    assert set(spec["domains"]) == set(autopilot_config.AUTOPILOT_DOMAINS)
    assert spec["explicit_domains"] is False


def test_automerge_uses_pr_view_status_check_rollup(tmp_path: Path) -> None:
    empty_proc = MagicMock(returncode=0, stdout=json.dumps({"statusCheckRollup": []}), stderr="")
    with patch.object(autopilot_git_ci, "_run", return_value=empty_proc) as mock_run:
        res = autopilot_git_ci.try_automerge_green_pr(
            tmp_path, 42, domain="bugs", lens_verdict="PASS", deploy_ok=True
        )
    assert res["ok"] is False and res["reason"] == "no_checks_reported"
    assert mock_run.call_args.args[0][1:3] == ["pr", "view"]

    ok_checks = MagicMock(
        returncode=0,
        stdout=json.dumps({"statusCheckRollup": [{"name": "ci", "conclusion": "SUCCESS"}]}),
        stderr="",
    )
    ok_merge = MagicMock(returncode=0, stdout="merged", stderr="")
    with patch.object(autopilot_git_ci, "_run", side_effect=[ok_checks, ok_merge]):
        res_ok = autopilot_git_ci.try_automerge_green_pr(
            tmp_path, 42, domain="bugs", lens_verdict="PASS", deploy_ok=True
        )
    assert res_ok["ok"] is True and res_ok["merged"] is True


def test_sanity_json_extraction_ignores_surrounding_braces() -> None:
    raw = 'Note: {ignore me} {"sanity_score": 0.91, "complexity_tier": "small", "estimated_files": 2} trailing {x}'
    parsed = autopilot_sanity._extract_json_dict(raw)
    assert parsed is not None and parsed["sanity_score"] == 0.91


def test_security_guidance_skips_top_level_tests_and_comment_triple_quotes(tmp_path: Path) -> None:
    (tmp_path / "tests").mkdir()
    (tmp_path / "tests" / "sample.py").write_text("eval('1')\n", encoding="utf-8")
    (tmp_path / "app.py").write_text('# """ not a docstring\neval("1")\n', encoding="utf-8")
    res = autopilot_discovery.scan_security_guidance(tmp_path)
    assert len(res) == 1
    assert res[0]["files"] == ["app.py"]


def test_compact_helpers_handle_scheme_and_missing_port(monkeypatch) -> None:
    monkeypatch.setenv("PORT", "not-a-number")
    monkeypatch.delenv("AGY_PORT", raising=False)
    assert autopilot_compact._default_api_port() == 7681
    assert autopilot_compact._ls_base_url("http://127.0.0.1:9999/") == "http://127.0.0.1:9999"
    assert autopilot_compact._ls_base_url("127.0.0.1:9999") == "http://127.0.0.1:9999"


def test_mcp_compact_missing_conv_id_returns_error() -> None:
    res = mcp_autopilot_handlers.handle_autopilot_mcp_tool("suite_autopilot_compact", {})
    assert res is not None and res["ok"] is False and res["error"] == "missing_conv_id"


def test_hooks_route_multiword_status_and_stop(tmp_path: Path) -> None:
    cfg = {"modules": {"autopilot": {"enabled": True}}}
    with patch.object(autopilot_hooks, "get_autopilot_status", return_value={"ok": True, "active": False}):
        out = autopilot_hooks.handle_pre_invocation_autopilot("/autopilot status --cwd .", {"cwd": str(tmp_path)}, cfg)
    assert out is not None and out.startswith("[AUTOPILOT STATUS]")

    with patch.object(autopilot_hooks, "stop_autopilot", return_value={"ok": True, "reason": "user_stopped"}):
        out2 = autopilot_hooks.handle_pre_invocation_autopilot("/autopilot stop --reason done", {"cwd": str(tmp_path)}, cfg)
    assert out2 is not None and out2.startswith("[AUTOPILOT STOPPED]")


def test_quota_local_fallback_skips_missing_email() -> None:
    env = autopilot_quota.evaluate_quota_envelope(
        mode="full",
        burn_floor_pct=2.0,
        self_node="dell",
        fleet_summary={},
        local_overview={"lowest_active_pct": 12.0, "accounts": [{"effective_pct": 50.0}, {"email": "a@example.com", "effective_pct": 1.5}, {"email": "b@example.com", "effective_pct": 40.0}]},
    )
    assert [a["email"] for a in env["ready_accounts"]] == ["b@example.com"]


def test_memory_learning_calls_existing_stats_tuning(tmp_path: Path) -> None:
    fake_stats = {"efficiency": {"tuning_suggestions": [{"id": "sug_1", "safe_auto": True}]}}
    with (
        patch("autopilot_memory.load_vector_config", return_value=MagicMock(is_db_configured=False, learn_lessons=False)),
        patch("stats_engine.compute_stats", return_value=fake_stats),
        patch("stats_engine.apply_tuning_suggestion", return_value={"ok": True}) as mock_apply,
    ):
        res = autopilot_memory.record_wave_learning(tmp_path, {"title": "t", "outcome": "completed"})
    assert res["tuning_applied"] is True
    mock_apply.assert_called_once_with("sug_1", time_range="7d")


def test_engine_resume_resets_stagnation_and_preserves_active_wave(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    sess = {
        "session_id": "ap_test",
        "repo_root": str(tmp_path),
        "repo_name": tmp_path.name,
        "status": "stopped",
        "stop_reason": "stagnation_circuit_breaker",
        "started_at": 1000,
        "deadline_ts": 1001,
        "target_duration_minutes": 60,
        "consecutive_no_progress": 3,
        "stagnation_limit": 3,
        "active_wave": {"wave_number": 1, "candidate": {"title": "In-flight fix", "domain": "bugs"}},
        "mode": "full",
        "burn_floor_pct": 1.0,
        "waves_completed": 0,
        "waves_failed": 0,
        "seen_titles": [],
        "history": [],
    }
    autopilot_engine._save_session(tmp_path, sess)
    with patch("autopilot_engine.evaluate_quota_envelope", return_value={"remaining_pct": 80.0, "band": "full_throttle", "fswarm_mode": "hybrid", "max_files_per_wave": 8, "recommended_action": "continue_host"}):
        res = autopilot_engine.start_autopilot(tmp_path, "/autopilot resume")
    assert res["ok"] is True and res["resumed"] is True
    assert res["session"]["consecutive_no_progress"] == 0
    assert res["next_wave"]["resumed_active_wave"] is True
    assert res["next_wave"]["wave"]["candidate"]["title"] == "In-flight fix"


def test_hooks_json_timeouts_and_third_party_heading_hierarchy() -> None:
    suite_root = SCRIPTS.parent
    hooks = json.loads((suite_root / "hooks.json").read_text(encoding="utf-8"))
    pre_timeout = hooks["faserf-agy-suite-pre-invocation"]["PreInvocation"][0]["timeout"]
    stop_timeout = hooks["faserf-agy-suite-stop-sync"]["Stop"][0]["timeout"]
    assert pre_timeout >= 10
    assert stop_timeout >= 15

    notices = (suite_root / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8").splitlines()
    seen_h2 = False
    for line in notices:
        if line.startswith("## "):
            seen_h2 = True
        elif line.startswith("### "):
            assert seen_h2, f"Heading skip before ## in THIRD_PARTY_NOTICES.md: {line}"


def test_fast_hook_skips_network_discovery_and_external_critic(tmp_path: Path) -> None:
    import time

    (tmp_path / ".git").mkdir()
    now = int(time.time())
    sess = {
        "session_id": "ap_fast",
        "repo_root": str(tmp_path),
        "repo_name": tmp_path.name,
        "status": "active",
        "stop_reason": "",
        "started_at": now,
        "updated_at": now,
        "min_end_ts": now + 3600,
        "deadline_ts": now + 7200,
        "target_duration_minutes": 120,
        "consecutive_no_progress": 0,
        "stagnation_limit": 3,
        "mode": "full",
        "burn_floor_pct": 1.0,
        "domains": ["bugs", "optimizations"],
        "waves_completed": 0,
        "waves_failed": 0,
        "seen_titles": [],
        "history": [],
        "last_quota": {"remaining_pct": 75.0, "band": "full_throttle", "fswarm_mode": "hybrid", "max_files_per_wave": 8, "recommended_action": "continue_host"},
    }
    autopilot_engine._save_session(tmp_path, sess)
    t0 = time.monotonic()
    with (
        patch("autopilot_engine.evaluate_quota_envelope", side_effect=AssertionError("should reuse cached quota")),
        patch("autopilot_engine.recall_repo_context", side_effect=AssertionError("should skip pgvector")),
        patch("autopilot_engine.discover_candidates", return_value=[{"id": "c1", "source": "static_scan", "domain": "bugs", "priority": "P1", "title": "Fix bug", "description": "d", "estimated_files": 1}]) as mock_disc,
        patch("autopilot_engine.evaluate_candidate_sanity", return_value={"approved": True, "sanity_score": 0.9, "complexity_tier": "small", "estimated_files": 1, "delivery_mode": "direct_main"}) as mock_san,
    ):
        res = autopilot_engine.next_autopilot_wave(tmp_path, fast_hook=True)
    elapsed = time.monotonic() - t0
    assert res["action"] == "execute_wave"
    assert elapsed < 1.0
    assert mock_disc.call_args.kwargs["include_ci"] is False
    assert mock_disc.call_args.kwargs["include_scrum"] is False
    assert mock_san.call_args.kwargs["use_external_critic"] is False


def test_start_autopilot_returns_taint_free_env_bootstrap(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    with (
        patch("autopilot_engine.bootstrap_infisical_secrets", return_value={"ok": True, "source": "mcphub_infisical", "resolved_keys": ["TOKEN_A"], "missing_keys": ["TOKEN_B"]}),
        patch("autopilot_engine.evaluate_quota_envelope", return_value={"remaining_pct": 80.0, "band": "full_throttle", "fswarm_mode": "hybrid", "max_files_per_wave": 8, "recommended_action": "continue_host"}),
        patch("autopilot_engine.recall_repo_context", return_value={"hits": [], "pinned": []}),
        patch("autopilot_engine.next_autopilot_wave", return_value={"ok": True, "action": "idle_wait", "reason": "none"}),
    ):
        res = autopilot_engine.start_autopilot(tmp_path, "/autopilot 1h bugs")
    assert "secrets" not in res
    assert "secrets_status" not in res["session"]
    assert res["env_bootstrap"] == {"ok": True, "source": "mcphub_infisical", "resolved_count": 1, "missing_count": 1}


def test_hooks_prevent_resume_resurrection_on_continuation_and_active_same_conv(tmp_path: Path) -> None:
    cfg = {"modules": {"autopilot": {"enabled": True}}}
    stopped_sess = {"status": "stopped", "session_id": "ap_s", "conversation_id": "conv-1"}
    with (
        patch.object(autopilot_hooks, "load_autopilot_session", return_value=stopped_sess),
        patch.object(autopilot_hooks, "start_autopilot") as mock_start,
    ):
        assert autopilot_hooks.handle_pre_invocation_autopilot(
            "/autopilot resume", {"cwd": str(tmp_path), "conversationId": "conv-1", "invocationNum": 2}, cfg
        ) is None
        mock_start.assert_not_called()

    active_sess = {"status": "active", "session_id": "ap_a", "conversation_id": "conv-1"}
    with (
        patch.object(autopilot_hooks, "load_autopilot_session", return_value=active_sess),
        patch.object(autopilot_hooks, "start_autopilot") as mock_start,
    ):
        assert autopilot_hooks.handle_pre_invocation_autopilot(
            "/autopilot resume", {"cwd": str(tmp_path), "conversationId": "conv-1", "invocationNum": 0}, cfg
        ) is None
        mock_start.assert_not_called()

    with (
        patch.object(autopilot_hooks, "load_autopilot_session", return_value=stopped_sess),
        patch.object(autopilot_hooks, "start_autopilot", return_value={"ok": True, "session": active_sess, "quota": {}, "next_wave": {"action": "idle_wait", "reason": "none"}}) as mock_start,
    ):
        out = autopilot_hooks.handle_pre_invocation_autopilot(
            "/autopilot resume", {"cwd": str(tmp_path), "conversationId": "conv-1", "invocationNum": "bad"}, cfg
        )
        assert out is not None and "ap_a" in out
        mock_start.assert_called_once()


