"""Focused zero-network unit tests for core faserf-agy-suite modules."""

from __future__ import annotations

import io
import json
import os
import stat
import sys
import time
import urllib.error
from pathlib import Path
from typing import Any

import pytest

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import auth_manager  # noqa: E402
import config_store  # noqa: E402
import fleet_client  # noqa: E402
import mcp_server  # noqa: E402
import mcphub_proxy  # noqa: E402
import ssh_client  # noqa: E402


class _FakeResp:
    def __init__(self, body: str, status: int = 200) -> None:
        self._body = body.encode("utf-8")
        self.status = status

    def read(self) -> bytes:
        return self._body

    def __enter__(self) -> _FakeResp:
        return self

    def __exit__(self, *_args: Any) -> bool:
        return False


def _iso_env(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    for key in (
        "MCPHUB_URL", "MCPHUB_TOKEN", "MCPHUB_API_KEY", "OMNIROUTE_URL", "OMNIROUTE_API_KEY",
        "OMNIROUTE_TOKEN", "PASEO_URL", "PASEO_TOKEN", "PASEO_API_KEY", "OPENCODE_URL",
        "OPENCODE_TOKEN", "AGY_VECTOR_DB_DSN", "PG_DSN", "FLEET_NODES_JSON", "HA_URL", "CLUSTER_PEERS",
    ):
        monkeypatch.delenv(key, raising=False)


# --- auth_manager.py ---
def test_auth_save_atomic_and_permissions(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    saved = auth_manager.save_auth({"oidc": {"access_token": "tok"}, "services": {}})
    assert saved.is_file()
    assert not saved.with_suffix(".json.tmp").exists()
    assert auth_manager.load_auth()["oidc"]["access_token"] == "tok"
    if os.name == "posix":
        assert stat.S_IMODE(saved.stat().st_mode) == 0o600


def test_auth_env_vs_file_token_precedence(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    auth_manager.set_service_credentials("mcphub", url="https://hub.example/", token="file-tok")
    assert auth_manager.get_service_token("mcphub") == "file-tok"
    monkeypatch.setenv("MCPHUB_TOKEN", "env-tok")
    assert auth_manager.get_service_token("mcphub") == "env-tok"
    assert auth_manager.get_service_token("unknown") == ""
    with pytest.raises(ValueError, match="Unsupported service"):
        auth_manager.set_service_credentials("bogus", token="x")


def test_auth_redacted_status_oidc_expiry(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    auth_manager.set_service_credentials("omniroute", url="https://or.example", token="secret-xyz")
    auth_manager.save_auth({
        "oidc": {"access_token": "live-access", "subject": "alice", "expires_at": int(time.time()) + 300},
        "services": {"omniroute": {"url": "https://or.example", "token": "secret-xyz"}},
    })
    st = auth_manager.redacted_status()
    assert st["oidc"]["signed_in"] is True
    assert st["oidc"]["subject"] == "alice"
    assert st["services"]["omniroute"]["has_token"] is True
    assert "secret-xyz" not in json.dumps(st)
    assert "live-access" not in json.dumps(st)

    auth_manager.save_auth({"oidc": {"access_token": "old", "expires_at": int(time.time()) - 10}, "services": {}})
    assert auth_manager.redacted_status()["oidc"]["signed_in"] is False

    auth_manager.save_auth({"oidc": {"access_token": "noexp", "expires_at": 0}, "services": {}})
    assert auth_manager.redacted_status()["oidc"]["signed_in"] is True


# --- ssh_client.py ---
def test_ssh_discover_hosts_and_approval_keywords(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    monkeypatch.setenv("HOME", str(tmp_path))
    ssh_dir = tmp_path / ".ssh"
    ssh_dir.mkdir()
    (ssh_dir / "config").write_text(
        "Host *\n  User ignored\n"
        "Host worker-1\n  HostName 192.0.2.2\n  User ops\n"
        "Host gpu-box\n  HostName 192.0.2.3\n  User dev\n",
        encoding="utf-8",
    )
    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("ssh", {})["hosts"] = [
        {"alias": "worker-1", "ssh_host": "worker-primary", "fallback_hosts": ["worker-bak"], "mcphub_tool": "ssh_w1"},
    ]
    config_store.save_config(cfg)

    hosts = {h["alias"]: h for h in ssh_client.discover_ssh_hosts(include_ssh_config=True)}
    assert "*" not in hosts
    assert hosts["worker-1"]["source"] == "config"
    assert hosts["worker-1"]["ssh_host"] == "worker-primary"
    assert hosts["gpu-box"]["source"] == "ssh_config"
    assert hosts["gpu-box"]["require_approval"] is True


def test_ssh_exec_approval_gate_and_parsing(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("ssh", {})["hosts"] = [
        {"alias": "gpu-box", "ssh_host": "gpu-box", "require_approval": True},
        {"alias": "node-a", "ssh_host": "node-a", "mcphub_tool": "exec_a"},
    ]
    cfg.setdefault("modules", {}).setdefault("fleet", {})["prefer_transport"] = "mcphub-first"
    config_store.save_config(cfg)

    blocked = ssh_client.ssh_exec("gpu-box", "hostname", approved=False)
    assert blocked["ok"] is False and blocked["exit_code"] == 126 and blocked["attempts"] == 0

    monkeypatch.setattr(ssh_client, "call_mcphub_tool", lambda *_a, **_kw: {"ok": True, "result": {"structuredContent": {"exit_code": 2, "stderr": "boom"}}})
    res = ssh_client.ssh_exec("node-a", "false")
    assert res["ok"] is False and res["exit_code"] == 2 and "boom" in res["output"]
    monkeypatch.setattr(ssh_client, "call_mcphub_tool", lambda *_a, **_kw: {"ok": True, "result": {"content": [{"text": '{"returncode": 0, "stdout": "hi"}'}]}})
    res_ok = ssh_client.ssh_exec("node-a", "echo hi")
    assert res_ok["ok"] is True and res_ok["exit_code"] == 0 and res_ok["output"] == "hi"
    monkeypatch.setattr(ssh_client, "call_mcphub_tool", lambda *_a, **_kw: {"ok": False, "error": "down"})
    monkeypatch.setattr(ssh_client, "_run_native_ssh", lambda *_a, **_kw: {"ok": True, "transport": "ssh", "exit_code": 0, "output": "fb", "transport_error": False})
    fb = ssh_client.ssh_exec("node-a", "uptime", retries=1)
    assert fb["ok"] is True and fb["output"] == "fb" and fb["attempts"] == 2


def test_ssh_tar_exclude_and_push_approval_gate(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    assert ssh_client._should_exclude(("a", "__pycache__", "x.pyc"), ("__pycache__", ".git")) is True
    assert ssh_client._should_exclude(("a", "main.py"), ("__pycache__", ".git")) is False

    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("ssh", {})["hosts"] = [{"alias": "desktop-1", "require_approval": True}]
    config_store.save_config(cfg)

    src = tmp_path / "src"
    src.mkdir()
    blocked = ssh_client.ssh_push_dir("desktop-1", src, "/tmp/dst", approved=False)
    assert blocked["ok"] is False and blocked["exit_code"] == 126
    missing = ssh_client.ssh_push_dir("node-x", tmp_path / "nope", "/tmp/dst", approved=True)
    assert missing["ok"] is False


# --- fleet_client.py ---
def test_fleet_http_json_errors(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(fleet_client.urllib.request, "urlopen", lambda *_a, **_kw: _FakeResp('{"ok": true}'))
    assert fleet_client.http_json("https://x.example") == (200, {"ok": True})

    monkeypatch.setattr(fleet_client.urllib.request, "urlopen", lambda *_a, **_kw: _FakeResp("[1, 2]"))
    assert fleet_client.http_json("https://x.example") == (200, {"data": [1, 2]})

    def _http_err(*_a: Any, **_kw: Any) -> Any:
        raise urllib.error.HTTPError("https://x.example", 502, "Bad", {}, io.BytesIO(b'{"error": "upstream"}'))  # type: ignore[arg-type]

    monkeypatch.setattr(fleet_client.urllib.request, "urlopen", _http_err)
    assert fleet_client.http_json("https://x.example") == (502, {"error": "upstream"})

    def _net_err(*_a: Any, **_kw: Any) -> Any:
        raise urllib.error.URLError("unreachable")

    monkeypatch.setattr(fleet_client.urllib.request, "urlopen", _net_err)
    code, body = fleet_client.http_json("https://x.example")
    assert code == 0 and body["ok"] is False and "unreachable" in body["error"]


def test_fleet_load_nodes_dedup(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    assert fleet_client.load_nodes()[0]["name"] == "local"

    monkeypatch.setenv("FLEET_NODES_JSON", json.dumps([
        {"name": "n1", "url": "https://n1.example/"},
        {"name": "n1-dup", "url": "https://n1.example"},
    ]))
    monkeypatch.setenv("HA_URL", "https://ha.example/")
    monkeypatch.setenv("CLUSTER_PEERS", "https://n1.example, https://n2.example/")
    nodes = fleet_client.load_nodes()
    assert [n["url"] for n in nodes] == ["https://n1.example", "https://ha.example", "https://n2.example"]

    monkeypatch.setenv("FLEET_NODES_JSON", "{bad json")
    with pytest.raises(RuntimeError, match="Invalid FLEET_NODES_JSON"):
        fleet_client.load_nodes()


def test_fleet_score_candidate_guards(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    gate = fleet_client.CandidateNode(name="ws", url="https://ws", online=True, require_approval=True)
    assert fleet_client.score_candidate(gate, "simple task")["reason"] == "approval_required"

    low_ram = fleet_client.CandidateNode(name="w", url="https://w", online=True, ram_free_mb=256)
    assert fleet_client.score_candidate(low_ram)["reason"] == "low_ram"

    low_bat = fleet_client.CandidateNode(name="lap", url="https://l", online=True, on_battery=True, battery_pct=15)
    assert fleet_client.score_candidate(low_bat)["reason"] == "low_battery"

    off = fleet_client.CandidateNode(name="off", url="https://o", online=False)
    assert fleet_client.score_candidate(off)["eligible"] is False

    best = fleet_client.CandidateNode(
        name="worker-1", url="https://w1", online=True, quota_pct=80, ram_free_mb=8192, role="worker"
    )
    sleepy = fleet_client.CandidateNode(name="s1", url="https://s1", sleeping=True, quota_pct=90)
    ranked = fleet_client.rank_candidates([off, sleepy, best], "docker pytest build")
    assert [r["name"] for r in ranked] == ["worker-1", "s1", "off"]


def test_fleet_wake_sleeping_node_approval_gate(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("services", {})["fleet_nodes"] = [
        {"name": "gpu-node", "url": "https://gpu", "require_approval": True, "wake_tool": "wol_gpu"},
        {"name": "worker-a", "url": "https://wa", "wake_tool": "wol_wa"},
    ]
    cfg.setdefault("modules", {}).setdefault("fswarm", {})["default_wake_tool"] = "wol_default"
    config_store.save_config(cfg)

    denied = fleet_client.wake_sleeping_node("gpu-node", approved=False)
    assert denied["ok"] is False and "Approval required" in denied["error"]

    calls: list[str] = []

    def _fake_call(tool: str, _args: dict[str, Any], **_kw: Any) -> dict[str, Any]:
        calls.append(tool)
        return {"ok": tool != "wol_wa", "tool": tool}

    monkeypatch.setattr(fleet_client, "call_mcphub_tool", _fake_call)
    assert fleet_client.wake_sleeping_node("gpu-node", approved=True)["ok"] is True
    assert fleet_client.wake_sleeping_node("worker-a", approved=False)["tool"] == "wol_default"
    assert calls == ["wol_gpu", "wol_wa", "wol_default"]


# --- mcphub_proxy.py ---
def test_mcphub_parse_response() -> None:
    assert mcphub_proxy._parse_mcp_response("") == {}
    assert mcphub_proxy._parse_mcp_response('{"result": 1}') == {"result": 1}
    sse = 'event: message\ndata: {"result": 1}\n\nevent: message\ndata: {"result": 2}\n'
    assert mcphub_proxy._parse_mcp_response(sse) == {"result": 2}


def test_mcphub_404_retry_and_expected_sid_safety(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    mcphub_proxy._SESSIONS.clear()
    url = "https://hub.example/mcp"
    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("services", {})["mcphub_url"] = url
    config_store.save_config(cfg)

    seq = iter([
        (200, {"mcp-session-id": "sid-1"}, "{}"),
        (200, {}, "{}"),
        (404, {}, "session expired"),
        (200, {"mcp-session-id": "sid-2"}, "{}"),
        (200, {}, "{}"),
        (200, {}, 'data: {"jsonrpc":"2.0","id":2,"result":{"ok":true}}\n'),
    ])
    monkeypatch.setattr(mcphub_proxy, "_post_json", lambda *_a, **_kw: next(seq))
    res = mcphub_proxy.call_mcphub_tool("ping")
    assert res == {"ok": True, "result": {"ok": True}}
    assert mcphub_proxy._SESSIONS[url][0] == "sid-2"

    mcphub_proxy._invalidate_session(url, expected_sid="sid-1")
    assert url in mcphub_proxy._SESSIONS
    mcphub_proxy._invalidate_session(url, expected_sid="sid-2")
    assert url not in mcphub_proxy._SESSIONS


def test_mcphub_missing_url_and_rpc_error(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    mcphub_proxy._SESSIONS.clear()
    cfg = config_store.load_config(include_env=False)
    cfg.setdefault("services", {})["mcphub_url"] = ""
    config_store.save_config(cfg)
    assert mcphub_proxy.call_mcphub_tool("ping")["ok"] is False

    cfg["services"]["mcphub_url"] = "https://hub.example/mcp"
    config_store.save_config(cfg)
    monkeypatch.setattr(mcphub_proxy, "_ensure_session", lambda *_a, **_kw: "sid-x")
    monkeypatch.setattr(mcphub_proxy, "_post_json", lambda *_a, **_kw: (200, {}, '{"error":{"code":-32000}}'))
    assert mcphub_proxy.call_mcphub_tool("ping")["ok"] is False


# --- mcp_server.py ---
def test_mcp_server_call_tool_dispatch_and_errors(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _iso_env(tmp_path, monkeypatch)
    with pytest.raises(ValueError, match="Unknown tool"):
        mcp_server._call_tool("does_not_exist", {})

    r_mode = mcp_server._call_tool("suite_set_relay_mode", {"mode": "always"})
    assert r_mode["structuredContent"]["config"]["modules"]["relay"]["mode"] == "always"

    mcp_server._call_tool("suite_upsert_ssh_host", {"alias": "n1", "ssh_host": "n1.local", "require_approval": True})
    assert mcp_server._call_tool("suite_ssh_hosts", {})["structuredContent"]["hosts"][0]["alias"] == "n1"
    mcp_server._call_tool("suite_delete_ssh_host", {"alias": "n1"})

    mcp_server._call_tool("suite_upsert_fleet_node", {"name": "w1", "url": "https://w1.example/"})
    nodes = config_store.load_config(include_env=False)["services"]["fleet_nodes"]
    assert any(n["name"] == "w1" and n["url"] == "https://w1.example" for n in nodes)
    mcp_server._call_tool("suite_delete_fleet_node", {"name": "w1"})

    monkeypatch.setattr(mcp_server, "fleet_status", lambda: [{"name": "w1", "online": True}])
    assert mcp_server._call_tool("suite_fleet_status", {})["structuredContent"]["nodes"] == [{"name": "w1", "online": True}]

    monkeypatch.setattr(mcp_server, "paseo_list", lambda: (_ for _ in ()).throw(RuntimeError("offline")))
    paseo_res = json.loads(mcp_server._call_tool("suite_paseo_list", {})["content"][0]["text"])
    assert paseo_res["ok"] is False and "offline" in paseo_res["error"]

    monkeypatch.setattr(mcp_server, "call_mcphub_tool", lambda *_a, **_kw: {"ok": True, "result": "pong"})
    assert mcp_server._call_tool("suite_mcphub_call", {"tool_name": "ping"})["structuredContent"]["result"] == "pong"

    monkeypatch.setattr(mcp_server, "optimize_prompt", lambda p, force=True: {"prompt": p, "force": force})
    assert mcp_server._call_tool("suite_omniroute_optimize", {"prompt": "hi"})["structuredContent"]["force"] is True

    assert "logs" in mcp_server._call_tool("suite_logs_get", {"limit": 5})["structuredContent"]
    assert mcp_server._call_tool("suite_logs_clear", {})["content"][0]["text"] == "Logs cleared."
    assert "drafts" in mcp_server._call_tool("suite_issues_status", {})["structuredContent"]
    assert "authenticated" in mcp_server._call_tool("suite_github_auth_status", {})["structuredContent"]
