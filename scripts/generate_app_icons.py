#!/usr/bin/env python3
"""Universal Cross-Platform App Icon Generator (FaserF v10).

Generates icons from a single source (Android vector XML, SVG, or PNG, optionally
configured via app-identity.json) for:
- windows: multi-res .ico (16..256), tray.ico (16..64), icon-{16..512}.png, MSIX assets
- android: adaptive foreground/background/monochrome, mipmap-{mdpi..xxxhdpi}, tv_banner (320x180)
- web: favicon.ico, favicon-32x32.png, apple-touch-icon.png (180x180), icon-192/512, maskable-512
- linux: hicolor/{16..512}x.../apps/<appId>.png
- macos: <name>.icns (Apple ICNS container with PNG chunks)
"""

from __future__ import annotations

import argparse
import io
import json
import math
import struct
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

__version__ = "12.6.10"

__all__ = [
    "ALL_TARGETS",
    "ANDROID_MIPMAPS",
    "ICNS_TYPES",
    "ICO_SIZES",
    "MSIX_TARGET_SIZES",
    "PNG_SIZES",
    "TRAY_ICO_SIZES",
    "generate_app_icons",
    "generate_desktop_icons",
    "main",
]

ICO_SIZES: tuple[int, ...] = (16, 24, 32, 48, 64, 128, 256)
PNG_SIZES: tuple[int, ...] = (16, 24, 32, 48, 64, 128, 256, 512)
TRAY_ICO_SIZES: tuple[int, ...] = (16, 20, 24, 32, 40, 48, 64)
MSIX_TARGET_SIZES: tuple[int, ...] = (16, 24, 32, 48, 256)
ANDROID_MIPMAPS: tuple[tuple[str, int], ...] = (
    ("mdpi", 48),
    ("hdpi", 72),
    ("xhdpi", 96),
    ("xxhdpi", 144),
    ("xxxhdpi", 192),
)
ICNS_TYPES: tuple[tuple[bytes, int], ...] = (
    (b"icp4", 16),
    (b"icp5", 32),
    (b"icp6", 64),
    (b"ic07", 128),
    (b"ic08", 256),
    (b"ic09", 512),
    (b"ic10", 1024),
)
ALL_TARGETS: tuple[str, ...] = ("windows", "android", "web", "linux", "macos")


def _pad_to_square(image: PILImage.Image, pil_image: Any) -> PILImage.Image:
    w, h = image.size
    if w == h:
        return image
    side = max(w, h)
    canvas = pil_image.new("RGBA", (side, side), (0, 0, 0, 0))
    canvas.paste(image, ((side - w) // 2, (side - h) // 2), image)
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
    canvas.paste(resized, ((width - icon_side) // 2, (height - icon_side) // 2), resized)
    return canvas


def load_master_icon(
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
    if source_path.suffix.lower() in (".xml", ".svg"):
        raw = rasterize_vector_file(
            source_path,
            size=1024,
            colors_dirs=colors_dirs,
            color_overrides=color_overrides,
        )
    else:
        with Image.open(source_path) as opened:
            raw = opened.convert("RGBA")
    return _pad_to_square(raw, Image)


def _emit_msix(
    square: PILImage.Image,
    msix_dir: Path,
    bg_rgba: tuple[int, int, int, int],
    pil_image: Any,
) -> list[str]:
    msix_dir.mkdir(parents=True, exist_ok=True)
    out: list[str] = []

    def _save(name: str, img: PILImage.Image) -> None:
        img.save(msix_dir / name, format="PNG")
        out.append(name)

    _save("Square44x44Logo.png", square.resize((44, 44), pil_image.Resampling.LANCZOS))
    _save("Square44x44Logo.scale-200.png", square.resize((88, 88), pil_image.Resampling.LANCZOS))
    for sz in MSIX_TARGET_SIZES:
        im = square.resize((sz, sz), pil_image.Resampling.LANCZOS)
        _save(f"Square44x44Logo.targetsize-{sz}.png", im)
        _save(f"Square44x44Logo.targetsize-{sz}_altform-unplated.png", im)
        _save(f"Square44x44Logo.targetsize-{sz}_altform-lightunplated.png", im)
    _save("Square150x150Logo.png", _center_on_canvas(square, 150, 150, 0.72, bg_rgba, pil_image))
    _save("Square310x310Logo.png", _center_on_canvas(square, 310, 310, 0.68, bg_rgba, pil_image))
    _save("Wide310x150Logo.png", _center_on_canvas(square, 310, 150, 0.72, bg_rgba, pil_image))
    _save("StoreLogo.png", square.resize((50, 50), pil_image.Resampling.LANCZOS))
    _save("SplashScreen.png", _center_on_canvas(square, 620, 300, 0.56, bg_rgba, pil_image))
    return out


def generate_windows_icons(
    square: PILImage.Image,
    out_dir: Path,
    *,
    app_name: str,
    bg_rgba: tuple[int, int, int, int],
    include_msix: bool = True,
    msix_dir: Path | None = None,
) -> list[str]:
    from PIL import Image

    out_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []
    ico_name = f"{app_name}.ico"
    square.resize((256, 256), Image.Resampling.LANCZOS).save(
        out_dir / ico_name, format="ICO", sizes=[(s, s) for s in ICO_SIZES]
    )
    created.append(ico_name)
    square.resize((64, 64), Image.Resampling.LANCZOS).save(
        out_dir / "tray.ico", format="ICO", sizes=[(s, s) for s in TRAY_ICO_SIZES]
    )
    created.append("tray.ico")
    for sz in PNG_SIZES:
        fname = f"icon-{sz}.png"
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(out_dir / fname, format="PNG")
        created.append(fname)
    app_png = f"{app_name}.png"
    square.resize((512, 512), Image.Resampling.LANCZOS).save(out_dir / app_png, format="PNG")
    created.append(app_png)
    if include_msix:
        target_msix = msix_dir if msix_dir is not None else out_dir / "msix"
        msix_files = _emit_msix(square, target_msix, bg_rgba, Image)
        prefix = "" if target_msix == out_dir else f"{target_msix.name}/"
        created.extend(f"{prefix}{f}" for f in msix_files)
    return created


def generate_android_icons(
    square: PILImage.Image,
    out_dir: Path,
    bg_rgba: tuple[int, int, int, int],
) -> list[str]:
    from PIL import Image

    created: list[str] = []
    drawable_dir = out_dir / "drawable"
    drawable_dir.mkdir(parents=True, exist_ok=True)
    fg = _center_on_canvas(square, 432, 432, 0.66, (0, 0, 0, 0), Image)
    fg.save(drawable_dir / "ic_launcher_foreground.png", format="PNG")
    created.append("drawable/ic_launcher_foreground.png")

    bg = Image.new("RGBA", (432, 432), bg_rgba)
    bg.save(drawable_dir / "ic_launcher_background.png", format="PNG")
    created.append("drawable/ic_launcher_background.png")

    mono_alpha = fg.getchannel("A")
    mono = Image.new("RGBA", (432, 432), (255, 255, 255, 255))
    mono.putalpha(mono_alpha)
    mono.save(drawable_dir / "ic_launcher_monochrome.png", format="PNG")
    created.append("drawable/ic_launcher_monochrome.png")

    for density, sz in ANDROID_MIPMAPS:
        mdir = out_dir / f"mipmap-{density}"
        mdir.mkdir(parents=True, exist_ok=True)
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(mdir / "ic_launcher.png", format="PNG")
        created.append(f"mipmap-{density}/ic_launcher.png")

    tv_dir = out_dir / "drawable-xhdpi"
    tv_dir.mkdir(parents=True, exist_ok=True)
    _center_on_canvas(square, 320, 180, 0.65, bg_rgba, Image).save(
        tv_dir / "tv_banner.png", format="PNG"
    )
    created.append("drawable-xhdpi/tv_banner.png")
    return created


def generate_web_icons(
    square: PILImage.Image,
    out_dir: Path,
    bg_rgba: tuple[int, int, int, int],
) -> list[str]:
    from PIL import Image

    out_dir.mkdir(parents=True, exist_ok=True)
    created: list[str] = []
    square.resize((64, 64), Image.Resampling.LANCZOS).save(
        out_dir / "favicon.ico", format="ICO", sizes=[(16, 16), (32, 32), (48, 48), (64, 64)]
    )
    created.append("favicon.ico")
    for fname, sz in (("favicon-32x32.png", 32), ("icon-192.png", 192), ("icon-512.png", 512)):
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(out_dir / fname, format="PNG")
        created.append(fname)

    apple = _center_on_canvas(square, 180, 180, 1.0, bg_rgba, Image).convert("RGB")
    apple.save(out_dir / "apple-touch-icon.png", format="PNG")
    created.append("apple-touch-icon.png")

    maskable_ratio = 0.8 / math.sqrt(2.0)
    _center_on_canvas(square, 512, 512, maskable_ratio, bg_rgba, Image).save(
        out_dir / "icon-maskable-512.png", format="PNG"
    )
    created.append("icon-maskable-512.png")
    return created


def generate_linux_icons(square: PILImage.Image, out_dir: Path, app_id: str) -> list[str]:
    from PIL import Image

    created: list[str] = []
    for sz in PNG_SIZES:
        rel = f"hicolor/{sz}x{sz}/apps/{app_id}.png"
        target = out_dir / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(target, format="PNG")
        created.append(rel)
    return created


def generate_macos_icns(square: PILImage.Image, out_dir: Path, app_name: str) -> list[str]:
    from PIL import Image

    out_dir.mkdir(parents=True, exist_ok=True)
    chunks: list[bytes] = []
    for ostype, sz in ICNS_TYPES:
        buf = io.BytesIO()
        square.resize((sz, sz), Image.Resampling.LANCZOS).save(buf, format="PNG")
        data = buf.getvalue()
        chunks.append(ostype + struct.pack(">I", len(data) + 8) + data)
    payload = b"".join(chunks)
    icns_bytes = b"icns" + struct.pack(">I", len(payload) + 8) + payload
    fname = f"{app_name}.icns"
    (out_dir / fname).write_bytes(icns_bytes)
    return [fname]


def generate_app_icons(
    source_path: Path,
    out_dir: Path,
    *,
    app_name: str = "app",
    app_id: str = "de.faserf.app",
    targets: tuple[str, ...] = ALL_TARGETS,
    colors_dirs: list[Path] | None = None,
    color_overrides: dict[str, str] | None = None,
    background_color: str = "#0B0E14",
    include_msix: bool = True,
    msix_dir: Path | None = None,
    flat_windows: bool = False,
) -> dict[str, list[str]]:
    """Generate cross-platform icons for selected targets from a single master source."""
    square = load_master_icon(
        source_path, colors_dirs=colors_dirs, color_overrides=color_overrides
    )
    bg_rgba = parse_hex_color(background_color) or (11, 14, 20, 255)
    results: dict[str, list[str]] = {}
    for target in targets:
        if target == "windows":
            wdir = out_dir if flat_windows else out_dir / "windows"
            results["windows"] = generate_windows_icons(
                square, wdir, app_name=app_name, bg_rgba=bg_rgba,
                include_msix=include_msix, msix_dir=msix_dir,
            )
        elif target == "android":
            results["android"] = generate_android_icons(square, out_dir / "android", bg_rgba)
        elif target == "web":
            results["web"] = generate_web_icons(square, out_dir / "web", bg_rgba)
        elif target == "linux":
            results["linux"] = generate_linux_icons(square, out_dir / "linux", app_id)
        elif target == "macos":
            results["macos"] = generate_macos_icns(square, out_dir / "macos", app_name)
        else:
            raise ValueError(f"Unsupported icon target: {target}")
    return results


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
    """Generate .ico, crisp .png set, tray.ico, and Windows MSIX logo assets flat in out_dir."""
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


def _load_identity(identity_path: Path | None) -> dict[str, Any]:
    if identity_path is None:
        return {}
    if not identity_path.is_file():
        raise FileNotFoundError(f"Identity file not found: {identity_path}")
    return dict(json.loads(identity_path.read_text(encoding="utf-8")))


def _parse_color_args(items: list[str]) -> dict[str, str]:
    result: dict[str, str] = {}
    for item in items:
        if "=" not in item:
            raise ValueError(f"Expected --color name=#RRGGBB, got: {item}")
        key, value = item.split("=", 1)
        result[key.strip()] = value.strip()
    return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate cross-platform FaserF app icons.")
    parser.add_argument("--source", default=None, help="Android vector XML, SVG, or PNG icon")
    parser.add_argument("--identity", default=None, help="Optional app-identity.json path")
    parser.add_argument("--out-dir", required=True, help="Output root directory")
    parser.add_argument("--name", default=None, help="Base name for .ico/.png/.icns")
    parser.add_argument("--app-id", default=None, help="Reverse-DNS app id for Linux hicolor")
    parser.add_argument("--targets", default="all", help="Comma-separated targets or 'all'")
    parser.add_argument("--colors-dir", action="append", default=[])
    parser.add_argument("--color", action="append", default=[])
    parser.add_argument("--bg-color", default=None)
    parser.add_argument("--msix-dir", default=None)
    parser.add_argument("--no-msix", action="store_true")
    parser.add_argument("--flat-windows", action="store_true", help="Write Windows icons directly into --out-dir")
    args = parser.parse_args(argv)

    identity = _load_identity(Path(args.identity)) if args.identity else {}
    logo_cfg = identity.get("logo") if isinstance(identity.get("logo"), dict) else {}
    src = args.source or logo_cfg.get("source") or identity.get("iconSource")
    if not src:
        raise ValueError("Provide --source or iconSource / logo.source in --identity")
    app_name = args.name or identity.get("exeName", "app").removesuffix(".exe")
    app_id = args.app_id or identity.get("appId") or identity.get("packageId") or "de.faserf.app"
    bg_color = args.bg_color or logo_cfg.get("backgroundColor") or identity.get("backgroundColor") or "#0B0E14"
    targets = (
        ALL_TARGETS
        if args.targets.strip().lower() == "all"
        else tuple(t.strip().lower() for t in args.targets.split(",") if t.strip())
    )
    overrides = dict(identity.get("colorOverrides") or {})
    overrides.update(_parse_color_args(args.color))
    cdirs = [Path(p) for p in args.colors_dir]
    if identity.get("colorsDir"):
        cdirs.append(Path(identity["colorsDir"]))

    results = generate_app_icons(
        Path(src), Path(args.out_dir),
        app_name=app_name, app_id=app_id, targets=targets,
        colors_dirs=cdirs, color_overrides=overrides,
        background_color=bg_color, include_msix=not args.no_msix,
        msix_dir=Path(args.msix_dir) if args.msix_dir else None,
        flat_windows=args.flat_windows,
    )
    total = sum(len(v) for v in results.values())
    print(f"Generated {total} icons across {list(results.keys())} in {args.out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
