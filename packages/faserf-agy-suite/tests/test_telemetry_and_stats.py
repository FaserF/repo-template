"""Unit tests for SQLite telemetry ledger, external sources, stats engine, CLI, MCP & PG sync."""

from __future__ import annotations

import json
import sqlite3
import sys
import time
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import mcp_server  # noqa: E402
import omniroute_client  # noqa: E402
import stats_cli  # noqa: E402
import stats_engine  # noqa: E402
import suite_cli  # noqa: E402
import telemetry_pg_sync  # noqa: E402
import telemetry_sources  # noqa: E402
import telemetry_store  # noqa: E402


def _seed_legacy_files(data_dir: Path, now_ts: int) -> None:
    data_dir.mkdir(parents=True, exist_ok=True)
    fs_state = {
        "runs": [
            {
                "ok": True,
                "ts": now_ts - 600,
                "goal": "Audit repo",
                "repo": "sample-repo",
                "mode": "zero_host_dag",
                "native_swarm_tasks": [{"id": "n1", "title": "local edit", "prompt": "edit file"}],
                "results": [
                    {
                        "id": "t1",
                        "title": "Audit security",
                        "ok": True,
                        "needs_local_fallback": False,
                        "backend_used": "omniroute",
                        "attempts": [
                            {"backend": "agx", "ok": False, "error": "AGX task timed out after 40s", "elapsed_ms": 40000},
                            {"backend": "omniroute", "ok": True, "elapsed_ms": 2500},
                        ],
                        "output": "No critical issues found.",
                        "prompt_chars": 800,
                        "usage": {"prompt_tokens": 210, "completion_tokens": 90, "total_tokens": 300},
                        "elapsed_ms": 42500,
                    },
                    {
                        "id": "t2",
                        "title": "Check docs",
                        "ok": False,
                        "needs_local_fallback": True,
                        "backend_used": "local_flash",
                        "attempts": [
                            {"backend": "agx", "ok": False, "error": "timed out and was cancelled", "elapsed_ms": 38000},
                            {"backend": "hermes", "ok": False, "error": "HTTP 504: gateway timeout", "elapsed_ms": 12000},
                        ],
                        "output": "[LOCAL_FLASH_FALLBACK]",
                        "elapsed_ms": 50000,
                    },
                ],
            }
        ]
    }
    (data_dir / "fswarm_state.json").write_text(json.dumps(fs_state), encoding="utf-8")
    # Include one deliberately malformed line to verify resilient backfill.
    bad_logs = "\n".join([
        json.dumps({"ts": "2026-12-25T12:00:00Z", "level": "warning", "source": "fswarm.agx", "message": "Subtask 'x1' failed on agx: AGX task timed out and was cancelled"}),
        json.dumps({"ts": "2026-12-25T12:01:00Z", "level": "warning", "source": "fswarm.paseo", "message": "Subtask 'x2' failed on paseo: OpenCode binary not found"}),
        '"}',
    ])
    (data_dir / "logs.jsonl").write_text(bad_logs + "\n", encoding="utf-8")


def test_backfill_idempotent_and_resilient(monkeypatch) -> None:
    monkeypatch.setenv("AGY_DISABLE_TKR", "1")
    now_ts = int(time.time())
    _seed_legacy_files(config_store.suite_data_dir(), now_ts)
    first = telemetry_store.backfill_from_legacy()
    assert first["fswarm_events"] == 3
    assert first["log_events"] == 2
    assert first["skipped_bad_lines"] == 1
    second = telemetry_store.backfill_from_legacy()
    assert second["fswarm_events"] == 0
    assert second["log_events"] == 0


def test_time_ranges_and_multi_filters(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("AGY_DISABLE_TKR", "1")
    monkeypatch.setenv("AGY_TRANSCRIPTS_DIR", str(tmp_path / "no_brain"))
    monkeypatch.setenv("AGY_CONTEXT_TUI_DB", str(tmp_path / "missing.sqlite"))
    now_ts = int(time.time())
    # Record events across 1h, 24h, 7d, 30d, and >30d buckets.
    telemetry_store.record_event(category="fswarm", action="dispatch", backend="omniroute", status="ok", repo="alpha", mode="zero_host_dag", ok=True, elapsed_ms=1000, saved_tokens=2500, is_estimated=False, ts=now_ts - 300)
    telemetry_store.record_event(category="fswarm", action="dispatch", backend="agx", status="timeout", repo="alpha", mode="zero_host_dag", ok=False, elapsed_ms=30000, wasted_ms=30000, error_msg="timed out", ts=now_ts - 7200)
    telemetry_store.record_event(category="fswarm", action="dispatch", backend="hermes", status="failed", repo="beta", mode="hybrid_native_swarm", ok=False, elapsed_ms=5000, wasted_ms=5000, error_msg="HTTP 504", ts=now_ts - 3 * 86400)
    telemetry_store.record_event(category="optimizer", action="optimize", backend="auto/fast", status="ok", repo="alpha", ok=True, saved_tokens=400, ts=now_ts - 15 * 86400)
    telemetry_store.record_event(category="vector", action="inject", backend="pgvector", status="ok", repo="alpha", ok=True, saved_tokens=650, ts=now_ts - 45 * 86400)

    # Mark backfilled so empty legacy dir doesn't interfere.
    assert stats_engine.compute_stats(time_range="1h")["efficiency"]["summary"]["total_events"] == 1
    assert stats_engine.compute_stats(time_range="24h")["efficiency"]["summary"]["total_events"] == 2
    assert stats_engine.compute_stats(time_range="7d")["efficiency"]["summary"]["total_events"] == 3
    assert stats_engine.compute_stats(time_range="30d")["efficiency"]["summary"]["total_events"] == 4
    assert stats_engine.compute_stats(time_range="all")["efficiency"]["summary"]["total_events"] == 5

    only_agx = stats_engine.compute_stats(time_range="all", backend="agx")
    assert only_agx["errors"]["total_problems"] == 1
    assert only_agx["errors"]["by_type"][0]["problem_type"] == "timeout"

    only_beta = stats_engine.compute_stats(time_range="all", repo="beta")
    assert only_beta["efficiency"]["summary"]["total_events"] == 1
    assert only_beta["errors"]["by_backend_and_type"][0]["problem_type"] == "http_5xx"


def test_external_sources_context_tui_and_native_swarm(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("AGY_DISABLE_TKR", "1")
    now_ts = int(time.time())
    # Create fake context-tui sqlite DB.
    ct_db = tmp_path / "usage_history.sqlite"
    conn = sqlite3.connect(str(ct_db))
    conn.execute(
        "CREATE TABLE sessions (conversation_id TEXT PRIMARY KEY, total_tokens INT, cost_usd REAL, caveman_saved_tokens INT, caveman_saved_usd REAL, handoff_saved_tokens INT, handoff_saved_usd REAL, updated_at INT)"
    )
    conn.execute("INSERT INTO sessions VALUES ('c1', 100000, 1.25, 15000, 0.20, 5000, 0.10, ?)", (now_ts - 60,))
    conn.commit()
    conn.close()
    monkeypatch.setenv("AGY_CONTEXT_TUI_DB", str(ct_db))

    # Create fake local AGY transcript with native swarm calls.
    tp = tmp_path / "brain" / "conv-1" / ".system_generated" / "logs" / "transcript.jsonl"
    tp.parent.mkdir(parents=True, exist_ok=True)
    tp.write_text(
        json.dumps({
            "created_at": "2026-12-25T15:00:00Z",
            "input_tokens": 4000,
            "output_tokens": 1200,
            "cache_read_tokens": 500,
            "tool_calls": [{"name": "swarm", "args": {"action": "add", "tasks": ["a", "b"]}}],
        }) + "\n",
        encoding="utf-8",
    )
    monkeypatch.setenv("AGY_TRANSCRIPTS_DIR", str(tmp_path / "brain"))

    ct = telemetry_sources.read_context_tui_stats(now_ts - 3600)
    assert ct["available"] is True
    assert ct["est_tokens_saved"] == 20000

    nt = telemetry_sources.read_native_swarm_transcripts(None)
    assert nt["available"] is True
    assert nt["calls"] == 1
    assert nt["workers_spawned"] == 2
    assert nt["total_tokens"] == 5200

    st = stats_engine.compute_stats(time_range="all")
    assert st["savings"]["fswarm_vs_swarm"]["native_swarm_workers"] == 2
    assert st["savings"]["totals"]["total_saved_tokens"] >= 20000


def test_tuning_suggestion_and_apply(monkeypatch) -> None:
    monkeypatch.setenv("AGY_DISABLE_TKR", "1")
    now_ts = int(time.time())
    for i in range(4):
        telemetry_store.record_event(category="fswarm", action="dispatch", backend="agx", status="timeout", ok=False, elapsed_ms=35000, wasted_ms=35000, error_msg="timed out", ts=now_ts - i * 10)
    for i in range(3):
        telemetry_store.record_event(category="fswarm", action="dispatch", backend="omniroute", status="ok", ok=True, elapsed_ms=2000, saved_tokens=3000, ts=now_ts - i * 10)

    st = stats_engine.compute_stats(time_range="24h", include_external=False)
    ids = {s["id"] for s in st["efficiency"]["tuning_suggestions"]}
    assert "timeout_agx" in ids
    res = stats_engine.apply_tuning_suggestion("timeout_agx", time_range="24h")
    assert res["ok"] is True
    updated_cfg = config_store.load_config(include_env=False)
    assert updated_cfg["modules"]["fswarm"]["backend_timeouts_s"]["agx"] == 15


def test_cli_mcp_statusline_and_pg_sync_redaction(monkeypatch, capsys) -> None:
    monkeypatch.setenv("AGY_DISABLE_TKR", "1")
    now_ts = int(time.time())
    telemetry_store.record_event(category="fswarm", action="dispatch", backend="omniroute", status="ok", ok=True, elapsed_ms=1500, saved_tokens=4500, ts=now_ts - 30)

    # CLI formats
    assert stats_cli.main(["--range", "24h", "--no-external", "--format", "table"]) == 0
    assert "Efficiency" in capsys.readouterr().out
    assert stats_cli.main(["--range", "24h", "--no-external", "--format", "markdown"]) == 0
    assert "FaserF AGY Suite Stats" in capsys.readouterr().out
    assert stats_cli.main(["--range", "24h", "--no-external", "--format", "json"]) == 0
    assert json.loads(capsys.readouterr().out)["ok"] is True

    # Statusline snippet
    assert suite_cli.main(["statusline"]) == 0
    sl = capsys.readouterr().out.strip()
    assert "eff:" in sl and "save:" in sl

    # MCP roundtrip
    res = mcp_server.handle_request({"jsonrpc": "2.0", "id": 99, "method": "tools/call", "params": {"name": "suite_stats_get", "arguments": {"range": "24h", "include_external": False}}})
    assert res["result"]["structuredContent"]["ok"] is True

    # PG sync skips cleanly when DB not configured and redacts secrets in row builder.
    monkeypatch.delenv("AGY_VECTOR_PG_DSN", raising=False)
    monkeypatch.delenv("AGY_VECTOR_PG_HOST", raising=False)
    monkeypatch.delenv("PGHOST", raising=False)
    sync_res = telemetry_pg_sync.sync_to_postgres()
    assert sync_res["ok"] is True
    assert sync_res["reason"] == "pg_not_configured"
    row = telemetry_pg_sync._build_pg_row({"event_key": "k1", "ts": now_ts, "category": "fswarm", "action": "dispatch", "error_msg": "token=sk-1234567890abcdef"}, "test-node")
    assert "sk-1234567890abcdef" not in row[-1]

    # Reset via CLI requires --yes
    assert stats_cli.main(["reset"]) == 1
    capsys.readouterr()
    assert stats_cli.main(["reset", "--yes"]) == 0
    assert json.loads(capsys.readouterr().out)["deleted"] == 1
    assert omniroute_client.get_last_usage() == {}


def test_classify_problem_variants() -> None:
    assert telemetry_store.classify_problem("AGX timed out after 40s") == "timeout"
    assert telemetry_store.classify_problem("HTTP 504: Gateway Timeout") == "http_5xx"
    assert telemetry_store.classify_problem("Unknown specialist") == "http_4xx"
    assert telemetry_store.classify_problem("OpenCode binary not found") == "infra_missing"
    assert telemetry_store.classify_problem("", status="circuit_open") == "circuit_open"
    assert telemetry_store.classify_problem("", status="cooldown") == "cooldown"
    assert telemetry_store.classify_problem("", blocked="approval_required") == "approval_blocked"
    assert telemetry_store.classify_problem("", needs_local_fallback=True) == "local_fallback_leak"


def test_optimizations_quoted_args_mcp_32602_and_fast_fail(monkeypatch, tmp_path: Path) -> None:
    import fswarm_features

    # 1. Double-JSON-quoted native swarm args from real AGY transcripts
    tp = tmp_path / "brain" / "conv-quoted" / ".system_generated" / "logs" / "transcript.jsonl"
    tp.parent.mkdir(parents=True, exist_ok=True)
    tp.write_text(
        json.dumps({
            "created_at": "2026-12-25T15:00:00Z",
            "input_tokens": 1000,
            "output_tokens": 200,
            "tool_calls": [{"name": "swarm", "args": {"action": '"add"', "n": '"3"'}}],
        }) + "\n",
        encoding="utf-8",
    )
    monkeypatch.setenv("AGY_TRANSCRIPTS_DIR", str(tmp_path / "brain"))
    nt = telemetry_sources.read_native_swarm_transcripts(None)
    assert nt["workers_spawned"] == 3

    # 2. MCP missing required argument returns JSON-RPC -32602 instead of raw KeyError
    err = mcp_server.handle_request({"jsonrpc": "2.0", "id": 7, "method": "tools/call", "params": {"name": "suite_ssh_exec", "arguments": {}}})
    assert err["error"]["code"] == -32602
    assert "host" in err["error"]["message"]

    # 3. Expanded deterministic fast-fail markers
    assert fswarm_features.is_deterministic_infra_error("AGX task ended with status=failed")
    assert fswarm_features.is_deterministic_infra_error("Jarvis MCP Error: HTTP 400: bad request")
    assert fswarm_features.is_deterministic_infra_error("Jarvis MCP Error: terminated")
    assert fswarm_features.is_deterministic_infra_error("AGX worker stalled (elapsed=0.0)")

    # 4. No-op tuning suggestion (current == suggested) must never be emitted
    now_ts = int(time.time())
    for i in range(4):
        telemetry_store.record_event(category="fswarm", action="dispatch", backend="hermes", status="failed", ok=False, elapsed_ms=30000, wasted_ms=30000, ts=now_ts - i * 5)
    for i in range(3):
        telemetry_store.record_event(category="fswarm", action="dispatch", backend="omniroute", status="ok", ok=True, elapsed_ms=2000, saved_tokens=2000, ts=now_ts - i * 5)
    st_tune = stats_engine.compute_stats(time_range="24h", include_external=False)
    for sug in st_tune["efficiency"]["tuning_suggestions"]:
        assert sug["current_value"] != sug["suggested_value"]


def test_optimizer_gate_subagent_tracking_and_clean_reset(monkeypatch, tmp_path: Path) -> None:
    import prompt_optimizer

    # Expansion rejected + real usage recorded
    monkeypatch.setattr(prompt_optimizer, "_call_chat", lambda *_a, **_kw: ("x" * 400, {"prompt_tokens": 90, "completion_tokens": 110}))
    cfg = config_store.default_config()
    cfg["modules"]["prompt_optimizer"]["enabled"] = True
    cfg["services"]["omniroute_url"] = "http://omni.invalid/v1"
    rej = prompt_optimizer.optimize_prompt("a " * 200, cfg=cfg)
    assert rej["optimized"] is False and rej["reason"] == "no_net_reduction"

    # Large meta dict stays valid JSON
    telemetry_store.record_event(category="fswarm", action="dispatch", backend="omniroute", meta={"big": "z" * 600})
    rows = telemetry_store.query_events(limit=5)
    assert isinstance(json.loads(rows[0]["meta_json"]), dict)

    # Subagent calls counted in transcript scanner
    tp = tmp_path / "brain2" / "c-sub" / ".system_generated" / "logs" / "transcript.jsonl"
    tp.parent.mkdir(parents=True, exist_ok=True)
    tp.write_text(json.dumps({"created_at": "2026-12-26T15:00:00Z", "input_tokens": 500, "output_tokens": 100, "tool_calls": [{"name": "invoke_subagent", "args": {}}]}) + "\n", encoding="utf-8")
    monkeypatch.setenv("AGY_TRANSCRIPTS_DIR", str(tmp_path / "brain2"))
    nt = telemetry_sources.read_native_swarm_transcripts(None)
    assert nt["subagent_calls"] == 1 and nt["native_swarm_calls"] == 0

    # Clean reset with mark_backfilled skips legacy re-import
    _seed_legacy_files(config_store.suite_data_dir(), int(time.time()))
    telemetry_store.reset_telemetry(mark_backfilled=True)
    assert telemetry_store.backfill_from_legacy()["log_events"] == 0
    assert stats_engine.compute_stats(time_range="24h", include_external=False)["pg_sync"]["status"] in ("not_configured", "disabled", "synced", "pending")


