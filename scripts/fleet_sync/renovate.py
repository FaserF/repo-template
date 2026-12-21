"""Renovate v6 preset migration for downstream repositories.

Every child repository uses a minimal ``.github/renovate.json`` extending
``github>FaserF/repo-template//renovate/default`` while preserving any
repo-specific ``customManagers`` (and Jellyfin .NET 10 NuGet pins when present).
Root-level ``renovate.json`` files are retired and deleted.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from .constants import RENOVATE_PRESET, RENOVATE_SCHEMA
from .models import ChangeEntry, SyncChangeSet

_JELLYFIN_NET10_RULE: dict[str, Any] = {
    "description": "Pin Jellyfin 12 (.NET 10) NuGet runtime dependencies below .NET 11 to prevent assembly load failures",
    "matchManagers": ["nuget"],
    "matchPackageNames": [
        "Microsoft.Data.Sqlite",
        "Npgsql",
        r"/^Microsoft\.EntityFrameworkCore/",
        r"/^Microsoft\.Extensions\./",
    ],
    "allowedVersions": "<11.0.0",
}


def _is_template_managed_custom_manager(mgr: dict[str, Any]) -> bool:
    """Return True if *mgr* is already provided by ``renovate/default.json``."""
    blob = json.dumps(mgr, sort_keys=True)
    return (
        "FaserF/repo-template" in blob
        or "template-sync.json" in blob
        or "faserf-ha-templates" in blob
        or "faserf-addon-sdk" in blob
    )


def _detect_jellyfin_net10(clone_path: Path) -> bool:
    for csproj in clone_path.rglob("*.csproj"):
        if any(p in csproj.parts for p in ("bin", "obj", ".git")):
            continue
        try:
            content = csproj.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        if "Jellyfin.Controller" in content and "net10.0" in content:
            return True
    return False


def _extract_custom_managers(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        return []
    try:
        cfg = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return []
    if not isinstance(cfg, dict):
        return []
    mgrs = cfg.get("customManagers")
    if not isinstance(mgrs, list):
        return []
    return [
        m
        for m in mgrs
        if isinstance(m, dict) and not _is_template_managed_custom_manager(m)
    ]


def ensure_renovate_template_rule(clone_path: Path, changes: SyncChangeSet) -> None:
    """Ensure ``.github/renovate.json`` extends the shared v6 preset and retire root ``renovate.json``."""
    gh_path = clone_path / ".github" / "renovate.json"
    root_path = clone_path / "renovate.json"

    preserved_mgrs: list[dict[str, Any]] = []
    seen_sigs: set[str] = set()
    for src in (gh_path, root_path):
        for mgr in _extract_custom_managers(src):
            sig = json.dumps(mgr, sort_keys=True)
            if sig not in seen_sigs:
                seen_sigs.add(sig)
                preserved_mgrs.append(mgr)

    if root_path.is_file():
        root_path.unlink()
        changes.configs.append(
            ChangeEntry(
                name="renovate.json",
                action="removed",
                note="Retired root renovate.json (migrated to .github/renovate.json preset)",
            )
        )

    desired: dict[str, Any] = {
        "$schema": RENOVATE_SCHEMA,
        "extends": [RENOVATE_PRESET],
    }
    if _detect_jellyfin_net10(clone_path):
        desired["packageRules"] = [_JELLYFIN_NET10_RULE]
    if preserved_mgrs:
        desired["customManagers"] = preserved_mgrs

    desired_txt = json.dumps(desired, indent=2) + "\n"
    gh_path.parent.mkdir(parents=True, exist_ok=True)
    had_file = gh_path.is_file()
    old_txt = gh_path.read_text(encoding="utf-8", errors="ignore") if had_file else ""
    if old_txt != desired_txt:
        gh_path.write_text(desired_txt, encoding="utf-8", newline="\n")
        changes.configs.append(
            ChangeEntry(
                name=".github/renovate.json",
                action="updated" if had_file else "added",
                note=f"Use shared Renovate preset ({RENOVATE_PRESET})",
            )
        )


def ensure_renovate_v1_rule(clone_path: Path, changes: SyncChangeSet) -> None:
    """Backward-compatible alias for ensure_renovate_template_rule."""
    ensure_renovate_template_rule(clone_path, changes)
