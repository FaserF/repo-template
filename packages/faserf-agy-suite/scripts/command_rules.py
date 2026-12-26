"""Deterministic PreToolUse command safety guardrails & reviewer/swarm policy rules."""

from __future__ import annotations

import re
import shlex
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
_RANK = {"deny": 2, "force_ask": 1}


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


def _eval_git_segment(tokens: list[str]) -> dict[str, str] | None:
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


def evaluate_command(command_line: str) -> dict[str, str] | None:
    """Evaluate a shell command string and return deny/force_ask or None if allowed."""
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
            worst = _pick_higher(worst, _eval_git_segment(tokens))
        elif exe in ("rm", "rmdir", "remove-item"):
            worst = _pick_higher(worst, _eval_rm_segment(tokens))
        elif exe in ("bash", "sh", "zsh", "dash") and "-c" in tokens:
            c_idx = tokens.index("-c")
            if c_idx + 1 < len(tokens):
                worst = _pick_higher(worst, evaluate_command(tokens[c_idx + 1]))
    return worst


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
