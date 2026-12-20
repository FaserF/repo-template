"""Explicit fleet manifest (``fleet.yml``) loader and target resolver."""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

import yaml

from .constants import FLEET_MANIFEST, TEMPLATE_REPO

log = logging.getLogger("fleet_template_sync")


def load_fleet_manifest(manifest_path: Path = FLEET_MANIFEST) -> dict[str, Any]:
    """Load and normalize ``fleet.yml``."""
    if not manifest_path.is_file():
        return {"owner": "FaserF", "exclude": [], "repos": []}
    raw = yaml.safe_load(manifest_path.read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise TypeError(f"Invalid fleet manifest (expected mapping): {manifest_path}")
    owner = str(raw.get("owner") or "FaserF")
    exclude = [str(item) for item in (raw.get("exclude") or [])]
    repos = [entry for entry in (raw.get("repos") or []) if isinstance(entry, dict)]
    return {"owner": owner, "exclude": exclude, "repos": repos}


def _full_name(owner: str, name: str) -> str:
    return name if "/" in name else f"{owner}/{name}"


def resolve_all_targets(
    manifest_path: Path = FLEET_MANIFEST,
    gh_runner: Any | None = None,
) -> tuple[list[str], list[str]]:
    """Return ``(targets, missing_in_manifest)`` for ``--all``.

    Primary source is ``fleet.yml``. If ``gh_runner`` (or default ``run_cmd``)
    succeeds in querying GitHub, any non-fork, non-archived source repository
    not listed in ``fleet.yml`` (and not in ``exclude``) is returned in
    ``missing_in_manifest`` and logged as a warning.
    """
    manifest = load_fleet_manifest(manifest_path)
    owner = manifest["owner"]
    excluded = {_full_name(owner, item).lower() for item in manifest["exclude"]} | {
        TEMPLATE_REPO.lower()
    }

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
