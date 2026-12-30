#!/usr/bin/env python3
"""Fleet Template Synchronizer for @FaserF GitHub Repositories (thin CLI wrapper).

Implementation lives in the modular ``scripts/fleet_sync/`` package.
"""

from __future__ import annotations

import logging

if __package__ == "scripts":
    from scripts.fleet_sync import (
        BOT_APP_LINK,
        BOT_EMAIL,
        BOT_NAME,
        CALVER_REPOS,
        PAIRED_SYNC_CONFIGS,
        PILOT_REPOS,
        RETIRED_FILES,
        TEMPLATE_LOCAL_DIR,
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        ChangeEntry,
        SyncChangeSet,
        apply_v5_frontend_codemod,
        apply_v6_codemod,
        build_dynamic_pr_summary,
        collect_template_script_versions,
        ensure_renovate_template_rule,
        extract_script_version,
        extract_workflow_ref,
        get_caller_workflow_ai_solver,
        get_caller_workflow_bot,
        get_caller_workflow_ci,
        get_caller_workflow_close_fixed_issues,
        get_caller_workflow_codeql,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_deprecated_guard,
        get_caller_workflow_dev_bump,
        get_caller_workflow_ha_config_test,
        get_caller_workflow_issue_triage,
        get_caller_workflow_labeler,
        get_caller_workflow_link_checker,
        get_caller_workflow_linter,
        get_caller_workflow_maintenance,
        get_caller_workflow_pr_automation,
        get_caller_workflow_pr_reviewer,
        get_caller_workflow_release,
        get_caller_workflow_scheduled_beta,
        get_caller_workflow_security_scanner,
        get_caller_workflow_template_sync_pr,
        ignored_repo_names,
        load_fleet_manifest,
        resolve_all_targets,
        run_cmd,
    )
    from scripts.fleet_sync import sync_addon_ui_kit as _sync_addon_ui_kit
    from scripts.fleet_sync import sync_flutter_tokens_kit as _sync_flutter_tokens_kit
    from scripts.fleet_sync import sync_frontend_ui_kit as _sync_frontend_ui_kit
    from scripts.fleet_sync.cli import main as _cli_main
    from scripts.fleet_sync.github_ops import (
        find_open_template_prs as _find_open_template_prs,
    )
    from scripts.fleet_sync.github_ops import sync_repository as _sync_repository
    from scripts.fleet_sync.repo_files import (
        detect_repo_type,
        sanitize_no_personal_links,
    )
    from scripts.fleet_sync.repo_files import load_sync_manifest as _load_sync_manifest
    from scripts.fleet_sync.repo_files import (
        sync_repo_config_yml as _sync_hermes_repo_yml,
    )
    from scripts.fleet_sync.repo_files import (
        sync_scripts_and_files as _sync_scripts_and_files,
    )
    from scripts.fleet_sync.repo_files import (
        write_workflow_tracked as _write_workflow_tracked,
    )
    from scripts.fleet_sync.sync_apply import (
        apply_sync_to_clone as _apply_sync_to_clone,
    )
else:
    from fleet_sync import (  # type: ignore[import-not-found,no-redef]
        BOT_APP_LINK,
        BOT_EMAIL,
        BOT_NAME,
        CALVER_REPOS,
        PAIRED_SYNC_CONFIGS,
        PILOT_REPOS,
        RETIRED_FILES,
        TEMPLATE_LOCAL_DIR,
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        ChangeEntry,
        SyncChangeSet,
        apply_v5_frontend_codemod,
        apply_v6_codemod,
        build_dynamic_pr_summary,
        collect_template_script_versions,
        ensure_renovate_template_rule,
        extract_script_version,
        extract_workflow_ref,
        get_caller_workflow_ai_solver,
        get_caller_workflow_bot,
        get_caller_workflow_ci,
        get_caller_workflow_close_fixed_issues,
        get_caller_workflow_codeql,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_deprecated_guard,
        get_caller_workflow_dev_bump,
        get_caller_workflow_ha_config_test,
        get_caller_workflow_issue_triage,
        get_caller_workflow_labeler,
        get_caller_workflow_link_checker,
        get_caller_workflow_linter,
        get_caller_workflow_maintenance,
        get_caller_workflow_pr_automation,
        get_caller_workflow_pr_reviewer,
        get_caller_workflow_release,
        get_caller_workflow_scheduled_beta,
        get_caller_workflow_security_scanner,
        get_caller_workflow_template_sync_pr,
        ignored_repo_names,
        load_fleet_manifest,
        resolve_all_targets,
        run_cmd,
    )
    from fleet_sync import sync_addon_ui_kit as _sync_addon_ui_kit  # type: ignore[no-redef]
    from fleet_sync import sync_flutter_tokens_kit as _sync_flutter_tokens_kit  # type: ignore[no-redef]
    from fleet_sync import sync_frontend_ui_kit as _sync_frontend_ui_kit  # type: ignore[no-redef]
    from fleet_sync.cli import main as _cli_main  # type: ignore[import-not-found,no-redef]
    from fleet_sync.github_ops import find_open_template_prs as _find_open_template_prs  # type: ignore[import-not-found,no-redef]
    from fleet_sync.github_ops import sync_repository as _sync_repository  # type: ignore[no-redef]
    from fleet_sync.repo_files import (  # type: ignore[import-not-found,no-redef]
        detect_repo_type,
        sanitize_no_personal_links,
    )
    from fleet_sync.repo_files import load_sync_manifest as _load_sync_manifest  # type: ignore[no-redef]
    from fleet_sync.repo_files import sync_repo_config_yml as _sync_hermes_repo_yml  # type: ignore[no-redef]
    from fleet_sync.repo_files import sync_scripts_and_files as _sync_scripts_and_files  # type: ignore[no-redef]
    from fleet_sync.repo_files import write_workflow_tracked as _write_workflow_tracked  # type: ignore[no-redef]
    from fleet_sync.sync_apply import (  # type: ignore[import-not-found,no-redef]
        apply_sync_to_clone as _apply_sync_to_clone,
    )

__version__ = "12.6.10"

logging.basicConfig(
    level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s"
)
log = logging.getLogger("fleet_template_sync")


def apply_sync_to_clone(
    clone_path,
    repo_full_name: str,
    template_dir=None,
) -> SyncChangeSet:
    return _apply_sync_to_clone(
        clone_path,
        repo_full_name,
        template_dir=template_dir,
        sync_tool_version=__version__,
    )


def sync_repository(repo_full_name: str, apply: bool = True) -> bool:
    return _sync_repository(repo_full_name, apply=apply, sync_tool_version=__version__)


def main() -> None:
    _cli_main(sync_tool_version=__version__)


__all__ = [
    "BOT_APP_LINK",
    "BOT_EMAIL",
    "BOT_NAME",
    "CALVER_REPOS",
    "PAIRED_SYNC_CONFIGS",
    "PILOT_REPOS",
    "RETIRED_FILES",
    "TEMPLATE_LOCAL_DIR",
    "TEMPLATE_REPO",
    "TEMPLATE_VERSION",
    "ChangeEntry",
    "SyncChangeSet",
    "__version__",
    "_find_open_template_prs",
    "_load_sync_manifest",
    "_sync_addon_ui_kit",
    "_sync_flutter_tokens_kit",
    "_sync_frontend_ui_kit",
    "_sync_hermes_repo_yml",
    "_sync_scripts_and_files",
    "_write_workflow_tracked",
    "apply_sync_to_clone",
    "apply_v5_frontend_codemod",
    "apply_v6_codemod",
    "build_dynamic_pr_summary",
    "collect_template_script_versions",
    "detect_repo_type",
    "ensure_renovate_template_rule",
    "extract_script_version",
    "extract_workflow_ref",
    "get_caller_workflow_ai_solver",
    "get_caller_workflow_bot",
    "get_caller_workflow_ci",
    "get_caller_workflow_close_fixed_issues",
    "get_caller_workflow_codeql",
    "get_caller_workflow_deploy_docs",
    "get_caller_workflow_deprecated_guard",
    "get_caller_workflow_dev_bump",
    "get_caller_workflow_ha_config_test",
    "get_caller_workflow_issue_triage",
    "get_caller_workflow_labeler",
    "get_caller_workflow_link_checker",
    "get_caller_workflow_linter",
    "get_caller_workflow_maintenance",
    "get_caller_workflow_pr_automation",
    "get_caller_workflow_pr_reviewer",
    "get_caller_workflow_release",
    "get_caller_workflow_scheduled_beta",
    "get_caller_workflow_security_scanner",
    "get_caller_workflow_template_sync_pr",
    "ignored_repo_names",
    "load_fleet_manifest",
    "main",
    "resolve_all_targets",
    "run_cmd",
    "sanitize_no_personal_links",
    "sync_repository",
]

if __name__ == "__main__":
    main()
