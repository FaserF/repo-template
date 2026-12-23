"""Tests for Wave 3 shared SDK hooks (health_routes, backup_hooks, telemetry_hooks, repairs_base)."""

from __future__ import annotations

import asyncio
import sys
import time
from pathlib import Path
from unittest.mock import MagicMock, patch

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "packages" / "faserf-addon-sdk" / "src"))
sys.path.insert(0, str(ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_addon_sdk import (  # noqa: E402
    JsonlTelemetryEmitter,
    build_health_payload,
    export_state,
    read_backup_file,
    restore_state,
    write_backup_file,
)
from faserf_ha_templates.repairs_base import (  # noqa: E402
    async_clear_reauth_issue,
    async_create_reauth_issue,
)


def test_build_health_payload_ok_and_degraded() -> None:
    t0 = time.monotonic() - 2.0
    payload, status = asyncio.run(
        build_health_payload(
            service="demo",
            version="1.2.3",
            started_at=t0,
            checks={"db": lambda: True},
            capabilities=["media_hub"],
        )
    )
    assert status == 200
    assert payload["status"] == "ok"
    assert payload["service"] == "demo"
    assert payload["version"] == "1.2.3"
    assert payload["dependencies"]["db"]["ok"] is True
    assert payload["capabilities"] == ["media_hub"]

    def _boom() -> bool:
        raise RuntimeError("down")

    degraded, status_deg = asyncio.run(
        build_health_payload(
            service="demo",
            version="1.2.3",
            started_at=t0,
            checks={"db": _boom},
        )
    )
    assert status_deg == 503
    assert degraded["status"] == "degraded"
    assert degraded["dependencies"]["db"]["ok"] is False


def test_backup_export_restore_and_checksum_validation(tmp_path: Path) -> None:
    env = export_state(
        "demo-svc", {"items": [1, 2], "ok": True}, schema_version="1.0.0"
    )
    path = write_backup_file(tmp_path / "backup.json", env)
    loaded = read_backup_file(path)
    restored = restore_state(loaded, expected_service="demo-svc")
    assert restored == {"items": [1, 2], "ok": True}

    migrated = restore_state(
        loaded,
        expected_service="demo-svc",
        target_schema_version="2.0.0",
        migrator=lambda st, _v: {**st, "migrated": True},
    )
    assert migrated["migrated"] is True

    tampered = dict(loaded)
    tampered["state"] = {"items": [999]}
    with pytest.raises(ValueError, match="checksum"):
        restore_state(tampered, expected_service="demo-svc")


def test_telemetry_emitter_redacts_secrets_and_writes_jsonl(tmp_path: Path) -> None:
    out = tmp_path / "telemetry.jsonl"
    emitter = JsonlTelemetryEmitter(
        "demo", version="1.0.0", output_path=out, min_level="warning"
    )
    assert emitter.emit("info", "app", "ignored") is None
    rec = emitter.emit("error", "auth", "Bearer supersecrettoken12345 failed")
    assert rec is not None
    assert "supersecrettoken12345" not in rec["message"]
    assert out.is_file()
    assert len(emitter.recent()) == 1


def test_reauth_issue_create_and_clear() -> None:
    hass = MagicMock()
    hass.loop = None
    mock_ir = MagicMock()
    mock_ir.IssueSeverity.WARNING = "warning"
    with (
        patch.dict(
            "sys.modules", {"homeassistant.helpers": MagicMock(issue_registry=mock_ir)}
        ),
        patch.dict("sys.modules", {"homeassistant.helpers.issue_registry": mock_ir}),
    ):
        async_create_reauth_issue(
            hass, "finance_hub", "entry-1", status_code=401, reason="expired"
        )
        async_clear_reauth_issue(hass, "finance_hub", "entry-1")
    mock_ir.async_create_issue.assert_called_once()
    assert mock_ir.async_delete_issue.call_count == 2
