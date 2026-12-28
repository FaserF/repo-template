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
DOCS_SYNC_WF = REPO_ROOT / ".github" / "workflows" / "reusable-ha-docs-sync.yml"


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

    def test_reusable_ha_config_supports_redaction_dummies_and_beta_hygiene(
        self,
    ) -> None:
        raw = REUSABLE_WF.read_text(encoding="utf-8")
        self.assertIn("redaction_dummies_file", raw)
        self.assertIn("fromJSON(needs.prepare.outputs.versions)[0]", raw)
        self.assertNotIn("nonlocal replaced_total", raw)
        self.assertTrue(DOCS_SYNC_WF.is_file())
        parsed_docs = yaml.safe_load(DOCS_SYNC_WF.read_text(encoding="utf-8"))
        self.assertIn("timeout-minutes", parsed_docs["jobs"]["sync-docs"])

    def test_ha_config_docs_and_in_repo_readme_links(self) -> None:
        from scripts.ha_config_docs import sync_ha_config_docs
        from scripts.render_readme import render_readme

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github").mkdir()
            (root / ".github" / "repo-config.yml").write_text(
                yaml.safe_dump(
                    {
                        "type": "ha-config",
                        "pages": {"enabled": False},
                        "ha_config": {
                            "versions": ["beta"],
                            "redaction_dummies_file": "dummy_files/redaction_dummies.json",
                        },
                        "readme": {
                            "managed": True,
                            "owner": "FaserF",
                            "repo_name": "test-ha",
                            "title": "test-ha",
                            "mode": "auto",
                            "docs_mode": "repo",
                            "docs_url": "",
                        },
                    }
                ),
                encoding="utf-8",
            )
            (root / "configuration.yaml").write_text(
                "homeassistant:\ninput_boolean:\n  demo:\n    name: Demo\n",
                encoding="utf-8",
            )
            (root / "automations.yaml").write_text(
                "- id: a1\n  alias: 'Lights: Evening'\n  mode: single\n",
                encoding="utf-8",
            )
            (root / "scripts.yaml").write_text(
                "demo_script:\n  alias: Demo Script\n",
                encoding="utf-8",
            )
            (root / "docs").mkdir()
            (root / "docs" / "index.md").write_text("# Docs\n", encoding="utf-8")
            (root / "docs" / "automations.md").write_text(
                "# Automations\n", encoding="utf-8"
            )
            (root / "docs" / "scripts.md").write_text("# Scripts\n", encoding="utf-8")

            readme = render_readme(root)
            self.assertIn("docs/index.md", readme)
            self.assertIn("docs/automations.md", readme)
            self.assertNotIn("github.io/test-ha", readme)
            self.assertIn("Configuration Snapshot", readme)
            self.assertIn("`beta`", readme)

            changed = sync_ha_config_docs(
                root, yaml.safe_load((root / ".github" / "repo-config.yml").read_text())
            )
            self.assertEqual(len(changed), 2)
            self.assertIn("Lights: Evening", (root / "docs" / "automations.md").read_text())
            self.assertIn("script.demo_script", (root / "docs" / "scripts.md").read_text())


if __name__ == "__main__":
    unittest.main()
