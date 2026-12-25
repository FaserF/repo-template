"""Tests for desktop icon generation in scripts/generate_app_icons.py and vector rasterizer."""

from __future__ import annotations

from pathlib import Path

import pytest
from PIL import Image

from scripts.generate_app_icons import (
    ICO_SIZES,
    MSIX_TARGET_SIZES,
    PNG_SIZES,
    generate_desktop_icons,
    main,
)

FLICK_VECTOR_XML = """\
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="80dp" android:height="80dp"
    android:viewportWidth="72" android:viewportHeight="72">
    <path android:fillColor="@color/flick_brand_surface" android:pathData="M16,0H56A16,16 0 0 1 72,16V56A16,16 0 0 1 56,72H16A16,16 0 0 1 0,56V16A16,16 0 0 1 16,0Z" />
    <path android:fillColor="@color/flick_brand_blue" android:pathData="M19,14H29A5,5 0 0 1 34,19V29A5,5 0 0 1 29,34H19A5,5 0 0 1 14,29V19A5,5 0 0 1 19,14Z" />
    <path android:fillColor="@color/flick_brand_cyan" android:pathData="M43,14H53A5,5 0 0 1 58,19V29A5,5 0 0 1 53,34H43A5,5 0 0 1 38,29V19A5,5 0 0 1 43,14Z" />
    <path android:fillColor="@color/flick_brand_sky" android:pathData="M19,38H29A5,5 0 0 1 34,43V53A5,5 0 0 1 29,58H19A5,5 0 0 1 14,53V43A5,5 0 0 1 19,38Z" />
    <path android:fillColor="@color/flick_brand_ice" android:pathData="M43,38H53A5,5 0 0 1 58,43V53A5,5 0 0 1 53,58H43A5,5 0 0 1 38,53V43A5,5 0 0 1 43,38Z" />
</vector>
"""

COLORS_XML = """\
<resources>
    <color name="flick_brand_surface">#101828</color>
    <color name="flick_brand_blue">#2563EB</color>
    <color name="flick_brand_cyan">#06B6D4</color>
    <color name="flick_brand_sky">#38BDF8</color>
    <color name="flick_brand_ice">#BAE6FD</color>
</resources>
"""


def test_generate_from_android_vector_drawable_and_values_xml(tmp_path: Path) -> None:
    res_dir = tmp_path / "res"
    drawable_dir = res_dir / "drawable"
    values_dir = res_dir / "values"
    drawable_dir.mkdir(parents=True)
    values_dir.mkdir(parents=True)

    vector_path = drawable_dir / "flick_icon.xml"
    vector_path.write_text(FLICK_VECTOR_XML, encoding="utf-8")
    (values_dir / "colors.xml").write_text(COLORS_XML, encoding="utf-8")

    out_dir = tmp_path / "out"
    created = generate_desktop_icons(vector_path, out_dir, app_name="launcher")

    assert "launcher.ico" in created
    assert "tray.ico" in created
    assert "launcher.png" in created
    for sz in PNG_SIZES:
        png_path = out_dir / f"icon-{sz}.png"
        assert png_path.is_file()
        with Image.open(png_path) as img:
            assert img.size == (sz, sz)
            assert img.mode == "RGBA"

    # Verify vector colors were actually resolved (top-left quadrant is blue #2563EB).
    with Image.open(out_dir / "icon-256.png") as rendered:
        px = rendered.getpixel((85, 85))
        assert px == (0x25, 0x63, 0xEB, 255)
        # Rounded corner at (0, 0) should remain transparent.
        assert rendered.getpixel((0, 0))[3] == 0

    with Image.open(out_dir / "launcher.ico") as ico:
        assert set(ico.info.get("sizes", set())) >= {(s, s) for s in ICO_SIZES}

    msix_dir = out_dir / "msix"
    expected_msix = {
        "Square44x44Logo.png": (44, 44),
        "Square44x44Logo.scale-200.png": (88, 88),
        "Square150x150Logo.png": (150, 150),
        "Square310x310Logo.png": (310, 310),
        "Wide310x150Logo.png": (310, 150),
        "StoreLogo.png": (50, 50),
        "SplashScreen.png": (620, 300),
    }
    for sz in MSIX_TARGET_SIZES:
        expected_msix[f"Square44x44Logo.targetsize-{sz}.png"] = (sz, sz)
        expected_msix[f"Square44x44Logo.targetsize-{sz}_altform-unplated.png"] = (
            sz,
            sz,
        )
        expected_msix[
            f"Square44x44Logo.targetsize-{sz}_altform-lightunplated.png"
        ] = (sz, sz)

    for fname, dims in expected_msix.items():
        fpath = msix_dir / fname
        assert fpath.is_file(), f"Missing MSIX asset: {fname}"
        with Image.open(fpath) as img:
            assert img.size == dims


def test_generate_from_svg_and_png_with_cli(tmp_path: Path) -> None:
    svg_path = tmp_path / "logo.svg"
    svg_path.write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
        '<rect x="4" y="4" width="56" height="56" rx="12" fill="#0EA5E9"/>'
        '<circle cx="32" cy="32" r="14" fill="#FFFFFF"/>'
        "</svg>",
        encoding="utf-8",
    )
    svg_out = tmp_path / "svg_out"
    rc = main(
        [
            "--source",
            str(svg_path),
            "--out-dir",
            str(svg_out),
            "--name",
            "demo",
            "--targets",
            "windows",
            "--flat-windows",
            "--no-msix",
        ]
    )
    assert rc == 0
    assert (svg_out / "demo.ico").is_file()
    assert (svg_out / "tray.ico").is_file()
    assert not (svg_out / "msix").exists()

    png_src = tmp_path / "master.png"
    Image.new("RGBA", (300, 200), (14, 165, 233, 255)).save(png_src)
    png_out = tmp_path / "png_out"
    generate_desktop_icons(png_src, png_out, include_msix=False)
    with Image.open(png_out / "icon-128.png") as img:
        assert img.size == (128, 128)


def test_color_overrides_without_values_xml(tmp_path: Path) -> None:
    vec = tmp_path / "icon.xml"
    vec.write_text(FLICK_VECTOR_XML, encoding="utf-8")
    out_dir = tmp_path / "out"
    rc = main(
        [
            "--source",
            str(vec),
            "--out-dir",
            str(out_dir),
            "--color",
            "flick_brand_surface=#111111",
            "--color",
            "flick_brand_blue=#FF0000",
            "--targets",
            "windows",
            "--flat-windows",
            "--no-msix",
        ]
    )
    assert rc == 0
    with Image.open(out_dir / "icon-256.png") as img:
        assert img.getpixel((85, 85)) == (255, 0, 0, 255)


def test_missing_source_raises(tmp_path: Path) -> None:
    with pytest.raises(FileNotFoundError):
        generate_desktop_icons(tmp_path / "does_not_exist.xml", tmp_path / "out")
