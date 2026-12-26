"""Unit tests for self-host topology detection and ssh_exec local-self short-circuit."""

from __future__ import annotations

import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import host_topology  # noqa: E402
import ssh_client  # noqa: E402


def test_detect_and_match_self_aliases(monkeypatch) -> None:
    monkeypatch.setenv("AGY_NODE", "worker-a")
    monkeypatch.setenv("HOSTNAME", "worker-a-worker")
    monkeypatch.setenv("IN_DOCKER", "1")
    monkeypatch.setenv("HOST_SSH_TARGET", "root@198.51.100.10")
    topo = host_topology.detect_local_topology(force_refresh=True)
    assert topo["in_docker"] is True
    assert topo["agy_node"] == "worker-a"
    assert "198.51.100.10" in topo["self_aliases"]
    assert host_topology.is_self_target("worker-a", topo=topo) is True
    assert host_topology.is_self_target("worker-a-worker", topo=topo) is True
    assert host_topology.is_self_target("root@198.51.100.10", topo=topo) is True
    assert host_topology.is_self_target("remote-other", topo=topo) is False

    cfg = {
        "ssh": {
            "hosts": [
                {"alias": "buildbox", "ssh_host": "198.51.100.10", "fallback_hosts": ["worker-a-worker"]},
                {"alias": "other", "ssh_host": "203.0.113.5", "fallback_hosts": []},
            ]
        }
    }
    assert host_topology.is_self_target("buildbox", cfg, topo=topo) is True
    assert host_topology.is_self_target("other", cfg, topo=topo) is False

    banner = host_topology.format_topology_banner(topo)
    assert "[SELF-HOST TOPOLOGY]" in banner
    assert "worker-a" in banner
    assert "NEVER SSH" in banner


def test_ssh_exec_short_circuits_self_target(monkeypatch) -> None:
    monkeypatch.setenv("AGY_NODE", "selfnode")
    monkeypatch.setenv("HOSTNAME", "selfnode-worker")
    host_topology.detect_local_topology(force_refresh=True)
    res = ssh_client.ssh_exec("selfnode", "echo self-ok")
    assert res["ok"] is True
    assert res["transport"] == "local-self"
    assert res["target"] == "local"
    assert res["attempts"] == 1
    assert res["output"] == "self-ok"
