"""Guardrail tests for GitHub Actions concurrency and timeout invariants."""

from __future__ import annotations

import pathlib

import yaml

from scripts.fleet_sync.callers_bots import (
    get_caller_workflow_ai_solver,
    get_caller_workflow_bot,
    get_caller_workflow_close_fixed_issues,
    get_caller_workflow_issue_triage,
    get_caller_workflow_link_checker,
    get_caller_workflow_security_scanner,
)
from scripts.fleet_sync.callers_ci import (
    get_caller_workflow_ci,
    get_caller_workflow_codeql,
    get_caller_workflow_deploy_docs,
    get_caller_workflow_dev_bump,
    get_caller_workflow_ha_config_test,
    get_caller_workflow_linter,
    get_caller_workflow_manual_bump_guard,
    get_caller_workflow_release,
    get_caller_workflow_scheduled_beta,
    get_caller_workflow_template_sync_pr,
)

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"


def test_all_workflows_define_concurrency() -> None:
    missing: list[str] = []
    for path in sorted(WORKFLOWS_DIR.glob("*.y*ml")):
        data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        if not isinstance(data.get("concurrency"), dict):
            missing.append(path.name)
    assert not missing, f"Workflows missing top-level concurrency: {missing}"


def test_all_direct_jobs_have_bounded_timeout() -> None:
    allowed_overrides = {("publish-packages.yml", "publish-maven"): 45}
    bad: list[str] = []
    for path in sorted(WORKFLOWS_DIR.glob("*.y*ml")):
        data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        for job_name, job in (data.get("jobs") or {}).items():
            if not isinstance(job, dict) or job.get("uses"):
                continue
            tm = job.get("timeout-minutes")
            limit = allowed_overrides.get((path.name, job_name), 30)
            if tm is None:
                bad.append(f"{path.name}:{job_name} (missing timeout-minutes)")
            elif isinstance(tm, (int, float)) and tm > limit:
                bad.append(f"{path.name}:{job_name} (timeout {tm} > {limit})")
    assert not bad, f"Unbounded or excessive job timeouts: {bad}"


def test_verification_workflows_cancel_superseded_runs() -> None:
    must_cancel = {
        "ci.yml": "${{ !startsWith(github.ref, 'refs/tags/v') }}",
        "linter.yml": True,
        "link-checker.yml": True,
        "manual-bump-guard.yml": True,
        "issue-triage.yml": True,
        "hermes-bot.yml": True,
        "reusable-ci-core.yml": True,
        "reusable-android-apk.yml": "${{ !startsWith(github.ref, 'refs/tags/v') && github.event_name != 'release' }}",
        "reusable-android-e2e.yml": "${{ !startsWith(github.ref, 'refs/tags/v') }}",
    }
    for name, expected in must_cancel.items():
        data = yaml.safe_load((WORKFLOWS_DIR / name).read_text(encoding="utf-8")) or {}
        actual = (data.get("concurrency") or {}).get("cancel-in-progress")
        assert actual == expected, (
            f"{name}: expected cancel-in-progress={expected!r}, got {actual!r}"
        )


def test_generated_callers_enforce_concurrency_and_cancellation() -> None:
    should_cancel = {
        "ci": get_caller_workflow_ci("python"),
        "linter": get_caller_workflow_linter(),
        "codeql": get_caller_workflow_codeql("python", "demo"),
        "ha_config": get_caller_workflow_ha_config_test(),
        "manual_bump_guard": get_caller_workflow_manual_bump_guard(),
        "template_sync_pr": get_caller_workflow_template_sync_pr(),
        "issue_triage": get_caller_workflow_issue_triage(),
        "bot": get_caller_workflow_bot(),
        "ai_solver": get_caller_workflow_ai_solver(),
        "security_scanner": get_caller_workflow_security_scanner("demo"),
        "link_checker": get_caller_workflow_link_checker(),
        "close_fixed": get_caller_workflow_close_fixed_issues(),
    }
    for name, raw in should_cancel.items():
        data = yaml.safe_load(raw) or {}
        conc = data.get("concurrency") or {}
        assert conc.get("group"), f"Caller {name} missing concurrency.group"
        cip = conc.get("cancel-in-progress")
        assert cip is True or (isinstance(cip, str) and "refs/tags/v" in cip), (
            f"Caller {name} should cancel superseded runs, got {cip!r}"
        )

    protected = {
        "release": get_caller_workflow_release(),
        "dev_bump": get_caller_workflow_dev_bump(),
        "scheduled_beta": get_caller_workflow_scheduled_beta("demo"),
        "deploy_docs": get_caller_workflow_deploy_docs(),
    }
    for name, raw in protected.items():
        data = yaml.safe_load(raw) or {}
        conc = data.get("concurrency") or {}
        assert conc.get("group"), f"Protected caller {name} missing concurrency.group"
        assert conc.get("cancel-in-progress") is False, (
            f"Protected caller {name} must not cancel mid-run"
        )
