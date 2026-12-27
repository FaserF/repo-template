"""Tests for generate_changelog.py, release_sync.py, and dynamic fleet_template_sync.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from scripts import fleet_sync as tlib
from scripts import fleet_template_sync as fts
from scripts import generate_changelog as gc
from scripts import release_sync as rs
from scripts import smart_beta as sb

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = REPO_ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))


class ChangelogAndSyncTests(unittest.TestCase):
    """Test unified changelog rendering, paired sync gating, and dynamic PR summaries."""

    def test_all_template_scripts_declare_version(self) -> None:
        versions = tlib.collect_template_script_versions(REPO_ROOT)
        expected = {
            "ai_critic_gate.py",
            "ai_release_verify.py",
            "ai_solver.py",
            "check_private_data.py",
            "generate_changelog.py",
            "pr_reviewer.py",
            "release_details.py",
            "release_sync.py",
            "smart_beta.py",
            "update_templates.py",
            "version_manager.py",
        }
        self.assertTrue(expected.issubset(versions.keys()))
        for name, ver in versions.items():
            self.assertNotEqual(ver, "legacy", f"Missing __version__ in {name}")
        self.assertNotEqual(fts.__version__, "legacy")

    def test_changelog_categorize_and_formats(self) -> None:
        raw_lines = [
            "abc1234 Fabian Seitz <fabian@example.com> || feat(googlehome): autonomous E2EE extraction (#42)",
            "def5678 Contributor <ext@users.noreply.github.com> || fix: prevent crash on startup (fixes #99)",
            "aaa1111 Fabian Seitz <fabian@example.com> || fix(translations): Italian review",
            "bbb2222 Fabian Seitz <fabian@example.com> || fix(lint): silence ruff rule",
            "ccc3333 Fabian Seitz <fabian@example.com> || V1.0.2",
            "ddd4444 faserf-hermes-agent[bot] <bot@users.noreply.github.com> || ci: standardize workflows, issue triage and agent guidelines (#18)",
            "1112223 faserf-hermes-agent[bot] <bot@users.noreply.github.com> || 🚀 release(googlehome): version bump [skip-tests]",
            "3334445 faserf-hermes-agent[bot] <bot@users.noreply.github.com> || chore: bump versions for all addons",
            "e010001 Fabian Seitz <fabian@example.com> || Add missing exception",
            "e010002 Fabian Seitz <fabian@example.com> || Fix flaky sync",
            "e010003 Fabian Seitz <fabian@example.com> || Fix flaky sync",
            "e010004 Fabian Seitz <fabian@example.com> || Fix flaky sync",
            "e010005 Fabian Seitz <fabian@example.com> || Fix flaky sync",
        ]
        buckets, authors = gc.categorize_commits(
            raw_lines,
            repo="FaserF/hassio-addons",
            addon_slug="googlehome",
            allow_api=False,
        )
        self.assertEqual(len(buckets["feat"]), 1)
        self.assertEqual(len(buckets["fix"]), 2)
        self.assertEqual(len(buckets["ui"]), 1)
        self.assertEqual(len(buckets["ci"]), 1)
        self.assertEqual(len(buckets["chore"]), 0)
        self.assertEqual(len(buckets["other"]), 1)

        gh_md = gc.render_changelog(
            buckets,
            authors,
            repo="FaserF/hassio-addons",
            from_tag="v0.1.3",
            total_raw=len(raw_lines),
        )
        self.assertIn("### ✨ New Features", gh_md)
        self.assertIn("[#42](https://github.com/FaserF/hassio-addons/issues/42)", gh_md)
        self.assertIn("### 🎨 UI / Translations", gh_md)
        self.assertIn("🛠️ Developer & Maintenance Changes (2)", gh_md)
        self.assertIn("### 🔗 Resolved Issues", gh_md)
        self.assertIn("[#99](https://github.com/FaserF/hassio-addons/issues/99)", gh_md)
        self.assertIn("### 🙌 Contributors", gh_md)
        self.assertIn("Thank you to @ext for contributing", gh_md)
        self.assertIn("+1 more", gh_md)
        self.assertNotIn("V1.0.2", gh_md)
        self.assertNotIn("standardize workflows", gh_md)

        file_md = gc.render_changelog(
            buckets,
            authors,
            repo="FaserF/hassio-addons",
            output_format="changelog-md",
            heading="## 0.1.4 (2026-12-02)",
        )
        self.assertTrue(file_md.startswith("## 0.1.4 (2026-12-02)"))
        self.assertNotIn("Developer & Maintenance Changes", file_md)
        self.assertNotIn("significant changes", file_md)

        single_md = gc.render_changelog(
            {
                k: ([buckets["feat"][0]] if k == "feat" else [])
                for k in gc.CATEGORY_ORDER
            },
            authors,
            repo="FaserF/hassio-addons",
            from_tag="v0.1.3",
            total_raw=1,
        )
        self.assertIn("1 significant change from 1 commit since `v0.1.3`.", single_md)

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

                (tmp_path / ".github" / "hermes-repo.yml").write_text(
                    "releases:\n"
                    "  release_sync:\n"
                    "    enabled: true\n"
                    "    counterpart_repo: FaserF/hassio-addons\n"
                    "    counterpart_type: ha-addon\n"
                    "    counterpart_app: AegisBot\n"
                    "    sync_mode: bump\n"
                    "    bump_level: patch\n",
                    encoding="utf-8",
                )
                with mock.patch.object(rs, "fetch_counterpart_version") as m_fetch:
                    ok_bump, msg_bump = rs.dispatch_counterpart_sync(
                        version="0.1.0", dry_run=True
                    )
                    m_fetch.assert_not_called()
                    self.assertTrue(ok_bump)
                    self.assertIn("orchestrator-release.yaml", msg_bump)
                    self.assertIn("-f App=AegisBot", msg_bump)
                    self.assertIn("-f version=patch", msg_bump)
                    self.assertNotIn("custom_version=", msg_bump)
                    self.assertIn("sync_counterpart=false", msg_bump)
            finally:
                os.chdir(orig)

    def test_reusable_release_has_cross_repo_sync_token_steps(self) -> None:
        wf_txt = (
            REPO_ROOT / ".github" / "workflows" / "reusable-release.yml"
        ).read_text(encoding="utf-8")
        self.assertIn("id: sync-target", wf_txt)
        self.assertIn("id: sync-token", wf_txt)
        self.assertIn("owner: ${{ steps.sync-target.outputs.owner }}", wf_txt)
        self.assertIn("repositories: ${{ steps.sync-target.outputs.repo }}", wf_txt)
        self.assertIn("steps.sync-token.outputs.token", wf_txt)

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
            self.assertIn(
                f"`release.yml` | updated | `v1.0.24` | `{tlib.TEMPLATE_VERSION}`", body
            )
            from scripts import release_sync as rs
            from scripts import version_manager as vm

            self.assertIn(
                f"`version_manager.py` | centralized | `1.0.0` | `{vm.__version__}`",
                body,
            )
            self.assertIn(
                f"`release_sync.py` | centralized | `—` | `{rs.__version__}`", body
            )
            caller_rel = tlib.get_caller_workflow_release()
            self.assertIn(
                "github.event_name != 'workflow_dispatch' || inputs.sync_counterpart != false",
                caller_rel,
            )
            self.assertNotIn("&& inputs.sync_counterpart != false || true", caller_rel)
            hermes_txt = (clone / ".github" / "repo-config.yml").read_text(
                encoding="utf-8"
            )
            self.assertIn("counterpart_app: whatsapp", hermes_txt)
            self.assertTrue(
                (clone / ".github" / "workflows" / "dev-bump.yml").is_file()
            )
            self.assertTrue(
                (clone / ".github" / "workflows" / "scheduled-beta.yml").is_file()
            )

    def test_smart_beta_cooldown_and_signal_filters(self) -> None:
        import datetime
        import os

        now = datetime.datetime(2026, 12, 2, tzinfo=datetime.UTC)
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / ".github").mkdir()
            (tmp_path / ".github" / "hermes-repo.yml").write_text(
                "type: ha-integration\nreleases:\n  auto_beta: true\n",
                encoding="utf-8",
            )
            orig = Path.cwd()
            try:
                os.chdir(tmp_path)
                with (
                    mock.patch.object(sb, "_run_git") as m_git,
                    mock.patch.object(sb, "_latest_release_timestamp") as m_ts,
                ):
                    m_git.side_effect = [
                        "v1.3.0",
                        "abc||renovate[bot]||r@b||chore(deps): bump x\ndef||Fabian||f@e||docs: update readme",
                    ]
                    m_ts.return_value = now - datetime.timedelta(days=10)
                    should, _, _, reason = sb.evaluate_smart_beta(now=now)
                    self.assertFalse(should)
                    self.assertIn("insufficient signal", reason)

                    m_git.side_effect = [
                        "v1.3.0",
                        "abc||Fabian||f@e||fix: crash on startup",
                    ]
                    m_ts.return_value = now - datetime.timedelta(days=2)
                    should_cd, _, _, reason_cd = sb.evaluate_smart_beta(now=now)
                    self.assertFalse(should_cd)
                    self.assertIn("cooldown", reason_cd)

                    m_git.side_effect = [
                        "v1.3.0",
                        "abc||Fabian||f@e||feat: new sensor",
                    ]
                    m_ts.return_value = now - datetime.timedelta(days=10)
                    should_ok, new_ver, prev, _ = sb.evaluate_smart_beta(now=now)
                    self.assertTrue(should_ok)
                    self.assertEqual(prev, "v1.3.0")
                    self.assertEqual(new_ver, "1.3.1b0")
            finally:
                os.chdir(orig)

    def test_release_details_resolves_tag_push_when_input_tag_empty(self) -> None:
        import os

        from scripts import release_details as rd

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            gh_out = tmp_path / "gh_output.txt"
            env = {
                "GITHUB_REPOSITORY": "FaserF/ha-db_infoscreen",
                "INPUT_TAG_NAME": "",
                "GITHUB_EVENT_NAME": "push",
                "GITHUB_REF": "refs/tags/v2026.11.2",
                "GITHUB_REF_NAME": "v2026.11.2",
                "CHANNEL": "stable",
                "BUMP_LEVEL": "patch",
                "GITHUB_OUTPUT": str(gh_out),
            }
            orig = Path.cwd()
            try:
                os.chdir(tmp_path)
                with (
                    mock.patch.dict("os.environ", env, clear=False),
                    mock.patch.object(rd, "run_git", return_value=""),
                    mock.patch.object(rd, "collect_commits", return_value=[]),
                ):
                    rc = rd.main()
            finally:
                os.chdir(orig)
            self.assertEqual(rc, 0)
            out_text = gh_out.read_text(encoding="utf-8")
            self.assertIn("tag=v2026.11.2", out_text)
            self.assertIn("version=2026.11.2", out_text)

    def test_changelog_user_facing_breaking_since_and_prepend(self) -> None:
        from scripts import changelog_format as cf
        from scripts import changelog_lib as cl

        with mock.patch("subprocess.check_output", return_value=b"") as m_out:
            cl.collect_commits(
                from_ref="v1.0.0",
                to_ref="HEAD",
                paths=["scripts/"],
                since="2026-12-01",
                until="2026-12-27",
            )
            called_args = m_out.call_args_list[0][0][0]
            self.assertIn("--since=2026-12-01", called_args)
            self.assertIn("--until=2026-12-27", called_args)

        lines = [
            "a1b2c3d Alice <a@example.com> || feat: Add dark mode support.",
            "b2c3d4e Bob <b@example.com> || refactor: split helper module",
            "c3d4e5f Carol <c@example.com> || chore: BREAKING CHANGE: drop legacy v1 endpoint.",
            "d4e5f6a Dan <d@example.com> || test: add unit tests for parser",
        ]
        buckets, authors = gc.categorize_commits(
            lines, repo="FaserF/demo", allow_api=False, user_facing=True
        )
        self.assertEqual(len(buckets["feat"]), 1)
        self.assertFalse(buckets["feat"][0]["display"].endswith("."))
        self.assertEqual(len(buckets["breaking"]), 1)
        self.assertEqual(len(buckets["refactor"]), 0)
        self.assertEqual(len(buckets["test"]), 0)
        self.assertEqual(len(buckets["chore"]), 0)

        rendered = gc.render_changelog(
            buckets,
            authors,
            repo="FaserF/demo",
            output_format="changelog-md",
            heading="## 2.0.0 (2026-12-27)",
            user_facing=True,
        )
        self.assertIn("BREAKING CHANGE", rendered)
        self.assertNotIn("Code Improvements", rendered)
        self.assertNotIn("Developer & Maintenance Changes", rendered)

        with tempfile.TemporaryDirectory() as tmp:
            cl_path = Path(tmp) / "CHANGELOG.md"
            cl_path.write_text("# Changelog\n\nAll notable changes.\n\n## 1.0.0\n\n- Old item\n", encoding="utf-8")
            cf.write_changelog_output(rendered, cl_path, prepend=True)
            updated = cl_path.read_text(encoding="utf-8")
            self.assertTrue(updated.startswith("# Changelog\n\nAll notable changes.\n\n## 2.0.0 (2026-12-27)"))
            self.assertIn("## 1.0.0\n\n- Old item", updated)


if __name__ == "__main__":
    unittest.main()
