#!/usr/bin/env python3
"""Synchronize canonical gate scripts from scripts/ into packages/faserf-agy-suite/scripts/gates/."""

from __future__ import annotations

import argparse
import difflib
import shutil
import stat
import sys
from pathlib import Path

__version__ = "12.6.10"

GATE_FILES: tuple[str, ...] = (
    "repo_config.py",
    "gate_refs.py",
    "preflight_builders.py",
    "preflight_gate.py",
    "prepush_planners.py",
    "prepush_compile_gate.py",
    "install_git_hooks.py",
    "check_preflight_trailer.py",
    "ci_affected_gradle.py",
    "check_encoding.py",
    "check_file_line_limit.py",
    "check_private_data.py",
    "check_python_hygiene.py",
    "check_docs_quality.py",
    "check_ha_integration.py",
    "check_i18n.py",
    "i18n_formats.py",
    "i18n_formats_addons.py",
    "i18n_code_scan.py",
    "check_kotlin_safety.py",
    "kotlin_safety_rules.py",
    "check_compose_ui_hygiene.py",
    "check_dockerfile_hygiene.py",
)

REPO_ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "scripts"
DST_DIR = REPO_ROOT / "packages" / "faserf-agy-suite" / "scripts" / "gates"


def _sync_one(src: Path, dst: Path, *, check_only: bool) -> tuple[str, str]:
    """Compare or copy one gate file. Returns (status, detail)."""
    if not src.is_file():
        return "missing-src", f"Missing source file: {src}"
    src_bytes = src.read_bytes()
    if dst.is_file() and dst.read_bytes() == src_bytes:
        return "ok", ""
    if check_only:
        if not dst.is_file():
            return "drift", f"Missing target file: {dst.relative_to(REPO_ROOT)}"
        diff = list(
            difflib.unified_diff(
                dst.read_text(encoding="utf-8", errors="replace").splitlines(),
                src.read_text(encoding="utf-8", errors="replace").splitlines(),
                fromfile=str(dst.relative_to(REPO_ROOT)),
                tofile=str(src.relative_to(REPO_ROOT)),
                lineterm="",
                n=1,
            )
        )
        preview = "\n".join(diff[:12])
        return "drift", preview
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dst)
    mode = src.stat().st_mode
    if mode & stat.S_IXUSR:
        dst.chmod(dst.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    return "synced", str(dst.relative_to(REPO_ROOT))


def sync_all(
    src_dir: Path = SRC_DIR,
    dst_dir: Path = DST_DIR,
    *,
    check_only: bool = False,
) -> tuple[int, list[str]]:
    """Sync or verify all canonical gate files. Returns (exit_code, messages)."""
    msgs: list[str] = []
    errors = 0
    synced = 0
    for name in GATE_FILES:
        status, detail = _sync_one(
            src_dir / name, dst_dir / name, check_only=check_only
        )
        if status == "ok":
            continue
        if status == "synced":
            synced += 1
            msgs.append(f"[SYNC] {detail}")
        elif status == "drift":
            errors += 1
            msgs.append(f"[DRIFT] {name}\n{detail}")
        else:
            errors += 1
            msgs.append(f"[ERROR] {detail}")
    if check_only:
        if errors == 0:
            msgs.append(f"OK: {len(GATE_FILES)} gate scripts in sync.")
            return 0, msgs
        msgs.append(
            f"FAILED: {errors} gate script(s) out of sync. Run: python3 scripts/sync_gates.py"
        )
        return 1, msgs
    if errors:
        msgs.append(f"FAILED: {errors} missing source script(s).")
        return 1, msgs
    msgs.append(f"OK: synced {synced} file(s); {len(GATE_FILES)} gate scripts tracked.")
    return 0, msgs


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check", action="store_true", help="Fail if any gate copy has drifted."
    )
    parser.add_argument("--src", type=Path, default=SRC_DIR)
    parser.add_argument("--dst", type=Path, default=DST_DIR)
    parser.add_argument("--version", action="version", version=__version__)
    args = parser.parse_args(argv)
    rc, msgs = sync_all(args.src, args.dst, check_only=args.check)
    stream = sys.stderr if rc != 0 else sys.stdout
    for msg in msgs:
        print(msg, file=stream)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
