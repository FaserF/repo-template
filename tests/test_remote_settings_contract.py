"""Contract tests for contracts/remote-settings-v1.schema.json."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "contracts" / "remote-settings-v1.schema.json"


def test_remote_settings_v1_schema_valid_and_private_safe() -> None:
    raw = SCHEMA_PATH.read_text(encoding="utf-8")
    assert "fabiseitz" not in raw.lower()
    schema = json.loads(raw)
    jsonschema = pytest.importorskip("jsonschema")
    jsonschema.Draft202012Validator.check_schema(schema)
    validator = jsonschema.Draft202012Validator(schema)

    validator.validate(
        {
            "deviceId": "pc-1",
            "name": "Notebook",
            "platform": "windows_desktop",
            "online": True,
            "isLocal": False,
        }
    )
    validator.validate(
        {
            "schemaVersion": 1,
            "deviceId": "tv-1",
            "deviceName": "Living TV",
            "platform": "android_tv",
            "revision": 2,
            "updatedAtEpochMs": 1700000000000,
            "transport": "ha_ws",
            "sections": [
                {
                    "id": "os",
                    "title": "Android TV Settings",
                    "pillar": "os_settings",
                    "groups": [
                        {
                            "id": "audio",
                            "entries": [
                                {"id": "mute", "kind": "toggle", "title": "Mute", "checked": False},
                                {
                                    "id": "reboot",
                                    "kind": "os_action",
                                    "title": "Reboot TV",
                                    "destructive": True,
                                    "requiresConfirmation": True,
                                },
                            ],
                        }
                    ],
                }
            ],
        }
    )
    validator.validate(
        {
            "requestId": "req-1",
            "targetDeviceId": "tv-1",
            "entryId": "mute",
            "kind": "toggle",
            "boolValue": True,
        }
    )
    validator.validate(
        {
            "ok": True,
            "requestId": "req-1",
            "targetDeviceId": "tv-1",
            "entryId": "mute",
            "revision": 3,
        }
    )
    validator.validate(
        {
            "event": "settings_schema_updated",
            "deviceId": "tv-1",
            "revision": 3,
            "updatedAtEpochMs": 1700000001000,
        }
    )
