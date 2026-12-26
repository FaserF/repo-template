"""Contract tests for contracts/device-mesh-v1.schema.json."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "contracts" / "device-mesh-v1.schema.json"


def test_device_mesh_v1_schema_valid_and_private_safe() -> None:
    raw = SCHEMA_PATH.read_text(encoding="utf-8")
    assert "fabiseitz" not in raw.lower()
    assert "100.64." not in raw
    schema = json.loads(raw)
    jsonschema = pytest.importorskip("jsonschema")
    jsonschema.Draft202012Validator.check_schema(schema)
    validator = jsonschema.Draft202012Validator(schema)

    validator.validate(
        {
            "deviceId": "phone-1",
            "name": "Pixel Phone",
            "platform": "android_phone",
            "online": True,
            "isLocal": False,
            "capabilities": ["music_audio", "cinema_video", "virtual_app"],
            "activeActivity": {
                "appId": "music_hub",
                "kind": "music_audio",
                "title": "Track One",
                "playback": {
                    "trackId": "t-1",
                    "title": "Track One",
                    "artist": "Artist",
                    "isPlaying": True,
                    "positionMs": 42000,
                    "durationMs": 180000,
                    "volume": 0.75,
                    "shuffle": True,
                    "repeatMode": "all",
                    "queue": [{"id": "t-1", "title": "Track One", "artist": "Artist", "durationMs": 180000}],
                    "queueIndex": 0,
                },
            },
        }
    )

    validator.validate(
        {
            "requestId": "cmd-1",
            "sourceDeviceId": "pc-1",
            "targetDeviceId": "tv-1",
            "action": "queue_reorder",
            "fromIndex": 2,
            "toIndex": 0,
        }
    )

    validator.validate(
        {
            "handoffId": "hf-1",
            "sourceDeviceId": "phone-1",
            "targetDeviceId": "tv-1",
            "kind": "cinema_video",
            "title": "Movie",
            "itemId": "jf-123",
            "positionMs": 125000,
            "audioStreamIndex": 1,
            "subtitleStreamIndex": 2,
            "autoExecute": True,
            "pauseSourceOnAck": True,
        }
    )

    validator.validate(
        {
            "handoffId": "hf-app",
            "targetDeviceId": "pc-1",
            "kind": "virtual_app",
            "title": "Hermes",
            "virtualAppId": "hermes",
            "virtualAppRoute": "faserf-app://hermes",
            "virtualAppStateJson": '{"threadId":"abc"}',
        }
    )

    validator.validate(
        {
            "handoffId": "hf-1",
            "targetDeviceId": "tv-1",
            "ok": True,
            "message": "Playing on Living TV",
            "transport": "ha_ws",
        }
    )

    validator.validate(
        {
            "id": "clip-1",
            "text": "https://example.com",
            "mimeType": "text/plain",
            "sourceDeviceId": "phone-1",
            "updatedAtEpochMs": 1700000000000,
        }
    )

    validator.validate(
        {
            "fileName": "photo.png",
            "mimeType": "image/png",
            "sizeBytes": 1024,
            "fileUrl": "http://localhost:8765/api/v1/mesh/file/1",
        }
    )

    validator.validate(
        {
            "roomId": "ROOM42",
            "hostDeviceId": "phone-1",
            "kind": "music_audio",
            "itemId": "t-1",
            "title": "Track One",
            "positionMs": 15000,
            "isPlaying": True,
            "participants": ["phone-1", "pc-1"],
            "serverTimestampMs": 1700000005000,
        }
    )
