"""Renovate configuration rules injected into downstream repositories."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from .models import ChangeEntry, SyncChangeSet


def ensure_renovate_template_rule(clone_path: Path, changes: SyncChangeSet) -> None:
    """Ensure renovate.json pins template workflows to @major, keeps actions @Major.Minor, and tracks releases."""
    gha_no_patch_rule: dict[str, Any] = {
        "description": "Keep GitHub Actions at @Major or @Major.Minor (disable patch & digest PRs to reduce runner/review load)",
        "matchManagers": ["github-actions"],
        "matchUpdateTypes": ["patch", "pin", "digest"],
        "enabled": False,
    }
    wf_major_rule: dict[str, Any] = {
        "description": "Pin FaserF/repo-template reusable workflows to @major only (e.g. @v5); skip minor/patch PRs",
        "matchManagers": ["github-actions"],
        "matchPackageNames": [r"/^FaserF\/repo-template/"],
        "matchUpdateTypes": ["minor", "patch", "pin", "digest"],
        "enabled": False,
    }
    group_rule: dict[str, Any] = {
        "description": "Group FaserF/repo-template script & template sync updates into one PR per release",
        "matchManagers": ["custom.regex"],
        "matchPackageNames": [r"/^FaserF\/repo-template/"],
        "groupName": "FaserF/repo-template",
        "pinDigests": False,
        "automerge": False,
        "addLabels": ["template-sync"],
    }
    custom_mgr: dict[str, Any] = {
        "customType": "regex",
        "description": "Track FaserF/repo-template release version in .github/template-sync.json",
        "managerFilePatterns": [r"/^\.github/template-sync\.json$/"],
        "matchStrings": [r'"template_ref":\s*"(?<currentValue>v[^"]+)"'],
        "depNameTemplate": "FaserF/repo-template",
        "datasourceTemplate": "github-releases",
    }
    wheel_mgr: dict[str, Any] = {
        "customType": "regex",
        "description": "Track FaserF/repo-template Python wheel URLs in manifest.json and requirements*.txt",
        "managerFilePatterns": [
            r"/^custom_components/[^/]+/manifest\.json$/",
            r"/^requirements.*\.txt$/",
        ],
        "matchStrings": [
            r"faserf-(?:ha-templates|addon-sdk)\s*@\s*https://github\.com/FaserF/repo-template/releases/download/(?<currentValue>v[^/]+)/"
        ],
        "depNameTemplate": "FaserF/repo-template",
        "datasourceTemplate": "github-releases",
    }
    jellyfin_net10_rule: dict[str, Any] = {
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
    is_jellyfin_net10 = False
    for csproj in clone_path.rglob("*.csproj"):
        if any(p in csproj.parts for p in ("bin", "obj", ".git")):
            continue
        try:
            content = csproj.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        if "Jellyfin.Controller" in content and "net10.0" in content:
            is_jellyfin_net10 = True
            break

    for rel in (".github/renovate.json", "renovate.json"):
        rpath = clone_path / rel
        if not rpath.is_file():
            continue
        try:
            cfg = json.loads(rpath.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        if not isinstance(cfg, dict):
            continue
        rules = cfg.setdefault("packageRules", [])
        mgrs = cfg.setdefault("customManagers", [])
        if not isinstance(rules, list) or not isinstance(mgrs, list):
            continue

        filtered_rules = [
            r
            for r in rules
            if not (
                isinstance(r, dict)
                and (
                    "repo-template" in str(r.get("matchPackageNames", ""))
                    or r.get("description") == gha_no_patch_rule["description"]
                    or r.get("description") == jellyfin_net10_rule["description"]
                )
            )
        ]
        filtered_rules.extend([gha_no_patch_rule, wf_major_rule, group_rule])
        if is_jellyfin_net10:
            filtered_rules.append(jellyfin_net10_rule)
        has_mgr = any(
            isinstance(m, dict) and m.get("description") == custom_mgr["description"]
            for m in mgrs
        )
        has_wheel_mgr = any(
            isinstance(m, dict) and m.get("description") == wheel_mgr["description"]
            for m in mgrs
        )
        new_mgrs = list(mgrs)
        if not has_mgr:
            new_mgrs.append(custom_mgr)
        if not has_wheel_mgr:
            new_mgrs.append(wheel_mgr)

        if filtered_rules == rules and new_mgrs == mgrs:
            continue
        cfg["packageRules"] = filtered_rules
        cfg["customManagers"] = new_mgrs
        rpath.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
        changes.configs.append(
            ChangeEntry(
                name=rel,
                action="updated",
                note="Enable Renovate grouped FaserF/repo-template release tracking",
            )
        )


def ensure_renovate_v1_rule(clone_path: Path, changes: SyncChangeSet) -> None:
    """Backward-compatible alias for ensure_renovate_template_rule."""
    ensure_renovate_template_rule(clone_path, changes)
