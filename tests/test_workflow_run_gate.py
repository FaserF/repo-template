"""Unit tests for scripts/workflow_run_gate.py."""

from __future__ import annotations

import datetime as dt
from pathlib import Path
from unittest.mock import patch

from scripts.workflow_run_gate import evaluate_runs, main


def _run(
    run_id: int, sha: str, hours_ago: float, *, conclusion: str = "success"
) -> dict:
    ts = dt.datetime(2026, 12, 24, 12, 0, tzinfo=dt.UTC) - dt.timedelta(hours=hours_ago)
    return {
        "id": run_id,
        "status": "completed",
        "conclusion": conclusion,
        "head_sha": sha,
        "created_at": ts.isoformat().replace("+00:00", "Z"),
    }


NOW = dt.datetime(2026, 12, 24, 12, 0, tzinfo=dt.UTC)


def test_no_prior_run_executes() -> None:
    should_run, reason = evaluate_runs(
        [], mode="unchanged", current_sha="aaa1111", now=NOW
    )
    assert should_run is True
    assert "no prior" in reason


def test_unchanged_sha_skips_in_both_modes() -> None:
    runs = [_run(10, "aaa1111", 48)]
    for mode in ("unchanged", "daily-if-changed"):
        should_run, reason = evaluate_runs(
            runs, mode=mode, current_sha="aaa1111", now=NOW
        )
        assert should_run is False
        assert "unchanged" in reason


def test_current_run_is_ignored() -> None:
    runs = [_run(99, "aaa1111", 0.1)]
    should_run, _ = evaluate_runs(
        runs, mode="unchanged", current_sha="aaa1111", current_run_id="99", now=NOW
    )
    assert should_run is True


def test_changed_sha_within_cooldown() -> None:
    runs = [_run(10, "oldsha1", 6)]
    run_u, _ = evaluate_runs(runs, mode="unchanged", current_sha="newsha2", now=NOW)
    run_d, reason_d = evaluate_runs(
        runs, mode="daily-if-changed", current_sha="newsha2", min_hours=24, now=NOW
    )
    assert run_u is True
    assert run_d is False
    assert "cooldown" in reason_d


def test_changed_sha_after_cooldown_runs() -> None:
    runs = [_run(10, "oldsha1", 25)]
    should_run, _ = evaluate_runs(
        runs, mode="daily-if-changed", current_sha="newsha2", min_hours=24, now=NOW
    )
    assert should_run is True


def test_api_failure_fails_open(tmp_path: Path, monkeypatch) -> None:
    out_file = tmp_path / "github_output.txt"
    monkeypatch.setenv("GITHUB_OUTPUT", str(out_file))
    monkeypatch.setenv("GITHUB_REPOSITORY", "FaserF/demo")
    monkeypatch.setenv("GITHUB_SHA", "abc1234")
    with patch("scripts.workflow_run_gate._fetch_runs", side_effect=OSError("boom")):
        rc = main(["--mode", "daily-if-changed", "--workflow", "link-checker.yaml"])
    assert rc == 0
    text = out_file.read_text(encoding="utf-8")
    assert "should_run=true" in text
