"""Unit tests for faserf_ha_templates.issue_reporter_base."""

from __future__ import annotations

import sys
import types
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from faserf_ha_templates.issue_reporter_base import (
    DEFAULT_GITHUB_OAUTH_CLIENT_ID,
    _fetch_open_issues_sync,
    register_issue_reporter_endpoints,
)


def test_register_issue_reporter_endpoints_idempotent(monkeypatch) -> None:
    registered: list[str] = []

    class _FakeView:
        url = ""

        def json(self, data):
            return data

    ha_http = types.SimpleNamespace(HomeAssistantView=_FakeView)
    ha_mod = types.ModuleType("homeassistant")
    ha_comp = types.ModuleType("homeassistant.components")
    ha_http_mod = types.ModuleType("homeassistant.components.http")
    ha_http_mod.HomeAssistantView = _FakeView  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "homeassistant", ha_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.components", ha_comp)
    monkeypatch.setitem(sys.modules, "homeassistant.components.http", ha_http_mod)

    class _FakeHass:
        def __init__(self) -> None:
            self.data: dict[str, object] = {}
            self.http = types.SimpleNamespace(
                register_view=lambda v: registered.append(v.url)
            )

    _ = ha_http
    hass = _FakeHass()
    register_issue_reporter_endpoints(hass, "cevlon", "FaserF/ha-cevlon", app_version="0.1.3")
    register_issue_reporter_endpoints(hass, "cevlon", "FaserF/ha-cevlon", app_version="0.1.3")
    assert len(registered) == 6
    assert "/api/cevlon/issue-reporter/open-issues" in registered
    assert "/api/cevlon/issue-reporter/auth/device/start" in registered
    assert DEFAULT_GITHUB_OAUTH_CLIENT_ID.startswith("Ov23")


def test_fetch_open_issues_rejects_invalid_repo() -> None:
    res = _fetch_open_issues_sync("not-a-repo", "", 10, {})
    assert res["ok"] is False
    assert res["issues"] == []
