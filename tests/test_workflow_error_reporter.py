"""Tests for scripts/workflow_error_reporter.py."""

from __future__ import annotations

from unittest import mock

from scripts.workflow_error_reporter import classify_failure, upsert_template_issue


def test_ignores_target_repo_test_and_lint_failures() -> None:
    clf = classify_failure(
        "CI",
        "FAILED tests/test_init.py::test_setup - AssertionError\nruff check failed",
        "Run Pytest Test Suite",
    )
    assert clf.kind == "repo_failure"


def test_detects_template_script_crash_and_workflow_syntax() -> None:
    clf_script = classify_failure(
        "Release",
        "Traceback (most recent call last):\n  File \"/tmp/fleet-scripts/release_details.py\", line 10\nKeyError: 'tag'",
        "Compute Release Metadata",
    )
    assert clf_script.kind == "template_bug"
    assert clf_script.category == "template_script_crash"
    assert clf_script.fingerprint.startswith("wf-err:template_script_crash:")

    clf_action = classify_failure(
        "CI",
        "Error: Unable to resolve action `actions/nonexistent@v99`",
        "Checkout",
    )
    assert clf_action.kind == "template_bug"
    assert clf_action.category == "broken_action_ref"


def test_deduplicates_without_comment_spam() -> None:
    clf = classify_failure(
        "CI", "Invalid workflow file: .github/workflows/ci.yml#L10", "Init"
    )
    existing = [
        {
            "number": 42,
            "state": "open",
            "body": f"<!-- wf-fingerprint:{clf.fingerprint} -->\n| `FaserF/ha-a` | `CI` | [View Run](https://example.com/1) |\n",
        }
    ]
    with mock.patch("scripts.workflow_error_reporter.subprocess.run") as run_mock:
        # Same repo -> already tracked, no edit/comment
        assert (
            upsert_template_issue(
                existing_issues=existing,
                classification=clf,
                repo_full_name="FaserF/ha-a",
                workflow_name="CI",
                run_url="https://example.com/1",
                dry_run=False,
            )
            == "already_tracked"
        )
        run_mock.assert_not_called()

        # New repo hitting same template bug -> updates body in-place (no new issue, no comment)
        assert (
            upsert_template_issue(
                existing_issues=existing,
                classification=clf,
                repo_full_name="FaserF/ha-b",
                workflow_name="CI",
                run_url="https://example.com/2",
                dry_run=False,
            )
            == "updated_existing"
        )
        assert run_mock.call_count == 1
        assert run_mock.call_args[0][0][:3] == ["gh", "issue", "edit"]
