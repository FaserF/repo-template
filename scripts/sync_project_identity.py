#!/usr/bin/env python3
"""Synchronize platform icons and metadata files from root `app-identity.json`."""

from __future__ import annotations

import argparse
import io
import json
import math
import re
import sys
from pathlib import Path
from typing import Any

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

try:
    from scripts.generate_app_icons import (
        ANDROID_MIPMAPS,
        ICO_SIZES,
        PNG_SIZES,
        TRAY_ICO_SIZES,
        _center_on_canvas,
        load_master_icon,
    )
    from scripts.project_identity import resolve_identity
    from scripts.vector_drawable_raster import parse_hex_color
except ImportError:
    from generate_app_icons import (  # type: ignore[import-not-found,no-redef]
        ANDROID_MIPMAPS,
        ICO_SIZES,
        PNG_SIZES,
        TRAY_ICO_SIZES,
        _center_on_canvas,
        load_master_icon,
    )
    from project_identity import resolve_identity  # type: ignore[import-not-found,no-redef]
    from vector_drawable_raster import parse_hex_color  # type: ignore[import-not-found,no-redef]

__version__ = "12.6.10"

ADAPTIVE_V26_XML = """<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""

ADAPTIVE_V33_XML = """<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""


def _png_bytes(img: Any) -> bytes:
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def _ico_bytes(img: Any, sizes: tuple[int, ...]) -> bytes:
    buf = io.BytesIO()
    img.save(buf, format="ICO", sizes=[(s, s) for s in sizes])
    return buf.getvalue()


def _rel(root: Path, path: Path) -> str:
    try:
        return path.resolve().relative_to(root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def _sync_bytes(root: Path, path: Path, data: bytes, check: bool, changed: list[str]) -> None:
    existing = path.read_bytes() if path.is_file() else None
    if existing == data:
        return
    changed.append(_rel(root, path))
    if not check:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)


def _sync_text(root: Path, path: Path, text: str, check: bool, changed: list[str]) -> None:
    _sync_bytes(root, path, text.encode("utf-8"), check, changed)


def sync_website_public_icons(
    root: Path,
    identity: dict[str, Any],
    public_dir: Path,
    *,
    check: bool = False,
) -> list[str]:
    """Emit real transparent/maskable project icons into an Astro website `public/` directory."""
    from PIL import Image

    logo = identity["logo"]
    src_rel = str(logo.get("source") or "").strip()
    if not src_rel:
        return []
    src = Path(src_rel) if Path(src_rel).is_absolute() else root / src_rel
    square = load_master_icon(src)
    bg_rgba = parse_hex_color(str(logo.get("backgroundColor") or "#0B1220")) or (11, 18, 32, 255)
    changed: list[str] = []

    public_dir.mkdir(parents=True, exist_ok=True)
    _sync_bytes(root, public_dir / "favicon.ico", _ico_bytes(square.resize((64, 64), Image.Resampling.LANCZOS), (16, 32, 48, 64)), check, changed)
    for fname, sz in (("favicon.png", 64), ("icon.png", 512), ("icon-192.png", 192), ("icon-512.png", 512)):
        _sync_bytes(root, public_dir / fname, _png_bytes(square.resize((sz, sz), Image.Resampling.LANCZOS)), check, changed)
    apple = _center_on_canvas(square, 180, 180, 1.0, bg_rgba, Image).convert("RGB")
    _sync_bytes(root, public_dir / "apple-touch-icon.png", _png_bytes(apple), check, changed)
    maskable = _center_on_canvas(square, 512, 512, 0.8 / math.sqrt(2.0), bg_rgba, Image)
    _sync_bytes(root, public_dir / "icon-maskable-512.png", _png_bytes(maskable), check, changed)

    # Remove generic placeholder ring favicon.svg emitted by generate-pwa.mjs.
    placeholder_svg = public_dir / "favicon.svg"
    if placeholder_svg.is_file():
        svg_text = placeholder_svg.read_text(encoding="utf-8", errors="ignore")
        if '<circle cx="32" cy="32" r="18"' in svg_text and "stroke-width=\"6\"" in svg_text:
            changed.append(_rel(root, placeholder_svg))
            if not check:
                placeholder_svg.unlink()
    return changed


def _sync_icons(root: Path, identity: dict[str, Any], check: bool, changed: list[str]) -> None:
    logo = identity["logo"]
    src_rel = str(logo.get("source") or "").strip()
    targets: dict[str, str] = logo.get("targets") or {}
    if not src_rel or not targets:
        return
    from PIL import Image

    src = Path(src_rel) if Path(src_rel).is_absolute() else root / src_rel
    square = load_master_icon(src)
    bg_rgba = parse_hex_color(str(logo.get("backgroundColor") or "#0B1220")) or (11, 18, 32, 255)
    exe_name = str(identity["exeName"])
    maskable_ratio = 0.8 / math.sqrt(2.0)

    def _save_png(base: Path, rel: str, img: Any) -> None:
        _sync_bytes(root, base / rel, _png_bytes(img), check, changed)

    def _save_ico(base: Path, rel: str, sz: int, sizes: tuple[int, ...]) -> None:
        _sync_bytes(root, base / rel, _ico_bytes(square.resize((sz, sz), Image.Resampling.LANCZOS), sizes), check, changed)

    if targets.get("web"):
        wdir = root / str(targets["web"])
        _save_ico(wdir, "favicon.ico", 64, (16, 32, 48, 64))
        for fname, sz in (("favicon.png", 64), ("icon.png", 512), ("pwa-192.png", 192), ("pwa-512.png", 512)):
            _save_png(wdir, fname, square.resize((sz, sz), Image.Resampling.LANCZOS))
        _save_png(wdir, "apple-touch-icon.png", _center_on_canvas(square, 180, 180, 1.0, bg_rgba, Image).convert("RGB"))
        _save_png(wdir, "maskable-icon.png", _center_on_canvas(square, 512, 512, maskable_ratio, bg_rgba, Image))

    if targets.get("desktop"):
        ddir = root / str(targets["desktop"])
        _save_ico(ddir, f"{exe_name}.ico", 256, ICO_SIZES)
        _save_png(ddir, f"{exe_name}.png", square.resize((512, 512), Image.Resampling.LANCZOS))
        _save_ico(ddir, "tray.ico", 64, TRAY_ICO_SIZES)
        for sz in PNG_SIZES:
            _save_png(ddir, f"icon-{sz}.png", square.resize((sz, sz), Image.Resampling.LANCZOS))

    if targets.get("android"):
        adir = root / str(targets["android"])
        fg = _center_on_canvas(square, 432, 432, 0.66, (0, 0, 0, 0), Image)
        mono = Image.new("RGBA", (432, 432), (255, 255, 255, 255))
        mono.putalpha(fg.getchannel("A"))
        _save_png(adir, "drawable/ic_launcher_foreground.png", fg)
        _save_png(adir, "drawable/ic_launcher_background.png", Image.new("RGBA", (432, 432), bg_rgba))
        _save_png(adir, "drawable/ic_launcher_monochrome.png", mono)
        for density, sz in ANDROID_MIPMAPS:
            _save_png(adir, f"mipmap-{density}/ic_launcher.png", square.resize((sz, sz), Image.Resampling.LANCZOS))
        _save_png(adir, "drawable-xhdpi/tv_banner.png", _center_on_canvas(square, 320, 180, 0.65, bg_rgba, Image))
        _sync_text(root, adir / "mipmap-anydpi-v26/ic_launcher.xml", ADAPTIVE_V26_XML, check, changed)
        _sync_text(root, adir / "mipmap-anydpi-v33/ic_launcher.xml", ADAPTIVE_V33_XML, check, changed)

    if targets.get("docs"):
        _sync_bytes(root, root / str(targets["docs"]), _png_bytes(square.resize((512, 512), Image.Resampling.LANCZOS)), check, changed)


def _update_yaml_block_fields(text: str, section: str, updates: dict[str, str]) -> str:
    """Line-preserving YAML updater for top-level `<section>:` scalar fields."""
    lines = text.splitlines(keepends=True)
    in_section = False
    section_indent = 0
    seen_keys: set[str] = set()
    insert_idx: int | None = None
    out: list[str] = []

    for idx, line in enumerate(lines):
        stripped = line.strip()
        indent = len(line) - len(line.lstrip(" "))
        if not in_section:
            if stripped == f"{section}:" and indent == 0:
                in_section = True
                section_indent = 2
                insert_idx = idx + 1
            out.append(line)
            continue

        if stripped and not stripped.startswith("#") and indent == 0:
            if insert_idx is not None:
                missing = [
                    f"{' ' * section_indent}{k}: {v}\n"
                    for k, v in updates.items()
                    if k not in seen_keys and v != ""
                ]
                out.extend(missing)
            in_section = False
            out.append(line)
            continue

        if indent == section_indent and ":" in stripped and not stripped.startswith("-"):
            key = stripped.split(":", 1)[0].strip()
            if key in updates and updates[key] != "":
                seen_keys.add(key)
                nl = "\r\n" if line.endswith("\r\n") else ("\n" if line.endswith("\n") else "")
                out.append(f"{' ' * section_indent}{key}: {updates[key]}{nl}")
                insert_idx = len(out)
                continue
        out.append(line)

    if in_section:
        missing = [
            f"{' ' * section_indent}{k}: {v}\n"
            for k, v in updates.items()
            if k not in seen_keys and v != ""
        ]
        out.extend(missing)
    return "".join(out)


def _sync_kotlin_defaults(root: Path, path: Path, identity: dict[str, Any], check: bool, changed: list[str]) -> None:
    content = (
        "// SPDX-License-Identifier: GPL-3.0-only\n"
        "// GENERATED by repo-template scripts/sync_project_identity.py from app-identity.json.\n"
        "package de.faserf.common\n\n"
        "/** Canonical project identity defaults derived from root `app-identity.json`. */\n"
        "object ProjectIdentityDefaults {\n"
        f'    const val DISPLAY_NAME: String = "{identity["displayName"]}"\n'
        f'    const val SHORT_NAME: String = "{identity["shortName"]}"\n'
        f'    const val SLUG: String = "{identity["slug"]}"\n'
        f'    const val SERVICE_ID: String = "{identity["serviceId"]}"\n'
        f'    const val REPO_SLUG: String = "{identity["repoSlug"]}"\n'
        f'    const val REPO_URL: String = "{identity["repoUrl"]}"\n'
        f'    const val PAGES_URL: String = "{identity["pagesUrl"]}"\n'
        f'    const val PAGES_HOST: String = "{identity["pagesHost"]}"\n'
        f'    const val RELEASES_URL: String = "{identity["releasesUrl"]}"\n'
        f'    const val CHANGELOG_URL: String = "{identity["changelogUrl"]}"\n'
        f'    const val URI_SCHEME: String = "{identity["uriScheme"]}"\n'
        f'    const val PACKAGE_ID: String = "{identity["packageId"]}"\n'
        f'    const val VERSION: String = "{identity["version"]}"\n'
        "}\n"
    )
    _sync_text(root, path, content, check, changed)


def _replace_marked_workflow_lines(text: str, identity: dict[str, Any]) -> str:
    marker_values: dict[str, str] = {
        "pagesUrl": str(identity["pagesUrl"]),
        "repoSlug": str(identity["repoSlug"]),
        "repoUrl": str(identity["repoUrl"]),
        "imageRepo": str(identity["imageRepo"]),
        "imagePackageName": str(identity["imagePackageName"]),
        "exeName": str(identity["exeName"]),
        "exeFile": f'{identity["exeName"]}.exe',
        "artifactPrefix": str(identity["artifactPrefix"]),
        "slug": str(identity["slug"]),
        "packageId": str(identity["packageId"]),
        "windowsArtifactName": str(identity["windowsArtifactName"]),
    }
    pattern = re.compile(
        r"^(\s*[A-Za-z0-9_-]+:\s*)(['\"]?)([^'\"#\n]*?)\2(\s*#\s*@identity:([A-Za-z0-9_]+)\s*)$"
    )
    out: list[str] = []
    for line in text.splitlines(keepends=True):
        nl = "\r\n" if line.endswith("\r\n") else ("\n" if line.endswith("\n") else "")
        body = line[:-len(nl)] if nl else line
        m = pattern.match(body)
        if m and m.group(5) in marker_values:
            key = m.group(5)
            val = marker_values[key]
            if val:
                out.append(f"{m.group(1)}{m.group(2)}{val}{m.group(2)}{m.group(4)}{nl}")
                continue
        out.append(line)
    return "".join(out)


def _sync_metadata(root: Path, identity: dict[str, Any], check: bool, changed: list[str]) -> None:
    sync_cfg: dict[str, Any] = identity.get("sync") or {}
    logo = identity["logo"]
    version = str(identity["version"])
    slug = str(identity["slug"])

    if wm_rel := sync_cfg.get("webManifest"):
        wm = root / str(wm_rel)
        if wm.is_file():
            data = json.loads(wm.read_text(encoding="utf-8"))
            data["name"] = identity["displayName"]
            data["short_name"] = identity["shortName"]
            if identity["description"]:
                data["description"] = identity["description"]
            if logo.get("themeColor"):
                data["theme_color"] = logo["themeColor"]
            if logo.get("backgroundColor"):
                data["background_color"] = logo["backgroundColor"]
            protos = data.get("protocol_handlers")
            if isinstance(protos, list) and protos and isinstance(protos[0], dict):
                protos[0]["protocol"] = f"web+{slug}"
            _sync_text(root, wm, json.dumps(data, indent=2, ensure_ascii=False) + "\n", check, changed)

    if idx_rel := sync_cfg.get("webIndexHtml"):
        idx = root / str(idx_rel)
        if idx.is_file():
            raw = idx.read_text(encoding="utf-8")
            updated = re.sub(
                r"<title>.*?</title>",
                f"<title>{identity['displayName']}</title>",
                raw,
                count=1,
                flags=re.DOTALL,
            )
            _sync_text(root, idx, updated, check, changed)

    if wpkg_rel := sync_cfg.get("webPackageJson"):
        wpkg = root / str(wpkg_rel)
        if wpkg.is_file():
            data = json.loads(wpkg.read_text(encoding="utf-8"))
            data["name"] = f"{slug}-web"
            if version:
                data["version"] = version
            _sync_text(root, wpkg, json.dumps(data, indent=2, ensure_ascii=False) + "\n", check, changed)

    if spy_rel := sync_cfg.get("serverPyproject"):
        spy = root / str(spy_rel)
        if spy.is_file():
            raw = spy.read_text(encoding="utf-8")
            updated = re.sub(r'^name\s*=\s*"[^"]*"', f'name = "{slug}-server"', raw, count=1, flags=re.MULTILINE)
            if version:
                updated = re.sub(r'^version\s*=\s*"[^"]*"', f'version = "{version}"', updated, count=1, flags=re.MULTILINE)
            _sync_text(root, spy, updated, check, changed)

    for py_rel in sync_cfg.get("pythonVersionFiles") or []:
        py_path = root / str(py_rel)
        if py_path.is_file() and version:
            raw = py_path.read_text(encoding="utf-8")
            updated = re.sub(
                r'^(__version__\s*=\s*)["\'][^"\']*["\']',
                rf'\g<1>"{version}"',
                raw,
                count=1,
                flags=re.MULTILINE,
            )
            _sync_text(root, py_path, updated, check, changed)

    if strings_rel := sync_cfg.get("androidStringsFile"):
        sp = root / str(strings_rel)
        if sp.is_file():
            raw = sp.read_text(encoding="utf-8")
            updated = re.sub(
                r'(<string\s+name="app_name"\s+translatable="false">).*?(</string>)',
                rf'\g<1>{identity["displayName"]}\g<2>',
                raw,
                count=1,
            )
            _sync_text(root, sp, updated, check, changed)

    if ws_rel := sync_cfg.get("websiteConfig"):
        wp = root / str(ws_rel)
        if wp.is_file():
            raw = wp.read_text(encoding="utf-8")
            updates = {
                "title": str(identity["displayName"]),
                "url": str(identity["pagesUrl"]),
                "base_path": str(identity["pagesBasePath"]),
                "repo_url": str(identity["repoUrl"]),
            }
            if logo.get("targets", {}).get("docs") or logo.get("source"):
                updates["logo"] = str(logo["targets"].get("docs") or logo["source"])
            if identity["customDomain"]:
                updates["custom_domain"] = str(identity["customDomain"])
            _sync_text(root, wp, _update_yaml_block_fields(raw, "site", updates), check, changed)

    if rc_rel := sync_cfg.get("repoConfig"):
        rp = root / str(rc_rel)
        if rp.is_file() and identity["repoOwner"] and identity["repoName"]:
            raw = rp.read_text(encoding="utf-8")
            updated = re.sub(
                r"^(\s*owner:\s*).*$",
                rf'\g<1>{identity["repoOwner"]}',
                raw,
                count=1,
                flags=re.MULTILINE,
            )
            updated = re.sub(
                r"^(\s*repo_name:\s*).*$",
                rf'\g<1>{identity["repoName"]}',
                updated,
                count=1,
                flags=re.MULTILINE,
            )
            _sync_text(root, rp, updated, check, changed)

    if kt_rel := sync_cfg.get("kotlinDefaultsFile"):
        _sync_kotlin_defaults(root, root / str(kt_rel), identity, check, changed)

    for wf_rel in sync_cfg.get("workflowFiles") or []:
        wf = root / str(wf_rel)
        if wf.is_file():
            raw = wf.read_text(encoding="utf-8")
            _sync_text(root, wf, _replace_marked_workflow_lines(raw, identity), check, changed)


def sync_project_identity(
    root: Path,
    *,
    check: bool = False,
    icons: bool = True,
    metadata: bool = True,
) -> list[str]:
    """Run identity metadata & icon synchronization and return list of changed/drifted rel paths."""
    identity = resolve_identity(root)
    changed: list[str] = []
    if icons:
        _sync_icons(root, identity, check, changed)
    if metadata:
        _sync_metadata(root, identity, check, changed)
    return changed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Sync icons and metadata from app-identity.json.")
    parser.add_argument("--root", type=Path, default=Path("."), help="Repository root containing app-identity.json")
    parser.add_argument("--check", action="store_true", help="Exit 1 if any generated/synced file has drifted")
    parser.add_argument("--icons-only", action="store_true")
    parser.add_argument("--metadata-only", action="store_true")
    parser.add_argument("--no-icons", action="store_true")
    parser.add_argument("--website-public", type=Path, default=None, help="Emit real logo icons into Astro public dir")
    parser.add_argument("--json", action="store_true", help="Print JSON summary with changed paths")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    if args.website_public is not None:
        identity = resolve_identity(root)
        changed = sync_website_public_icons(root, identity, args.website_public.resolve(), check=args.check)
    else:
        do_icons = not (args.metadata_only or args.no_icons)
        do_metadata = not args.icons_only
        changed = sync_project_identity(root, check=args.check, icons=do_icons, metadata=do_metadata)

    if args.json:
        print(json.dumps({"ok": not (args.check and changed), "check": args.check, "changed": changed}))
    elif changed:
        verb = "DRIFT" if args.check else "SYNCED"
        for rel in changed:
            print(f"{verb}: {rel}")
    else:
        print("sync-project-identity: OK (no changes)")
    return 1 if (args.check and changed) else 0


if __name__ == "__main__":
    raise SystemExit(main())
