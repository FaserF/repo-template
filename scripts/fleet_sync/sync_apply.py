"""Orchestrate in-clone template synchronization."""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

import yaml

from .callers_bots import (
    get_caller_workflow_ai_solver,
    get_caller_workflow_bot,
    get_caller_workflow_close_fixed_issues,
    get_caller_workflow_issue_triage,
    get_caller_workflow_link_checker,
    get_caller_workflow_pr_reviewer,
    get_caller_workflow_security_scanner,
)
from .callers_ci import (
    get_caller_workflow_ci,
    get_caller_workflow_deploy_docs,
    get_caller_workflow_dev_bump,
    get_caller_workflow_ha_config_test,
    get_caller_workflow_linter,
    get_caller_workflow_release,
    get_caller_workflow_scheduled_beta,
    get_caller_workflow_template_sync_pr,
)
from .codemod import apply_v5_frontend_codemod
from .constants import TEMPLATE_LOCAL_DIR, TEMPLATE_REPO, TEMPLATE_VERSION
from .kits import (
    sync_addon_ui_kit,
    sync_flutter_tokens_kit,
    sync_frontend_ui_kit,
)
from .models import ChangeEntry, SyncChangeSet, collect_template_script_versions
from .renovate import ensure_renovate_template_rule
from .repo_files import (
    detect_repo_type,
    load_sync_manifest,
    sanitize_no_personal_links,
    sync_repo_config_yml,
    sync_scripts_and_files,
    write_workflow_tracked,
)

log = logging.getLogger("fleet_template_sync")

OBSOLETE_WORKFLOWS = (
    "ci-orchestrator.yml",
    "issue-orchestrator.yml",
    "validate-integration.yaml",
    "validate-integration.yml",
    "validate.yaml",
    "validate.yml",
    "ci-pipeline.yml",
    "lint-and-test.yml",
    "scheduled-release.yml",
    "scheduled-release.yaml",
    "auto-labeler.yml",
    "auto-labeler.yaml",
    "issue-labeler.yml",
    "issue-labeler.yaml",
    "mega-linter.yml",
    "automerge-dependabot.yml",
)


def _load_repo_cfg(github_dir: Path) -> dict[str, Any]:
    cfg_path = (
        github_dir / "repo-config.yml"
        if (github_dir / "repo-config.yml").is_file()
        else github_dir / "hermes-repo.yml"
    )
    if not cfg_path.is_file():
        return {}
    try:
        loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
        return loaded if isinstance(loaded, dict) else {}
    except yaml.YAMLError as err:
        log.warning("Could not parse %s: %s", cfg_path, err)
        return {}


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


def _sync_renovate(
    clone_path: Path,
    github_dir: Path,
    repo_cfg: dict[str, Any],
    tpl_dir: Path,
    changes: SyncChangeSet,
) -> None:
    if repo_cfg.get("deprecated"):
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
    if (
        not (github_dir / "renovate.json").is_file()
        and not (clone_path / "renovate.json").is_file()
    ):
        tpl_ren = tpl_dir / ".github" / "renovate.json"
        if tpl_ren.is_file():
            (github_dir / "renovate.json").write_text(
                tpl_ren.read_text(encoding="utf-8"), encoding="utf-8"
            )
            changes.configs.append(
                ChangeEntry(
                    name=".github/renovate.json",
                    action="added",
                    note="Onboarded Renovate config",
                )
            )
    ensure_renovate_template_rule(clone_path, changes)


def _sync_workflows(
    clone_path: Path,
    workflows_dir: Path,
    repo_full_name: str,
    repo_type: str,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> None:
    for obsolete in OBSOLETE_WORKFLOWS:
        obs_path = workflows_dir / obsolete
        if obs_path.exists():
            obs_path.unlink()
            changes.workflows.append(
                ChangeEntry(
                    name=obsolete,
                    action="removed",
                    old_ver="legacy",
                    new_ver="—",
                    note="Removed obsolete pre-template workflow",
                )
            )

    if repo_full_name.lower() != TEMPLATE_REPO.lower() and workflows_dir.is_dir():
        for local_reusable in sorted(workflows_dir.glob("reusable-*.y*ml")):
            local_reusable.unlink()
            changes.workflows.append(
                ChangeEntry(
                    name=local_reusable.name,
                    action="removed",
                    old_ver="local",
                    new_ver=f"@{TEMPLATE_VERSION}",
                    note="Removed redundant local reusable workflow (centralized in FaserF/repo-template)",
                )
            )

    if repo_type == "ha-config":
        write_workflow_tracked(
            workflows_dir,
            "ha-config-test.yml",
            get_caller_workflow_ha_config_test(repo_cfg),
            changes,
            note="Centralized HA stable/beta config check with auto-merge & beta failure issue reporting",
        )
    elif repo_type != "ha-addon":
        has_custom_ci = bool(repo_cfg.get("custom_ci"))
        ci_path = workflows_dir / "ci.yml"
        if (
            not has_custom_ci
            and ci_path.is_file()
            and TEMPLATE_REPO
            not in ci_path.read_text(encoding="utf-8", errors="ignore")
        ):
            has_custom_ci = True
        if not has_custom_ci and repo_type != "ha-integration":
            for candidate in ("test.yml", "tests.yml", "build.yml", "pipeline.yml"):
                c_path = workflows_dir / candidate
                if c_path.exists() and TEMPLATE_REPO not in c_path.read_text(
                    encoding="utf-8", errors="ignore"
                ):
                    has_custom_ci = True
                    break
        if not has_custom_ci:
            write_workflow_tracked(
                workflows_dir, "ci.yml", get_caller_workflow_ci(repo_type), changes
            )

        has_custom_release = bool(repo_cfg.get("custom_release"))
        rel_path = workflows_dir / "release.yml"
        if (
            not has_custom_release
            and rel_path.is_file()
            and TEMPLATE_REPO
            not in rel_path.read_text(encoding="utf-8", errors="ignore")
        ):
            has_custom_release = True
        if not has_custom_release:
            write_workflow_tracked(
                workflows_dir,
                "release.yml",
                get_caller_workflow_release(),
                changes,
                note="Supports SemVer, CalVer, X.Y.Z.N hotfix, post_dev_bump & optional counterpart sync",
            )
        write_workflow_tracked(
            workflows_dir,
            "dev-bump.yml",
            get_caller_workflow_dev_bump(),
            changes,
            note="Increments X.Y.(Z+1)-devN -> -dev(N+1) on merged code PRs",
        )
        write_workflow_tracked(
            workflows_dir,
            "scheduled-beta.yml",
            get_caller_workflow_scheduled_beta(),
            changes,
            note="Intelligent weekly Beta release evaluator (7d cooldown + meaningful commits)",
        )

    write_workflow_tracked(
        workflows_dir, "linter.yml", get_caller_workflow_linter(), changes
    )
    write_workflow_tracked(
        workflows_dir, "issue-triage.yml", get_caller_workflow_issue_triage(), changes
    )
    write_workflow_tracked(
        workflows_dir, "hermes-bot.yml", get_caller_workflow_bot(), changes
    )
    write_workflow_tracked(
        workflows_dir, "ai-solver.yml", get_caller_workflow_ai_solver(), changes
    )
    legacy_oh = workflows_dir / "openhands-resolver.yml"
    if legacy_oh.is_file():
        legacy_oh.unlink()
        changes.workflows.append(
            ChangeEntry(
                name="openhands-resolver.yml",
                action="removed",
                note="Replaced by ai-solver.yml",
            )
        )
    write_workflow_tracked(
        workflows_dir, "pr-reviewer.yml", get_caller_workflow_pr_reviewer(), changes
    )
    write_workflow_tracked(
        workflows_dir,
        "security-scanner.yml",
        get_caller_workflow_security_scanner(),
        changes,
    )
    write_workflow_tracked(
        workflows_dir, "link-checker.yaml", get_caller_workflow_link_checker(), changes
    )
    write_workflow_tracked(
        workflows_dir,
        "close-fixed-issues.yaml",
        get_caller_workflow_close_fixed_issues(),
        changes,
    )
    write_workflow_tracked(
        workflows_dir,
        "template-sync-pr.yml",
        get_caller_workflow_template_sync_pr(),
        changes,
    )
    raw_pages = repo_cfg.get("pages")
    pages_cfg: dict[str, Any] = raw_pages if isinstance(raw_pages, dict) else {}
    if (clone_path / "mkdocs.yml").is_file() or pages_cfg.get("enabled") is True:
        write_workflow_tracked(
            workflows_dir, "deploy_docs.yml", get_caller_workflow_deploy_docs(), changes
        )
        if pages_cfg.get("legacy_mkdocs") is not True:
            for legacy_doc in (
                clone_path / "docs" / "requirements.txt",
                clone_path / "mkdocs.yml",
            ):
                if legacy_doc.is_file():
                    legacy_doc.unlink()
                    changes.configs.append(
                        ChangeEntry(
                            name=legacy_doc.relative_to(clone_path).as_posix(),
                            action="removed",
                            note="Removed obsolete MkDocs file (Pages centralized in repo-template)",
                        )
                    )


def apply_sync_to_clone(
    clone_path: Path,
    repo_full_name: str,
    template_dir: Path | None = None,
    sync_tool_version: str = "5.0.0",
) -> SyncChangeSet:
    """Apply template sync updates inside a checked-out repo and return SyncChangeSet."""
    tpl_dir = template_dir or TEMPLATE_LOCAL_DIR
    repo_name = repo_full_name.split("/")[-1]
    repo_type = detect_repo_type(repo_name, clone_path)
    changes = SyncChangeSet(repo_full_name=repo_full_name, repo_type=repo_type)

    github_dir = clone_path / ".github"
    workflows_dir = github_dir / "workflows"
    workflows_dir.mkdir(parents=True, exist_ok=True)
    (github_dir / "ISSUE_TEMPLATE").mkdir(parents=True, exist_ok=True)

    prev_manifest = load_sync_manifest(github_dir)
    template_scripts = collect_template_script_versions(tpl_dir)

    sync_repo_config_yml(github_dir, repo_full_name, repo_type, changes)
    repo_cfg = _load_repo_cfg(github_dir)
    sync_scripts_and_files(
        clone_path,
        repo_full_name,
        repo_type,
        prev_manifest,
        template_scripts,
        repo_cfg,
        changes,
        tpl_dir,
    )
    _sync_workflows(
        clone_path, workflows_dir, repo_full_name, repo_type, repo_cfg, changes
    )
    _sync_funding_yml(github_dir, repo_full_name, repo_cfg, changes)

    try:
        from scripts.render_readme import is_readme_managed, render_readme
    except ImportError:
        from render_readme import is_readme_managed, render_readme  # type: ignore[import-not-found,no-redef]

    if is_readme_managed(clone_path):
        readme_path = clone_path / "README.md"
        old_readme = (
            readme_path.read_text(encoding="utf-8", errors="ignore")
            if readme_path.is_file()
            else ""
        )
        new_readme = render_readme(clone_path)
        if old_readme != new_readme:
            readme_path.write_text(new_readme, encoding="utf-8", newline="\n")
            changes.configs.append(
                ChangeEntry(
                    name="README.md",
                    action="updated" if old_readme else "added",
                    note="Rendered standardized README from .github/repo-config.yml",
                )
            )

    _sync_renovate(clone_path, github_dir, repo_cfg, tpl_dir, changes)

    for f in github_dir.rglob("*.y*ml"):
        try:
            txt = f.read_text(encoding="utf-8")
            sanitized = sanitize_no_personal_links(txt)
            if sanitized != txt:
                f.write_text(sanitized, encoding="utf-8")
        except OSError as err:
            log.debug("Skipping YAML sanitization for %s: %s", f, err)

    fe_root = tpl_dir / "frontend-template"
    has_frontend_panel = sync_frontend_ui_kit(
        clone_path, prev_manifest, repo_cfg, changes, template_root=fe_root
    )
    has_addon_ui = sync_addon_ui_kit(
        clone_path, prev_manifest, repo_cfg, changes, template_root=fe_root
    )
    has_flutter_tokens = sync_flutter_tokens_kit(
        clone_path, prev_manifest, repo_cfg, changes, template_root=fe_root
    )
    apply_v5_frontend_codemod(clone_path, repo_cfg, changes)

    try:
        from scripts.ha_config_flow_sync import sync_ha_config_flow_base
    except ImportError:
        from ha_config_flow_sync import sync_ha_config_flow_base  # type: ignore[import-not-found,no-redef]
    sync_ha_config_flow_base(
        clone_path, repo_type, repo_cfg, changes, ChangeEntry, tpl_dir
    )

    manifest_path = github_dir / "template-sync.json"
    if changes.has_changes() or not manifest_path.is_file():
        new_manifest: dict[str, Any] = {
            "template_repo": TEMPLATE_REPO,
            "template_ref": TEMPLATE_VERSION,
            "sync_tool_version": sync_tool_version,
            "scripts": template_scripts,
        }
        if has_frontend_panel:
            new_manifest["has_frontend_panel"] = True
        if has_addon_ui:
            new_manifest["has_addon_ui"] = True
        if has_flutter_tokens:
            new_manifest["has_flutter_tokens"] = True
        manifest_txt = json.dumps(new_manifest, indent=2, sort_keys=True) + "\n"
        if (
            not manifest_path.is_file()
            or manifest_path.read_text(encoding="utf-8") != manifest_txt
        ):
            manifest_path.write_text(manifest_txt, encoding="utf-8")

    return changes
