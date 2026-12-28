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


def test_headless_active_detection_compact_answer_resume_reconcile_and_stale_wave(tmp_path: Path) -> None:
    import io
    import urllib.error

    import autopilot_compact
    import autopilot_engine
    import autopilot_hooks

    class _FakeResp:
        def __init__(self, status: int, body: dict) -> None:
            self.status = status
            self._data = json.dumps(body).encode("utf-8")

        def read(self) -> bytes:
            return self._data

        def __enter__(self) -> _FakeResp:
            return self

        def __exit__(self, *args: object) -> None:
            return None

    # 1. _is_headless_active recognizes is_running & CASCADE_RUN_STATUS_RUNNING
    sess_payload = {
        "sessions": [
            {"id": "run-1", "is_running": True, "status": "CASCADE_RUN_STATUS_IDLE"},
            {"id": "run-2", "is_running": False, "status": "CASCADE_RUN_STATUS_RUNNING"},
            {"id": "idle-1", "is_running": False, "status": "CASCADE_RUN_STATUS_IDLE"},
        ]
    }
    with (
        patch.dict(os.environ, {"ANTIGRAVITY_LS_ADDRESS": "", "ANTIGRAVITY_CSRF_TOKEN": ""}),
        patch("autopilot_compact.urllib.request.urlopen", return_value=_FakeResp(200, sess_payload)),
    ):
        assert autopilot_compact._is_headless_active("run-1") is True
        assert autopilot_compact._is_headless_active("run-2") is True
        assert autopilot_compact._is_headless_active("idle-1") is False
        assert autopilot_compact._is_headless_active("missing") is None

    # 2. _run_headless_slash_compact tries /compact, retries on 409, NEVER falls back to /answer
    calls: list[str] = []

    def _fake_compact_open(req: object, timeout: int = 25) -> _FakeResp:
        url = req.full_url  # type: ignore[attr-defined]
        calls.append(url)
        if url.endswith("/compact"):
            raise urllib.error.HTTPError(url, 409, "Conflict", hdrs=None, fp=io.BytesIO(b"{}"))  # type: ignore[arg-type]
        return _FakeResp(200, {"ok": True})

    with (
        patch("autopilot_compact.time.sleep"),
        patch("autopilot_compact.urllib.request.urlopen", side_effect=_fake_compact_open),
    ):
        res = autopilot_compact._run_headless_slash_compact("c1", str(tmp_path), "Preserve: state")
        assert res["ok"] is False and res["method"] == "headless_session_compact"
        assert sum(u.endswith("/api/sessions/c1/compact") for u in calls) == 3
        assert not any(u.endswith("/answer") for u in calls)

    # 2b. compact_conversation_when_idle aborts with skip_reason when still active after timeout
    with (
        patch("autopilot_compact.suite_data_dir", return_value=tmp_path),
        patch("autopilot_compact.time.sleep"),
        patch("autopilot_compact._is_headless_active", return_value=True),
        patch("autopilot_compact._run_headless_slash_compact") as mock_sl,
        patch("autopilot_compact._run_cli_compact") as mock_cli,
    ):
        r_to = autopilot_compact.compact_conversation_when_idle("c-busy", cwd=str(tmp_path), wait_timeout_s=1)
        assert r_to["ok"] is True and r_to["skipped"] is True
        assert r_to["compact"]["skip_reason"] == "still_active_timeout"
        mock_sl.assert_not_called()
        mock_cli.assert_not_called()

    # 3. _resume_autopilot_session prefers /api/sessions/{id}/answer
    resume_urls: list[str] = []

    def _fake_resume_open(req: object, timeout: int = 20) -> _FakeResp:
        resume_urls.append(req.full_url)  # type: ignore[attr-defined]
        return _FakeResp(200, {"ok": True})

    with patch("autopilot_compact.urllib.request.urlopen", side_effect=_fake_resume_open):
        rres = autopilot_compact._resume_autopilot_session("c1", str(tmp_path), "Preserve: state")
        assert rres["ok"] is True and rres["method"] == "headless_answer_resume"
        assert resume_urls == [f"http://127.0.0.1:{autopilot_compact._default_api_port()}/api/sessions/c1/answer"]

    # 4. stop_autopilot reconciles unrecorded git commits when waves_completed == 0
    (tmp_path / ".git").mkdir()
    now_ts = int(time.time())
    sess_file = tmp_path / ".faserf-swarm" / "autopilot" / "session.json"
    sess_file.parent.mkdir(parents=True)
    sess_file.write_text(
        json.dumps({"session_id": "ap_rec", "repo_root": str(tmp_path), "repo_name": tmp_path.name, "status": "active", "started_at": now_ts - 1800, "waves_completed": 0, "waves_failed": 0, "allow_telegram": False}),
        encoding="utf-8",
    )
    fake_git = type("CP", (), {"returncode": 0, "stdout": "aaa111222333\x1ffix(core): harden (#67)\nbbb444555666\x1fchore(release): v12.5.2 [skip ci]\nccc777888999\x1ffix(ci): sync (#68)\n"})()
    with (
        patch("autopilot_engine.resolve_repo_root", return_value=tmp_path),
        patch("autopilot_telemetry.subprocess.run", return_value=fake_git),
        patch("autopilot_telemetry.record_autopilot_event"),
        patch("autopilot_engine.record_autopilot_event") as mock_stop_ev,
    ):
        stopped = autopilot_engine.stop_autopilot(tmp_path, reason="completed")
        assert stopped["ok"] is True
        assert stopped["stats"]["waves_completed"] == 2
        assert len(stopped["session"]["history"]) == 2
        assert stopped["session"]["history"][0]["reconciled"] is True
        assert mock_stop_ev.call_args.kwargs["meta"]["reconciled"] is True

    # 5. _format_wave_directive uses absolute deployed CLI path & Stop hook nudges stale active_wave
    stale_sess = {
        "status": "active",
        "session_id": "ap_st",
        "max_turn_waves": 25,
        "deadline_ts": now_ts + 3600,
        "consecutive_no_progress": 0,
        "stagnation_limit": 3,
        "repo_name": "repo-template",
        "active_wave": {"wave_number": 1, "started_at": now_ts - 1800, "delivery_mode": "direct_main", "execution_backend": "subagent", "max_files": 4, "candidate": {"domain": "bugs", "priority": "P1", "title": "Fix bug"}, "sanity": {"complexity_tier": "small", "sanity_score": 0.9}},
    }
    with patch("autopilot_hooks.load_autopilot_session", return_value=stale_sess):
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation({"cwd": str(tmp_path), "executionNum": 1}, suite_cfg={"modules": {"autopilot": {"enabled": True}}})
        assert cont is not None and cont["decision"] == "continue"
        assert "[REMINDER]" in cont["reason"] and "30m" in cont["reason"]
        assert "~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py" in cont["reason"]
