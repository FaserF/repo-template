"""Unit tests for scripts/openhands_resolver.py."""

from __future__ import annotations

import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from scripts import openhands_resolver as resolver
from scripts import openhands_resolver_helpers as helpers


class OpenHandsResolverTests(unittest.TestCase):
    """Test safety bounds, secret checks, and OmniRoute agent execution."""

    def test_safe_repo_path_blocks_traversal_and_secrets(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            with patch.object(resolver, "REPO_ROOT", root):
                with self.assertRaises(ValueError):
                    resolver.safe_repo_path("../outside.txt")
                with self.assertRaises(ValueError):
                    resolver.safe_repo_path(".env")
                with self.assertRaises(ValueError):
                    resolver.safe_repo_path("creds/server.key")
                allowed = resolver.safe_repo_path("app/main.py")
                self.assertEqual(allowed, (root / "app/main.py").resolve())

    def test_main_requires_omniroute_credentials(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "gh_output.txt"
            env_updates = {
                "TARGET_NUMBER": "42",
                "GITHUB_REPOSITORY": "FaserF/example-repo",
                "GITHUB_RUN_ID": "12345",
                "OMNIROUTE_API_KEY": "",
                "OMNIROUTE_BASE_URL": "",
                "GITHUB_OUTPUT": str(out),
            }
            with patch.dict(os.environ, env_updates, clear=False):
                self.assertEqual(resolver.main(), 1)
            txt = out.read_text(encoding="utf-8")
            self.assertIn("resolver_status=blocked", txt)
            self.assertIn("OMNIROUTE_BASE_URL", txt)
            self.assertIn("OMNIROUTE_OPENHANDS_API_KEY", txt)
            self.assertIn("https://github.com/FaserF/example-repo/settings/secrets/actions", txt)
            self.assertIn("https://github.com/FaserF/example-repo/actions/runs/12345", txt)

    def test_main_handles_timeout_from_agent_loop_cleanly(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "gh_output.txt"
            env_updates = {
                "TARGET_NUMBER": "16",
                "IS_PR": "true",
                "GITHUB_REPOSITORY": "FaserF/repo-template",
                "GITHUB_RUN_ID": "99999",
                "OMNIROUTE_API_KEY": "test-key",
                "OMNIROUTE_BASE_URL": "https://omni.example/v1",
                "GITHUB_OUTPUT": str(out),
            }
            with (
                patch.dict(os.environ, env_updates, clear=False),
                patch.object(resolver, "count_recent_auto_commits", return_value=0),
                patch.object(
                    resolver, "build_context_prompt", return_value=("prompt", [])
                ),
                patch.object(
                    resolver,
                    "run_agent_loop",
                    side_effect=TimeoutError("The read operation timed out"),
                ),
            ):
                self.assertEqual(resolver.main(), 1)
            txt = out.read_text(encoding="utf-8")
            self.assertIn("resolver_status=blocked", txt)
            self.assertIn("TimeoutError", txt)
            self.assertIn("https://github.com/FaserF/repo-template/actions/runs/99999", txt)

    def test_main_reads_target_body_full_when_target_body_unset(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "gh_output.txt"
            env_updates = {
                "TARGET_NUMBER": "7",
                "TARGET_BODY": "",
                "TARGET_BODY_FULL": "Full body context",
                "OMNIROUTE_API_KEY": "test-key",
                "OMNIROUTE_BASE_URL": "https://omni.example/v1",
                "GITHUB_OUTPUT": str(out),
            }
            with (
                patch.dict(os.environ, env_updates, clear=False),
                patch.object(resolver, "count_recent_auto_commits", return_value=0),
                patch.object(resolver, "run_cmd", return_value=(0, "", "")),
                patch.object(
                    resolver, "build_context_prompt", return_value=("prompt", [])
                ) as build_mock,
                patch.object(
                    resolver, "run_agent_loop", return_value=("no_changes", "Done")
                ),
                patch.object(resolver, "has_unresolved_conflicts", return_value=False),
                patch.object(resolver, "has_git_changes", return_value=False),
            ):
                self.assertEqual(resolver.main(), 0)
            self.assertEqual(build_mock.call_args.args[5], "Full body context")

    def test_run_agent_loop_handles_edit_and_finish(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            sample = root / "demo.py"
            sample.write_text("VALUE = 1\n", encoding="utf-8")

            responses = [
                {
                    "choices": [
                        {
                            "message": {
                                "role": "assistant",
                                "tool_calls": [
                                    {
                                        "id": "tc1",
                                        "type": "function",
                                        "function": {
                                            "name": "edit_file",
                                            "arguments": '{"path": "demo.py", "target": "VALUE = 1", "replacement": "VALUE = 2"}',
                                        },
                                    }
                                ],
                            }
                        }
                    ]
                },
                {
                    "choices": [
                        {
                            "message": {
                                "role": "assistant",
                                "tool_calls": [
                                    {
                                        "id": "tc2",
                                        "type": "function",
                                        "function": {
                                            "name": "finish",
                                            "arguments": '{"status": "resolved", "summary": "Updated VALUE to 2 and verified."}',
                                        },
                                    }
                                ],
                            }
                        }
                    ]
                },
            ]

            with (
                patch.object(resolver, "REPO_ROOT", root),
                patch.object(resolver, "call_omniroute", side_effect=responses),
            ):
                status, summary = resolver.run_agent_loop(
                    "https://omni.example/v1",
                    "test-key",
                    "auto/coding",
                    "Fix demo",
                    5,
                )

            self.assertEqual(status, "resolved")
            self.assertIn("Updated VALUE to 2", summary)
            self.assertEqual(sample.read_text(encoding="utf-8"), "VALUE = 2\n")

    def test_fetch_failed_run_logs_falls_back_to_jobs_api(self) -> None:
        jobs_payload = {
            "jobs": [
                {
                    "id": 999,
                    "name": "Lint & Validate (AegisBot)",
                    "conclusion": "failure",
                    "steps": [{"name": "Hadolint", "conclusion": "failure"}],
                }
            ]
        }
        with (
            patch.object(helpers, "run_cmd", return_value=(0, "", "")),
            patch.object(helpers, "gh_api", return_value=jobs_payload),
            patch.object(
                helpers,
                "gh_api_text",
                return_value="step ok\n##[warning]./AegisBot/Dockerfile:20 DL3003 warning\n",
            ),
        ):
            logs = helpers.fetch_failed_run_logs("FaserF/hassio-addons", "47945326315", "tok")
        self.assertIn("Lint & Validate (AegisBot)", logs)
        self.assertIn("Hadolint", logs)
        self.assertIn("DL3003 warning", logs)

    def test_main_does_not_leak_omniroute_base_url_in_blocked_output(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "gh_output.txt"
            secret_url = "https://secret-omni.internal.example/v1"
            env_updates = {
                "TARGET_NUMBER": "96",
                "IS_PR": "false",
                "GITHUB_REPOSITORY": "FaserF/ha-finance-hub",
                "GITHUB_RUN_ID": "49319867930",
                "OMNIROUTE_API_KEY": "test-key",
                "OMNIROUTE_BASE_URL": secret_url,
                "GITHUB_OUTPUT": str(out),
            }
            with (
                patch.dict(os.environ, env_updates, clear=False),
                patch.object(resolver, "run_cmd", return_value=(0, "", "")),
                patch.object(
                    resolver, "build_context_prompt", return_value=("prompt", [])
                ),
                patch.object(
                    resolver,
                    "run_agent_loop",
                    side_effect=RuntimeError("HTTP Error 503: Service Unavailable"),
                ),
            ):
                self.assertEqual(resolver.main(), 1)
            txt = out.read_text(encoding="utf-8")
            self.assertIn("resolver_status=blocked", txt)
            self.assertNotIn(secret_url, txt)


if __name__ == "__main__":
    unittest.main()
