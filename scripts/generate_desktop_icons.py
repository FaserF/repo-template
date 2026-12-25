#!/usr/bin/env python3
"""Universal Desktop & Windows MSIX Icon Generator (FaserF Desktop Kit v10).

Renders an Android Vector Drawable XML (with @color resolution from values/*.xml
or explicit --color overrides), SVG, or master PNG into:
- Multi-res Windows .ico (16, 24, 32, 48, 64, 128, 256 px)
- Crisp PNG set (16, 24, 32, 48, 64, 128, 256, 512 px)
- HiDPI system tray icon (tray.ico: 16, 20, 24, 32, 40, 48, 64 px)
- Full Windows MSIX logo & tile asset suite (Square44x44Logo + scale-200 +
  targetsize-{16,24,32,48,256} + unplated/lightunplated, Square150x150Logo,
  Square310x310Logo, Wide310x150Logo, StoreLogo, SplashScreen).
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from PIL import Image as PILImage

try:
    from scripts.vector_drawable_raster import parse_hex_color, rasterize_vector_file
except ImportError:
    from vector_drawable_raster import (  # type: ignore[no-redef]
        parse_hex_color,
        rasterize_vector_file,
    )

__version__ = "10.1.0"

ICO_SIZES: tuple[int, ...] = (16, 24, 32, 48, 64, 128, 256)
PNG_SIZES: tuple[int, ...] = (16, 24, 32, 48, 64, 128, 256, 512)
TRAY_ICO_SIZES: tuple[int, ...] = (16, 20, 24, 32, 40, 48, 64)
MSIX_TARGET_SIZES: tuple[int, ...] = (16, 24, 32, 48, 256)


def _pad_to_square(image: PILImage.Image, pil_image: Any) -> PILImage.Image:
    width, height = image.size
    if width == height:
        return image
    side = max(width, height)
    canvas = pil_image.new("RGBA", (side, side), (0, 0, 0, 0))
    canvas.paste(image, ((side - width) // 2, (side - height) // 2), image)
    return canvas


def _center_on_canvas(
    square: PILImage.Image,
    width: int,
    height: int,
    icon_ratio: float,
    bg_rgba: tuple[int, int, int, int],
    pil_image: Any,
) -> PILImage.Image:
    canvas = pil_image.new("RGBA", (width, height), bg_rgba)
    icon_side = max(1, round(min(width, height) * icon_ratio))
    resized = square.resize((icon_side, icon_side), pil_image.Resampling.LANCZOS)
    canvas.paste(
        resized,
        ((width - icon_side) // 2, (height - icon_side) // 2),
        resized,
    )
    return canvas


def _load_master_image(
    source_path: Path,
    *,
    colors_dirs: list[Path] | None = None,
    color_overrides: dict[str, str] | None = None,
) -> PILImage.Image:
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow is required: pip install Pillow") from exc

    if not source_path.is_file():
        raise FileNotFoundError(f"Source icon not found: {source_path}")

    suffix = source_path.suffix.lower()
    if suffix in (".xml", ".svg"):
        raw = rasterize_vector_file(
            source_path,
            size=512,
            colors_dirs=colors_dirs,
            color_overrides=color_overrides,
        )
    else:
        with Image.open(source_path) as opened:
            raw = opened.convert("RGBA")
    return _pad_to_square(raw, Image)


def _generate_msix_assets(
    square: PILImage.Image,
    msix_dir: Path,
    bg_rgba: tuple[int, int, int, int],
    pil_image: Any,
) -> list[str]:
    msix_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []

    def _save(name: str, img: PILImage.Image) -> None:
        img.save(msix_dir / name, format="PNG")
        created.append(name)

    _save(
        "Square44x44Logo.png",
        square.resize((44, 44), pil_image.Resampling.LANCZOS),
    )
    _save(
        "Square44x44Logo.scale-200.png",
        square.resize((88, 88), pil_image.Resampling.LANCZOS),
    )

    for sz in MSIX_TARGET_SIZES:
        resized = square.resize((sz, sz), pil_image.Resampling.LANCZOS)
        _save(f"Square44x44Logo.targetsize-{sz}.png", resized)
        _save(f"Square44x44Logo.targetsize-{sz}_altform-unplated.png", resized)
        _save(f"Square44x44Logo.targetsize-{sz}_altform-lightunplated.png", resized)

    _save(
        "Square150x150Logo.png",
        _center_on_canvas(square, 150, 150, 0.72, bg_rgba, pil_image),
    )
    _save(
        "Square310x310Logo.png",
        _center_on_canvas(square, 310, 310, 0.68, bg_rgba, pil_image),
    )
    _save(
        "Wide310x150Logo.png",
        _center_on_canvas(square, 310, 150, 0.72, bg_rgba, pil_image),
    )
    _save(
        "StoreLogo.png",
        square.resize((50, 50), pil_image.Resampling.LANCZOS),
    )
    _save(
        "SplashScreen.png",
        _center_on_canvas(square, 620, 300, 0.56, bg_rgba, pil_image),
    )
    return created


def generate_desktop_icons(
    source_path: Path,
    out_dir: Path,
    *,
    app_name: str = "app",
    colors_dirs: list[Path] | None = None,
    color_overrides: dict[str, str] | None = None,
    background_color: str = "#0B0E14",
    include_msix: bool = True,
    msix_dir: Path | None = None,
) -> list[str]:
    """Generate .ico, crisp .png set, tray.ico, and Windows MSIX logo assets."""
    from PIL import Image

    square = _load_master_image(
        source_path,
        colors_dirs=colors_dirs,
        color_overrides=color_overrides,
    )
    out_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []

    ico_name = f"{app_name}.ico"
    square.resize((256, 256), Image.Resampling.LANCZOS).save(
        out_dir / ico_name,
        format="ICO",
        sizes=[(s, s) for s in ICO_SIZES],
    )
    created.append(ico_name)

    square.resize((64, 64), Image.Resampling.LANCZOS).save(
        out_dir / "tray.ico",
        format="ICO",
        sizes=[(s, s) for s in TRAY_ICO_SIZES],
    )
    created.append("tray.ico")

    for sz in PNG_SIZES:
        fname = f"icon-{sz}.png"
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(
            out_dir / fname, format="PNG"
        )
        created.append(fname)

    app_png = f"{app_name}.png"
    square.resize((512, 512), Image.Resampling.LANCZOS).save(
        out_dir / app_png, format="PNG"
    )
    created.append(app_png)

    if include_msix:
        target_msix = msix_dir if msix_dir is not None else out_dir / "msix"
        bg_rgba = parse_hex_color(background_color) or (11, 14, 20, 255)
        msix_files = _generate_msix_assets(square, target_msix, bg_rgba, Image)
        rel_prefix = (
            ""
            if target_msix == out_dir
            else f"{target_msix.name}/"
        )
        created.extend(f"{rel_prefix}{name}" for name in msix_files)

    return created


def _parse_color_args(items: list[str]) -> dict[str, str]:
    result: dict[str, str] = {}
    for item in items:
        if "=" not in item:
            raise ValueError(f"Expected --color name=#RRGGBB, got: {item}")
        key, value = item.split("=", 1)
        result[key.strip()] = value.strip()
    return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate Desktop .ico, .png, tray.ico, and Windows MSIX logo assets."
    )
    parser.add_argument(
        "--source", required=True, help="Android vector XML, SVG, or PNG icon path"
    )
    parser.add_argument("--out-dir", required=True, help="Output directory")
    parser.add_argument(
        "--name", default="app", help="Base name for <name>.ico and <name>.png"
    )
    parser.add_argument(
        "--colors-dir",
        action="append",
        default=[],
        help="Optional Android res/values directory for @color/* resolution",
    )
    parser.add_argument(
        "--color",
        action="append",
        default=[],
        help="Explicit color override in name=#RRGGBB format (repeatable)",
    )
    parser.add_argument(
        "--bg-color",
        default="#0B0E14",
        help="Background color for MSIX tiles and splash screen",
    )
    parser.add_argument(
        "--msix-dir",
        default=None,
        help="Optional output directory for MSIX assets (defaults to <out-dir>/msix)",
    )
    parser.add_argument(
        "--no-msix",
        action="store_true",
        help="Skip generating Windows MSIX logo assets",
    )
    args = parser.parse_args(argv)

    created = generate_desktop_icons(
        Path(args.source),
        Path(args.out_dir),
        app_name=args.name,
        colors_dirs=[Path(p) for p in args.colors_dir],
        color_overrides=_parse_color_args(args.color),
        background_color=args.bg_color,
        include_msix=not args.no_msix,
        msix_dir=Path(args.msix_dir) if args.msix_dir else None,
    )
    print(f"Generated {len(created)} desktop icon assets in {args.out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
