"""Tests for scripts/generate_app_icons.py (cross-platform icon generator)."""

from __future__ import annotations

import json
from pathlib import Path

from PIL import Image

from scripts.generate_app_icons import ALL_TARGETS, generate_app_icons, main

SAMPLE_SVG = (
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
    '<rect x="4" y="4" width="56" height="56" rx="12" fill="#2563EB"/>'
    '<circle cx="32" cy="32" r="14" fill="#38BDF8"/>'
    "</svg>"
)


def test_generate_all_platform_targets(tmp_path: Path) -> None:
    src = tmp_path / "brand.svg"
    src.write_text(SAMPLE_SVG, encoding="utf-8")
    out_dir = tmp_path / "icons"

    results = generate_app_icons(
        src,
        out_dir,
        app_name="DemoApp",
        app_id="de.faserf.demoapp",
        targets=ALL_TARGETS,
    )
    assert set(results.keys()) == set(ALL_TARGETS)

    # Windows
    assert (out_dir / "windows" / "DemoApp.ico").is_file()
    assert (out_dir / "windows" / "tray.ico").is_file()
    assert (out_dir / "windows" / "msix" / "Square150x150Logo.png").is_file()

    # Android
    with Image.open(out_dir / "android" / "drawable" / "ic_launcher_foreground.png") as fg:
        assert fg.size == (432, 432)
    with Image.open(out_dir / "android" / "mipmap-xxxhdpi" / "ic_launcher.png") as mip:
        assert mip.size == (192, 192)
    with Image.open(out_dir / "android" / "drawable-xhdpi" / "tv_banner.png") as banner:
        assert banner.size == (320, 180)

    # Web / PWA
    assert (out_dir / "web" / "favicon.ico").is_file()
    with Image.open(out_dir / "web" / "apple-touch-icon.png") as apple:
        assert apple.size == (180, 180)
        assert apple.mode == "RGB"
    with Image.open(out_dir / "web" / "icon-maskable-512.png") as maskable:
        assert maskable.size == (512, 512)

    # Linux hicolor
    with Image.open(
        out_dir / "linux" / "hicolor" / "256x256" / "apps" / "de.faserf.demoapp.png"
    ) as lin:
        assert lin.size == (256, 256)

    # macOS .icns container
    icns_file = out_dir / "macos" / "DemoApp.icns"
    assert icns_file.is_file()
    raw = icns_file.read_bytes()
    assert raw[:4] == b"icns"
    assert b"ic08" in raw and b"ic09" in raw


def test_cli_with_app_identity_json(tmp_path: Path) -> None:
    src = tmp_path / "icon.png"
    Image.new("RGBA", (256, 256), (56, 189, 248, 255)).save(src)
    identity = tmp_path / "app-identity.json"
    identity.write_text(
        json.dumps(
            {
                "appName": "Sample Studio",
                "appId": "de.faserf.samplestudio",
                "exeName": "SampleStudio.exe",
                "iconSource": str(src),
                "backgroundColor": "#0B0E14",
            }
        ),
        encoding="utf-8",
    )
    out_dir = tmp_path / "out"
    rc = main(["--identity", str(identity), "--out-dir", str(out_dir), "--targets", "windows,web"])
    assert rc == 0
    assert (out_dir / "windows" / "SampleStudio.ico").is_file()
    assert (out_dir / "web" / "icon-512.png").is_file()
    assert not (out_dir / "macos").exists()
