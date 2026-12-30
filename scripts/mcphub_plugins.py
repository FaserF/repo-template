#!/usr/bin/env python3
"""MCPHub-ready custom connector plugin validator, catalog builder, packer, and deployer.

Zero external dependencies (Python 3.14+ stdlib only).

Usage:
  python3 scripts/mcphub_plugins.py validate <plugins_dir>
  python3 scripts/mcphub_plugins.py build-catalog <plugins_dir> [--out <catalog.json>]
  python3 scripts/mcphub_plugins.py pack <plugins_dir> [--out <dist_dir>] [--version <ver>]
  python3 scripts/mcphub_plugins.py align-version <plugins_dir> <version>
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import re
import sys
import tarfile
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

MANIFEST_NAME = "mcphub-plugin.json"
REQUIRED_FIELDS = ("name", "version", "description", "transport", "runtime", "entry")
VALID_TRANSPORTS = frozenset({"stdio", "streamable-http", "sse", "openapi"})
VALID_RUNTIMES = frozenset({"node", "python", "binary", "http"})
SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+(?:[-+.\w]+)?$")

_SECRET_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("private-key", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
    ("github-pat", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}\b")),
    ("tavily-key", re.compile(r"\btvly-(?:dev|prod)-[A-Za-z0-9_-]{16,}\b")),
    ("sk-token", re.compile(r"\bsk-[A-Za-z0-9_-]{24,}\b")),
    ("private-domain", re.compile(r"\bfabiseitz\.de\b", re.IGNORECASE)),
    ("tailscale-ip", re.compile(r"\b100\.64\.\d{1,3}\.\d{1,3}\b")),
)


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def discover_plugins(plugins_dir: Path) -> list[Path]:
    """Return sorted plugin directories containing ``mcphub-plugin.json``."""
    if not plugins_dir.is_dir():
        return []
    return sorted(
        p.parent for p in plugins_dir.glob(f"*/{MANIFEST_NAME}") if p.is_file()
    )


def load_manifest(plugin_dir: Path) -> dict[str, Any]:
    data = json.loads((plugin_dir / MANIFEST_NAME).read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"{plugin_dir.name}/{MANIFEST_NAME} must be a JSON object")
    return data


def _scan_text_for_leaks(path: Path, allow_private: bool) -> list[str]:
    findings: list[str] = []
    if path.suffix.lower() not in {
        ".js",
        ".mjs",
        ".cjs",
        ".py",
        ".json",
        ".md",
        ".yaml",
        ".yml",
    }:
        return findings
    try:
        text = path.read_text(encoding="utf-8")
    except UnicodeDecodeError:
        return [f"{path.name}: invalid UTF-8 encoding"]
    for label, pattern in _SECRET_PATTERNS:
        if allow_private and label in {"private-domain", "tailscale-ip"}:
            continue
        if pattern.search(text):
            findings.append(f"{path.name}: matched forbidden pattern '{label}'")
    return findings


def validate_plugin(plugin_dir: Path, *, allow_private: bool = False) -> list[str]:
    """Validate a single MCPHub plugin directory. Returns list of error strings."""
    errors: list[str] = []
    manifest_path = plugin_dir / MANIFEST_NAME
    if not manifest_path.is_file():
        return [f"{plugin_dir.name}: missing {MANIFEST_NAME}"]
    try:
        manifest = load_manifest(plugin_dir)
    except (json.JSONDecodeError, ValueError, UnicodeDecodeError) as exc:
        return [f"{plugin_dir.name}: invalid manifest: {exc}"]

    for field in REQUIRED_FIELDS:
        val = manifest.get(field)
        if not isinstance(val, str) or not val.strip():
            errors.append(f"{plugin_dir.name}: missing or empty '{field}'")

    version = str(manifest.get("version", ""))
    if version and not SEMVER_RE.match(version):
        errors.append(f"{plugin_dir.name}: invalid semver '{version}'")

    transport = str(manifest.get("transport", ""))
    if transport and transport not in VALID_TRANSPORTS:
        errors.append(f"{plugin_dir.name}: invalid transport '{transport}'")

    runtime = str(manifest.get("runtime", ""))
    if runtime and runtime not in VALID_RUNTIMES:
        errors.append(f"{plugin_dir.name}: invalid runtime '{runtime}'")

    entry = str(manifest.get("entry", ""))
    if transport == "stdio" and entry:
        entry_path = plugin_dir / entry
        if not entry_path.is_file():
            errors.append(f"{plugin_dir.name}: missing entry file '{entry}'")

    env_cfg = manifest.get("env")
    if env_cfg is not None:
        if not isinstance(env_cfg, dict):
            errors.append(
                f"{plugin_dir.name}: 'env' must be an object with required/optional lists"
            )
        else:
            for key in ("required", "optional"):
                vals = env_cfg.get(key)
                if vals is not None and not (
                    isinstance(vals, list) and all(isinstance(v, str) for v in vals)
                ):
                    errors.append(
                        f"{plugin_dir.name}: 'env.{key}' must be a list of strings"
                    )

    for item in sorted(plugin_dir.rglob("*")):
        if item.is_file() and "node_modules" not in item.parts:
            errors.extend(_scan_text_for_leaks(item, allow_private=allow_private))
    return errors


def validate_all(
    plugins_dir: Path, *, allow_private: bool = False
) -> tuple[int, list[str]]:
    """Validate every plugin under ``plugins_dir``. Returns ``(count, errors)``."""
    plugins = discover_plugins(plugins_dir)
    if not plugins:
        return 0, [f"No plugins found under {plugins_dir}"]
    all_errors: list[str] = []
    for pdir in plugins:
        all_errors.extend(validate_plugin(pdir, allow_private=allow_private))
    return len(plugins), all_errors


def align_versions(plugins_dir: Path, version: str) -> int:
    """Update ``version`` in all plugin manifests and ``catalog.json``."""
    clean = version.lstrip("v").strip()
    if not SEMVER_RE.match(clean):
        raise ValueError(f"Invalid semver version: {version!r}")
    updated = 0
    for pdir in discover_plugins(plugins_dir):
        mpath = pdir / MANIFEST_NAME
        data = load_manifest(pdir)
        if data.get("version") != clean:
            data["version"] = clean
            mpath.write_text(
                json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
            )
            updated += 1
    return updated


def build_catalog(plugins_dir: Path, *, out_path: Path | None = None) -> dict[str, Any]:
    """Build a unified MCPHub plugin catalog combining custom plugins + store catalog."""
    custom_entries: list[dict[str, Any]] = []
    for pdir in discover_plugins(plugins_dir):
        data = load_manifest(pdir)
        custom_entries.append(
            {
                "name": data["name"],
                "version": data["version"],
                "description": data["description"],
                "transport": data["transport"],
                "runtime": data["runtime"],
                "entry": data["entry"],
                "path": pdir.name,
                "tags": data.get("tags", []),
                "category": data.get("category", "general"),
                "env": data.get("env", {"required": [], "optional": []}),
                "infisical_keys": data.get("infisical_keys", []),
                "enabled_by_default": data.get("enabled_by_default", True),
            }
        )

    store_file = plugins_dir / "store-connectors.json"
    store_entries: list[dict[str, Any]] = []
    if store_file.is_file():
        loaded = json.loads(store_file.read_text(encoding="utf-8"))
        if isinstance(loaded, list):
            store_entries = loaded
        elif isinstance(loaded, dict) and isinstance(loaded.get("connectors"), list):
            store_entries = loaded["connectors"]

    catalog = {
        "schema_version": 1,
        "custom_count": len(custom_entries),
        "store_count": len(store_entries),
        "plugins": custom_entries,
        "store_connectors": store_entries,
    }
    if out_path is not None:
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(
            json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
    return catalog


def _add_file_deterministic(tf: tarfile.TarFile, src: Path, arcname: str) -> None:
    data = src.read_bytes()
    info = tarfile.TarInfo(name=arcname)
    info.size = len(data)
    info.mtime = 0
    info.uid = 0
    info.gid = 0
    info.uname = ""
    info.gname = ""
    info.mode = 0o755 if src.suffix in {".sh"} else 0o644
    tf.addfile(info, io.BytesIO(data))


def pack_plugins(
    plugins_dir: Path,
    out_dir: Path,
    *,
    version: str | None = None,
) -> dict[str, Any]:
    """Pack each plugin and a combined bundle deterministically with SHA256SUMS."""
    out_dir.mkdir(parents=True, exist_ok=True)
    plugins = discover_plugins(plugins_dir)
    bundle_ver = (version or "").lstrip("v").strip() or "0.0.0"
    artifacts: list[Path] = []

    for pdir in plugins:
        manifest = load_manifest(pdir)
        pver = bundle_ver if version else str(manifest["version"])
        tar_path = out_dir / f"{manifest['name']}-{pver}.tar.gz"
        with tarfile.open(tar_path, "w:gz", format=tarfile.USTAR_FORMAT) as tf:
            for item in sorted(pdir.rglob("*")):
                if item.is_file() and "node_modules" not in item.parts:
                    rel = item.relative_to(pdir).as_posix()
                    _add_file_deterministic(tf, item, f"{manifest['name']}/{rel}")
        artifacts.append(tar_path)

    catalog_path = out_dir / "catalog.json"
    build_catalog(plugins_dir, out_path=catalog_path)
    artifacts.append(catalog_path)

    bundle_path = out_dir / f"mcphub-plugins-bundle-{bundle_ver}.tar.gz"
    with tarfile.open(bundle_path, "w:gz", format=tarfile.USTAR_FORMAT) as tf:
        for pdir in plugins:
            for item in sorted(pdir.rglob("*")):
                if item.is_file() and "node_modules" not in item.parts:
                    rel = item.relative_to(plugins_dir).as_posix()
                    _add_file_deterministic(tf, item, rel)
        _add_file_deterministic(tf, catalog_path, "catalog.json")
    artifacts.append(bundle_path)

    sums_path = out_dir / "SHA256SUMS"
    sum_lines = [
        f"{_sha256_file(art)}  {art.name}"
        for art in sorted(artifacts, key=lambda p: p.name)
    ]
    sums_path.write_text("\n".join(sum_lines) + "\n", encoding="utf-8")
    artifacts.append(sums_path)

    return {
        "plugin_count": len(plugins),
        "bundle": str(bundle_path),
        "catalog": str(catalog_path),
        "checksums": str(sums_path),
        "files": [str(a) for a in sorted(artifacts, key=lambda p: p.name)],
    }


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="MCPHub custom plugin validator & packer"
    )
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_val = sub.add_parser(
        "validate", help="Validate all mcphub-plugin.json manifests and scan for leaks"
    )
    p_val.add_argument("plugins_dir", type=Path)
    p_val.add_argument("--allow-private", action="store_true")

    p_cat = sub.add_parser("build-catalog", help="Generate unified catalog.json")
    p_cat.add_argument("plugins_dir", type=Path)
    p_cat.add_argument("--out", type=Path, default=None)

    p_pack = sub.add_parser(
        "pack",
        help="Pack per-plugin tarballs, unified bundle, catalog.json, SHA256SUMS",
    )
    p_pack.add_argument("plugins_dir", type=Path)
    p_pack.add_argument("--out", type=Path, default=Path("dist_mcphub"))
    p_pack.add_argument("--version", default=None)

    p_align = sub.add_parser(
        "align-version", help="Align version across all plugin manifests"
    )
    p_align.add_argument("plugins_dir", type=Path)
    p_align.add_argument("version")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)
    if args.cmd == "validate":
        count, errors = validate_all(args.plugins_dir, allow_private=args.allow_private)
        if errors:
            for err in errors:
                print(f"::error::{err}", file=sys.stderr)
            return 1
        print(f"Validated {count} MCPHub plugin(s) cleanly.")
        return 0
    if args.cmd == "build-catalog":
        out = args.out or (args.plugins_dir / "catalog.json")
        catalog = build_catalog(args.plugins_dir, out_path=out)
        print(
            f"Wrote {out} ({catalog['custom_count']} custom, {catalog['store_count']} store)."
        )
        return 0
    if args.cmd == "pack":
        count, errors = validate_all(args.plugins_dir)
        if errors:
            for err in errors:
                print(f"::error::{err}", file=sys.stderr)
            return 1
        summary = pack_plugins(args.plugins_dir, args.out, version=args.version)
        print(f"Packed {count} plugin(s) -> {summary['bundle']}")
        return 0
    if args.cmd == "align-version":
        updated = align_versions(args.plugins_dir, args.version)
        print(f"Aligned {updated} plugin manifest(s) to {args.version}.")
        return 0
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
