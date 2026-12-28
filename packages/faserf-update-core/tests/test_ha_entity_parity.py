"""Unit tests for HA-compatible update entity features and serialization."""

from __future__ import annotations

from faserf_update_core import ManagedUpdateItem, UpdateEntityFeature


def test_ha_entity_state_features_and_progress() -> None:
    item = ManagedUpdateItem(
        id="update.ha_core",
        device_id="ha",
        device_name="Home Assistant",
        title="HA Core",
        installed_version="2026.11.0",
        latest_version="2026.12.0",
        skipped_version="2026.11.2",
        phase="DOWNLOADING",
        progress_pct=42,
        changelog_markdown="Bug fixes and security updates.",
        release_url="https://example.com/release",
        supports_backup=True,
        supports_release_notes=True,
        supports_specific_version=True,
        auto_update=False,
    )
    state = item.to_ha_entity_state()
    assert state["installed_version"] == "2026.11.0"
    assert state["latest_version"] == "2026.12.0"
    assert state["skipped_version"] == "2026.11.2"
    assert state["in_progress"] == 42
    assert state["can_backup"] is True
    assert state["release_url"] == "https://example.com/release"
    expected_mask = int(
        UpdateEntityFeature.INSTALL
        | UpdateEntityFeature.SPECIFIC_VERSION
        | UpdateEntityFeature.PROGRESS
        | UpdateEntityFeature.BACKUP
        | UpdateEntityFeature.RELEASE_NOTES
    )
    assert state["supported_features"] == expected_mask
