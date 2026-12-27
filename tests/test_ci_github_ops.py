"""Tests for scripts/ci_github_ops.py CLI subcommands."""

from __future__ import annotations

import unittest
from unittest.mock import patch

from scripts import ci_github_ops


class CiGithubOpsTests(unittest.TestCase):
    def test_fetch_latest_release_maps_fields(self) -> None:
        with patch.object(
            ci_github_ops,
            "github_request",
            return_value={
                "tag_name": "v1.2.3",
                "name": "v1.2.3",
                "html_url": "https://github.com/o/r/releases/tag/v1.2.3",
                "published_at": "2026-12-27T00:00:00Z",
                "body": "notes",
            },
        ):
            res = ci_github_ops.fetch_latest_release("o/r", token="tok")
        self.assertEqual(res["tag_name"], "v1.2.3")
        self.assertEqual(res["body"], "notes")

    def test_tag_has_release_handles_404_and_found(self) -> None:
        with patch.object(ci_github_ops, "github_request", return_value=None):
            self.assertFalse(ci_github_ops.tag_has_release("o/r", "v0.9.0", token="tok"))
        with patch.object(ci_github_ops, "github_request", return_value={"id": 42}):
            self.assertTrue(ci_github_ops.tag_has_release("o/r", "v0.9.0", token="tok"))

    def test_upsert_pr_creates_and_updates(self) -> None:
        calls: list[tuple[str, str]] = []

        def fake_req(path: str, method: str = "GET", **kwargs: object) -> object:
            calls.append((method, path))
            if method == "GET":
                return []
            if method == "POST" and path.endswith("/pulls"):
                return {"number": 7, "html_url": "https://github.com/o/r/pull/7"}
            return {}

        with patch.object(ci_github_ops, "github_request", side_effect=fake_req):
            res = ci_github_ops.upsert_pr(
                "o/r", head="bot/bump", base="main", title="bump", body="b", labels=["auto"], token="tok"
            )
        self.assertEqual(res["action"], "created")
        self.assertEqual(res["number"], 7)
        self.assertIn(("POST", "/repos/o/r/issues/7/labels"), calls)

        calls.clear()

        def fake_update(path: str, method: str = "GET", **kwargs: object) -> object:
            calls.append((method, path))
            if method == "GET":
                return [{"number": 9, "html_url": "https://github.com/o/r/pull/9"}]
            return {"number": 9, "html_url": "https://github.com/o/r/pull/9"}

        with patch.object(ci_github_ops, "github_request", side_effect=fake_update):
            res = ci_github_ops.upsert_pr(
                "o/r", head="bot/bump", base="main", title="bump2", body="b2", token="tok"
            )
        self.assertEqual(res["action"], "updated")
        self.assertEqual(res["number"], 9)
        self.assertIn(("PATCH", "/repos/o/r/pulls/9"), calls)

    def test_dispatch_repo_posts_event(self) -> None:
        with patch.object(ci_github_ops, "github_request", return_value=None) as mock_req:
            res = ci_github_ops.dispatch_repo(
                "o/r", event_type="catalog-sync", payload={"addon": "cevlon"}, token="tok"
            )
        self.assertTrue(res["dispatched"])
        mock_req.assert_called_once()
        _, kwargs = mock_req.call_args
        self.assertEqual(kwargs["method"], "POST")
        self.assertEqual(kwargs["body"]["event_type"], "catalog-sync")

    def test_check_ci_green_on_sha_returns_match_or_false(self) -> None:
        with patch.object(
            ci_github_ops,
            "github_request",
            return_value={
                "workflow_runs": [
                    {"id": 101, "run_number": 42, "conclusion": "failure", "event": "push"},
                    {"id": 202, "run_number": 43, "conclusion": "success", "event": "push"},
                ]
            },
        ):
            res = ci_github_ops.check_ci_green_on_sha("o/r", "abc123", token="tok")
        self.assertTrue(res["green"])
        self.assertEqual(res["run_id"], 202)
        self.assertEqual(res["run_number"], 43)

        with patch.object(ci_github_ops, "github_request", return_value={"workflow_runs": []}):
            res2 = ci_github_ops.check_ci_green_on_sha("o/r", "abc123", token="tok")
        self.assertFalse(res2["green"])


if __name__ == "__main__":
    unittest.main()
