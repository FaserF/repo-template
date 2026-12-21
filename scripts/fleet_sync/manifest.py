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
