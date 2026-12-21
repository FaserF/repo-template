"""Programmatic Pre-Commit Verification & Independent AI Critic Gate."""

from __future__ import annotations

import ast
import json
import re
import shutil
import subprocess
import sys
import urllib.error
from pathlib import Path

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

if __package__:
    from .ai_context_helpers import (
        OmniRouteUnavailableError,
        call_omniroute,
        soft_fail,
    )
else:
    from ai_context_helpers import (
        OmniRouteUnavailableError,
        call_omniroute,
        soft_fail,
    )

__version__ = "2.0.0"

MAX_FILE_LINES = 600
SOURCE_EXTS = {".py", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs", ".go"}
SECRET_PATTERNS = (
    re.compile(r"gh[pousr]_[A-Za-z0-9_]{20,}"),
    re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----"),
    re.compile(r"(?i)\bsk-[A-Za-z0-9_-]{20,}\b"),
    re.compile(
        r"(?i)(?:api_key|secret|password|token)\s*=\s*['\"][A-Za-z0-9+/=_-]{16,}['\"]"
    ),
)


def _run(cmd: list[str], cwd: Path, timeout: int = 180) -> tuple[int, str]:
    try:
        proc = subprocess.run(
            cmd,
            cwd=str(cwd),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
            check=False,
        )
        out = ((proc.stdout or "") + "\n" + (proc.stderr or "")).strip()
        return proc.returncode, out[-4000:]
    except (OSError, subprocess.TimeoutExpired) as exc:
        return 1, f"{cmd[0]} failed: {exc}"


def _check_python_ast(path: Path) -> list[str]:
    issues: list[str] = []
    try:
        tree = ast.parse(
            path.read_text(encoding="utf-8", errors="replace"), filename=str(path)
        )
    except SyntaxError as exc:
        return [f"{path.name}:{exc.lineno}: SyntaxError: {exc.msg}"]

    for node in ast.walk(tree):
        if isinstance(node, ast.ExceptHandler):
            if len(node.body) == 1 and isinstance(node.body[0], ast.Pass):
                issues.append(
                    f"{path.name}:{node.lineno}: silent 'except: pass' is forbidden"
                )
            if node.name:
                for inner in ast.walk(node):
                    if (
                        isinstance(inner, ast.Raise)
                        and inner.cause is None
                        and isinstance(inner.exc, ast.Name)
                        and inner.exc.id == node.name
                    ):
                        issues.append(
                            f"{path.name}:{inner.lineno}: 'raise {node.name}' loses traceback; use 'raise' or 'raise ... from {node.name}'"
                        )
    return issues


def _git_modified_files(repo_root: Path) -> list[str]:
    code, out = _run(["git", "status", "--porcelain"], repo_root, timeout=15)
    if code != 0:
        return []
    files: list[str] = []
    for line in out.splitlines():
        if len(line) < 4:
            continue
        rel = line[3:].split(" -> ")[-1].strip()
        if rel:
            files.append(rel)
    return files


def run_programmatic_checks(
    repo_root: Path, modified_files: list[str] | None = None
) -> tuple[bool, str]:
    """Run deterministic line-limit, AST, secret-scan, lint, and test checks."""
    files = (
        modified_files if modified_files is not None else _git_modified_files(repo_root)
    )
    failures: list[str] = []
    notes: list[str] = []

    for rel in files:
        p = (repo_root / rel).resolve()
        if not p.is_file() or p.suffix.lower() not in SOURCE_EXTS:
            continue
        lines = p.read_text(encoding="utf-8", errors="replace").splitlines()
        if len(lines) > MAX_FILE_LINES:
            failures.append(
                f"{rel}: {len(lines)} lines exceeds {MAX_FILE_LINES}-line limit"
            )
        if p.suffix.lower() == ".py":
            failures.extend(_check_python_ast(p))

    _, diff_out = _run(["git", "diff", "HEAD"], repo_root, timeout=20)
    for line in diff_out.splitlines():
        if (
            line.startswith("+")
            and not line.startswith("+++")
            and any(pat.search(line) for pat in SECRET_PATTERNS)
        ):
            failures.append("Detected potential hardcoded secret in added diff line")
            break

    py_files = [f for f in files if f.endswith(".py") and (repo_root / f).is_file()]
    if py_files and shutil.which("ruff"):
        rc, out = _run(["ruff", "check", *py_files], repo_root, timeout=60)
        if rc != 0:
            failures.append(f"ruff check failed:\n{out}")
        else:
            notes.append("ruff: passed")

    if (repo_root / "tests").is_dir() and shutil.which("pytest"):
        rc, out = _run(["pytest", "-q", "--tb=short"], repo_root, timeout=180)
        if rc != 0:
            failures.append(f"pytest failed:\n{out}")
        else:
            notes.append("pytest: passed")

    if (repo_root / "package.json").is_file() and shutil.which("npm"):
        pkg = json.loads((repo_root / "package.json").read_text(encoding="utf-8"))
        scripts = pkg.get("scripts") or {}
        if "test" in scripts and "no test specified" not in str(scripts["test"]):
            rc, out = _run(["npm", "test", "--silent"], repo_root, timeout=180)
            if rc != 0:
                failures.append(f"npm test failed:\n{out}")
            else:
                notes.append("npm test: passed")

    if failures:
        return False, "\n".join(failures)
    return True, "; ".join(notes) or "programmatic checks passed"


def extract_critic_target(prompt_context: str) -> str:
    """Condense prompt_context into concise objective + diff stat + failing CI logs for Critic."""
    lines = prompt_context.splitlines()
    keep: list[str] = []
    skip_untrusted = False
    for ln in lines:
        if ln.startswith(("Description:", "Issue Comments:")):
            skip_untrusted = True
            continue
        if ln.startswith(
            (
                "Repository:",
                "Target:",
                "PR Diff Stat:",
                "Unresolved Review Threads:",
                "Recent Bot/Maintainer Comments:",
                "Failing Workflow Run",
                "MERGE CONFLICTS DETECTED",
            )
        ):
            skip_untrusted = False
        if not skip_untrusted:
            keep.append(ln)
    condensed = "\n".join(keep).strip()
    if len(condensed) < 80:
        return prompt_context[:3500]
    return condensed[:3500]


def run_critic_review(
    base_url: str,
    api_key: str,
    target_summary: str,
    diff_text: str,
    programmatic_report: str,
    model: str = "auto/smart",
) -> tuple[bool, str]:
    """Independent Critic call verifying diff correctness, scope, and no stubs/regressions."""
    if not diff_text.strip() or not base_url or not api_key:
        return True, "Critic skipped (no diff or credentials)"

    prompt = (
        "You are an independent Staff Security & Code Review Critic.\n"
        "Inspect the proposed git diff against the objective and programmatic check report.\n"
        "Reject ONLY for real defects: unresolved issue requirements, broken edge cases, "
        "introduced stubs/placeholders, downgraded versions, leaked secrets, or out-of-scope edits.\n"
        'Return strict JSON: {"approved": true|false, "blocking_issues": ["..."], "summary": "..."}\n\n'
        f"Objective:\n{target_summary[:3500]}\n\n"
        f"Programmatic Checks:\n{programmatic_report[:1000]}\n\n"
        f"Git Diff:\n{diff_text[:12000]}"
    )
    try:
        data = call_omniroute(
            base_url,
            api_key,
            model,
            [{"role": "user", "content": prompt}],
            tools=[],
            temperature=0.0,
            response_format={"type": "json_object"},
        )
        raw = ((data.get("choices") or [{}])[0].get("message") or {}).get(
            "content"
        ) or "{}"
        m = re.search(r"\{.*\}", raw, re.DOTALL)
        parsed = json.loads(m.group(0) if m else raw)
        approved = bool(parsed.get("approved", True))
        blocking = parsed.get("blocking_issues") or []
        summary = str(parsed.get("summary") or "Critic review completed.")
        if not approved and blocking:
            return False, "; ".join(str(b) for b in blocking[:5])
        return approved, summary
    except OmniRouteUnavailableError as exc:
        soft_fail("AI Critic Gate skipped (OmniRoute unavailable)", str(exc))
        return True, f"Critic bypassed (OmniRoute unavailable): {exc}"
    except (urllib.error.URLError, json.JSONDecodeError, OSError, TimeoutError) as exc:
        return True, f"Critic bypassed on transport error: {exc}"
