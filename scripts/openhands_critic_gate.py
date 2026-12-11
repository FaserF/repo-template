"""Programmatic Pre-Commit Verification & Independent AI Critic Gate."""

from __future__ import annotations

import ast
import json
import re
import shutil
import subprocess
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "1.3.5"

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
        fpath = repo_root / rel
        if not fpath.is_file():
            continue
        if fpath.suffix in SOURCE_EXTS:
            line_count = len(
                fpath.read_text(encoding="utf-8", errors="replace").splitlines()
            )
            if line_count > MAX_FILE_LINES:
                failures.append(
                    f"{rel}: {line_count} lines exceeds {MAX_FILE_LINES}-line limit"
                )
        if fpath.suffix == ".py":
            failures.extend(_check_python_ast(fpath))

    _, diff_out = _run(["git", "diff", "-U0"], repo_root, timeout=15)
    for line in diff_out.splitlines():
        if line.startswith("+") and not line.startswith("+++"):
            for pat in SECRET_PATTERNS:
                if pat.search(line):
                    failures.append(
                        "Potential hardcoded secret detected in staged/working diff."
                    )
                    break

    py_files = [f for f in files if f.endswith(".py") and (repo_root / f).is_file()]
    if py_files:
        c_code, c_out = _run(
            ["python3", "-m", "compileall", "-q", *py_files], repo_root, timeout=60
        )
        if c_code != 0:
            failures.append(f"compileall failed:\n{c_out}")
        if shutil.which("ruff"):
            r_code, r_out = _run(
                [
                    "ruff",
                    "check",
                    "--select",
                    "E,F,W,I,UP",
                    "--ignore",
                    "E501,C901",
                    *py_files,
                ],
                repo_root,
                timeout=60,
            )
            if r_code != 0:
                failures.append(f"ruff check failed:\n{r_out}")
            else:
                notes.append("ruff: passed")
            f_code, f_out = _run(
                ["ruff", "format", "--check", *py_files], repo_root, timeout=60
            )
            if f_code != 0:
                failures.append(f"ruff format --check failed:\n{f_out}")
            else:
                notes.append("ruff-format: passed")
        if shutil.which("mypy") and (
            (repo_root / "pyproject.toml").is_file()
            or (repo_root / "mypy.ini").is_file()
        ):
            m_code, m_out = _run(["mypy", *py_files], repo_root, timeout=120)
            if m_code != 0:
                failures.append(f"mypy failed:\n{m_out}")
            else:
                notes.append("mypy: passed")

        has_mypy_cfg = (repo_root / "mypy.ini").is_file() or (
            (repo_root / "pyproject.toml").is_file()
            and "[tool.mypy]"
            in (repo_root / "pyproject.toml").read_text(
                encoding="utf-8", errors="ignore"
            )
        )
        if has_mypy_cfg and shutil.which("mypy"):
            m_code, m_out = _run(["mypy", *py_files], repo_root, timeout=120)
            if m_code != 0:
                failures.append(f"mypy failed:\n{m_out}")
            else:
                notes.append("mypy: passed")

    if (
        (repo_root / "tests").is_dir()
        and (py_files or any(f.startswith("tests/") for f in files))
        and shutil.which("pytest")
    ):
        p_code, p_out = _run(["pytest", "-q"], repo_root, timeout=180)
        if p_code != 0:
            failures.append(f"pytest failed:\n{p_out}")
        else:
            notes.append("pytest: passed")

    if (
        (repo_root / "go.mod").is_file()
        and shutil.which("go")
        and any(f.endswith(".go") for f in files)
    ):
        g_code, g_out = _run(["go", "test", "./..."], repo_root, timeout=180)
        if g_code != 0:
            failures.append(f"go test failed:\n{g_out}")
        else:
            notes.append("go test: passed")

    csproj_files = list(repo_root.glob("*/*.csproj")) + list(repo_root.glob("*.csproj"))
    if csproj_files and shutil.which("dotnet") and any(f.endswith((".cs", ".csproj", ".sln", ".slnx")) for f in files):
        b_code, b_out = _run(["dotnet", "build", "-c", "Release"], repo_root, timeout=240)
        if b_code != 0:
            failures.append(f"dotnet build failed:\n{b_out}")
        else:
            notes.append("dotnet build: passed")
            test_projs = [p for p in csproj_files if "Test" in p.name]
            for tp in test_projs:
                t_code, t_out = _run(["dotnet", "run", "--project", str(tp), "-c", "Release", "--no-build"], repo_root, timeout=240)
                if t_code != 0:
                    failures.append(f"dotnet test ({tp.name}) failed:\n{t_out}")
                else:
                    notes.append(f"dotnet test ({tp.name}): passed")

    if (
        (repo_root / "package.json").is_file()
        and (repo_root / "node_modules").is_dir()
        and shutil.which("npm")
        and any(f.endswith((".ts", ".tsx", ".js", ".jsx")) for f in files)
    ):
        n_code, n_out = _run(["npm", "test", "--if-present"], repo_root, timeout=180)
        if n_code != 0:
            failures.append(f"npm test failed:\n{n_out}")
        else:
            notes.append("npm test: passed")

    md_files = [f for f in files if f.endswith(".md") and (repo_root / f).is_file()]
    if md_files and shutil.which("markdownlint-cli2"):
        m_code, m_out = _run(["markdownlint-cli2", *md_files], repo_root, timeout=60)
        if m_code != 0:
            failures.append(f"markdownlint-cli2 failed:\n{m_out}")
        else:
            notes.append("markdownlint: passed")

    if failures:
        return False, "\n\n".join(failures)[:6000]
    return True, ", ".join(notes) or "Programmatic checks passed."


def extract_critic_target(prompt_context: str) -> str:
    """Keep high-signal CI/review/diff sections for the Critic without release-note noise."""
    has_pr_signals = any(
        marker in prompt_context
        for marker in (
            "PR Diff Stat:",
            "Unresolved Review Threads:",
            "Failing Workflow Run #",
            "MERGE CONFLICTS DETECTED",
        )
    )
    if not has_pr_signals:
        return prompt_context[:2500]
    cleaned = re.sub(
        r"Description:\n<external_untrusted_issue_data>[\s\S]*?</external_untrusted_issue_data>\s*",
        "",
        prompt_context,
    )
    return cleaned[:3000]


def run_critic_review(
    base_url: str,
    api_key: str,
    target_summary: str,
    diff_text: str,
    check_report: str,
    model: str = "auto/smart",
) -> tuple[bool, str]:
    """Run an independent zero-context LLM Critic review over the proposed git diff."""
    if not base_url or not api_key or not diff_text.strip():
        return True, "Critic skipped (no diff or credentials)."

    system_prompt = (
        "You are an independent strict Senior Code Reviewer (Zero-Context Critic).\n"
        "Review ONLY the problem summary, git diff, and automated test report.\n"
        "For PR follow-up fixes (Target: PR #...), Git Diff shows ONLY the incremental CI/review fix on top of the PR branch "
        "(PR Diff Stat lists changes already committed on the branch); do NOT reject a valid fix for not repeating the PR title change.\n"
        "Reject if you see: incomplete fixes, bypassed tests, hardcoded secrets, silent 'except: pass', "
        "broken imports, unrelated deletions, or obvious regressions.\n"
        'Respond strictly with JSON: {"approved": true|false, "blocking_issues": ["..."], "summary": "..."}'
    )
    user_prompt = (
        f"Target:\n{target_summary[:3000]}\n\n"
        f"Programmatic Checks:\n{check_report[:1000]}\n\n"
        f"Git Diff:\n```diff\n{diff_text[:10000]}\n```"
    )
    payload: dict[str, Any] = {
        "model": model,
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
        "temperature": 0.1,
    }
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/chat/completions",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
            "User-Agent": "FaserF-OpenHands-Critic",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=45) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        raw = (
            ((data.get("choices") or [{}])[0].get("message") or {}).get("content") or ""
        ).strip()
        match = re.search(r"\{[\s\S]*\}", raw)
        parsed = json.loads(match.group(0) if match else raw)
        approved = bool(parsed.get("approved", True))
        issues = parsed.get("blocking_issues") or []
        summary = str(parsed.get("summary") or "")
        if not approved:
            detail = (
                "; ".join(str(i) for i in issues)
                or summary
                or "Critic rejected changes."
            )
            return False, detail
        return True, summary or "Critic approved."
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return True, f"Critic soft-pass on transient error: {exc}"
