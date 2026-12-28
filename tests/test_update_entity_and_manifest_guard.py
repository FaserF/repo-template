"""Unit tests for duplicate Update suffix prevention and non-zip HACS manifest checks."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from faserf_ha_templates.self_update_base import _build_update_entity_name
from scripts import release_packaging


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("Tasmota Firmware Update", "Tasmota Firmware Update"),
        ("Tasmota Firmware update", "Tasmota Firmware update"),
        ("HA Sentinel", "HA Sentinel Update"),
        ("  OpenWrt  ", "OpenWrt Update"),
        ("", "Integration Update"),
    ],
)
def test_build_update_entity_name_prevents_double_update(raw: str, expected: str) -> None:
    assert _build_update_entity_name(raw) == expected


def test_cmd_hacs_zip_syncs_and_guards_non_zip_manifest(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.chdir(tmp_path)
    (tmp_path / "hacs.json").write_text(
        json.dumps({"name": "Demo", "zip_release": False}), encoding="utf-8"
    )
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    manifest = comp / "manifest.json"
    manifest.write_text(
        json.dumps({"domain": "demo", "version": "1.0.0-dev0"}), encoding="utf-8"
    )
    monkeypatch.setenv("GITHUB_OUTPUT", str(tmp_path / "out.txt"))
    monkeypatch.setenv("TARGET_VER", "")
    monkeypatch.setenv("IS_PRERELEASE", "false")
    with pytest.raises(ValueError, match="dev version"):
        release_packaging.cmd_hacs_zip()

    monkeypatch.setenv("TARGET_VER", "v1.0.1")
    assert release_packaging.cmd_hacs_zip() == 0
    assert json.loads(manifest.read_text(encoding="utf-8"))["version"] == "1.0.1"
