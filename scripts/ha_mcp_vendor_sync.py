#!/usr/bin/env python3
"""Centralized check and vendor-sync helper for Home Assistant MCP server modules."""

from __future__ import annotations

import argparse
import shutil
import sys
from pathlib import Path

__version__ = "12.6.10"

_TEMPLATE_ROOT = Path(__file__).resolve().parent.parent
CANONICAL_MCP_CORE = (
    _TEMPLATE_ROOT
    / "packages"
    / "faserf-update-core"
    / "src"
    / "faserf_update_core"
    / "mcp_core.py"
)
CANONICAL_MCP_SERVER_BASE = (
    _TEMPLATE_ROOT
    / "packages"
    / "faserf-ha-templates"
    / "src"
    / "faserf_ha_templates"
    / "mcp_server_base.py"
)


def check_ha_mcp_vendoring(comp_dir: Path, rel_prefix: str) -> list[str]:
    """Verify HA integrations with mcp_server.py vendor mcp_core.py and mcp_server_base.py.

    Vendoring is mandatory even when faserf-ha-templates is listed in manifest.json,
    because pinned wheel releases may predate MCP module additions.
    """
    mcp_server_path = comp_dir / "mcp_server.py"
    if not mcp_server_path.is_file():
        return []

    errors: list[str] = []
    for fname in ("mcp_core.py", "mcp_server_base.py"):
        if not (comp_dir / fname).is_file():
            errors.append(
                f"{rel_prefix}/{fname}: missing vendored MCP module required by mcp_server.py "
                "(run scripts/ha_mcp_vendor_sync.py --sync <repo>)"
            )

    text = mcp_server_path.read_text(encoding="utf-8", errors="ignore")
    if "async_register_ha_mcp_view = None" in text:
        errors.append(
            f"{rel_prefix}/mcp_server.py: silently disables MCP via 'async_register_ha_mcp_view = None'; "
            "use relative fallback imports from .mcp_core and .mcp_server_base"
        )
    return errors


def _discover_component_dirs(repo_dir: Path) -> list[Path]:
    cc_root = repo_dir / "custom_components"
    if not cc_root.is_dir():
        return []
    return [
        child
        for child in sorted(cc_root.iterdir())
        if child.is_dir() and (child / "mcp_server.py").is_file()
    ]


def sync_repo(repo_dir: Path, *, check_only: bool = False) -> list[str]:
    """Sync canonical mcp_core.py and mcp_server_base.py into an HA repo."""
    actions: list[str] = []
    comp_dirs = _discover_component_dirs(repo_dir)
    if not comp_dirs:
        return actions
    sources = {
        "mcp_core.py": CANONICAL_MCP_CORE,
        "mcp_server_base.py": CANONICAL_MCP_SERVER_BASE,
    }
    for name, src in sources.items():
        if not src.is_file():
            raise FileNotFoundError(f"Canonical template file missing: {src}")
        src_bytes = src.read_bytes()
        for comp_dir in comp_dirs:
            dst = comp_dir / name
            if dst.is_file() and dst.read_bytes() == src_bytes:
                continue
            rel = dst.relative_to(repo_dir)
            if check_only:
                actions.append(f"DRIFT {repo_dir.name}/{rel}")
            else:
                shutil.copy2(src, dst)
                actions.append(f"SYNCED {repo_dir.name}/{rel}")
    return actions


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--sync", nargs="+", type=Path, help="Sync canonical MCP modules into repo(s)")
    mode.add_argument("--check", nargs="+", type=Path, help="Check vendored MCP modules in repo(s)")
    args = parser.parse_args(argv)

    targets = args.sync or args.check
    failed = False
    for repo in targets:
        repo_path = repo.resolve()
        if not repo_path.is_dir():
            print(f"ERROR: directory not found: {repo_path}", file=sys.stderr)
            failed = True
            continue
        for line in sync_repo(repo_path, check_only=bool(args.check)):
            print(line)
            if args.check:
                failed = True
        for comp_dir in _discover_component_dirs(repo_path):
            rel = comp_dir.relative_to(repo_path).as_posix()
            for err in check_ha_mcp_vendoring(comp_dir, rel):
                print(f"ERROR: {err}", file=sys.stderr)
                failed = True
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
