"""Config, funding, renovate, and retired-file helpers extracted from sync_apply.py."""

from __future__ import annotations

import logging
from pathlib import Path
from typing import Any

import yaml

from .constants import HA_INTEGRATION_RETIRED_FILES, RETIRED_FILES, TEMPLATE_REPO
from .models import ChangeEntry, SyncChangeSet
from .renovate import ensure_renovate_template_rule

log = logging.getLogger("fleet_template_sync")


def _load_repo_cfg(github_dir: Path) -> dict[str, Any]:
    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]

    cfg_path = resolve_repo_config_path(github_dir.parent)
    if cfg_path is None:
        return {}
    try:
        loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8-sig"))
        return loaded if isinstance(loaded, dict) else {}
    except yaml.YAMLError as err:
        log.warning("Could not parse %s: %s", cfg_path, err)
        return {}


def _keep_local_workflows(repo_cfg: dict[str, Any]) -> set[str]:
    raw = repo_cfg.get("keep_local_workflows")
    if not isinstance(raw, list):
        return set()
    return {str(item).strip() for item in raw if str(item).strip()}


def _remove_retired_files(
    clone_path: Path,
    repo_full_name: str,
    repo_type: str,
    keep_local: set[str],
    changes: SyncChangeSet,
) -> None:
    """Delete retired v6 files in child repositories."""
    is_template_self = repo_full_name.lower() == TEMPLATE_REPO.lower()
    retired = list(RETIRED_FILES)
    if repo_type == "ha-integration":
        retired.extend(HA_INTEGRATION_RETIRED_FILES)
    for rel in retired:
        if rel == "renovate.json":
            continue
        if is_template_self and rel == ".github/workflows/fleet-sync.yml":
            continue
        if rel.startswith(".github/workflows/") and Path(rel).name in keep_local:
            continue
        target = clone_path / rel
        if not target.is_file():
            continue
        target.unlink()
        if rel.startswith(".github/workflows/"):
            changes.workflows.append(
                ChangeEntry(
                    name=Path(rel).name,
                    action="removed",
                    old_ver="legacy",
                    new_ver="—",
                    note="Removed retired v6 workflow file",
                )
            )
        else:
            changes.configs.append(
                ChangeEntry(
                    name=rel,
                    action="removed",
                    note="Removed retired v6 config file (centralized in repo-template)",
                )
            )


def _sync_funding_yml(
    github_dir: Path,
    repo_full_name: str,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> None:
    raw_sponsors = repo_cfg.get("sponsors")
    sponsors_cfg: dict[str, Any] = (
        raw_sponsors if isinstance(raw_sponsors, dict) else {}
    )
    owner = repo_full_name.split("/", 1)[0] if "/" in repo_full_name else ""
    sponsors_enabled = (
        sponsors_cfg.get("enabled")
        if "enabled" in sponsors_cfg
        else (owner.lower() == "faserf")
    )
    if not sponsors_enabled:
        return
    gh_sponsor = str(
        sponsors_cfg.get("github") or ("FaserF" if owner.lower() == "faserf" else "")
    ).strip()
    kofi_sponsor = str(sponsors_cfg.get("kofi") or "").strip()
    paypal_sponsor = str(
        sponsors_cfg.get("paypal") or ("FaserF" if owner.lower() == "faserf" else "")
    ).strip()
    funding_lines: list[str] = []
    if gh_sponsor:
        funding_lines.append(f"github: {gh_sponsor}")
    if kofi_sponsor:
        funding_lines.append(f"ko_fi: {kofi_sponsor}")
    if paypal_sponsor:
        funding_lines.append(f"custom: ['https://paypal.me/{paypal_sponsor}']")
    if not funding_lines:
        return
    funding_path = github_dir / "FUNDING.yml"
    funding_txt = "\n".join(funding_lines) + "\n"
    if (
        not funding_path.is_file()
        or funding_path.read_text(encoding="utf-8") != funding_txt
    ):
        action = "updated" if funding_path.is_file() else "added"
        funding_path.write_text(funding_txt, encoding="utf-8", newline="\n")
        changes.configs.append(ChangeEntry(name=".github/FUNDING.yml", action=action))


def resolve_github_projects_config(
    repo_cfg: dict[str, Any], owner: str
) -> dict[str, Any]:
    """Resolve opt-in github_projects config (auto-on when owner == FaserF)."""
    raw = repo_cfg.get("github_projects")
    cfg: dict[str, Any] = raw if isinstance(raw, dict) else {}
    enabled = bool(
        cfg.get("enabled") if "enabled" in cfg else (owner.lower() == "faserf")
    )
    return {
        "enabled": enabled,
        "owner": str(cfg.get("owner") or owner or "").strip(),
        "number": int(cfg.get("number") or 0),
        "title": str(cfg.get("title") or "FaserF Fleet Scrum").strip(),
        "auto_add_issues": bool(cfg.get("auto_add_issues", True)),
        "auto_add_prs": bool(cfg.get("auto_add_prs", True)),
    }


def resolve_ai_solver_dispatch_mode(repo_cfg: dict[str, Any], owner: str) -> str:
    """Resolve ai_solver.dispatch_mode ('sentinel' auto-on when owner == FaserF)."""
    raw = repo_cfg.get("ai_solver")
    cfg: dict[str, Any] = raw if isinstance(raw, dict) else {}
    mode = str(cfg.get("dispatch_mode") or "").strip().lower()
    if mode in ("actions", "sentinel"):
        return mode
    return "sentinel" if owner.lower() == "faserf" else "actions"


def _sync_renovate(
    clone_path: Path,
    github_dir: Path,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> None:
    if repo_cfg.get("deprecated"):
        root_ren = clone_path / "renovate.json"
        if root_ren.is_file():
            root_ren.unlink()
            changes.configs.append(
                ChangeEntry(
                    name="renovate.json",
                    action="removed",
                    note="Retired root renovate.json on deprecated repository",
                )
            )
        ren_path = github_dir / "renovate.json"
        disabled_cfg = '{\n  "$schema": "https://docs.renovatebot.com/renovate-schema.json",\n  "enabled": false\n}\n'
        if (
            not ren_path.exists()
            or ren_path.read_text(encoding="utf-8") != disabled_cfg
        ):
            ren_path.write_text(disabled_cfg, encoding="utf-8", newline="\n")
            changes.configs.append(
                ChangeEntry(
                    name=".github/renovate.json",
                    action="updated",
                    note="Disabled Renovate because repository is marked deprecated",
                )
            )
        return
    raw_ren = repo_cfg.get("renovate")
    ren_cfg: dict[str, Any] = raw_ren if isinstance(raw_ren, dict) else {}
    if ren_cfg.get("enabled") is False:
        return
    ensure_renovate_template_rule(clone_path, changes)
