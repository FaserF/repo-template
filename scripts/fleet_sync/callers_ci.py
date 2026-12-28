"""Caller workflow generators for CI, lint, CodeQL, HA config, and guards.

Every caller pins ``FaserF/repo-template`` reusable workflows to the floating major
tag ``TEMPLATE_VERSION`` (``@v8``). Release/docs callers live in ``callers_release.py``
and are re-exported here for backwards compatibility.
"""

from __future__ import annotations

from .callers_release import (
    _stagger_cron,
    get_caller_workflow_deploy_docs,
    get_caller_workflow_dev_bump,
    get_caller_workflow_release,
    get_caller_workflow_scheduled_beta,
)
from .constants import TEMPLATE_REPO, TEMPLATE_VERSION

__all__ = [
    "_stagger_cron",
    "get_caller_workflow_ci",
    "get_caller_workflow_codeql",
    "get_caller_workflow_deploy_docs",
    "get_caller_workflow_dev_bump",
    "get_caller_workflow_ha_config_test",
    "get_caller_workflow_linter",
    "get_caller_workflow_manual_bump_guard",
    "get_caller_workflow_release",
    "get_caller_workflow_scheduled_beta",
    "get_caller_workflow_template_sync_pr",
]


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
  cancel-in-progress: ${{{{ !startsWith(github.ref, 'refs/tags/v') }}}}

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
  cancel-in-progress: true

permissions:
  contents: read
  packages: read

jobs:
  lint:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-linter.yml@{TEMPLATE_VERSION}
    with:
      template_ref: "{TEMPLATE_VERSION}"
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
  push:
    branches: [main, master]
    paths-ignore:
      - "*.md"
      - "docs/**"
      - ".github/workflows/**"
      - ".github/ISSUE_TEMPLATE/**"
  schedule:
    - cron: "{cron}"
  workflow_dispatch:

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}-codeql
  cancel-in-progress: true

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

concurrency:
  group: manual-bump-guard-${{{{ github.ref }}}}
  cancel-in-progress: true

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
