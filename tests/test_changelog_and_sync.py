"""Tests for generate_changelog.py, release_sync.py, and dynamic fleet_template_sync.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = REPO_ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import fleet_template_sync as fts
import generate_changelog as gc
import release_sync as rs
import template_sync_lib as tlib


class ChangelogAndSyncTests(unittest.TestCase):
    """Test unified changelog rendering, paired sync gating, and dynamic PR summaries."""

    def test_all_template_scripts_declare_version(self) -> None:
        versions = tlib.collect_template_script_versions(REPO_ROOT)
        expected = {
            "check_private_data.py",
            "generate_changelog.py",
            "openhands_resolver.py",
            "release_details.py",
            "release_sync.py",
            "update_templates.py",
            "version_manager.py",
        }
        self.assertTrue(expected.issubset(versions.keys()))
        for name, ver in versions.items():
            self.assertNotEqual(ver, "legacy", f"Missing __version__ in {name}")
        self.assertNotEqual(fts.__version__, "legacy")
        self.assertNotEqual(tlib.__version__, "legacy")

    def test_changelog_categorize_and_formats(self) -> None:
        raw_lines = [
            "abc1234 Fabian Seitz <fabian@example.com> || feat(googlehome): autonomous E2EE extraction",
            "def5678 Contributor <ext@users.noreply.github.com> || fix: prevent crash on startup",
            "1112223 faserf-hermes-agent[bot] <bot@users.noreply.github.com> || 🚀 release(googlehome): version bump [skip-tests]",
            "3334445 faserf-hermes-agent[bot] <bot@users.noreply.github.com> || chore: bump versions for all addons",
        ]
        buckets, authors = gc.categorize_commits(
            raw_lines,
            repo="FaserF/hassio-addons",
            addon_slug="googlehome",
            allow_api=False,
        )
        self.assertEqual(len(buckets["feat"]), 1)
        self.assertEqual(len(buckets["fix"]), 1)
        self.assertEqual(len(buckets["chore"]), 0)

        gh_md = gc.render_changelog(
            buckets,
            authors,
            repo="FaserF/hassio-addons",
            from_tag="v0.1.3",
            total_raw=4,
        )
        self.assertIn("### ✨ New Features", gh_md)
        self.assertIn("thanks to @ext", gh_md)
        self.assertIn("significant changes", gh_md)

        file_md = gc.render_changelog(
            buckets,
            authors,
            repo="FaserF/hassio-addons",
            output_format="changelog-md",
            heading="## 0.1.4 (2026-12-02)",
        )
        self.assertTrue(file_md.startswith("## 0.1.4 (2026-12-02)"))
        self.assertNotIn("significant changes", file_md)

    def test_release_sync_gating_and_hotfix_skip(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / ".github").mkdir()
            (tmp_path / ".github" / "hermes-repo.yml").write_text(
                "releases:\n  release_sync:\n    enabled: true\n    counterpart_repo: FaserF/hassio-addons\n    counterpart_type: ha-addon\n    counterpart_app: whatsapp\n",
                encoding="utf-8",
            )
            import os

            orig = Path.cwd()
            try:
                os.chdir(tmp_path)
                ok_hf, msg_hf = rs.dispatch_counterpart_sync(
                    version="2.1.10.1", dry_run=True
                )
                self.assertFalse(ok_hf)
                self.assertIn("hotfix", msg_hf)

                with mock.patch.object(
                    rs, "fetch_counterpart_version", return_value="2.1.10"
                ):
                    ok_sync, msg_sync = rs.dispatch_counterpart_sync(
                        version="2.1.11", dry_run=True
                    )
                    self.assertTrue(ok_sync)
                    self.assertIn("orchestrator-release.yaml", msg_sync)
                    self.assertIn("sync_counterpart=false", msg_sync)

                with mock.patch.object(
                    rs, "fetch_counterpart_version", return_value="2.1.11.1"
                ):
                    ok_skip, msg_skip = rs.dispatch_counterpart_sync(
                        version="2.1.11", dry_run=True
                    )
                    self.assertFalse(ok_skip)
                    self.assertIn("already at 2.1.11.1", msg_skip)
            finally:
                os.chdir(orig)

    def test_dynamic_fleet_sync_pr_summary_and_versions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            clone = Path(tmp) / "ha-whatsapp"
            (clone / ".github" / "workflows").mkdir(parents=True)
            (clone / "custom_components" / "whatsapp").mkdir(parents=True)
            (clone / ".github" / "workflows" / "release.yml").write_text(
                "jobs:\n  release:\n    uses: FaserF/repo-template/.github/workflows/reusable-release.yml@v1.0.24\n",
                encoding="utf-8",
            )
            (clone / ".github" / "template-sync.json").write_text(
                json.dumps({"scripts": {"version_manager.py": "1.0.0"}}),
                encoding="utf-8",
            )
            changes = fts.apply_sync_to_clone(
                clone, "FaserF/ha-whatsapp", template_dir=REPO_ROOT
            )
            self.assertTrue(changes.has_changes())
            title, body = tlib.build_dynamic_pr_summary(changes)
            self.assertIn("chore(ci): sync repo-template", title)
            self.assertIn("`release.yml` | updated | `v1.0.24` | `v1`", body)
            self.assertIn(
                "`version_manager.py` | centralized | `1.0.0` | `2.0.0`", body
            )
            self.assertIn("`release_sync.py` | centralized | `—` | `1.0.0`", body)
            hermes_txt = (clone / ".github" / "hermes-repo.yml").read_text(
                encoding="utf-8"
            )
            self.assertIn("counterpart_app: whatsapp", hermes_txt)


if __name__ == "__main__":
    unittest.main()
