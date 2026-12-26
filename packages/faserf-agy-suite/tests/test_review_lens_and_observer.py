"""Unit tests for 3-lens reviewers, swarm-review Phase 5 wiring, native observer, MCP & updates."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import mcp_server  # noqa: E402
import native_swarm_observer  # noqa: E402
import review_runners  # noqa: E402
import review_state  # noqa: E402
import swarm_review  # noqa: E402
import update_check  # noqa: E402


def _init_repo(repo: Path) -> None:
    repo.mkdir(parents=True, exist_ok=True)
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    (repo / "main.py").write_text("def add(a, b):\n    return a + b\n", encoding="utf-8")
    subprocess.run(["git", "add", "main.py"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(
        ["git", "-c", "user.name=Test", "-c", "user.email=t@example.com", "commit", "-m", "init"],
        cwd=str(repo),
        check=True,
        capture_output=True,
    )


def test_three_lens_review_fallback_handoff_and_immutability(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    repo = tmp_path / "repo"
    _init_repo(repo)
    (repo / "main.py").write_text("def add(a, b):\n    return a - b\n", encoding="utf-8")
    (repo / "extra.py").write_text("VALUE = 42\n", encoding="utf-8")

    cfg = {
        "modules": {
            "review_lens": {
                "enabled": True,
                "timeout_s": 30,
                "max_diff_bytes": 1_000_000,
                "fallback_chain": [
                    {"backend": "omniroute", "model": "auto/coding"},
                    {"backend": "agy", "model": "gemini-4-neon-high"},
                ],
            }
        }
    }

    calls: list[str] = []

    def fake_exec(step, prompt, **_kw):
        calls.append(step["backend"])
        if step["backend"] == "omniroute":
            raise RuntimeError("omniroute offline")
        assert "VALUE = 42" in prompt
        return True, "Found subtraction bug.\nStatus: ISSUES"

    blind = review_runners.run_blind_review(repo, cfg=cfg, step_executor=fake_exec)
    assert blind["ok"] is True
    assert blind["verdict"] == "ISSUES"
    assert blind["backend_used"] == "agy"
    assert "extra.py" in blind["untracked_included"]
    assert calls == ["omniroute", "agy"]

    # Swarm execution context yields HEAD-bound swarm_handoff on agy step
    def fail_first(step, _prompt, **_kw):
        raise RuntimeError("fail first")

    handoff = review_runners.run_blind_review(repo, execution_context="swarm", cfg=cfg, step_executor=fail_first)
    assert handoff["ok"] is True
    assert handoff["swarm_handoff"] is True
    assert review_state.has_valid_swarm_handoff(repo, lens="blind") is True

    # Acceptance review detects working-tree mutation (immutability invariant)
    def mutating_exec(_step, _prompt, **_kw):
        (repo / "main.py").write_text("MUTATED\n", encoding="utf-8")
        return True, "Looks good.\nStatus: PASS"

    acc = review_runners.run_acceptance_review(
        repo,
        plan_text="Add numbers",
        checks=[{"name": "echo", "command": [sys.executable, "-c", "print('ok')"]}],
        cfg=cfg,
        step_executor=mutating_exec,
    )
    assert acc["ok"] is False
    assert acc["working_tree_mutated"] is True
    assert acc["verdict"] == "BLOCKED"
    assert acc["check_results"][0]["ok"] is True

    # Plan review enforces 512 KiB size limit
    too_big = review_runners.run_plan_review(repo, "x" * (600 * 1024), cfg=cfg)
    assert too_big["ok"] is False
    assert too_big["verdict"] == "BLOCKED"


def test_native_swarm_observer_feed_graph_and_mcp_tools(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    brain = tmp_path / "brain"
    swarm_dir = brain / "conv-123" / ".system_generated" / "swarm"
    swarm_dir.mkdir(parents=True)
    (swarm_dir / "plan.json").write_text(
        json.dumps({"goal": {"title": "Demo Swarm", "line": "Ship v1.6"}, "threads": []}),
        encoding="utf-8",
    )
    (swarm_dir / "members.json").write_text(
        json.dumps({
            "title": "Demo Swarm",
            "members": {
                "coder-1": {"phase": "waiting", "applied_model": "flash", "workspace_mode": "share", "killed": False},
                "old-worker": {"phase": "waiting", "applied_model": "flash", "workspace_mode": "inherit", "killed": True},
            },
        }),
        encoding="utf-8",
    )
    (swarm_dir / "board.jsonl").write_text(
        json.dumps({"seq": 1, "agent": "coordinator", "text": "@coder-1 please implement helper", "time": "2026-12-26 10:00:00", "kind": "brief"}) + "\n"
        + json.dumps({"seq": 2, "agent": "coder-1", "text": "@coordinator done with tests", "time": "2026-12-26 10:01:00", "kind": "post"}) + "\n",
        encoding="utf-8",
    )

    repo = tmp_path / "repo"
    _init_repo(repo)
    snap = native_swarm_observer.build_mission_control_snapshot(repo, brain_dir=brain)
    assert snap["active_swarm"]["conv_id"] == "conv-123"
    assert snap["active_swarm"]["goal_title"] == "Demo Swarm"
    assert snap["active_swarm"]["goal_line"] == "Ship v1.6"
    assert any(m["name"] == "coder-1" and m["workspace"] == "share" for m in snap["members"])
    assert any(m["name"] == "old-worker" and m["state"] == "killed" for m in snap["members"])
    assert any(m["name"] == "coordinator" for m in snap["members"])
    assert len(snap["posts"]) >= 2
    assert any(e["from"] == "native:coordinator" and e["to"] == "native:coder-1" for e in snap["graph"]["edges"])

    # Verify swarm_review Phase 5 carries 3-lens spec
    sr_plan = swarm_review.plan_swarm_review(repo, pillars="bugs-logic-flow", mode="audit-only")
    assert sr_plan["phase5_final_reviewer"]["three_lens_enabled"] is True
    assert "blind_diff" in sr_plan["phase5_final_reviewer"]["lenses"]

    # Verify MCP server exposes and executes new tools
    resp = mcp_server.handle_request({"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "suite_mission_control", "arguments": {"cwd": str(repo)}}})
    assert resp and "result" in resp and resp["result"]["structuredContent"]["ok"] is True

    recap_resp = mcp_server.handle_request({"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": {"name": "suite_session_recap", "arguments": {"cwd": str(repo)}}})
    assert recap_resp and recap_resp["result"]["structuredContent"]["ok"] is True
    assert recap_resp["result"]["structuredContent"]["preserve_block"].startswith("Preserve: ")


def test_opt_in_update_check_disabled_by_default_and_cached(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    monkeypatch.delenv("FASERF_DISABLE_UPDATE_CHECK", raising=False)
    calls = 0

    def fake_probe(_repo: str) -> str:
        nonlocal calls
        calls += 1
        return "9.9.9"

    off = update_check.check_for_updates(probe_fn=fake_probe)
    assert off["update_available"] is False
    assert calls == 0

    update_check.set_update_alerts(True)
    on1 = update_check.check_for_updates(probe_fn=fake_probe, now_ts=1000.0)
    assert on1["update_available"] is True
    assert on1["latest"] == "9.9.9"
    assert calls == 1

    # Second call within 24h uses cache
    on2 = update_check.check_for_updates(probe_fn=fake_probe, now_ts=2000.0)
    assert on2["from_cache"] is True
    assert calls == 1

    # Skip version suppresses alert
    update_check.set_update_alerts(True, skip_version="9.9.9")
    skipped = update_check.check_for_updates(probe_fn=fake_probe, now_ts=2500.0)
    assert skipped["update_available"] is False
