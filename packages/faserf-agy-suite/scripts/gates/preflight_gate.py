#!/usr/bin/env python3
"""Fast parallel tiered pre-commit / pre-push gate across @FaserF repositories.

Zero-config auto-detect by default; ``preflight:`` in ``.github/repo-config.yml``
is strictly optional for explicit overrides.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
import subprocess
import sys
import time
import tomllib
from dataclasses import dataclass
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

try:
    from scripts import gate_refs
    from scripts.preflight_builders import build_checks
    from scripts.repo_config import load_repo_config
except ImportError:
    import gate_refs  # type: ignore[import-not-found,no-redef]
    from preflight_builders import build_checks  # type: ignore[import-not-found,no-redef]
    from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]

DEFAULT_SKIP_HA_LIVE_PATHS = list(gate_refs.DEFAULT_SKIP_PATHS)


@dataclass
class CheckResult:
    name: str
    ok: bool
    duration_s: float
    output: str = ""
    skipped: bool = False


def load_preflight_config(repo_root: Path) -> dict[str, Any]:
    """Load optional ``preflight:`` mapping from repo-config.yml."""
    raw = load_repo_config(repo_root)
    pf = raw.get("preflight")
    return pf if isinstance(pf, dict) else {}


def get_changed_files(
    repo_root: Path, base: str | None = None, *, staged_only: bool = False
) -> list[str]:
    files, _, _, _ = gate_refs.changed_files_for_push(
        repo_root, None, base, staged_only=staged_only
    )
    return files


def should_skip_ha_live(paths: list[str], patterns: list[str] | None = None) -> bool:
    return gate_refs.all_paths_match(paths, patterns or DEFAULT_SKIP_HA_LIVE_PATHS)


def _check_json_toml_files(repo_root: Path, files: list[str]) -> CheckResult:
    t0 = time.monotonic()
    errs: list[str] = []
    for rel in files:
        p = repo_root / rel
        if not p.is_file():
            continue
        try:
            if rel.endswith(".json"):
                json.loads(p.read_text(encoding="utf-8"))
            elif rel.endswith(".toml"):
                with p.open("rb") as fh:
                    tomllib.load(fh)
        except (OSError, ValueError) as exc:
            errs.append(f"{rel}: {exc}")
    return CheckResult(
        "json-toml", not errs, time.monotonic() - t0, "\n".join(errs)[:1200]
    )


def _run_check(name: str, cmd: list[str], cwd: Path) -> CheckResult:
    t0 = time.monotonic()
    res = subprocess.run(
        cmd,
        cwd=cwd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    out = ((res.stdout or "") + "\n" + (res.stderr or "")).strip()
    return CheckResult(
        name=name,
        ok=res.returncode == 0,
        duration_s=time.monotonic() - t0,
        output=out[:1200],
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fast parallel tiered git gate.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base", default=None)
    parser.add_argument(
        "--tier", choices=["pre-commit", "pre-push", "all"], default="all"
    )
    parser.add_argument("--staged", action="store_true")
    parser.add_argument(
        "--stdin", action="store_true", help="Read git pre-push ref lines from stdin."
    )
    parser.add_argument(
        "--write-stamp",
        action="store_true",
        help="Write staged tree SHA12 stamp on PASS.",
    )
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--fix", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--check-skip-ha-live", action="store_true")
    args = parser.parse_args(argv)

    if os.environ.get("FASERF_SKIP_PREFLIGHT") == "1":
        print("preflight_gate: SKIPPED via FASERF_SKIP_PREFLIGHT=1 (stamp NOT written)")
        return 0

    root = Path(args.repo_root).resolve()
    cfg = load_preflight_config(root)
    if cfg.get("enabled") is False:
        print("preflight_gate: disabled via repo config.")
        return 0

    push_refs = gate_refs.parse_prepush_stdin(sys.stdin.read()) if args.stdin else None
    if args.all:
        changed, diff_base, all_deletes, has_vtag = [], None, False, False
    else:
        changed, diff_base, all_deletes, has_vtag = gate_refs.changed_files_for_push(
            root, push_refs, args.base, staged_only=args.staged
        )
    if all_deletes:
        print("preflight_gate: PASS (branch/tag deletion only)")
        return 0
    if args.check_skip_ha_live:
        pats = cfg.get("skip_ha_live_paths")
        skip = should_skip_ha_live(changed, pats if isinstance(pats, list) else None)
        print("skip_ha_live=true" if skip else "skip_ha_live=false")
        return 0 if skip else 1

    skip_pats = cfg.get("skip_paths") or cfg.get("skip_ha_live_paths")
    if (
        args.tier == "pre-push"
        and not args.all
        and not has_vtag
        and gate_refs.all_paths_match(
            changed, skip_pats if isinstance(skip_pats, list) else None
        )
    ):
        print("preflight_gate: PASS (docs/lockfiles/tests-only push)")
        return 0

    trailer_ok = (args.tier == "pre-push") and gate_refs.head_has_verified_trailer(root)
    skip_notes: list[str] = []
    tasks = build_checks(
        root,
        changed,
        run_all=args.all,
        fix=args.fix,
        cfg=cfg,
        tier=args.tier,
        staged_only=args.staged,
        diff_base=diff_base,
        has_version_tag=has_vtag,
        skip_notes=skip_notes,
        trailer_verified=trailer_ok,
    )
    if args.dry_run:
        if trailer_ok:
            print(
                "[INFO] HEAD carries verified Preflight-Gate trailer; skipping duplicate pre-commit checks."
            )
        for note in skip_notes:
            print(f"[SKIP] {note}")
        for name, cmd in tasks:
            print(f"[DRY-RUN] {name}: {' '.join(cmd)}")
        return 0
    if not tasks:
        if args.write_stamp and args.staged:
            gate_refs.write_preflight_stamp(root)
        for note in skip_notes:
            print(f"[SKIP] {note}")
        print(f"PASS: no applicable checks for {args.tier}.")
        return 0

    t_start = time.monotonic()
    results: list[CheckResult] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(len(tasks), 6)) as pool:
        futs = {}
        for name, cmd in tasks:
            if cmd and cmd[0] == "__internal_json_toml__":
                futs[pool.submit(_check_json_toml_files, root, cmd[1:])] = name
            else:
                futs[pool.submit(_run_check, name, cmd, root)] = name
        for fut in concurrent.futures.as_completed(futs):
            results.append(fut.result())
    results.sort(key=lambda r: r.name)
    total_s = time.monotonic() - t_start

    failed = 0
    print(f"Preflight Gate [{args.tier}] ({len(results)} checks, {total_s:.2f}s):")
    for note in skip_notes:
        print(f"  [SKIP] {note}")
    for r in results:
        tag = "PASS" if r.ok else "FAIL"
        print(f"  [{tag}] {r.name:<17} {r.duration_s:.2f}s")
        if not r.ok:
            failed += 1
            if r.output:
                print("    " + r.output.replace("\n", "\n    "))
    if failed == 0 and args.write_stamp and args.staged:
        tree12 = gate_refs.write_preflight_stamp(root)
        if tree12:
            print(f"  [STAMP] Preflight-Gate ready ({tree12})")
    return 1 if failed else 0


__all__ = [
    "CheckResult",
    "DEFAULT_SKIP_HA_LIVE_PATHS",
    "build_checks",
    "get_changed_files",
    "load_preflight_config",
    "main",
    "should_skip_ha_live",
]

if __name__ == "__main__":
    raise SystemExit(main())
