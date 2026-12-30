"""Autonomous OmniRoute Issue & PR Solver for @FaserF Fleet.

Gathers failing CI logs, unresolved GraphQL review threads, or issue details,
edits code via bounded ReAct tools, verifies tests/linters via ai_critic_gate,
and retries transient Cloudflare 522/5xx or 429 responses cleanly.
"""

from __future__ import annotations

import importlib
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))


def _load_sibling(name: str) -> Any:
    try:
        if __package__:
            return importlib.import_module(f".{name}", __package__)
        return importlib.import_module(name)
    except ModuleNotFoundError:
        ref = os.environ.get("TPL_REF") or "v11"
        for mod in (
            "ai_omniroute.py",
            "ai_context_helpers.py",
            "ai_critic_gate.py",
            "ai_lease.py",
            "ai_solver_tools.py",
        ):
            dest = _HERE / mod
            if not dest.is_file():
                urllib.request.urlretrieve(
                    f"https://raw.githubusercontent.com/FaserF/repo-template/{ref}/scripts/{mod}",
                    dest,
                )
        return importlib.import_module(name)


_helpers = _load_sibling("ai_context_helpers")
_critic = _load_sibling("ai_critic_gate")
_lease = _load_sibling("ai_lease")
_tools = _load_sibling("ai_solver_tools")

REPO_ROOT = _helpers.REPO_ROOT
TOOLS = _helpers.TOOLS
OmniRouteUnavailableError = _helpers.OmniRouteUnavailableError
build_context_prompt = _helpers.build_context_prompt
call_omniroute = _helpers.call_omniroute
exec_tool = _helpers.exec_tool
gh_api = _helpers.gh_api
run_cmd = _helpers.run_cmd
soft_fail = _helpers.soft_fail
extract_critic_target = _critic.extract_critic_target
run_critic_review = _critic.run_critic_review
run_programmatic_checks = _critic.run_programmatic_checks
acquire_lease = _lease.acquire_lease
escalate_to_hermes = _lease.escalate_to_hermes
release_lease = _lease.release_lease
AUTO_COMMIT_TAGS = _tools.AUTO_COMMIT_TAGS
MAX_AUTO_COMMITS_PER_PR = _tools.MAX_AUTO_COMMITS_PER_PR
write_outcome = _tools.write_outcome

__version__ = "12.6.10"

__all__ = [
    "AUTO_COMMIT_TAGS",
    "MAX_AUTO_COMMITS_PER_PR",
    "REPO_ROOT",
    "count_recent_auto_commits",
    "has_git_changes",
    "has_unresolved_conflicts",
    "main",
    "run_agent_loop",
    "safe_repo_path",
    "write_outcome",
]


def safe_repo_path(rel_path: str) -> Path:
    """Resolve a repository-relative path safely within REPO_ROOT."""
    _helpers.REPO_ROOT = REPO_ROOT
    return _helpers.safe_repo_path(rel_path)


def count_recent_auto_commits() -> int:
    """Count consecutive recent autonomous AI commits to prevent loops."""
    return _tools.count_recent_auto_commits(run_cmd)


def has_git_changes() -> bool:
    """Return True if tracked modifications, staged changes, or untracked files exist."""
    return _tools.has_git_changes(run_cmd)


def has_unresolved_conflicts() -> bool:
    """Return True if any unmerged conflict files remain."""
    return _tools.has_unresolved_conflicts(run_cmd)


def run_agent_loop(
    base_url: str,
    api_key: str,
    model: str,
    prompt_context: str,
    max_iterations: int,
) -> tuple[str, str]:
    """Execute bounded OmniRoute tool loop until finish tool or step limit."""
    _helpers.REPO_ROOT = REPO_ROOT
    messages: list[dict[str, Any]] = [
        {"role": "system", "content": _tools.build_system_prompt(REPO_ROOT)},
        {"role": "user", "content": prompt_context},
    ]

    for step in range(1, max_iterations + 1):
        print(f"[AI-Solver] Iteration {step}/{max_iterations}...")
        if step == max(2, max_iterations - 2):
            messages.append(
                {
                    "role": "user",
                    "content": (
                        "Budget warning: only 2 iterations remain. Stop exploring, "
                        "finalize any verified changes (or leave tree clean if no fix is clear), "
                        "and call finish(status=..., summary=...) now."
                    ),
                }
            )
        resp = call_omniroute(base_url, api_key, model, messages)
        msg = ((resp.get("choices") or [{}])[0]).get("message") or {}
        messages.append(msg)

        tool_calls = msg.get("tool_calls") or []
        if not tool_calls:
            content = (msg.get("content") or "").strip()
            return (
                "no_changes" if not has_git_changes() else "resolved",
                content or "Completed without explicit finish tool.",
            )

        for tc in tool_calls:
            fn = tc.get("function") or {}
            fn_name = fn.get("name", "")
            try:
                fn_args = json.loads(fn.get("arguments") or "{}")
            except json.JSONDecodeError:
                fn_args = {}
            if fn_name == "finish":
                done, final_status, final_summary = _tools.handle_finish(
                    repo_root=REPO_ROOT,
                    base_url=base_url,
                    api_key=api_key,
                    prompt_context=prompt_context,
                    req_status=str(fn_args.get("status") or "resolved"),
                    req_summary=str(fn_args.get("summary") or "Completed."),
                    step=step,
                    max_iterations=max_iterations,
                    tool_call_id=tc.get("id", ""),
                    messages=messages,
                    has_changes_fn=has_git_changes,
                    run_cmd_fn=run_cmd,
                    run_checks_fn=run_programmatic_checks,
                    critic_fn=run_critic_review,
                    extract_target_fn=extract_critic_target,
                )
                if done:
                    return final_status, final_summary
                continue
            try:
                result = exec_tool(fn_name, fn_args)
            except (
                OSError,
                ValueError,
                KeyError,
                json.JSONDecodeError,
                subprocess.SubprocessError,
            ) as exc:
                result = f"Tool error: {exc}"
            messages.append(
                {"role": "tool", "tool_call_id": tc.get("id", ""), "content": result}
            )

    finish_tools = [
        t for t in TOOLS if (t.get("function") or {}).get("name") == "finish"
    ]
    if finish_tools:
        messages.append(
            {
                "role": "user",
                "content": (
                    "Iteration budget exhausted. Call finish(status, summary) right now "
                    "summarizing what you verified and whether changes were applied."
                ),
            }
        )
        try:
            resp = call_omniroute(
                base_url, api_key, model, messages, tools=finish_tools
            )
            msg = ((resp.get("choices") or [{}])[0]).get("message") or {}
            for tc in msg.get("tool_calls") or []:
                fn = tc.get("function") or {}
                if fn.get("name") == "finish":
                    try:
                        args = json.loads(fn.get("arguments") or "{}")
                    except json.JSONDecodeError:
                        args = {}
                    return (
                        str(
                            args.get("status")
                            or ("resolved" if has_git_changes() else "no_changes")
                        ),
                        str(args.get("summary") or "Completed at iteration budget."),
                    )
        except (
            OmniRouteUnavailableError,
            urllib.error.URLError,
            TimeoutError,
            OSError,
        ) as exc:
            print(f"[AI-Solver] Final finish summary skipped: {exc}")

    return (
        "blocked",
        f"Reached maximum iteration limit ({max_iterations}) without finishing.",
    )


def main() -> int:
    """Run autonomous OmniRoute solver for PR, Issue, or Failed Run context."""
    is_pr = os.environ.get("IS_PR", "false").lower() == "true"
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    number = int(os.environ.get("TARGET_NUMBER", "0") or 0)
    title = os.environ.get("TARGET_TITLE", "")
    body = os.environ.get("TARGET_BODY") or os.environ.get("TARGET_BODY_FULL") or ""
    head_ref = os.environ.get("HEAD_REF", "")
    base_ref = os.environ.get("BASE_REF", "main")
    default_branch = os.environ.get("DEFAULT_BRANCH", "main")
    failed_run_id = os.environ.get("FAILED_RUN_ID", "")
    base_url = (os.environ.get("OMNIROUTE_BASE_URL") or "").strip()
    api_key = (os.environ.get("OMNIROUTE_API_KEY") or "").strip()
    model = os.environ.get("MODEL", "auto/coding") or "auto/coding"
    max_iter = int(os.environ.get("MAX_ITERATIONS", "20") or 20)
    token = os.environ.get("GH_TOKEN", "")

    if number <= 0 and not failed_run_id:
        write_outcome(
            "blocked",
            _tools.build_blocked_details(
                "Missing target PR, Issue, or Failed Workflow Run.",
                cause="Neither TARGET_NUMBER nor FAILED_RUN_ID was resolved from the trigger event.",
                remediation=[
                    "Trigger via `workflow_dispatch` with `target_number`, or apply the `status:ai-ready` label."
                ],
                repo=repo,
            ),
        )
        return 1
    if not base_url or not api_key:
        msg = _tools.missing_credentials_message(repo, base_url, api_key)
        soft_fail("AI Solver skipped (missing OmniRoute credentials)", msg)
        write_outcome("unavailable", msg)
        return 0
    if is_pr and count_recent_auto_commits() >= MAX_AUTO_COMMITS_PER_PR:
        write_outcome(
            "blocked",
            _tools.build_blocked_details(
                f"Loop guard triggered on PR #{number}",
                cause=f"PR #{number} already has {MAX_AUTO_COMMITS_PER_PR} consecutive autonomous fix commits.",
                remediation=[
                    "Review the latest autonomous commits and push a human commit to reset."
                ],
                repo=repo,
            ),
        )
        return 0
    if number > 0 and token:
        lease_ok, lease_msg = acquire_lease(repo, number, "actions-ai-solver", token)
        if not lease_ok:
            write_outcome("skipped", f"Yielding to active AI lease: {lease_msg}")
            print(f"Skipping due to active lease: {lease_msg}")
            return 0

    try:
        return _execute_solver(
            is_pr=is_pr,
            repo=repo,
            number=number,
            title=title,
            body=body,
            head_ref=head_ref,
            base_ref=base_ref,
            default_branch=default_branch,
            failed_run_id=failed_run_id,
            base_url=base_url,
            api_key=api_key,
            model=model,
            max_iter=max_iter,
            token=token,
        )
    finally:
        if number > 0 and token:
            release_lease(repo, number, "actions-ai-solver", token)


def _execute_solver(
    *,
    is_pr: bool,
    repo: str,
    number: int,
    title: str,
    body: str,
    head_ref: str,
    base_ref: str,
    default_branch: str,
    failed_run_id: str,
    base_url: str,
    api_key: str,
    model: str,
    max_iter: int,
    token: str,
) -> int:
    if not is_pr:
        branch_name = (
            f"ai/issue-{number}" if number > 0 else f"ai/ci-fix-{failed_run_id}"
        )
        code, _, err = run_cmd(["git", "checkout", "-B", branch_name])
        if code != 0:
            write_outcome(
                "blocked",
                _tools.build_blocked_details(
                    f"Failed to create branch `{branch_name}`",
                    cause=err.strip() or f"git checkout -B exited with code {code}.",
                    remediation=[
                        "Verify workflow `contents: write` permission and branch protection rules."
                    ],
                    repo=repo,
                ),
            )
            return 1
        head_ref = branch_name

    prompt_ctx, _ = build_context_prompt(
        repo, token, is_pr, number, title, body, base_ref, failed_run_id
    )
    try:
        status, summary = run_agent_loop(base_url, api_key, model, prompt_ctx, max_iter)
    except (
        OmniRouteUnavailableError,
        urllib.error.URLError,
        TimeoutError,
        OSError,
    ) as exc:
        msg = _tools.build_blocked_details(
            "OmniRoute provider/infrastructure unavailable",
            cause=f"{type(exc).__name__}: {exc} (model: `{model}`).",
            remediation=[
                "Verify OmniRoute is reachable and re-trigger (`status:ai-ready` or `workflow_dispatch`)."
            ],
            repo=repo,
        )
        soft_fail("AI Solver skipped (OmniRoute unavailable)", msg)
        write_outcome("unavailable", msg)
        return 0
    except (json.JSONDecodeError, RuntimeError) as exc:
        msg = _tools.build_blocked_details(
            "AI Solver internal error",
            cause=f"{type(exc).__name__}: {exc} (model: `{model}`).",
            remediation=[
                "Inspect the workflow run logs for the underlying solver logic error."
            ],
            repo=repo,
        )
        print(f"Solver blocked:\n{msg}")
        write_outcome("blocked", msg)
        return 1

    if has_unresolved_conflicts():
        run_cmd(["git", "merge", "--abort"])
        write_outcome(
            "blocked",
            _tools.build_blocked_details(
                "Unresolved merge conflict markers remained",
                cause="Git detected unmerged conflict markers after solver execution; merge was aborted safely.",
                remediation=[
                    "Rebase or merge the base branch manually and re-trigger `status:ai-ready`."
                ],
                repo=repo,
            ),
        )
        return 1

    if has_git_changes() and status == "resolved":
        prog_ok, prog_diag = run_programmatic_checks(REPO_ROOT)
        if not prog_ok:
            write_outcome(
                "blocked",
                _tools.build_blocked_details(
                    "Final programmatic verification gate failed",
                    cause=prog_diag[:500].strip() or "Linter or test suite failed.",
                    remediation=[
                        "Inspect failing test/linter output in workflow logs."
                    ],
                    repo=repo,
                ),
            )
            return 1
        ok, err_msg = _tools.commit_and_open_pr(
            is_pr=is_pr,
            repo=repo,
            number=number,
            title=title,
            summary=summary,
            failed_run_id=failed_run_id,
            head_ref=head_ref,
            default_branch=default_branch,
            token=token,
            run_cmd_fn=run_cmd,
            gh_api_fn=gh_api,
        )
        if not ok:
            write_outcome("blocked", err_msg)
            return 1

    write_outcome(status, summary)
    if status == "blocked" and number > 0 and token:
        escalate_to_hermes(
            repo,
            number,
            summary,
            token,
            webhook_url=os.environ.get("HERMES_WEBHOOK_URL", ""),
            webhook_secret=os.environ.get("HERMES_WEBHOOK_SECRET", ""),
        )
    print(f"Solver finished: status={status} summary={summary}")
    return 1 if status == "blocked" and not has_git_changes() else 0


if __name__ == "__main__":
    raise SystemExit(main())
