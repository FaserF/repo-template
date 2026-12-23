"""Explicit fleet manifest (``fleet.yml``) loader and target resolver."""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

import yaml

from .constants import FLEET_MANIFEST, TEMPLATE_REPO

log = logging.getLogger("fleet_template_sync")


def _normalize_ignored(raw_ignored: Any) -> list[dict[str, str]]:
    """Normalize ``ignored:`` entries into ``[{"name": ..., "reason": ...}]``."""
    entries: list[dict[str, str]] = []
    if not isinstance(raw_ignored, list):
        return entries
    for item in raw_ignored:
        if isinstance(item, str) and item.strip():
            entries.append({"name": item.strip(), "reason": ""})
        elif isinstance(item, dict):
            name = str(item.get("name") or "").strip()
            if name:
                entries.append(
                    {"name": name, "reason": str(item.get("reason") or "").strip()}
                )
    return entries


def load_fleet_manifest(manifest_path: Path = FLEET_MANIFEST) -> dict[str, Any]:
    """Load and normalize ``fleet.yml``."""
    if not manifest_path.is_file():
        return {"owner": "FaserF", "exclude": [], "ignored": [], "repos": []}
    raw = yaml.safe_load(manifest_path.read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise TypeError(f"Invalid fleet manifest (expected mapping): {manifest_path}")
    owner = str(raw.get("owner") or "FaserF")
    exclude = [str(item) for item in (raw.get("exclude") or [])]
    ignored = _normalize_ignored(raw.get("ignored"))
    repos = [entry for entry in (raw.get("repos") or []) if isinstance(entry, dict)]
    return {"owner": owner, "exclude": exclude, "ignored": ignored, "repos": repos}


def _full_name(owner: str, name: str) -> str:
    return name if "/" in name else f"{owner}/{name}"


def ignored_repo_names(manifest_path: Path = FLEET_MANIFEST) -> set[str]:
    """Return lowercased ``owner/repo`` names listed under ``ignored:`` in ``fleet.yml``."""
    manifest = load_fleet_manifest(manifest_path)
    owner = manifest["owner"]
    return {
        _full_name(owner, entry["name"]).lower()
        for entry in manifest["ignored"]
        if entry.get("name")
    }


def resolve_all_targets(
    manifest_path: Path = FLEET_MANIFEST,
    gh_runner: Any | None = None,
) -> tuple[list[str], list[str]]:
    """Return ``(targets, missing_in_manifest)`` for ``--all``.

    Primary source is ``fleet.yml``. Repositories listed in ``exclude`` or
    ``ignored`` are skipped from ``targets`` and suppressed from
    ``missing_in_manifest``.
    """
    manifest = load_fleet_manifest(manifest_path)
    owner = manifest["owner"]
    excluded = (
        {_full_name(owner, item).lower() for item in manifest["exclude"]}
        | {_full_name(owner, entry["name"]).lower() for entry in manifest["ignored"]}
        | {TEMPLATE_REPO.lower()}
    )

    targets: list[str] = []
    known: set[str] = set()
    for entry in manifest["repos"]:
        name = str(entry.get("name") or "").strip()
        if not name:
            continue
        full = _full_name(owner, name)
        known.add(full.lower())
        if full.lower() not in excluded:
            targets.append(full)

    missing: list[str] = []
    if gh_runner is not None:
        code, out, err = gh_runner(
            [
                "gh",
                "repo",
                "list",
                owner,
                "--limit",
                "300",
                "--no-archived",
                "--source",
                "--json",
                "name",
            ]
        )
        if code != 0:
            log.warning("Could not audit fleet.yml against gh repo list: %s", err)
        elif out:
            try:
                gh_repos = json.loads(out)
                if isinstance(gh_repos, list):
                    for item in gh_repos:
                        rname = str((item or {}).get("name") or "").strip()
                        if not rname:
                            continue
                        full = _full_name(owner, rname)
                        low = full.lower()
                        if low not in known and low not in excluded:
                            missing.append(full)
                            log.warning(
                                "Repository %s found via gh but missing from %s",
                                full,
                                manifest_path.name,
                            )
            except json.JSONDecodeError as exc:
                log.warning("Could not parse gh repo list output: %s", exc)

    return targets, missing


def _repo_has_ha_manifest(full_name: str, gh_runner: Any) -> bool:
    """Return True if ``full_name`` contains ``custom_components/*/manifest.json``."""
    code, out, _err = gh_runner(
        ["gh", "api", f"repos/{full_name}/contents/custom_components"]
    )
    if code != 0 or not out:
        return False
    try:
        entries = json.loads(out)
    except json.JSONDecodeError:
        return False
    if not isinstance(entries, list):
        return False
    for entry in entries:
        if isinstance(entry, dict) and entry.get("type") == "dir" and entry.get("name"):
            domain = str(entry["name"])
            m_code, _m_out, _m_err = gh_runner(
                [
                    "gh",
                    "api",
                    f"repos/{full_name}/contents/custom_components/{domain}/manifest.json",
                ]
            )
            if m_code == 0:
                return True
    return False


def auto_register_missing_ha_repos(
    missing: list[str],
    manifest_path: Path = FLEET_MANIFEST,
    gh_runner: Any | None = None,
    *,
    apply: bool = False,
) -> list[str]:
    """Detect missing ``ha-integration`` repos and optionally register them in ``fleet.yml``."""
    if not missing or gh_runner is None:
        return []
    import sys

    scripts_dir = str(Path(__file__).resolve().parent.parent)
    if scripts_dir not in sys.path:
        sys.path.insert(0, scripts_dir)
    from scaffold_lib import append_repo_to_fleet_manifest

    discovered: list[str] = []
    for full in sorted(missing):
        if _repo_has_ha_manifest(full, gh_runner):
            discovered.append(full)
            if apply:
                repo_name = full.split("/", 1)[-1]
                append_repo_to_fleet_manifest(
                    manifest_path,
                    repo_name,
                    repo_type="ha-integration",
                    eco="ha",
                    language="Python",
                )
    return discovered
