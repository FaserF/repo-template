"""Tests for cross-host live runtime log audit (config, probes, analyzer, CLI, MCP)."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from unittest.mock import patch

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import config_store  # noqa: E402
import log_audit  # noqa: E402
import log_audit_config  # noqa: E402
import log_audit_probes  # noqa: E402
import mcp_workflow_handlers  # noqa: E402


def test_default_config_includes_log_audit_and_skill():
    cfg = config_store.default_config()
    la = cfg["modules"]["log_audit"]
    assert la["enabled"] is True
    assert la["default_mode"] == "autofix"
    assert la["window_hours"] == 24
    assert la["max_lines_per_source"] == 500
    assert set(la["areas"]) == {"ha", "jellyfin", "shielddns", "aegisbot", "cevlon"}
    assert "log-audit" in config_store.RECOMMENDED_SKILLS
    assert cfg["skills"]["log-audit"] is True


def test_resolve_areas_empty_all_and_filtered():
    la = log_audit_config.DEFAULT_LOG_AUDIT_CONFIG
    all_keys = [k for k, _ in log_audit_config.resolve_areas(la, None)]
    assert all_keys == ["ha", "jellyfin", "shielddns", "aegisbot", "cevlon"]
    assert [k for k, _ in log_audit_config.resolve_areas(la, "all")] == all_keys
    assert [k for k, _ in log_audit_config.resolve_areas(la, "jellyfin,shielddns")] == ["jellyfin", "shielddns"]

    custom = json.loads(json.dumps(la))
    custom["areas"]["shielddns"]["enabled"] = False
    assert "shielddns" not in [k for k, _ in log_audit_config.resolve_areas(custom, "")]
    # Explicit request still targets it when user names it directly.
    assert [k for k, _ in log_audit_config.resolve_areas(custom, "shielddns")] == ["shielddns"]


_FAKE_TOKEN = "ghp_" + "1234567890abcdefghijklmnop"


def _fake_ssh_exec(host: str, command: str, **kwargs):
    if "docker inspect" in command and "jellyfin" in command and "ls -1" in command:
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                "Jellyfin.Plugin.StreamHub\ntmdb-box-sets\n"
                "___FASERF_LIST___\n"
                'running|json-file|{"max-size":"20m","max-file":"2"}\n'
                "___FASERF_LOG_META___\n"
                "[12:00:01] [INF] Server started\n"
                "[12:00:02] [ERR] StreamHub error: timeout 1234\n"
                "[12:00:03] [ERR] StreamHub error: timeout 5678\n"
                "[12:00:04] [WRN] Cache warmup slow\n"
            ),
        }
    if "custom_components" in command:
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                "aegisbot\njellyha\nshielddns\n"
                "___FASERF_LIST___\n"
                'running|json-file|{"max-size":"10m","max-file":"3"}\n'
                "___FASERF_LOG_META___\n"
                "2026-12-30 12:00:00.123 INFO (MainThread) [homeassistant.core] Started\n"
                "2026-12-30 12:00:01.123 WARNING (MainThread) [custom_components.shielddns] Rate limit hit\n"
                f"2026-12-30 12:00:02.123 ERROR (MainThread) [custom_components.aegisbot] API fail {_FAKE_TOKEN}\n"
            ),
        }
    if "hassio_supervisor" in command:
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                'running|journald|{}\n'
                "___FASERF_LOG_META___\n"
                "2026-12-30 12:00:00.000 INFO [supervisor] Healthy\n"
            ),
        }
    if "grep '^app_'" in command:
        return {"ok": True, "transport": "ssh", "output": "app_605cee21_shielddns\napp_605cee21_antigravity-headless\n"}
    if "=== app_" in command:
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                '/app_605cee21_shielddns|running|json-file|{"max-size":"10m","max-file":"2"}\n'
                '/app_605cee21_antigravity-headless|running|json-file|{"max-size":"10m","max-file":"2"}\n'
                "___FASERF_LOG_META___\n"
                "=== app_605cee21_shielddns ===\n"
                '{"ts":"2026-12-30T12:00:00Z","level":"info","msg":"ready"}\n'
            ),
        }
    if "logs.jsonl" in command:
        return {
            "ok": True,
            "transport": "local-self",
            "output": '{"ts":"2026-12-30T12:00:00Z","level":"info","origin":"backend","source":"suite","message":"ok"}\n',
        }
    # Generic docker container without rotation to verify uniform_central catches it.
    if "shielddns" in command:
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                "running|json-file|{}\n"
                "___FASERF_LOG_META___\n"
                "2026-12-30T12:00:00Z INFO ShieldDNS listening\n"
            ),
        }
    return {
        "ok": True,
        "transport": "ssh",
        "output": (
            'running|json-file|{"max-size":"20m","max-file":"2"}\n'
            "___FASERF_LOG_META___\n"
            "2026-12-30T12:00:00Z INFO Service healthy\n"
        ),
    }


def test_run_log_audit_all_four_criteria_and_dedup():
    with patch.object(log_audit_probes, "ssh_exec", side_effect=_fake_ssh_exec):
        report = log_audit.run_log_audit(area=None, mode="autofix", window_hours=24, max_lines=200)

    assert report["ok"] is False
    assert set(report["areas"]) == {"ha", "jellyfin", "shielddns", "aegisbot", "cevlon"}
    assert set(report["hosts_checked"]) == {"ha", "oracle", "dell"}
    crit = report["criteria"]
    assert crit["no_errors"] is False
    assert crit["no_warnings"] is False
    assert crit["uniform_central"] is False

    # Missing rotation on shielddns-oracle should be flagged.
    rot_hits = [f for f in report["findings"] if f["kind"] == "missing_log_rotation" and f["source_id"] == "shielddns-oracle"]
    assert len(rot_hits) == 1

    # Two StreamHub errors differing only by numeric ID deduplicate into one finding with count == 2.
    jf_err = [f for f in report["findings"] if f["source_id"] == "jellyfin-server" and f["kind"] == "runtime_error"]
    assert len(jf_err) == 1
    assert jf_err[0]["count"] == 2

    # Secrets must never leak in returned findings/samples.
    assert _FAKE_TOKEN not in json.dumps(report)

    # Autofix plan generated because mode == autofix.
    assert len(report["autofix_plan"]) > 0
    md = log_audit.format_log_audit_markdown(report)
    assert "## Cross-Host Log Audit (`autofix`)" in md
    assert "### Autofix Plan" in md


def test_ignore_patterns_suppress_warnings():
    cfg = config_store.default_config()
    cfg["modules"]["log_audit"]["ignore_patterns"] = ["Rate limit hit", "Cache warmup slow"]
    with patch.object(log_audit_probes, "ssh_exec", side_effect=_fake_ssh_exec):
        report = log_audit.run_log_audit(area="jellyfin", mode="audit-only", cfg=cfg)
    assert report["areas"]["jellyfin"]["warning_count"] == 0
    assert report["criteria"]["no_warnings"] is True
    assert report["autofix_plan"] == []


def test_normalize_signature_collapses_bare_hex_trace_ids():
    s1 = "[2026-12-30 19:21:02] ERROR [cevlon-media-hub] [f27c7537f6d7] HTTP 500 GET /api/v1/chats/threads"
    s2 = "[2026-12-30 19:25:09] ERROR [cevlon-media-hub] [9e15df1712c74f14b611f57923303503] HTTP 500 GET /api/v1/chats/threads"
    assert log_audit._normalize_signature(s1) == log_audit._normalize_signature(s2)
    assert "<HEX>" in log_audit._normalize_signature(s1)


def test_classify_line_level_respects_explicit_info_and_json_level():
    info_line = "[2026-12-30 19:00:00] INFO [media_hub.store] critical private capabilities marked unavailable."
    assert log_audit._classify_line_level(info_line) == "info"
    json_info = '{"ts":"2026-12-30T19:00:00Z","level":"info","message":"error handling ready"}'
    assert log_audit._classify_line_level(json_info) == "info"
    json_warn = '{"ts":"2026-12-30T19:00:00Z","level":"warn","message":"retrying"}'
    assert log_audit._classify_line_level(json_warn) == "warning"
    err_line = "[2026-12-30 19:00:00] ERROR [hub.http] boom"
    assert log_audit._classify_line_level(err_line) == "error"


def test_secret_leak_regex_detects_url_token_and_ignores_redacted():
    fake_tok = "tok_" + "a1b2c3d4e5f6g7h8i9j0k1l2"
    raw_ws = f"INFO: WebSocket /api/ws/playback?token={fake_tok} [accepted]"
    red_ws = "INFO: WebSocket /api/ws/playback?token=[REDACTED] [accepted]"
    assert log_audit._SECRET_LEAK_RE.search(raw_ws) is not None
    assert log_audit._SECRET_LEAK_RE.search(red_ws) is None


def test_markdown_notes_omitted_findings_over_ten():
    findings = [
        {"severity": "P2", "host": "oracle", "source_id": "s", "kind": "runtime_warning", "count": 1, "message": f"w{i}"}
        for i in range(13)
    ]
    report = {
        "mode": "audit-only",
        "window_hours": 1,
        "max_lines_per_source": 100,
        "hosts_checked": ["oracle"],
        "sources_checked": 1,
        "error_count": 0,
        "warning_count": 13,
        "criteria": {"logged_correctly": True, "uniform_central": True, "no_errors": True, "no_warnings": False},
        "findings": findings,
        "areas": {"cevlon": {"ok": False, "hosts_checked": ["oracle"], "error_count": 0, "warning_count": 13, "criteria": {"logged_correctly": True, "uniform_central": True, "no_errors": True, "no_warnings": False}, "findings": findings}},
    }
    md = log_audit.format_log_audit_markdown(report)
    assert "3 more finding(s)" in md


def test_unreachable_host_creates_p0_for_required_and_p2_for_optional():
    def _fail(host, command, **kwargs):
        return {"ok": False, "error": "connection timed out"}

    with patch.object(log_audit_probes, "ssh_exec", side_effect=_fail):
        report = log_audit.run_log_audit(area="shielddns", mode="audit-only")
    by_id = {f["source_id"]: f for f in report["findings"]}
    assert by_id["shielddns-oracle"]["severity"] == "P0"
    assert by_id["shielddns-ha-addon"]["severity"] == "P2"
    assert report["criteria"]["logged_correctly"] is False


def test_dry_run_and_mcp_handler():
    res = mcp_workflow_handlers.handle_workflow_mcp_tool("suite_logs_audit", {"dry_run": True})
    assert res is not None
    sc = res["structuredContent"]
    assert sc["ok"] is True
    assert sc["dry_run"] is True
    assert set(sc["areas"]) == {"ha", "jellyfin", "shielddns", "aegisbot", "cevlon"}
    assert len(sc["planned_probes"]) >= 12
    assert "Planned areas" in res["content"][0]["text"]


def test_swarm_review_log_audit_mode():
    import swarm_review

    res = swarm_review.run_swarm_review(".", mode="log-audit", dry_run=True)
    assert res["ok"] is True
    assert res["mode"] == "log-audit"
    assert res["log_audit"]["dry_run"] is True


def test_parser_pino_numeric_tz_offset_bracketed_info_and_synthetic_headers():
    pino_info = '{"level":30,"time":1798649535410,"module":"baileys","trace":"Error: Connection was lost"}'
    pino_warn = '{"level":40,"time":1798649535410,"msg":"retrying"}'
    pino_err = '{"level":50,"time":1798649535410,"msg":"fatal failure"}'
    assert log_audit._classify_line_level(pino_info) == "info"
    assert log_audit._classify_line_level(pino_warn) == "warning"
    assert log_audit._classify_line_level(pino_err) == "error"

    ha_warn = "2026-12-30 20:44:30.989+01:00 WARNING (MainThread) [custom_components.jellyha.api] Jellyfin API error 502"
    assert log_audit._classify_line_level(ha_warn) == "warning"
    assert log_audit._detect_format([ha_warn]) == "ha"

    bracket_info = '[2026-12-30T20:01:45.675+00:00] [INFO] [7] [main] Search results: [{"error":"none"}]'
    assert log_audit._classify_line_level(bracket_info) == "info"

    assert log_audit._detect_format(["=== app_605cee21_shielddns ===", "[supervisor]", '{"level":"info","msg":"ok"}']) == "json"


def test_ha_addons_wanted_takes_precedence_over_prefixes():
    def _addon_ssh(host, command, **kwargs):
        if "grep '^app_'" in command:
            return {
                "ok": True,
                "transport": "ssh",
                "output": "app_605cee21_shielddns\napp_605cee21_whatsapp\napp_605cee21_antigravity-headless\n",
            }
        return {
            "ok": True,
            "transport": "ssh",
            "output": (
                '/app_605cee21_shielddns|running|json-file|{"max-size":"10m","max-file":"2"}\n'
                "___FASERF_LOG_META___\n"
                "=== app_605cee21_shielddns ===\n"
                '{"ts":"2026-12-30T12:00:00Z","level":"info","msg":"ok"}\n'
            ),
        }

    src = {"id": "shielddns-ha-addon", "addons": ["shielddns"], "addon_prefixes": ["app_605cee21_"]}
    with patch.object(log_audit_probes, "ssh_exec", side_effect=_addon_ssh):
        res = log_audit_probes._probe_ha_addons("ha", src, 24, 100, 15)
    assert res["ok"] is True
    assert res["meta"]["addons"] == ["app_605cee21_shielddns"]


def test_docker_probe_uses_fast_timeout_tail_with_logpath_fallback():
    captured = []

    def _cap(host, command, **kwargs):
        captured.append(command)
        return {
            "ok": True,
            "transport": "ssh",
            "output": 'running|json-file|{"max-size":"20m","max-file":"2"}\n___FASERF_LOG_META___\n{"time":"2026-12-30T12:00:00Z","level":"INFO","msg":"ok"}\n',
        }

    with patch.object(log_audit_probes, "ssh_exec", side_effect=_cap):
        res = log_audit_probes._probe_docker("oracle", "shielddns", 24, 200, 25)
    assert res["ok"] is True
    assert "timeout 12 docker logs --tail 200" in captured[0]
    assert "--since" not in captured[0]
    assert "LogPath" in captured[0]
