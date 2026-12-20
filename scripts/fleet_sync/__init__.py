"""Modular FaserF fleet template synchronizer package."""

from __future__ import annotations

from .callers_bots import (
    get_caller_workflow_ai_solver,
    get_caller_workflow_bot,
    get_caller_workflow_close_fixed_issues,
    get_caller_workflow_issue_triage,
    get_caller_workflow_link_checker,
    get_caller_workflow_openhands,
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
from .constants import (
    BOT_APP_LINK,
    BOT_EMAIL,
    BOT_NAME,
    CALVER_REPOS,
    FLEET_MANIFEST,
    FRONTEND_TEMPLATE_DIR,
    PAIRED_SYNC_CONFIGS,
    PILOT_REPOS,
    SYNC_BRANCH,
    TEMPLATE_INTERNAL_SCRIPTS,
    TEMPLATE_LOCAL_DIR,
    TEMPLATE_REPO,
    TEMPLATE_VERSION,
)
from .kits import (
    sync_addon_ui_kit,
    sync_flutter_tokens_kit,
    sync_frontend_ui_kit,
)
from .manifest import load_fleet_manifest, resolve_all_targets
from .models import (
    ChangeEntry,
    SyncChangeSet,
    collect_template_script_versions,
    extract_script_version,
    extract_workflow_ref,
    file_sha12,
)
from .renovate import ensure_renovate_template_rule, ensure_renovate_v1_rule
from .repo_files import run_cmd
from .summary import build_dynamic_pr_summary, build_markdown_diff_pr_body

__all__ = [
    "BOT_APP_LINK",
    "BOT_EMAIL",
    "BOT_NAME",
    "CALVER_REPOS",
    "FLEET_MANIFEST",
    "FRONTEND_TEMPLATE_DIR",
    "PAIRED_SYNC_CONFIGS",
    "PILOT_REPOS",
    "SYNC_BRANCH",
    "TEMPLATE_INTERNAL_SCRIPTS",
    "TEMPLATE_LOCAL_DIR",
    "TEMPLATE_REPO",
    "TEMPLATE_VERSION",
    "ChangeEntry",
    "SyncChangeSet",
    "apply_v5_frontend_codemod",
    "build_dynamic_pr_summary",
    "build_markdown_diff_pr_body",
    "collect_template_script_versions",
    "ensure_renovate_template_rule",
    "ensure_renovate_v1_rule",
    "extract_script_version",
    "extract_workflow_ref",
    "file_sha12",
    "get_caller_workflow_ai_solver",
    "get_caller_workflow_bot",
    "get_caller_workflow_ci",
    "get_caller_workflow_close_fixed_issues",
    "get_caller_workflow_deploy_docs",
    "get_caller_workflow_dev_bump",
    "get_caller_workflow_ha_config_test",
    "get_caller_workflow_issue_triage",
    "get_caller_workflow_link_checker",
    "get_caller_workflow_linter",
    "get_caller_workflow_openhands",
    "get_caller_workflow_pr_reviewer",
    "get_caller_workflow_release",
    "get_caller_workflow_scheduled_beta",
    "get_caller_workflow_security_scanner",
    "get_caller_workflow_template_sync_pr",
    "load_fleet_manifest",
    "resolve_all_targets",
    "run_cmd",
    "sync_addon_ui_kit",
    "sync_flutter_tokens_kit",
    "sync_frontend_ui_kit",
]
