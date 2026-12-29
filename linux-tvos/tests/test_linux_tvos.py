# SPDX-License-Identifier: MIT
"""Tests for centralized Linux TV OS packaging, hardware detection, os-helper, and dual-boot safety."""
from __future__ import annotations

import importlib.util
import os
import pathlib
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
PACKAGING = ROOT / "packaging"
IMAGE = ROOT / "image"


def _load_os_helper():
    spec = importlib.util.spec_from_file_location("os_helper", PACKAGING / "os-helper.py")
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_os_helper_allow_lists_packages_and_rejects_injection():
    helper = _load_os_helper()
    assert helper._validate_apt_pkg("vlc")
    assert helper._validate_apt_pkg("cevlon-launcher")
    assert not helper._validate_apt_pkg("vlc; rm -rf /")
    assert not helper._validate_apt_pkg("../etc/passwd")
    assert helper._validate_flatpak_id("com.moonlight_stream.Moonlight")
    assert not helper._validate_flatpak_id("foo && id")
    assert helper.dispatch(["arbitrary-shell"]) == 2
    assert helper.dispatch(["apt-install", "bad;cmd"]) == 2
    assert helper.dispatch(["flatpak-install", "bad"]) == 2
    assert helper._find_macos_boot_num("Boot0001* OpenCore\nBoot0002* Debian") == "0001"
    assert helper._find_macos_boot_num("Boot0002* Debian") is None


def test_hw_detect_imac12_2_profile():
    with tempfile.TemporaryDirectory() as tmp:
        t = pathlib.Path(tmp)
        dmi = t / "product_name"
        dmi.write_text("iMac12,2\n", encoding="utf-8")
        run_dir = t / "run"
        env = dict(os.environ, TVOS_RUN_DIR=str(run_dir), TVOS_DMI_FILE=str(dmi), TVOS_DRM_DIR=str(t / "drm"), TVOS_CONF_FILE=str(t / "missing.conf"))
        res = subprocess.run(["bash", str(PACKAGING / "hw-detect.sh")], env=env, capture_output=True, text=True, check=True)
        assert res.returncode == 0
        out = (run_dir / "hw.env").read_text(encoding="utf-8")
        assert "CEVLON_HW_PROFILE=imac12_2" in out
        assert "SKIKO_RENDER_API=OPENGL" in out
        assert "CEVLON_MPV_GPU_API=opengl" in out
        assert "CEVLON_MPV_HWDEC=no" in out


def test_hw_detect_dell_hybrid_hdmi_only_profile():
    with tempfile.TemporaryDirectory() as tmp:
        t = pathlib.Path(tmp)
        dmi = t / "product_name"
        dmi.write_text("Precision 5510\n", encoding="utf-8")
        drm = t / "drm"
        (drm / "card0" / "device").mkdir(parents=True)
        (drm / "card1" / "device").mkdir(parents=True)
        (drm / "card0" / "device" / "uevent").write_text("DRIVER=i915\n", encoding="utf-8")
        (drm / "card1" / "device" / "uevent").write_text("DRIVER=nvidia\n", encoding="utf-8")
        (drm / "card0-eDP-1").mkdir()
        (drm / "card0-HDMI-A-1").mkdir()
        run_dir = t / "run"
        env = dict(os.environ, TVOS_RUN_DIR=str(run_dir), TVOS_DMI_FILE=str(dmi), TVOS_DRM_DIR=str(drm), TVOS_CONF_FILE=str(t / "missing.conf"))
        subprocess.run(["bash", str(PACKAGING / "hw-detect.sh")], env=env, check=True)
        out = (run_dir / "hw.env").read_text(encoding="utf-8")
        assert "CEVLON_HW_PROFILE=intel_nvidia_hdmi" in out
        assert "WLR_DRM_DEVICES=/dev/dri/card0" in out
        assert "CEVLON_HDMI_ONLY=1" in out


def test_macos_dualboot_helper_dry_run_safety():
    res = subprocess.run(
        ["bash", str(IMAGE / "macos-opencore-dualboot.sh"), "--dry-run"],
        capture_output=True,
        text=True,
        check=True,
    )
    assert "NEVER erased" in res.stdout
    assert "NEVER overwritten" in res.stdout


def test_shell_scripts_have_valid_syntax():
    for script in [
        PACKAGING / "cevlon-log.sh",
        PACKAGING / "hw-detect.sh",
        PACKAGING / "tv-session.sh",
        PACKAGING / "hdmi-watch.sh",
        PACKAGING / "build-debs.sh",
        PACKAGING / "install-linux.sh",
        IMAGE / "build-tvos-image.sh",
        IMAGE / "macos-opencore-dualboot.sh",
        IMAGE / "generate-apt-repo.sh",
    ]:
        subprocess.run(["bash", "-n", str(script)], check=True)


def test_cevlon_log_helper_format_and_seat_fallback():
    with tempfile.TemporaryDirectory() as tmp:
        log_file = pathlib.Path(tmp) / "cevlon.log"
        env = dict(
            os.environ,
            CEVLON_LOG_COMPONENT="test",
            CEVLON_LOG_LEVEL="info",
            CEVLON_LOG_FILE=str(log_file),
            LIBSEAT_BACKEND="",
        )
        res = subprocess.run(
            [
                "bash",
                "-c",
                f'source "{PACKAGING / "cevlon-log.sh"}" && cevlon_log_debug hidden && cevlon_log_info hello && cevlon_log_warn heads_up && cevlon_select_seat_backend',
            ],
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        assert "hidden" not in res.stdout
        assert "[test][INFO] hello" in res.stdout
        assert "[test][WARNING] heads_up" in res.stderr
        assert "hello" in log_file.read_text(encoding="utf-8")
        assert any(res.stdout.endswith(b) for b in ("seatd", "logind", "builtin", "noop"))


def test_hdmi_watch_handles_systemctl_exit_3_cleanly():
    with tempfile.TemporaryDirectory() as tmp:
        fake_bin = pathlib.Path(tmp) / "bin"
        fake_bin.mkdir()
        fake_systemctl = fake_bin / "systemctl"
        fake_systemctl.write_text("#!/usr/bin/env bash\nexit 3\n", encoding="utf-8")
        fake_systemctl.chmod(0o755)
        env = dict(
            os.environ,
            PATH=f"{fake_bin}:{os.environ.get('PATH', '')}",
            CEVLON_HDMI_ONCE="1",
            CEVLON_IMAGE_MODE="0",
        )
        res = subprocess.run(
            ["bash", str(PACKAGING / "hdmi-watch.sh")],
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        assert res.returncode == 0, f"Unexpected exit {res.returncode}: {res.stderr}"


def test_tv_session_forwards_cast_only_flag():
    content = (PACKAGING / "tv-session.sh").read_text(encoding="utf-8")
    assert 'CEVLON_CAST_ONLY:-0' in content
    assert '--cast-only' in content
    build_debs = (PACKAGING / "build-debs.sh").read_text(encoding="utf-8")
    assert 'CEVLON_CAST_ONLY=0' in build_debs
    assert 'uxplay' in build_debs
