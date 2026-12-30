#!/usr/bin/env python3
"""Universal PWA Icon & Manifest Generator (FaserF Design System v5).

Generates favicon.ico, favicon-16x16.png, favicon-32x32.png, optional favicon.svg,
apple-touch-icon.png (180x180 opaque), icon-192.png, icon-512.png,
icon-maskable-192.png, icon-maskable-512.png (content inside 80% safe circle),
icon-monochrome.png, and manifest.webmanifest from a master image using Pillow.
"""

from __future__ import annotations

import argparse
import json
import math
import shutil
import sys
from pathlib import Path
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from PIL import Image as PILImage

__version__ = "12.6.10"

# Maskable safe zone: inscribed square inside the W3C 80% diameter safe circle.
# For 512x512: 512 * 0.8 / sqrt(2) = 289.6 -> 290px centered.
MASKABLE_SAFE_CIRCLE_RATIO = 0.8


def _maskable_inner_size(canvas_size: int) -> int:
    return round(canvas_size * MASKABLE_SAFE_CIRCLE_RATIO / math.sqrt(2))


def _pad_to_square(image: PILImage.Image, pil_image_module: Any) -> PILImage.Image:
    """Pad a non-square RGBA image onto a centered transparent square canvas."""
    width, height = image.size
    if width == height:
        return image
    side = max(width, height)
    canvas = pil_image_module.new("RGBA", (side, side), (0, 0, 0, 0))
    offset = ((side - width) // 2, (side - height) // 2)
    canvas.paste(image, offset, image)
    return canvas


def _build_maskable(
    square: PILImage.Image,
    size: int,
    background_color: str,
    pil_image_module: Any,
) -> PILImage.Image:
    inner_size = _maskable_inner_size(size)
    offset = (size - inner_size) // 2
    canvas = pil_image_module.new("RGBA", (size, size), background_color)
    resized = square.resize(
        (inner_size, inner_size), pil_image_module.Resampling.LANCZOS
    )
    canvas.paste(resized, (offset, offset), resized)
    return canvas


def _build_monochrome(
    square: PILImage.Image,
    size: int,
    pil_image_module: Any,
) -> PILImage.Image:
    inner_size = _maskable_inner_size(size)
    offset = (size - inner_size) // 2
    resized = square.resize(
        (inner_size, inner_size), pil_image_module.Resampling.LANCZOS
    )
    alpha = resized.getchannel("A")
    white = pil_image_module.new("RGBA", (inner_size, inner_size), (255, 255, 255, 255))
    white.putalpha(alpha)
    canvas = pil_image_module.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.paste(white, (offset, offset), white)
    return canvas


def _join_base(base: str, filename: str) -> str:
    if base in ("", "./"):
        return filename
    return f"{base}{filename}" if base.endswith("/") else f"{base}/{filename}"


def generate_pwa_assets(
    source_path: Path,
    out_dir: Path,
    *,
    name: str,
    short_name: str = "",
    theme_color: str = "#03a9f4",
    background_color: str = "#070a0f",
    description: str = "",
    source_svg: Path | None = None,
    base: str = "./",
    lang: str = "en",
) -> list[str]:
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow is required: pip install Pillow") from exc

    if not source_path.is_file():
        raise FileNotFoundError(f"Source icon not found: {source_path}")

    out_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []

    if source_svg is not None:
        if not source_svg.is_file():
            raise FileNotFoundError(f"Source SVG not found: {source_svg}")
        shutil.copyfile(source_svg, out_dir / "favicon.svg")
        created.append("favicon.svg")
    elif source_path.suffix.lower() == ".svg":
        shutil.copyfile(source_path, out_dir / "favicon.svg")
        created.append("favicon.svg")

    with Image.open(source_path) as opened:
        raw = opened.convert("RGBA")

    square = _pad_to_square(raw, Image)

    for fname, size in (
        ("favicon-16x16.png", 16),
        ("favicon-32x32.png", 32),
        ("icon-192.png", 192),
        ("icon-512.png", 512),
    ):
        square.resize((size, size), Image.Resampling.LANCZOS).save(
            out_dir / fname, format="PNG"
        )
        created.append(fname)

    # Apple touch icon must be opaque (no transparency) to avoid black borders on iOS.
    apple_bg = Image.new("RGBA", (180, 180), background_color)
    apple_inner = square.resize((180, 180), Image.Resampling.LANCZOS)
    apple_bg.paste(apple_inner, (0, 0), apple_inner)
    apple_bg.convert("RGB").save(out_dir / "apple-touch-icon.png", format="PNG")
    created.append("apple-touch-icon.png")

    for fname, size in (
        ("icon-maskable-192.png", 192),
        ("icon-maskable-512.png", 512),
    ):
        _build_maskable(square, size, background_color, Image).save(
            out_dir / fname, format="PNG"
        )
        created.append(fname)

    _build_monochrome(square, 512, Image).save(
        out_dir / "icon-monochrome.png", format="PNG"
    )
    created.append("icon-monochrome.png")

    square.resize((64, 64), Image.Resampling.LANCZOS).save(
        out_dir / "favicon.ico",
        format="ICO",
        sizes=[(16, 16), (32, 32), (48, 48), (64, 64)],
    )
    created.append("favicon.ico")

    scope = "./" if base == "" else base
    manifest = {
        "id": scope,
        "scope": scope,
        "start_url": scope,
        "name": name,
        "short_name": short_name or name,
        "description": description,
        "lang": lang,
        "dir": "auto",
        "theme_color": theme_color,
        "background_color": background_color,
        "display": "standalone",
        "display_override": ["window-controls-overlay", "standalone"],
        "icons": [
            {
                "src": _join_base(scope, "icon-192.png"),
                "sizes": "192x192",
                "type": "image/png",
                "purpose": "any",
            },
            {
                "src": _join_base(scope, "icon-512.png"),
                "sizes": "512x512",
                "type": "image/png",
                "purpose": "any",
            },
            {
                "src": _join_base(scope, "icon-maskable-192.png"),
                "sizes": "192x192",
                "type": "image/png",
                "purpose": "maskable",
            },
            {
                "src": _join_base(scope, "icon-maskable-512.png"),
                "sizes": "512x512",
                "type": "image/png",
                "purpose": "maskable",
            },
            {
                "src": _join_base(scope, "icon-monochrome.png"),
                "sizes": "512x512",
                "type": "image/png",
                "purpose": "monochrome",
            },
        ],
    }
    (out_dir / "manifest.webmanifest").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    created.append("manifest.webmanifest")
    return created


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate PWA icons and manifest.webmanifest."
    )
    parser.add_argument("--source", required=True, help="Master PNG icon path")
    parser.add_argument(
        "--out-dir", required=True, help="Output directory (e.g. public/)"
    )
    parser.add_argument("--name", required=True, help="App display name")
    parser.add_argument("--short-name", default="")
    parser.add_argument("--theme-color", default="#03a9f4")
    parser.add_argument("--bg-color", default="#070a0f")
    parser.add_argument("--description", default="")
    parser.add_argument(
        "--source-svg", default=None, help="Optional SVG icon copied as favicon.svg"
    )
    parser.add_argument(
        "--base", default="./", help="Deployment base for id/scope/start_url"
    )
    parser.add_argument("--lang", default="en", help="Manifest language tag")
    args = parser.parse_args(argv)

    created = generate_pwa_assets(
        Path(args.source),
        Path(args.out_dir),
        name=args.name,
        short_name=args.short_name,
        theme_color=args.theme_color,
        background_color=args.bg_color,
        description=args.description,
        source_svg=Path(args.source_svg) if args.source_svg else None,
        base=args.base,
        lang=args.lang,
    )
    print(
        f"Generated {len(created)} PWA assets in {args.out_dir}: {', '.join(created)}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
