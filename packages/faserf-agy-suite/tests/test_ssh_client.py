"""Unit tests for hardened SSH client: anti-hang flags, retries, fallback hosts, MCPHub failover, and tar sync."""

from __future__ import annotations

import io
import json
import subprocess
import sys
import tarfile
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import ssh_client  # noqa: E402


class _FakeProc:
    def __init__(self, returncode: int = 0, stdout: str = "", stderr: str = "", *, timeout: bool = False) -> None:
        self.returncode = returncode
        self._stdout = stdout
        self._stderr = stderr
        self._timeout = timeout
        self.killed = False
        self.received_input: bytes | None = None

    def communicate(self, input=None, timeout=None):  # noqa: A002
        self.received_input = input
        if self._timeout and not self.killed:
            raise subprocess.TimeoutExpired(cmd="ssh", timeout=timeout or 1)
        return self._stdout, self._stderr

    def kill(self) -> None:
        self.killed = True


def _write_cfg(tmp_path: Path, monkeypatch, *, prefer: str = "ssh-first", hosts: list[dict] | None = None) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    cfg = config_store.default_config()
    cfg["modules"]["fleet"]["prefer_transport"] = prefer
    cfg["ssh"]["retries"] = 2
    cfg["ssh"]["retry_backoff_s"] = 0.0
    cfg["ssh"]["connect_timeout_s"] = 6
    cfg["ssh"]["alive_interval_s"] = 4
    cfg["ssh"]["alive_count_max"] = 2
    cfg["ssh"]["hosts"] = hosts or [
        {
            "alias": "node-a",
            "ssh_host": "node-a",
            "fallback_hosts": ["node-a-wan"],
            "mcphub_tool": "workers-node_a_exec",
            "role": "primary-vm",
            "require_approval": False,
        },
        {
            "alias": "workstation-gpu",
            "ssh_host": "workstation-gpu",
            "fallback_hosts": [],
            "mcphub_tool": "",
            "role": "workstation",
            "require_approval": True,
        },
    ]
    config_store.save_config(cfg)


def test_native_ssh_uses_antihang_flags_and_kills_on_timeout(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch)
    seen: dict = {}

    def _fake_popen(cmd, **kwargs):
        proc = _FakeProc(timeout=True)
        seen["cmd"] = cmd
        seen["kwargs"] = kwargs
        seen["proc"] = proc
        return proc

    monkeypatch.setattr(ssh_client.subprocess, "Popen", _fake_popen)
    res = ssh_client.ssh_exec("node-a", "uptime", timeout_s=10, retries=1)
    assert res["ok"] is False
    assert res["exit_code"] == 125 or res["exit_code"] == 124
    assert seen["proc"].killed is True
    cmd = seen["cmd"]
    assert "-n" in cmd
    assert "BatchMode=yes" in cmd
    assert "ConnectTimeout=6" in cmd
    assert "ServerAliveInterval=4" in cmd
    assert "ServerAliveCountMax=2" in cmd
    assert seen["kwargs"]["stdin"] is subprocess.DEVNULL


def test_ssh_exec_retries_and_falls_back_on_255(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch, prefer="ssh-first")
    calls: list[str] = []

    def _fake_popen(cmd, **kwargs):
        target = cmd[-2]
        calls.append(target)
        if target == "node-a":
            return _FakeProc(returncode=255, stderr="Connection timed out")
        return _FakeProc(returncode=0, stdout="WAN_OK\n")

    monkeypatch.setattr(ssh_client.subprocess, "Popen", _fake_popen)
    res = ssh_client.ssh_exec("node-a", "echo WAN_OK")
    assert res["ok"] is True
    assert res["target"] == "node-a-wan"
    assert res["output"] == "WAN_OK"
    assert calls == ["node-a", "node-a", "node-a-wan"]
    assert res["attempts"] == 3


def test_discover_ssh_hosts_auto_matches_prefixed_ssh_config_alias(tmp_path: Path, monkeypatch) -> None:
    home = tmp_path / "home"
    (home / ".ssh").mkdir(parents=True)
    (home / ".ssh" / "config").write_text("Host oracle-vm\n  HostName example.invalid\n", encoding="utf-8")
    monkeypatch.setattr(Path, "home", classmethod(lambda _cls: home))
    _write_cfg(
        tmp_path,
        monkeypatch,
        prefer="ssh-first",
        hosts=[{"alias": "oracle", "ssh_host": "oracle", "fallback_hosts": [], "mcphub_tool": "", "role": "primary-vm", "require_approval": False}],
    )
    hosts = {h["alias"]: h for h in ssh_client.discover_ssh_hosts()}
    assert hosts["oracle"]["ssh_host"] == "oracle-vm"
    assert "oracle" in hosts["oracle"]["fallback_hosts"]


def test_discover_ssh_hosts_keeps_exact_multi_alias_without_prefix_link(tmp_path: Path, monkeypatch) -> None:
    home = tmp_path / "home"
    (home / ".ssh").mkdir(parents=True)
    (home / ".ssh" / "config").write_text("Host oracle oracle-vm\n  HostName example.invalid\nHost oracle-wan\n  HostName example.invalid\n", encoding="utf-8")
    monkeypatch.setattr(Path, "home", classmethod(lambda _cls: home))
    _write_cfg(
        tmp_path, monkeypatch, prefer="ssh-first",
        hosts=[{"alias": "oracle", "ssh_host": "oracle", "fallback_hosts": [], "mcphub_tool": "", "role": "primary-vm", "require_approval": False}],
    )
    hosts = {h["alias"]: h for h in ssh_client.discover_ssh_hosts()}
    assert hosts["oracle"]["ssh_host"] == "oracle"
    assert hosts["oracle"]["fallback_hosts"] == []



def test_ssh_exec_does_not_retry_non_255_remote_error(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch, prefer="ssh-first")
    calls: list[str] = []

    def _fake_popen(cmd, **kwargs):
        calls.append(cmd[-2])
        return _FakeProc(returncode=1, stderr="grep: no match")

    monkeypatch.setattr(ssh_client.subprocess, "Popen", _fake_popen)
    res = ssh_client.ssh_exec("node-a", "false")
    assert res["ok"] is False
    assert res["exit_code"] == 1
    assert calls == ["node-a"]
    assert res["attempts"] == 1


def test_mcphub_first_falls_back_to_ssh_and_vice_versa(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch, prefer="mcphub-first")
    monkeypatch.setattr(ssh_client, "call_mcphub_tool", lambda *a, **kw: {"ok": False, "error": "hub down"})
    monkeypatch.setattr(ssh_client.subprocess, "Popen", lambda *a, **kw: _FakeProc(returncode=0, stdout="SSH_OK"))
    res = ssh_client.ssh_exec("node-a", "echo hi")
    assert res["ok"] is True
    assert res["transport"] == "ssh"
    assert res["attempts"] == 2

    _write_cfg(tmp_path, monkeypatch, prefer="ssh-first")
    monkeypatch.setattr(ssh_client.subprocess, "Popen", lambda *a, **kw: _FakeProc(returncode=255, stderr="timeout"))
    monkeypatch.setattr(
        ssh_client,
        "call_mcphub_tool",
        lambda *a, **kw: {"ok": True, "result": {"content": [{"type": "text", "text": json.dumps({"exit_code": 0, "stdout": "HUB_OK"})}]}},
    )
    res2 = ssh_client.ssh_exec("node-a", "echo hi")
    assert res2["ok"] is True
    assert res2["transport"] == "mcphub:workers-node_a_exec"
    assert res2["output"] == "HUB_OK"


def test_approval_gate_blocks_unapproved_and_allows_approved(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch)
    blocked = ssh_client.ssh_exec("workstation-gpu", "whoami")
    assert blocked["ok"] is False
    assert blocked["exit_code"] == 126

    monkeypatch.setattr(ssh_client.subprocess, "Popen", lambda *a, **kw: _FakeProc(returncode=0, stdout="user"))
    allowed = ssh_client.ssh_exec("workstation-gpu", "whoami", approved=True)
    assert allowed["ok"] is True
    assert allowed["output"] == "user"


def test_ssh_push_dir_excludes_pycache_and_streams_tar(tmp_path: Path, monkeypatch) -> None:
    _write_cfg(tmp_path, monkeypatch)
    src = tmp_path / "pkg"
    (src / "__pycache__").mkdir(parents=True)
    (src / "mod.py").write_text("print('ok')\n", encoding="utf-8")
    (src / "__pycache__" / "mod.cpython-314.pyc").write_bytes(b"junk")
    captured: dict = {}

    def _fake_popen(cmd, **kwargs):
        proc = _FakeProc(returncode=0)
        captured["cmd"] = cmd
        captured["proc"] = proc
        return proc

    monkeypatch.setattr(ssh_client.subprocess, "Popen", _fake_popen)
    res = ssh_client.ssh_push_dir("node-a", src, "/remote/pkg")
    assert res["ok"] is True
    assert res["files"] == 1
    assert "-n" not in captured["cmd"]
    payload = captured["proc"].received_input
    assert isinstance(payload, bytes) and len(payload) > 0
    with tarfile.open(fileobj=io.BytesIO(payload), mode="r:gz") as tf:
        names = tf.getnames()
    assert "mod.py" in names
    assert all("__pycache__" not in n for n in names)
