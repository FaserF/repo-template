"""Regression tests for workflow caller permissions, release zip guard, and triage parsing."""

from __future__ import annotations

import re
import unittest
from pathlib import Path
from typing import Any

import yaml

from scripts import fleet_template_sync as sync

REPO_ROOT = Path(__file__).resolve().parent.parent
WF_DIR = REPO_ROOT / ".github" / "workflows"

PERM_LEVEL = {"none": 0, "read": 1, "write": 2}


def _perm_rank(val: Any) -> int:
    if isinstance(val, str):
        return PERM_LEVEL.get(val.lower(), 0)
    return 0


def _collect_required_permissions(
    reusable_path: Path, seen: set[Path] | None = None
) -> dict[str, int]:
    resolved = reusable_path.resolve()
    if seen is None:
        seen = set()
    if resolved in seen:
        return {}
    seen.add(resolved)
    data = yaml.safe_load(resolved.read_text(encoding="utf-8")) or {}
    required: dict[str, int] = {}
    for perms_block in [data.get("permissions", {})] + [
        job.get("permissions", {})
        for job in (data.get("jobs") or {}).values()
        if isinstance(job, dict)
    ]:
        if isinstance(perms_block, dict):
            for scope, level in perms_block.items():
                required[scope] = max(required.get(scope, 0), _perm_rank(level))
    for job in (data.get("jobs") or {}).values():
        if not isinstance(job, dict):
            continue
        uses = str(job.get("uses", ""))
        m = re.match(r"^\./\.github/workflows/(reusable-[^@\s]+)$", uses)
        if m:
            nested = WF_DIR / m.group(1)
            if nested.is_file():
                for scope, req_rank in _collect_required_permissions(
                    nested, seen
                ).items():
                    required[scope] = max(required.get(scope, 0), req_rank)
    return required


def _caller_permissions(
    caller_data: dict[str, Any], job_data: dict[str, Any]
) -> dict[str, int]:
    granted: dict[str, int] = {}
    for perms_block in (
        caller_data.get("permissions", {}),
        job_data.get("permissions", {}),
    ):
        if isinstance(perms_block, dict):
            for scope, level in perms_block.items():
                granted[scope] = max(granted.get(scope, 0), _perm_rank(level))
    return granted


class WorkflowPermissionsTests(unittest.TestCase):
    """Ensure every caller workflow grants at least the permissions of its reusable target."""

    def test_repo_caller_workflows_cover_reusable_permissions(self) -> None:
        for wf_path in sorted(WF_DIR.glob("*.y*ml")):
            data = yaml.safe_load(wf_path.read_text(encoding="utf-8"))
            for job_name, job_data in (data.get("jobs") or {}).items():
                if not isinstance(job_data, dict):
                    continue
                uses = str(job_data.get("uses", ""))
                m = re.search(r"\.github/workflows/(reusable-[^@\s]+)", uses)
                if not m:
                    continue
                target_path = WF_DIR / m.group(1)
                self.assertTrue(target_path.is_file(), f"Missing target {target_path}")
                required = _collect_required_permissions(target_path)
                granted = _caller_permissions(data, job_data)
                for scope, req_rank in required.items():
                    self.assertGreaterEqual(
                        granted.get(scope, 0),
                        req_rank,
                        f"{wf_path.name} job '{job_name}' missing/under-scoped '{scope}' for {target_path.name}",
                    )

    def test_fleet_sync_generated_callers_cover_reusable_permissions(self) -> None:
        generators = [
            ("ci.yml", sync.get_caller_workflow_ci("ha-integration")),
            ("linter.yml", sync.get_caller_workflow_linter()),
            ("issue-triage.yml", sync.get_caller_workflow_issue_triage()),
            ("hermes-bot.yml", sync.get_caller_workflow_bot()),
            ("ai-solver.yml", sync.get_caller_workflow_ai_solver()),
            ("release.yml", sync.get_caller_workflow_release()),
            ("dev-bump.yml", sync.get_caller_workflow_dev_bump()),
            ("scheduled-beta.yml", sync.get_caller_workflow_scheduled_beta()),
            ("pr-reviewer.yml", sync.get_caller_workflow_pr_reviewer()),
            ("security-scanner.yml", sync.get_caller_workflow_security_scanner()),
            ("labeler.yml", sync.get_caller_workflow_labeler()),
            ("deprecated-guard.yml", sync.get_caller_workflow_deprecated_guard()),
            ("maintenance.yml", sync.get_caller_workflow_maintenance()),
            ("pr-automation.yml", sync.get_caller_workflow_pr_automation()),
            ("codeql.yml", sync.get_caller_workflow_codeql("ha-integration")),
            ("template-sync-pr.yml", sync.get_caller_workflow_template_sync_pr()),
        ]
        for label, content in generators:
            data = yaml.safe_load(content)
            for job_name, job_data in (data.get("jobs") or {}).items():
                uses = str(job_data.get("uses", ""))
                m = re.search(r"\.github/workflows/(reusable-[^@\s]+)", uses)
                self.assertIsNotNone(m, f"Expected reusable workflow ref in {label}")
                target_path = WF_DIR / m.group(1)
                required = _collect_required_permissions(target_path)
                granted = _caller_permissions(data, job_data)
                for scope, req_rank in required.items():
                    self.assertGreaterEqual(
                        granted.get(scope, 0),
                        req_rank,
                        f"fleet_template_sync {label} job '{job_name}' under-scoped '{scope}' for {target_path.name}",
                    )

    def test_reusable_release_verifies_hacs_manifest_version(self) -> None:
        txt = (WF_DIR / "reusable-release.yml").read_text(encoding="utf-8")
        pkg_txt = (REPO_ROOT / "scripts" / "release_packaging.py").read_text(
            encoding="utf-8"
        )
        self.assertIn("ref: ${{ inputs.tag_name || '' }}", txt)
        self.assertIn("Manifest version mismatch", pkg_txt)

    def test_reusable_triage_version_regex_avoids_words(self) -> None:
        txt = (
            Path(__file__).resolve().parent.parent / "scripts" / "issue_triage.js"
        ).read_text(encoding="utf-8")
        self.assertNotIn(r"([\w\.\-]+)", txt)
        self.assertIn(r"(v?\d+\.\d+", txt)
        self.assertIn(r"-\s*\[[xX]\]", txt)
        self.assertIn("isUnreleasedOrInvalid", txt)
        self.assertIn("latestPrerelease", txt)
        self.assertIn("<!-- hermes-issue-triage -->", txt)

    def test_no_secrets_context_in_step_if_expressions(self) -> None:
        """GitHub Actions rejects `secrets.` inside step/job `if:` expressions at parse time."""
        for wf_path in sorted(WF_DIR.glob("*.y*ml")):
            data = yaml.safe_load(wf_path.read_text(encoding="utf-8")) or {}
            for job_name, job_data in (data.get("jobs") or {}).items():
                if not isinstance(job_data, dict):
                    continue
                job_if = str(job_data.get("if") or "")
                self.assertNotIn(
                    "secrets.",
                    job_if,
                    f"{wf_path.name} job '{job_name}' uses forbidden `secrets.` in `if:`",
                )
                for idx, step in enumerate(job_data.get("steps") or []):
                    if not isinstance(step, dict):
                        continue
                    step_if = str(step.get("if") or "")
                    self.assertNotIn(
                        "secrets.",
                        step_if,
                        f"{wf_path.name} job '{job_name}' step #{idx} uses forbidden `secrets.` in `if:`",
                    )

    def test_jobs_have_timeouts_and_self_hosted_routing(self) -> None:
        """All concrete jobs must define timeout-minutes and support self-hosted runner routing."""
        for wf_path in sorted(WF_DIR.glob("*.y*ml")):
            data = yaml.safe_load(wf_path.read_text(encoding="utf-8")) or {}
            for job_name, job_data in (data.get("jobs") or {}).items():
                if not isinstance(job_data, dict) or "uses" in job_data:
                    continue
                self.assertIn(
                    "timeout-minutes",
                    job_data,
                    f"{wf_path.name} job '{job_name}' is missing timeout-minutes",
                )
                runs_on = str(job_data.get("runs-on") or "")
                if wf_path.name in {"reusable-flutter-windows.yml", "reusable-desktop-build.yml"} or (
                    wf_path.name == "reusable-desktop-e2e.yml"
                    and runs_on in {"windows-latest", "macos-latest"}
                ) or (
                    "runner_json" in runs_on
                    or (wf_path.name == "reusable-docker-build.yml" and "matrix.runner" in runs_on)
                ):
                    continue
                self.assertIn(
                    "self-hosted",
                    runs_on,
                    f"{wf_path.name} job '{job_name}' hardcodes runner without self-hosted routing",
                )

    def test_no_unpinned_main_script_fetches_or_personal_domains(self) -> None:
        """All reusable workflows must pin helper fetches to template_ref and leak no personal hosts."""
        for wf_path in sorted(WF_DIR.glob("reusable-*.y*ml")):
            txt = wf_path.read_text(encoding="utf-8")
            self.assertNotIn(
                "repo-template/main/scripts/",
                txt,
                f"{wf_path.name} fetches unpinned helper scripts from main instead of template_ref",
            )
            self.assertNotIn(
                "fabiseitz.de",
                txt,
                f"{wf_path.name} leaks personal domain fabiseitz.de",
            )
            self.assertNotIn(
                "100.64.",
                txt,
                f"{wf_path.name} leaks internal Tailscale IP range 100.64.*",
            )

    def test_reusable_release_keeps_minimal_v6_compatible_permissions(self) -> None:
        required = _collect_required_permissions(WF_DIR / "reusable-release.yml")
        self.assertTrue(
            set(required.keys()).issubset({"contents", "issues", "packages"}),
            f"reusable-release.yml requires unexpected scopes: {required}",
        )


if __name__ == "__main__":
    unittest.main()
