#!/usr/bin/env python3
"""Strict blocking security scanner for FaserF repositories (opt-in CI gate).

Checks:
  1. Bandit (-ll -f json) for medium/high Python security findings.
  2. pip-audit (-f json) for known CVEs when Python dependency manifests exist.
  3. Tracked-file secret/token leak patterns.
  4. AST hardening checks (shell=True, eval/exec, yaml.load without SafeLoader,
     world-readable secret writes, unredacted secret logging).
"""

from __future__ import annotations

import argparse
import ast
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

SECRET_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bgh[pousr]_[A-Za-z0-9_]{36,}\b"), "GitHub token"),
    (re.compile(r"\bgithub_pat_[A-Za-z0-9_]{30,}\b"), "GitHub fine-grained PAT"),
    (re.compile(r"\bAKIA[0-9A-Z]{16}\b"), "AWS access key"),
    (re.compile(r"-----BEGIN (?:RSA|OPENSSH|EC|DSA|PGP|PRIVATE) KEY-----"), "Private key"),
    (re.compile(r"\bxox[baprs]-[0-9]{10,13}-[0-9]{10,13}-[a-zA-Z0-9]{24,32}\b"), "Slack token"),
    (re.compile(r"\b[0-9]{8,10}:AA[a-zA-Z0-9_-]{33}\b"), "Telegram bot token"),
    (re.compile(r"\btskey-(?:auth|client|api)-[a-zA-Z0-9_-]{12,}\b"), "Tailscale key"),
    (re.compile(r"\bst\.[a-f0-9]{24,}\.[a-zA-Z0-9_-]{32,}\b"), "Infisical token"),
    (re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b"), "Google API key"),
    (re.compile(r"\bGOCSPX-[0-9A-Za-z_-]{28}\b"), "Google OAuth2 secret"),
    (re.compile(r"\bgg_pat_[A-Za-z0-9_-]{30,}\b"), "GitGuardian PAT"),
)

IGNORE_DIRS = frozenset(
    {
        ".git",
        "node_modules",
        "vendor",
        ".venv",
        "venv",
        "__pycache__",
        ".tox",
        ".pytest_cache",
        "dist",
        "build",
    }
)
TEST_DIRS = frozenset({"tests", "test", "fixtures", "androidTest"})
TEST_PATH_SUBSTRS = ("/src/test/", "/src/androidTest/")
IGNORE_EXTS = frozenset(
    {
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".ico",
        ".svg",
        ".zip",
        ".tar",
        ".gz",
        ".7z",
        ".pdf",
        ".woff",
        ".woff2",
        ".ttf",
        ".pyc",
    }
)
SECRET_NAME_HINTS = ("secret", "token", "password", "passwd", "api_key", "apikey", "client_secret")


def _is_ignored(rel: Path, *, skip_tests: bool = False) -> bool:
    parts = rel.parts
    if any(p in IGNORE_DIRS for p in parts):
        return True
    if skip_tests:
        posix = f"/{rel.as_posix()}"
        if any(p in TEST_DIRS for p in parts) or any(s in posix for s in TEST_PATH_SUBSTRS):
            return True
    return rel.suffix.lower() in IGNORE_EXTS


def _tracked_files(repo_root: Path) -> list[Path]:
    if (repo_root / ".git").exists():
        res = subprocess.run(
            ["git", "ls-files"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            timeout=30,
            check=False,
        )
        if res.returncode == 0:
            return [repo_root / line for line in res.stdout.splitlines() if line.strip()]
    return [p for p in repo_root.rglob("*") if p.is_file()]


def check_bandit(repo_root: Path) -> list[dict[str, Any]]:
    """Run bandit -ll -f json on non-test Python files."""
    if not shutil.which("bandit"):
        return [{"check": "bandit", "severity": "error", "message": "bandit is not installed"}]
    cmd = [
        "bandit",
        "-q",
        "-ll",
        "--skip",
        "B104,B108,B310,B314,B405,B608",
        "-f",
        "json",
        "-r",
        str(repo_root),
        "-x",
        "tests,test,node_modules,.venv,venv,dist,build",
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, timeout=180, check=False)
    raw = res.stdout.strip()
    if not raw:
        return []
    start = raw.find("{")
    if start == -1:
        snippet = raw[:200]
        return [{"check": "bandit", "severity": "error", "message": f"Non-JSON bandit output: {snippet}"}]
    try:
        payload = json.loads(raw[start:])
    except json.JSONDecodeError as err:
        return [{"check": "bandit", "severity": "error", "message": f"Invalid JSON output: {err}"}]
    return [
        {
            "check": "bandit",
            "severity": str(item.get("issue_severity", "HIGH")).lower(),
            "test_id": item.get("test_id", ""),
            "file": item.get("filename", ""),
            "line": item.get("line_number", 0),
            "message": item.get("issue_text", ""),
        }
        for item in payload.get("results", [])
    ]


def check_pip_audit(repo_root: Path) -> list[dict[str, Any]]:
    """Run pip-audit -f json recursively across non-ignored requirements*.txt files."""
    req_files = sorted(
        p
        for p in repo_root.rglob("requirements*.txt")
        if p.is_file() and not _is_ignored(p.relative_to(repo_root))
    )
    if not req_files:
        return []
    pip_audit_bin = shutil.which("pip-audit")
    if not pip_audit_bin:
        return [{"check": "pip-audit", "severity": "error", "message": "pip-audit is not installed"}]
    findings: list[dict[str, Any]] = []
    for req in req_files:
        rel_req = req.relative_to(repo_root).as_posix()
        try:
            res = subprocess.run(
                [pip_audit_bin, "-r", str(req), "-f", "json", "--no-deps", "--disable-pip"],
                capture_output=True, text=True, timeout=120, check=False,
            )
        except subprocess.TimeoutExpired:
            findings.append({"check": "pip-audit", "severity": "warn", "file": rel_req, "message": "pip-audit timed out"})
            continue
        if not res.stdout.strip():
            continue
        try:
            payload = json.loads(res.stdout)
        except json.JSONDecodeError as err:
            findings.append({"check": "pip-audit", "severity": "error", "file": rel_req, "message": f"Invalid JSON: {err}"})
            continue
        for dep in payload.get("dependencies", []):
            for vuln in dep.get("vulns", []):
                findings.append({
                    "check": "pip-audit", "severity": "high", "file": rel_req,
                    "module": dep.get("name", ""), "version": dep.get("version", ""),
                    "id": vuln.get("id", ""), "message": vuln.get("description", "")[:200],
                })
    return findings


def check_npm_audit(repo_root: Path) -> list[dict[str, Any]]:
    """Run npm audit --json --audit-level=high recursively across package-lock.json files."""
    locks = sorted(
        p for p in repo_root.rglob("package-lock.json") if p.is_file() and not _is_ignored(p.relative_to(repo_root))
    )
    if not locks:
        return []
    npm_bin = shutil.which("npm")
    if not npm_bin:
        return [{"check": "npm-audit", "severity": "warn", "message": "npm is not installed; skipping npm audit"}]
    findings: list[dict[str, Any]] = []
    for lock in locks:
        rel_lock = lock.relative_to(repo_root).as_posix()
        try:
            res = subprocess.run(
                [npm_bin, "audit", "--omit=dev", "--json", "--audit-level=high"],
                cwd=lock.parent, capture_output=True, text=True, timeout=120, check=False,
            )
        except subprocess.TimeoutExpired:
            findings.append({"check": "npm-audit", "severity": "warn", "file": rel_lock, "message": "npm audit timed out"})
            continue
        if not res.stdout.strip():
            continue
        try:
            payload = json.loads(res.stdout)
        except json.JSONDecodeError as err:
            findings.append({"check": "npm-audit", "severity": "warn", "file": rel_lock, "message": f"Invalid JSON: {err}"})
            continue
        for pkg, info in (payload.get("vulnerabilities") or {}).items():
            sev = str((info or {}).get("severity") or "").lower()
            if sev in ("high", "critical"):
                findings.append({
                    "check": "npm-audit", "severity": sev, "file": rel_lock,
                    "module": pkg, "message": f"{sev} vulnerability in {pkg}",
                })
    return findings


def check_secret_leaks(repo_root: Path) -> list[dict[str, Any]]:
    """Scan tracked files for known secret/token patterns."""
    findings: list[dict[str, Any]] = []
    for path in _tracked_files(repo_root):
        try:
            rel = path.relative_to(repo_root)
        except ValueError:
            continue
        if _is_ignored(rel, skip_tests=True) or not path.is_file():
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        for lineno, line in enumerate(text.splitlines(), start=1):
            if "strict-security: ignore" in line:
                continue
            for regex, label in SECRET_PATTERNS:
                if regex.search(line):
                    findings.append(
                        {
                            "check": "secret-leak",
                            "severity": "high",
                            "file": rel.as_posix(),
                            "line": lineno,
                            "message": f"Possible {label} detected",
                        }
                    )
    return findings


class _HardeningVisitor(ast.NodeVisitor):
    """AST visitor catching common Python security footguns."""

    def __init__(self, rel: str) -> None:
        self.rel = rel
        self.findings: list[dict[str, Any]] = []

    def _add(self, node: ast.AST, msg: str, severity: str = "high") -> None:
        self.findings.append(
            {
                "check": "ast-hardening",
                "severity": severity,
                "file": self.rel,
                "line": getattr(node, "lineno", 0),
                "message": msg,
            }
        )

    def visit_Call(self, node: ast.Call) -> None:
        name = ""
        if isinstance(node.func, ast.Name):
            name = node.func.id
        elif isinstance(node.func, ast.Attribute):
            name = node.func.attr

        is_builtin_eval = (
            isinstance(node.func, ast.Name) and node.func.id in ("eval", "exec")
        ) or (
            isinstance(node.func, ast.Attribute)
            and isinstance(node.func.value, ast.Name)
            and node.func.value.id == "builtins"
            and node.func.attr in ("eval", "exec")
        )
        if is_builtin_eval:
            self._add(node, f"Disallowed dynamic call: {name}()")
        if name == "load" and isinstance(node.func, ast.Attribute):
            if isinstance(node.func.value, ast.Name) and node.func.value.id == "yaml":
                if not any(kw.arg == "Loader" for kw in node.keywords):
                    self._add(node, "yaml.load() without explicit SafeLoader")
        if name in ("run", "Popen", "call", "check_output", "check_call"):
            for kw in node.keywords:
                if kw.arg == "shell" and isinstance(kw.value, ast.Constant) and kw.value.value is True:
                    self._add(node, f"subprocess.{name} called with shell=True")
        if name == "chmod" and len(node.args) >= 2 and isinstance(node.args[1], ast.Constant):
            mode = node.args[1].value
            if isinstance(mode, int) and (mode & 0o077):
                path_src = ast.unparse(node.args[0]).lower()
                if any(h in path_src for h in ("secret", "key", "pem", "token", "env")):
                    self._add(node, f"Secret file chmod uses permissive mode {oct(mode)}", severity="medium")
        if name in ("debug", "info", "warning", "error", "critical") and node.args:
            rendered = " ".join(ast.unparse(a).lower() for a in node.args)
            if any(f"{{{h}" in rendered for h in SECRET_NAME_HINTS):
                self._add(node, f"Potential unredacted secret in logger.{name}()", severity="medium")
        self.generic_visit(node)


def check_ast_hardening(repo_root: Path) -> list[dict[str, Any]]:
    """Run AST security checks over non-test Python files."""
    findings: list[dict[str, Any]] = []
    for path in _tracked_files(repo_root):
        try:
            rel = path.relative_to(repo_root)
        except ValueError:
            continue
        if path.suffix != ".py" or _is_ignored(rel, skip_tests=True) or not path.is_file():
            continue
        try:
            tree = ast.parse(path.read_text(encoding="utf-8"), filename=rel.as_posix())
        except (OSError, SyntaxError):
            continue
        visitor = _HardeningVisitor(rel.as_posix())
        visitor.visit(tree)
        findings.extend(visitor.findings)
    return findings


def check_go_and_dotnet(repo_root: Path) -> list[dict[str, Any]]:
    """Run lightweight Go/dotnet checks only when matching manifests exist."""
    findings: list[dict[str, Any]] = []
    if (repo_root / "go.mod").is_file() and shutil.which("go"):
        res = subprocess.run(["go", "vet", "./..."], cwd=repo_root, capture_output=True, text=True, timeout=120, check=False)
        if res.returncode != 0:
            findings.append({"check": "go-vet", "severity": "medium", "file": "go.mod", "message": (res.stderr or res.stdout).strip()[:200]})
    csprojs = [p for p in repo_root.rglob("*.csproj") if not _is_ignored(p.relative_to(repo_root))]
    if csprojs and shutil.which("dotnet"):
        res = subprocess.run(["dotnet", "list", "package", "--vulnerable", "--include-transitive"], cwd=repo_root, capture_output=True, text=True, timeout=120, check=False)
        if res.returncode == 0 and any(lvl in res.stdout for lvl in ("High", "Critical")):
            findings.append({"check": "dotnet-vuln", "severity": "high", "file": csprojs[0].relative_to(repo_root).as_posix(), "message": "High/Critical vulnerable NuGet package detected"})
    return findings


def main(argv: list[str] | None = None) -> int:
    """CLI entry point returning non-zero when strict findings are present."""
    parser = argparse.ArgumentParser(description="Strict blocking security scanner")
    parser.add_argument("path", nargs="?", default=".", help="Repository path to scan")
    parser.add_argument("--skip-bandit", action="store_true")
    parser.add_argument("--skip-pip-audit", action="store_true")
    parser.add_argument("--skip-npm-audit", action="store_true")
    parser.add_argument("--json", action="store_true", dest="as_json")
    args = parser.parse_args(argv)

    repo_root = Path(args.path).resolve()
    has_py = any(p.suffix == ".py" and not _is_ignored(p.relative_to(repo_root)) for p in _tracked_files(repo_root))
    findings: list[dict[str, Any]] = []
    if has_py and not args.skip_bandit:
        findings.extend(check_bandit(repo_root))
    if has_py and not args.skip_pip_audit:
        findings.extend(check_pip_audit(repo_root))
    if not args.skip_npm_audit:
        findings.extend(check_npm_audit(repo_root))
    findings.extend(check_go_and_dotnet(repo_root))
    findings.extend(check_secret_leaks(repo_root))
    findings.extend(check_ast_hardening(repo_root))

    if args.as_json:
        print(json.dumps({"ok": not findings, "findings": findings}, indent=2))
    else:
        for item in findings:
            loc = f"{item.get('file', '')}:{item.get('line', '')}".strip(":")
            print(f"[{item.get('check')}:{item.get('severity')}] {loc} {item.get('message')}")
        print(f"strict_security_scanner: {len(findings)} finding(s)")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
