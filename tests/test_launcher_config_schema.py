"""Contract tests for contracts/launcher-config-v2.schema.json."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "contracts" / "launcher-config-v2.schema.json"


def test_launcher_config_v2_schema_valid_and_private_safe() -> None:
    raw = SCHEMA_PATH.read_text(encoding="utf-8")
    assert "fabiseitz" not in raw.lower()
    schema = json.loads(raw)
    jsonschema = pytest.importorskip("jsonschema")
    jsonschema.Draft202012Validator.check_schema(schema)
    validator = jsonschema.Draft202012Validator(schema)

    validator.validate(
        {
            "meta": {
                "format": "faserf.launcher.config",
                "schemaVersion": 2,
                "exportedAtEpochMs": 1700000000000,
                "appVersion": "1.0.0",
                "deviceId": "pixel-example",
                "deviceName": "Example Phone",
                "platform": "android_phone",
                "contentSha256": "a" * 64,
                "redactedSecrets": True,
                "includedSections": ["layout", "settings", "services", "plugins", "wallpaper"],
            },
            "sections": {
                "common": {"locale": "de", "ecosystem": {"haUrl": "https://ha.example.com"}},
                "phone": {
                    "workspace": {
                        "version": 5,
                        "pageCount": 3,
                        "defaultPage": 0,
                        "gridCols": 5,
                        "gridRows": 5,
                        "items": [
                            {"id": "sw1", "type": "smart_widget", "swid": "AT_A_GLANCE", "page": 0, "x": 0, "y": 0, "sx": 5, "sy": 1},
                            {"id": "w1", "type": "widget", "provider": "com.example/.ClockWidget", "page": 2, "x": 0, "y": 0, "sx": 4, "sy": 1},
                            {"id": "f1", "type": "folder", "title": "Dev", "pkgs": ["com.example.dev"], "page": 2, "x": 0, "y": 4},
                        ],
                        "dock": [{"type": "app", "pkg": "com.example.phone"}],
                    },
                    "phonePrefs": {"gridColumns": 5, "themedIcons": True},
                },
                "plugins": {"enabledIds": ["example-plugin"]},
            },
            "assets": [],
            "notices": [],
        }
    )
