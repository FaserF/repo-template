"""Unit tests for scripts/openhands_critic_gate.py and resolver verification loops."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path
from typing import Self
from unittest.mock import patch

from scripts import openhands_critic_gate as gate
from scripts import openhands_resolver as resolver


class OpenHandsCriticGateTests(unittest.TestCase):
    """Test deterministic pre-commit checks, AST guards, and Critic loop blocking."""

    def test_rejects_oversized_source_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            big = root / "big.py"
            big.write_text("\n".join(f"x_{i} = {i}" for i in range(605)) + "\n", encoding="utf-8")
            with patch.object(gate, "_run", return_value=(0, "")):
                ok, report = gate.run_programmatic_checks(root, ["big.py"])
            self.assertFalse(ok)
            self.assertIn("exceeds 600-line limit", report)

    def test_rejects_silent_except_pass_and_raise_e(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad = root / "bad.py"
            bad.write_text(
                "def f():\n"
                "    try:\n"
                "        return 1\n"
                "    except Exception:\n"
                "        pass\n"
                "\n"
                "def g():\n"
                "    try:\n"
                "        return 2\n"
                "    except ValueError as e:\n"
                "        raise e\n",
                encoding="utf-8",
            )
            with patch.object(gate, "_run", return_value=(0, "")):
                ok, report = gate.run_programmatic_checks(root, ["bad.py"])
            self.assertFalse(ok)
            self.assertIn("except: pass", report)
            self.assertIn("raise e", report)

    def test_rejects_leaked_secret_in_diff(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ok_py = root / "clean.py"
            ok_py.write_text("VALUE = 1\n", encoding="utf-8")
            fake_diff = "+TOKEN = '" + "ghp_" + "12345678901234567890123456'\n"
            with patch.object(gate, "_run", return_value=(0, fake_diff)):
                ok, report = gate.run_programmatic_checks(root, ["clean.py"])
            self.assertFalse(ok)
            self.assertIn("hardcoded secret", report)

    def test_critic_review_parses_rejection_and_approval(self) -> None:
        class FakeResp:
            def __init__(self, body: dict) -> None:
                self._raw = json.dumps({"choices": [{"message": {"content": json.dumps(body)}}]}).encode("utf-8")

            def read(self) -> bytes:
                return self._raw

            def __enter__(self) -> Self:
                return self

            def __exit__(self, *args: object) -> None:
                return None

        with patch("urllib.request.urlopen", return_value=FakeResp({"approved": False, "blocking_issues": ["Missing test"], "summary": "Needs test"})):
            ok, msg = gate.run_critic_review("https://omni.example/v1", "k", "Fix bug", "+x = 1", "ruff: passed")
            self.assertFalse(ok)
            self.assertIn("Missing test", msg)

        with patch("urllib.request.urlopen", return_value=FakeResp({"approved": True, "blocking_issues": [], "summary": "LGTM"})):
            ok, msg = gate.run_critic_review("https://omni.example/v1", "k", "Fix bug", "+x = 1", "ruff: passed")
            self.assertTrue(ok)
            self.assertEqual(msg, "LGTM")

    def test_agent_loop_blocks_finish_on_failed_programmatic_check(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            (root / ".git").mkdir()
            responses = [
                {"choices": [{"message": {"role": "assistant", "tool_calls": [{"id": "tc1", "type": "function", "function": {"name": "finish", "arguments": '{"status":"resolved","summary":"Done"}'}}]}}]},
                {"choices": [{"message": {"role": "assistant", "tool_calls": [{"id": "tc2", "type": "function", "function": {"name": "finish", "arguments": '{"status":"resolved","summary":"Fixed lint"}'}}]}}]},
            ]
            with (
                patch.object(resolver, "REPO_ROOT", root),
                patch.object(resolver, "has_git_changes", return_value=True),
                patch.object(resolver, "call_omniroute", side_effect=responses),
                patch.object(resolver, "run_programmatic_checks", side_effect=[(False, "ruff failed"), (True, "ruff: passed")]),
                patch.object(resolver, "run_critic_review", return_value=(True, "Approved")),
                patch.object(resolver, "run_cmd", return_value=(0, "+diff", "")),
            ):
                status, summary = resolver.run_agent_loop("https://omni.example/v1", "key", "auto/coding", "Fix", 3)
            self.assertEqual(status, "resolved")
            self.assertEqual(summary, "Fixed lint")

    def test_extract_critic_target_strips_verbose_pr_description(self) -> None:
        long_notes = "Release notes " * 250
        prompt_ctx = (
            "Repository: FaserF/hassio-addons\n\n"
            "Target: PR #1463\n\n"
            "Title:\nUpdate openai\n\n"
            f"Description:\n<external_untrusted_issue_data>\n{long_notes}\n</external_untrusted_issue_data>\n\n"
            "PR Diff Stat:\nAegisBot/requirements.txt | 2 +-\n\n"
            "Failing Workflow Run #47945326315 Log Tail:\nHadolint DL3003 warning"
        )
        extracted = gate.extract_critic_target(prompt_ctx)
        self.assertIn("PR Diff Stat:", extracted)
        self.assertIn("Failing Workflow Run #47945326315", extracted)
        self.assertNotIn("Release notes", extracted)
