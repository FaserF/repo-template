"""Unit tests for unified logging (log-spec.json) and opt-in GitHub Issue Reporter."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from unittest.mock import patch

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import issue_reporter_service as irs  # noqa: E402
import mcp_server  # noqa: E402
import suite_logger  # noqa: E402
from vendor_shared.reporter import GitHubIssueReporter, IssueReporterConfig  # noqa: E402


def test_suite_logger_redacts_secrets_and_exports_jsonl(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    suite_logger.clear_logs()
    rec = suite_logger.log_event(
        "error",
        "test.auth",
        "Failed with Authorization: Bearer ghp_1234567890abcdefghijklmno email=alice@example.com",
        emit_stderr=False,
    )
    assert "ghp_1234567890" not in rec["message"]
    assert "alice@example.com" not in rec["message"]
    assert "[REDACTED_" in rec["message"]

    exported = suite_logger.export_logs_jsonl(limit=10)
    assert json.loads(exported)["source"] == "test.auth"


def test_frontend_log_ingest_rate_limit_and_payload_cap(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    suite_logger.clear_logs()
    res = suite_logger.ingest_frontend_events([{"level": "warning", "source": "ui", "message": "FE warn"}])
    assert res["ok"] is True
    assert res["accepted"] == 1
    assert suite_logger.get_recent_logs(origin="frontend")[0]["origin"] == "frontend"

    huge = [{"level": "error", "source": "ui", "message": "x" * 40000}]
    assert suite_logger.ingest_frontend_events(huge)["ok"] is False


def test_issue_reporter_leak_guard_and_noise_filter(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    rep = GitHubIssueReporter(IssueReporterConfig(specs_dir=SUITE_ROOT / "scripts" / "vendor_shared"))
    ok, reasons = rep.verify_no_leaks("title", "body with ghp_1234567890abcdefghijklmnop")
    assert ok is False
    assert "github_token" in reasons

    filtered = irs.capture_error("TimeoutError", "Connection timed out connecting to backend")
    assert filtered["status"] in ("disabled", "filtered")

    cfg = config_store.default_config()
    cfg["modules"]["issue_reporter"]["enabled"] = True
    cfg["modules"]["issue_reporter"]["mode"] = "preview"
    config_store.save_config(cfg)
    assert irs.capture_error("TimeoutError", "Connection timed out")["status"] == "filtered"

    prev = irs.capture_error("KeyError", "Missing key 'foo_bar' in parser")
    assert prev["status"] == "preview"
    assert len(irs.list_drafts()) == 1


def test_issue_reporter_gh_token_resolution_and_outbox(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    irs._GH_AUTH_CACHE = None
    with patch.object(irs, "_gh_cli_token", return_value=("gho_mocktoken", "tester")):
        tok, src, login = irs.resolve_github_token()
        assert tok == "gho_mocktoken"
        assert src == "gh-cli"
        assert login == "tester"

    expected_ver = json.loads((SUITE_ROOT / "plugin.json").read_text(encoding="utf-8"))["version"]
    assert mcp_server.handle_request({"jsonrpc": "2.0", "id": 1, "method": "initialize"})["result"]["serverInfo"]["version"] == expected_ver
    tools = {t["name"] for t in mcp_server.handle_request({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})["result"]["tools"]}
    assert {"suite_logs_get", "suite_logs_ingest", "suite_issues_status", "suite_issues_preview", "suite_github_auth_status"} <= tools


def test_suite_logger_dynamic_version_priority_trim_and_context(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    suite_logger.clear_logs()
    expected_ver = json.loads((SUITE_ROOT / "plugin.json").read_text(encoding="utf-8"))["version"]
    rec = suite_logger.log_event("warning", "test.ctx", "warn", context={"blob": "a" * 2500}, emit_stderr=False)
    assert rec["version"] == expected_ver
    assert isinstance(rec["context"], dict)
    trimmed = suite_logger._trim_preserving_priority(
        [json.dumps({"level": "warning", "msg": "keep"})] + [json.dumps({"level": "info", "msg": f"i{i}"}) for i in range(10)],
        5,
    )
    assert any('"warning"' in ln for ln in trimmed)

