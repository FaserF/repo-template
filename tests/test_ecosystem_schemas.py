"""Tests for cross-platform ecosystem JSON specs, MQTT helper, and desktop updater."""

from __future__ import annotations

import importlib.util
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def _load_module(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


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


def test_mqtt_discovery_helper() -> None:
    mod = _load_module(
        "mqtt_discovery", ROOT / "templates" / "ha-addon" / "mqtt_discovery.py"
    )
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
    import sys

    sys.path.insert(0, str(ROOT / "packages" / "faserf-update-core" / "src"))
    import faserf_update_core as mod

    assert mod.is_newer("v1.2.0", "1.0.0") is True
    assert mod.is_newer("v1.2.0-beta.1", "1.2.0") is False
    assert mod.is_newer("v1.2.0", "1.2.0-beta.1") is True
    args = mod.silent_install_args(tmp_path / "app-setup.exe", "inno_silent")
    assert "/VERYSILENT" in args
    sample = tmp_path / "bin.dat"
    sample.write_bytes(b"faserf")
    import hashlib

    digest = hashlib.sha256(b"faserf").hexdigest()
    assert mod.verify_sha256(sample, digest) is True
    assert mod.parse_sha256sums(f"{digest} *app-setup.exe\n", "app-setup.exe") == digest
