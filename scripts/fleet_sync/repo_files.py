"""Repository file helpers: subprocess, archetype detection, config and script sync."""

from __future__ import annotations

import json
import logging
import re
import shutil
import subprocess
from pathlib import Path
from typing import Any

import yaml

from .constants import (
    BOT_APP_LINK,
    CALVER_REPOS,
    PAIRED_SYNC_CONFIGS,
    TEMPLATE_VERSION,
)
from .models import (
    ChangeEntry,
    SyncChangeSet,
    extract_script_version,
    extract_workflow_ref,
)

log = logging.getLogger("fleet_template_sync")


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
    """Classify repository across all FaserF archetypes."""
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
    """Replace personal domain references with official GitHub App link."""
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


def load_sync_manifest(github_dir: Path) -> dict[str, Any]:
    manifest_path = github_dir / "template-sync.json"
    if manifest_path.is_file():
        try:
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (OSError, json.JSONDecodeError) as err:
            log.debug("Could not read %s: %s", manifest_path, err)
    return {}


def write_workflow_tracked(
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


def sync_repo_config_yml(
    github_dir: Path,
    repo_full_name: str,
    repo_type: str,
    changes: SyncChangeSet,
    *,
    repo_meta: dict[str, Any] | None = None,
) -> None:
    """Create, migrate (``.github/hermes-repo.yml`` -> ``repo-config.yml``), or update repo config."""
    cfg_path = github_dir / "repo-config.yml"
    legacy_path = github_dir / "hermes-repo.yml"
    if not cfg_path.is_file() and legacy_path.is_file():
        cfg_path.write_text(legacy_path.read_text(encoding="utf-8"), encoding="utf-8")
        legacy_path.unlink()
        changes.configs.append(
            ChangeEntry(
                name=".github/repo-config.yml",
                action="updated",
                note="Migrated .github/hermes-repo.yml -> .github/repo-config.yml",
            )
        )
    if not cfg_path.is_file():
        releases_block: dict[str, Any] = {
            "enabled": True,
            "version_scheme": "calver" if repo_full_name in CALVER_REPOS else "auto",
            "changelog_file": False,
            "post_dev_bump": repo_type != "ha-addon",
            "auto_beta": repo_type != "ha-addon",
        }
        if repo_full_name in PAIRED_SYNC_CONFIGS:
            releases_block["release_sync"] = PAIRED_SYNC_CONFIGS[repo_full_name]
        cfg_data: dict[str, Any] = {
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
        cfg_path.write_text(
            "# Repository Configuration\n" + yaml.safe_dump(cfg_data, sort_keys=False),
            encoding="utf-8",
        )
        changes.configs.append(
            ChangeEntry(
                name=".github/repo-config.yml",
                action="added",
                new_ver=TEMPLATE_VERSION,
                note="Created repository configuration",
            )
        )
        return

    try:
        data = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
    except yaml.YAMLError as err:
        log.warning("Could not parse %s: %s", cfg_path, err)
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

    try:
        from scripts.readme_sections import reconcile_readme_config
    except ImportError:
        from readme_sections import reconcile_readme_config  # type: ignore[import-not-found,no-redef]
    readme_notes = reconcile_readme_config(
        github_dir.parent,
        repo_full_name,
        repo_type,
        data,
        repo_meta=repo_meta,
    )
    if readme_notes:
        updated = True
        notes.extend(readme_notes)

    if updated:
        cfg_path.write_text(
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


def sync_scripts_and_files(
    clone_path: Path,
    repo_full_name: str,
    repo_type: str,
    prev_manifest: dict[str, Any],
    template_scripts: dict[str, str],
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
    template_dir: Path,
) -> None:
    """Sync baseline community files and reconcile local vs centralized runner scripts."""
    if not template_dir.exists():
        return

    for src_rel in (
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
        ".github/ISSUE_TEMPLATE/bug_report.yml",
        ".github/ISSUE_TEMPLATE/feature_request.yml",
        ".github/ISSUE_TEMPLATE/config.yml",
    ):
        src_path = template_dir / src_rel
        dst_path = clone_path / src_rel
        if not src_path.exists():
            continue
        raw_issue_tpl = repo_cfg.get("issue_templates")
        issue_tpl_cfg: dict[str, Any] = (
            raw_issue_tpl if isinstance(raw_issue_tpl, dict) else {}
        )
        if (
            src_rel.startswith(".github/ISSUE_TEMPLATE/")
            and issue_tpl_cfg.get("enabled") is False
        ):
            continue
        if dst_path.exists() and src_rel in (
            "AGENTS.md",
            "LICENSE",
            "SECURITY.md",
            ".gitignore",
            ".markdownlint-cli2.jsonc",
        ):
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

    # Sync centralized Python lint/type configs into .github/faserf/
    py_cfg_dir = template_dir / "templates" / "python-config"
    is_python_repo = repo_type in ("ha-integration", "python", "ha-addon") or any(
        (clone_path / marker).exists()
        for marker in (
            "pyproject.toml",
            "custom_components",
            "requirements.txt",
            "requirements_test.txt",
        )
    )
    if is_python_repo and py_cfg_dir.is_dir():
        for cfg_name in ("ruff.toml", "mypy.ini"):
            src_cfg = py_cfg_dir / cfg_name
            if not src_cfg.is_file():
                continue
            dst_cfg = clone_path / ".github" / "faserf" / cfg_name
            had_cfg = dst_cfg.is_file()
            old_cfg = (
                dst_cfg.read_text(encoding="utf-8", errors="ignore") if had_cfg else ""
            )
            new_cfg = src_cfg.read_text(encoding="utf-8")
            if old_cfg != new_cfg:
                dst_cfg.parent.mkdir(parents=True, exist_ok=True)
                dst_cfg.write_text(new_cfg, encoding="utf-8", newline="\n")
                changes.configs.append(
                    ChangeEntry(
                        name=f".github/faserf/{cfg_name}",
                        action="updated" if had_cfg else "added",
                        note="Synced centralized Python toolchain config from repo-template",
                    )
                )

    # Sync centralized Jellyfin plugin toolchain files (nuget.config, global.json, build-local.ps1)
    jf_tpl_dir = template_dir / "templates" / "jellyfin-plugin"
    if repo_type == "jellyfin-plugin" and jf_tpl_dir.is_dir():
        for jf_name in ("nuget.config", "global.json", "build-local.ps1"):
            src_jf = jf_tpl_dir / jf_name
            if not src_jf.is_file():
                continue
            dst_jf = clone_path / jf_name
            had_jf = dst_jf.is_file()
            old_jf = (
                dst_jf.read_text(encoding="utf-8", errors="ignore") if had_jf else ""
            )
            new_jf = src_jf.read_text(encoding="utf-8")
            if old_jf != new_jf:
                dst_jf.write_text(new_jf, encoding="utf-8", newline="\n")
                changes.configs.append(
                    ChangeEntry(
                        name=jf_name,
                        action="updated" if had_jf else "added",
                        note="Synced centralized Jellyfin plugin toolchain file from repo-template",
                    )
                )

    prev_scripts: dict[str, str] = (
        prev_manifest.get("scripts", {})
        if isinstance(prev_manifest.get("scripts"), dict)
        else {}
    )
    src_scripts_dir = template_dir / "scripts"
    keep_local = repo_type == "ha-addon"
    addon_helpers = (
        "generate_changelog.py",
        "changelog_format.py",
        "changelog_lib.py",
        "version_manager.py",
        "version_bumpers.py",
        "release_sync.py",
    )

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
                    f".github/scripts/{script_name}",
                    "removed",
                    old_ver,
                    new_ver,
                    "Migrated to central repo-template runner scripts",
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
                            f"scripts/{script_name}",
                            "updated",
                            old_local_ver,
                            new_ver,
                            "Updated local addon template script",
                        )
                    )
            elif script_name in addon_helpers:
                dst_script.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src_file, dst_script)
                changes.scripts.append(
                    ChangeEntry(
                        f"scripts/{script_name}",
                        "added",
                        "—",
                        new_ver,
                        "Added local addon release/changelog helper",
                    )
                )
        elif dst_script.is_file():
            old_local_ver = extract_script_version(
                dst_script.read_text(encoding="utf-8", errors="ignore")
            )
            dst_script.unlink()
            changes.scripts.append(
                ChangeEntry(
                    f"scripts/{script_name}",
                    "removed",
                    old_local_ver,
                    new_ver,
                    "Removed redundant local copy (loaded centrally by reusable workflows)",
                )
            )
        elif old_ver != new_ver:
            changes.scripts.append(
                ChangeEntry(
                    script_name,
                    "centralized",
                    old_ver,
                    new_ver,
                    "Central script version updated in repo-template",
                )
            )


def seed_demo_fixture_if_missing(
    clone_path: Path,
    repo_type: str,
    changes: SyncChangeSet,
    template_dir: Path,
) -> None:
    """Seed canonical tests/fixtures/demo-data.json for HA integrations if absent."""
    dst = clone_path / "tests" / "fixtures" / "demo-data.json"
    tpl = template_dir / "frontend-template" / "scaffold" / "demo-data.json.template"
    if repo_type != "ha-integration" or dst.is_file() or not tpl.is_file():
        return

    domain = clone_path.name.replace("ha-", "").replace("-", "_")
    title = domain.replace("_", " ").title()
    cc_dir = clone_path / "custom_components"
    if cc_dir.is_dir():
        for manifest_path in sorted(cc_dir.glob("*/manifest.json")):
            try:
                manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
                if isinstance(manifest, dict):
                    domain = str(manifest.get("domain") or manifest_path.parent.name)
                    title = str(manifest.get("name") or title)
                    break
            except (OSError, json.JSONDecodeError) as err:
                log.debug("Could not parse %s: %s", manifest_path, err)

    slug = domain.replace("_", "-")
    panel_element = f"{slug}-panel"
    panel_entry = f"custom_components/{domain}/static/panel/{slug}-panel.js"
    content = (
        tpl.read_text(encoding="utf-8")
        .replace("__DOMAIN__", domain)
        .replace("__TITLE__", title)
        .replace("__PANEL_ELEMENT__", panel_element)
        .replace("__PANEL_ENTRY__", panel_entry)
    )
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(content, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            "tests/fixtures/demo-data.json",
            "added",
            note="Seeded shared test & Pages preview demo fixture",
        )
    )
