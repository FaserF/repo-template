"""Unit tests for /autopilot, /quota-burn, Infisical secrets, quota bands, sanity gate, and auto-compact."""

from __future__ import annotations

import json
import os
import sys
from pathlib import Path
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

import autopilot_compact  # noqa: E402
import autopilot_config  # noqa: E402
import autopilot_engine  # noqa: E402
import autopilot_git_ci  # noqa: E402
import autopilot_hooks  # noqa: E402
import autopilot_memory  # noqa: E402
import autopilot_quota  # noqa: E402
import autopilot_sanity  # noqa: E402
import autopilot_secrets  # noqa: E402


def test_parse_autopilot_args_variants() -> None:
    bare = autopilot_config.parse_autopilot_args("/autopilot")
    assert bare["mode"] == "full"
    assert bare["min_duration_minutes"] == 60
    assert bare["target_duration_minutes"] == 120
    assert bare["adaptive_extend"] is True
    assert "security" in bare["domains"] and "new-features" in bare["domains"]

    focused = autopilot_config.parse_autopilot_args("/autopilot 4h sicherheit ui --no-deploy")
    assert focused["target_duration_minutes"] == 240
    assert focused["adaptive_extend"] is False
    assert focused["domains"] == ["security", "ui-ux"]
    assert focused["dev_deploy_mode"] == "off"

    drain = autopilot_config.parse_autopilot_args("/quota-burn bugs")
    assert drain["mode"] == "drain"
    assert drain["min_duration_minutes"] == 0
    assert drain["domains"] == ["bugs"]

    stop = autopilot_config.parse_autopilot_args("/autopilot stop")
    assert stop["action"] == "stop"


def test_ultra_quota_bands_last_percent_pacing() -> None:
    b_full = autopilot_quota.classify_quota_band(56.5, mode="full", burn_floor_pct=1.0)
    assert b_full["band"] == "full_throttle" and b_full["max_files_per_wave"] == 8 and not b_full["paid_credit_burn_allowed"]

    b_focus = autopilot_quota.classify_quota_band(12.0, mode="full", burn_floor_pct=1.0)
    assert b_focus["band"] == "focused_waves" and b_focus["max_files_per_wave"] == 4

    b_close = autopilot_quota.classify_quota_band(5.2, mode="full", burn_floor_pct=1.0)
    assert b_close["band"] == "topic_closing" and b_close["max_files_per_wave"] == 2 and b_close["external_offload_target_pct"] == 90

    b_floor_full = autopilot_quota.classify_quota_band(0.8, mode="full", burn_floor_pct=1.0)
    assert b_floor_full["band"] == "zero_host_or_rotate" and b_floor_full["fswarm_mode"] == "zero_host_dag"

    b_floor_drain = autopilot_quota.classify_quota_band(0.8, mode="drain", burn_floor_pct=1.0)
    assert b_floor_drain["recommended_action"] == "drain_complete" and b_floor_drain["max_files_per_wave"] == 0


def test_infisical_secret_bootstrap_never_leaks_values() -> None:
    fake_secret = "super-secret-value-xyz-999"
    fake_resp = {
        "ok": True,
        "result": {
            "content": [{"type": "text", "text": json.dumps({"secrets": [{"secretKey": "CEVLON_SCRUM_TOKEN", "secretValue": fake_secret}]})}]
        },
    }
    os.environ.pop("CEVLON_SCRUM_TOKEN", None)
    try:
        with patch("mcphub_proxy.call_mcphub_tool", return_value=fake_resp):
            meta = autopilot_secrets.bootstrap_infisical_secrets(("CEVLON_SCRUM_TOKEN",), project_id="proj-123")
        assert meta["ok"] is True
        assert meta["resolved_keys"] == ["CEVLON_SCRUM_TOKEN"]
        assert fake_secret not in json.dumps(meta)
        assert os.environ.get("CEVLON_SCRUM_TOKEN") == fake_secret
    finally:
        os.environ.pop("CEVLON_SCRUM_TOKEN", None)


def test_sanity_gate_and_delivery_mode_policy(tmp_path: Path) -> None:
    assert autopilot_sanity.classify_delivery_mode(domain="bugs", complexity_tier="small", estimated_files=2) == "direct_main"
    assert autopilot_sanity.classify_delivery_mode(domain="security", complexity_tier="medium", estimated_files=8) == "branch_pr_automerge"
    assert autopilot_sanity.classify_delivery_mode(domain="new-features", complexity_tier="small_medium", estimated_files=3) == "branch_pr_review"
    assert autopilot_sanity.classify_delivery_mode(domain="new-features", complexity_tier="complex_epic", estimated_files=14) == "board_proposal_only"

    bad = autopilot_sanity.evaluate_candidate_sanity(
        {"title": "Rewrite entire backend framework", "domain": "optimizations", "source": "static_scan", "estimated_files": 20},
        tmp_path,
        use_external_critic=False,
    )
    assert bad["approved"] is False and bad["sanity_score"] < 0.70

    epic = autopilot_sanity.evaluate_candidate_sanity(
        {"title": "Add telemetry delta sync epic", "domain": "new-features", "source": "roadmap_analysis", "complexity_hint": "complex_epic", "estimated_files": 10},
        tmp_path,
        use_external_critic=False,
    )
    assert epic["approved"] is True and epic["delivery_mode"] == "board_proposal_only"


def test_automerge_blocks_new_features_and_failed_lens(tmp_path: Path) -> None:
    r1 = autopilot_git_ci.try_automerge_green_pr(tmp_path, 42, domain="new-features", lens_verdict="PASS", deploy_ok=True)
    assert r1["merged"] is False and r1["reason"] == "new_feature_requires_human_merge"

    r2 = autopilot_git_ci.try_automerge_green_pr(tmp_path, 42, domain="bugs", lens_verdict="ISSUES", deploy_ok=True)
    assert r2["merged"] is False and r2["reason"] == "lens_verdict_ISSUES"

    r3 = autopilot_git_ci.try_automerge_green_pr(tmp_path, 42, domain="bugs", lens_verdict="PASS", deploy_ok=False)
    assert r3["merged"] is False and r3["reason"] == "dev_deploy_not_green"


def test_rollback_wave_files_only_removes_explicit_untracked(tmp_path: Path) -> None:
    (tmp_path / "keep.txt").write_text("keep", encoding="utf-8")
    (tmp_path / "bad.txt").write_text("bad", encoding="utf-8")
    res = autopilot_git_ci.rollback_wave_files(tmp_path, [], ["bad.txt", "../outside.txt"])
    assert res["ok"] is True
    assert not (tmp_path / "bad.txt").exists()
    assert (tmp_path / "keep.txt").exists()


def test_memory_dedup_and_engine_lifecycle(tmp_path: Path) -> None:
    assert autopilot_memory.is_semantically_duplicate("Cevlon", "Fix focus ring crash", ["Fix focus ring crash"], check_pg=False) is True
    assert autopilot_memory.is_semantically_duplicate("Cevlon", "Pin GitHub Actions SHA", ["Fix focus ring crash"], check_pg=False) is False

    (tmp_path / ".git").mkdir()
    with (
        patch("autopilot_engine.bootstrap_infisical_secrets", return_value={"ok": True, "source": "env", "resolved_keys": [], "missing_keys": []}),
        patch("autopilot_engine.evaluate_quota_envelope", return_value={"band": "topic_closing", "remaining_pct": 5.2, "max_files_per_wave": 2, "fswarm_mode": "hybrid", "recommended_action": "close_topic_fast"}),
        patch("autopilot_engine.recall_repo_context", return_value={"ok": True, "hits": [], "pinned": []}),
        patch("autopilot_engine.discover_candidates", return_value=[{"id": "c1", "source": "roadmap_analysis", "domain": "new-features", "priority": "P2", "title": "Epic feature", "description": "Spec", "files": [], "estimated_files": 8, "complexity_hint": "complex_epic"}]),
        patch("autopilot_engine._sync_scrum_proposal", return_value={"ok": True, "task": {"issue_key": "CEV-99"}}),
        patch("autopilot_engine._notify_telegram", return_value={"ok": True}),
        patch("autopilot_engine.record_wave_learning", return_value={"ok": True, "pg_written": 1}),
    ):
        st = autopilot_engine.start_autopilot(tmp_path, "/autopilot --dry-run", conversation_id="conv-1")
        assert st["ok"] is True and st["next_wave"]["action"] == "execute_wave"
        assert st["next_wave"]["wave"]["delivery_mode"] == "board_proposal_only"

        done = autopilot_engine.complete_autopilot_wave(tmp_path, {"outcome": "completed", "design_spec_md": "## Epic Spec"})
        assert done["ok"] is True and done["waves_completed"] == 1
        assert done["actions"]["proposal"]["ok"] is True

        stopped = autopilot_engine.stop_autopilot(tmp_path, reason="completed")
        assert stopped["ok"] is True and (tmp_path / ".quotanap" / "handoff.json").is_file()


def test_pre_invocation_and_stop_hooks(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    with (
        patch("autopilot_hooks.start_autopilot", return_value={"ok": True, "session": {"session_id": "ap_1", "mode": "full"}, "env_bootstrap": {"source": "env", "resolved_count": 0}, "quota": {"remaining_pct": 50, "band": "full_throttle"}, "memory_hits": 2, "next_wave": {"action": "execute_wave", "wave": {"wave_number": 1, "candidate": {"domain": "bugs", "priority": "P1", "title": "Fix crash"}, "sanity": {"complexity_tier": "small", "sanity_score": 0.9}, "delivery_mode": "direct_main", "execution_backend": "subagent", "max_files": 2}}}),
    ):
        msg = autopilot_hooks.handle_pre_invocation_autopilot("/autopilot", {"cwd": str(tmp_path)}, {"modules": {"autopilot": {"enabled": True}}})
        assert msg is not None and "AUTOPILOT WAVE #1" in msg and "ZERO user questions" in msg

    with (
        patch("autopilot_hooks.load_autopilot_session", return_value={"status": "active", "session_id": "ap_1", "max_turn_waves": 2, "repo_name": "Cevlon"}),
        patch("autopilot_hooks.next_autopilot_wave", return_value={"action": "execute_wave", "wave": {"wave_number": 2, "candidate": {"domain": "security", "priority": "P1", "title": "Pin action"}, "sanity": {"complexity_tier": "small", "sanity_score": 0.92}, "delivery_mode": "direct_main", "execution_backend": "subagent", "max_files": 2}, "quota": {"remaining_pct": 40, "band": "full_throttle"}}),
    ):
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation({"cwd": str(tmp_path), "executionNum": 0}, suite_cfg={"modules": {"autopilot": {"enabled": True}}}, live_discovery=True)
        assert cont is not None and cont["decision"] == "continue" and "WAVE #2" in cont["reason"]


def test_autonomous_idle_compact_dry_run(tmp_path: Path) -> None:
    with (
        patch("autopilot_compact.suite_data_dir", return_value=tmp_path),
        patch("autopilot_compact._run_cli_compact", return_value={"ok": True, "method": "agy_cli", "exit_code": 0, "stdout": "preview"}),
    ):
        res = autopilot_compact.compact_conversation_when_idle("conv-test-123", dry_run=True, wait_timeout_s=0)
        assert res["ok"] is True and res["dry_run"] is True
        assert (tmp_path / "compact-watch" / "conv-test-123.result.json").is_file()


def test_cli_help_has_no_percent_format_crash() -> None:
    import subprocess

    cli_script = SCRIPTS / "autopilot_cli.py"
    for args in (["--help"], ["start", "--help"], ["drain", "--help"]):
        res = subprocess.run([sys.executable, str(cli_script), *args], capture_output=True, text=True, check=False)
        assert res.returncode == 0, f"{args} failed: {res.stderr}"


def test_focus_area_parsing_and_security_guidance(tmp_path: Path) -> None:
    import autopilot_discovery

    parsed = autopilot_config.parse_autopilot_args("/autopilot area:scrum module:web/src/components/media 3h modernize")
    assert parsed["deep_focus_mode"] is True
    assert parsed["focus_areas"] == ["scrum", "web/src/components/media"]
    assert parsed["target_duration_minutes"] == 180
    assert "area:scrum" not in parsed["custom_instructions"]

    src_dir = tmp_path / "web" / "src"
    src_dir.mkdir(parents=True)
    (src_dir / "bad.tsx").write_text("el.innerHTML = userInput;\n", encoding="utf-8")
    (src_dir / "bad.test.tsx").write_text("el.innerHTML = testInput;\n", encoding="utf-8")
    findings = autopilot_discovery.scan_security_guidance(tmp_path, focus_areas=["web"])
    assert len(findings) == 1
    assert findings[0]["domain"] == "security"
    assert "web/src/bad.tsx:1" in findings[0]["description"]
    assert "bad.test.tsx" not in findings[0]["description"]

    slots = autopilot_discovery._collect_feature_proposal_slot(tmp_path, parsed)
    assert any(s["id"].startswith("focus:modernize:") and s["domain"] == "optimizations" for s in slots)
    assert any(s["id"].startswith("focus:feature:") and s["domain"] == "new-features" for s in slots)


def test_autopilot_telemetry_stats_and_cli_mcp(tmp_path: Path) -> None:
    import autopilot_telemetry
    import mcp_autopilot_handlers
    import stats_cli
    import stats_engine
    import telemetry_pg_sync
    import telemetry_store

    (tmp_path / ".git").mkdir()
    cand_ok = {"id": "c1", "source": "static_scan", "domain": "bugs", "priority": "P1", "title": "Fix bug A", "description": "Safe fix", "files": ["a.py"], "estimated_files": 1}
    cand_bad = {"id": "c2", "source": "roadmap_analysis", "domain": "new-features", "priority": "P2", "title": "Rewrite entire app", "description": "rewrite entire codebase", "files": ["a.py"], "estimated_files": 20}
    with (
        patch("telemetry_store.suite_data_dir", return_value=tmp_path),
        patch("config_store.suite_data_dir", return_value=tmp_path),
        patch("autopilot_engine.bootstrap_infisical_secrets", return_value={"ok": True, "source": "env", "resolved_keys": []}),
        patch("autopilot_engine.evaluate_quota_envelope", return_value={"remaining_pct": 80.0, "band": "full_throttle", "fswarm_mode": "hybrid", "max_files_per_wave": 6, "recommended_action": "continue", "ready_accounts": []}),
        patch("autopilot_engine.recall_repo_context", return_value={"hits": [], "pinned": []}),
        patch("autopilot_engine.discover_candidates", return_value=[cand_bad, cand_ok]),
        patch("autopilot_engine.run_safe_dev_deploy", return_value={"ok": True, "mode": "ephemeral_smoke"}),
        patch("autopilot_engine.record_wave_learning", return_value={"ok": True}),
        patch("autopilot_engine._notify_telegram", return_value={"ok": True}),
    ):
        st = autopilot_engine.start_autopilot(tmp_path, "/autopilot --dry-run", conversation_id="conv-stats")
        assert st["ok"] is True and st["next_wave"]["action"] == "execute_wave"
        assert st["next_wave"]["wave"]["candidate"]["id"] == "c1"

        done1 = autopilot_engine.complete_autopilot_wave(
            tmp_path,
            {"outcome": "completed", "summary": "Fixed bug", "input_tokens": 1200, "output_tokens": 300, "saved_tokens": 2000, "quota_delta_pct": 1.5},
        )
        assert done1["ok"] is True and done1["stats"]["waves_completed"] == 1
        assert done1["stats"]["sanity_rejected"] == 1

        # Second wave fails with rollback
        nx2 = autopilot_engine.next_autopilot_wave(tmp_path)
        assert nx2["action"] == "execute_wave"
        with patch("autopilot_engine.rollback_wave_files", return_value={"restored": ["a.py"], "removed": [], "errors": []}):
            done2 = autopilot_engine.complete_autopilot_wave(tmp_path, {"outcome": "failed", "error_msg": "pytest failed", "touched_files": ["a.py"]})
        assert done2["ok"] is True and done2["stats"]["rollbacks"] == 1

        stopped = autopilot_engine.stop_autopilot(tmp_path, reason="duration_complete")
        assert stopped["ok"] is True and stopped["stats"]["waves_failed"] == 1

        status = autopilot_engine.get_autopilot_status(tmp_path)
        assert status["stats"]["waves_total"] == 2

        stats = stats_engine.compute_stats(time_range="24h", view="autopilot", category="autopilot", include_external=False)
        ap = stats["autopilot"]
        assert ap["sessions"]["started"] == 1 and ap["sessions"]["stopped"] == 1
        assert ap["waves"]["completed"] == 1 and ap["waves"]["failed"] == 1
        assert ap["sanity"]["rejected"] == 2 and ap["sanity"]["approved"] == 2
        assert ap["actions"]["rollbacks"] == 1
        assert ap["tokens"]["saved_tokens"] == 2000
        assert stats["savings"]["by_source"]["autopilot"]["saved_tokens"] == 2000
        assert any(i["code"] == "autopilot_wave_failures" for i in stats["efficiency"]["insights"])

        tbl = stats_cli.format_table(stats, view="autopilot")
        assert "Autopilot" in tbl and "RB: 1" in tbl
        md = stats_cli.format_markdown(stats)
        assert "**Autopilot:**" in md

        mcp_res = mcp_autopilot_handlers.handle_autopilot_mcp_tool("suite_autopilot_stats", {"range": "24h"})
        assert mcp_res is not None and mcp_res["autopilot"]["waves"]["completed"] == 1

        # Verify PG row builder produces redacted metric-only tuple for autopilot events
        evs = telemetry_store.query_events(category="autopilot", limit=5)
        assert len(evs) > 0
        row = telemetry_pg_sync._build_pg_row(evs[0], "test-node")
        assert row[3] == "autopilot"
        assert autopilot_telemetry.summarize_session_stats(stopped["session"])["rollbacks"] == 1


def test_resolve_gh_binary_and_skip_disabled_and_pivot_continue(tmp_path: Path, monkeypatch) -> None:
    import time

    import autopilot_discovery
    import autopilot_git_ci

    assert autopilot_config.DEFAULT_AUTOPILOT_CONFIG["max_turn_waves"] == 25

    fake_gh = tmp_path / "custom-gh"
    fake_gh.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
    fake_gh.chmod(0o755)
    monkeypatch.setenv("GH_BIN", str(fake_gh))
    assert autopilot_git_ci.resolve_gh_binary() == str(fake_gh)
    monkeypatch.delenv("GH_BIN", raising=False)
    resolved = autopilot_git_ci.resolve_gh_binary()
    assert resolved and "plugin_cli_shims" not in resolved

    for seg in ("skills.disabled/demo", ".disabled/foo", ".cache/x", ".faserf-swarm/y", ".quotanap/z", "vendor/v", "coverage/c"):
        d = tmp_path / seg
        d.mkdir(parents=True)
        (d / "bad.js").write_text("el.innerHTML = x;\n", encoding="utf-8")
    assert autopilot_discovery.scan_security_guidance(tmp_path) == []

    future_ts = int(time.time()) + 3600
    (tmp_path / ".git").mkdir()
    with (
        patch("autopilot_hooks.load_autopilot_session", return_value={"status": "active", "session_id": "ap_piv", "max_turn_waves": 25, "deadline_ts": future_ts, "consecutive_no_progress": 0, "stagnation_limit": 3, "repo_name": "repo-template"}),
        patch("autopilot_hooks.next_autopilot_wave", return_value={"action": "idle_wait", "reason": "below_min_duration_no_candidates"}),
    ):
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation({"cwd": str(tmp_path), "executionNum": 2}, suite_cfg={"modules": {"autopilot": {"enabled": True}}}, live_discovery=True)
        assert cont is not None and cont["decision"] == "continue"
        assert "AUTOPILOT PIVOT" in cont["reason"]
        assert "grill-me" in cont["reason"]


def test_no_session_wipe_and_zero_wave_score_and_compact_skip(tmp_path: Path) -> None:
    import autopilot_compact
    import autopilot_telemetry

    (tmp_path / ".git").mkdir()
    with (
        patch("autopilot_hooks.load_autopilot_session", return_value={"status": "active", "session_id": "ap_keep", "conversation_id": "conv-9"}),
        patch("autopilot_hooks.start_autopilot") as mock_start,
    ):
        res = autopilot_hooks.handle_pre_invocation_autopilot("/autopilot 2h bugs", {"cwd": str(tmp_path), "conversationId": "conv-9"}, {"modules": {"autopilot": {"enabled": True}}})
        assert res is None
        mock_start.assert_not_called()

    # Stopped session with same conversation_id + command must NOT auto-restart on re-read USER_INPUT
    with (
        patch("autopilot_hooks.load_autopilot_session", return_value={"status": "stopped", "session_id": "ap_done", "conversation_id": "conv-9", "command": "/autopilot"}),
        patch("autopilot_hooks.start_autopilot") as mock_start,
    ):
        res_stopped = autopilot_hooks.handle_pre_invocation_autopilot("/autopilot", {"cwd": str(tmp_path), "conversationId": "conv-9"}, {"modules": {"autopilot": {"enabled": True}}})
        assert res_stopped is None
        mock_start.assert_not_called()

    # Zero waves must NOT score 100/100 (A)
    stats0 = autopilot_telemetry.compute_autopilot_stats([{"category": "autopilot", "action": "session_start", "ok": True, "status": "ok"}])
    assert stats0["efficiency_score"] == 0 and stats0["grade"] == "N/A"

    # Compact skipping recently modified conversation must set skipped=True
    with patch("autopilot_compact.subprocess.run") as mock_run, patch("autopilot_compact.shutil.which", return_value="/usr/bin/agy"):
        mock_run.return_value = type("CP", (), {"returncode": 0, "stdout": "No conversations to compact.\nSkipping 1 conversation(s) modified in the last 10m0s.\n", "stderr": ""})()
        cres = autopilot_compact._run_cli_compact("conv-9", dry_run=False)
        assert cres["ok"] is True and cres["skipped"] is True and cres["skip_reason"] == "recently_modified"


def test_fast_stop_hook_area_csv_quota_fallback_and_cli_session_guard(tmp_path: Path) -> None:
    import time

    import autopilot_quota

    # 1. Comma-separated area: lists must parse ALL areas into focus_areas
    parsed = autopilot_config.parse_autopilot_args("/autopilot 2h area:packages/faserf-agy-suite,packages/faserf-scrum-core Modernize code")
    assert parsed["focus_areas"] == ["packages/faserf-agy-suite", "packages/faserf-scrum-core"]
    assert "packages/faserf-scrum-core" not in parsed["custom_instructions"]

    # 2. Fast-path Stop hook must NOT call next_autopilot_wave (zero network timeout risk)
    future_ts = int(time.time()) + 3600
    (tmp_path / ".git").mkdir()
    base_sess = {
        "status": "active",
        "session_id": "ap_fast",
        "max_turn_waves": 25,
        "deadline_ts": future_ts,
        "consecutive_no_progress": 0,
        "stagnation_limit": 3,
        "repo_name": "repo-template",
        "focus_areas": ["packages/faserf-agy-suite"],
        "last_quota": {"remaining_pct": 88.5, "band": "full_throttle"},
    }
    with (
        patch("autopilot_hooks.load_autopilot_session", return_value=base_sess),
        patch("autopilot_hooks.next_autopilot_wave") as mock_next,
    ):
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation(
            {"cwd": str(tmp_path), "executionNum": 1},
            suite_cfg={"modules": {"autopilot": {"enabled": True}}},
        )
        assert cont is not None and cont["decision"] == "continue"
        assert "AUTOPILOT CONTINUE" in cont["reason"]
        assert "88.5%" in cont["reason"]
        mock_next.assert_not_called()

    # 3. Cached quota fallback preserves remaining_pct when live sources return None
    qenv = autopilot_quota.evaluate_quota_envelope(
        mode="full",
        fleet_summary={},
        local_overview={"lowest_active_pct": None, "best_available_pct": None, "accounts": []},
        fallback_quota={"remaining_pct": 91.2, "quota_exhausted": False, "active_account": "user@example.com"},
    )
    assert qenv["source"] == "cached_fallback"
    assert qenv["remaining_pct"] == 91.2
    assert qenv["band"] == "full_throttle"

    # 4. CLI-started session (empty conversation_id) must NOT be wiped; backfill conversation_id instead
    cli_sess = {"status": "active", "session_id": "ap_cli", "conversation_id": ""}
    with (
        patch("autopilot_hooks.load_autopilot_session", return_value=cli_sess),
        patch("autopilot_hooks._save_session") as mock_save,
        patch("autopilot_hooks.start_autopilot") as mock_start,
    ):
        res = autopilot_hooks.handle_pre_invocation_autopilot(
            "/autopilot 2h bugs",
            {"cwd": str(tmp_path), "conversationId": "conv-42"},
            {"modules": {"autopilot": {"enabled": True}}},
        )
        assert res is None
        assert cli_sess["conversation_id"] == "conv-42"
        mock_save.assert_called_once()
        mock_start.assert_not_called()
