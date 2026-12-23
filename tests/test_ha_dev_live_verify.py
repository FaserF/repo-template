"""Unit tests for scripts/ha_dev_live_verify.py (lock, fallback, rollback, verify)."""

from __future__ import annotations

import argparse
import io
import json
import urllib.error
from pathlib import Path
from unittest.mock import patch

from scripts import ha_dev_live_verify as hdv


def test_missing_credentials_returns_fallback_exit_code() -> None:
    args = argparse.Namespace(
        mode="integration",
        repo="FaserF/ha-demo",
        ref="abc",
        domain="demo",
        ha_dev_url="",
        ha_dev_token="",
        ha_dev_control_token="",
        github_token="",
        lock_owner="owner#1",
        lock_wait_seconds=5,
        output_json="",
    )
    assert hdv.verify_live(args) == hdv.EXIT_FALLBACK


def test_unreachable_ha_dev_returns_fallback_exit_code() -> None:
    args = argparse.Namespace(
        mode="integration",
        repo="FaserF/ha-demo",
        ref="abc",
        domain="demo",
        ha_dev_url="https://ha-dev.example",
        ha_dev_token="tok",
        ha_dev_control_token="ctrl",
        github_token="",
        lock_owner="owner#1",
        lock_wait_seconds=5,
        output_json="",
    )
    with patch.object(hdv, "probe_health", return_value=(False, "timeout")):
        assert hdv.verify_live(args) == hdv.EXIT_FALLBACK


def test_acquire_lock_retries_on_409_then_succeeds() -> None:
    calls = [
        (
            409,
            {"error": "locked", "owner": "other#1", "retry_after": 1},
            {"Retry-After": "1"},
        ),
        (200, {"ok": True, "owner": "me#2"}, {}),
    ]
    with (
        patch.object(hdv, "_http_json", side_effect=calls),
        patch.object(hdv.time, "sleep"),
    ):
        ok, msg = hdv.acquire_lock(
            "https://ha-dev.example",
            {"Authorization": "Bearer c"},
            "me#2",
            wait_seconds=30,
        )
    assert ok is True
    assert "me#2" in msg


def test_verify_live_rolls_back_when_ha_fails_to_restart() -> None:
    args = argparse.Namespace(
        mode="integration",
        repo="FaserF/ha-demo",
        ref="abc",
        domain="demo",
        ha_dev_url="https://ha-dev.example",
        ha_dev_token="tok",
        ha_dev_control_token="ctrl",
        github_token="ghs_tok",
        lock_owner="owner#1",
        lock_wait_seconds=5,
        output_json="",
    )
    seen_calls: list[str] = []

    def fake_http(url: str, **kwargs):
        seen_calls.append(url)
        if url.endswith("/deploy-integration"):
            assert kwargs["headers"]["X-GitHub-Token"] == "ghs_tok"
            assert kwargs["headers"]["X-Lock-Owner"] == "owner#1"
            return 200, {"ok": True}, {}
        if url.endswith("/rollback-integration"):
            return 200, {"ok": True, "restored": True}, {}
        return 200, {"ok": True}, {}

    with (
        patch.object(hdv, "probe_health", return_value=(True, "healthy")),
        patch.object(hdv, "acquire_lock", return_value=(True, "ok")),
        patch.object(hdv, "wait_ha_running", return_value=(False, "timeout")),
        patch.object(hdv, "_http_json", side_effect=fake_http),
    ):
        rc = hdv.verify_live(args)
    assert rc == hdv.EXIT_FALLBACK
    assert any(u.endswith("/rollback-integration") for u in seen_calls)
    assert any(u.endswith("/unlock") for u in seen_calls)


def test_verify_live_passes_and_checks_manifest(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.chdir(tmp_path)
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        '{"domain": "demo", "version": "1.2.3"}\n', encoding="utf-8"
    )
    out_json = tmp_path / "report.json"
    args = argparse.Namespace(
        mode="integration",
        repo="FaserF/ha-demo",
        ref="abc",
        domain="demo",
        ha_dev_url="https://ha-dev.example",
        ha_dev_token="tok",
        ha_dev_control_token="ctrl",
        github_token="",
        lock_owner="owner#1",
        lock_wait_seconds=5,
        output_json=str(out_json),
    )

    def fake_http(url: str, **kwargs):
        if "/verify-integration" in url:
            return (
                200,
                {
                    "ok": True,
                    "manifest_version": "1.2.3",
                    "entities_count": 3,
                    "unavailable_count": 0,
                    "config_entries": [],
                },
                {},
            )
        return 200, {"ok": True}, {}

    with (
        patch.object(hdv, "probe_health", return_value=(True, "healthy")),
        patch.object(hdv, "acquire_lock", return_value=(True, "ok")),
        patch.object(hdv, "wait_ha_running", return_value=(True, "2026.12.3")),
        patch.object(hdv, "_http_json", side_effect=fake_http),
    ):
        rc = hdv.verify_live(args)
    assert rc == 0
    assert json.loads(out_json.read_text(encoding="utf-8"))["ok"] is True


def test_probe_health_handles_http_error() -> None:
    err = urllib.error.HTTPError(
        "https://ha-dev.example", 502, "Bad Gateway", None, io.BytesIO(b"")
    )
    with patch("urllib.request.urlopen", side_effect=err):
        ok, msg = hdv.probe_health("https://ha-dev.example", timeout=5)
    assert ok is False
    assert "502" in msg
