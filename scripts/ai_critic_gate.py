"""Programmatic Pre-Commit Verification & Independent AI Critic Gate."""

from __future__ import annotations

import ast
import json
import os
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
    from .check_file_line_limit import check_paths as check_line_limits
else:
    from ai_context_helpers import (
        OmniRouteUnavailableError,
        call_omniroute,
        soft_fail,
    )
    from check_file_line_limit import check_paths as check_line_limits

__version__ = "12.6.10"

MAX_FILE_LINES = 500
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

    violations, config_errors = check_line_limits(
        repo_root, files, max_lines=MAX_FILE_LINES
    )
    failures.extend(config_errors)
    for v in violations:
        failures.append(f"{v.path}: {v.lines} lines exceeds {v.limit}-line limit")

    for rel in files:
        p = (repo_root / rel).resolve()
        if p.is_file() and p.suffix.lower() == ".py":
            failures.extend(_check_python_ast(p))

    _, diff_out = _run(["git", "diff", "HEAD"], repo_root, timeout=20)
    is_private = os.environ.get("IS_PRIVATE", "false").lower() == "true"
    for line in diff_out.splitlines():
        if not line.startswith("+") or line.startswith("+++"):
            continue
        if any(pat.search(line) for pat in SECRET_PATTERNS):
            failures.append("Detected potential hardcoded secret in added diff line")
            break
        if not is_private and re.search(
            r"(?i)(?:fabiseitz\.de|100\.64\.\d+\.\d+)", line
        ):
            failures.append(
                "Public repo diff introduces personal domain or Tailscale IP"
            )
            break

    py_files = [f for f in files if f.endswith(".py") and (repo_root / f).is_file()]
    if py_files and shutil.which("ruff"):
        rc, out = _run(["ruff", "check", *py_files], repo_root, timeout=60)
        if rc != 0:
            failures.append(f"ruff check failed:\n{out}")
        else:
            notes.append("ruff: passed")

    if (repo_root / "tests").is_dir() and shutil.which("pytest"):
        if os.environ.get("AI_VERIFY_SKIP_PYTEST", "false").lower() == "true":
            notes.append("pytest: skipped (verified by pre-release-ci)")
        else:
            rc, out = _run(["pytest", "-q", "--tb=short"], repo_root, timeout=180)
            if rc != 0:
                failures.append(f"pytest failed:\n{out}")
            else:
                notes.append("pytest: passed")

    if (repo_root / "go.mod").is_file() and shutil.which("go"):
        rc, out = _run(["go", "vet", "./..."], repo_root, timeout=120)
        if rc != 0:
            failures.append(f"go vet failed:\n{out}")
        else:
            rc_t, out_t = _run(
                ["go", "test", "-short", "./..."], repo_root, timeout=180
            )
            if rc_t != 0:
                failures.append(f"go test failed:\n{out_t}")
            else:
                notes.append("go: passed")

    if any(repo_root.glob("*.sln")) and shutil.which("dotnet"):
        restore_cmd = ["dotnet", "restore"]
        gh_tok = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
        if (repo_root / "nuget.config").is_file() and gh_tok:
            ci_cfg = Path("/tmp/nuget.ci.config")
            ci_cfg.write_text(
                (repo_root / "nuget.config").read_text(encoding="utf-8"),
                encoding="utf-8",
            )
            _run(
                [
                    "dotnet",
                    "nuget",
                    "update",
                    "source",
                    "github-faserf",
                    "--username",
                    "x-access-token",
                    "--password",
                    gh_tok,
                    "--store-password-in-clear-text",
                    "--configfile",
                    str(ci_cfg),
                ],
                repo_root,
                timeout=30,
            )
            restore_cmd.extend(["--configfile", str(ci_cfg)])
        rc_r, out_r = _run(restore_cmd, repo_root, timeout=180)
        rc, out = (
            _run(
                ["dotnet", "build", "-c", "Release", "--no-restore"],
                repo_root,
                timeout=180,
            )
            if rc_r == 0
            else (rc_r, out_r)
        )
        if rc != 0:
            failures.append(f"dotnet build failed:\n{out}")
        else:
            rc_t, out_t = _run(
                ["dotnet", "test", "-c", "Release", "--no-build"],
                repo_root,
                timeout=180,
            )
            if rc_t != 0:
                failures.append(f"dotnet test failed:\n{out_t}")
            else:
                notes.append("dotnet: passed")

    pubspec = repo_root / "pubspec.yaml"
    if (
        pubspec.is_file()
        and "flutter:" in pubspec.read_text(encoding="utf-8", errors="ignore")
        and shutil.which("flutter")
    ):
        rc, out = _run(
            ["flutter", "analyze", "--fatal-infos", "."], repo_root, timeout=180
        )
        if rc != 0:
            failures.append(f"flutter analyze failed:\n{out}")
        elif (repo_root / "test").is_dir():
            rc_t, out_t = _run(["flutter", "test"], repo_root, timeout=180)
            if rc_t != 0:
                failures.append(f"flutter test failed:\n{out_t}")
            else:
                notes.append("flutter: passed")

    php_files = [f for f in files if f.endswith(".php") and (repo_root / f).is_file()]
    if php_files and shutil.which("php"):
        for pf in php_files[:30]:
            rc, out = _run(["php", "-l", pf], repo_root, timeout=30)
            if rc != 0:
                failures.append(f"php -l failed on {pf}:\n{out}")
                break
        else:
            notes.append("php: passed")

    sh_files = [f for f in files if f.endswith(".sh") and (repo_root / f).is_file()]
    if sh_files and shutil.which("shellcheck"):
        rc, out = _run(
            ["shellcheck", "--severity=warning", *sh_files[:20]], repo_root, timeout=60
        )
        if rc != 0:
            failures.append(f"shellcheck failed:\n{out}")
        else:
            notes.append("shellcheck: passed")

    if shutil.which("npm"):
        for rel_dir in (".", "frontend", "web", "admin", "panel"):
            pkg_path = repo_root / rel_dir / "package.json"
            if not pkg_path.is_file():
                continue
            pkg_dir = pkg_path.parent
            if not (pkg_dir / "node_modules").is_dir():
                continue
            pkg = json.loads(pkg_path.read_text(encoding="utf-8"))
            scripts = pkg.get("scripts") or {}
            if "test" in scripts and "no test specified" not in str(scripts["test"]):
                rc, out = _run(["npm", "test", "--silent"], pkg_dir, timeout=180)
                if rc != 0:
                    failures.append(f"npm test failed ({rel_dir}):\n{out}")
                else:
                    notes.append(f"npm test ({rel_dir}): passed")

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
