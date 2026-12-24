# SPDX-License-Identifier: MIT
"""Validate concurrency guards exist and YAML parses cleanly on core workflows."""

from __future__ import annotations

from pathlib import Path

import yaml

WORKFLOWS_DIR = Path(__file__).resolve().parent.parent / ".github" / "workflows"

REQUIRED_CONCURRENCY = (
    "ai-solver.yml",
    "deprecated-guard.yml",
    "issue-triage.yml",
    "labeler.yml",
    "manual-bump-guard.yml",
    "reusable-ci-core.yml",
    "reusable-android-apk.yml",
    "reusable-android-e2e.yml",
)


def test_core_workflows_define_concurrency_and_parse() -> None:
    for name in REQUIRED_CONCURRENCY:
        path = WORKFLOWS_DIR / name
        assert path.is_file(), f"Missing workflow: {name}"
        data = yaml.safe_load(path.read_text(encoding="utf-8"))
        assert isinstance(data, dict), f"Invalid YAML mapping in {name}"
        conc = data.get("concurrency")
        assert isinstance(conc, dict) and conc.get("group"), (
            f"Missing concurrency.group in {name}"
        )
