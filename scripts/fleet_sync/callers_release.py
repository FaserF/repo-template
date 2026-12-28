"""Release, docs, and bump caller workflow generators.

Split out from ``callers_ci.py`` to keep every module compact (<= 500 lines).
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
  issues: write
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
  issues: write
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
  packages: read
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
