"""Regression tests for forensic audit fixes of /autopilot run ap_17fad59b01."""

from __future__ import annotations

import json
import os
import sys
import time
from pathlib import Path
from unittest.mock import patch

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import autopilot_cli  # noqa: E402
import autopilot_compact  # noqa: E402
import autopilot_engine  # noqa: E402
import autopilot_git_ci  # noqa: E402
import autopilot_hooks  # noqa: E402
import autopilot_state  # noqa: E402


def _mock_quota(pct: float = 80.0) -> dict:
    return {
        "remaining_pct": pct,
        "band": "full_throttle",
        "recommended_action": "continue_host",
        "fswarm_mode": "hybrid",
        "max_files_per_wave": 6,
        "ready_accounts": [{"email": "acct@example.com", "remaining_pct": pct}],
        "active_account": "acct@example.com",
        "source": "mock",
        "self_node": "dell",
        "quota_exhausted": False,
        "paid_credit_burn_allowed": False,
    }


def _patch_env(tmp_path: Path, monkeypatch) -> Path:
    data_dir = tmp_path / "suite_data"
    data_dir.mkdir(exist_ok=True)
    monkeypatch.setattr(autopilot_compact, "suite_data_dir", lambda: data_dir)
    monkeypatch.setattr(autopilot_engine, "bootstrap_infisical_secrets", lambda **kw: {"ok": True, "source": "env", "resolved_keys": []})
    monkeypatch.setattr(autopilot_engine, "recall_repo_context", lambda *a, **kw: {"hits": [], "pinned": []})
    monkeypatch.setattr(autopilot_engine, "record_wave_learning", lambda *a, **kw: {"ok": True})
    monkeypatch.setattr(autopilot_engine, "_notify_telegram", lambda *a, **kw: {"ok": False, "skipped": True})
    monkeypatch.setattr(autopilot_engine, "record_autopilot_event", lambda *a, **kw: True)
    monkeypatch.setattr(autopilot_engine, "discover_candidates", lambda *a, **kw: [])
    return data_dir


def test_per_conversation_session_isolation(tmp_path: Path, monkeypatch) -> None:
    _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(82.0))

    r_a = autopilot_engine.start_autopilot(repo, "/autopilot 90m bugs", conversation_id="conv-A", dry_run=True)
    r_b = autopilot_engine.start_autopilot(repo, "/autopilot 120m ui-ux", conversation_id="conv-B", dry_run=True)
    assert r_a["ok"] and r_b["ok"]
    sid_a = r_a["session"]["session_id"]
    sid_b = r_b["session"]["session_id"]
    assert sid_a != sid_b

    # Legacy session.json keeps conv-A (active) and is NOT clobbered by conv-B
    leg = autopilot_state.load_autopilot_session(repo)
    assert leg is not None and leg["session_id"] == sid_a
    assert autopilot_state.load_autopilot_session(repo, conversation_id="conv-A")["session_id"] == sid_a
    assert autopilot_state.load_autopilot_session(repo, conversation_id="conv-B")["session_id"] == sid_b

    # Completing wave & stopping conv-A must NOT disturb conv-B
    cw = autopilot_engine.complete_autopilot_wave(repo, {"title": "Fix bug A", "outcome": "completed"}, conversation_id="conv-A")
    assert cw["ok"] and cw["waves_completed"] == 1
    assert autopilot_state.load_autopilot_session(repo, conversation_id="conv-B")["waves_completed"] == 0

    st_a = autopilot_engine.stop_autopilot(repo, reason="user_stopped", force=True, conversation_id="conv-A")
    assert st_a["ok"] and st_a["status"] == "stopped"
    assert autopilot_state.load_autopilot_session(repo, conversation_id="conv-B")["status"] == "active"


def test_has_pending_timer_wait_survives_unrelated_task_completion(tmp_path: Path) -> None:
    tp = tmp_path / "transcript.jsonl"
    entries: list[dict] = [
        {"type": "USER_INPUT", "content": "/autopilot 60m"},
        {"type": "PLANNER_RESPONSE", "tool_calls": [{"name": "schedule", "args": {"DurationSeconds": "560"}}]},
        {"type": "GENERIC", "content": "Tool is running as a background task with task id: conv1/task-1667"},
        {"type": "PLANNER_RESPONSE", "tool_calls": [{"name": "run_command", "args": {"CommandLine": "git status"}}]},
        {"type": "GENERIC", "content": "Tool is running as a background task with task id: conv1/task-1693"},
    ]
    # Add 65 intermediate entries to simulate long work while timer waits
    for i in range(65):
        entries.append({"type": "GENERIC", "content": f"step output {i}"})
    # Unrelated task completes — timer task-1667 MUST remain pending
    entries.append({"type": "SYSTEM_MESSAGE", "content": "[Message] sender=conv1/task-1693 content=done"})
    tp.write_text("\n".join(json.dumps(e) for e in entries) + "\n", encoding="utf-8")

    assert autopilot_hooks._has_pending_timer_wait({"transcriptPath": str(tp)}) is True

    # Once timer task-1667 itself fires, wait clears cleanly
    entries.append({"type": "SYSTEM_MESSAGE", "content": "[Message] sender=conv1/task-1667 content=timer fired"})
    tp.write_text("\n".join(json.dumps(e) for e in entries) + "\n", encoding="utf-8")
    assert autopilot_hooks._has_pending_timer_wait({"transcriptPath": str(tp)}) is False


def test_stop_hook_yields_for_pending_compact_even_with_active_wave(tmp_path: Path, monkeypatch) -> None:
    data_dir = _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(80.0))

    r = autopilot_engine.start_autopilot(repo, "/autopilot 90m bugs --no-grill", conversation_id="conv-c", dry_run=True)
    sess = autopilot_state.load_autopilot_session(repo, conversation_id="conv-c")
    assert sess is not None and r["ok"]
    sess["active_wave"] = {"wave_number": 3, "candidate": {"title": "In-flight", "domain": "bugs"}, "started_at": int(time.time())}
    autopilot_state.save_autopilot_session(repo, sess)

    # Create fresh .pending compact marker
    cw_dir = data_dir / "compact-watch"
    cw_dir.mkdir(parents=True, exist_ok=True)
    pending = cw_dir / "conv-c.pending"
    pending.write_text(f"{int(time.time())}\n", encoding="utf-8")

    cont = autopilot_hooks.evaluate_autopilot_stop_continuation(
        {"cwd": str(repo), "conversationId": "conv-c"},
        suite_cfg={"modules": {"autopilot": {"enabled": True}}},
    )
    assert cont is None

    # Old .pending markers are pruned by prune_compact_watch_dir
    old_ts = time.time() - (10 * 86400)
    os.utime(pending, (old_ts, old_ts))
    assert autopilot_compact.prune_compact_watch_dir(max_age_days=7) == 1
    assert not pending.exists()


def test_cli_complete_wave_auto_quota_delta_and_wave_number(tmp_path: Path, monkeypatch) -> None:
    _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(85.0))
    autopilot_engine.start_autopilot(repo, "/autopilot 60m bugs --no-grill", conversation_id="conv-q", dry_run=True)

    # Drop quota in session to simulate burn since start
    sess = autopilot_state.load_autopilot_session(repo, conversation_id="conv-q")
    assert sess is not None
    sess["last_quota"] = {"remaining_pct": 78.5, "band": "full_throttle"}
    autopilot_state.save_autopilot_session(repo, sess)

    captured_events: list[dict] = []
    monkeypatch.setattr(autopilot_engine, "record_autopilot_event", lambda action, **kw: captured_events.append({"action": action, **kw}) or True)

    rc = autopilot_cli.main([
        "complete-wave", "--cwd", str(repo), "--conv-id", "conv-q",
        "--outcome", "completed", "--title", "CLI wave",
    ])
    assert rc == 0
    wc = [e for e in captured_events if e["action"] == "wave_complete"]
    assert len(wc) == 1
    assert wc[0]["wave_number"] == 1
    assert wc[0]["elapsed_ms"] >= 0
    assert wc[0]["meta"]["quota_delta_pct"] == 6.5


def test_resume_elapsed_consistency_and_replay_guard(tmp_path: Path, monkeypatch) -> None:
    _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(80.0))

    raw = "/autopilot 60m bugs --no-grill"
    autopilot_engine.start_autopilot(repo, raw, conversation_id="conv-r", dry_run=True)
    # Age started_at by 90 minutes, stop, then resume
    sess = autopilot_state.load_autopilot_session(repo, conversation_id="conv-r")
    assert sess is not None
    sess["started_at"] = int(time.time()) - 5400
    autopilot_state.save_autopilot_session(repo, sess)
    autopilot_engine.stop_autopilot(repo, reason="user_stopped", force=True, conversation_id="conv-r")

    # Replay guard must skip restarting exact stopped prompt
    replay = autopilot_hooks.handle_pre_invocation_autopilot(
        raw,
        {"cwd": str(repo), "conversationId": "conv-r", "invocationNum": 0},
        {"modules": {"autopilot": {"enabled": True}}},
    )
    assert replay is None

    # Resume resets elapsed basis consistently across status and window
    autopilot_engine.start_autopilot(repo, "/autopilot resume 45m", conversation_id="conv-r", dry_run=True)
    st = autopilot_engine.get_autopilot_status(repo, conversation_id="conv-r")
    assert st["elapsed_minutes"] == st["window"]["elapsed_min"]
    assert st["elapsed_minutes"] < 5.0
    assert "ready_accounts" not in (st["session"].get("last_quota") or {})


def test_ephemeral_smoke_skips_phantom_dev_deploy_telemetry(tmp_path: Path, monkeypatch) -> None:
    _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "bare_repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(80.0))

    dep = autopilot_git_ci.run_safe_dev_deploy(repo, mode="safe_auto", allow_prod=False)
    assert dep["ok"] is True
    assert dep["skipped"] is True
    assert dep["mode"] == "ephemeral_smoke"

    events: list[str] = []
    monkeypatch.setattr(autopilot_engine, "record_autopilot_event", lambda action, **kw: events.append(action) or True)
    autopilot_engine.start_autopilot(repo, "/autopilot 60m bugs --no-grill", conversation_id="conv-d", dry_run=False)
    autopilot_engine.complete_autopilot_wave(repo, {"title": "No deploy repo wave", "outcome": "completed"}, conversation_id="conv-d")
    assert "dev_deploy" not in events


def test_pivot_directive_uses_deployed_suite_cli(tmp_path: Path, monkeypatch) -> None:
    _patch_env(tmp_path, monkeypatch)
    repo = tmp_path / "repo"
    repo.mkdir()
    monkeypatch.setattr(autopilot_engine, "evaluate_quota_envelope", lambda **kw: _mock_quota(80.0))
    autopilot_engine.start_autopilot(repo, "/autopilot 60m bugs --no-grill", conversation_id="conv-p", dry_run=True)

    with patch.object(autopilot_hooks, "next_autopilot_wave", return_value={"ok": True, "action": "idle_wait", "reason": "no_candidates"}):
        res = autopilot_hooks.evaluate_autopilot_stop_continuation(
            {"cwd": str(repo), "conversationId": "conv-p"},
            suite_cfg={"modules": {"autopilot": {"enabled": True}}},
            live_discovery=True,
        )
    assert res is not None and res["decision"] == "continue"
    assert "~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py" in res["reason"]
    assert "packages/faserf-agy-suite/scripts/suite_cli.py" not in res["reason"]
