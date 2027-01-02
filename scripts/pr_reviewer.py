"""Automated OmniRoute PR Reviewer & Safe Auto-Fix Engine for @FaserF Fleet."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

try:
    if __package__:
        from . import pr_reviewer_gh as _gh
        from .ai_context_helpers import (
            OmniRouteUnavailableError,
            call_omniroute,
            soft_fail,
        )
    else:
        import pr_reviewer_gh as _gh  # type: ignore[import-not-found,no-redef]
        from ai_context_helpers import (  # type: ignore[import-not-found,no-redef]
            OmniRouteUnavailableError,
            call_omniroute,
            soft_fail,
        )
except ModuleNotFoundError:
    _ref = os.environ.get("TPL_REF") or "v12"
    for _mod in ("repo_config.py", "github_api.py", "ai_omniroute.py", "ai_context_helpers.py", "pr_reviewer_gh.py"):
        urllib.request.urlretrieve(
            f"https://raw.githubusercontent.com/FaserF/repo-template/{_ref}/scripts/{_mod}",
            _HERE / _mod,
        )
    import pr_reviewer_gh as _gh  # type: ignore[import-not-found,no-redef]
    from ai_context_helpers import (  # type: ignore[import-not-found,no-redef]
        OmniRouteUnavailableError,
        call_omniroute,
        soft_fail,
    )

__version__ = "12.7.6"

MARKER = _gh.MARKER
SECRET_RULES = _gh.SECRET_RULES
_gh_json = _gh.gh_json
_valid_diff_lines = _gh.valid_diff_lines
classify_pr = _gh.classify_pr
is_dependency_pr = _gh.is_dependency_pr
scan_diff_secrets = _gh.scan_diff_secrets

__all__ = [
    "MARKER",
    "SECRET_RULES",
    "_gh_json",
    "_valid_diff_lines",
    "classify_pr",
    "is_dependency_pr",
    "main",
    "scan_diff_secrets",
]


def main() -> int:
    """Execute PR review, deterministic checks, optional safe auto-fixes, and GitHub review submission."""
    pr_num = int(os.environ.get("PR_NUMBER", "0") or 0)
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    token = os.environ.get("BOT_TOKEN") or os.environ.get("GITHUB_TOKEN", "")
    omniroute_url = (
        os.environ.get("OMNIROUTE_BASE_URL") or "https://api.openai.com/v1"
    ).rstrip("/")
    omniroute_key = os.environ.get("OMNIROUTE_API_KEY", "")
    model = os.environ.get("MODEL", "auto/coding") or "auto/coding"
    can_autocommit = (
        os.environ.get("ALLOW_AUTOCOMMIT", "true").lower() == "true"
        and os.environ.get("SAME_REPO_PR", "false").lower() == "true"
        and Path(".git").is_dir()
    )
    if not token or not repo or pr_num <= 0:
        print("Missing review parameters. Exiting.")
        return 0

    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github.v3+json",
        "User-Agent": "FaserF-Hermes-Reviewer",
    }
    start_time = time.time()
    pr_data = _gh.gh_json(
        f"https://api.github.com/repos/{repo}/pulls/{pr_num}", headers
    )
    commit_sha = (pr_data.get("head") or {}).get("sha", "")
    head_ref = (pr_data.get("head") or {}).get("ref", "")
    pr_title = pr_data.get("title", "")
    pr_author = ((pr_data.get("user") or {}).get("login") or "").lower()
    is_self_dev = pr_author in {
        "faserf",
        "faserf-hermes-agent",
        "faserf-hermes-agent[bot]",
        "app/faserf-hermes-agent",
    }
    if any(
        m in pr_title.lower() for m in ("[skip hermes]", "[skip review]", "[skip ci]")
    ):
        print(f"Skipping review due to title marker: {pr_title}")
        return 0

    try:
        for r in _gh.gh_json(
            f"https://api.github.com/repos/{repo}/pulls/{pr_num}/reviews", headers
        ):
            login = ((r.get("user") or {}).get("login") or "").lower()
            if r.get("commit_id") == commit_sha and "faserf-hermes-agent" in login:
                print(
                    f"Commit {commit_sha[:8]} already reviewed by {login}. Skipping duplicate run."
                )
                return 0
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"Review dedup note: {exc}")

    try:
        with urllib.request.urlopen(
            urllib.request.Request(
                f"https://api.github.com/repos/{repo}/pulls/{pr_num}",
                headers={**headers, "Accept": "application/vnd.github.v3.diff"},
            ),
            timeout=20,
        ) as d_resp:
            diff_text = d_resp.read().decode("utf-8", errors="replace")
    except (urllib.error.URLError, OSError):
        diff_text = ""
    if not diff_text.strip():
        print("Empty diff. Exiting cleanly.")
        return 0

    changed_files: list[str] = []
    diff_line_count = 0
    for ln in diff_text.splitlines():
        if ln.startswith("+++ b/"):
            changed_files.append(ln[6:].strip())
        elif (ln.startswith("+") and not ln.startswith("+++")) or (
            ln.startswith("-") and not ln.startswith("---")
        ):
            diff_line_count += 1

    secret_findings = _gh.scan_diff_secrets(diff_text)
    if _gh.is_dependency_pr(pr_data, changed_files) and not secret_findings:
        print(
            "Dependency update PR detected cleanly with 0 secret issues; skipping AI review."
        )
        return 0
    if not omniroute_key and not secret_findings:
        soft_fail(
            "PR Reviewer skipped (missing OMNIROUTE_API_KEY)",
            "OMNIROUTE_API_KEY is not configured; deterministic secret scan passed.",
        )
        return 0

    review_mode, max_diff_len, routed_model = _gh.classify_pr(
        changed_files, diff_line_count, model
    )
    in_prog = f"{MARKER}\n> 🔄 **FaserF Hermes Agent Reviewer:** Analysis in progress...  \n> **Engine:** OmniRoute (`{routed_model}` · `{review_mode}`)"
    status_cid = _gh.update_status_comment(repo, pr_num, headers, in_prog)

    py_touched = [f for f in changed_files if f.endswith(".py") and Path(f).is_file()]
    autocommitted_notes = (
        _gh.run_deterministic_ruff_cleanup(py_touched)
        if can_autocommit and py_touched
        else []
    )
    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]

    cfg_path = resolve_repo_config_path(Path("."))
    rule_files: list[tuple[Path, int]] = [(Path("AGENTS.md"), 2500)]
    if cfg_path is not None:
        rule_files.append((cfg_path, 1000))
    repo_rules = "".join(
        f"\n--- {cfg_p.as_posix()} ---\n"
        + cfg_p.read_text(encoding="utf-8-sig", errors="replace")[:limit]
        for cfg_p, limit in rule_files
        if cfg_p.is_file()
    )
    lint_diag = ""
    if py_touched and shutil.which("ruff"):
        lint_res = subprocess.run(
            ["ruff", "check", *py_touched], capture_output=True, text=True, check=False
        )
        if lint_res.returncode != 0 and lint_res.stdout.strip():
            lint_diag = lint_res.stdout.strip()[:2500]

    ci_failures: list[str] = []
    try:
        cr_data = _gh.gh_json(
            f"https://api.github.com/repos/{repo}/commits/{commit_sha}/check-runs?per_page=50",
            headers,
        )
        for cr in cr_data.get("check_runs", []):
            cname = cr.get("name", "")
            if "hermes" not in cname.lower() and cr.get("conclusion") in (
                "failure",
                "timed_out",
                "action_required",
            ):
                ci_failures.append(f"- {cname}: {cr.get('conclusion')}")
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"Check-runs lookup note: {exc}")

    analyzed_diff, is_diff_truncated = _gh.prioritize_diff(diff_text, max_diff_len)
    docs_mode_hint = (
        "This PR only modifies docs/translations/assets. Focus strictly on typos, broken markdown/JSON, or schema errors. Do NOT ask for unit tests."
        if review_mode == "fast-docs"
        else 'For trivial, guaranteed non-breaking fixes (<= 5 lines), set "safe_autofix": true with exact unique "old_snippet" and "new_snippet".'
    )
    review_prompt = (
        f"You are FaserF Hermes Agent Reviewer.\n"
        f"Profile: {review_mode} ({len(changed_files)} files, {diff_line_count} changed lines). {docs_mode_hint}\n"
        "Ground every finding strictly in the diff, repository rules, and lint diagnostics. "
        'If no real defects exist, return "findings": [] and "event": "APPROVE".\n'
        f"{('Repository Rules:' + repo_rules) if repo_rules else ''}\n"
        f"{('Failing CI Check-Runs:' + chr(10) + chr(10).join(ci_failures)) if ci_failures else ''}\n"
        f"{('Automated Ruff Diagnostics:' + chr(10) + lint_diag) if lint_diag else ''}\n"
        'Return strictly valid JSON: {"event": "APPROVE"|"REQUEST_CHANGES"|"COMMENT", "short_summary": "...", "test_estimate": "...", "hygiene_notes": [], "findings": [{"path": "...", "line": 10, "severity": "Major"|"Minor"|"Suggestion", "title": "...", "body": "...", "safe_autofix": false, "old_snippet": "", "new_snippet": "", "suggested_diff": "", "agent_prompt": "..."}]}\n\n'
        f"Diff:\n```diff\n{analyzed_diff}\n```"
    )
    parsed: dict[str, Any] = {
        "event": "COMMENT",
        "short_summary": "Automated review complete.",
        "findings": [],
    }
    omniroute_failed = False
    if omniroute_key and not secret_findings:
        try:
            resp = call_omniroute(
                omniroute_url,
                omniroute_key,
                routed_model,
                [{"role": "user", "content": review_prompt}],
                tools=[],
                response_format={"type": "json_object"},
            )
            raw_out = (
                ((resp.get("choices") or [{}])[0].get("message") or {})
                .get("content", "")
                .strip()
            )
            if raw_out.startswith("```"):
                lines = raw_out.splitlines()
                raw_out = "\n".join(
                    lines[1:-1] if lines[-1].startswith("```") else lines[1:]
                ).strip()
            parsed = json.loads(raw_out)
        except (
            OmniRouteUnavailableError,
            urllib.error.URLError,
            OSError,
            TimeoutError,
        ) as exc:
            soft_fail("PR Reviewer AI pass skipped (OmniRoute unavailable)", str(exc))
            omniroute_failed = True
        except (json.JSONDecodeError, RuntimeError) as exc:
            print(f"OmniRoute review skipped: {exc}")
            omniroute_failed = True

    findings = _gh.apply_safe_autofixes(
        parsed.get("findings", []),
        can_autocommit=can_autocommit,
        secret_findings=secret_findings,
        changed_files=changed_files,
        autocommitted_notes=autocommitted_notes,
    )
    if can_autocommit:
        commit_sha = _gh.commit_autofixes(
            changed_files, head_ref, commit_sha, autocommitted_notes
        )

    if (
        secret_findings
        or lint_diag
        or any(f.get("severity") in ("Critical", "Major") for f in findings)
    ):
        event = "REQUEST_CHANGES"
    elif ci_failures:
        event = "COMMENT"
    else:
        event = parsed.get("event", "APPROVE" if not findings else "COMMENT")
        if not findings and event == "REQUEST_CHANGES":
            event = "APPROVE"

    if omniroute_failed and not secret_findings and not autocommitted_notes:
        if status_cid:
            _gh.update_status_comment(
                repo,
                pr_num,
                headers,
                f"{MARKER}\n> ℹ️ **FaserF Hermes Agent Reviewer:** AI review skipped (upstream unavailable); deterministic secret/hygiene checks passed.",
                status_cid=status_cid,
            )
        return 0

    top_body = _gh.build_review_body(
        commit_sha=commit_sha,
        review_mode=review_mode,
        routed_model=routed_model,
        is_self_dev=is_self_dev,
        secret_findings=secret_findings,
        autocommitted_notes=autocommitted_notes,
        is_diff_truncated=is_diff_truncated,
        max_diff_len=max_diff_len,
        findings=findings,
        short_summary=parsed.get("short_summary", ""),
        event=event,
    )
    inline_comments = _gh.build_inline_comments(diff_text, findings)
    review_payload: dict[str, Any] = {
        "commit_id": commit_sha,
        "body": top_body,
        "event": event,
    }
    if inline_comments:
        review_payload["comments"] = inline_comments
    try:
        _gh.gh_json(
            f"https://api.github.com/repos/{repo}/pulls/{pr_num}/reviews",
            headers,
            review_payload,
            method="POST",
        )
    except urllib.error.HTTPError:
        _gh.gh_json(
            f"https://api.github.com/repos/{repo}/pulls/{pr_num}/reviews",
            headers,
            {"commit_id": commit_sha, "body": top_body, "event": event},
            method="POST",
        )
    elapsed = int(time.time() - start_time)
    if status_cid:
        _gh.update_status_comment(
            repo,
            pr_num,
            headers,
            f"{MARKER}\n> ✅ **FaserF Hermes Agent Reviewer:** Completed in `{elapsed}s` (`{review_mode}`).  \n> **Verdict:** `{event}` ({len(findings)} findings, {len(autocommitted_notes)} auto-committed fixes)",
            status_cid=status_cid,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
