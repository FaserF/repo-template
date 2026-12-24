"""Caller workflow generators for CI, release and docs pipelines.

Every caller pins ``FaserF/repo-template`` reusable workflows to the floating major
tag ``TEMPLATE_VERSION`` (``@v8``).
"""

from __future__ import annotations

import hashlib
from typing import Any

from .constants import TEMPLATE_REPO, TEMPLATE_VERSION


def _stagger_cron(seed: str, *, hour_start: int, hour_span: int, dow: str) -> str:
    """Return a deterministic weekly cron spread across hours & minutes."""
    digest = hashlib.sha256(seed.encode("utf-8")).digest()
    minute = digest[0] % 60
    hour = hour_start + (digest[1] % max(1, hour_span))
    return f"{minute} {hour} * * {dow}"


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
      run_live_e2e:
        description: "Run live HA Dev / Jellyfin / Container E2E"
        type: choice
        default: "auto"
        options:
          - auto
          - "true"
          - "false"

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: ${{{{ github.ref != 'refs/heads/main' && github.ref != 'refs/heads/master' }}}}

permissions:
  contents: write
  packages: read
  pull-requests: write

jobs:
  ci:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-ci.yml@{TEMPLATE_VERSION}
    with:
      project_type: "{repo_type}"
      tier: ${{{{ github.event.inputs.tier || 'auto' }}}}
      run_live_e2e: ${{{{ github.event.inputs.run_live_e2e || 'auto' }}}}
      template_ref: "{TEMPLATE_VERSION}"
    secrets: inherit
"""


def get_caller_workflow_linter() -> str:
    return f"""name: Linter

on:
  push:
    branches: [main, master]
    paths-ignore:
      - "LICENSE"
      - ".github/ISSUE_TEMPLATE/**"
  pull_request:
    branches: [main, master]
    paths-ignore:
      - "LICENSE"
      - ".github/ISSUE_TEMPLATE/**"

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: ${{{{ github.ref != 'refs/heads/main' && github.ref != 'refs/heads/master' }}}}

permissions:
  contents: read
  packages: read

jobs:
  lint:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-linter.yml@{TEMPLATE_VERSION}
    with:
      template_ref: "{TEMPLATE_VERSION}"
"""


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
      verify_mode:
        description: "Release gate mode ('auto': full on stable & fast on pre-release)"
        required: false
        default: "auto"
        type: choice
        options:
          - auto
          - full
          - fast
          - skip
      skip_gates:
        description: "Emergency hotfix bypass for pre-release gates"
        required: false
        default: false
        type: boolean

concurrency:
  group: release-${{{{ github.ref }}}}
  cancel-in-progress: false

permissions:
  contents: write
  packages: write
  pull-requests: write
  actions: read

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
      verify_mode: ${{{{ github.event_name == 'workflow_dispatch' && inputs.verify_mode || 'auto' }}}}
      skip_gates: ${{{{ github.event_name == 'workflow_dispatch' && inputs.skip_gates || false }}}}
      template_ref: "{TEMPLATE_VERSION}"
    secrets: inherit
"""


def get_caller_workflow_dev_bump() -> str:
    return f"""name: Dev Version Bump

on:
  pull_request:
    types: [closed]
    branches: [main, master]

concurrency:
  group: dev-bump-${{{{ github.event.pull_request.base.ref || github.ref }}}}
  cancel-in-progress: false

permissions:
  contents: write
  packages: write

jobs:
  dev-bump:
    if: github.event.pull_request.merged == true
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-dev-bump.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_scheduled_beta(repo_name: str = "") -> str:
    cron = (
        _stagger_cron(repo_name, hour_start=1, hour_span=6, dow="1")
        if repo_name
        else "17 5 * * 1"
    )
    return f"""name: Scheduled Weekly Beta Release

on:
  schedule:
    - cron: "{cron}"  # Weekly Monday (staggered)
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
  pull-requests: write
  actions: read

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


def get_caller_workflow_deploy_docs(
    pages_cfg: dict[str, Any] | None = None,
    *,
    has_website_yml: bool = False,
) -> str:
    cfg = pages_cfg if isinstance(pages_cfg, dict) else {}
    engine = str(cfg.get("engine") or "").strip().lower()
    if engine == "website" or (has_website_yml and engine != "pages"):
        target = (
            str(cfg.get("deploy_target") or "github-pages").strip() or "github-pages"
        )
        cfg_path = (
            str(cfg.get("config_path") or ".website.yml").strip() or ".website.yml"
        )
        with_lines = [
            f'      deploy_target: "{target}"',
            f'      config_path: "{cfg_path}"',
            *(
                f'      {k}: "{v.strip()}"'
                for k in ("project_name", "custom_domain", "live_url")
                if isinstance((v := cfg.get(k)), str) and v.strip()
            ),
            f'      template_ref: "{TEMPLATE_VERSION}"',
            '      node_version: "24"',
        ]
        push_block = (
            "  push:\n"
            "    branches: [main, master]\n"
            '    paths: [".website.yml", "docs/**", "README.md", "CHANGELOG.md", "SECURITY.md"]\n'
        )
        workflow = "reusable-website.yml"
        secrets_block = "\n    secrets: inherit"
    else:
        with_lines = ["      config_path: .pages.yml", '      node_version: "24"']
        push_block = ""
        workflow = "reusable-pages.yml"
        secrets_block = ""
    with_block = "\n".join(with_lines)
    return f"""name: Deploy Docs

on:
{push_block}  release:
    types: [published]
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
    uses: {TEMPLATE_REPO}/.github/workflows/{workflow}@{TEMPLATE_VERSION}
    with:
{with_block}{secrets_block}
"""


def get_caller_workflow_template_sync_pr() -> str:
    return f"""name: Template Sync (Renovate PR)

on:
  pull_request:
    types: [opened, synchronize, reopened]
    paths:
      - ".github/template-sync.json"
      - ".github/workflows/**"
      - "requirements*.txt"
      - "frontend/package.json"
      - "package.json"

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: write
  packages: read
  pull-requests: write

jobs:
  sync-pr:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-template-sync-pr.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_codeql(repo_type: str = "python", repo_name: str = "") -> str:
    lang_map = {
        "go": "go",
        "jellyfin-plugin": "csharp",
        "node": "javascript-typescript",
        "web": "javascript-typescript",
    }
    language = lang_map.get(repo_type, "python")
    cron = (
        _stagger_cron(repo_name, hour_start=0, hour_span=6, dow="0")
        if repo_name
        else "30 1 * * 0"
    )
    return f"""name: CodeQL

on:
  pull_request:
    branches: [main, master]
    paths-ignore:
      - "*.md"
      - "docs/**"
      - ".github/workflows/**"
      - ".github/ISSUE_TEMPLATE/**"
  schedule:
    - cron: "{cron}"

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}-codeql
  cancel-in-progress: ${{{{ github.ref != 'refs/heads/main' && github.ref != 'refs/heads/master' }}}}

permissions:
  security-events: write
  actions: read
  contents: read

jobs:
  codeql:
    if: github.event_name != 'pull_request' || github.event.pull_request.draft != true
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-codeql.yml@{TEMPLATE_VERSION}
    with:
      language: "{language}"
"""


def get_caller_workflow_ha_config_test(repo_cfg: dict | None = None) -> str:
    _ = repo_cfg
    return f"""name: HA Config Check

on:
  push:
    branches: [main, master]
    paths-ignore:
      - "*.md"
      - "docs/**"
      - ".github/ISSUE_TEMPLATE/**"
  pull_request:
    branches: [main, master]
    paths-ignore:
      - "*.md"
      - "docs/**"
      - ".github/ISSUE_TEMPLATE/**"
  schedule:
    - cron: "0 6 * * *"
  workflow_dispatch:

permissions:
  contents: write
  issues: write
  pull-requests: write

concurrency:
  group: ${{{{ github.ref }}}}-${{{{ github.workflow }}}}
  cancel-in-progress: true

jobs:
  ha-config:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-ha-config-test.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_manual_bump_guard() -> str:
    return f"""name: Manual Version Bump Guard

on:
  push:
    branches:
      - main
      - master
    paths:
      - "VERSION"
      - "custom_components/*/manifest.json"
      - "*/config.yaml"
      - "config.yaml"
      - "pyproject.toml"
      - "package.json"
      - "pubspec.yaml"
      - "**/*.csproj"

permissions:
  contents: write
  actions: write

jobs:
  guard:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-manual-bump-guard.yml@{TEMPLATE_VERSION}
    with:
      release_workflow: "release.yml"
      template_ref: "{TEMPLATE_VERSION}"
    secrets: inherit
"""
