"""Unit tests for version_manager.py and release_details.py release-channel handling."""

from __future__ import annotations

import datetime
import sys
import tempfile
import unittest
from pathlib import Path

from scripts import release_details as rd
from scripts import version_manager as vm

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))


class VersionChannelTests(unittest.TestCase):
    """Test SemVer/CalVer/Hotfix channel classification, bumps, and file I/O."""

    def test_classify_channel(self) -> None:
        self.assertEqual(vm.classify_channel("7.0.0"), "stable")
        self.assertEqual(vm.classify_channel("v2.2.0"), "stable")
        self.assertEqual(vm.classify_channel("2.1.10.1"), "stable")
        self.assertEqual(vm.classify_channel("7.0.0-rc14"), "rc")
        self.assertEqual(vm.classify_channel("7.0.0-rc.9"), "rc")
        self.assertEqual(vm.classify_channel("2.2.0rc1"), "rc")
        self.assertEqual(vm.classify_channel("7.0.0-beta.1"), "prerelease")
        self.assertEqual(vm.classify_channel("0.2.0-beta.3"), "prerelease")
        self.assertEqual(vm.classify_channel("2.2.0-dev0"), "prerelease")
        self.assertEqual(vm.classify_channel("2.2.0b0"), "prerelease")
        self.assertEqual(vm.classify_channel("Unknown"), "unknown")
        self.assertEqual(vm.classify_channel(""), "unknown")

    def test_calculate_version_semver_calver_and_hotfix(self) -> None:
        now = datetime.datetime(2026, 12, 1, tzinfo=datetime.UTC)
        self.assertEqual(
            vm.calculate_version("stable", "minor", curr="2.1.10", now=now), "2.2.0"
        )
        self.assertEqual(
            vm.calculate_version("stable", "hotfix", curr="2.1.10", now=now), "2.1.10.1"
        )
        self.assertEqual(
            vm.calculate_version("stable", "hotfix", curr="2.1.10.1", now=now),
            "2.1.10.2",
        )
        self.assertEqual(
            vm.calculate_version("stable", "patch", curr="2.1.10.1", now=now), "2.1.11"
        )
        self.assertEqual(
            vm.calculate_version("stable", "patch", curr="2026.11.2", now=now),
            "2026.12.0",
        )
        self.assertEqual(
            vm.calculate_version("stable", "hotfix", curr="2026.12.0", now=now),
            "2026.12.0.1",
        )
        self.assertEqual(
            vm.calculate_version("beta", "patch", curr="0.2.0-beta.3", now=now),
            "0.2.0-beta.4",
        )
        self.assertEqual(
            vm.calculate_version("rc", "minor", curr="2.1.10", now=now), "2.2.0-rc.0"
        )
        self.assertEqual(
            vm.calculate_version("rc", "patch", curr="2.2.0-rc.0", now=now),
            "2.2.0-rc.1",
        )
        self.assertEqual(
            vm.calculate_version("stable", "patch", curr="2.2.0-rc.1", now=now), "2.2.0"
        )
        self.assertEqual(
            vm.calculate_version("beta", "patch", curr="2.2.0-dev0", now=now), "2.2.0b0"
        )
        self.assertEqual(
            vm.calculate_version("rc", "patch", curr="2.2.0b0", now=now), "2.2.0-rc.0"
        )

    def test_write_version_cargo_and_version_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            cargo = tmp_path / "Cargo.toml"
            cargo.write_text(
                '[workspace.package]\nversion = "0.2.0-b0"\n\n[workspace.dependencies]\nanyhow = "1.0"\ntokio = { version = "1.43" }\n',
                encoding="utf-8",
            )
            ver_file = tmp_path / "VERSION"
            ver_file.write_text("1.13.13\n", encoding="utf-8")

            orig_cwd = Path.cwd()
            try:
                import os

                os.chdir(tmp_path)
                vm.write_version("0.2.0-beta.3")
                self.assertIn(
                    'version = "0.2.0-beta.3"', cargo.read_text(encoding="utf-8")
                )
                self.assertIn(
                    'tokio = { version = "1.43" }', cargo.read_text(encoding="utf-8")
                )
                self.assertEqual(ver_file.read_text(encoding="utf-8"), "0.2.0-beta.3\n")
            finally:
                os.chdir(orig_cwd)

    def test_write_version_extra_go_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / ".github").mkdir()
            (tmp_path / ".github" / "repo-config.yml").write_text(
                "type: go\nreleases:\n  extra_version_files:\n    - admin/main.go\n",
                encoding="utf-8",
            )
            (tmp_path / "VERSION").write_text("1.13.16\n", encoding="utf-8")
            (tmp_path / "admin").mkdir()
            main_go = tmp_path / "admin" / "main.go"
            main_go.write_text('var (\n\tVersion = "v1.13.16"\n)\n', encoding="utf-8")

            orig_cwd = Path.cwd()
            try:
                import os

                os.chdir(tmp_path)
                vm.write_version("1.13.20")
                self.assertEqual(
                    (tmp_path / "VERSION").read_text(encoding="utf-8"), "1.13.20\n"
                )
                self.assertIn('Version = "v1.13.20"', main_go.read_text(encoding="utf-8"))
            finally:
                os.chdir(orig_cwd)

    def test_from_files_dev_bump_and_post_dev_eligibility(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            (tmp_path / ".github").mkdir()
            (tmp_path / ".github" / "hermes-repo.yml").write_text(
                "type: ha-integration\nreleases:\n  enabled: true\n",
                encoding="utf-8",
            )
            (tmp_path / "VERSION").write_text("1.3.1-dev0\n", encoding="utf-8")
            orig_cwd = Path.cwd()
            try:
                import os

                os.chdir(tmp_path)
                self.assertTrue(vm.should_post_dev_bump("auto"))
                next_dev = vm.calculate_version("dev", "patch", from_files=True)
                self.assertEqual(next_dev, "1.3.1-dev1")
                (tmp_path / ".github" / "hermes-repo.yml").write_text(
                    "type: ha-addon\n", encoding="utf-8"
                )
                self.assertFalse(vm.should_post_dev_bump("auto"))
                self.assertTrue(vm.should_post_dev_bump("true"))
            finally:
                os.chdir(orig_cwd)

    def test_is_tag_prerelease_and_changelog_base(self) -> None:
        self.assertTrue(rd.is_tag_prerelease("v2.2.0-rc.0", "rc", "auto"))
        self.assertTrue(rd.is_tag_prerelease("v0.2.0-beta.3", "beta", "auto"))
        self.assertFalse(rd.is_tag_prerelease("v2.2.0", "stable", "auto"))
        self.assertFalse(rd.is_tag_prerelease("v2.1.10.1", "stable", "auto"))
        self.assertTrue(rd.TAG_RE.match("v2.1.10.1"))
        self.assertTrue(rd.TAG_RE.match("v0.2.0-beta.3"))
        self.assertTrue(rd.TAG_RE.match("v0.1.0-b6"))

        tags = ["v2.2.0", "v2.2.0-rc.1", "v2.2.0-rc.0", "v2.1.10.1", "v2.1.10"]
        base, _ = rd.choose_changelog_base(tags, "v2.2.0-rc.1", "rc", False)
        self.assertEqual(base, "v2.2.0-rc.0")
        base_rerelease, _ = rd.choose_changelog_base(tags, "v2.1.10.1", "stable", True)
        self.assertEqual(base_rerelease, "v2.1.10")
        base_stable, _ = rd.choose_changelog_base(tags, "v2.2.0", "stable", False)
        self.assertEqual(base_stable, "v2.1.10.1")

    def test_get_current_version_never_regresses_below_tag_or_file(self) -> None:
        from unittest import mock

        with (
            mock.patch(
                "scripts.version_manager.get_file_version", return_value="2.1.0"
            ),
            mock.patch(
                "scripts.version_manager.subprocess.check_output",
                return_value="v2.0.8\nv2.1.0b0\n",
            ),
        ):
            self.assertEqual(vm.get_current_version(from_files=False), "2.1.0")
            self.assertEqual(
                vm.calculate_version("stable", "patch", from_files=False), "2.1.1"
            )
        with (
            mock.patch(
                "scripts.version_manager.get_file_version", return_value="2.0.8"
            ),
            mock.patch(
                "scripts.version_manager.subprocess.check_output",
                return_value="v2.0.8\nv2.1.0b0\n",
            ),
        ):
            self.assertEqual(vm.get_current_version(from_files=False), "2.1.0b0")
            self.assertEqual(
                vm.calculate_version("stable", "patch", from_files=False), "2.1.0"
            )


if __name__ == "__main__":
    unittest.main()
