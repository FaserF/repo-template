"""Unit tests for Official Swarm UI (`plan.json`) and Screenshot Timeline helpers."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from fswarm_orchestrator import plan_fswarm  # noqa: E402
from swarm_pane import (  # noqa: E402
    build_swarm_pane_plan,
    format_screenshot_line,
    model_hotswap_spec,
    write_swarm_pane_plan,
)
from swarm_review import plan_swarm_review  # noqa: E402


def test_build_swarm_pane_plan_enforces_limits_and_assigns_all_tasks() -> None:
    plan = build_swarm_pane_plan(
        goal_title="Tiny",
        goal_line="one two three four five six seven eight nine ten eleven twelve thirteen fourteen",
        tasks={"a": "Audit UI", "b": "Fix bugs", "orphan": "Check logs"},
        threads=[{"id": "t-1", "title": "UI", "goal": "Polish interface", "tasks": ["a"]}],
    )
    assert 4 <= len(plan["goal"]["title"].split()) <= 8
    assert len(plan["goal"]["line"].split()) <= 12
    assert 1 <= len(plan["threads"]) <= 6
    assigned = {tid for th in plan["threads"] for tid in th["tasks"]}
    assert assigned == {"a", "b", "orphan"}


def test_write_swarm_pane_plan_atomic_and_rejects_bad_id(tmp_path: Path) -> None:
    plan = build_swarm_pane_plan(
        goal_title="Swarm Review Test Repo",
        goal_line="Audit, fix, and verify cleanly.",
        tasks={"t1": "Run checks"},
        threads=[{"id": "t-1", "title": "Gate", "goal": "Verify checks", "tasks": ["t1"]}],
    )
    out = write_swarm_pane_plan("conv-123", plan, app_data_dir=tmp_path)
    assert out == tmp_path / "brain" / "conv-123" / ".system_generated" / "swarm" / "plan.json"
    loaded = json.loads(out.read_text(encoding="utf-8"))
    assert loaded == plan
    with pytest.raises(ValueError):
        write_swarm_pane_plan("../escape", plan, app_data_dir=tmp_path)


def test_format_screenshot_line_validates_scope_and_words(tmp_path: Path) -> None:
    shot = tmp_path / "brain" / "abc" / "header.png"
    shot.parent.mkdir(parents=True, exist_ok=True)
    shot.write_bytes(b"png")
    line = format_screenshot_line(shot, "Clock and settings always visible", conv_id="abc", app_data_dir=tmp_path)
    assert line == f"Screenshot: {shot} | Clock and settings always visible"

    outside = tmp_path / "other.png"
    outside.write_bytes(b"png")
    with pytest.raises(ValueError):
        format_screenshot_line(outside, "Outside shot", conv_id="abc", app_data_dir=tmp_path)
    with pytest.raises(ValueError):
        format_screenshot_line(shot, "one two three four five six seven eight nine ten eleven")


def test_planners_emit_v142_official_swarm_metadata(tmp_path: Path) -> None:
    (tmp_path / "web").mkdir()
    (tmp_path / "package.json").write_text("{}", encoding="utf-8")
    fplan = plan_fswarm("Audit docs; fix bug", repo=str(tmp_path), local_quota_pct=80.0)
    assert "swarm_pane_plan" in fplan
    assert fplan["swarm_pane_plan"]["threads"]
    assert fplan["model_hotswap"]["action"] == "model"

    rplan = plan_swarm_review(tmp_path, pillars="ui-ux-motion,security-guard")
    assert rplan["write_swarm_pane"] is True
    assert rplan["screenshot_timeline"] is True
    assert rplan["allow_fork_workers"] is True
    assert rplan["model_hotswap"] == model_hotswap_spec()
    assert rplan["phase5_final_reviewer"]["fork"] == "coordinator"
    ui_audit = next(a for a in rplan["phase1_audits"] if a["pillar"] == "ui-ux-motion")
    assert ui_audit["screenshot_timeline"] is True
    assert "Screenshot:" in ui_audit["prompt"]
