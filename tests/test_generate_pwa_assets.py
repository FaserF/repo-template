"""Unit tests for scripts/generate_pwa_assets.py."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parents[1]
if str(REPO_ROOT / "scripts") not in sys.path:
    sys.path.insert(0, str(REPO_ROOT / "scripts"))

import generate_pwa_assets as gpa  # noqa: E402


def _rgba(im: Image.Image, x: int, y: int) -> tuple[int, int, int, int]:
    px = im.getpixel((x, y))
    assert isinstance(px, tuple) and len(px) == 4
    return (px[0], px[1], px[2], px[3])


def _make_png(
    path: Path, size: tuple[int, int], color: tuple[int, int, int, int]
) -> Path:
    img = Image.new("RGBA", size, color)
    img.save(path, format="PNG")
    return path


def test_generates_all_assets_and_manifest_snippet(tmp_path: Path) -> None:
    src = _make_png(tmp_path / "logo.png", (512, 512), (20, 120, 240, 255))
    svg = tmp_path / "logo.svg"
    svg.write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"></svg>', "utf-8"
    )
    out = tmp_path / "public"

    created = gpa.generate_pwa_assets(
        src,
        out,
        name="Demo App",
        short_name="Demo",
        theme_color="#112233",
        background_color="#000000",
        description="Test PWA",
        source_svg=svg,
        base="./",
        lang="de",
    )

    expected = {
        "favicon.svg",
        "favicon-16x16.png",
        "favicon-32x32.png",
        "favicon.ico",
        "apple-touch-icon.png",
        "icon-192.png",
        "icon-512.png",
        "icon-maskable-192.png",
        "icon-maskable-512.png",
        "icon-monochrome.png",
        "manifest.webmanifest",
    }
    assert set(created) == expected

    with Image.open(out / "favicon-16x16.png") as im:
        assert im.size == (16, 16)
    with Image.open(out / "favicon-32x32.png") as im:
        assert im.size == (32, 32)
    with Image.open(out / "icon-192.png") as im:
        assert im.size == (192, 192)
    with Image.open(out / "icon-512.png") as im:
        assert im.size == (512, 512)
    with Image.open(out / "apple-touch-icon.png") as im:
        assert im.size == (180, 180)
        assert im.mode == "RGB"

    manifest = json.loads((out / "manifest.webmanifest").read_text("utf-8"))
    assert manifest["id"] == "./"
    assert manifest["scope"] == "./"
    assert manifest["start_url"] == "./"
    assert manifest["lang"] == "de"
    assert manifest["display_override"] == ["window-controls-overlay", "standalone"]
    purposes = {icon["purpose"] for icon in manifest["icons"]}
    assert purposes == {"any", "maskable", "monochrome"}


def test_pads_non_square_sources_preserving_aspect_ratio(tmp_path: Path) -> None:
    # Wide 400x200 opaque red image -> padded vertically with transparent bars
    src = _make_png(tmp_path / "wide.png", (400, 200), (255, 0, 0, 255))
    out = tmp_path / "out"
    gpa.generate_pwa_assets(src, out, name="Wide")

    with Image.open(out / "icon-512.png") as im:
        assert im.size == (512, 512)
        # Top center should be transparent padding; exact center should be red
        assert _rgba(im, 256, 20)[3] == 0
        assert _rgba(im, 256, 256)[0] > 200
        assert _rgba(im, 256, 256)[3] == 255


def test_maskable_safe_zone_and_monochrome_silhouette(tmp_path: Path) -> None:
    src = _make_png(tmp_path / "solid.png", (512, 512), (255, 0, 0, 255))
    out = tmp_path / "out"
    gpa.generate_pwa_assets(src, out, name="Safe", background_color="#0000ff")

    assert gpa._maskable_inner_size(512) == 290

    with Image.open(out / "icon-maskable-512.png") as im:
        assert im.size == (512, 512)
        # Corner must be background color (blue), not red foreground
        assert _rgba(im, 10, 10)[:3] == (0, 0, 255)
        # Outside the 290px box (x = 100 < 111) must still be background
        assert _rgba(im, 100, 256)[:3] == (0, 0, 255)
        # Center must be red foreground
        assert _rgba(im, 256, 256)[:3] == (255, 0, 0)

    with Image.open(out / "icon-monochrome.png") as im:
        assert im.size == (512, 512)
        assert _rgba(im, 10, 10)[3] == 0
        assert _rgba(im, 256, 256) == (255, 255, 255, 255)


def test_cli_backward_compatible(tmp_path: Path) -> None:
    src = _make_png(tmp_path / "cli.png", (256, 256), (0, 200, 100, 255))
    out = tmp_path / "cli_out"
    exit_code = gpa.main(
        [
            "--source",
            str(src),
            "--out-dir",
            str(out),
            "--name",
            "CLI App",
            "--short-name",
            "CLI",
            "--theme-color",
            "#123456",
            "--bg-color",
            "#000000",
            "--description",
            "CLI test",
        ]
    )
    assert exit_code == 0
    assert (out / "manifest.webmanifest").is_file()
    assert (out / "icon-maskable-512.png").is_file()


def test_missing_source_raises_file_not_found(tmp_path: Path) -> None:
    with pytest.raises(FileNotFoundError):
        gpa.generate_pwa_assets(tmp_path / "nope.png", tmp_path / "out", name="Missing")
