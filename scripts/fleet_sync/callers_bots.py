"""Caller workflow generators for bots, triage, review and maintenance.

Every caller pins ``FaserF/repo-template`` reusable workflows to the floating major
tag ``TEMPLATE_VERSION`` (``@v6``).
"""

from __future__ import annotations

from .constants import TEMPLATE_REPO, TEMPLATE_VERSION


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
    workflows: ["CI", "Linter", "Release"]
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
      template_ref: "{TEMPLATE_VERSION}"
    secrets: inherit
"""


get_caller_workflow_openhands = get_caller_workflow_ai_solver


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


def get_caller_workflow_labeler() -> str:
    return f"""name: Labeler

on:
  pull_request_target:
    types: [opened, synchronize, reopened]
  issues:
    types: [opened, edited]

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
    return f"""name: Maintenance & Artifact Cleanup

on:
  pull_request:
    types: [closed]
  schedule:
    - cron: "0 2 * * 0"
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
