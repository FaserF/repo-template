#!/usr/bin/env python3
"""Fleet Template Synchronizer for @FaserF GitHub Repositories.

Standardizes workflows, issue triage, agent guidelines, and community health files
using FaserF/repo-template as the central source of truth, with per-script version
tracking and dynamic PR summaries.
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

import yaml

if __package__ == "scripts":
    from scripts.template_sync_lib import (
        CALVER_REPOS,
        PAIRED_SYNC_CONFIGS,
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        ChangeEntry,
        SyncChangeSet,
        build_dynamic_pr_summary,
        collect_template_script_versions,
        ensure_renovate_template_rule,
        extract_script_version,
        extract_workflow_ref,
        get_caller_workflow_ai_solver,
        get_caller_workflow_bot,
        get_caller_workflow_ci,
        get_caller_workflow_close_fixed_issues,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_dev_bump,
        get_caller_workflow_issue_triage,
        get_caller_workflow_link_checker,
        get_caller_workflow_linter,
        get_caller_workflow_pr_reviewer,
        get_caller_workflow_release,
        get_caller_workflow_scheduled_beta,
        get_caller_workflow_security_scanner,
        get_caller_workflow_template_sync_pr,
    )
else:
    from template_sync_lib import (  # type: ignore[import-not-found,no-redef]
        CALVER_REPOS,
        PAIRED_SYNC_CONFIGS,
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        ChangeEntry,
        SyncChangeSet,
        build_dynamic_pr_summary,
        collect_template_script_versions,
        ensure_renovate_template_rule,
        extract_script_version,
        extract_workflow_ref,
        get_caller_workflow_ai_solver,
        get_caller_workflow_bot,
        get_caller_workflow_ci,
        get_caller_workflow_close_fixed_issues,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_dev_bump,
        get_caller_workflow_issue_triage,
        get_caller_workflow_link_checker,
        get_caller_workflow_linter,
        get_caller_workflow_pr_reviewer,
        get_caller_workflow_release,
        get_caller_workflow_scheduled_beta,
        get_caller_workflow_security_scanner,
        get_caller_workflow_template_sync_pr,
    )

__version__ = "1.5.0"

logging.basicConfig(
    level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s"
)
log = logging.getLogger("fleet_template_sync")

PILOT_REPOS = [
    "FaserF/ShieldDNS",
    "FaserF/hassio-addons",
    "FaserF/ha-openwrt",
    "FaserF/ha-whatsapp",
]

TEMPLATE_LOCAL_DIR = Path(
    os.environ.get(
        "TEMPLATE_DIR",
        Path(__file__).resolve().parent.parent
        if (Path(__file__).resolve().parent.parent / "AGENTS.md").exists()
        else "c:/Users/fabian/GitHub/repo-template",
    )
)

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"
BOT_APP_LINK = "https://github.com/apps/faserf-hermes-agent"


def run_cmd(
    cmd: list[str], cwd: Path | None = None, env: dict[str, str] | None = None
) -> tuple[int, str, str]:
    """Run subprocess command and return exit code, stdout, stderr."""
    res = subprocess.run(
        cmd,
        cwd=cwd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
        check=False,
    )
    return res.returncode, res.stdout.strip(), res.stderr.strip()


def detect_repo_type(repo_name: str, work_dir: Path) -> str:
    """Classify repository across all 11 FaserF archetypes."""
    try:
        from scripts.ci_matrix_detect import detect_archetype, load_repo_config
    except ImportError:
        from ci_matrix_detect import detect_archetype, load_repo_config  # type: ignore[import-not-found,no-redef]

    cfg = load_repo_config(work_dir)
    if cfg.get("type"):
        return detect_archetype(work_dir, cfg)
    lower_name = repo_name.lower()
    if lower_name == "hassio-addons" or lower_name.endswith("-addons"):
        return "ha-addon"
    if lower_name.startswith("ha-") and (work_dir / "custom_components").is_dir():
        return "ha-integration"
    return detect_archetype(work_dir, cfg)


def sanitize_no_personal_links(content: str) -> str:
    """Replace personal domain references (fabiseitz.de) with official GitHub App link."""
    content = re.sub(
        r"\[([^\]]+)\]\(https?://(?:[a-zA-Z0-9\-_]+\.)?fabiseitz\.de[^\)]*\)",
        r"[\1](" + BOT_APP_LINK + ")",
        content,
    )
    content = re.sub(
        r"https?://(?:[a-zA-Z0-9\-_]+\.)?fabiseitz\.de[^\s\)\"\'>]*",
        BOT_APP_LINK,
        content,
    )
    return content


def _sync_frontend_ui_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    hermes_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> bool:
    """Sync canonical @faserf/ha-ui kit ONLY when explicitly opted-in via hermes-repo.yml or template-sync.json."""
    fe = (
        hermes_cfg.get("frontend")
        if isinstance(hermes_cfg.get("frontend"), dict)
        else {}
    )
    fe_enabled = bool(
        fe.get("enabled") is True and fe.get("mode", "ha-panel") == "ha-panel"
    )
    if not (fe_enabled or prev_manifest.get("has_frontend_panel") is True):
        return False

    template_root = Path(__file__).resolve().parent.parent / "frontend-template"
    if not template_root.is_dir():
        return True

    shared_dir = clone_path / "frontend" / "shared"
    ha_ui_dest = shared_dir / "ha-ui"
    ha_ui_dest.mkdir(parents=True, exist_ok=True)

    pairs: list[tuple[Path, Path]] = []
    for root_file in ("ha-panel-shell.ts", "vite-repo-meta.ts"):
        src_p = template_root / root_file
        if src_p.is_file():
            pairs.append((src_p, shared_dir / root_file))
    ha_ui_src = template_root / "ha-ui"
    if ha_ui_src.is_dir():
        for src_file in ha_ui_src.glob("*.ts"):
            pairs.append((src_file, ha_ui_dest / src_file.name))
    tokens_src = template_root / "shared-tokens" / "faserf-tokens.css"
    if tokens_src.is_file():
        pairs.append((tokens_src, shared_dir / "faserf-tokens.css"))
    themes_src = template_root / "shared-tokens" / "faserf-themes.css"
    if themes_src.is_file():
        pairs.append((themes_src, shared_dir / "faserf-themes.css"))
    fonts_src = template_root / "shared-tokens" / "fonts"
    if fonts_src.is_dir():
        (shared_dir / "fonts").mkdir(parents=True, exist_ok=True)
        for font_file in fonts_src.iterdir():
            if font_file.is_file():
                pairs.append((font_file, shared_dir / "fonts" / font_file.name))
    # Sync lightweight @faserf/pwa-core resilience sources (NO Service Worker for ha-panel)
    pwa_src = template_root / "pwa-core" / "src"
    if pwa_src.is_dir():
        pwa_dest = shared_dir / "pwa-core"
        pwa_dest.mkdir(parents=True, exist_ok=True)
        for fname in ("offline-queue.ts", "network-supervisor.ts", "performance-engine.ts", "favicon-status.ts"):
            cand = pwa_src / fname
            if cand.is_file():
                pairs.append((cand, pwa_dest / fname))

    for src, dst in pairs:
        new_bytes = src.read_bytes()
        if dst.is_file() and dst.read_bytes() == new_bytes:
            continue
        action = "updated" if dst.is_file() else "added"
        dst.write_bytes(new_bytes)
        changes.scripts.append(
            ChangeEntry(
                name=f"frontend/shared/{dst.relative_to(shared_dir).as_posix()}",
                action=action,
                note="Synced canonical @faserf/ha-ui panel kit from repo-template",
            )
        )

    # Scaffold starter panel files if frontend.enabled is true and panel entrypoint is missing
    if fe_enabled and not (clone_path / "frontend" / "panel" / "src" / "index.ts").is_file():
        cc_dir = clone_path / "custom_components"
        if cc_dir.is_dir():
            for comp in sorted(cc_dir.iterdir()):
                if comp.is_dir() and (comp / "manifest.json").is_file():
                    from scripts.scaffold_lib import scaffold_ha_panel

                    panel_cfg = fe.get("panel") if isinstance(fe.get("panel"), dict) else {}
                    title = str(
                        (hermes_cfg.get("readme") or {}).get("title")
                        or comp.name.replace("_", " ").title()
                    )
                    scaffolded = scaffold_ha_panel(
                        clone_path,
                        domain=comp.name,
                        title=title,
                        show_in_sidebar=bool(panel_cfg.get("show_in_sidebar", False)),
                        icon=str(panel_cfg.get("icon") or "mdi:puzzle"),
                        overwrite=False,
                    )
                    for rel in scaffolded:
                        if not rel.startswith("frontend/shared/"):
                            changes.scripts.append(
                                ChangeEntry(
                                    name=rel,
                                    action="added",
                                    note="Scaffolded unified HA-UI panel",
                                )
                            )
                    break
    return True


def _sync_addon_ui_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    hermes_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> bool:
    """Sync canonical React addon-ui kit & tokens into hassio-addons/.shared/addon_ui."""
    fe = (
        hermes_cfg.get("frontend")
        if isinstance(hermes_cfg.get("frontend"), dict)
        else {}
    )
    fe_enabled = bool(fe.get("enabled") is True and fe.get("mode") == "addon-ui")
    if not (fe_enabled or prev_manifest.get("has_addon_ui") is True):
        return False

    template_root = Path(__file__).resolve().parent.parent / "frontend-template"
    addon_src = template_root / "addon-ui"
    tokens_src = template_root / "shared-tokens" / "faserf-tokens.css"
    if not addon_src.is_dir():
        return True

    dest = clone_path / ".shared" / "addon_ui"
    dest.mkdir(parents=True, exist_ok=True)
    pairs: list[tuple[Path, Path]] = [
        (f, dest / f.name) for f in addon_src.glob("*.ts*")
    ]
    if tokens_src.is_file():
        pairs.append((tokens_src, dest / "faserf-tokens.css"))
    themes_src = template_root / "shared-tokens" / "faserf-themes.css"
    if themes_src.is_file():
        pairs.append((themes_src, dest / "faserf-themes.css"))
    fonts_src = template_root / "shared-tokens" / "fonts"
    if fonts_src.is_dir():
        (dest / "fonts").mkdir(parents=True, exist_ok=True)
        for font_file in fonts_src.iterdir():
            if font_file.is_file():
                pairs.append((font_file, dest / "fonts" / font_file.name))

    for src, dst in pairs:
        new_bytes = src.read_bytes()
        if dst.is_file() and dst.read_bytes() == new_bytes:
            continue
        action = "updated" if dst.is_file() else "added"
        dst.write_bytes(new_bytes)
        rel_name = dst.relative_to(dest).as_posix()
        changes.scripts.append(
            ChangeEntry(
                name=f".shared/addon_ui/{rel_name}",
                action=action,
                note="Synced canonical React addon-ui kit from repo-template",
            )
        )
    return True


def _sync_flutter_tokens_kit(
    clone_path: Path,
    prev_manifest: dict[str, Any],
    hermes_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> bool:
    """Sync canonical faserf_tokens.dart into Flutter repos when frontend.mode == 'flutter'."""
    fe = (
        hermes_cfg.get("frontend")
        if isinstance(hermes_cfg.get("frontend"), dict)
        else {}
    )
    fe_enabled = bool(fe.get("enabled") is True and fe.get("mode") == "flutter")
    if not (fe_enabled or prev_manifest.get("has_flutter_tokens") is True):
        return False

    tokens_src = (
        Path(__file__).resolve().parent.parent
        / "frontend-template"
        / "shared-tokens"
        / "faserf_tokens.dart"
    )
    if not tokens_src.is_file():
        return True

    rel_target = str(fe.get("flutter_tokens_path") or "lib/theme/faserf_tokens.dart")
    dst = clone_path / rel_target
    dst.parent.mkdir(parents=True, exist_ok=True)
    new_txt = tokens_src.read_text(encoding="utf-8")
    if not dst.is_file() or dst.read_text(encoding="utf-8") != new_txt:
        action = "updated" if dst.is_file() else "added"
        dst.write_text(new_txt, encoding="utf-8")
        changes.scripts.append(
            ChangeEntry(
                name=rel_target,
                action=action,
                note="Synced canonical FaserF Flutter design tokens from repo-template",
            )
        )
    return True


def _load_sync_manifest(github_dir: Path) -> dict[str, Any]:
    manifest_path = github_dir / "template-sync.json"
    if manifest_path.is_file():
        try:
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (OSError, json.JSONDecodeError) as err:
            log.debug("Could not read %s: %s", manifest_path, err)
    return {}


def _write_workflow_tracked(
    workflows_dir: Path,
    filename: str,
    new_content: str,
    changes: SyncChangeSet,
    note: str = "",
) -> None:
    target = workflows_dir / filename
    if target.is_file():
        old_content = target.read_text(encoding="utf-8", errors="ignore")
        if old_content == new_content:
            return
        old_ref = extract_workflow_ref(old_content)
        target.write_text(new_content, encoding="utf-8")
        changes.workflows.append(
            ChangeEntry(
                name=filename,
                action="updated",
                old_ver=old_ref,
                new_ver=TEMPLATE_VERSION,
                note=note or "Aligned caller workflow with repo-template",
            )
        )
    else:
        target.write_text(new_content, encoding="utf-8")
        changes.workflows.append(
            ChangeEntry(
                name=filename,
                action="added",
                old_ver="—",
                new_ver=TEMPLATE_VERSION,
                note=note or "Added missing template caller workflow",
            )
        )


def _sync_hermes_repo_yml(
    github_dir: Path,
    repo_full_name: str,
    repo_type: str,
    changes: SyncChangeSet,
) -> None:
    hermes_path = github_dir / "repo-config.yml"
    legacy_path = github_dir / "hermes-repo.yml"
    if not hermes_path.is_file() and legacy_path.is_file():
        hermes_path.write_text(
            legacy_path.read_text(encoding="utf-8"), encoding="utf-8"
        )
        legacy_path.unlink()
        changes.configs.append(
            ChangeEntry(
                name=".github/repo-config.yml",
                action="updated",
                note="Migrated .github/hermes-repo.yml -> .github/repo-config.yml",
            )
        )
    if not hermes_path.is_file():
        releases_block: dict[str, Any] = {
            "enabled": True,
            "version_scheme": "calver" if repo_full_name in CALVER_REPOS else "auto",
            "changelog_file": False,
            "post_dev_bump": repo_type != "ha-addon",
            "auto_beta": repo_type != "ha-addon",
        }
        if repo_full_name in PAIRED_SYNC_CONFIGS:
            releases_block["release_sync"] = PAIRED_SYNC_CONFIGS[repo_full_name]
        hermes_data: dict[str, Any] = {
            "type": repo_type,
            "profile": "full",
            "ai_solver": {
                "enabled": True,
                "auto_triage": True,
                "interactive_commands": True,
            },
            "code_review": {"enabled": True},
            "releases": releases_block,
            "permissions": {
                "allow_collaborators": True,
                "public_actions": ["review", "help"],
                "restricted_actions": ["resolve", "autofix", "pause"],
            },
        }
        hermes_path.write_text(
            "# Hermes Fleet Configuration\n"
            + yaml.safe_dump(hermes_data, sort_keys=False),
            encoding="utf-8",
        )
        changes.configs.append(
            ChangeEntry(
                name=".github/repo-config.yml",
                action="added",
                new_ver="1.2",
                note="Created repository configuration",
            )
        )
        return

    raw_text = hermes_path.read_text(encoding="utf-8")
    try:
        data = yaml.safe_load(raw_text) or {}
    except yaml.YAMLError:
        return
    if not isinstance(data, dict):
        return

    updated = False
    notes: list[str] = []
    releases = data.setdefault("releases", {})
    if not isinstance(releases, dict):
        return

    if repo_full_name in CALVER_REPOS and releases.get("version_scheme") != "calver":
        releases["version_scheme"] = "calver"
        updated = True
        notes.append("configured version_scheme=calver")

    if repo_full_name in PAIRED_SYNC_CONFIGS:
        desired_sync = PAIRED_SYNC_CONFIGS[repo_full_name]
        if releases.get("release_sync") != desired_sync:
            releases["release_sync"] = desired_sync
            updated = True
            notes.append(f"enabled release_sync -> {desired_sync['counterpart_repo']}")

    if updated:
        hermes_path.write_text(
            "# Repository Configuration\n" + yaml.safe_dump(data, sort_keys=False),
            encoding="utf-8",
        )
        changes.configs.append(
            ChangeEntry(
                name=".github/repo-config.yml",
                action="updated",
                note=", ".join(notes),
            )
        )


def _sync_scripts_and_files(
    clone_path: Path,
    repo_full_name: str,
    repo_type: str,
    prev_manifest: dict[str, Any],
    template_scripts: dict[str, str],
    hermes_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> None:
    if not TEMPLATE_LOCAL_DIR.exists():
        return

    for src_rel in [
        "AGENTS.md",
        "LICENSE",
        "SECURITY.md",
        ".gitignore",
        ".gitattributes",
        ".markdownlint-cli2.jsonc",
        ".github/FUNDING.yml",
        ".github/CODEOWNERS",
        ".github/PULL_REQUEST_TEMPLATE.md",
        ".github/changelog-config.json",
        ".github/labeler.yml",
        ".github/workflows/labeler.yml",
        ".github/workflows/deprecated-guard.yml",
        ".github/renovate.json",
        ".github/ISSUE_TEMPLATE/bug_report.yml",
        ".github/ISSUE_TEMPLATE/feature_request.yml",
        ".github/ISSUE_TEMPLATE/config.yml",
    ]:
        src_path = TEMPLATE_LOCAL_DIR / src_rel
        dst_path = clone_path / src_rel
        if not src_path.exists():
            continue
        if (
            src_rel == ".github/renovate.json"
            and (clone_path / "renovate.json").exists()
        ):
            continue
        issue_tpl_cfg = (
            hermes_cfg.get("issue_templates")
            if isinstance(hermes_cfg.get("issue_templates"), dict)
            else {}
        )
        if (
            src_rel.startswith(".github/ISSUE_TEMPLATE/")
            and issue_tpl_cfg.get("enabled") is False
        ):
            continue
        if dst_path.exists() and src_rel in [
            "AGENTS.md",
            "LICENSE",
            "SECURITY.md",
            ".gitignore",
            ".markdownlint-cli2.jsonc",
            ".github/renovate.json",
        ]:
            continue

        had_file = dst_path.exists()
        old_txt = (
            dst_path.read_text(encoding="utf-8", errors="ignore") if had_file else ""
        )
        dst_path.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src_path, dst_path)

        if src_rel == ".github/ISSUE_TEMPLATE/config.yml":
            cfg_txt = dst_path.read_text(encoding="utf-8").replace(
                "FaserF/repo-template/discussions", f"{repo_full_name}/discussions"
            )
            dst_path.write_text(cfg_txt, encoding="utf-8")
        elif src_rel == "SECURITY.md":
            sec_txt = dst_path.read_text(encoding="utf-8").replace(
                "FaserF/repo-template/security/advisories/new",
                f"{repo_full_name}/security/advisories/new",
            )
            dst_path.write_text(sec_txt, encoding="utf-8")

        new_txt = dst_path.read_text(encoding="utf-8", errors="ignore")
        if not had_file:
            changes.configs.append(ChangeEntry(name=src_rel, action="added"))
        elif new_txt != old_txt:
            changes.configs.append(ChangeEntry(name=src_rel, action="updated"))

    prev_scripts: dict[str, str] = (
        prev_manifest.get("scripts", {})
        if isinstance(prev_manifest.get("scripts"), dict)
        else {}
    )
    src_scripts_dir = TEMPLATE_LOCAL_DIR / "scripts"
    keep_local = repo_type == "ha-addon"

    for script_name, new_ver in template_scripts.items():
        src_file = src_scripts_dir / script_name
        dst_script = clone_path / "scripts" / script_name
        legacy_script = clone_path / ".github" / "scripts" / script_name
        old_ver = prev_scripts.get(script_name, "—")

        if legacy_script.is_file():
            legacy_ver = extract_script_version(
                legacy_script.read_text(encoding="utf-8", errors="ignore")
            )
            old_ver = legacy_ver if old_ver == "—" else old_ver
            legacy_script.unlink()
            changes.scripts.append(
                ChangeEntry(
                    name=f".github/scripts/{script_name}",
                    action="removed",
                    old_ver=old_ver,
                    new_ver=new_ver,
                    note="Migrated to central repo-template runner scripts",
                )
            )

        if keep_local:
            if dst_script.is_file():
                old_local_ver = extract_script_version(
                    dst_script.read_text(encoding="utf-8", errors="ignore")
                )
                if dst_script.read_text(
                    encoding="utf-8", errors="ignore"
                ) != src_file.read_text(encoding="utf-8"):
                    shutil.copy2(src_file, dst_script)
                    changes.scripts.append(
                        ChangeEntry(
                            name=f"scripts/{script_name}",
                            action="updated",
                            old_ver=old_local_ver,
                            new_ver=new_ver,
                            note="Updated local addon template script",
                        )
                    )
            elif script_name in (
                "generate_changelog.py",
                "changelog_lib.py",
                "version_manager.py",
                "release_sync.py",
            ):
                dst_script.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src_file, dst_script)
                changes.scripts.append(
                    ChangeEntry(
                        name=f"scripts/{script_name}",
                        action="added",
                        old_ver="—",
                        new_ver=new_ver,
                        note="Added local addon release/changelog helper",
                    )
                )
        else:
            if dst_script.is_file():
                old_local_ver = extract_script_version(
                    dst_script.read_text(encoding="utf-8", errors="ignore")
                )
                dst_script.unlink()
                changes.scripts.append(
                    ChangeEntry(
                        name=f"scripts/{script_name}",
                        action="removed",
                        old_ver=old_local_ver,
                        new_ver=new_ver,
                        note="Removed redundant local copy (loaded centrally by reusable workflows)",
                    )
                )
            elif old_ver != new_ver:
                changes.scripts.append(
                    ChangeEntry(
                        name=script_name,
                        action="centralized",
                        old_ver=old_ver,
                        new_ver=new_ver,
                        note="Central script version updated in repo-template",
                    )
                )


def apply_sync_to_clone(
    clone_path: Path,
    repo_full_name: str,
    template_dir: Path | None = None,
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

    prev_manifest = _load_sync_manifest(github_dir)
    template_scripts = collect_template_script_versions(tpl_dir)

    _sync_hermes_repo_yml(github_dir, repo_full_name, repo_type, changes)
    hermes_cfg_pre: dict[str, Any] = {}
    cfg_pre_path = (
        github_dir / "repo-config.yml"
        if (github_dir / "repo-config.yml").is_file()
        else github_dir / "hermes-repo.yml"
    )
    if cfg_pre_path.is_file():
        loaded_pre = yaml.safe_load(cfg_pre_path.read_text(encoding="utf-8"))
        if isinstance(loaded_pre, dict):
            hermes_cfg_pre = loaded_pre
    _sync_scripts_and_files(
        clone_path,
        repo_full_name,
        repo_type,
        prev_manifest,
        template_scripts,
        hermes_cfg_pre,
        changes,
    )

    for obsolete in [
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
    ]:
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
                    new_ver="@v1",
                    note="Removed redundant local reusable workflow (centralized in FaserF/repo-template)",
                )
            )

    hermes_cfg: dict[str, Any] = {}
    if repo_type != "ha-addon":
        hermes_yml = (
            github_dir / "repo-config.yml"
            if (github_dir / "repo-config.yml").is_file()
            else github_dir / "hermes-repo.yml"
        )
        if hermes_yml.is_file():
            try:
                loaded = yaml.safe_load(hermes_yml.read_text(encoding="utf-8"))
                if isinstance(loaded, dict):
                    hermes_cfg = loaded
            except yaml.YAMLError:
                pass

        has_custom_ci = bool(hermes_cfg.get("custom_ci"))
        ci_path = workflows_dir / "ci.yml"
        if (
            not has_custom_ci
            and ci_path.is_file()
            and TEMPLATE_REPO
            not in ci_path.read_text(encoding="utf-8", errors="ignore")
        ):
            has_custom_ci = True
        if not has_custom_ci and repo_type != "ha-integration":
            for candidate in ["test.yml", "tests.yml", "build.yml", "pipeline.yml"]:
                c_path = workflows_dir / candidate
                if c_path.exists() and TEMPLATE_REPO not in c_path.read_text(
                    encoding="utf-8", errors="ignore"
                ):
                    has_custom_ci = True
                    break
        if not has_custom_ci:
            _write_workflow_tracked(
                workflows_dir, "ci.yml", get_caller_workflow_ci(repo_type), changes
            )

        has_custom_release = bool(hermes_cfg.get("custom_release"))
        rel_path = workflows_dir / "release.yml"
        if (
            not has_custom_release
            and rel_path.is_file()
            and TEMPLATE_REPO
            not in rel_path.read_text(encoding="utf-8", errors="ignore")
        ):
            has_custom_release = True
        if not has_custom_release:
            _write_workflow_tracked(
                workflows_dir,
                "release.yml",
                get_caller_workflow_release(),
                changes,
                note="Supports SemVer, CalVer, X.Y.Z.N hotfix, post_dev_bump & optional counterpart sync",
            )
        _write_workflow_tracked(
            workflows_dir,
            "dev-bump.yml",
            get_caller_workflow_dev_bump(),
            changes,
            note="Increments X.Y.(Z+1)-devN -> -dev(N+1) on merged code PRs",
        )
        _write_workflow_tracked(
            workflows_dir,
            "scheduled-beta.yml",
            get_caller_workflow_scheduled_beta(),
            changes,
            note="Intelligent weekly Beta release evaluator (7d cooldown + meaningful commits)",
        )

    _write_workflow_tracked(
        workflows_dir, "linter.yml", get_caller_workflow_linter(), changes
    )
    _write_workflow_tracked(
        workflows_dir, "issue-triage.yml", get_caller_workflow_issue_triage(), changes
    )
    _write_workflow_tracked(
        workflows_dir, "hermes-bot.yml", get_caller_workflow_bot(), changes
    )
    _write_workflow_tracked(
        workflows_dir,
        "ai-solver.yml",
        get_caller_workflow_ai_solver(),
        changes,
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
    _write_workflow_tracked(
        workflows_dir, "pr-reviewer.yml", get_caller_workflow_pr_reviewer(), changes
    )
    _write_workflow_tracked(
        workflows_dir,
        "security-scanner.yml",
        get_caller_workflow_security_scanner(),
        changes,
    )
    _write_workflow_tracked(
        workflows_dir, "link-checker.yaml", get_caller_workflow_link_checker(), changes
    )
    _write_workflow_tracked(
        workflows_dir,
        "close-fixed-issues.yaml",
        get_caller_workflow_close_fixed_issues(),
        changes,
    )
    _write_workflow_tracked(
        workflows_dir,
        "template-sync-pr.yml",
        get_caller_workflow_template_sync_pr(),
        changes,
    )
    pages_cfg = (
        hermes_cfg.get("pages") if isinstance(hermes_cfg.get("pages"), dict) else {}
    )
    if (clone_path / "mkdocs.yml").is_file() or pages_cfg.get("enabled") is True:
        _write_workflow_tracked(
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

    sponsors_cfg = (
        hermes_cfg.get("sponsors")
        if isinstance(hermes_cfg.get("sponsors"), dict)
        else {}
    )
    owner = repo_full_name.split("/", 1)[0] if "/" in repo_full_name else ""
    sponsors_enabled = (
        sponsors_cfg.get("enabled")
        if "enabled" in sponsors_cfg
        else (owner.lower() == "faserf")
    )
    if sponsors_enabled:
        gh_sponsor = str(
            sponsors_cfg.get("github")
            or ("FaserF" if owner.lower() == "faserf" else "")
        ).strip()
        kofi_sponsor = str(sponsors_cfg.get("kofi") or "").strip()
        paypal_sponsor = str(
            sponsors_cfg.get("paypal")
            or ("FaserF" if owner.lower() == "faserf" else "")
        ).strip()
        funding_lines: list[str] = []
        if gh_sponsor:
            funding_lines.append(f"github: {gh_sponsor}")
        if kofi_sponsor:
            funding_lines.append(f"ko_fi: {kofi_sponsor}")
        if paypal_sponsor:
            funding_lines.append(f"custom: ['https://paypal.me/{paypal_sponsor}']")
        if funding_lines:
            funding_path = github_dir / "FUNDING.yml"
            funding_txt = "\n".join(funding_lines) + "\n"
            if (
                not funding_path.is_file()
                or funding_path.read_text(encoding="utf-8") != funding_txt
            ):
                action = "updated" if funding_path.is_file() else "added"
                funding_path.write_text(funding_txt, encoding="utf-8", newline="\n")
                changes.configs.append(
                    ChangeEntry(name=".github/FUNDING.yml", action=action)
                )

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

    if hermes_cfg.get("deprecated"):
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
    else:
        ren_cfg = (
            hermes_cfg.get("renovate")
            if isinstance(hermes_cfg.get("renovate"), dict)
            else {}
        )
        if ren_cfg.get("enabled") is not False:
            if (
                not (github_dir / "renovate.json").is_file()
                and not (clone_path / "renovate.json").is_file()
            ):
                tpl_ren = TEMPLATE_LOCAL_DIR / ".github" / "renovate.json"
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

    for f in github_dir.rglob("*.y*ml"):
        try:
            txt = f.read_text(encoding="utf-8")
            sanitized = sanitize_no_personal_links(txt)
            if sanitized != txt:
                f.write_text(sanitized, encoding="utf-8")
        except OSError as err:
            log.debug("Skipping YAML sanitization for %s: %s", f, err)

    has_frontend_panel = _sync_frontend_ui_kit(
        clone_path, prev_manifest, hermes_cfg, changes
    )
    has_addon_ui = _sync_addon_ui_kit(clone_path, prev_manifest, hermes_cfg, changes)
    has_flutter_tokens = _sync_flutter_tokens_kit(
        clone_path, prev_manifest, hermes_cfg, changes
    )

    try:
        from scripts.ha_config_flow_sync import sync_ha_config_flow_base
    except ImportError:
        from ha_config_flow_sync import sync_ha_config_flow_base  # type: ignore[import-not-found,no-redef]
    sync_ha_config_flow_base(
        clone_path, repo_type, hermes_cfg, changes, ChangeEntry, TEMPLATE_LOCAL_DIR
    )

    manifest_path = github_dir / "template-sync.json"
    if changes.has_changes() or not manifest_path.is_file():
        new_manifest: dict[str, Any] = {
            "template_repo": TEMPLATE_REPO,
            "template_ref": TEMPLATE_VERSION,
            "sync_tool_version": __version__,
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


def _find_open_template_prs(repo_full_name: str) -> list[dict[str, Any]]:
    """Return open template-sync PRs on repo_full_name, newest first."""
    code, out, _ = run_cmd(
        [
            "gh",
            "pr",
            "list",
            "--repo",
            repo_full_name,
            "--state",
            "open",
            "--limit",
            "30",
            "--json",
            "number,title,headRefName,author",
        ]
    )
    if code != 0 or not out:
        return []
    try:
        prs = json.loads(out)
    except json.JSONDecodeError:
        return []
    matched: list[dict[str, Any]] = []
    for pr in prs:
        head = str(pr.get("headRefName") or "")
        title = str(pr.get("title") or "").lower()
        author = str((pr.get("author") or {}).get("login") or "").lower()
        is_bot = "faserf-hermes-agent" in author
        if head == "chore/standardize-hermes-template" or (
            is_bot
            and (
                "repo-template" in title
                or "standardize" in title
                or "template" in head.lower()
            )
        ):
            matched.append(pr)
    matched.sort(
        key=lambda p: (
            p.get("headRefName") == "chore/standardize-hermes-template",
            int(p.get("number") or 0),
        ),
        reverse=True,
    )
    return matched


def sync_repository(repo_full_name: str, apply: bool = True) -> bool:
    """Clone, harmonize with FaserF/repo-template, and update existing PR via commit or open one."""
    log.info("Processing repository %s ...", repo_full_name)
    open_prs = _find_open_template_prs(repo_full_name)
    primary_pr = open_prs[0] if open_prs else None

    with tempfile.TemporaryDirectory() as tmp_dir:
        clone_path = Path(tmp_dir) / "repo"
        code, _, err = run_cmd(
            ["gh", "repo", "clone", repo_full_name, str(clone_path), "--", "--depth=1"]
        )
        if code != 0:
            log.error("Failed to clone %s: %s", repo_full_name, err)
            return False

        gh_token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
        if gh_token:
            run_cmd(
                [
                    "git",
                    "remote",
                    "set-url",
                    "origin",
                    f"https://x-access-token:{gh_token}@github.com/{repo_full_name}.git",
                ],
                cwd=clone_path,
            )

        branch_name = "chore/standardize-hermes-template"
        existing_tree = ""
        if primary_pr:
            branch_name = str(primary_pr["headRefName"])
            f_code, _, _ = run_cmd(
                ["git", "fetch", "origin", branch_name, "--depth=1"], cwd=clone_path
            )
            if f_code == 0:
                _, existing_tree, _ = run_cmd(
                    ["git", "rev-parse", "FETCH_HEAD^{tree}"], cwd=clone_path
                )
                existing_tree = existing_tree.strip()

        # Renovate-style: always apply sync cleanly on top of latest default branch
        run_cmd(["git", "checkout", "-B", branch_name], cwd=clone_path)

        changes = apply_sync_to_clone(clone_path, repo_full_name)
        _, status_out, _ = run_cmd(["git", "status", "--porcelain"], cwd=clone_path)
        if not status_out.strip():
            log.info("No changes needed for %s (already aligned).", repo_full_name)
            if primary_pr and apply:
                pr_num = str(primary_pr["number"])
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "close",
                        pr_num,
                        "--repo",
                        repo_full_name,
                        "--comment",
                        "Closed automatically: repository is already aligned with `FaserF/repo-template`.",
                    ],
                    cwd=clone_path,
                )
            return True

        pr_title, pr_body = build_dynamic_pr_summary(changes)
        if not apply:
            log.info(
                "[DRY-RUN] %s (%s) -> %s\n%s",
                repo_full_name,
                branch_name,
                pr_title,
                status_out,
            )
            return True

        run_cmd(["git", "config", "user.name", BOT_NAME], cwd=clone_path)
        run_cmd(["git", "config", "user.email", BOT_EMAIL], cwd=clone_path)
        run_cmd(["git", "add", "."], cwd=clone_path)
        run_cmd(["git", "commit", "-m", f"{pr_title}\n\n{pr_body}"], cwd=clone_path)

        _, new_tree, _ = run_cmd(["git", "rev-parse", "HEAD^{tree}"], cwd=clone_path)
        new_tree = new_tree.strip()

        # Skip redundant push if the existing PR already has the exact same file tree
        if primary_pr and existing_tree and new_tree == existing_tree:
            pr_num = str(primary_pr["number"])
            log.info(
                "PR #%s on %s already matches target tree; skipping duplicate push.",
                pr_num,
                repo_full_name,
            )
        else:
            push_cmd = (
                ["git", "push", "--force-with-lease", "-u", "origin", branch_name]
                if primary_pr
                else ["git", "push", "-u", "origin", branch_name]
            )
            code, _, push_err = run_cmd(push_cmd, cwd=clone_path)
            if code != 0:
                log.error("Failed to push branch to %s: %s", repo_full_name, push_err)
                return False

        if primary_pr:
            pr_num = str(primary_pr["number"])
            for dup in open_prs[1:]:
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "close",
                        str(dup["number"]),
                        "--repo",
                        repo_full_name,
                        "--comment",
                        f"Superseded by #{pr_num}.",
                    ],
                    cwd=clone_path,
                )
            run_cmd(
                [
                    "gh",
                    "pr",
                    "edit",
                    pr_num,
                    "--repo",
                    repo_full_name,
                    "--title",
                    pr_title,
                    "--body",
                    pr_body,
                ],
                cwd=clone_path,
            )
            log.info(
                "Updated existing open PR #%s for %s via commit.",
                pr_num,
                repo_full_name,
            )
            return True

        code, pr_out, pr_err = run_cmd(
            [
                "gh",
                "pr",
                "create",
                "--repo",
                repo_full_name,
                "--head",
                branch_name,
                "--title",
                pr_title,
                "--body",
                pr_body,
            ],
            cwd=clone_path,
        )
        if code == 0:
            log.info("Successfully created PR for %s: %s", repo_full_name, pr_out)
            return True
        if "already exists" in pr_err.lower():
            run_cmd(
                [
                    "gh",
                    "pr",
                    "edit",
                    branch_name,
                    "--repo",
                    repo_full_name,
                    "--title",
                    pr_title,
                    "--body",
                    pr_body,
                ],
                cwd=clone_path,
            )
            log.info("Updated existing PR for %s with dynamic summary.", repo_full_name)
            return True

        log.warning("PR creation had error on %s: %s", repo_full_name, pr_err)
        return False


def main() -> None:
    parser = argparse.ArgumentParser(description="Fleet Template Synchronizer")
    parser.add_argument(
        "--version", action="version", version=f"%(prog)s {__version__}"
    )
    parser.add_argument(
        "--pilot", action="store_true", help="Run only on the 4 pilot repositories"
    )
    parser.add_argument(
        "--all", action="store_true", help="Run across all non-fork FaserF repositories"
    )
    parser.add_argument(
        "--repos",
        nargs="+",
        help="Specific repositories to sync (e.g. FaserF/ShieldDNS)",
    )
    parser.add_argument(
        "--apply",
        action="store_true",
        help="Apply changes and open PRs (default is dry-run)",
    )
    parser.add_argument(
        "--local",
        action="store_true",
        help="Sync a local checked-out repository path in-place without cloning or opening PRs",
    )
    parser.add_argument(
        "--repo-path",
        default=".",
        help="Local repository path when --local is set (default: .)",
    )
    args = parser.parse_args()

    if args.local:
        repo_path = Path(args.repo_path).resolve()
        repo_name = args.repos[0] if args.repos else f"FaserF/{repo_path.name}"
        if not args.apply:
            with tempfile.TemporaryDirectory() as tmpdir:
                tmp_repo = Path(tmpdir) / repo_path.name
                shutil.copytree(
                    repo_path,
                    tmp_repo,
                    ignore=shutil.ignore_patterns(
                        ".git", "node_modules", ".venv", ".venv314"
                    ),
                )
                changes = apply_sync_to_clone(tmp_repo, repo_name)
                title, _ = build_dynamic_pr_summary(changes)
                log.info(
                    "[LOCAL DRY-RUN] %s -> %s (changes=%s)",
                    repo_name,
                    title,
                    changes.has_changes(),
                )
        else:
            changes = apply_sync_to_clone(repo_path, repo_name)
            title, _ = build_dynamic_pr_summary(changes)
            log.info(
                "[LOCAL APPLY] %s -> %s (changes=%s)",
                repo_name,
                title,
                changes.has_changes(),
            )
        return

    targets: list[str] = []
    if args.pilot:
        targets = PILOT_REPOS
    elif args.repos:
        targets = [r for item in args.repos for r in item.split() if r.strip()]
    elif args.all:
        code, out, err = run_cmd(
            [
                "gh",
                "repo",
                "list",
                "FaserF",
                "--limit",
                "100",
                "--json",
                "nameWithOwner,isFork,isArchived",
            ]
        )
        if code != 0:
            log.error("Failed to list repos: %s", err)
            sys.exit(1)
        for r in json.loads(out):
            if (
                not r.get("isFork")
                and not r.get("isArchived")
                and r.get("nameWithOwner") != TEMPLATE_REPO
            ):
                targets.append(r["nameWithOwner"])
    else:
        log.info(
            "No targets specified. Use --pilot, --repos, or --all. (Defaulting to --pilot)"
        )
        targets = PILOT_REPOS

    log.info("Selected %d target repositories for synchronization.", len(targets))
    successes = sum(1 for t in targets if sync_repository(t, apply=args.apply))
    log.info(
        "Completed template sync: %d/%d repositories processed successfully.",
        successes,
        len(targets),
    )


if __name__ == "__main__":
    main()
