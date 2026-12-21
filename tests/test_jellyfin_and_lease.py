"""Unit tests for scripts/jellyfin_live_e2e.py and scripts/ai_lease.py."""

from __future__ import annotations

import datetime as dt
import hashlib
import hmac
import json
from pathlib import Path
from unittest.mock import patch

from scripts import ai_lease
from scripts import jellyfin_live_e2e as jf


def test_jellyfin_validate_metadata_and_log_parser(tmp_path: Path) -> None:
    (tmp_path / "meta.json").write_text(
        json.dumps(
            {
                "name": "StreamHub",
                "guid": "11111111-2222-3333-4444-555555555555",
                "version": "1.2.3.0",
            }
        ),
        encoding="utf-8",
    )
    (tmp_path / "manifest.json").write_text(
        json.dumps([{"guid": "11111111-2222-3333-4444-555555555555", "versions": []}]),
        encoding="utf-8",
    )
    ok, info, errs = jf.validate_metadata(tmp_path)
    assert ok is True
    assert errs == []
    assert info["name"] == "StreamHub"

    good_logs = "[INF] Loaded plugin: StreamHub 1.2.3.0\n"
    p_ok, fatal, loaded = jf.parse_jellyfin_logs(
        good_logs, "StreamHub", "Jellyfin.Plugin.StreamHub"
    )
    assert p_ok is True
    assert loaded is True
    assert fatal == []

    bad_logs = "[INF] Loaded plugin: StreamHub 1.2.3.0\n[ERR] FileLoadException in Jellyfin.Plugin.StreamHub\n"
    p_ok2, fatal2, _ = jf.parse_jellyfin_logs(
        bad_logs, "StreamHub", "Jellyfin.Plugin.StreamHub"
    )
    assert p_ok2 is False
    assert len(fatal2) == 1


def test_ai_lease_mutual_exclusion_and_expiry() -> None:
    future = (dt.datetime.now(dt.UTC) + dt.timedelta(minutes=20)).isoformat()
    past = (dt.datetime.now(dt.UTC) - dt.timedelta(minutes=5)).isoformat()
    active_comment = {
        "id": 99,
        "body": f'<!-- hermes-ai-lease: {{"owner":"hermes-oracle","run_id":"r1","state":"active","expires_at":"{future}"}} -->',
    }
    expired_comment = {
        "id": 100,
        "body": f'<!-- hermes-ai-lease: {{"owner":"hermes-oracle","run_id":"r1","state":"active","expires_at":"{past}"}} -->',
    }
    with patch.object(ai_lease, "_gh_request", return_value=[active_comment]):
        ok, msg = ai_lease.acquire_lease("FaserF/demo", 5, "actions-ai-solver", "tok")
    assert ok is False
    assert "hermes-oracle" in msg

    with patch.object(ai_lease, "_gh_request", side_effect=[[expired_comment], {}]):
        ok2, msg2 = ai_lease.acquire_lease("FaserF/demo", 5, "actions-ai-solver", "tok")
    assert ok2 is True
    assert "actions-ai-solver" in msg2


def test_emit_hermes_webhook_signs_hmac_sha256() -> None:
    captured: dict[str, object] = {}

    class FakeResp:
        status = 200

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

    def fake_urlopen(req, timeout=10):
        captured["data"] = req.data
        captured["sig"] = req.headers.get("X-hub-signature-256") or req.headers.get(
            "X-Hub-Signature-256"
        )
        return FakeResp()

    with patch("urllib.request.urlopen", side_effect=fake_urlopen):
        sent = ai_lease.emit_hermes_webhook(
            "hermes_escalation",
            {"repo": "FaserF/demo", "number": 7},
            "https://webhook.example/hook",
            "top-secret",
        )
    assert sent is True
    expected = (
        "sha256="
        + hmac.new(b"top-secret", captured["data"], hashlib.sha256).hexdigest()
    )
    assert captured["sig"] == expected
