# SPDX-License-Identifier: MIT
"""Headless CLI for faserf-packaging-core (``faserf-switchcraft``)."""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any

from faserf_packaging.analyzers import (
    ArchiveInspector,
    ExeAnalyzer,
    MacOsAnalyzer,
    MsiAnalyzer,
    MsixAnalyzer,
    check_file_integrity,
    explain_switches,
)
from faserf_packaging.clients.gist_sync import GistSyncClient
from faserf_packaging.clients.winget_client import (
    WingetClient,
    build_winget_export_json,
)
from faserf_packaging.generators import (
    generate_intune_ps1,
    generate_macos_install_sh,
    generate_psadt_v4_script,
    generate_windows_sandbox_wsb,
    generate_winget_manifests,
)
from faserf_packaging.models import MacOsMetadata
from faserf_packaging.packers import build_intunewin


def _emit(data: Any, as_json: bool) -> None:
    if as_json:
        print(json.dumps(data, indent=2, ensure_ascii=False))
    elif isinstance(data, str):
        print(data)
    else:
        print(json.dumps(data, indent=2, ensure_ascii=False))


def _cmd_analyze(args: argparse.Namespace) -> int:
    path = Path(args.file)
    integrity = check_file_integrity(path)
    suffix = path.suffix.lower()
    if suffix == ".msi":
        result = MsiAnalyzer().analyze(path).to_analysis().to_dict()
    elif suffix in {".msix", ".appx", ".msixbundle", ".appxbundle"}:
        result = MsixAnalyzer().analyze(path).to_analysis().to_dict()
    elif suffix in {".pkg", ".dmg", ".ipa"}:
        result = MacOsAnalyzer().analyze(path).to_analysis().to_dict()
    elif suffix in {".zip", ".7z"}:
        insp = ArchiveInspector().inspect(path)
        result = {"archive_format": insp.archive_format, "entries": insp.entries, "nested_findings": [n.to_dict() for n in insp.nested_findings]}
    else:
        result = ExeAnalyzer().analyze(path).to_dict()
    result["is_corrupted"] = integrity["is_corrupted"] or result.get("is_corrupted", False)
    result["corruption_reason"] = integrity["corruption_reason"] or result.get("corruption_reason")
    result["switch_explanations"] = explain_switches(
        result.get("install_switches") or [],
        str(result.get("installer_type") or ""),
    )
    _emit(result, args.json)
    return 0


def _cmd_intunewin(args: argparse.Namespace) -> int:
    pkg = build_intunewin(args.source_dir, args.setup_file, args.output_dir, package_name=args.name)
    _emit(
        {
            "output_path": pkg.output_path,
            "setup_file": pkg.setup_file,
            "package_name": pkg.package_name,
            "unencrypted_content_size": pkg.unencrypted_content_size,
            "encrypted_size": pkg.encrypted_size,
        },
        args.json,
    )
    return 0


def _cmd_generate(args: argparse.Namespace) -> int:
    kind = args.kind
    name = args.name or "App"
    setup_file = args.setup_file or "setup.exe"
    switches = args.switches or []
    if kind == "ps":
        out = generate_intune_ps1(
            app_name=name,
            installer_file=setup_file,
            install_args=" ".join(switches),
            publisher=args.publisher or "Vendor",
            version=args.version or "1.0.0",
        )
    elif kind == "psadt":
        out = generate_psadt_v4_script(
            app_vendor=args.publisher or "Vendor",
            app_name=name,
            app_version=args.version or "1.0.0",
            installer_file=setup_file,
            install_args=" ".join(switches),
        )
    elif kind == "macos":
        meta = MacOsMetadata(file_path=setup_file, package_kind="pkg", product_name=name, product_version=args.version or "1.0.0")
        out = generate_macos_install_sh(meta)
    elif kind == "wsb":
        host_dir = args.source_dir or "C:\\Packages"
        out = generate_windows_sandbox_wsb(
            mapped_folders=[{"host_folder": host_dir, "read_only": not args.writable}],
            logon_command=f"C:\\Users\\WDAGUtilityAccount\\Desktop\\{Path(host_dir).name}\\{setup_file}",
            default_read_only=not args.writable,
        )
    elif kind == "winget":
        bundle = generate_winget_manifests(
            package_identifier=args.package_id or f"Vendor.{name}",
            package_version=args.version or "1.0.0",
            publisher=args.publisher or "Vendor",
            package_name=name,
            installers=[],
        )
        out = bundle.files
    else:
        print(f"Unsupported generator kind: {kind}", file=sys.stderr)
        return 2
    _emit(out, args.json)
    return 0


def _cmd_winget(args: argparse.Namespace) -> int:
    if args.action == "export":
        _emit(build_winget_export_json(args.ids), args.json)
        return 0
    pkgs = WingetClient().search_packages(args.query, take=args.take)
    payload = [
        {
            "id": p.package_identifier,
            "name": p.name,
            "publisher": p.publisher,
            "version": p.latest_version,
            "source": p.source,
            "installers": p.installers,
        }
        for p in pkgs
    ]
    _emit(payload, args.json)
    return 0


def _cmd_gist(args: argparse.Namespace) -> int:
    token = os.getenv("GITHUB_GIST_TOKEN", "").strip()
    if not token:
        print("GITHUB_GIST_TOKEN environment variable is required", file=sys.stderr)
        return 2
    client = GistSyncClient()
    if args.action == "push":
        data = json.loads(Path(args.file).read_text(encoding="utf-8"))
        _emit(client.push_snapshot(token, data, gist_id=args.gist_id), args.json)
    else:
        _emit(client.pull_snapshot(token, gist_id=args.gist_id), args.json)
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="faserf-switchcraft", description="Headless SwitchCraft packaging CLI")
    parser.add_argument("--json", action="store_true", help="Output structured JSON")
    sub = parser.add_subparsers(dest="command", required=True)

    p_analyze = sub.add_parser("analyze", help="Analyze an installer binary or archive")
    p_analyze.add_argument("file")
    p_analyze.set_defaults(func=_cmd_analyze)

    p_iw = sub.add_parser("intunewin", help="Build a pure-Python .intunewin archive")
    p_iw.add_argument("source_dir")
    p_iw.add_argument("setup_file")
    p_iw.add_argument("output_dir")
    p_iw.add_argument("--name", default=None)
    p_iw.set_defaults(func=_cmd_intunewin)

    p_gen = sub.add_parser("generate", help="Generate packaging scripts or manifests")
    p_gen.add_argument("kind", choices=["ps", "psadt", "macos", "wsb", "winget"])
    p_gen.add_argument("--name", default="App")
    p_gen.add_argument("--setup-file", default="setup.exe")
    p_gen.add_argument("--switch", dest="switches", action="append", default=[])
    p_gen.add_argument("--source-dir", default=None)
    p_gen.add_argument("--writable", action="store_true")
    p_gen.add_argument("--package-id", default=None)
    p_gen.add_argument("--version", default="1.0.0")
    p_gen.add_argument("--publisher", default="Vendor")
    p_gen.set_defaults(func=_cmd_generate)

    p_wg = sub.add_parser("winget", help="Search Winget or build winget import JSON")
    wg_sub = p_wg.add_subparsers(dest="action", required=True)
    wg_search = wg_sub.add_parser("search")
    wg_search.add_argument("query")
    wg_search.add_argument("--take", type=int, default=10)
    wg_export = wg_sub.add_parser("export")
    wg_export.add_argument("ids", nargs="+")
    p_wg.set_defaults(func=_cmd_winget)

    p_gist = sub.add_parser("gist", help="Push/pull redacted SwitchCraft snapshots to GitHub Gist")
    p_gist.add_argument("action", choices=["push", "pull"])
    p_gist.add_argument("--file", default="snapshot.json")
    p_gist.add_argument("--gist-id", default=None)
    p_gist.set_defaults(func=_cmd_gist)

    p_exp = sub.add_parser("explain-switches", help="Explain installer CLI flags")
    p_exp.add_argument("flags", nargs="+")
    p_exp.add_argument("--engine", default="")
    p_exp.set_defaults(func=lambda a: (_emit(explain_switches(a.flags, a.engine), a.json), 0)[1])
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
