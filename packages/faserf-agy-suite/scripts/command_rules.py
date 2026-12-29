"""Deterministic PreToolUse command safety guardrails & reviewer/swarm policy rules."""

from __future__ import annotations

import re
import shlex
from pathlib import Path
from typing import Any

from review_state import has_valid_swarm_handoff

_PROTECTED_BRANCHES = frozenset({"main", "master"})
_HOOKED_GIT_SUBS = frozenset({"commit", "push", "merge", "rebase", "cherry-pick"})
_PREFIX_WRAPPERS = frozenset({"sudo", "doas", "env", "command", "exec", "nohup", "time", "nice", "timeout"})
_REVIEWER_NAME_RE = re.compile(
    r"(?:^@?|[/:])(?:blind-edge-hunter|blind-reviewer|acceptance-auditor|acceptance-reviewer)(?:[-_][a-z0-9_-]+)?$",
    re.IGNORECASE,
)
_DISALLOWED_REVIEW_MODEL_RE = re.compile(r"\b(?:pro|hydrogen|flash|flash_lite)\b", re.IGNORECASE)
_ROOT_OR_HOME_RE = re.compile(
    r"^(?:/+\*?|[A-Za-z]:[\\/]*(?:\*(?:\.\*)?)?|~/?\*?|\$\{?(?:HOME|USERPROFILE)\}?/?\*?|/home/?\*?|/Users/?\*?)$",
    re.IGNORECASE,
)
_SHELL_SPLIT_RE = re.compile(r"\s*(?:&&|\|\||;|\||\n)\s*")
_RANK = {"deny": 2, "force_ask": 1, "allow": 0}
_READONLY_STASH_SUBS = frozenset({"list", "show"})
_GRADLE_BUILD_TASKS = frozenset({
    "build", "assemble", "assembledebug", "assemblerelease", "bundle", "bundledebug",
    "bundlerelease", "test", "testdebugunittest", "testreleaseunittest", "check", "lint",
    "lintdebug", "lintrelease", "compiledebugkotlin", "compilereleasekotlin",
    "connectedandroidtest", "connecteddebugandroidtest",
})
_DOTNET_BUILD_SUBS = frozenset({"build", "test", "publish", "pack", "restore"})


def _has_local_build_override(cmd_line: str) -> bool:
    """Return True when LOCAL_BUILD_OK=1 is explicitly set in env prefix or process."""
    import os

    if os.environ.get("LOCAL_BUILD_OK") == "1":
        return True
    return bool(re.search(r"(?:^|\s|;|&&|\|\|)LOCAL_BUILD_OK=1(?:\s|$)", cmd_line))


def _is_build_queue_invocation(cmd: str) -> bool:
    """Return True when the command submits a job to suite_cli.py build (so quoted --cmd isn't blocked)."""
    return bool(re.search(r"\bsuite_cli\.py\s+build\s+run\b", cmd))


def _eval_build_segment(tokens: list[str], *, raw_cmd: str) -> dict[str, str] | None:
    """Hard-block raw Gradle/.NET builds so agents route through the Dell Build Queue."""
    if _has_local_build_override(raw_cmd) or _is_build_queue_invocation(raw_cmd):
        return None
    exe = tokens[0].rsplit("/", 1)[-1].lower()
    if exe in ("gradlew", "gradlew.bat", "gradle", "gradle.bat"):
        args = [t.lower().rsplit(":", 1)[-1] for t in tokens[1:] if not t.startswith("-")]
        if any(a in _GRADLE_BUILD_TASKS or a.startswith(("assemble", "bundle", "compile", "test")) for a in args):
            return {
                "decision": "deny",
                "reason": (
                    "[faserf-agy-suite] Direct Gradle builds are blocked to prevent duplicate toolchains "
                    "and OOM. Use `suite_build_run` MCP tool or "
                    "`python3 scripts/suite_cli.py build run --type android --cwd . --cmd \"...\"`. "
                    "Bypass only for emergencies with `LOCAL_BUILD_OK=1`."
                ),
            }
    if exe in ("dotnet", "dotnet.exe") and len(tokens) >= 2:
        sub = next((t.lower() for t in tokens[1:] if not t.startswith("-")), "")
        if sub in _DOTNET_BUILD_SUBS:
            return {
                "decision": "deny",
                "reason": (
                    "[faserf-agy-suite] Direct `dotnet "
                    f"{sub}` is blocked to route through the shared Build Queue. Use `suite_build_run` "
                    "MCP tool or `python3 scripts/suite_cli.py build run --type jellyfin --cwd . --cmd \"...\"`. "
                    "Bypass only for emergencies with `LOCAL_BUILD_OK=1`."
                ),
            }
    return None


def _pick_higher(cur: dict[str, str] | None, cand: dict[str, str] | None) -> dict[str, str] | None:
    if not cand:
        return cur
    if not cur:
        return cand
    return cand if _RANK.get(cand["decision"], 0) > _RANK.get(cur["decision"], 0) else cur


def _strip_wrappers(tokens: list[str]) -> list[str]:
    idx = 0
    while idx < len(tokens):
        tok = tokens[idx]
        if "=" in tok and not tok.startswith("-") and re.match(r"^[A-Za-z_][A-Za-z0-9_]*=", tok):
            idx += 1
            continue
        base = tok.rsplit("/", 1)[-1].lower()
        if base in _PREFIX_WRAPPERS:
            idx += 1
            while idx < len(tokens) and tokens[idx].startswith("-"):
                idx += 1
            if base == "timeout" and idx < len(tokens):
                idx += 1
            continue
        break
    return tokens[idx:]


def _eval_git_segment(
    tokens: list[str],
    *,
    protocol_413_guard_enabled: bool = True,
    pull_rebase_nudge_enabled: bool = True,
) -> dict[str, str] | None:
    i = 1
    while i < len(tokens) and tokens[i].startswith("-"):
        opt = tokens[i]
        if opt == "-c" and i + 1 < len(tokens):
            if "core.hookspath" in tokens[i + 1].lower():
                return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: overriding core.hooksPath bypasses git hooks."}
            i += 2
            continue
        if opt.startswith("-c") and "core.hookspath" in opt.lower():
            return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: overriding core.hooksPath bypasses git hooks."}
        if opt in ("-C", "--git-dir", "--work-tree", "--namespace") and i + 1 < len(tokens):
            i += 2
            continue
        i += 1
    if i >= len(tokens):
        return None
    sub = tokens[i].lower()
    rest = tokens[i + 1 :]
    flags = {t.lower() for t in rest if t.startswith("-")}

    if protocol_413_guard_enabled:
        if sub == "add":
            has_all = "-a" in flags or "--all" in flags
            has_dot = any(t in (".", "./") for t in rest if not t.startswith("-"))
            if has_all or has_dot:
                return {
                    "decision": "deny",
                    "reason": "Blocked by faserf-agy-suite (Protocol 413): stage only explicitly modified files instead of `git add -A`/`.`.",
                }
        if sub == "stash":
            stash_pos = [t.lower() for t in rest if not t.startswith("-")]
            if not stash_pos or stash_pos[0] not in _READONLY_STASH_SUBS:
                return {
                    "decision": "deny",
                    "reason": "Blocked by faserf-agy-suite (Protocol 413): `git stash` is forbidden; keep work in explicit commits or worktrees.",
                }
    if pull_rebase_nudge_enabled and sub == "pull":
        has_rebase = "--rebase" in flags or "-r" in flags or "--ff-only" in flags or any(f.startswith("--rebase=") for f in flags)
        if not has_rebase:
            return {
                "decision": "allow",
                "reason": "[faserf-agy-suite] Prefer `git pull --rebase` to keep linear history and avoid merge-commit noise.",
            }

    if sub in _HOOKED_GIT_SUBS and ("--no-verify" in flags or any(re.match(r"^-[a-z]*n[a-z]*$", t) for t in rest if sub == "commit")):
        return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: `--no-verify` bypasses deterministic git hooks."}
    if sub == "reset" and "--hard" in flags:
        return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: `git reset --hard` destroys uncommitted work."}
    if sub == "clean" and any(t == "--force" or (t.startswith("-") and not t.startswith("--") and "f" in t[1:]) for t in rest):
        return {"decision": "force_ask", "reason": "faserf-agy-suite requires confirmation before `git clean -f` deletes untracked files."}
    if sub == "push":
        if "--mirror" in flags:
            return {"decision": "force_ask", "reason": "faserf-agy-suite requires confirmation before `git push --mirror`."}
        positionals = [t for t in rest if not t.startswith("-")]
        is_force = any(t in ("-f", "--force", "--force-with-lease") or t.startswith("--force-with-lease=") for t in rest) or any(p.startswith("+") for p in positionals[1:])
        is_delete = "--delete" in flags or "-d" in flags or any(p.startswith(":") for p in positionals[1:])
        targets = [p.lstrip("+").split(":")[-1].lower() for p in positionals[1:]]
        touches_protected = any(t in _PROTECTED_BRANCHES for t in targets)
        if is_delete and touches_protected:
            return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: deleting main/master on a remote is forbidden."}
        if is_force and (touches_protected or not targets):
            if touches_protected:
                return {"decision": "deny", "reason": "Blocked by faserf-agy-suite: force-pushing to main/master is forbidden."}
            return {"decision": "force_ask", "reason": "faserf-agy-suite requires confirmation before force-pushing."}
        if is_force:
            return {"decision": "force_ask", "reason": "faserf-agy-suite requires confirmation before force-pushing."}
        if any(re.match(r"^(?:refs/tags/)?v\d+", t) for t in targets) and not is_delete:
            return {
                "decision": "allow",
                "reason": "[faserf-agy-suite] Before pushing a release tag, run `python3 scripts/preflight.py --release` locally to catch line-limit/domain/permission issues in <10s.",
            }
    return None


def _eval_rm_segment(tokens: list[str]) -> dict[str, str] | None:
    rest = tokens[1:]
    recursive = any(
        t in ("-r", "-R", "--recursive") or (t.startswith("-") and not t.startswith("--") and ("r" in t[1:].lower()))
        for t in rest
    )
    if not recursive:
        return None
    targets = [t for t in rest if not t.startswith("-")]
    for tgt in targets:
        if _ROOT_OR_HOME_RE.match(tgt.strip()):
            return {"decision": "deny", "reason": f"Blocked by faserf-agy-suite: destructive root/home deletion ({tgt})."}
    return None


def evaluate_command(
    command_line: str,
    *,
    protocol_413_guard_enabled: bool = True,
    pull_rebase_nudge_enabled: bool = True,
    enforce_build_queue: bool = False,
) -> dict[str, str] | None:
    """Evaluate a shell command string and return deny/force_ask/allow-hint or None."""
    cmd = str(command_line or "").strip()
    if not cmd:
        return None
    if len(cmd) > 16384:
        return {"decision": "force_ask", "reason": "faserf-agy-suite requires confirmation for oversized command lines (>16 KB)."}

    worst: dict[str, str] | None = None
    for seg in _SHELL_SPLIT_RE.split(cmd):
        seg = seg.strip()
        if not seg:
            continue
        try:
            tokens = shlex.split(seg, posix=True)
        except ValueError:
            tokens = seg.split()
        tokens = _strip_wrappers(tokens)
        if not tokens:
            continue
        exe = tokens[0].rsplit("/", 1)[-1].lower()
        if exe in ("git", "git.exe"):
            worst = _pick_higher(
                worst,
                _eval_git_segment(
                    tokens,
                    protocol_413_guard_enabled=protocol_413_guard_enabled,
                    pull_rebase_nudge_enabled=pull_rebase_nudge_enabled,
                ),
            )
        elif exe in ("rm", "rmdir", "remove-item"):
            worst = _pick_higher(worst, _eval_rm_segment(tokens))
        elif enforce_build_queue and exe in ("gradlew", "gradlew.bat", "gradle", "gradle.bat", "dotnet", "dotnet.exe"):
            worst = _pick_higher(worst, _eval_build_segment(tokens, raw_cmd=cmd))
        elif exe in ("gh", "gh.exe") and len(tokens) >= 4 and tokens[1:4] == ["workflow", "run", "release.yml"]:
            worst = _pick_higher(
                worst,
                {
                    "decision": "allow",
                    "reason": "[faserf-agy-suite] Before triggering release.yml, run `python3 scripts/preflight.py --release` locally to fail fast in <10s.",
                },
            )
        elif exe in ("bash", "sh", "zsh", "dash") and "-c" in tokens:
            c_idx = tokens.index("-c")
            if c_idx + 1 < len(tokens):
                worst = _pick_higher(
                    worst,
                    evaluate_command(
                        tokens[c_idx + 1],
                        protocol_413_guard_enabled=protocol_413_guard_enabled,
                        pull_rebase_nudge_enabled=pull_rebase_nudge_enabled,
                        enforce_build_queue=enforce_build_queue,
                    ),
                )
    return worst


def extract_git_commit_cwd(command_line: str, default_cwd: str = "") -> Path | None:
    """Return target repo path when command runs a real ``git commit``, else None."""
    cur_cwd = Path(default_cwd) if default_cwd else Path.cwd()
    for seg in _SHELL_SPLIT_RE.split(str(command_line or "")):
        seg = seg.strip()
        if not seg:
            continue
        try:
            tokens = shlex.split(seg, posix=True)
        except ValueError:
            tokens = seg.split()
        tokens = _strip_wrappers(tokens)
        if not tokens:
            continue
        exe = tokens[0].rsplit("/", 1)[-1].lower()
        if exe == "cd" and len(tokens) >= 2:
            target = Path(tokens[1]).expanduser()
            cur_cwd = target if target.is_absolute() else (cur_cwd / target)
            continue
        if exe in ("git", "git.exe"):
            git_cwd = cur_cwd
            i = 1
            while i < len(tokens) and tokens[i].startswith("-"):
                opt = tokens[i]
                if opt == "-C" and i + 1 < len(tokens):
                    t = Path(tokens[i + 1]).expanduser()
                    git_cwd = t if t.is_absolute() else (git_cwd / t)
                    i += 2
                    continue
                if opt in ("-c", "--git-dir", "--work-tree", "--namespace") and i + 1 < len(tokens):
                    i += 2
                    continue
                i += 1
            if i < len(tokens) and tokens[i].lower() == "commit":
                rest = {t.lower() for t in tokens[i + 1 :]}
                if "--dry-run" not in rest:
                    return git_cwd
    return None


def evaluate_reviewer_or_swarm_call(
    tool_name: str,
    args: dict[str, Any],
    *,
    cwd: str = "",
    reviewer_gate_enabled: bool = False,
    require_explicit_swarm_model: bool = False,
) -> dict[str, str] | None:
    """Optional Phase 4 reviewer routing & explicit swarm model policy gate."""
    norm = tool_name.lower().replace("_", "").replace("-", "")
    if norm == "invokesubagent":
        if not reviewer_gate_enabled:
            return None
        tname = str(args.get("TypeName") or args.get("typeName") or "").strip()
        if _REVIEWER_NAME_RE.search(tname):
            return {
                "decision": "deny",
                "reason": "Blocked by faserf-agy-suite: route Phase 4 blind/acceptance reviewers via `suite_lens_review` or `suite_cli.py lens-review`.",
            }
        return None

    if norm == "swarm":
        action = str(args.get("action") or "").strip().lower()
        if action not in ("add", "model"):
            return None
        worker = str(args.get("name") or "").strip()
        model = str(args.get("model") or "").strip()
        if require_explicit_swarm_model and action == "add" and worker.lower() != "monitor":
            if not model or model.lower() == "inherit":
                return {
                    "decision": "deny",
                    "reason": "Blocked by faserf-agy-suite: `swarm add` requires an explicit `model` (not omitted or `inherit`).",
                }
        if reviewer_gate_enabled and _REVIEWER_NAME_RE.search(worker):
            if model and _DISALLOWED_REVIEW_MODEL_RE.search(model):
                return {
                    "decision": "deny",
                    "reason": f"Blocked by faserf-agy-suite: model '{model}' is disallowed for Phase 4 blind/acceptance reviewers (use Neon/Carbon/Claude).",
                }
            if cwd and not has_valid_swarm_handoff(cwd):
                return {
                    "decision": "deny",
                    "reason": "Blocked by faserf-agy-suite: Phase 4 reviewer swarm spawn requires a HEAD-bound `swarm_handoff` from `lens-review`.",
                }
    return None
