#!/usr/bin/env python3
"""Unified lockstep-on-change release scoping for FaserF/repo-template monorepo."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any

__version__ = "12.6.10"


@dataclass(frozen=True)
class PackageScope:
    """Publishable sub-package path prefixes and version manifest files."""

    name: str
    prefixes: tuple[str, ...]
    version_files: tuple[str, ...]


MONOREPO_SCOPES: tuple[PackageScope, ...] = (
    PackageScope(
        name="agy_suite",
        prefixes=("packages/faserf-agy-suite/",),
        version_files=(
            "packages/faserf-agy-suite/plugin.json",
            "packages/faserf-agy-suite/scripts/config_store.py",
        ),
    ),
    PackageScope(
        name="ha_templates",
        prefixes=("packages/faserf-ha-templates/",),
        version_files=("packages/faserf-ha-templates/pyproject.toml",),
    ),
    PackageScope(
        name="addon_sdk",
        prefixes=("packages/faserf-addon-sdk/",),
        version_files=("packages/faserf-addon-sdk/pyproject.toml",),
    ),
    PackageScope(
        name="scrum_core",
        prefixes=("packages/faserf-scrum-core/",),
        version_files=("packages/faserf-scrum-core/pyproject.toml",),
    ),
    PackageScope(
        name="ai_core",
        prefixes=("packages/faserf-ai-core/",),
        version_files=("packages/faserf-ai-core/pyproject.toml",),
    ),
    PackageScope(
        name="update_core",
        prefixes=("packages/faserf-update-core/",),
        version_files=("packages/faserf-update-core/pyproject.toml",),
    ),
    PackageScope(
        name="ctl",
        prefixes=("packages/faserf-ctl/",),
        version_files=("packages/faserf-ctl/pyproject.toml",),
    ),
    PackageScope(
        name="jellyfin_common",
        prefixes=("packages/FaserF.Jellyfin.Common/",),
        version_files=("packages/FaserF.Jellyfin.Common/FaserF.Jellyfin.Common.csproj",),
    ),
    PackageScope(
        name="desktop_packages",
        prefixes=("desktop-packages/",),
        version_files=(),
    ),
    PackageScope(
        name="frontend_packages",
        prefixes=("frontend-template/",),
        version_files=(),
    ),
    PackageScope(
        name="android_packages",
        prefixes=("android-packages/",),
        version_files=(),
    ),
    PackageScope(
        name="go_packages",
        prefixes=("go/",),
        version_files=(),
    ),
)

_SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.-]+)?$")


def detect_changed_scopes(changed_files: list[str]) -> dict[str, bool]:
    """Return a mapping of scope name -> True if any changed file touches it."""
    norm = [f.replace("\\", "/").lstrip("./") for f in changed_files if f.strip()]
    return {
        scope.name: any(f.startswith(prefix) for f in norm for prefix in scope.prefixes)
        for scope in MONOREPO_SCOPES
    }


def _stamp_file_version(path: Path, new_version: str) -> bool:
    if not path.is_file():
        return False
    text = path.read_text(encoding="utf-8")
    updated = text
    if path.suffix == ".json":
        updated = re.sub(
            r'("version"\s*:\s*")[^"]+(")',
            rf"\g<1>{new_version}\2",
            text,
            count=1,
        )
    elif path.suffix == ".py":
        updated = re.sub(
            r'("version"\s*:\s*")[^"]+(")',
            rf"\g<1>{new_version}\2",
            text,
            count=1,
        )
    elif path.suffix == ".toml":
        updated = re.sub(
            r'(?m)^(version\s*=\s*")[^"]+(")',
            rf"\g<1>{new_version}\2",
            text,
            count=1,
        )
    elif path.suffix == ".csproj":
        updated = re.sub(
            r"(<Version>)[^<]+(</Version>)",
            rf"\g<1>{new_version}\2",
            text,
            count=1,
        )
    if updated == text:
        return False
    path.write_text(updated, encoding="utf-8")
    return True


def stamp_changed_scopes(
    repo_root: Path,
    new_version: str,
    changed_scopes: dict[str, bool],
    *,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Stamp ONLY changed scopes to `new_version`; leave unchanged scopes untouched."""
    clean_ver = new_version.lstrip("v").strip()
    if not _SEMVER_RE.match(clean_ver):
        raise ValueError(f"Invalid semantic version: {new_version!r}")

    stamped_files: list[str] = []
    skipped_scopes: list[str] = []
    for scope in MONOREPO_SCOPES:
        if not changed_scopes.get(scope.name, False):
            skipped_scopes.append(scope.name)
            continue
        for rel in scope.version_files:
            target = repo_root / rel
            if dry_run:
                if target.is_file():
                    stamped_files.append(rel)
            elif _stamp_file_version(target, clean_ver):
                stamped_files.append(rel)

    return {
        "version": clean_ver,
        "changed_scopes": changed_scopes,
        "stamped_files": stamped_files,
        "skipped_scopes": skipped_scopes,
        "dry_run": dry_run,
    }


def _git_changed_files(repo_root: Path, base_ref: str) -> list[str]:
    proc = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )
    if proc.returncode != 0:
        return []
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Lockstep-on-change monorepo release scoping")
    parser.add_argument("--repo", type=Path, default=Path("."))
    parser.add_argument("--base-ref", default="HEAD~1")
    parser.add_argument("--version", default="")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--github-output", default="")
    args = parser.parse_args(argv)

    files = _git_changed_files(args.repo.resolve(), args.base_ref)
    scopes = detect_changed_scopes(files)
    result: dict[str, Any] = {"changed_files_count": len(files), "changed_scopes": scopes}
    if args.version:
        result.update(stamp_changed_scopes(args.repo.resolve(), args.version, scopes, dry_run=args.dry_run))
    if args.github_output:
        lines = [f"scope_{k}={'true' if v else 'false'}" for k, v in scopes.items()]
        with Path(args.github_output).open("a", encoding="utf-8") as fh:
            fh.write("\n".join(lines) + "\n")
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
