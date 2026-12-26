"""Tests for cross-platform ecosystem JSON specs, notification validation, MQTT helper, and updater."""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
for _pkg in ("faserf-update-core", "faserf-addon-sdk", "faserf-ai-core"):
    _src = str(ROOT / "packages" / _pkg / "src")
    if _src not in sys.path:
        sys.path.insert(0, _src)


def test_ecosystem_schemas_valid_json() -> None:
    expected = [
        "ha-auth-spec.json",
        "mqtt-discovery-spec.json",
        "mutual-discovery-spec.json",
        "update-manifest-spec.json",
    ]
    for fname in expected:
        raw = json.loads(
            (ROOT / "shared" / "ecosystem" / fname).read_text(encoding="utf-8")
        )
        assert raw["version"] in ("1.0.0", "2.0.0")
        assert "fabiseitz" not in json.dumps(raw).lower()


def test_notification_schemas_and_envelope_validation() -> None:
    notif_dir = ROOT / "shared" / "notifications"
    env_schema = json.loads(
        (notif_dir / "notification-envelope.schema.json").read_text(encoding="utf-8")
    )
    pres_schema = json.loads(
        (notif_dir / "presence-attention.schema.json").read_text(encoding="utf-8")
    )
    assert env_schema["version"] in ("1.0.0", "2.0.0")
    assert pres_schema["version"] == "1.0.0"

    from faserf_ai_core.notify.envelope import (
        ChecklistItemSpec,
        NotificationEnvelope,
        NotifyActionSpec,
        validate_envelope_dict,
    )
    from faserf_ai_core.telegram.bot_api9 import CopyButtonSpec

    env = NotificationEnvelope(
        id="n-1",
        topic="infra",
        triage_tier="urgent",
        message="Gateway offline",
        checklist_items=(ChecklistItemSpec(id="c1", text="Check logs"),),
        actions=(NotifyActionSpec(id="a1", label="Retry"),),
        copy_buttons=(CopyButtonSpec(label="Cmd", copy_text="docker ps"),),
        target_surfaces=("telegram", "launcher_hud"),
    )
    payload = env.to_dict()
    assert env.validate() == []
    assert validate_envelope_dict(payload) == []

    jsonschema = pytest.importorskip("jsonschema")
    jsonschema.validate(instance=payload, schema=env_schema)

    bad = dict(payload, unexpected_key="x", occurrence_count=0, topic="invalid")
    errs = validate_envelope_dict(bad)
    assert any("unexpected_key" in e for e in errs)
    assert any("occurrence_count" in e for e in errs)
    assert any("topic" in e for e in errs)


def test_mqtt_discovery_helper() -> None:
    from faserf_addon_sdk import mqtt_discovery as mod

    ann = mod.MutualServiceAnnouncement(
        service="media_hub",
        instance_id="hub-1",
        version="1.4.0",
        base_url="http://example.local:8198/",
        capabilities=["media_hub", "jellyfin", "iptv", "seerr", "backups"],
    )
    assert ann.topic() == "faserf/discovery/media_hub/hub-1"
    payload = ann.to_payload()
    assert payload["base_url"] == "http://example.local:8198"
    assert "password" not in payload
    assert (
        mod.build_ha_discovery_topic("update", "tv_launcher")
        == "homeassistant/update/tv_launcher/config"
    )


def test_desktop_updater_helpers(tmp_path: Path) -> None:
    import faserf_update_core as mod

    assert mod.is_newer("v1.2.0", "1.0.0") is True
    assert mod.is_newer("v1.2.0-beta.1", "1.2.0") is False
    assert mod.is_newer("v1.2.0", "1.2.0-beta.1") is True
    args = mod.silent_install_args(tmp_path / "app-setup.exe", "inno_silent")
    assert "/VERYSILENT" in args
    sample = tmp_path / "bin.dat"
    sample.write_bytes(b"faserf")
    digest = hashlib.sha256(b"faserf").hexdigest()
    assert mod.verify_sha256(sample, digest) is True
    assert mod.parse_sha256sums(f"{digest} *app-setup.exe\n", "app-setup.exe") == digest
