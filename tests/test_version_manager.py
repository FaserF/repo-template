"""Unit tests for version_manager.py and release_details.py release-channel handling."""

from __future__ import annotations

import datetime
import sys
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import release_details as rd  # noqa: E402
import version_manager as vm  # noqa: E402


class VersionChannelTests(unittest.TestCase):
    """Test SemVer/CalVer channel classification, bumps, and prerelease logic."""

    def test_classify_channel(self) -> None:
        self.assertEqual(vm.classify_channel("7.0.0"), "stable")
        self.assertEqual(vm.classify_channel("v2.2.0"), "stable")
        self.assertEqual(vm.classify_channel("7.0.0-rc14"), "rc")
        self.assertEqual(vm.classify_channel("7.0.0-rc.9"), "rc")
        self.assertEqual(vm.classify_channel("2.2.0rc1"), "rc")
        self.assertEqual(vm.classify_channel("7.0.0-beta.1"), "prerelease")
        self.assertEqual(vm.classify_channel("2.2.0-dev0"), "prerelease")
        self.assertEqual(vm.classify_channel("2.2.0b0"), "prerelease")
        self.assertEqual(vm.classify_channel("Unknown"), "unknown")
        self.assertEqual(vm.classify_channel(""), "unknown")

    def test_calculate_version_semver_channels(self) -> None:
        now = datetime.datetime(2026, 12, 1, tzinfo=datetime.UTC)
        self.assertEqual(
            vm.calculate_version("stable", "minor", curr="2.1.10", now=now), "2.2.0"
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

    def test_is_tag_prerelease_and_changelog_base(self) -> None:
        self.assertTrue(rd.is_tag_prerelease("v2.2.0-rc.0", "rc", "auto"))
        self.assertTrue(rd.is_tag_prerelease("v2.2.0-rc.0", "stable", "auto"))
        self.assertFalse(rd.is_tag_prerelease("v2.2.0", "stable", "auto"))

        tags = ["v2.2.0-rc.1", "v2.2.0-rc.0", "v2.1.10"]
        base, _ = rd.choose_changelog_base(tags, "v2.2.0-rc.1", "rc", False)
        self.assertEqual(base, "v2.2.0-rc.0")
        base_first, _ = rd.choose_changelog_base(
            ["v2.1.10"], "v2.2.0-rc.0", "rc", False
        )
        self.assertEqual(base_first, "v2.1.10")
        base_stable, _ = rd.choose_changelog_base(tags, "v2.2.0", "stable", False)
        self.assertEqual(base_stable, "v2.1.10")


if __name__ == "__main__":
    unittest.main()
