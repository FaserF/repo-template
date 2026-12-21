"""Tests for the ha-config archetype and reusable HA config check workflow."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import yaml

from scripts.ci_matrix_detect import KNOWN_ARCHETYPES, detect_archetype
from scripts.fleet_sync.callers_ci import get_caller_workflow_ha_config_test
from scripts.fleet_sync.sync_apply import apply_sync_to_clone

REPO_ROOT = Path(__file__).resolve().parent.parent
REUSABLE_WF = REPO_ROOT / ".github" / "workflows" / "reusable-ha-config-test.yml"


class HaConfigTemplateTests(unittest.TestCase):
    """Validate ha-config archetype detection, caller generation, and workflow schema."""

    def test_known_archetypes_contains_ha_config(self) -> None:
        self.assertIn("ha-config", KNOWN_ARCHETYPES)

    def test_detect_archetype_explicit_and_auto(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "configuration.yaml").write_text(
                "homeassistant:\n", encoding="utf-8"
            )
            self.assertEqual(detect_archetype(root, {}), "ha-config")
            self.assertEqual(detect_archetype(root, {"type": "ha-config"}), "ha-config")

    def test_caller_workflow_references_reusable_ha_config_test(self) -> None:
        yml = get_caller_workflow_ha_config_test()
        parsed = yaml.safe_load(yml)
        self.assertEqual(parsed["name"], "HA Config Check")
        uses = parsed["jobs"]["ha-config"]["uses"]
        self.assertIn("reusable-ha-config-test.yml@", uses)
        on_block = parsed.get(True) or parsed.get("on")
        self.assertIn("schedule", on_block)
        self.assertIn("workflow_dispatch", on_block)

    def test_reusable_workflow_has_expected_jobs_and_inputs(self) -> None:
        parsed = yaml.safe_load(REUSABLE_WF.read_text(encoding="utf-8"))
        on_block = parsed.get(True) or parsed.get("on")
        inputs = on_block["workflow_call"]["inputs"]
        for key in (
            "versions",
            "secrets_file",
            "strip_marker",
            "auto_merge_ai_pr",
            "runner",
        ):
            self.assertIn(key, inputs)
        jobs = parsed["jobs"]
        for job in (
            "prepare",
            "config-check",
            "auto-merge-ai-pr",
            "report-beta-failure",
        ):
            self.assertIn(job, jobs)
            self.assertIn("timeout-minutes", jobs[job])
            self.assertIn("self-hosted", str(jobs[job]["runs-on"]))

    def test_apply_sync_to_ha_config_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            clone = Path(tmp)
            (clone / "configuration.yaml").write_text(
                "homeassistant:\n", encoding="utf-8"
            )
            wf_dir = clone / ".github" / "workflows"
            wf_dir.mkdir(parents=True)
            (wf_dir / "mega-linter.yml").write_text("name: old\n", encoding="utf-8")
            (wf_dir / "automerge-dependabot.yml").write_text(
                "name: old\n", encoding="utf-8"
            )
            apply_sync_to_clone(clone, "FaserF/test-ha-config", template_dir=REPO_ROOT)
            self.assertTrue((wf_dir / "ha-config-test.yml").is_file())
            self.assertFalse((wf_dir / "release.yml").is_file())
            self.assertFalse((wf_dir / "dev-bump.yml").is_file())
            self.assertFalse((wf_dir / "scheduled-beta.yml").is_file())
            self.assertFalse((wf_dir / "mega-linter.yml").is_file())
            self.assertFalse((wf_dir / "automerge-dependabot.yml").is_file())


if __name__ == "__main__":
    unittest.main()
