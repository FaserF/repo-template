"""Unit tests for addon_auth CIDR trust, hardware_probe, and a2a_core."""

from __future__ import annotations

import importlib.util
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

REPO_ROOT = Path(__file__).resolve().parents[1]
SDK_SRC = REPO_ROOT / "packages" / "faserf-addon-sdk" / "src"
if str(SDK_SRC) not in sys.path:
    sys.path.insert(0, str(SDK_SRC))

from faserf_addon_sdk import (  # noqa: E402
    A2A_PROTOCOL_VERSION,
    INGRESS_ALLOWED_NETWORKS,
    INGRESS_ALLOWED_PEERS,
    A2ADispatcher,
    AddonAuthConfig,
    AddonAuthManager,
    build_agent_card,
    clear_hardware_metrics_cache,
    collect_hardware_metrics,
)
from faserf_addon_sdk import hardware_probe as hp  # noqa: E402


def _load_template_addon_auth():
    path = REPO_ROOT / "templates" / "ha-addon" / "addon_auth.py"
    parent = str(path.parent)
    if parent not in sys.path:
        sys.path.insert(0, parent)
    spec = importlib.util.spec_from_file_location("tpl_addon_auth_cidr", path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules["tpl_addon_auth_cidr"] = mod
    spec.loader.exec_module(mod)
    return mod


def _ip(*octets: int | str) -> str:
    return ".".join(str(part) for part in octets)


def test_addon_auth_cidr_and_ipv4_mapped_and_invalid() -> None:
    mgr = AddonAuthManager(AddonAuthConfig())
    assert _ip(172, 30, 32, 2) in INGRESS_ALLOWED_PEERS
    assert any(
        str(net) == f"{_ip(172, 30, 32, 0)}/23" for net in INGRESS_ALLOWED_NETWORKS
    )

    for allowed in (
        _ip(172, 30, 32, 1),
        _ip(172, 30, 32, 2),
        _ip(172, 30, 32, 45),
        _ip(172, 30, 33, 10),
        _ip(172, 30, 33, 254),
        f"::ffff:{_ip(172, 30, 33, 12)}",
        f"::FFFF:{_ip(172, 30, 32, 9)}",
        "127.0.0.1",
        "127.0.0.9",
        "::1",
        "::ffff:127.0.0.1",
    ):
        assert mgr.is_ingress_peer(allowed) is True, allowed

    for denied in (
        None,
        "",
        "   ",
        "not-an-ip",
        _ip(172, 30, 31, 255),
        _ip(172, 30, 34, 1),
        "203.0.113.10",
        "::ffff:203.0.113.10",
        _ip(10, 0, 0, 1),
    ):
        assert mgr.is_ingress_peer(denied) is False, denied

    # Verify template copy matches SDK behavior
    tpl_mod = _load_template_addon_auth()
    tpl_mgr = tpl_mod.AddonAuthManager(tpl_mod.AddonAuthConfig())
    assert tpl_mgr.is_ingress_peer(f"::ffff:{_ip(172, 30, 33, 77)}") is True
    assert tpl_mgr.is_ingress_peer("bad-ip") is False
    assert tpl_mgr.is_ingress_peer("203.0.113.5") is False


def test_hardware_probe_metrics_and_ttl_cache(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    clear_hardware_metrics_cache()

    loadavg = tmp_path / "loadavg"
    loadavg.write_text("1.50 1.20 0.80 2/128 999\n", encoding="utf-8")

    meminfo = tmp_path / "meminfo"
    meminfo.write_text(
        "MemTotal:       16777216 kB\nMemAvailable:   12582912 kB\n",
        encoding="utf-8",
    )

    cg_max = tmp_path / "memory.max"
    cg_max.write_text(str(8 * 1024 * 1024 * 1024), encoding="utf-8")
    cg_cur = tmp_path / "memory.current"
    cg_cur.write_text(str(2 * 1024 * 1024 * 1024), encoding="utf-8")

    ps_dir = tmp_path / "power_supply"
    bat = ps_dir / "BAT0"
    bat.mkdir(parents=True)
    (bat / "capacity").write_text("72\n", encoding="utf-8")
    (bat / "status").write_text("Discharging\n", encoding="utf-8")

    th_dir = tmp_path / "thermal"
    tz = th_dir / "thermal_zone0"
    tz.mkdir(parents=True)
    (tz / "temp").write_text("54500\n", encoding="utf-8")

    monkeypatch.setattr(hp, "_PROC_LOADAVG", loadavg)
    monkeypatch.setattr(hp, "_PROC_MEMINFO", meminfo)
    monkeypatch.setattr(hp, "_CGROUP_MEM_MAX", cg_max)
    monkeypatch.setattr(hp, "_CGROUP_MEM_CURRENT", cg_cur)
    monkeypatch.setattr(hp, "_POWER_SUPPLY_DIR", ps_dir)
    monkeypatch.setattr(hp, "_THERMAL_DIR", th_dir)
    monkeypatch.setattr(hp.os, "cpu_count", lambda: 4)
    monkeypatch.setattr(
        hp.shutil,
        "disk_usage",
        lambda _p: SimpleNamespace(
            total=100 * 1024**3, used=40 * 1024**3, free=60 * 1024**3
        ),
    )

    data = collect_hardware_metrics(str(tmp_path), ttl_seconds=60.0)
    assert data["cpu_count"] == 4
    assert data["load_1m"] == 1.5
    assert data["cpu_load_pct"] == 37.5
    assert data["ram_total_mb"] == 8192
    assert data["ram_free_mb"] == 6144
    assert data["ram_used_pct"] == 25.0
    assert data["disk_free_gb"] == 60.0
    assert data["disk_total_gb"] == 100.0
    assert data["battery_pct"] == 72
    assert data["on_battery"] is True
    assert data["thermal_c"] == 54.5

    # Cached result returned when not forced
    loadavg.write_text("4.00 4.00 4.00 4/128 999\n", encoding="utf-8")
    cached = collect_hardware_metrics(str(tmp_path), ttl_seconds=60.0)
    assert cached["load_1m"] == 1.5

    # force=True refreshes cache
    refreshed = collect_hardware_metrics(str(tmp_path), ttl_seconds=60.0, force=True)
    assert refreshed["load_1m"] == 4.0
    assert refreshed["cpu_load_pct"] == 100.0


def test_hardware_probe_handles_missing_files(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    clear_hardware_metrics_cache()
    missing = tmp_path / "does_not_exist"
    monkeypatch.setattr(hp, "_PROC_LOADAVG", missing)
    monkeypatch.setattr(hp, "_PROC_MEMINFO", missing)
    monkeypatch.setattr(hp, "_CGROUP_MEM_MAX", missing)
    monkeypatch.setattr(hp, "_CGROUP_MEM_CURRENT", missing)
    monkeypatch.setattr(hp, "_POWER_SUPPLY_DIR", missing)
    monkeypatch.setattr(hp, "_THERMAL_DIR", missing)

    data = collect_hardware_metrics(str(tmp_path), force=True)
    assert data["battery_pct"] is None
    assert data["on_battery"] is False
    assert data["thermal_c"] is None
    assert data["ram_total_mb"] == 0


@pytest.mark.asyncio
async def test_a2a_agent_card_and_dispatcher() -> None:
    card = build_agent_card(
        name="worker-a",
        description="Test worker",
        url="https://example.com/a2a",
        version="1.0.0",
        node_id="node-a",
        capabilities=["agents/status", "tasks/send"],
        skills=[{"id": "code", "name": "Code"}],
        metadata={"tier": "primary"},
    )
    assert card["protocolVersion"] == A2A_PROTOCOL_VERSION == "0.2"
    assert card["metadata"]["node_id"] == "node-a"
    assert card["metadata"]["tier"] == "primary"

    async def _boom(_params: dict, _ctx: dict) -> dict:
        raise RuntimeError("boom token=supersecret12345")

    dispatcher = A2ADispatcher(
        agent_card=card,
        handlers={
            "agents/status": lambda params, ctx: {
                "ok": True,
                "caller": ctx.get("caller"),
                "echo": params.get("x"),
            },
            "a2a_orchestrate": _boom,
        },
        max_tasks=2,
    )

    ext = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 1, "method": "agent/authenticatedExtendedCard"}
    )
    assert ext["result"]["name"] == "worker-a"

    status = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 2, "method": "agents/status", "params": {"x": 7}},
        context={"caller": "hub"},
    )
    assert status["result"] == {"ok": True, "caller": "hub", "echo": 7}

    # Task send/get/cancel + bounded eviction (max_tasks=2)
    t1 = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 3, "method": "tasks/send", "params": {"id": "t1"}}
    )
    assert t1["result"]["id"] == "t1"
    await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 4, "method": "message/send", "params": {"id": "t2"}}
    )
    await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 5, "method": "tasks/send", "params": {"id": "t3"}}
    )
    assert dispatcher.get_task("t1") is None
    got_t2 = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 6, "method": "tasks/get", "params": {"id": "t2"}}
    )
    assert got_t2["result"]["status"]["state"] == "submitted"
    canceled = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 7, "method": "tasks/cancel", "params": {"id": "t2"}}
    )
    assert canceled["result"]["status"]["state"] == "canceled"

    # Standard JSON-RPC 2.0 error codes
    err_req = await dispatcher.dispatch({"id": 8, "method": "agents/status"})
    assert err_req["error"]["code"] == -32600
    err_meth = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 9, "method": "nope/method"}
    )
    assert err_meth["error"]["code"] == -32601
    err_params = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 10, "method": "tasks/get", "params": []}  # type: ignore[dict-item]
    )
    assert err_params["error"]["code"] == -32602
    err_missing_id = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 11, "method": "tasks/get", "params": {}}
    )
    assert err_missing_id["error"]["code"] == -32602
    err_int = await dispatcher.dispatch(
        {"jsonrpc": "2.0", "id": 12, "method": "a2a_orchestrate"}
    )
    assert err_int["error"]["code"] == -32603
    assert "supersecret12345" not in err_int["error"]["message"]
