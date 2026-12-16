"""Tests for centralized HA update_base helpers."""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(
    0, str(Path(__file__).resolve().parents[1] / "templates" / "ha-integration")
)

from update_base import (  # noqa: E402
    GitHubReleaseCache,
    clamp_latest_version,
    extract_release_summary,
    format_fallback_release_notes,
    normalize_version,
    version_is_newer,
)


def test_normalize_version() -> None:
    assert normalize_version("v1.13.16") == "1.13.16"
    assert normalize_version("V2026.12.0") == "2026.12.0"
    assert normalize_version("1.0.0-alpine (latest)") == "1.0.0"


def test_version_is_newer_calver_and_semver() -> None:
    assert version_is_newer("2026.12.0", "2026.10.0") is True
    assert version_is_newer("2026.10.0", "2026.12.0") is False
    assert version_is_newer("1.5.32", "1.5.30") is True
    assert version_is_newer("v1.13.13", "v1.13.16") is False


def test_version_is_newer_beta_dev_and_mutable_tags() -> None:
    assert version_is_newer("3.1.0", "3.1.0-beta.1") is True
    assert version_is_newer("1.2.0-dev0", "1.1.9") is True
    assert version_is_newer("master", "24f73097", has_update_hint=True) is True
    assert version_is_newer("master", "24f73097", has_update_hint=False) is False


def test_clamp_latest_version() -> None:
    assert clamp_latest_version("v1.13.13", "v1.13.16") == "v1.13.16"
    assert clamp_latest_version("v1.13.18", "v1.13.16") == "v1.13.18"


def test_release_summary_and_fallback() -> None:
    summary = extract_release_summary("First paragraph.\n\nSecond paragraph.")
    assert summary == "First paragraph."
    notes = format_fallback_release_notes(
        "ShieldDNS", "v1.13.16", "v1.13.16", "https://example.com"
    )
    assert notes is not None and "ShieldDNS" in notes
    cache = GitHubReleaseCache()
    assert cache.should_fetch() is True
