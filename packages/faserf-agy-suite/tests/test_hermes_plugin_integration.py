"""Integration tests for Hermes plugin registration, callbacks, live config, and FastAPI webhook HMAC."""

from __future__ import annotations

import hashlib
import hmac
import json
import sys
from pathlib import Path
from typing import Any
from unittest.mock import patch

import pytest

PKG_ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = PKG_ROOT / "scripts"
DASH_DIR = PKG_ROOT / "hermes_dashboard"
for p in (PKG_ROOT, SCRIPTS_DIR, DASH_DIR):
    if str(p) not in sys.path:
        sys.path.insert(0, str(p))

pytest.importorskip("fastapi")

import hermes_callbacks  # noqa: E402
import hermes_commands  # noqa: E402
import hermes_plugin_entry  # noqa: E402
import plugin_api  # noqa: E402
from fastapi import FastAPI  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402
from unified_approvals import ApprovalLedger  # noqa: E402


class _FakeCtx:
    def __init__(self) -> None:
        self.tools: list[str] = []
        self.commands: dict[str, dict[str, Any]] = {}
        self.tg_handlers: list[Any] = []
        self.platform_handlers: list[tuple[str, Any]] = []
        self.prompt_sections: list[str] = []
        self.approval_transports: list[str] = []
        self.delegation_providers: list[Any] = []
        self.tasks: list[str] = []
        self.unload_cbs: list[Any] = []
        self.cfg: dict[str, Any] = {}

    def get_config(self, key: str, default: Any = None) -> Any:
        return self.cfg.get(key, default)

    def set_config(self, key: str, value: Any) -> None:
        self.cfg[key] = value

    def register_tool(self, name: str, **kwargs: Any) -> None:
        self.tools.append(name)

    def register_command(self, name: str, handler: Any, **kwargs: Any) -> None:
        self.commands[name] = {"handler": handler, **kwargs}

    def register_telegram_handler(self, factory: Any) -> None:
        self.tg_handlers.append(factory)

    def register_platform_handler(self, platform: str, factory: Any) -> None:
        self.platform_handlers.append((platform, factory))

    def register_system_prompt_section(self, section_id: str, content: Any, **kwargs: Any) -> None:
        self.prompt_sections.append(section_id)

    def register_approval_transport(self, name: str, present_fn: Any) -> None:
        self.approval_transports.append(name)

    def register_delegation_provider(self, provider: Any) -> None:
        self.delegation_providers.append(provider)

    def spawn_task(self, coro: Any, *, name: str | None = None) -> Any:
        coro.close()
        self.tasks.append(name or "")
        return type("_T", (), {"cancel": lambda _s: None})()

    def on_unload(self, cb: Any) -> None:
        self.unload_cbs.append(cb)


def test_plugin_registers_expected_surface(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    ctx = _FakeCtx()
    result = hermes_plugin_entry.register_plugin(ctx)
    assert result["enabled"] is True
    assert len(ctx.tools) == 18
    for cmd in ("agy", "paseo", "quota", "fleet", "agy_status", "agy_quota"):
        assert cmd in ctx.commands
        assert ctx.commands[cmd]["busy_policy"] == "dispatch"
    assert len(ctx.tg_handlers) == 1
    assert any(p == "aegisbot" for p, _ in ctx.platform_handlers)
    assert "faserf_agy_suite_live" in ctx.prompt_sections
    assert "agy_paseo_telegram" in ctx.approval_transports
    assert len(ctx.delegation_providers) == 1
    assert result["watchers"] == 4
    # Calling handler factory with (native, adapter) matches Hermes wire_platform_handlers.
    added: list[Any] = []

    class _FakeApp:
        def add_handler(self, handler: Any, group: int = 0) -> None:
            added.append((handler, group))

    ctx.tg_handlers[0](_FakeApp(), object())
    for cb in ctx.unload_cbs:
        cb()


def test_callback_owner_auth_and_live_config(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("AEGISBOT_ALLOWED_USERS", "42")
    ledger = ApprovalLedger(tmp_path / "approvals.sqlite")
    try:
        rec, _ = ledger.create_or_dedup(source="agy_permission", dedup_key="cb-1", prompt="Run ls?")
        denied = hermes_callbacks.process_callback_data(f"appr:allow:{rec['approval_id']}", user_id="999", ledger=ledger)
        assert denied["ok"] is False and denied["alert"] is True

        with patch("hermes_callbacks.dispatch_approval_resolution", return_value={"ok": True}):
            ok = hermes_callbacks.process_callback_data(f"appr:allow:{rec['approval_id']}", user_id="42", ledger=ledger)
        assert ok["ok"] is True
        assert ledger.get(rec["approval_id"])["status"] == "resolved"

        msg = hermes_commands.handle_agy_command("config quota_warn_pct 33")
        assert "33" in msg
    finally:
        ledger.close()


def test_dashboard_api_hmac_and_dedup(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("AGY_WEBHOOK_SECRET", "top-secret-test")
    plugin_api._LEDGER = ApprovalLedger(tmp_path / "api_approvals.sqlite")
    plugin_api._SEEN_EVENT_IDS.clear()
    app = FastAPI()
    app.include_router(plugin_api.router, prefix="/api/plugins/faserf-agy-suite")
    client = TestClient(app)

    r_health = client.get("/api/plugins/faserf-agy-suite/health")
    assert r_health.status_code == 200 and r_health.json()["ok"] is True

    body = json.dumps({"event_id": "evt-1", "event": "permission_request", "node": "primary", "prompt": "Allow tool?"}).encode("utf-8")
    r_bad = client.post("/api/plugins/faserf-agy-suite/webhooks/agy", content=body, headers={"Content-Type": "application/json", "X-Agy-Signature": "sha256=bad"})
    assert r_bad.status_code == 401

    sig = "sha256=" + hmac.new(b"top-secret-test", body, hashlib.sha256).hexdigest()
    with patch("plugin_api.asend_card", return_value={"ok": True}):
        r_ok = client.post("/api/plugins/faserf-agy-suite/webhooks/agy", content=body, headers={"Content-Type": "application/json", "X-Agy-Signature": sig})
        r_dup = client.post("/api/plugins/faserf-agy-suite/webhooks/agy", content=body, headers={"Content-Type": "application/json", "X-Agy-Signature": sig})
    assert r_ok.status_code == 200 and r_ok.json()["created"] is True
    assert r_dup.status_code == 200 and r_dup.json()["dedup"] is True
    plugin_api._LEDGER.close()
    plugin_api._LEDGER = None


def test_account_switched_webhook_gates_non_urgent(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("AGY_WEBHOOK_SECRET", "top-secret-test")
    plugin_api._LEDGER = ApprovalLedger(tmp_path / "sw_approvals.sqlite")
    plugin_api._SEEN_EVENT_IDS.clear()
    app = FastAPI()
    app.include_router(plugin_api.router, prefix="/api/plugins/faserf-agy-suite")
    client = TestClient(app)

    def _post(payload: dict[str, Any]) -> Any:
        raw = json.dumps(payload).encode("utf-8")
        sig = "sha256=" + hmac.new(b"top-secret-test", raw, hashlib.sha256).hexdigest()
        return client.post(
            "/api/plugins/faserf-agy-suite/webhooks/agy",
            content=raw,
            headers={"Content-Type": "application/json", "X-Agy-Signature": sig},
        )

    try:
        with patch("plugin_api.asend_card", return_value={"ok": True}) as mock_send:
            r_norm = _post(
                {
                    "event_id": "sw-normal-1",
                    "event": "account_switched",
                    "node": "oracle",
                    "from_email": "a@example.com",
                    "to_email": "b@example.com",
                    "reason": "boot_account_changed",
                    "healthy_accounts": 5,
                }
            )
            assert r_norm.status_code == 200
            assert r_norm.json()["suppressed"] == "non_urgent"
            mock_send.assert_not_called()

            r_last = _post(
                {
                    "event_id": "sw-last-1",
                    "event": "account_switched",
                    "node": "oracle",
                    "from_email": "a@example.com",
                    "to_email": "b@example.com",
                    "reason": "quota_exhausted",
                    "is_last_account": True,
                }
            )
            assert r_last.status_code == 200
            assert "suppressed" not in r_last.json()
            mock_send.assert_called_once()
            title, msg = mock_send.call_args.args[:2]
            assert "Last Account" in title and "oracle" in title
            assert "a@example.com → b@example.com (quota_exhausted)" == msg
    finally:
        plugin_api._LEDGER.close()
        plugin_api._LEDGER = None
