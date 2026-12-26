"""Unit tests for fleet_cli.py, routing metadata/approval guards, Paseo discovery, and doctor legacy checks."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any

import pytest

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import doctor  # noqa: E402
import fleet_cli  # noqa: E402
import fleet_client  # noqa: E402


def test_a2a_card_and_call_defaults_and_errors(monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]) -> None:
    calls: list[dict[str, Any]] = []

    def _fake_http(url: str, *, method: str = "GET", payload: Any = None, token: str = "", timeout: float = 15.0) -> tuple[int, dict[str, Any]]:
        calls.append({"url": url, "method": method, "payload": payload, "token": token, "timeout": timeout})
        if url.endswith("/.well-known/agent.json"):
            return 200, {"name": "node-a"}
        if payload and payload.get("method") == "fail/me":
            return 502, {"error": "bad gateway"}
        return 200, {"jsonrpc": "2.0", "id": 1, "result": {"ok": True}}

    monkeypatch.setattr(fleet_client, "http_json", _fake_http)

    assert fleet_cli.main(["a2a", "card"]) == 0
    card_out = json.loads(capsys.readouterr().out)
    assert card_out["http_status"] == 200
    assert calls[-1]["url"] == f"{fleet_cli.DEFAULT_LOCAL_URL}/.well-known/agent.json"

    assert fleet_cli.main(["a2a", "call", "--method", "agents/status"]) == 0
    call_out = json.loads(capsys.readouterr().out)
    assert call_out["result"] == {"ok": True}
    assert calls[-1]["timeout"] == 120.0
    assert calls[-1]["url"] == f"{fleet_cli.DEFAULT_LOCAL_URL}/a2a"

    assert fleet_cli.main(["a2a", "call", "--method", "fail/me"]) == 1
    err_out = json.loads(capsys.readouterr().out)
    assert err_out["http_status"] == 502
    assert err_out["error"] == "bad gateway"

    assert fleet_cli.main(["a2a", "call", "--params", "{not-json"]) == 1
    bad_json = json.loads(capsys.readouterr().out)
    assert bad_json["ok"] is False


def test_compact_defaults_and_exit_codes(monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]) -> None:
    seen: list[tuple[str, float]] = []

    def _fake_http(url: str, *, method: str = "POST", payload: Any = None, token: str = "", timeout: float = 15.0) -> tuple[int, dict[str, Any]]:
        seen.append((url, timeout))
        if "s-fail" in url:
            return 200, {"ok": False, "error": "busy"}
        return 200, {"ok": True, "compacted": True}

    monkeypatch.setattr(fleet_cli, "http_json", _fake_http)
    assert fleet_cli.main(["compact", "--session", "s-ok"]) == 0
    assert seen[-1] == (f"{fleet_cli.DEFAULT_LOCAL_URL}/api/sessions/s-ok/compact", 95.0)
    assert json.loads(capsys.readouterr().out)["compacted"] is True

    assert fleet_cli.main(["compact", "--session", "s-fail"]) == 1
    assert json.loads(capsys.readouterr().out)["ok"] is False


def test_route_forwards_metadata_and_enforces_approval_keywords(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.setattr(
        fleet_cli,
        "load_nodes",
        lambda: [
            {
                "name": "worker-a",
                "url": "http://worker-a:7681",
                "role": "worker",
                "capabilities": ["docker"],
                "domains": ["android"],
                "keywords": ["gradle"],
                "require_approval": False,
            }
        ],
    )
    monkeypatch.setattr(
        fleet_cli,
        "fleet_status",
        lambda: [
            {
                "name": "worker-a",
                "node": "worker-a",
                "url": "http://worker-a:7681",
                "role": "worker",
                "online": True,
                "quota_available": True,
                "gemini_5h_remaining_pct": 85.0,
                "hardware": {"ram_free_mb": 16384},
            },
            {
                "name": "primary-b",
                "node": "primary-b",
                "url": "http://primary-b:7681",
                "role": "primary",
                "online": True,
                "quota_available": True,
                "gemini_5h_remaining_pct": 80.0,
                "hardware": {"ram_free_mb": 8192},
            },
        ],
    )
    monkeypatch.setattr(
        fleet_client,
        "load_config",
        lambda: {"modules": {"fswarm": {"approval_keywords": ["gpu", "cuda", "workstation"]}}},
    )

    assert fleet_cli.main(["route", "build android gradle app"]) == 0
    routed = json.loads(capsys.readouterr().out)
    assert routed["selected"]["name"] == "worker-a"
    assert "domain_match" in routed["selected"]["reasons"]
    assert "quota:85.0%" in routed["selected"]["reasons"]

    assert fleet_cli.main(["route", "run gpu cuda benchmark"]) == 1
    blocked = json.loads(capsys.readouterr().out)
    assert blocked["selected"] is None
    assert all(c["reason"] == "approval_required" for c in blocked["candidates"])


def test_paseo_discovery_mcphub_config_and_hosts_file(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    hosts_file = tmp_path / "paseo_hosts.json"
    hosts_file.write_text(
        json.dumps({"hosts": [{"url": "http://host-a:6767/"}, "http://host-b:6767"]}),
        encoding="utf-8",
    )
    monkeypatch.setenv("PASEO_HOSTS_FILE", str(hosts_file))
    monkeypatch.setenv("PASEO_URL", "http://host-a:6767")
    monkeypatch.setattr(
        fleet_cli,
        "load_config",
        lambda: {"services": {"mcphub_url": "https://mcphub.example/mcp", "paseo_url": "http://host-cfg:6767"}},
    )
    monkeypatch.setattr(fleet_cli, "paseo_hosts", lambda: [{"name": "mcphub-host"}])
    monkeypatch.setattr(fleet_cli, "get_service_token", lambda _svc: "secret-should-not-leak")

    probed: list[str] = []

    def _fake_http(url: str, *, token: str = "", timeout: float = 5.0) -> tuple[int, dict[str, Any]]:
        assert token == "secret-should-not-leak"
        probed.append(url)
        return 200, {"status": "ok"}

    monkeypatch.setattr(fleet_cli, "http_json", _fake_http)

    assert fleet_cli.main(["paseo"]) == 0
    raw = capsys.readouterr().out
    assert "secret-should-not-leak" not in raw
    data = json.loads(raw)
    assert data["mcphub_hosts"] == [{"name": "mcphub-host"}]
    assert probed == [
        "http://host-cfg:6767/api/health",
        "http://host-a:6767/api/health",
        "http://host-b:6767/api/health",
    ]


def test_doctor_detects_legacy_plugins(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("AGY_GEMINI_DIR", str(tmp_path))
    monkeypatch.setattr(doctor, "load_config", lambda: {"services": {}})
    monkeypatch.setattr(doctor, "discover_ssh_hosts", lambda: [])
    monkeypatch.setattr(doctor, "get_ssh_settings", lambda _c: {"connect_timeout_s": 5, "retries": 1})
    monkeypatch.setattr(doctor, "get_logging_stats", lambda: {})
    monkeypatch.setattr(
        doctor,
        "get_issue_reporter_status",
        lambda: {"enabled": False, "mode": "preview", "repo": "", "auth": {"authenticated": False, "source": ""}, "drafts_count": 0, "outbox_count": 0},
    )
    monkeypatch.setattr(doctor, "fleet_status", lambda **_kw: [])
    monkeypatch.setattr(doctor, "redacted_status", lambda: {})

    clean = doctor.run_doctor(timeout=0.5)
    assert clean["checks"]["legacy_plugins"]["ok"] is True
    assert clean["checks"]["legacy_plugins"]["found"] == []

    legacy_dir = tmp_path / "config" / "plugins" / "agy-fleet"
    legacy_dir.mkdir(parents=True)
    dirty = doctor.run_doctor(timeout=0.5)
    assert dirty["checks"]["legacy_plugins"]["ok"] is False
    assert str(legacy_dir) in dirty["checks"]["legacy_plugins"]["found"]
