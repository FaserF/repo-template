#!/usr/bin/env python3
"""Universal PWA Icon & Manifest Generator (generalized from CUSM regenerate_assets.py).

Generates favicon.ico, favicon.png, apple-touch-icon.png, pwa-192.png, pwa-512.png,
maskable-icon.png, and manifest.webmanifest from a single master PNG image using Pillow.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

__version__ = "3.0.0"


def generate_pwa_assets(
    source_png: Path,
    out_dir: Path,
    *,
    name: str,
    short_name: str = "",
    theme_color: str = "#03a9f4",
    background_color: str = "#070a0f",
    description: str = "",
) -> list[str]:
    try:
        from PIL import Image  # type: ignore[import-untyped]
    except ImportError as exc:
        raise RuntimeError("Pillow is required: pip install Pillow") from exc

    if not source_png.is_file():
        raise FileNotFoundError(f"Source icon not found: {source_png}")

    out_dir.mkdir(parents=True, exist_ok=True)
    img = Image.open(source_png).convert("RGBA")
    created: list[str] = []

    for fname, size in (
        ("favicon.png", 32),
        ("apple-touch-icon.png", 180),
        ("pwa-192.png", 192),
        ("pwa-512.png", 512),
    ):
        target = out_dir / fname
        img.resize((size, size), Image.Resampling.LANCZOS).save(target, format="PNG")
        created.append(fname)

    # Maskable icon with 20% safe padding over background color
    mask_bg = Image.new("RGBA", (512, 512), background_color)
    inner = img.resize((384, 384), Image.Resampling.LANCZOS)
    mask_bg.paste(inner, (64, 64), inner)
    mask_bg.save(out_dir / "maskable-icon.png", format="PNG")
    created.append("maskable-icon.png")

    img.resize((64, 64), Image.Resampling.LANCZOS).save(
        out_dir / "favicon.ico",
        format="ICO",
        sizes=[(16, 16), (32, 32), (48, 48), (64, 64)],
    )
    created.append("favicon.ico")

    manifest = {
        "name": name,
        "short_name": short_name or name,
        "description": description,
        "theme_color": theme_color,
        "background_color": background_color,
        "display": "standalone",
        "start_url": ".",
        "icons": [
            {"src": "pwa-192.png", "sizes": "192x192", "type": "image/png"},
            {"src": "pwa-512.png", "sizes": "512x512", "type": "image/png"},
            {
                "src": "maskable-icon.png",
                "sizes": "512x512",
                "type": "image/png",
                "purpose": "maskable",
            },
        ],
    }
    (out_dir / "manifest.webmanifest").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    created.append("manifest.webmanifest")
    return created


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate PWA icons and manifest.webmanifest.")
    parser.add_argument("--source", required=True, help="Master PNG icon path")
    parser.add_argument("--out-dir", required=True, help="Output directory (e.g. public/)")
    parser.add_argument("--name", required=True, help="App display name")
    parser.add_argument("--short-name", default="")
    parser.add_argument("--theme-color", default="#03a9f4")
    parser.add_argument("--bg-color", default="#070a0f")
    parser.add_argument("--description", default="")
    args = parser.parse_args(argv)

    created = generate_pwa_assets(
        Path(args.source),
        Path(args.out_dir),
        name=args.name,
        short_name=args.short_name,
        theme_color=args.theme_color,
        background_color=args.bg_color,
        description=args.description,
    )
    print(f"✅ Generated {len(created)} PWA assets in {args.out_dir}: {', '.join(created)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
