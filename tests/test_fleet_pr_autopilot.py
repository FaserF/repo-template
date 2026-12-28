"""Unit tests for stateless fleet_pr_autopilot."""

from __future__ import annotations

import json
import subprocess
from datetime import UTC, datetime, timedelta
from unittest.mock import patch

from scripts import fleet_pr_autopilot as ap


def _cp(stdout: str = "", returncode: int = 0, stderr: str = "") -> subprocess.CompletedProcess[str]:
    return subprocess.CompletedProcess(args=["gh"], returncode=returncode, stdout=stdout, stderr=stderr)


def test_is_bot_and_check_summary() -> None:
    assert ap.is_bot({"author": {"login": "renovate[bot]"}})
    assert ap.is_bot({"author": {"login": "google-labs-jules[bot]"}})
    assert not ap.is_bot({"author": {"login": "contributor"}})

    failed, pending = ap.check_summary(
        {"statusCheckRollup": [{"conclusion": "SUCCESS", "status": "COMPLETED"}]}
    )
    assert (failed, pending) == (False, False)

    failed, pending = ap.check_summary(
        {"statusCheckRollup": [{"conclusion": "FAILURE", "status": "COMPLETED"}]}
    )
    assert failed is True

    failed, pending = ap.check_summary({"statusCheckRollup": [{"status": "IN_PROGRESS"}]})
    assert (failed, pending) == (False, True)


def test_deduplicate_bot_prs_closes_older() -> None:
    prs = [
        {"number": 10, "title": "Bump foo", "author": {"login": "renovate[bot]"}},
        {"number": 15, "title": "bump foo", "author": {"login": "renovate[bot]"}},
        {"number": 12, "title": "bump foo", "author": {"login": "contributor"}},
    ]
    with patch.object(ap, "gh", return_value=_cp()) as mock_gh:
        closed = ap.deduplicate_bot_prs("FaserF", "demo", prs, dry_run=False)
    assert closed == {10}
    assert mock_gh.call_count == 1
    assert "close" in mock_gh.call_args.args


def test_process_pr_merges_green_bot_pr() -> None:
    now = datetime.now(UTC)
    pr = {
        "number": 42,
        "title": "Bump bar",
        "author": {"login": "renovate[bot]"},
        "isDraft": False,
        "mergeable": "MERGEABLE",
        "createdAt": (now - timedelta(hours=2)).isoformat(),
        "labels": [],
        "statusCheckRollup": [{"conclusion": "SUCCESS", "status": "COMPLETED"}],
    }
    with (
        patch.object(ap, "unresolved_review_threads", return_value=[]),
        patch.object(ap, "merge_pr", return_value=True) as mock_merge,
    ):
        assert ap.process_pr("FaserF", "demo", pr, [2], now, dry_run=False) == "merged"
    mock_merge.assert_called_once_with("FaserF", "demo", 42)


def test_process_pr_skips_human_pr() -> None:
    now = datetime.now(UTC)
    pr = {"number": 7, "title": "Fix bug", "author": {"login": "alice"}}
    with patch.object(ap, "gh") as mock_gh:
        out = ap.process_pr("FaserF", "demo", pr, [2], now, dry_run=False)
    assert "human PR by alice" in out
    mock_gh.assert_not_called()


def test_process_pr_renovate_rebase_deduplicated() -> None:
    now = datetime.now(UTC)
    pr = {
        "number": 11,
        "title": "Bump baz",
        "author": {"login": "renovate[bot]"},
        "isDraft": False,
        "mergeable": "CONFLICTING",
        "createdAt": now.isoformat(),
        "labels": [],
        "statusCheckRollup": [],
    }
    recent_comment = json.dumps(
        {"comments": [{"body": "@renovate rebase", "createdAt": (now - timedelta(hours=2)).isoformat()}]}
    )
    with patch.object(ap, "gh", return_value=_cp(stdout=recent_comment)) as mock_gh:
        assert ap.process_pr("FaserF", "demo", pr, [2], now, dry_run=False) == "renovate rebase already requested"
    assert mock_gh.call_count == 1


def test_process_pr_closes_stale_failing_jules_pr() -> None:
    now = datetime.now(UTC)
    pr = {
        "number": 99,
        "title": "[Jules] Refactor",
        "author": {"login": "google-labs-jules[bot]"},
        "isDraft": False,
        "mergeable": "MERGEABLE",
        "createdAt": (now - timedelta(days=10)).isoformat(),
        "labels": [],
        "statusCheckRollup": [{"conclusion": "FAILURE", "status": "COMPLETED"}],
    }
    with patch.object(ap, "gh", return_value=_cp()) as mock_gh:
        assert ap.process_pr("FaserF", "demo", pr, [2], now, dry_run=False) == "closed stale Jules PR"
    assert "close" in mock_gh.call_args.args


def test_escalate_pr_respects_label_and_cooldown() -> None:
    now = datetime.now(UTC)
    pr = {"number": 5, "labels": ["ai:ready"]}
    assert "skipped" in ap.escalate_pr("FaserF", "demo", pr, [2], now, dry_run=False)

    pr2 = {"number": 6, "labels": []}
    with patch.object(ap, "has_recent_solver_run", return_value=True):
        assert "skipped" in ap.escalate_pr("FaserF", "demo", pr2, [2], now, dry_run=False)

    with (
        patch.object(ap, "has_recent_solver_run", return_value=False),
        patch.object(ap, "gh", return_value=_cp()) as mock_gh,
    ):
        budget = [1]
        assert ap.escalate_pr("FaserF", "demo", pr2, budget, now, dry_run=False) == "escalated to ai-solver"
        assert budget[0] == 0
    assert mock_gh.call_count == 2
