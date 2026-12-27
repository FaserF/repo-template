"""Unit tests for webhook_client zero-API ingestion and stale-fallback polling."""

from __future__ import annotations

from pathlib import Path

from faserf_update_core.cache import UpdateCacheStore
from faserf_update_core.webhook_client import (
    WEBHOOK_EVENT_NAME,
    apply_webhook_event_to_cache,
    effective_poll_interval_seconds,
    repo_matches_filters,
)


def test_apply_webhook_release_zero_api_ingest(tmp_path: Path) -> None:
    store = UpdateCacheStore(tmp_path / "cache.json")
    event = {
        "repo": "FaserF/ha-sentinel",
        "event": "release",
        "action": "published",
        "tag_name": "v1.3.0",
        "name": "Release v1.3.0",
        "prerelease": False,
        "draft": False,
        "html_url": "https://github.com/FaserF/ha-sentinel/releases/tag/v1.3.0",
        "published_at": "2026-12-27T17:00:00Z",
        "body_summary": "Webhook SSoT support",
        "assets": [{"name": "ha_sentinel.zip", "size": 1234, "digest": "sha256:abc"}],
    }
    assert apply_webhook_event_to_cache(store, event, now=1000.0) is True
    entry = store.get("faserf/ha-sentinel")
    assert entry.source == "webhook"
    assert entry.fetched_at == 1000.0
    assert entry.releases[0].tag_name == "v1.3.0"
    assert entry.releases[0].assets[0].name == "ha_sentinel.zip"
    assert store.last_webhook_at() == 1000.0

    # Draft release ignored
    draft = {**event, "tag_name": "v1.4.0-draft", "draft": True}
    assert apply_webhook_event_to_cache(store, draft, now=1010.0) is False
    assert store.get("faserf/ha-sentinel").releases[0].tag_name == "v1.3.0"


def test_effective_poll_interval_and_slave_webhook_only() -> None:
    # Disabled -> default
    assert effective_poll_interval_seconds(1800, 1000.0, webhook_enabled=False, now=1010.0) == 1800
    # Enabled & healthy -> 24h safety poll
    assert effective_poll_interval_seconds(1800, 1000.0, webhook_enabled=True, now=2000.0) == 86400.0
    # Enabled & stale (>48h) -> auto fallback to default
    assert effective_poll_interval_seconds(1800, 1000.0, webhook_enabled=True, now=1000.0 + 49 * 3600) == 1800
    # Slave webhook-only -> never poll (None)
    assert effective_poll_interval_seconds(1800, None, webhook_enabled=True, webhook_only=True, now=1000.0) is None


def test_repo_matches_filters() -> None:
    assert repo_matches_filters("FaserF/ha-sentinel", []) is True
    assert repo_matches_filters("FaserF/ha-sentinel", ["faserf/*"]) is True
    assert repo_matches_filters("other/repo", ["faserf/*"]) is False
    assert WEBHOOK_EVENT_NAME == "faserf_update_webhook"
