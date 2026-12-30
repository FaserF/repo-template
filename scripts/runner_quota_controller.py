#!/usr/bin/env python3
"""Hybrid GitHub Actions runner quota controller for private repositories.

Prefers GitHub-hosted runners (`ubuntu-latest`) for interactive PR/push jobs when
included minutes are available above a safety buffer, and automatically flips the
single canonical variable `USE_GITHUB_RUNNERS` to `"false"` when remaining minutes
drop below threshold or a billing-limit failure is detected.
"""

from __future__ import annotations

import argparse
import base64
import datetime as dt
import json
import logging
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from typing import Any

try:
    import yaml
except ImportError:  # pragma: no cover - optional fallback for minimal runners
    yaml = None  # type: ignore[assignment]

__version__ = "12.6.10"

log = logging.getLogger("runner_quota_controller")
logging.basicConfig(
    level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s"
)

CANONICAL_VAR = "USE_GITHUB_RUNNERS"
LEGACY_VARS = ("FORCE_SELF_HOSTED_RUNNER", "USE_SELF_HOSTED_RUNNERS")
LOW_PCT_THRESHOLD = 10.0
LOW_MINUTES_THRESHOLD = 200.0
RESET_PCT_THRESHOLD = 25.0

STALE_QUEUE_HOURS = 2
BILLING_ERROR_RE = re.compile(
    r"recent account payments have failed"
    r"|spending limit needs to be increased"
    r"|you have used all of your included.*minutes"
    r"|billing.*limit.*reached"
    r"|actions.*minutes.*exhausted",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class QuotaSnapshot:
    source: str  # "billing_api" | "enhanced_billing_api" | "unavailable"
    included_minutes: float | None = None
    used_minutes: float | None = None
    paid_minutes_used: float = 0.0

    @property
    def remaining_minutes(self) -> float | None:
        if self.included_minutes is None or self.used_minutes is None:
            return None
        return max(0.0, self.included_minutes - self.used_minutes)

    @property
    def remaining_pct(self) -> float | None:
        rem = self.remaining_minutes
        if rem is None or not self.included_minutes or self.included_minutes <= 0:
            return None
        return (rem / self.included_minutes) * 100.0


@dataclass(frozen=True)
class Decision:
    use_github_runners: bool | None  # None means "keep existing value"
    reason: str


def is_billing_error_text(text: str) -> bool:
    """Return True if text matches a GitHub Actions billing/quota block message."""
    return bool(BILLING_ERROR_RE.search(text or ""))


def parse_legacy_billing_payload(payload: dict[str, Any] | None) -> QuotaSnapshot:
    """Parse GET /users/{owner}/settings/billing/actions response."""
    if not isinstance(payload, dict):
        return QuotaSnapshot(source="unavailable")
    included = payload.get("included_minutes")
    used = payload.get("total_minutes_used")
    if included is None or used is None:
        return QuotaSnapshot(source="unavailable")
    return QuotaSnapshot(
        source="billing_api",
        included_minutes=float(included),
        used_minutes=float(used),
        paid_minutes_used=float(payload.get("total_paid_minutes_used") or 0.0),
    )


def parse_enhanced_billing_payload(
    payload: dict[str, Any] | None, *, default_included: float = 2000.0
) -> QuotaSnapshot:
    """Parse GET /users/{owner}/settings/billing/usage response for Actions minutes."""
    if not isinstance(payload, dict):
        return QuotaSnapshot(source="unavailable")
    items = payload.get("usageItems")
    if not isinstance(items, list):
        return QuotaSnapshot(source="unavailable")
    used = 0.0
    found = False
    for item in items:
        if not isinstance(item, dict):
            continue
        product = str(item.get("product") or "").lower()
        unit = str(item.get("unitType") or "").lower()
        if product == "actions" and ("minute" in unit or unit == ""):
            used += float(item.get("quantity") or 0.0)
            found = True
    if not found:
        return QuotaSnapshot(source="unavailable")
    return QuotaSnapshot(
        source="enhanced_billing_api",
        included_minutes=default_included,
        used_minutes=used,
    )


def decide_runner_state(
    quota: QuotaSnapshot,
    *,
    billing_error_seen: bool,
    today: dt.date | None = None,
    force_state: bool | None = None,
    self_hosted_idle: bool = True,
) -> Decision:
    """Apply hysteresis rules to decide the target USE_GITHUB_RUNNERS boolean."""
    if force_state is not None:
        return Decision(force_state, f"manual override force_state={force_state}")
    if billing_error_seen:
        return Decision(False, "billing-limit failure annotation detected")
    rem_min = quota.remaining_minutes
    rem_pct = quota.remaining_pct
    if rem_min is not None and rem_pct is not None:
        if rem_pct < LOW_PCT_THRESHOLD or rem_min < LOW_MINUTES_THRESHOLD:
            if not self_hosted_idle:
                return Decision(None, f"low quota ({rem_min:.0f}m/{rem_pct:.1f}%) but private pool busy/offline; holding")
            return Decision(False, f"low quota buffer ({rem_min:.0f} min / {rem_pct:.1f}% remaining)")
        if rem_pct > RESET_PCT_THRESHOLD:
            return Decision(True, f"healthy quota buffer ({rem_min:.0f} min / {rem_pct:.1f}% remaining)")
        return Decision(None, f"hysteresis hold band ({rem_min:.0f} min / {rem_pct:.1f}% remaining)")

    day = (today or dt.datetime.now(dt.UTC).date()).day
    if day == 1:
        return Decision(True, "monthly reset (day 1) with no billing error")
    return Decision(
        None,
        "billing API unavailable and no billing error detected; keeping current state",
    )


def _gh_run(
    args: list[str], *, env: dict[str, str] | None = None
) -> subprocess.CompletedProcess[str]:
    merged_env = os.environ.copy()
    if env:
        merged_env.update(env)
    return subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        timeout=30,
        check=False,
        env=merged_env,
    )


def _gh_api_json(endpoint: str, *, token: str | None = None) -> Any:
    env = {"GH_TOKEN": token} if token else None
    res = _gh_run(["api", endpoint], env=env)
    if res.returncode != 0 or not res.stdout.strip():
        return None
    try:
        return json.loads(res.stdout)
    except json.JSONDecodeError:
        return None


def fetch_quota_snapshot(owner: str, billing_token: str | None) -> QuotaSnapshot:
    """Query GitHub billing APIs when a billing-scoped token is available."""
    if not billing_token:
        return QuotaSnapshot(source="unavailable")

    legacy = _gh_api_json(
        f"users/{owner}/settings/billing/actions", token=billing_token
    )
    snap = parse_legacy_billing_payload(legacy)
    if snap.source != "unavailable":
        return snap

    enhanced = _gh_api_json(
        f"users/{owner}/settings/billing/usage", token=billing_token
    )
    default_inc = float(os.environ.get("GH_INCLUDED_MINUTES", "2000"))
    return parse_enhanced_billing_payload(enhanced, default_included=default_inc)


def discover_private_repos(owner: str) -> list[str]:
    """Return full names of all active (non-archived, non-fork) private repos."""
    res = _gh_run(
        [
            "repo",
            "list",
            owner,
            "--visibility",
            "private",
            "--limit",
            "100",
            "--json",
            "nameWithOwner,isArchived,isFork",
        ]
    )
    if res.returncode != 0:
        log.error("Failed to list private repos for %s: %s", owner, res.stderr.strip())
        return []
    try:
        raw = json.loads(res.stdout or "[]")
    except json.JSONDecodeError:
        return []
    return sorted(
        str(r["nameWithOwner"])
        for r in raw
        if not r.get("isArchived") and not r.get("isFork")
    )


def is_repo_opted_out(repo_full_name: str) -> bool:
    """Return True if .github/repo-config.yml sets runners.auto_manage: false."""
    try:
        from scripts.repo_config import REPO_CONFIG_REL_PATHS
    except ImportError:
        from repo_config import REPO_CONFIG_REL_PATHS  # type: ignore[import-not-found,no-redef]

    data = None
    for rel in REPO_CONFIG_REL_PATHS:
        data = _gh_api_json(f"repos/{repo_full_name}/contents/{rel.as_posix()}")
        if isinstance(data, dict) and data.get("content"):
            break
    if not isinstance(data, dict) or not data.get("content"):
        return False
    try:
        text = base64.b64decode(data["content"]).decode("utf-8", errors="replace")
    except (ValueError, TypeError):
        return False
    if yaml is not None:
        try:
            cfg = yaml.safe_load(text) or {}
            runners = cfg.get("runners") if isinstance(cfg, dict) else None
            if isinstance(runners, dict) and runners.get("auto_manage") is False:
                return True
        except yaml.YAMLError as exc:
            log.debug("Invalid repo-config.yml in %s: %s", repo_full_name, exc)
    return bool(re.search(r"^\s*auto_manage:\s*false\b", text, re.MULTILINE))


def detect_recent_billing_error(repos: list[str], *, hours: int = 24) -> str | None:
    """Inspect recent failed workflow runs across private repos for billing blocks."""
    cutoff = dt.datetime.now(dt.UTC) - dt.timedelta(hours=hours)
    for repo in repos:
        data = _gh_api_json(f"repos/{repo}/actions/runs?status=failure&per_page=5")
        runs = (data or {}).get("workflow_runs") or []
        for run in runs:
            created = str(run.get("created_at") or "")
            if created:
                try:
                    created_dt = dt.datetime.fromisoformat(
                        created.replace("Z", "+00:00")
                    )
                    if created_dt < cutoff:
                        continue
                except ValueError as exc:
                    log.debug("Invalid timestamp %r: %s", created, exc)
            run_id = run.get("id")
            if not run_id:
                continue
            jobs = (_gh_api_json(f"repos/{repo}/actions/runs/{run_id}/jobs") or {}).get(
                "jobs"
            ) or []
            for job in jobs:
                job_id = job.get("id")
                if not job_id or job.get("conclusion") != "failure":
                    continue
                check_run = (
                    _gh_api_json(f"repos/{repo}/check-runs/{job_id}/annotations") or []
                )
                for ann in check_run:
                    msg = str(ann.get("message") or "")
                    if is_billing_error_text(msg):
                        return f"{repo} run {run_id}: {msg[:160]}"
    return None


def cancel_stale_queued_runs(
    repos: list[str], *, max_age_hours: int = STALE_QUEUE_HOURS, dry_run: bool = False
) -> list[str]:
    """Cancel queued/pending workflow runs older than max_age_hours to prevent lockups."""
    cutoff = dt.datetime.now(dt.UTC) - dt.timedelta(hours=max_age_hours)
    cancelled: list[str] = []
    for repo in repos:
        for st in ("queued", "pending"):
            data = _gh_api_json(f"repos/{repo}/actions/runs?status={st}&per_page=10")
            for run in (data or {}).get("workflow_runs") or []:
                run_id = run.get("id")
                created = str(run.get("created_at") or "")
                if not run_id or not created:
                    continue
                try:
                    created_dt = dt.datetime.fromisoformat(
                        created.replace("Z", "+00:00")
                    )
                except ValueError:
                    continue
                if created_dt >= cutoff:
                    continue
                label = f"{repo}#{run_id}"
                if dry_run:
                    cancelled.append(f"would_cancel:{label}")
                    continue
                res = _gh_run(["run", "cancel", str(run_id), "--repo", repo])
                if res.returncode == 0:
                    cancelled.append(label)
                    log.info("Cancelled stale %s run %s", st, label)
                else:
                    log.warning(
                        "Failed to cancel stale run %s: %s", label, res.stderr.strip()
                    )
    return cancelled


def get_repo_var(repo_full_name: str, name: str) -> str | None:
    data = _gh_api_json(f"repos/{repo_full_name}/actions/variables/{name}")
    if isinstance(data, dict) and "value" in data:
        return str(data["value"])
    return None


def set_repo_var(repo_full_name: str, name: str, value: str, *, dry_run: bool) -> str:
    current = get_repo_var(repo_full_name, name)
    if current == value:
        return "unchanged"
    if dry_run:
        return f"would_set:{current}->{value}"
    res = _gh_run(["variable", "set", name, "--repo", repo_full_name, "--body", value])
    if res.returncode != 0:
        log.warning(
            "Failed to set %s=%s on %s: %s",
            name,
            value,
            repo_full_name,
            res.stderr.strip(),
        )
        return "error"
    return f"set:{current}->{value}"


def delete_legacy_vars(repo_full_name: str, *, dry_run: bool) -> list[str]:
    removed: list[str] = []
    for var in LEGACY_VARS:
        if get_repo_var(repo_full_name, var) is None:
            continue
        if dry_run:
            removed.append(f"would_delete:{var}")
            continue
        res = _gh_run(["variable", "delete", var, "--repo", repo_full_name])
        if res.returncode == 0:
            removed.append(f"deleted:{var}")
        else:
            log.warning(
                "Failed to delete %s on %s: %s", var, repo_full_name, res.stderr.strip()
            )
    return removed


def write_step_summary(
    rows: list[str], decision: Decision, quota: QuotaSnapshot
) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not summary_path:
        return
    rem_txt = (
        f"{quota.remaining_minutes:.0f} / {quota.included_minutes:.0f} min ({quota.remaining_pct:.1f}%)"
        if quota.remaining_minutes is not None and quota.included_minutes is not None
        else "unavailable"
    )
    lines = [
        "## Runner Quota Controller Summary",
        "",
        f"- **Quota source**: `{quota.source}` (`{rem_txt}`)",
        f"- **Target `{CANONICAL_VAR}`**: `{decision.use_github_runners}`",
        f"- **Reason**: {decision.reason}",
        "",
        "| Repository | Action | Legacy Cleanup |",
        "| :--- | :--- | :--- |",
        *rows,
        "",
    ]
    with open(summary_path, "a", encoding="utf-8") as fh:
        fh.write("\n".join(lines))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--owner", default=os.environ.get("GITHUB_REPOSITORY_OWNER", "FaserF")
    )
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--cleanup-legacy", action="store_true")
    parser.add_argument("--force-state", choices=("true", "false"), default=None)
    parser.add_argument("--repos", nargs="*", help="Override repo discovery")
    args = parser.parse_args(argv)

    force_state = (
        True
        if args.force_state == "true"
        else False
        if args.force_state == "false"
        else None
    )
    repos = args.repos if args.repos else discover_private_repos(args.owner)
    if not repos:
        log.info("No active private repositories found for %s", args.owner)
        return 0

    quota = fetch_quota_snapshot(args.owner, os.environ.get("GH_BILLING_TOKEN"))
    billing_hit = (
        None if force_state is not None else detect_recent_billing_error(repos)
    )
    self_hosted_idle = True
    if force_state is None and billing_hit is None:
        try:
            from scripts.ci_github_ops import fetch_self_hosted_capacity
        except ImportError:
            from ci_github_ops import fetch_self_hosted_capacity  # type: ignore[import-not-found,no-redef]
        cap = fetch_self_hosted_capacity(repos[0])
        if cap.available:
            self_hosted_idle = cap.matching_idle > 0
    decision = decide_runner_state(
        quota,
        billing_error_seen=billing_hit is not None,
        force_state=force_state,
        self_hosted_idle=self_hosted_idle,
    )
    log.info(
        "Quota source=%s billing_hit=%s decision=%s (%s)",
        quota.source,
        billing_hit is not None,
        decision.use_github_runners,
        decision.reason,
    )

    rows: list[str] = []
    for repo in repos:
        if is_repo_opted_out(repo):
            rows.append(f"| `{repo}` | `skipped (opt-out)` | — |")
            continue
        if decision.use_github_runners is None:
            action = "hold"
        else:
            target_val = "true" if decision.use_github_runners else "false"
            action = set_repo_var(repo, CANONICAL_VAR, target_val, dry_run=args.dry_run)
        legacy = (
            ", ".join(delete_legacy_vars(repo, dry_run=args.dry_run)) or "—"
            if args.cleanup_legacy
            else "—"
        )
        rows.append(f"| `{repo}` | `{action}` | `{legacy}` |")
        log.info("%s -> %s (legacy: %s)", repo, action, legacy)

    stale = cancel_stale_queued_runs(repos, dry_run=args.dry_run)
    if stale:
        log.info("Stale queued/pending runs handled: %s", stale)
        rows.append(f"| *(stale-queue cleanup)* | `{len(stale)} handled` | — |")

    write_step_summary(rows, decision, quota)
    return 0


if __name__ == "__main__":
    sys.exit(main())
