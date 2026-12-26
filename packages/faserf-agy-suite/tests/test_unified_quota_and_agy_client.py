"""Tests for unified_quota, agy_node_client, and telegram_control_config."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from unittest.mock import patch

import pytest

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from agy_node_client import load_agy_nodes, resolve_agy_node, stop_node, wake_node  # noqa: E402
from telegram_control_config import coerce_config_value, merge_telegram_control_config  # noqa: E402
from unified_quota import evaluate_quota_alerts, rank_accounts  # noqa: E402


def test_telegram_control_config_defaults_and_env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_TG_TOPIC_CODE", "dev-topic")
    monkeypatch.setenv("AGY_SUITE_TG_IDLE_MINUTES", "35")
    monkeypatch.setenv("AGY_SUITE_TG_IDLE_AUTO_REPLY", "false")
    cfg = merge_telegram_control_config(ctx_settings={"quota_warn_pct": 25})
    assert cfg["enabled"] is True
    assert cfg["topic_code"] == "dev-topic"
    assert cfg["topic_infra"] == "infra"
    assert cfg["quota_warn_pct"] == 25
    assert cfg["idle_auto_reply_minutes"] == 35
    assert cfg["idle_auto_reply_enabled"] is False
    assert cfg["never_auto_approve_destructive"] is True
    assert coerce_config_value("idle_auto_reply_enabled", "yes") is True
    assert coerce_config_value("quota_warn_pct", "18") == 18


def test_agy_node_discovery_and_approval_gate(monkeypatch: pytest.MonkeyPatch) -> None:
    nodes = [
        {"name": "primary", "url": "http://agy-a:7681", "role": "primary", "wake_tool": "wake-a"},
        {"name": "gpu", "url": "http://agy-gpu:7681", "role": "gpu", "require_approval": True},
    ]
    monkeypatch.setenv("AGY_NODES_JSON", json.dumps(nodes))
    with patch("agy_node_client.load_config", return_value={"services": {"agy_nodes": []}}):
        loaded = load_agy_nodes()
        assert len(loaded) == 2
        assert resolve_agy_node("gpu")["require_approval"] is True
        assert wake_node("gpu")["error"] == "approval_required"
        assert stop_node("gpu")["error"] == "approval_required"


def test_rank_accounts_skips_tos_blocked() -> None:
    ranked = rank_accounts([
        {"email": "blocked@example.com", "remaining_pct": 95, "tos_blocked": True},
        {"email": "low@example.com", "remaining_pct": 12, "weekly_remaining_pct": 40},
        {"email": "best@example.com", "remaining_pct": 80, "weekly_remaining_pct": 65, "is_active": False},
    ])
    assert ranked[0]["email"] == "best@example.com"
    assert ranked[-1]["email"] == "blocked@example.com"
    assert ranked[-1]["tos_blocked"] is True


def test_evaluate_quota_alerts_and_auto_relay() -> None:
    tg_cfg = merge_telegram_control_config(include_env=False)
    events, st = evaluate_quota_alerts(
        {"best_available_pct": 12.0, "relay_mode": "off"},
        tg_cfg,
        prev_state={"band": "ok", "auto_relayed": False},
    )
    kinds = {e["kind"] for e in events}
    assert "quota_low" in kinds
    assert "auto_relay" in kinds
    assert st["auto_relayed"] is True

    rec_events, rec_st = evaluate_quota_alerts(
        {"best_available_pct": 65.0, "relay_mode": "omniroute"},
        tg_cfg,
        prev_state=st,
    )
    rec_kinds = {e["kind"] for e in rec_events}
    assert "quota_reset" in rec_kinds
    assert any(e.get("target_mode") == "off" for e in rec_events if e["kind"] == "auto_relay")
    assert rec_st["auto_relayed"] is False
