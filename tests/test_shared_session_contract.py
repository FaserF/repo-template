"""Contract tests for contracts/shared-session-v1.schema.json."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "contracts" / "shared-session-v1.schema.json"


def _sample_permissions() -> dict[str, bool]:
    return {
        "queueView": True,
        "queueAdd": True,
        "queueRemoveOwn": True,
        "queueRemoveAny": False,
        "queueReorder": False,
        "playbackPlayPause": False,
        "playbackSkip": False,
        "playbackSeek": False,
        "volumeControl": False,
    }


def _sample_config() -> dict[str, object]:
    return {
        "appKind": "music_hub",
        "playbackMode": "host_speaker",
        "queueMode": "round_robin",
        "maxParticipants": 16,
        "passwordRequired": True,
        "knockToJoin": True,
        "voteToSkipThreshold": 0.5,
        "guestRateLimitPerMin": 12,
        "idleTtlMinutes": 180,
        "permissions": _sample_permissions(),
    }


def _sample_participant(status: str = "active", is_host: bool = False) -> dict[str, object]:
    return {
        "guestId": "guest-1" if not is_host else "host-1",
        "displayName": "Alex" if not is_host else "Host",
        "status": status,
        "isHost": is_host,
        "permissionOverrides": {"playbackSkip": True} if not is_host else {},
        "joinedAtEpochMs": 1735000000000,
    }


def _sample_queue_item() -> dict[str, object]:
    return {
        "id": "track-42",
        "title": "Evening Groove",
        "artist": "Studio Band",
        "artworkUrl": "https://example.com/art.jpg",
        "streamUrl": "https://example.com/audio.mp3",
        "provider": "music_hub",
        "durationMs": 215000,
        "addedByGuestId": "guest-1",
        "addedByName": "Alex",
    }


def _sample_state() -> dict[str, object]:
    return {
        "sessionId": "sess-100",
        "shareToken": "tok-abc123",
        "title": "Friday Lounge",
        "hostDeviceId": "pc-1",
        "hostName": "Living Room Desktop",
        "active": True,
        "config": _sample_config(),
        "participants": [_sample_participant("active", is_host=True), _sample_participant("pending")],
        "queue": [_sample_queue_item()],
        "queueIndex": 0,
        "isPlaying": True,
        "positionMs": 45000,
        "durationMs": 215000,
        "voteToSkipCount": 1,
        "voteToSkipNeeded": 2,
        "serverTimestampMs": 1735000050000,
        "expiresAtEpochMs": 1735010850000,
    }


def test_shared_session_v1_schema_valid_and_private_safe() -> None:
    raw = SCHEMA_PATH.read_text(encoding="utf-8")
    lower = raw.lower()
    assert "fabiseitz" not in lower
    assert "100.64." not in raw
    assert "/root/" not in raw
    assert "/home/" not in raw

    schema = json.loads(raw)
    jsonschema = pytest.importorskip("jsonschema")
    jsonschema.Draft202012Validator.check_schema(schema)
    validator = jsonschema.Draft202012Validator(schema)

    validator.validate(_sample_config())
    validator.validate(_sample_participant("active", is_host=False))
    validator.validate(_sample_queue_item())
    validator.validate(_sample_state())
    validator.validate(
        {
            "title": "Movie Night",
            "hostDeviceId": "tv-1",
            "hostName": "Living TV",
            "config": {**_sample_config(), "appKind": "cinema", "playbackMode": "synced"},
            "password": "1234",
        }
    )
    validator.validate({"displayName": "Sam", "password": "1234", "deviceId": "web-1"})
    validator.validate(
        {
            "type": "reaction",
            "sessionId": "sess-100",
            "timestampMs": 1735000060000,
            "actorId": "guest-1",
            "emoji": "🔥",
        }
    )


def test_shared_session_v1_schema_rejects_invalid_payloads() -> None:
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    jsonschema = pytest.importorskip("jsonschema")
    validator = jsonschema.Draft202012Validator(schema)

    bad_app = {**_sample_config(), "appKind": "unknown_app"}
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(bad_app)

    bad_max = {**_sample_config(), "maxParticipants": 99}
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(bad_max)

    bad_threshold = {**_sample_config(), "voteToSkipThreshold": 1.5}
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(bad_threshold)

    bad_perm = {
        **_sample_config(),
        "permissions": {**_sample_permissions(), "adminRoot": True},
    }
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(bad_perm)

    bad_status = {**_sample_participant(), "status": "banned"}
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(bad_status)
