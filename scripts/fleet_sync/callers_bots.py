"""Caller workflow generators for bots, triage, review and maintenance.

Every caller pins ``FaserF/repo-template`` reusable workflows to the floating major
tag ``TEMPLATE_VERSION`` (``@v8``).
"""

from __future__ import annotations

import hashlib

from .constants import TEMPLATE_REPO, TEMPLATE_VERSION


def _stagger_cron(seed: str, *, hour_start: int, hour_span: int, dow: str) -> str:
    """Return a deterministic weekly cron spread across hours & minutes."""
    digest = hashlib.sha256(seed.encode("utf-8")).digest()
    minute = digest[0] % 60
    hour = hour_start + (digest[1] % max(1, hour_span))
    return f"{minute} {hour} * * {dow}"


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

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.issue.number || github.event.inputs.issue_number || github.ref }}}}
  cancel-in-progress: true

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


def get_caller_workflow_bot(dispatch_mode: str = "actions") -> str:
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

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.issue.number || github.event.pull_request.number || github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: read
  pull-requests: write
  issues: write
  actions: write

jobs:
  bot:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-hermes-bot.yml@{TEMPLATE_VERSION}
    with:
      dispatch_mode: "{dispatch_mode}"
    secrets: inherit
"""


def get_caller_workflow_ai_solver(dispatch_mode: str = "actions") -> str:
    return f"""name: AI Issue & PR Solver

on:
  issues:
    types: [labeled]
  pull_request:
    types: [labeled]
  workflow_run:
    workflows: ["CI", "Linter", "Release"]
    types: [completed]
  workflow_dispatch:
    inputs:
      target_number:
        description: "Issue or Pull Request number to resolve"
        required: true
        type: string

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.pull_request.number || github.event.issue.number || github.event.workflow_run.head_sha || github.ref }}}}
  cancel-in-progress: true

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
      (github.event_name == 'workflow_run' && github.event.workflow_run.conclusion == 'failure' && github.actor != 'faserf-hermes-agent[bot]' && !endsWith(github.actor, '[bot]') && !startsWith(github.actor, 'app/') && (github.event.workflow_run.event == 'pull_request' || github.event.workflow_run.head_branch == github.event.repository.default_branch) && !startsWith(github.event.workflow_run.head_branch, 'ai/') && !startsWith(github.event.workflow_run.head_branch, 'openhands/')) ||
      (github.event.label.name == 'status:ai-ready' && (github.event.issue == null || (!contains(github.event.issue.title, 'Dependency Dashboard') && !contains(github.event.issue.title, 'Renovate') && !contains(github.event.issue.title, 'Dependabot'))))
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-ai-solver.yml@{TEMPLATE_VERSION}
    with:
      target_number: ${{{{ github.event.inputs.target_number || '' }}}}
      template_ref: "{TEMPLATE_VERSION}"
      dispatch_mode: "{dispatch_mode}"
    secrets: inherit
"""


def get_caller_workflow_project_sync(
    *,
    owner: str = "",
    number: int = 0,
    title: str = "FaserF Fleet Scrum",
    auto_add_issues: bool = True,
    auto_add_prs: bool = True,
) -> str:
    return f"""name: GitHub Projects Sync

on:
  issues:
    types: [opened, labeled, closed, reopened]
  pull_request:
    types: [opened, ready_for_review, converted_to_draft, closed, reopened]

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.issue.number || github.event.pull_request.number || github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: read
  issues: read
  pull-requests: read

jobs:
  sync:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-project-sync.yml@{TEMPLATE_VERSION}
    with:
      project_owner: "{owner}"
      project_number: {int(number)}
      project_title: "{title}"
      auto_add_issues: {"true" if auto_add_issues else "false"}
      auto_add_prs: {"true" if auto_add_prs else "false"}
    secrets: inherit
"""


get_caller_workflow_openhands = get_caller_workflow_ai_solver


def get_caller_workflow_pr_reviewer() -> str:
    return f"""name: PR Reviewer

on:
  pull_request:
    types: [opened, synchronize, reopened, ready_for_review, review_requested]
    paths-ignore:
      - "**/*.lock"
      - "package-lock.json"
      - ".github/ISSUE_TEMPLATE/**"

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.pull_request.number || github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: write
  packages: write
  pull-requests: write
  issues: write

jobs:
  review:
    if: github.event.action == 'review_requested' || github.event.pull_request.draft != true
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-pr-reviewer.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_security_scanner(repo_name: str = "") -> str:
    cron = (
        _stagger_cron(repo_name, hour_start=1, hour_span=5, dow="3")
        if repo_name
        else "17 3 * * 3"
    )
    return f"""name: Security Scanner

on:
  push:
    branches: [main, master]
    paths-ignore:
      - "docs/**"
      - "*.md"
      - "LICENSE"
      - ".github/ISSUE_TEMPLATE/**"
  pull_request:
    branches: [main, master]
    paths-ignore:
      - "docs/**"
      - "*.md"
      - "LICENSE"
      - ".github/ISSUE_TEMPLATE/**"
  schedule:
    - cron: "{cron}"
  workflow_dispatch:

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: write
  packages: read
  pull-requests: write
  issues: write

jobs:
  security-scan:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-security-scanner.yml@{TEMPLATE_VERSION}
    with:
      mode: ${{{{ (github.event_name == 'schedule' || github.event_name == 'workflow_dispatch') && 'full' || 'diff' }}}}
      strict_security: true
    secrets: inherit
"""


def get_caller_workflow_link_checker() -> str:
    return f"""name: Link Checker

on:
  push:
    branches: [main, master]
    paths:
      - "**/*.md"
      - ".github/workflows/link-checker.yml"
  pull_request:
    branches: [main, master]
    paths:
      - "**/*.md"
  workflow_dispatch:

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: read

jobs:
  link-checker:
    if: github.event_name != 'pull_request' || github.event.pull_request.draft != true
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-link-checker.yml@{TEMPLATE_VERSION}
"""


def get_caller_workflow_close_fixed_issues() -> str:
    # Daily sweeping is centralized in FaserF/repo-template/.github/workflows/fleet-sweep.yml.
    # Keep this caller manual-only for ad-hoc single-repo execution.
    return f"""name: Auto-Close Fixed Issues

on:
  workflow_dispatch:

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}
  cancel-in-progress: true

permissions:
  issues: write

jobs:
  close-fixed:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-close-fixed-issues.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_labeler() -> str:
    return f"""name: Labeler

on:
  pull_request_target:
    types: [opened, synchronize, reopened, ready_for_review]
  issues:
    types: [opened, edited]

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.pull_request.number || github.event.issue.number || github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: read
  pull-requests: write
  issues: write

jobs:
  label:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-labeler.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_deprecated_guard() -> str:
    return f"""name: Deprecated Repository Guard

on:
  issues:
    types: [opened]
  pull_request_target:
    types: [opened, reopened]

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.event.pull_request.number || github.event.issue.number || github.ref }}}}
  cancel-in-progress: true

permissions:
  contents: read
  issues: write
  pull-requests: write

jobs:
  guard:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-deprecated-guard.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_maintenance() -> str:
    # Weekly run/artifact cleanup is centralized in FaserF/repo-template/.github/workflows/fleet-sweep.yml.
    # Keep this caller manual-only for ad-hoc single-repo execution (no PR-close runner waste).
    return f"""name: Maintenance & Artifact Cleanup

on:
  workflow_dispatch:

permissions:
  contents: read
  actions: write
  packages: write

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}-maintenance
  cancel-in-progress: true

jobs:
  maintenance:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-maintenance.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""


def get_caller_workflow_pr_automation() -> str:
    return f"""name: PR Automation

on:
  pull_request:
    branches: [main, master]
    paths:
      - "**/*.sh"

permissions:
  contents: write
  pull-requests: write

concurrency:
  group: ${{{{ github.workflow }}}}-${{{{ github.ref }}}}-pr-auto
  cancel-in-progress: true

jobs:
  automate:
    uses: {TEMPLATE_REPO}/.github/workflows/reusable-pr-automation.yml@{TEMPLATE_VERSION}
    secrets: inherit
"""
