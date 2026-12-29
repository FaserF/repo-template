"""Tests for centralized Cevlon Switch uLaunch, sysmodules, design tokens & C++17 core."""

import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

REPO_TEMPLATE = Path(__file__).resolve().parents[2]
SWITCH_ULAUNCH = REPO_TEMPLATE / "switch-ulaunch"
UPSTREAM_JSON = SWITCH_ULAUNCH / "upstream.json"
THEME_DIR = SWITCH_ULAUNCH / "theme" / "cevlon-tv"
SCRIPTS_DIR = SWITCH_ULAUNCH / "scripts"
TOKENS_JSON = SWITCH_ULAUNCH / "tokens" / "tv-tonal-glass.json"
COMMON_DIR = SWITCH_ULAUNCH / "common"


def test_upstream_json():
    """Verify upstream.json pins uLaunch v1.2.7, libtesla, hacBrewPack, and nx-hbloader."""
    data = json.loads(UPSTREAM_JSON.read_text(encoding="utf-8"))
    assert data["branch"] == "unew"
    assert data["license"] == "GPL-2.0"
    assert "commit_sha" in data and len(data["commit_sha"]) == 40
    assert data["release_tag"] == "1.2.7"
    assert data["release_asset_url"].endswith("/1.2.7/uLaunch.zip")
    assert data["libtesla_repo"] == "ppkantorski/libtesla"
    assert len(data["libtesla_sha"]) == 40
    assert data["hacbrewpack_repo"] == "rlaphoenix/hacBrewPack"
    assert len(data["hacbrewpack_sha"]) == 40
    assert data["hbloader_repo"] == "switchbrew/nx-hbloader"
    assert len(data["hbloader_sha"]) == 40


def test_app_icon_valid_jpeg():
    """Verify switch-ulaunch/app/icon.jpg exists and is a 256x256 JPEG."""
    icon = SWITCH_ULAUNCH / "app" / "icon.jpg"
    assert icon.is_file()
    raw = icon.read_bytes()
    assert raw.startswith(b"\xff\xd8\xff"), "icon.jpg must start with JPEG SOI marker"
    assert raw.endswith(b"\xff\xd9"), "icon.jpg must end with JPEG EOI marker"
    # Verify non-progressive SOF0 marker (0xFF 0xC0) and 256x256 dimensions
    idx = raw.find(b"\xff\xc0")
    assert idx != -1, "icon.jpg must be a baseline (SOF0) JPEG for Horizon OS"
    height = int.from_bytes(raw[idx + 5 : idx + 7], "big")
    width = int.from_bytes(raw[idx + 7 : idx + 9], "big")
    assert (width, height) == (256, 256), f"Expected 256x256, got {width}x{height}"


def test_theme_manifest_and_ui_tonal_glass():
    """Verify generated uLaunch v3 theme matches TV_TONAL_GLASS tokens."""
    manifest = json.loads((THEME_DIR / "Manifest.json").read_text(encoding="utf-8"))
    assert manifest["format_version"] == 3
    assert "name" in manifest

    ui = json.loads((THEME_DIR / "ui" / "UI.json").read_text(encoding="utf-8"))
    assert ui["palette"]["background"] == "#0A0E17"
    assert ui["palette"]["surface"] == "#141B27"
    assert "layout" in ui and len(ui["layout"]["items"]) == 4


def test_sync_design_tokens_generates_header(tmp_path: Path):
    """Verify sync_design_tokens.py emits valid C++17 header and UI.json."""
    out_hdr = tmp_path / "cevlon_theme_tokens.hpp"
    out_theme = tmp_path / "theme"
    res = subprocess.run(
        [
            sys.executable,
            str(SCRIPTS_DIR / "sync_design_tokens.py"),
            "--tokens",
            str(TOKENS_JSON),
            "--out-header",
            str(out_hdr),
            "--out-theme-dir",
            str(out_theme),
            "--version",
            "2.0.0",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res.returncode == 0, res.stderr
    hdr = out_hdr.read_text(encoding="utf-8")
    assert "kBackground{10, 14, 23, 255}" in hdr
    assert "kDesignWidth = 1280" in hdr
    manifest = json.loads((out_theme / "Manifest.json").read_text(encoding="utf-8"))
    assert manifest["release"] == "2.0.0"


def test_scripts_syntax_and_dry_run():
    """Verify shell scripts pass bash -n and --dry-run."""
    scripts = [
        SCRIPTS_DIR / "apply_overlay.sh",
        SWITCH_ULAUNCH / "overlay" / "standalone" / "scripts" / "build_nsp.sh",
    ]
    for script in scripts:
        res = subprocess.run(["bash", "-n", str(script)], capture_output=True, text=True)
        assert res.returncode == 0, f"bash -n failed for {script}: {res.stderr}"
        dry = subprocess.run(["bash", str(script), "--dry-run"], capture_output=True, text=True)
        assert dry.returncode == 0, f"{script} --dry-run failed: {dry.stderr}"


def test_switch_component_manifests():
    """Verify Atmosphere sysmodule JSON manifests use distinct Cevlon Title IDs."""
    mqtt_meta = json.loads((SWITCH_ULAUNCH / "sysmodule" / "cevlon-mqtt.json").read_text(encoding="utf-8"))
    audio_meta = json.loads((SWITCH_ULAUNCH / "audio-sysmodule" / "cevlon-audio.json").read_text(encoding="utf-8"))
    assert mqtt_meta["title_id"] == "0x00FF000043455601"
    assert audio_meta["title_id"] == "0x00FF000043455602"
    assert mqtt_meta["title_id"] != audio_meta["title_id"]


def test_host_cpp17_core(tmp_path: Path):
    """Compile and run host C++17 tests for MQTT wire codec, config & uLaunch ctl."""
    compiler = shutil.which("g++") or shutil.which("clang++")
    if compiler is None:
        pytest.skip("No host C++ compiler (g++/clang++) available in this environment")
    bin_path = tmp_path / "host_cpp_tests"
    compile_res = subprocess.run(
        [
            compiler,
            "-std=c++17",
            "-Wall",
            "-Wextra",
            "-DCEVLON_HUB_PARSER_ONLY",
            "-I",
            str(COMMON_DIR / "include"),
            str(SWITCH_ULAUNCH / "tests" / "host_cpp_tests.cpp"),
            str(COMMON_DIR / "src" / "cevlon_config.cpp"),
            str(COMMON_DIR / "src" / "cevlon_hub_client.cpp"),
            str(COMMON_DIR / "src" / "cevlon_mqtt_proto.cpp"),
            str(COMMON_DIR / "src" / "cevlon_ulaunch_ctl.cpp"),
            "-o",
            str(bin_path),
        ],
        capture_output=True,
        text=True,
    )
    assert compile_res.returncode == 0, compile_res.stderr
    run_res = subprocess.run([str(bin_path)], capture_output=True, text=True)
    assert run_res.returncode == 0, run_res.stderr
    assert "ALL HOST C++17 TESTS PASSED" in run_res.stdout


def test_attribution_notices():
    """Verify XorTroll/uLaunch GPL-2.0 credit in THIRD_PARTY_NOTICES.md or upstream.json."""
    candidates = []
    if os.environ.get("TARGET_REPO"):
        candidates.append(Path(os.environ["TARGET_REPO"]) / "THIRD_PARTY_NOTICES.md")
    candidates.append(REPO_TEMPLATE.parent / "target" / "THIRD_PARTY_NOTICES.md")
    notices_path = next((p for p in candidates if p.is_file()), None)
    if notices_path is not None:
        content = notices_path.read_text(encoding="utf-8")
        assert "XorTroll/uLaunch" in content and "GPL-2.0" in content
        assert "libtesla" in content
    else:
        data = json.loads(UPSTREAM_JSON.read_text(encoding="utf-8"))
        assert data.get("attribution") == "XorTroll/uLaunch"
        assert data.get("license") == "GPL-2.0"
