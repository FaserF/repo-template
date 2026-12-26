"""Unit tests for faserf_ctl.launcher_config helpers."""

from __future__ import annotations

import json
from pathlib import Path

from faserf_ctl.launcher_config import (
    _parse_broadcast_data,
    find_raw_secrets,
    hydrate_env_placeholders,
    validate_config_file,
)


def test_validate_detects_raw_secrets_and_allows_placeholders(tmp_path: Path) -> None:
    doc = {
        "meta": {"format": "faserf.launcher.config", "schemaVersion": 2, "platform": "android_phone", "deviceId": "px"},
        "sections": {"common": {"ecosystem": {"haUrl": "https://ha.example.com", "haToken": "${HASS_TOKEN}"}}},
    }
    p = tmp_path / "ok.json"
    p.write_text(json.dumps(doc), encoding="utf-8")
    assert validate_config_file(p)["ok"] is True

    doc["sections"]["common"]["ecosystem"]["haToken"] = "raw-secret-token"
    p_bad = tmp_path / "bad.json"
    p_bad.write_text(json.dumps(doc), encoding="utf-8")
    assert validate_config_file(p_bad)["ok"] is False
    assert validate_config_file(p_bad, allow_secrets=True)["ok"] is True
    assert find_raw_secrets(doc["sections"]) == ["common.ecosystem.haToken"]


def test_hydrate_env_placeholders_and_parse_broadcast() -> None:
    hydrated, missing = hydrate_env_placeholders('{"a":"${KNOWN}","b":"${UNKNOWN}"}', {"KNOWN": "val"})
    assert hydrated == '{"a":"val","b":"${UNKNOWN}"}'
    assert missing == ["UNKNOWN"]
    parsed = _parse_broadcast_data('Broadcasting: Intent {}\nBroadcast completed: result=0, data="{\\"ok\\":true,\\"n\\":1}"')
    assert parsed == {"ok": True, "n": 1}
