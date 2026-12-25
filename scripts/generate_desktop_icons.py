#!/usr/bin/env python3
"""Compatibility wrapper around scripts/generate_app_icons.py for Windows/Desktop icons."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

try:
    from scripts.generate_app_icons import (
        ICO_SIZES,
        MSIX_TARGET_SIZES,
        PNG_SIZES,
        TRAY_ICO_SIZES,
        _parse_color_args,
        generate_app_icons,
    )
except ImportError:
    from generate_app_icons import (  # type: ignore[no-redef]
        ICO_SIZES,
        MSIX_TARGET_SIZES,
        PNG_SIZES,
        TRAY_ICO_SIZES,
        _parse_color_args,
        generate_app_icons,
    )

__version__ = "10.2.0"
__all__ = [
    "ICO_SIZES",
    "MSIX_TARGET_SIZES",
    "PNG_SIZES",
    "TRAY_ICO_SIZES",
    "generate_desktop_icons",
    "main",
]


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
    result = generate_app_icons(
        source_path,
        out_dir,
        app_name=app_name,
        targets=("windows",),
        colors_dirs=colors_dirs,
        color_overrides=color_overrides,
        background_color=background_color,
        include_msix=include_msix,
        msix_dir=msix_dir,
        flat_windows=True,
    )
    return result["windows"]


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
        "--colors-dir", action="append", default=[], help="Android res/values dir"
    )
    parser.add_argument(
        "--color", action="append", default=[], help="Color override name=#RRGGBB"
    )
    parser.add_argument("--bg-color", default="#0B0E14")
    parser.add_argument("--msix-dir", default=None)
    parser.add_argument("--no-msix", action="store_true")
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
