"""GitHub Actions CI/PR remediation, safe dev deploy, auto-merge, and Protocol-413 rollback."""

from __future__ import annotations

import json
import logging
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

logger = logging.getLogger("faserf_agy_suite.autopilot_git_ci")

_PROD_WORD_RE = re.compile(r"\bprod(?:uction)?\b", re.I)
_OK_CHECK_STATES = frozenset({"SUCCESS", "NEUTRAL", "SKIPPED"})

_SYSTEM_GH_CANDIDATES: tuple[str, ...] = ("/usr/bin/gh", "/usr/local/bin/gh", "/opt/homebrew/bin/gh")


def resolve_gh_binary() -> str:
    """Resolve authenticated system `gh` binary, avoiding unauthenticated plugin CLI shims."""
    env_bin = os.environ.get("GH_BIN", "").strip()
    if env_bin and os.access(env_bin, os.X_OK):
        return env_bin
    for cand in _SYSTEM_GH_CANDIDATES:
        if os.path.isfile(cand) and os.access(cand, os.X_OK):
            return cand
    return shutil.which("gh") or "gh"


def _run(cmd: list[str], cwd: Path, *, timeout: int = 30) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, cwd=str(cwd), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout, check=False)


_ORIGIN_SLUG_RE = re.compile(r"github\.com[:/]([^/\s]+/[^/\s]+?)(?:\.git)?/?$", re.I)


def _resolve_origin_repo_slug(repo_root: Path) -> str:
    """Resolve `owner/repo` from git remote `origin` so forks do not query `upstream`."""
    if not (repo_root / ".git").exists():
        return ""
    try:
        res = subprocess.run(
            ["git", "remote", "get-url", "origin"],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=10,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return ""
    if res.returncode != 0:
        return ""
    match = _ORIGIN_SLUG_RE.search(res.stdout.strip())
    return match.group(1) if match else ""


def inspect_ci_and_pr_feedback(repo_root: Path) -> list[dict[str, Any]]:
    candidates: list[dict[str, Any]] = []
    if not (repo_root / ".git").exists():
        return candidates
    gh = resolve_gh_binary()
    repo_slug = _resolve_origin_repo_slug(repo_root)
    repo_args = ["--repo", repo_slug] if repo_slug else []
    try:
        runs = _run([gh, "run", "list", *repo_args, "--limit", "15", "--json", "databaseId,name,workflowName,conclusion,headBranch,headSha,url"], repo_root, timeout=15)
        if runs.returncode == 0 and runs.stdout.strip():
            raw_runs = json.loads(runs.stdout)
            if not isinstance(raw_runs, list):
                raw_runs = []
            latest_sha_by_branch: dict[str, str] = {}
            seen_wf: set[tuple[str, str]] = set()
            for r in raw_runs:
                if not isinstance(r, dict):
                    continue
                branch = str(r.get("headBranch") or "")
                sha = str(r.get("headSha") or "")
                concl = str(r.get("conclusion") or "").lower()
                if branch and sha:
                    if branch not in latest_sha_by_branch:
                        latest_sha_by_branch[branch] = sha
                    elif sha != latest_sha_by_branch[branch]:
                        continue
                if concl not in ("success", "failure", "timed_out", "cancelled", "skipped"):
                    continue
                wf_name = str(r.get("workflowName") or r.get("name") or "")
                wf_key = (branch, wf_name)
                if wf_key in seen_wf:
                    continue
                if concl in ("success", "failure", "timed_out"):
                    seen_wf.add(wf_key)
                if concl not in ("failure", "timed_out"):
                    continue
                rid, log_tail = r.get("databaseId"), ""
                if rid:
                    lg = _run([gh, "run", "view", str(rid), *repo_args, "--log-failed"], repo_root, timeout=15)
                    if lg.returncode == 0 and lg.stdout.strip():
                        log_tail = lg.stdout[-800:]
                    else:
                        jr = _run([gh, "run", "view", str(rid), *repo_args, "--json", "jobs"], repo_root, timeout=15)
                        if jr.returncode == 0 and jr.stdout.strip():
                            try:
                                parsed_j = json.loads(jr.stdout)
                                jobs = parsed_j.get("jobs") if isinstance(parsed_j, dict) else []
                                if not isinstance(jobs, list):
                                    jobs = []
                                failed_parts = [
                                    f"{j.get('name')}: {[s.get('name') for s in (j.get('steps') or []) if isinstance(s, dict) and str(s.get('conclusion') or '').lower() in ('failure', 'timed_out')]}"
                                    for j in jobs
                                    if isinstance(j, dict) and str(j.get("conclusion") or "").lower() in ("failure", "timed_out")
                                ]
                                log_tail = "; ".join(failed_parts)[-800:]
                            except (ValueError, TypeError):
                                log_tail = ""
                header = f"Run {r.get('url')}\n\n"
                budget = max(0, 900 - len(header))
                desc = (header + (log_tail[-budget:] if budget else "")).strip()
                candidates.append({"id": f"ci:{rid}", "source": "ci_failure", "domain": "bugs", "priority": "P0", "title": f"Fix failing CI workflow: {wf_name} ({branch})", "description": desc, "files": [], "estimated_files": 2, "in_flight": True, "branch": branch, "ci_run_id": rid})
    except (OSError, subprocess.SubprocessError, ValueError) as exc:
        logger.debug("CI run inspection skipped: %s", exc)
    try:
        prs = _run([gh, "pr", "list", *repo_args, "--state", "open", "--limit", "5", "--json", "number,title,headRefName,reviewDecision,statusCheckRollup,url"], repo_root, timeout=15)
        if prs.returncode == 0 and prs.stdout.strip():
            for p in json.loads(prs.stdout):
                num = p.get("number")
                decision = str(p.get("reviewDecision") or "").upper()
                failing = [c.get("name") for c in (p.get("statusCheckRollup") or []) if isinstance(c, dict) and str(c.get("conclusion") or "").upper() == "FAILURE"]
                if decision == "CHANGES_REQUESTED" or failing:
                    candidates.append({"id": f"pr:{num}", "source": "pr_review", "domain": "bugs", "priority": "P0", "title": f"Remediate PR #{num}: {p.get('title')}", "description": f"Review={decision or 'NONE'} failing_checks={failing} url={p.get('url')}", "files": [], "estimated_files": 2, "in_flight": True, "pr_number": num, "branch": str(p.get("headRefName") or "")})
    except (OSError, subprocess.SubprocessError, ValueError) as exc:
        logger.debug("PR feedback inspection skipped: %s", exc)
    return candidates


def try_automerge_green_pr(repo_root: Path, pr_number: int, *, domain: str, lens_verdict: str, deploy_ok: bool, auto_merge_non_feature: bool = True, require_checks: bool = True) -> dict[str, Any]:
    if str(domain or "").lower() == "new-features":
        return {"ok": False, "merged": False, "reason": "new_feature_requires_human_merge"}
    if not auto_merge_non_feature:
        return {"ok": False, "merged": False, "reason": "auto_merge_disabled"}
    if str(lens_verdict or "").upper() != "PASS":
        return {"ok": False, "merged": False, "reason": f"lens_verdict_{lens_verdict}"}
    if not deploy_ok:
        return {"ok": False, "merged": False, "reason": "dev_deploy_not_green"}
    gh = resolve_gh_binary()
    repo_slug = _resolve_origin_repo_slug(repo_root)
    repo_args = ["--repo", repo_slug] if repo_slug else []
    try:
        chk = _run([gh, "pr", "view", str(pr_number), *repo_args, "--json", "statusCheckRollup"], repo_root, timeout=20)
        if chk.returncode != 0:
            return {"ok": False, "merged": False, "reason": "checks_unavailable"}
        payload = json.loads(chk.stdout or "{}")
        rollup = payload.get("statusCheckRollup") if isinstance(payload, dict) else None
        if not isinstance(rollup, list):
            return {"ok": False, "merged": False, "reason": "checks_unavailable"}
        if require_checks and not rollup:
            return {"ok": False, "merged": False, "reason": "no_checks_reported"}
        bad: list[str] = []
        for item in rollup:
            if not isinstance(item, dict):
                continue
            status = str(item.get("conclusion") or item.get("state") or item.get("status") or "").upper()
            if status not in _OK_CHECK_STATES:
                bad.append(str(item.get("name") or item.get("context") or "unknown"))
        if bad:
            return {"ok": False, "merged": False, "reason": f"checks_not_green:{bad[:4]}"}
        mrg = _run([gh, "pr", "merge", str(pr_number), *repo_args, "--squash", "--delete-branch"], repo_root, timeout=30)
        return {"ok": True, "merged": True, "pr_number": pr_number} if mrg.returncode == 0 else {"ok": False, "merged": False, "reason": (mrg.stderr or mrg.stdout).strip()[:200]}
    except (OSError, subprocess.SubprocessError, ValueError) as exc:
        return {"ok": False, "merged": False, "reason": str(exc)[:200]}


def run_safe_dev_deploy(repo_root: Path, *, mode: str = "safe_auto", allow_prod: bool = False) -> dict[str, Any]:
    if mode == "off":
        return {"ok": True, "skipped": True, "reason": "dev_deploy_disabled"}
    proj_file = repo_root / ".faserf-swarm" / "project.json"
    dev_cmd = ""
    if proj_file.is_file():
        try:
            dev_cmd = str(json.loads(proj_file.read_text(encoding="utf-8")).get("dev_deploy_cmd") or "").strip()
        except (OSError, ValueError) as exc:
            logger.debug("project.json read skipped: %s", exc)
    if dev_cmd and not (_PROD_WORD_RE.search(dev_cmd) and not allow_prod):
        try:
            res = _run(["bash", "-lc", dev_cmd], repo_root, timeout=180)
            return {"ok": res.returncode == 0, "mode": "project_dev_cmd", "exit_code": res.returncode, "output_tail": (res.stdout + "\n" + res.stderr)[-500:]}
        except (OSError, subprocess.SubprocessError) as exc:
            return {"ok": False, "mode": "project_dev_cmd", "error": str(exc)[:200]}
    privacy_script = repo_root / "scripts" / "check-privacy.py"
    if privacy_script.is_file():
        try:
            res = _run([sys.executable, str(privacy_script)], repo_root, timeout=30)
            if res.returncode != 0:
                return {"ok": False, "mode": "privacy_smoke", "exit_code": res.returncode, "output_tail": (res.stderr or res.stdout)[-400:]}
        except (OSError, subprocess.SubprocessError) as exc:
            return {"ok": False, "mode": "privacy_smoke", "error": str(exc)[:200]}
    return {"ok": True, "skipped": True, "mode": "ephemeral_smoke", "reason": "no_dev_deploy_configured", "prod_touched": False}


def rollback_wave_files(repo_root: Path, touched_files: list[str], untracked_files: list[str] | None = None) -> dict[str, Any]:
    """Protocol-413-safe rollback of ONLY explicit files modified by a failed wave."""
    restored, removed, errors = [], [], []
    for rel in touched_files:
        clean = str(rel or "").strip()
        if not clean or clean.startswith("/") or ".." in Path(clean).parts:
            continue
        res = _run(["git", "checkout", "HEAD", "--", clean], repo_root, timeout=15)
        (restored.append(clean) if res.returncode == 0 else errors.append(f"{clean}: {res.stderr.strip()[:100]}"))
    for rel in (untracked_files or []):
        clean = str(rel or "").strip()
        if not clean or clean.startswith("/") or ".." in Path(clean).parts:
            continue
        target = repo_root / clean
        if target.is_file():
            try:
                target.unlink()
                removed.append(clean)
            except OSError as exc:
                errors.append(f"{clean}: {exc}")
    return {"ok": not errors, "restored": restored, "removed": removed, "errors": errors}
