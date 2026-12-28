"""Regression tests for hybrid compaction, debounce, focus-first discovery, quota cache, and timer cooldown."""

from __future__ import annotations

import json
import os
import sys
import time
from pathlib import Path
from unittest.mock import patch

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))


def test_hybrid_compact_and_prune(tmp_path: Path) -> None:
    import autopilot_compact

    cdir = tmp_path / "compact-watch"
    cdir.mkdir()
    old_f = cdir / "old-conv.json"
    fresh_f = cdir / "fresh-conv.json"
    old_f.write_text("{}", encoding="utf-8")
    fresh_f.write_text("{}", encoding="utf-8")
    old_ts = time.time() - (9 * 86400)
    os.utime(old_f, (old_ts, old_ts))
    with patch("autopilot_compact.suite_data_dir", return_value=tmp_path):
        assert autopilot_compact.prune_compact_watch_dir(max_age_days=7) == 1
        assert not old_f.exists() and fresh_f.exists()
        with (
            patch(
                "autopilot_compact._run_headless_slash_compact",
                return_value={"ok": True, "skipped": False, "method": "headless_slash_compact", "status_code": 200},
            ),
            patch("autopilot_compact._run_cli_compact") as mock_cli,
            patch("autopilot_telemetry.record_autopilot_event") as mock_rec,
        ):
            r_ok = autopilot_compact.compact_conversation_when_idle(
                "conv-h1", cwd=str(tmp_path), wait_timeout_s=0, preserve_text="Preserve: x"
            )
            assert r_ok["ok"] is True and r_ok["skipped"] is False
            assert r_ok["compact"]["method"] == "headless_slash_compact"
            mock_cli.assert_not_called()
            assert mock_rec.call_args.kwargs["status"] == "ok" and mock_rec.call_args.kwargs["wasted_ms"] == 0
        with (
            patch("autopilot_compact._run_headless_slash_compact", return_value={"ok": False, "error": "conn_refused"}),
            patch("autopilot_compact._transcript_age_s", return_value=45.0),
            patch("autopilot_compact._run_cli_compact") as mock_cli,
            patch("autopilot_telemetry.record_autopilot_event") as mock_rec,
        ):
            r_sk = autopilot_compact.compact_conversation_when_idle("conv-h2", cwd=str(tmp_path), wait_timeout_s=0)
            assert r_sk["ok"] is True and r_sk["skipped"] is True
            assert r_sk["compact"]["skip_reason"] == "recently_modified_preflight"
            mock_cli.assert_not_called()
            assert mock_rec.call_args.kwargs["status"] == "skipped" and mock_rec.call_args.kwargs["wasted_ms"] == 0


def test_compaction_watch_debounce(tmp_path: Path) -> None:
    import hook_compaction_watch

    cdir = tmp_path / "compact-watch"
    cdir.mkdir()
    tp = tmp_path / "transcript.jsonl"
    tp.write_text("x" * (600 * 1024), encoding="utf-8")
    (cdir / "conv-db.result.json").write_text(
        json.dumps({"skipped": True, "ts": int(time.time()) - 60, "compact": {"skip_reason": "recently_modified"}}),
        encoding="utf-8",
    )
    with (
        patch("hook_compaction_watch.suite_data_dir", return_value=tmp_path),
        patch("autopilot_compact.spawn_idle_compact") as mock_sp,
    ):
        hw = hook_compaction_watch.evaluate_compaction_watch(
            {"conversationId": "conv-db", "transcriptPath": str(tp), "cwd": str(tmp_path)},
            cfg={"modules": {"guardrails": {"compaction_watch_enabled": True, "compaction_threshold_kb": 550, "auto_compact_headless": True}}},
        )
        assert hw.get("injectSteps") and "debounced" in hw["injectSteps"][0]["systemMessage"]["systemMessage"].lower()
        mock_sp.assert_not_called()


def test_focus_first_discovery_deprioritizes_renovate(tmp_path: Path) -> None:
    import autopilot_discovery

    renovate_pr = {
        "id": "pr:55",
        "source": "pr_review",
        "domain": "bugs",
        "priority": "P0",
        "title": "Remediate PR #55: fix(deps): update habluetooth",
        "description": "dep bump",
        "files": [],
        "branch": "renovate/habluetooth-10.x",
    }
    focus_pr = {
        "id": "pr:67",
        "source": "pr_review",
        "domain": "bugs",
        "priority": "P0",
        "title": "Remediate PR #67: fix packages/faserf-agy-suite hooks",
        "description": "focus pr",
        "files": ["packages/faserf-agy-suite/scripts/autopilot_hooks.py"],
        "branch": "autopilot/fix",
    }
    main_ci = {
        "id": "ci:1",
        "source": "ci_failure",
        "domain": "bugs",
        "priority": "P0",
        "title": "Fix main CI",
        "description": "main broken",
        "files": [],
        "branch": "main",
    }
    with (
        patch("autopilot_discovery.inspect_ci_and_pr_feedback", return_value=[renovate_pr, focus_pr, main_ci]),
        patch("autopilot_discovery._collect_scrum_candidates", return_value=[]),
        patch("autopilot_discovery.scan_security_guidance", return_value=[]),
        patch("autopilot_discovery._collect_static_candidates", return_value=[]),
    ):
        ranked = autopilot_discovery.discover_candidates(
            tmp_path,
            {"domains": ["security", "bugs", "optimizations", "new-features"], "focus_areas": ["packages/faserf-agy-suite"]},
            {"max_files_per_wave": 8, "band": "full_throttle"},
            include_ci=True,
            include_scrum=False,
        )
        ids = [c["id"] for c in ranked]
        assert ids.index("ci:1") < ids.index("focus:modernize:packages/faserf-agy-suite")
        assert ids.index("pr:67") < ids.index("focus:modernize:packages/faserf-agy-suite")
        assert ids.index("focus:modernize:packages/faserf-agy-suite") < ids.index("pr:55")


def test_self_node_quota_cache_timer_cooldown_and_cli_help(tmp_path: Path) -> None:
    import autopilot_hooks
    import autopilot_quota
    import suite_cli_parser
    import unified_quota

    fleet_sample = {
        "accounts": [{"email": "a@example.com", "gemini_5h_remaining_pct": 84.0, "gemini_weekly_remaining_pct": 90.0, "tos_healthy": True}],
        "nodes": [{"node": "dell", "active_account": "a@example.com"}],
    }
    with (
        patch("autopilot_quota.suite_data_dir", return_value=tmp_path),
        patch("unified_quota.suite_data_dir", return_value=tmp_path),
        patch("autopilot_quota.detect_local_topology", return_value={"agy_node": "dell"}),
        patch("autopilot_quota.collect_quota_overview", return_value={"lowest_active_pct": None, "best_available_pct": None, "accounts": []}),
    ):
        autopilot_quota._persist_fleet_quota_cache(fleet_sample)
        q_res = autopilot_quota.evaluate_quota_envelope(mode="full", fleet_summary={})
        assert q_res["self_node"] == "dell" and q_res["source"] == "fleet_quota_cache" and q_res["remaining_pct"] == 84.0
        lc = unified_quota._read_local_quota_cache()
        assert lc["ok"] is True and lc["data"]["accounts"][0]["email"] == "a@example.com"

    future_ts = int(time.time()) + 3600
    (tmp_path / ".git").mkdir()
    sched_tp = tmp_path / "sched.jsonl"
    sched_tp.write_text(
        json.dumps({"type": "PLANNER_RESPONSE", "tool_calls": [{"name": "schedule", "args": {"DurationSeconds": 90}}]}) + "\n",
        encoding="utf-8",
    )
    sess_t = {"status": "active", "session_id": "ap_t", "max_turn_waves": 25, "deadline_ts": future_ts, "consecutive_no_progress": 0, "stagnation_limit": 3}
    with patch("autopilot_hooks.load_autopilot_session", return_value=sess_t):
        assert autopilot_hooks.evaluate_autopilot_stop_continuation({"cwd": str(tmp_path), "hasPendingTimers": True}, suite_cfg={"modules": {"autopilot": {"enabled": True}}}) is None
        assert autopilot_hooks.evaluate_autopilot_stop_continuation({"cwd": str(tmp_path), "transcriptPath": str(sched_tp)}, suite_cfg={"modules": {"autopilot": {"enabled": True}}}) is None

    help_txt = suite_cli_parser.build_parser().format_help()
    assert "autopilot" in help_txt and "stats" in help_txt
