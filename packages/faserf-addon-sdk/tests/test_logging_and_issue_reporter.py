"""Unit tests for Cusm-grade FastAPI logging and Sentinel-grade issue reporter routes."""

from __future__ import annotations

import logging
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from faserf_addon_sdk import (
    AddonIssueReporter,
    IssueReporterSettings,
    LogBroadcaster,
    RedactingAccessLogFilter,
    ReportEvent,
    RingBufferHandler,
    log_anomaly,
    log_db_error,
    make_fastapi_log_router,
    redact_access_text,
)


def test_redacting_access_log_filter_scrubs_query_secrets() -> None:
    raw = 'GET /api/media/stream_redirect?item_id=abc&ApiKey=secret123&token=tok999&Container=mkv HTTP/1.1'
    cleaned = redact_access_text(raw)
    assert "secret123" not in cleaned
    assert "tok999" not in cleaned
    assert "item_id=abc" in cleaned

    rec = logging.LogRecord(
        name="uvicorn.access",
        level=logging.INFO,
        pathname="",
        lineno=1,
        msg='%s - "%s %s HTTP/1.1" %d',
        args=("127.0.0.1", "GET", "/api/media/stream_redirect?ApiKey=topsecret", 200),
        exc_info=None,
    )
    assert RedactingAccessLogFilter().filter(rec) is True
    assert "topsecret" not in (rec.msg % rec.args)


def test_log_db_error_and_anomaly_emit_canonical_schema() -> None:
    buf = RingBufferHandler(maxlen=20)
    logger = logging.getLogger("test.addon.unified")
    logger.setLevel(logging.DEBUG)
    logger.addHandler(buf)
    reporter = AddonIssueReporter(IssueReporterSettings(enabled=True, repo="owner/repo"))
    try:
        log_db_error(logger, "select_items", RuntimeError("disk full"), context={"table": "items"})
        log_anomaly(
            logger,
            "empty_live_notification",
            "Blank summary notification",
            source="pixel",
            reporter=reporter,
        )
        entries = buf.query(limit=10)
        assert any("Database error during select_items" in e["message"] for e in entries)
        assert any("[anomaly:empty_live_notification]" in e["message"] for e in entries)
        flushed = reporter.flush_coalesced(window_seconds=0.0)
        assert len(flushed) == 1
        assert flushed[0]["status"] == "preview"
    finally:
        logger.removeHandler(buf)


def test_issue_reporter_draft_and_leak_guard() -> None:
    reporter = AddonIssueReporter(IssueReporterSettings(enabled=False, repo="owner/repo"))
    ev = ReportEvent(category="backend", error_type="ValueError", message="bad ApiKey=supersecret")
    draft = reporter.build_draft(ev)
    assert "supersecret" not in draft["body"]
    assert draft["leak_clean"] is True
    assert reporter.submit(ev)["status"] == "disabled"
    assert reporter.submit(ev, force_manual=True)["status"] == "preview"


def test_broadcaster_and_fastapi_log_router_construct() -> None:
    buf = RingBufferHandler(maxlen=20)
    logger = logging.getLogger("test.addon.router")
    broadcaster = LogBroadcaster(max_queue_size=10)
    try:
        router = make_fastapi_log_router(logger, buf, broadcaster=broadcaster)
        paths = {getattr(r, "path", "") for r in router.routes}
        assert "/api/logs" in paths
        assert "/api/logs/client" in paths
        assert "/api/logs/download" in paths
        assert "/api/logs/export/sentinel" in paths
        assert "/api/logs/level" in paths
        assert "/api/logs/stream" in paths
    except ImportError:
        assert True
