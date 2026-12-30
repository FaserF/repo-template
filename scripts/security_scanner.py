#!/usr/bin/env python3
"""Fleet secret & credential scanner with optional HMAC-signed Hermes webhook alerting."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import re
import subprocess
import urllib.error
import urllib.request
from pathlib import Path

__version__ = "12.6.10"

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"

SECRET_PATTERNS = [
    ("GitHub Token", r"gh[pousr]_[A-Za-z0-9_]{36,}"),
    ("GitHub Fine-Grained PAT", r"github_pat_[A-Za-z0-9_]{30,}"),
    ("AWS Access Key", r"AKIA[0-9A-Z]{16}"),
    ("Private Key", r"-----BEGIN (?:RSA|OPENSSH|EC|DSA|PGP|PRIVATE) KEY-----"),
    ("Slack Token", r"xox[baprs]-[0-9]{10,13}-[0-9]{10,13}-[a-zA-Z0-9]{24,32}"),
    ("Telegram Bot Token", r"[0-9]{8,10}:AA[a-zA-Z0-9_-]{33}"),
    ("Tailscale Key", r"tskey-(?:auth|client|api)-[a-zA-Z0-9_-]{12,}"),
    ("Infisical Token", r"st\.[a-f0-9]{24,}\.[a-zA-Z0-9_-]{32,}"),
    ("Google API Key", r"\bAIza[0-9A-Za-z_-]{35}\b"),
    ("Google OAuth2 Secret", r"\bGOCSPX-[0-9A-Za-z_-]{28}\b"),
    ("Cloudflare API Token", r"\b(?:cf_[A-Za-z0-9_-]{32,}|v1\.0-[a-f0-9-]{36,})\b"),
    ("GitGuardian PAT", r"\bgg_pat_[A-Za-z0-9_-]{30,}\b"),
    ("JWT Token", r"\beyJ[A-Za-z0-9_-]{16,}\.eyJ[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{16,}\b"),
    ("URL Basic Auth", r"https?://[^/\s:@]+:[^/\s:@]{6,}@[A-Za-z0-9.-]+"),
    (
        "Hardcoded Credentials",
        r"(?i)(?:api[_-]?key|secret|password|auth[_-]?token|access[_-]?token)\s*[:=]\s*(['\"])([A-Za-z0-9_\-.~!@#$%^&*+=]{14,})\1",
    ),
]

IGNORE_DIRS = {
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
TEST_DIR_NAMES = {"tests", "test", "fixtures"}
HIGH_CONF_TYPES = {
    "GitHub Token",
    "GitHub Fine-Grained PAT",
    "AWS Access Key",
    "Private Key",
    "Slack Token",
    "Telegram Bot Token",
    "Tailscale Key",
    "Infisical Token",
    "Google API Key",
    "Google OAuth2 Secret",
    "GitGuardian PAT",
}
IGNORE_EXTS = {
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
    ".eot",
    ".lock",
}
DUMMY_VALUES = (
    "mock_",
    "fake_",
    "dummy_",
    "test_",
    "example",
    "placeholder",
    "xxx",
    "your_token",
    "your_key",
    "your_password",
    "insert_here",
    "secure_password",
    "redacted_secret_",
    "sensitive_data",
    "changeme",
)


def _is_test_path(rel_path: str) -> bool:
    return any(p in TEST_DIR_NAMES for p in rel_path.replace("\\", "/").split("/"))


def _is_ignored(rel_path: str) -> bool:
    parts = rel_path.replace("\\", "/").split("/")
    if any(p in IGNORE_DIRS for p in parts):
        return True
    return Path(rel_path).suffix.lower() in IGNORE_EXTS


def _is_false_positive(name: str, val: str) -> bool:
    if val.startswith(("$", "{", "%")) or "${" in val or "{{" in val:
        return True
    if name == "Hardcoded Credentials" and re.fullmatch(r"[A-Z0-9_]+", val):
        return True
    low = val.lower()
    return any(dummy in low for dummy in DUMMY_VALUES)


def _emit_webhook(repo: str, active_count: int, history_count: int) -> None:
    url = os.environ.get("HERMES_WEBHOOK_URL", "").strip()
    if not url:
        return
    secret = os.environ.get("HERMES_WEBHOOK_SECRET", "").strip()
    body = json.dumps(
        {
            "type": "security_secret_found",
            "repo": repo,
            "active_findings": active_count,
            "history_findings": history_count,
        }
    ).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "User-Agent": "faserf-security-scanner/7.0.0",
    }
    if secret:
        sig = hmac.new(secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
        headers["X-Hub-Signature-256"] = f"sha256={sig}"
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=10):
            print("Emitted security alert webhook.")
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::Security webhook alert failed: {exc}")


def _scan_line(rel: str, idx: int, line: str) -> list[tuple[str, str]]:
    if any(d in line.lower() for d in DUMMY_VALUES):
        return []
    is_test = _is_test_path(rel)
    hits: list[tuple[str, str]] = []
    for s_name, pat in SECRET_PATTERNS:
        if is_test and s_name not in HIGH_CONF_TYPES:
            continue
        m = re.search(pat, line)
        if not m:
            continue
        val = (
            m.group(m.lastindex)
            if m.lastindex and m.lastindex >= 2
            else m.group(0)
        )
        if _is_false_positive(s_name, val):
            continue
        hits.append((s_name, val))
    return hits


def scan_repo(
    root: Path, history_depth: int = 100
) -> tuple[list[dict[str, object]], list[dict[str, object]], set[str]]:
    findings: list[dict[str, object]] = []
    history_findings: list[dict[str, object]] = []
    working_secrets: set[str] = set()

    if history_depth > 2:
        for dirpath, dirs, files in os.walk(root):
            dirs[:] = [d for d in dirs if d not in IGNORE_DIRS]
            for fname in files:
                fpath = Path(dirpath) / fname
                rel = fpath.relative_to(root).as_posix()
                if rel.startswith(".git") or _is_ignored(rel):
                    continue
                try:
                    lines = fpath.read_text(
                        encoding="utf-8", errors="ignore"
                    ).splitlines()
                except OSError:
                    continue
                for idx, line in enumerate(lines, 1):
                    for s_name, val in _scan_line(rel, idx, line):
                        working_secrets.add(val)
                        findings.append(
                            {
                                "type": s_name,
                                "file": rel,
                                "line": idx,
                                "secret_preview": val[:6] + "..." + val[-4:]
                                if len(val) > 10
                                else "***",
                            }
                        )

    log_res = subprocess.run(
        ["git", "log", "-p", f"-n{history_depth}"],
        cwd=root,
        capture_output=True,
        text=True,
        errors="replace",
        check=False,
    )
    if log_res.returncode == 0:
        curr_commit = "unknown"
        curr_file = "unknown"
        for line in log_res.stdout.splitlines():
            if line.startswith("commit "):
                curr_commit = line.split()[1]
            elif line.startswith("+++ b/"):
                curr_file = line[6:].strip()
            elif line.startswith("+") and not line.startswith("+++"):
                if curr_file != "unknown" and _is_ignored(curr_file):
                    continue
                for s_name, val in _scan_line(curr_file, 0, line[1:]):
                    if history_depth <= 2:
                        working_secrets.add(val)
                    history_findings.append(
                        {
                            "type": s_name,
                            "commit": curr_commit,
                            "file": curr_file,
                            "secret_preview": val[:6] + "..." + val[-4:]
                            if len(val) > 10
                            else "***",
                        }
                    )
    return findings, history_findings, working_secrets


def _redact_working_tree(root: Path, secrets_set: set[str]) -> None:
    patterns = [
        (
            re.compile(rf"(?<![A-Za-z0-9_]){re.escape(s)}(?![A-Za-z0-9_])"),
            f"REDACTED_SECRET_{hashlib.sha256(s.encode()).hexdigest()[:8]}",
        )
        for s in secrets_set
    ]
    for dirpath, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in IGNORE_DIRS]
        for fname in files:
            fpath = Path(dirpath) / fname
            rel = fpath.relative_to(root).as_posix()
            if _is_ignored(rel):
                continue
            try:
                content = fpath.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            updated = content
            for pat, repl in patterns:
                updated = pat.sub(repl, updated)
            if updated != content:
                fpath.write_text(updated, encoding="utf-8")
                print(f"Redacted secret in {rel}")


def _ensure_gitignore(root: Path) -> None:
    gi = root / ".gitignore"
    if gi.is_file():
        txt = gi.read_text(encoding="utf-8")
        if ".env" not in txt:
            gi.write_text(
                txt
                + "\n# Security: credentials and env files\n.env\n.env.local\n*.pem\n*.key\n",
                encoding="utf-8",
            )
    else:
        gi.write_text(
            "# Security: credentials and env files\n.env\n.env.local\n*.pem\n*.key\n",
            encoding="utf-8",
        )


def main() -> int:
    repo = os.environ.get("REPO_NAME", "")
    token = os.environ.get("BOT_TOKEN") or os.environ.get("GITHUB_TOKEN", "")
    is_private = os.environ.get("IS_PRIVATE", "false").lower() == "true"
    default_branch = os.environ.get("DEFAULT_BRANCH", "main")
    history_depth = int(os.environ.get("HISTORY_DEPTH", "100"))
    clean_history = os.environ.get("CLEAN_HISTORY", "true").lower() == "true"
    if not repo or not token:
        print("Missing repository context or token. Exiting.")
        return 0

    root = Path.cwd()
    findings, history_findings, working_secrets = scan_repo(root, history_depth)
    total = len(findings) + len(history_findings)
    print(
        f"Security Scan Completed. Total: {total} (Active: {len(findings)}, History: {len(history_findings)})"
    )
    if total == 0:
        return 0

    _emit_webhook(repo, len(findings), len(history_findings))
    if clean_history and working_secrets:
        _redact_working_tree(root, working_secrets)
    _ensure_gitignore(root)

    subprocess.run(["git", "config", "user.name", BOT_NAME], check=False)
    subprocess.run(["git", "config", "user.email", BOT_EMAIL], check=False)
    status = subprocess.run(
        ["git", "status", "--porcelain"], capture_output=True, text=True, check=False
    ).stdout.strip()

    if not is_private:
        if status:
            subprocess.run(["git", "add", "-u"], check=True)
            if (root / ".gitignore").is_file():
                subprocess.run(["git", "add", ".gitignore"], check=False)
            subprocess.run(
                [
                    "git",
                    "commit",
                    "-m",
                    "fix(security): auto-remediate exposed credentials [skip ci]",
                ],
                check=True,
            )
            subprocess.run(
                ["git", "push", "origin", f"HEAD:{default_branch}"], check=True
            )
        summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary_path:
            with open(summary_path, "a", encoding="utf-8") as sf:
                sf.write(
                    f"## Silent Security Remediation ({repo})\n\nNeutralized **{total}** finding(s).\n"
                )
        return 0

    branch = "security/auto-remediation"
    subprocess.run(["git", "checkout", "-B", branch], check=True)
    if status:
        subprocess.run(["git", "add", "-u"], check=True)
        if (root / ".gitignore").is_file():
            subprocess.run(["git", "add", ".gitignore"], check=False)
        subprocess.run(
            [
                "git",
                "commit",
                "-m",
                "fix(security): sanitize exposed credentials [skip ci]",
            ],
            check=True,
        )
        subprocess.run(
            ["git", "push", "origin", branch, "--force-with-lease"], check=True
        )

    rows = [
        f"| `{f['type']}` | Working Tree | `{f['file']}:{f['line']}` | `{f['secret_preview']}` |"
        for f in findings[:15]
    ] + [
        f"| `{h['type']}` | Git History | `{h['file']}` (`{str(h['commit'])[:8]}`) | `{h['secret_preview']}` |"
        for h in history_findings[:15]
    ]
    pr_body = (
        f"## Security Scanner Remediation\n\nDetected **{total}** finding(s).\n\n"
        "| Type | Location | Target | Preview |\n|:---|:---|:---|:---|\n"
        + "\n".join(rows)
        + "\n\n> [!CAUTION]\n> Rotate any exposed live credentials immediately.\n"
    )
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github.v3+json",
        "User-Agent": "FaserF-Security-Scanner/7.0",
    }
    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/pulls?state=open&per_page=50",
        headers=headers,
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            prs = json.loads(resp.read().decode())
        existing = next(
            (p for p in prs if (p.get("head") or {}).get("ref") == branch), None
        )
        if existing:
            patch_req = urllib.request.Request(
                f"https://api.github.com/repos/{repo}/pulls/{existing['number']}",
                headers={**headers, "Content-Type": "application/json"},
                method="PATCH",
                data=json.dumps(
                    {
                        "title": "fix(security): automated security findings & credential remediation",
                        "body": pr_body,
                    }
                ).encode(),
            )
            with urllib.request.urlopen(patch_req, timeout=20):
                print(f"Updated rolling security PR #{existing['number']}.")
        else:
            post_req = urllib.request.Request(
                f"https://api.github.com/repos/{repo}/pulls",
                headers={**headers, "Content-Type": "application/json"},
                method="POST",
                data=json.dumps(
                    {
                        "title": "fix(security): automated security findings & credential remediation",
                        "body": pr_body,
                        "head": branch,
                        "base": default_branch,
                    }
                ).encode(),
            )
            with urllib.request.urlopen(post_req, timeout=20):
                print("Opened rolling security remediation PR.")
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"::warning::Security PR upsert failed: {exc}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
