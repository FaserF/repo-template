"""Unit tests for stateless fleet_ai_scanner."""

from __future__ import annotations

import json
import subprocess
from datetime import UTC, datetime, timedelta
from pathlib import Path
from unittest.mock import patch

from scripts import fleet_ai_scanner as scanner


def _cp(stdout: str = "", returncode: int = 0, stderr: str = "") -> subprocess.CompletedProcess[str]:
    return subprocess.CompletedProcess(args=["gh"], returncode=returncode, stdout=stdout, stderr=stderr)


def test_is_excluded_issue() -> None:
    assert scanner.is_excluded_issue({"title": "Dependency Dashboard", "labels": [], "author": {"login": "u"}})
    assert scanner.is_excluded_issue({"title": "Bug", "labels": [{"name": "wontfix"}], "author": {"login": "u"}})
    assert scanner.is_excluded_issue({"title": "Bump", "labels": [], "author": {"login": "renovate[bot]"}})
    assert not scanner.is_excluded_issue({"title": "Real bug", "labels": [{"name": "ai:ready"}], "author": {"login": "alice"}})


def test_has_recent_solver_run_cooldown() -> None:
    now = datetime.now(UTC)
    recent = json.dumps([{"status": "completed", "createdAt": (now - timedelta(hours=3)).isoformat()}])
    with patch.object(scanner, "gh", return_value=_cp(stdout=recent)):
        assert scanner.has_recent_solver_run("FaserF/demo", now) is True

    old = json.dumps([{"status": "completed", "createdAt": (now - timedelta(hours=20)).isoformat()}])
    with patch.object(scanner, "gh", return_value=_cp(stdout=old)):
        assert scanner.has_recent_solver_run("FaserF/demo", now) is False

    active = json.dumps([{"status": "in_progress", "createdAt": (now - timedelta(hours=20)).isoformat()}])
    with patch.object(scanner, "gh", return_value=_cp(stdout=active)):
        assert scanner.has_recent_solver_run("FaserF/demo", now) is True


def test_scan_and_dispatch_respects_cooldown_and_max(tmp_path: Path) -> None:
    manifest = tmp_path / "fleet.yml"
    manifest.write_text("repos:\n  - name: r1\n  - name: r2\n  - name: r3\n", encoding="utf-8")
    issues = [
        {"repo": "FaserF/r1", "kind": "issue", "target_number": "1", "reason": "ready #1"},
        {"repo": "FaserF/r2", "kind": "issue", "target_number": "2", "reason": "ready #2"},
    ]
    with (
        patch.object(scanner, "find_ready_issues", return_value=issues),
        patch.object(scanner, "find_failed_ci_run", return_value={"repo": "FaserF/r3", "kind": "ci_failure", "target_number": "", "reason": "fail"}),
        patch.object(scanner, "has_recent_solver_run", side_effect=lambda r, _: r == "FaserF/r1"),
        patch.object(scanner, "dispatch_solver", return_value=True) as mock_dispatch,
    ):
        summary = scanner.scan_and_dispatch(manifest, "FaserF", max_dispatch=2, dry_run=False)
    assert summary["repos_scanned"] == 3
    assert summary["candidates"] == 3
    assert summary["skipped_cooldown"] == 1
    assert summary["dispatched"] == 2
    assert mock_dispatch.call_count == 2
