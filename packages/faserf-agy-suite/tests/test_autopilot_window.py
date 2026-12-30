"""Tests for /autopilot duration window enforcement, domain-strict rotation, and pre-start /grill-me."""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

import autopilot_config  # noqa: E402
import autopilot_discovery  # noqa: E402
import autopilot_engine  # noqa: E402
import autopilot_hooks  # noqa: E402


def test_parse_explicit_duration_tolerance_and_grill_me_flags() -> None:
    two_h = autopilot_config.parse_autopilot_args("/autopilot 2h bugs ui-ux")
    assert two_h["target_duration_minutes"] == 120
    assert two_h["duration_tolerance_minutes"] == 20
    assert two_h["min_duration_minutes"] == 100
    assert two_h["adaptive_extend"] is False
    assert two_h["max_turn_waves"] == 25
    assert two_h["grill_me_required"] is True
    assert "scope_areas" in two_h["grill_me_gaps"] and "quality_bar" in two_h["grill_me_gaps"]
    assert "domains" not in two_h["grill_me_gaps"] and "duration" not in two_h["grill_me_gaps"]

    m75 = autopilot_config.parse_autopilot_args("/autopilot 75m")
    assert m75["target_duration_minutes"] == 75
    assert m75["duration_tolerance_minutes"] == 15
    assert m75["min_duration_minutes"] == 60

    m30 = autopilot_config.parse_autopilot_args("/autopilot 30m bugs --no-grill")
    assert m30["duration_tolerance_minutes"] == 6
    assert m30["min_duration_minutes"] == 24
    assert m30["grill_me_required"] is False
    assert m30["grill_me_gaps"] == []

    bare = autopilot_config.parse_autopilot_args("/autopilot")
    assert bare["min_duration_minutes"] == 60
    assert bare["target_duration_minutes"] == 120
    assert bare["duration_tolerance_minutes"] == 20
    assert bare["adaptive_extend"] is True
    assert bare["grill_me_required"] is True

    drain = autopilot_config.parse_autopilot_args("/quota-burn bugs")
    assert drain["grill_me_required"] is False
    assert drain["duration_tolerance_minutes"] == 0

    yes_flag = autopilot_config.parse_autopilot_args("/autopilot 2h --yes")
    assert yes_flag["grill_me_required"] is False


def test_stop_blocks_before_soft_min_and_allows_wrap_up_or_force(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    now = int(time.time())
    sess_file = tmp_path / ".faserf-swarm" / "autopilot" / "session.json"
    sess_file.parent.mkdir(parents=True)
    session = {
        "session_id": "ap_win",
        "repo_root": str(tmp_path),
        "repo_name": tmp_path.name,
        "status": "active",
        "mode": "full",
        "dry_run": False,
        "started_at": now - 44 * 60,
        "soft_min_end_ts": now + 56 * 60,
        "min_end_ts": now + 56 * 60,
        "deadline_ts": now + 76 * 60,
        "hard_deadline_ts": now + 96 * 60,
        "target_duration_minutes": 120,
        "min_duration_minutes": 100,
        "duration_tolerance_minutes": 20,
        "allow_telegram": False,
        "waves_completed": 5,
        "waves_failed": 0,
    }
    sess_file.write_text(json.dumps(session), encoding="utf-8")

    with patch("autopilot_engine.resolve_repo_root", return_value=tmp_path):
        blocked = autopilot_engine.stop_autopilot(tmp_path, reason="all_high_roi_waves_completed")
        assert blocked["ok"] is False and blocked["blocked"] is True
        assert blocked["reason"] == "below_min_duration_window"
        assert blocked["status"] == "active"

        # Exempt reason allowed even in main window
        forced = autopilot_engine.stop_autopilot(tmp_path, reason="completed", force=True)
        assert forced["ok"] is True and forced["status"] == "stopped"

        # Restore active and test wrap_up window allows clean voluntary stop
        session["soft_min_end_ts"] = now - 60
        session["min_end_ts"] = now - 60
        session["status"] = "active"
        sess_file.write_text(json.dumps(session), encoding="utf-8")
        allowed = autopilot_engine.stop_autopilot(tmp_path, reason="no_roi_candidates_remaining")
        assert allowed["ok"] is True and allowed["status"] == "stopped"


def test_grace_window_finishes_active_wave_and_expires(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    now = int(time.time())
    sess_file = tmp_path / ".faserf-swarm" / "autopilot" / "session.json"
    sess_file.parent.mkdir(parents=True)
    base = {
        "session_id": "ap_grace",
        "repo_root": str(tmp_path),
        "repo_name": tmp_path.name,
        "status": "active",
        "mode": "full",
        "adaptive_extend": False,
        "started_at": now - 125 * 60,
        "soft_min_end_ts": now - 25 * 60,
        "min_end_ts": now - 25 * 60,
        "deadline_ts": now - 5 * 60,
        "hard_deadline_ts": now + 15 * 60,
        "target_duration_minutes": 120,
        "duration_tolerance_minutes": 20,
        "allow_telegram": False,
        "active_wave": {"wave_number": 7, "candidate": {"title": "Finish CI fix"}, "started_at": now - 180},
        "last_quota": {"remaining_pct": 80.0, "band": "full_throttle", "fswarm_mode": "hybrid", "max_files_per_wave": 8},
        "updated_at": now,
    }
    sess_file.write_text(json.dumps(base), encoding="utf-8")

    with (
        patch("autopilot_engine.resolve_repo_root", return_value=tmp_path),
        patch("autopilot_engine.record_autopilot_event"),
    ):
        nx = autopilot_engine.next_autopilot_wave(tmp_path, fast_hook=True)
        assert nx["action"] == "execute_wave" and nx["resumed_active_wave"] is True
        assert nx["window"]["phase"] == "grace"

        # Stop hook emits grace wrap-up when active_wave exists
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation(
            {"cwd": str(tmp_path), "executionNum": 0},
            suite_cfg={"modules": {"autopilot": {"enabled": True}}},
            live_discovery=False,
        )
        assert cont is not None and "GRACE WRAP-UP" in cont["reason"]

        # Once active_wave clears during grace, next_autopilot_wave stops cleanly
        base["active_wave"] = None
        sess_file.write_text(json.dumps(base), encoding="utf-8")
        nx2 = autopilot_engine.next_autopilot_wave(tmp_path, fast_hook=True)
        assert nx2["action"] == "stop" and nx2["reason"] == "duration_complete"

        # Expired phase hard stops even with active_wave
        base["status"] = "active"
        base["hard_deadline_ts"] = now - 10
        base["active_wave"] = {"wave_number": 8, "candidate": {"title": "Late"}, "started_at": now - 60}
        sess_file.write_text(json.dumps(base), encoding="utf-8")
        nx3 = autopilot_engine.next_autopilot_wave(tmp_path, fast_hook=True)
        assert nx3["action"] == "stop" and nx3["reason"] == "duration_complete"


def test_resume_recalculates_remaining_or_explicit_duration_and_merges_domains(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    now = int(time.time())
    sess_file = tmp_path / ".faserf-swarm" / "autopilot" / "session.json"
    sess_file.parent.mkdir(parents=True)
    sess_file.write_text(
        json.dumps({
            "session_id": "ap_res",
            "repo_root": str(tmp_path),
            "repo_name": tmp_path.name,
            "status": "stopped",
            "started_at": now - 3600,
            "stopped_at": now - 900,
            "target_duration_minutes": 120,
            "min_duration_minutes": 100,
            "duration_tolerance_minutes": 20,
            "deadline_ts": now - 100,
            "domains": ["bugs", "ui-ux"],
            "allow_telegram": False,
        }),
        encoding="utf-8",
    )
    with (
        patch("autopilot_engine.resolve_repo_root", return_value=tmp_path),
        patch("autopilot_engine.next_autopilot_wave", return_value={"ok": True, "action": "idle_wait", "quota": {}}),
    ):
        res = autopilot_engine.start_autopilot(tmp_path, "/autopilot resume security optimizations")
        assert res["ok"] is True and res["resumed"] is True
        sess = res["session"]
        # 45m elapsed of 120m => 75m remaining (±15m => 60-90m window)
        assert sess["target_duration_minutes"] == 75
        assert sess["min_duration_minutes"] == 60
        assert sess["duration_tolerance_minutes"] == 15
        assert sess["domains"] == ["bugs", "ui-ux", "security", "optimizations"]
        assert sess["grill_me_required"] is False and sess["grill_me_completed"] is True


def test_discovery_rotation_stays_strictly_inside_requested_domains(tmp_path: Path) -> None:
    (tmp_path / "app").mkdir()
    (tmp_path / "web").mkdir()
    (tmp_path / "server").mkdir()
    session = {"domains": ["bugs", "ui-ux"], "focus_areas": [], "custom_instructions": ""}
    with (
        patch("autopilot_discovery.scan_security_guidance", return_value=[]),
        patch("autopilot_discovery._collect_static_candidates", return_value=[]),
    ):
        cands = autopilot_discovery.discover_candidates(
            tmp_path,
            session,
            {"max_files_per_wave": 8, "band": "full_throttle"},
            seen_titles=[],
            include_ci=False,
            include_scrum=False,
        )
    assert cands
    domains = {c["domain"] for c in cands}
    assert domains == {"bugs", "ui-ux"}
    assert "security" not in domains and "optimizations" not in domains and "new-features" not in domains
    assert any("Post-push CI" in c["title"] for c in cands)


def test_pre_invocation_injects_grill_me_and_main_hook_forbids_early_stop(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    now = int(time.time())
    session = {
        "session_id": "ap_gm",
        "repo_name": "Cevlon",
        "mode": "full",
        "status": "active",
        "started_at": now - 600,
        "soft_min_end_ts": now + 5400,
        "min_end_ts": now + 5400,
        "deadline_ts": now + 6600,
        "hard_deadline_ts": now + 7800,
        "target_duration_minutes": 120,
        "duration_tolerance_minutes": 20,
        "grill_me_required": True,
        "grill_me_completed": False,
        "grill_me_gaps": ["scope_areas", "quality_bar"],
        "domains": ["bugs", "ui-ux"],
        "max_turn_waves": 25,
        "stagnation_limit": 3,
        "consecutive_no_progress": 0,
        "last_quota": {"remaining_pct": 85.0, "band": "full_throttle"},
    }
    with patch(
        "autopilot_hooks.start_autopilot",
        return_value={
            "ok": True,
            "session": session,
            "env_bootstrap": {"source": "env", "resolved_count": 0},
            "quota": {"remaining_pct": 85.0, "band": "full_throttle"},
            "memory_hits": 1,
            "next_wave": {"action": "idle_wait", "reason": "none"},
        },
    ):
        msg = autopilot_hooks.handle_pre_invocation_autopilot(
            "/autopilot 2h bugs ui-ux",
            {"cwd": str(tmp_path)},
            {"modules": {"autopilot": {"enabled": True}}},
        )
        assert msg is not None and "PRE-START /GRILL-ME INTAKE" in msg and "scope_areas" in msg

    with patch("autopilot_hooks.load_autopilot_session", return_value=session):
        cont = autopilot_hooks.evaluate_autopilot_stop_continuation(
            {"cwd": str(tmp_path), "executionNum": 0},
            suite_cfg={"modules": {"autopilot": {"enabled": True}}},
            live_discovery=False,
        )
        assert cont is not None
        assert "engine-blocked" in cont["reason"]
        assert "autopilot stop --reason no_roi_candidates_remaining" not in cont["reason"]
