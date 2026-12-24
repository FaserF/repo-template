"""Unit tests for scripts/mcphub_remote.py (MCPHub-first runner & output compactor)."""

from __future__ import annotations

from pathlib import Path
from unittest import mock

from scripts import mcphub_remote as mr


def test_compact_output_passthrough_short() -> None:
    text = "line 1\nline 2\nall good"
    out, raw_path, compacted, saved = mr.compact_output(
        text, max_lines=10, max_chars=200
    )
    assert out == text
    assert raw_path is None
    assert compacted is False
    assert saved == 0


def test_compact_output_preserves_errors_diffs_and_writes_raw() -> None:
    lines = [f"info log line {i}" for i in range(120)]
    lines[40] = "ERROR: connection refused to backend"
    lines[55] = "WARNING: retry scheduled"
    lines[70] = "diff --git a/app.py b/app.py"
    lines[71] = "@@ -1,3 +1,4 @@"
    raw = "\n".join(lines)

    out, raw_path, compacted, saved = mr.compact_output(
        raw, exit_code=1, max_lines=40, max_chars=3000
    )
    assert compacted is True
    assert saved > 0
    assert raw_path is not None
    assert Path(raw_path).is_file()
    assert Path(raw_path).read_text(encoding="utf-8") == raw
    Path(raw_path).unlink(missing_ok=True)

    assert "info log line 0" in out
    assert "info log line 119" in out
    assert "ERROR: connection refused to backend" in out
    assert "WARNING: retry scheduled" in out
    assert "diff --git a/app.py b/app.py" in out
    assert "exit=1" in out
    assert "raw:" in out


def test_parse_mcp_body_json_and_sse() -> None:
    assert mr.parse_mcp_body('{"result": {"ok": true}}') == {"result": {"ok": True}}
    sse = 'event: message\ndata: {"jsonrpc":"2.0","id":1,"result":{"ok":true}}\n'
    assert mr.parse_mcp_body(sse)["result"] == {"ok": True}
    assert mr.parse_mcp_body("") == {}


def test_resolve_host_route_defaults_and_custom(monkeypatch) -> None:
    assert mr.resolve_host_route("dell")["tool"] == "compute-workers-dell_host_exec"
    assert (
        mr.resolve_host_route("notebook")["tool"]
        == "notebook-worker-notebook_host_exec"
    )
    assert mr.resolve_host_route("oracle")["ssh_host"] == "oracle-vm"
    monkeypatch.setenv(
        "MCPHUB_REMOTE_HOST_MAP_JSON",
        '{"custom": {"tool": "custom-exec", "ssh_host": "custom-host"}}',
    )
    assert mr.resolve_host_route("custom")["tool"] == "custom-exec"


def test_execute_remote_uses_mcphub_first(monkeypatch) -> None:
    monkeypatch.setenv("MCPHUB_URL", "https://example.invalid/mcp/$smart")
    monkeypatch.setenv("MCPHUB_TOKEN", "test-token")
    with (
        mock.patch.object(
            mr, "call_mcphub_tool", return_value=(True, 0, "ok")
        ) as m_mcp,
        mock.patch.object(mr, "run_ssh_fallback") as m_ssh,
    ):
        res = mr.execute_remote("dell", "echo ok", compact=False)
    assert res.transport == "mcphub:compute-workers-dell_host_exec"
    assert res.exit_code == 0
    assert res.output == "ok"
    m_mcp.assert_called_once()
    m_ssh.assert_not_called()


def test_execute_remote_falls_back_to_secondary_tool(monkeypatch) -> None:
    monkeypatch.setenv("MCPHUB_URL", "https://example.invalid/mcp/$smart")
    monkeypatch.setenv("MCPHUB_TOKEN", "test-token")
    monkeypatch.setenv(
        "MCPHUB_REMOTE_HOST_MAP_JSON",
        '{"dual": {"tool": "primary-exec", "fallback_tool": "secondary-exec", "ssh_host": "dual-host"}}',
    )
    with (
        mock.patch.object(
            mr,
            "call_mcphub_tool",
            side_effect=[(False, 1, "primary down"), (True, 0, "secondary ok")],
        ) as m_mcp,
        mock.patch.object(mr, "run_ssh_fallback") as m_ssh,
    ):
        res = mr.execute_remote("dual", "Get-Date", compact=False)
    assert res.transport == "mcphub:secondary-exec"
    assert res.output == "secondary ok"
    assert m_mcp.call_count == 2
    m_ssh.assert_not_called()


def test_execute_remote_falls_back_to_native_ssh(monkeypatch) -> None:
    monkeypatch.setenv("MCPHUB_URL", "https://example.invalid/mcp/$smart")
    monkeypatch.setenv("MCPHUB_TOKEN", "test-token")
    with (
        mock.patch.object(mr, "call_mcphub_tool", return_value=(False, 1, "HTTP 502")),
        mock.patch.object(mr, "run_ssh_fallback", return_value=(0, "ssh ok")) as m_ssh,
    ):
        res = mr.execute_remote("dell", "uname -a", compact=False)
    assert res.transport == "ssh-fallback"
    assert res.exit_code == 0
    assert res.output == "ssh ok"
    assert res.fallback_reason == "HTTP 502"
    m_ssh.assert_called_once()


def test_execute_remote_no_fallback_returns_error(monkeypatch) -> None:
    monkeypatch.delenv("MCPHUB_URL", raising=False)
    monkeypatch.delenv("MCPHUB_TOKEN", raising=False)
    monkeypatch.delenv("MCPHUB_USE_INFISICAL", raising=False)
    res = mr.execute_remote("dell", "uname -a", allow_fallback=False)
    assert res.transport == "none"
    assert res.exit_code == 1
    assert "fallback disabled" in res.output


def test_resolve_mcphub_credentials_infisical(monkeypatch) -> None:
    monkeypatch.delenv("MCPHUB_URL", raising=False)
    monkeypatch.delenv("MCPHUB_TOKEN", raising=False)
    monkeypatch.setenv("MCPHUB_USE_INFISICAL", "true")
    with mock.patch.object(
        mr,
        "_infisical_get",
        side_effect=lambda k: (
            "https://gw.invalid/mcp/$smart" if k == "MCPHUB_URL" else "tok"
        ),
    ):
        url, token = mr.resolve_mcphub_credentials()
    assert url == "https://gw.invalid/mcp/$smart"
    assert token == "tok"
