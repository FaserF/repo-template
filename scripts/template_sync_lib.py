#!/usr/bin/env python3
"""Helpers for dynamic Fleet Template Sync PRs, workflow callers, and script versioning."""

from __future__ import annotations

import hashlib
import json
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

__version__ = "1.5.0"

TEMPLATE_REPO = "FaserF/repo-template"
TEMPLATE_VERSION = "v1"

PAIRED_SYNC_CONFIGS: dict[str, dict[str, Any]] = {
    "FaserF/ha-whatsapp": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "whatsapp",
    },
    "FaserF/ha-traderepublic": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "traderepublic",
    },
    "FaserF/EntraMirror": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "EntraMirror",
        "sync_mode": "bump",
        "bump_level": "patch",
    },
    "FaserF/AegisBot": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "AegisBot",
        "sync_mode": "bump",
        "bump_level": "patch",
    },
}

CALVER_REPOS = {"FaserF/ha-db_infoscreen", "FaserF/ha-rewe"}


@dataclass
class ChangeEntry:
    """Represents a single tracked file/script/workflow change for PR notes."""

    name: str
    action: str  # added, updated, removed, centralized
    old_ver: str = "—"
    new_ver: str = "—"
    note: str = ""


@dataclass
class SyncChangeSet:
    """Aggregated changes detected during a repository template sync."""

    repo_full_name: str
    repo_type: str
    workflows: list[ChangeEntry] = field(default_factory=list)
    scripts: list[ChangeEntry] = field(default_factory=list)
    configs: list[ChangeEntry] = field(default_factory=list)

    def has_changes(self) -> bool:
        return bool(self.workflows or self.scripts or self.configs)


def extract_script_version(text: str) -> str:
    """Extract __version__ = '...' from a Python script."""
    m = re.search(r"""^__version__\s*=\s*["']([^"']+)["']""", text, re.MULTILINE)
    return m.group(1) if m else "legacy"


def file_sha12(text: str) -> str:
    """Short stable digest for detecting workflow content changes."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:12]


def collect_template_script_versions(template_dir: Path) -> dict[str, str]:
    """Return mapping of template script filenames to their __version__ strings."""
    scripts_dir = template_dir / "scripts"
    if not scripts_dir.is_dir():
        return {}
    versions: dict[str, str] = {}
    for p in sorted(scripts_dir.glob("*.py")):
        if p.name in ("fleet_template_sync.py", "template_sync_lib.py"):
            continue
        versions[p.name] = extract_script_version(p.read_text(encoding="utf-8"))
    return versions


def extract_workflow_ref(text: str) -> str:
    """Extract referenced template version/tag from a caller workflow YAML."""
    m = re.search(
        r"FaserF/repo-template/\.github/workflows/[^@\s]+@([^\s#]+)(?:\s*#\s*(v[\w.-]+))?",
        text,
    )
    if not m:
        return "custom/legacy"
    ref, comment_ver = m.group(1), m.group(2)
    return comment_ver or ref


def get_caller_workflow_ci(repo_type: str) -> str:
    return f"""name: CI

on:
  push:
    branches: [main, master]
    paths-ignore:
      - "docs/**"
      - "*.md"
      - ".github/ISSUE_TEMPLATE/**"
  pull_request:
    branches: [main, master]
    types: [opened, synchronize, reopened, ready_for_review, labeled]
    paths-ignore:
      - "docs/**"
      - "*.md"
      - ".github/ISSUE_TEMPLATE/**"
  release:
    types: [published]
  workflow_dispatch:
    inputs:
      tier:
        description: "Test execution tier"
        type: choice
        default: "full"
        options:
          - auto
          - short
          - normal
          - full

permissions:
  contents: write
  packages: write
  pull-requests: write

jobs:
  ci:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-ci.yml@{TEMPLATE_VERSION}
    with:
      project_type: "{repo_type}"
      tier: ${{{{ github.event.inputs.tier || 'auto' }}}}
    secrets: inherit
"""


def get_caller_workflow_linter() -> str:
    return f"""name: Linter

on:
  push:
    branches: [main, master]
  pull_request:
    branches: [main, master]

permissions:
  contents: read
  packages: read

jobs:
  lint:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-linter.yml@{TEMPLATE_VERSION}
"""


def get_caller_workflow_issue_triage() -> str:
    return f"""name: Issue Triage

on:
  issues:
    types: [opened]
  workflow_dispatch:
    inputs:
      issue_number:
        description: "Issue number to triage"
        required: true
        type: string

permissions:
  contents: read
  issues: write
  pull-requests: write

jobs:
  triage:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-issue-triage.yml@{TEMPLATE_VERSION}
    with:
      auto_ai_solver: true
      issue_number: ${{{{ github.event.inputs.issue_number || '' }}}}
    secrets: inherit
"""


def get_caller_workflow_bot() -> str:
    return f"""name: Hermes Interactive Bot

on:
  issue_comment:
    types: [created, edited]
  pull_request_review_comment:
    types: [created, edited]
  pull_request_review:
    types: [submitted, edited]
  issues:
    types: [edited]
  pull_request:
    types: [edited]

permissions:
  contents: read
  pull-requests: write
  issues: write
  actions: write

jobs:
  bot:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-hermes-bot.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_ai_solver() -> str:
    return f"""name: AI Issue & PR Solver

on:
  issues:
    types: [labeled]
  pull_request:
    types: [labeled]
  workflow_run:
    workflows: ["CI", "Linter"]
    types: [completed]
  workflow_dispatch:
    inputs:
      target_number:
        description: "Issue or Pull Request number to resolve"
        required: true
        type: string

permissions:
  contents: write
  packages: write
  pull-requests: write
  issues: write
  actions: read

jobs:
  resolve:
    if: |
      github.event_name == 'workflow_dispatch' ||
      (github.event_name == 'workflow_run' && github.event.workflow_run.conclusion == 'failure' && (github.event.workflow_run.event == 'pull_request' || github.event.workflow_run.head_branch == github.event.repository.default_branch) && !startsWith(github.event.workflow_run.head_branch, 'ai/') && !startsWith(github.event.workflow_run.head_branch, 'openhands/')) ||
      ((github.event.label.name == 'ai:ready' || github.event.label.name == 'openhands:ready') && (github.event.issue == null || (!contains(github.event.issue.title, 'Dependency Dashboard') && !contains(github.event.issue.title, 'Renovate') && !contains(github.event.issue.title, 'Dependabot'))))
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-ai-solver.yml@{TEMPLATE_VERSION}
    with:
      target_number: ${{{{ github.event.inputs.target_number || '' }}}}
    secrets: inherit
"""


get_caller_workflow_openhands = get_caller_workflow_ai_solver


def get_caller_workflow_release() -> str:
    return f"""name: Release

on:
  push:
    tags:
      - "v*"
  workflow_dispatch:
    inputs:
      channel:
        description: "Release channel (stable, rc, beta, nightly)"
        required: true
        default: "stable"
        type: choice
        options:
          - stable
          - rc
          - beta
          - nightly
      bump_level:
        description: "Version increment level (patch, minor, major, hotfix)"
        required: true
        default: "patch"
        type: choice
        options:
          - patch
          - minor
          - major
          - hotfix
      version_override:
        description: "Force explicit version (e.g. 1.2.3 or 2026.11.0b1; overrides auto bump)"
        required: false
        default: ""
        type: string
      sync_counterpart:
        description: "Trigger paired counterpart release sync (when enabled)"
        required: false
        default: true
        type: boolean
      re_release:
        description: "Re-release / update existing tag & GitHub release without bumping version"
        required: false
        default: false
        type: boolean
      prerelease:
        description: "Prerelease override (auto, true, false)"
        required: false
        default: "auto"
        type: choice
        options:
          - auto
          - "true"
          - "false"
      draft:
        description: "Create as draft release"
        required: false
        default: false
        type: boolean
      custom_message:
        description: "Optional highlight note prepended to release changelog"
        required: false
        default: ""
        type: string
      post_dev_bump:
        description: "Post-release -dev0 bump ('auto', 'true', 'false')"
        required: false
        default: "auto"
        type: choice
        options:
          - auto
          - "true"
          - "false"

permissions:
  contents: write
  packages: write

jobs:
  release:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-release.yml@{TEMPLATE_VERSION}
    with:
      tag_name: ${{{{ github.event_name == 'push' && github.ref_name || '' }}}}
      channel: ${{{{ github.event_name == 'workflow_dispatch' && inputs.channel || 'stable' }}}}
      bump_level: ${{{{ github.event_name == 'workflow_dispatch' && inputs.bump_level || 'patch' }}}}
      version_override: ${{{{ github.event_name == 'workflow_dispatch' && inputs.version_override || '' }}}}
      sync_counterpart: ${{{{ github.event_name != 'workflow_dispatch' || inputs.sync_counterpart != false }}}}
      re_release: ${{{{ github.event_name == 'workflow_dispatch' && inputs.re_release || false }}}}
      prerelease: ${{{{ github.event_name == 'workflow_dispatch' && inputs.prerelease || 'auto' }}}}
      draft: ${{{{ github.event_name == 'workflow_dispatch' && inputs.draft || false }}}}
      custom_message: ${{{{ github.event_name == 'workflow_dispatch' && inputs.custom_message || '' }}}}
      post_dev_bump: ${{{{ github.event_name == 'workflow_dispatch' && inputs.post_dev_bump || 'auto' }}}}
    secrets: inherit
"""


def get_caller_workflow_dev_bump() -> str:
    return f"""name: Dev Version Bump

on:
  pull_request:
    types: [closed]
    branches: [main, master]

permissions:
  contents: write
  packages: write

jobs:
  dev-bump:
    if: github.event.pull_request.merged == true
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-dev-bump.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_scheduled_beta() -> str:
    return f"""name: Scheduled Weekly Beta Release

on:
  schedule:
    - cron: "0 5 * * 1"  # Every Monday at 05:00 UTC
  workflow_dispatch:
    inputs:
      force:
        description: "Force beta release regardless of cooldown/commit threshold"
        required: false
        default: false
        type: boolean

permissions:
  contents: write
  packages: write
  pull-requests: read

concurrency:
  group: scheduled-beta-${{{{ github.ref }}}}
  cancel-in-progress: false

jobs:
  scheduled-beta:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-scheduled-beta.yml@{TEMPLATE_VERSION}
    with:
      force: ${{{{ github.event.inputs.force || false }}}}
    secrets: inherit
"""


def get_caller_workflow_pr_reviewer() -> str:
    return f"""name: PR Reviewer

on:
  pull_request:
    types: [opened, synchronize, reopened, review_requested]

permissions:
  contents: write
  packages: write
  pull-requests: write
  issues: write

jobs:
  review:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-pr-reviewer.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_security_scanner() -> str:
    return f"""name: Security Scanner

on:
  schedule:
    - cron: "0 3 * * *"
  workflow_dispatch:

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: write
  packages: write
  pull-requests: write
  issues: write

jobs:
  security-scan:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-security-scanner.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_link_checker() -> str:
    return f"""name: Link Checker

on:
  push:
    branches: [main, master]
    paths:
      - "**/*.md"
      - ".github/workflows/link-checker.yaml"
  pull_request:
    branches: [main, master]
    paths:
      - "**/*.md"
  workflow_dispatch:

permissions:
  contents: read

jobs:
  link-checker:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-link-checker.yml@{TEMPLATE_VERSION}
"""


def get_caller_workflow_close_fixed_issues() -> str:
    return f"""name: Auto-Close Fixed Issues

on:
  schedule:
    - cron: "0 4 * * *"
  workflow_dispatch:

permissions:
  issues: write

jobs:
  close-fixed:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-close-fixed-issues.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_deploy_docs() -> str:
    return f"""name: Deploy Docs

on:
  push:
    branches: [main, master]
    paths:
      - "docs/**"
      - ".pages.yml"
      - "README.md"
      - "CHANGELOG.md"
      - ".github/workflows/deploy_docs.yml"
  workflow_dispatch:

permissions:
  contents: read
  pages: write
  id-token: write

concurrency:
  group: "pages-${{{{ github.ref }}}}"
  cancel-in-progress: false

jobs:
  deploy:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-pages.yml@{TEMPLATE_VERSION}
"""


def get_caller_workflow_template_sync_pr() -> str:
    return f"""name: Template Sync (Renovate PR)

on:
  pull_request:
    types: [opened, synchronize, reopened]
    paths:
      - ".github/template-sync.json"
      - ".github/workflows/**"

permissions:
  contents: write
  packages: write
  pull-requests: write

jobs:
  sync-pr:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-template-sync-pr.yml@{TEMPLATE_VERSION}
"""


def build_dynamic_pr_summary(changes: SyncChangeSet) -> tuple[str, str]:
    """Generate a tailored PR title and body describing exact file and version diffs."""
    # Deduplicate entries by path/name so repeated sync passes never list the same file twice.
    dedup_workflows = list({item.name: item for item in changes.workflows}.values())
    dedup_scripts = list({item.name: item for item in changes.scripts}.values())
    dedup_configs = list({item.name: item for item in changes.configs}.values())

    parts: list[str] = []
    if dedup_workflows:
        parts.append(f"{len(dedup_workflows)} workflow(s)")
    if dedup_scripts:
        parts.append(f"{len(dedup_scripts)} script(s)")
    if dedup_configs:
        parts.append(f"{len(dedup_configs)} config/template(s)")
    scope = ", ".join(parts) if parts else "baseline alignment"
    title = f"chore(ci): sync repo-template ({scope})"

    lines: list[str] = [
        "## 🤖 Dynamic Fleet Template Sync",
        "",
        f"Synchronized `{changes.repo_full_name}` (`{changes.repo_type}`) with [`{TEMPLATE_REPO}`](https://github.com/{TEMPLATE_REPO}) (`@{TEMPLATE_VERSION}`).",
        "",
    ]

    if dedup_workflows:
        lines.extend(
            [
                "### 🔄 Workflows",
                "",
                "| Workflow | Action | Previous | Target | Notes |",
                "|---|---|---|---|---|",
            ]
        )
        for item in dedup_workflows:
            lines.append(
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
            )
        lines.append("")

    if dedup_scripts:
        lines.extend(
            [
                "### 🧩 Template Scripts",
                "",
                "| Script | Action | Previous | New Version | Notes |",
                "|---|---|---|---|---|",
            ]
        )
        for item in dedup_scripts:
            lines.append(
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
            )
        lines.append("")

    if dedup_configs:
        lines.extend(["### ⚙️ Configuration & Community Templates", ""])
        for item in dedup_configs:
            ver_info = (
                f" (`{item.old_ver}` → `{item.new_ver}`)"
                if item.old_ver != "—" or item.new_ver != "—"
                else ""
            )
            note_info = f" — {item.note}" if item.note else ""
            lines.append(
                f"- **{item.action.capitalize()}** `{item.name}`{ver_info}{note_info}"
            )
        lines.append("")

    lines.append(
        "> *Generated autonomously by [faserf-hermes-agent[bot]](https://github.com/apps/faserf-hermes-agent) via `fleet_template_sync.py`.*"
    )
    return title, "\n".join(lines) + "\n"


def build_markdown_diff_pr_body(
    *,
    heading: str,
    summary_line: str,
    table_headers: list[str],
    rows: list[list[str]],
    footer_source: str = "repo-template",
) -> str:
    """Build a standardized Renovate-style Markdown table PR body authored by faserf-hermes-agent[bot]."""
    lines: list[str] = [f"## {heading}", "", summary_line, ""]
    if rows:
        lines.append("| " + " | ".join(table_headers) + " |")
        lines.append("|" + "|".join("---" for _ in table_headers) + "|")
        for row in rows:
            lines.append("| " + " | ".join(str(cell) for cell in row) + " |")
        lines.append("")
    lines.append(
        f"> *Generated autonomously by [faserf-hermes-agent[bot]](https://github.com/apps/faserf-hermes-agent) via `{footer_source}`.*"
    )
    return "\n".join(lines) + "\n"


def ensure_renovate_template_rule(clone_path: Path, changes: SyncChangeSet) -> None:
    """Ensure renovate.json pins template workflows to @major, keeps actions @Major.Minor, and tracks releases."""
    gha_no_patch_rule: dict[str, Any] = {
        "description": "Keep GitHub Actions at @Major or @Major.Minor (disable patch & digest PRs to reduce runner/review load)",
        "matchManagers": ["github-actions"],
        "matchUpdateTypes": ["patch", "pin", "digest"],
        "enabled": False,
    }
    wf_major_rule: dict[str, Any] = {
        "description": "Pin FaserF/repo-template reusable workflows to @major only (e.g. @v1); skip minor/patch PRs",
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
            r for r in rules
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
