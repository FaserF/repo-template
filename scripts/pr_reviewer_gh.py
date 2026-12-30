"""GitHub API, diff classification, secret scanning, and comment helpers for pr_reviewer.py."""

from __future__ import annotations

import json
import py_compile
import re
import shutil
import subprocess
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

MARKER = "<!-- hermes-ai-reviewer-status -->"
SECRET_RULES = (
    ("GitHub Token", r"gh[pousr]_[A-Za-z0-9_]{36,}"),
    ("AWS Access Key", r"AKIA[0-9A-Z]{16}"),
    ("Private Key", r"-----BEGIN (?:RSA|OPENSSH|EC|DSA|PGP|PRIVATE) KEY-----"),
    ("Slack Token", r"xox[baprs]-[0-9]{10,13}-[0-9]{10,13}-[a-zA-Z0-9]{24,32}"),
    ("Telegram Bot Token", r"[0-9]{8,10}:[a-zA-Z0-9_-]{35}"),
    ("Tailscale Key", r"tskey-(?:auth|client)-[a-zA-Z0-9]+"),
    ("Infisical Token", r"st\.[a-f0-9]{24,}\.[a-zA-Z0-9]{32,}"),
    (
        "Hardcoded Credential",
        r"(?i)(?:api[_-]?key|secret|password|auth[_-]?token|access[_-]?token)\s*[:=]\s*['\"][A-Za-z0-9_\-.~!@#$%^&*+=]{14,}['\"]",
    ),
)


def gh_json(
    url: str,
    headers: dict[str, str],
    data: dict[str, Any] | None = None,
    method: str = "GET",
) -> Any:
    """Perform a JSON request against the GitHub REST API."""
    req = urllib.request.Request(
        url,
        headers=headers,
        data=json.dumps(data).encode("utf-8") if data is not None else None,
        method=method,
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def is_dependency_pr(pr_data: dict[str, Any], files: list[str]) -> bool:
    """Return True when the PR only updates dependency manifests/lockfiles."""
    author = ((pr_data.get("user") or {}).get("login") or "").lower()
    head_ref = ((pr_data.get("head") or {}).get("ref") or "").lower()
    title = (pr_data.get("title") or "").lower()
    if author in ("renovate[bot]", "dependabot[bot]") or head_ref.startswith(
        ("renovate/", "dependabot/")
    ):
        return True
    if (
        title.startswith(("chore(deps)", "build(deps)"))
        or "configure renovate" in title
    ):
        return True
    dep_only = {
        "package.json",
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "uv.lock",
        "poetry.lock",
        "cargo.lock",
        "go.mod",
        "go.sum",
        "requirements.txt",
        "requirements_test.txt",
        ".github/renovate.json",
        "renovate.json",
    }
    return bool(files) and all(Path(f).name in dep_only or f in dep_only for f in files)


def classify_pr(
    files: list[str], diff_lines: int, default_model: str
) -> tuple[str, int, str]:
    """Select review profile, diff cap, and OmniRoute model tier."""
    doc_exts = {".md", ".txt", ".rst", ".png", ".jpg", ".svg", ".ico"}
    doc_names = {"LICENSE", ".gitignore", "strings.json", "icons.json", "hacs.json"}
    if files and all(
        Path(f).suffix.lower() in doc_exts
        or Path(f).name in doc_names
        or "/translations/" in f
        or "/brand/" in f
        for f in files
    ):
        return "fast-docs", 12000, "auto/coding"
    if diff_lines <= 160 and len(files) <= 4:
        return "fast-small", 16000, default_model
    return "deep-code", 40000, default_model


def scan_diff_secrets(diff_text: str) -> list[dict[str, Any]]:
    """Run deterministic secret scanning over added diff lines."""
    findings: list[dict[str, Any]] = []
    curr_file: str | None = None
    curr_line = 0
    for d_line in diff_text.splitlines():
        if d_line.startswith("+++ b/"):
            curr_file = d_line[6:].strip()
        elif d_line.startswith("@@"):
            m = re.search(r"\+(\d+)", d_line)
            if m:
                curr_line = int(m.group(1)) - 1
        elif d_line.startswith("+") and not d_line.startswith("+++"):
            curr_line += 1
            added = d_line[1:]
            if any(
                d in added.lower()
                for d in (
                    "mock_",
                    "fake_",
                    "dummy_",
                    "test_",
                    "example",
                    "placeholder",
                    "xxx",
                )
            ):
                continue
            for s_name, s_pat in SECRET_RULES:
                m_sec = re.search(s_pat, added)
                if not m_sec:
                    continue
                val_part = (
                    m_sec.group(0)
                    .split("=", 1)[-1]
                    .split(":", 1)[-1]
                    .strip()
                    .strip("'\"")
                )
                if (
                    val_part.startswith(("$", "{", "%"))
                    or "${" in val_part
                    or "{{" in val_part
                ):
                    continue
                findings.append(
                    {
                        "path": curr_file or "unknown",
                        "line": curr_line,
                        "severity": "Critical",
                        "title": f"Security Alert: Leaked {s_name}",
                        "body": f"> [!CAUTION]\n> Hardcoded `{s_name}` found in added lines. Rotate immediately and store in `.env` / Infisical.",
                        "safe_autofix": False,
                        "suggested_diff": "",
                        "agent_prompt": f"Remove hardcoded {s_name} from {curr_file} and load from environment variables.",
                    }
                )
        elif not d_line.startswith("-"):
            curr_line += 1
    return findings


def valid_diff_lines(diff_text: str) -> dict[str, set[int]]:
    """Return mapping of file paths to valid RIGHT-side line numbers in the diff."""
    valid: dict[str, set[int]] = {}
    df_file: str | None = None
    df_line = 0
    for dl in diff_text.splitlines():
        if dl.startswith("+++ b/"):
            df_file = dl[6:].strip()
            valid.setdefault(df_file, set())
        elif dl.startswith("@@"):
            hm = re.search(r"\+(\d+)", dl)
            if hm:
                df_line = int(hm.group(1)) - 1
        elif (dl.startswith("+") and not dl.startswith("+++")) or not dl.startswith(
            "-"
        ):
            df_line += 1
            if df_file:
                valid[df_file].add(df_line)
    return valid


def update_status_comment(
    repo: str,
    pr_num: int,
    headers: dict[str, str],
    body: str,
    status_cid: int | None = None,
) -> int | None:
    """Create or patch the sticky Hermes reviewer status comment."""
    try:
        if status_cid is None:
            for sc in gh_json(
                f"https://api.github.com/repos/{repo}/issues/{pr_num}/comments",
                headers,
            ):
                if MARKER in (sc.get("body") or ""):
                    status_cid = sc.get("id")
                    break
        if status_cid:
            gh_json(
                f"https://api.github.com/repos/{repo}/issues/comments/{status_cid}",
                headers,
                {"body": body},
                method="PATCH",
            )
            return status_cid
        return gh_json(
            f"https://api.github.com/repos/{repo}/issues/{pr_num}/comments",
            headers,
            {"body": body},
            method="POST",
        ).get("id")
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"Status note: {exc}")
        return status_cid


def build_review_body(
    *,
    commit_sha: str,
    review_mode: str,
    routed_model: str,
    is_self_dev: bool,
    secret_findings: list[dict[str, Any]],
    autocommitted_notes: list[str],
    is_diff_truncated: bool,
    max_diff_len: int,
    findings: list[dict[str, Any]],
    short_summary: str,
    event: str,
) -> str:
    """Render top-level Markdown summary body for a GitHub PR review."""
    body_lines = [
        f"<!-- hermes-ai-review:v4 {json.dumps({'commit': commit_sha[:8], 'mode': review_mode, 'autofixes': len(autocommitted_notes)})} -->",
        "> [!NOTE]",
        "> 🤖 **Automated Code Review by Hermes Fleet AI**  ",
        f"> **Engine:** OmniRoute (`{routed_model}` · `{review_mode}`)"
        + ("" if is_self_dev else " · *Maintainers make the final merge decision.*"),
        "",
    ]
    if secret_findings:
        body_lines.append(
            f"> [!CAUTION]\n> 🚨 **SECURITY ALERT:** {len(secret_findings)} exposed credential(s) detected!\n"
        )
    if autocommitted_notes:
        body_lines.append("### 🛠️ Auto-Committed Safe Fixes")
        body_lines.extend(f"- {note}" for note in autocommitted_notes)
        body_lines.append("")
    if is_diff_truncated:
        body_lines.append(
            f"> ⚠️ **Large Diff Truncated:** Changes exceeded {max_diff_len} bytes.\n"
        )
    body_lines.append("## Findings")
    if findings:
        body_lines.extend(
            f"- **`{f.get('path')}:{f.get('line')}`**: **{f.get('title')}** ({f.get('severity', 'Minor')})"
            for f in findings
        )
        body_lines.append("")
    else:
        body_lines.append("✅ **No remaining defects detected.**\n")
    if short_summary:
        body_lines.append(f"**Summary:** {short_summary}\n")
    body_lines.extend(
        [
            "### ⚡ Quick Actions",
            "- [ ] 🔄 Re-run review (`@faserf-hermes-agent review`) · 📚 Update docs (`@faserf-hermes-agent doc`) · ⚡ Auto-fix (`@faserf-hermes-agent resolve`)",
            f"---\n**Decision:** `{event}` | **Reviewer:** faserf-hermes-agent[bot]",
        ]
    )
    return "\n".join(body_lines)


def build_inline_comments(
    diff_text: str, findings: list[dict[str, Any]]
) -> list[dict[str, Any]]:
    """Build inline GitHub review comment payloads aligned with diff line numbers."""
    valid_lines = valid_diff_lines(diff_text)
    inline_comments: list[dict[str, Any]] = []
    for f in findings:
        p, line_no = f.get("path"), int(f.get("line") or 1)
        if p not in valid_lines or line_no not in valid_lines[p]:
            continue
        c_lines = [
            "<!-- hermes-ai-generated:v2 -->\n",
            f"**{f.get('severity', 'Minor')}** · **{f.get('title')}**\n",
            f.get("body", "").strip(),
        ]
        diff = f.get("suggested_diff", "").strip()
        if diff:
            sugg = "\n".join(
                ln.removeprefix("+")
                for ln in diff.splitlines()
                if not ln.startswith(("```", "-"))
            ).strip()
            if sugg:
                c_lines.append(f"\n```suggestion\n{sugg}\n```")
        inline_comments.append(
            {"path": p, "line": line_no, "side": "RIGHT", "body": "\n".join(c_lines)}
        )
    return inline_comments


def run_deterministic_ruff_cleanup(py_touched: list[str]) -> list[str]:
    """Apply safe ruff import/whitespace fixes and verify compile integrity."""
    if shutil.which("ruff") is None:
        subprocess.run(
            ["python", "-m", "pip", "install", "--quiet", "ruff"], check=False
        )
    if not shutil.which("ruff"):
        return []
    subprocess.run(
        ["ruff", "check", "--select", "F401,I001,W291,W292,W293", "--fix", *py_touched],
        check=False,
    )
    subprocess.run(["ruff", "format", *py_touched], check=False)
    for pf in py_touched:
        try:
            py_compile.compile(pf, doraise=True)
        except py_compile.PyCompileError:
            subprocess.run(["git", "checkout", "--", pf], check=False)
    det_diff = subprocess.run(
        ["git", "diff", "--name-only"], capture_output=True, text=True, check=False
    ).stdout.splitlines()
    return (
        [f"Auto-cleaned imports/whitespace in `{', '.join(det_diff)}`"]
        if det_diff
        else []
    )


def apply_safe_autofixes(
    parsed_findings: list[dict[str, Any]],
    *,
    can_autocommit: bool,
    secret_findings: list[dict[str, Any]],
    changed_files: list[str],
    autocommitted_notes: list[str],
) -> list[dict[str, Any]]:
    """Apply strictly bounded safe auto-fixes with compile/lint rollback guard."""
    remaining = list(secret_findings)
    for f in parsed_findings:
        applied = False
        fpath, old_s, new_s = (
            f.get("path", ""),
            f.get("old_snippet", ""),
            f.get("new_snippet", ""),
        )
        eligible = (
            can_autocommit
            and not secret_findings
            and f.get("safe_autofix") is True
            and f.get("severity") in ("Minor", "Suggestion", "Nitpick")
            and fpath in changed_files
            and old_s
            and new_s != old_s
            and len(old_s.splitlines()) <= 5
            and len(new_s.splitlines()) <= 5
            and Path(fpath).is_file()
        )
        if eligible:
            original = Path(fpath).read_text(encoding="utf-8")
            if original.count(old_s) == 1:
                updated = original.replace(old_s, new_s, 1)
                Path(fpath).write_text(updated, encoding="utf-8")
                valid = True
                try:
                    if fpath.endswith(".py"):
                        py_compile.compile(fpath, doraise=True)
                        if (
                            shutil.which("ruff")
                            and subprocess.run(
                                ["ruff", "check", fpath],
                                capture_output=True,
                                check=False,
                            ).returncode
                            != 0
                        ):
                            valid = False
                    elif fpath.endswith(".json"):
                        json.loads(updated)
                except (py_compile.PyCompileError, json.JSONDecodeError, OSError):
                    valid = False
                if valid:
                    applied = True
                    autocommitted_notes.append(
                        f"`{fpath}:{f.get('line', 1)}` — {f.get('title')}"
                    )
                else:
                    Path(fpath).write_text(original, encoding="utf-8")
        if not applied:
            remaining.append(f)
    return remaining


def commit_autofixes(
    changed_files: list[str], head_ref: str, commit_sha: str, notes: list[str]
) -> str:
    """Commit and push verified safe auto-fixes back to the PR branch."""
    dirty = subprocess.run(
        ["git", "status", "--porcelain"], capture_output=True, text=True, check=False
    ).stdout.strip()
    if not (dirty and head_ref):
        return commit_sha
    subprocess.run(
        ["git", "config", "user.name", "faserf-hermes-agent[bot]"], check=False
    )
    subprocess.run(
        [
            "git",
            "config",
            "user.email",
            "342667397+faserf-hermes-agent[bot]@users.noreply.github.com",
        ],
        check=False,
    )
    subprocess.run(["git", "add", *changed_files], check=False)
    if not subprocess.run(
        ["git", "diff", "--cached", "--name-only"],
        capture_output=True,
        text=True,
        check=False,
    ).stdout.strip():
        return commit_sha
    subprocess.run(
        ["git", "commit", "-m", "chore(review): apply safe non-breaking review fixes"],
        check=True,
    )
    push_res = subprocess.run(
        ["git", "push", "origin", f"HEAD:{head_ref}"],
        capture_output=True,
        text=True,
        check=False,
    )
    if push_res.returncode == 0:
        return subprocess.run(
            ["git", "rev-parse", "HEAD"], capture_output=True, text=True, check=False
        ).stdout.strip()
    notes.clear()
    return commit_sha


def prioritize_diff(diff_text: str, max_diff_len: int) -> tuple[str, bool]:
    """Sort lockfiles and minified bundles last before truncating large diffs."""
    diff_sections = re.split(r"(?=^diff --git )", diff_text, flags=re.MULTILINE)
    lock_names = (
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "uv.lock",
        "poetry.lock",
        ".min.js",
        ".min.css",
    )
    diff_sections.sort(
        key=lambda s: (
            1
            if s.strip() and any(ln in s.splitlines()[0] for ln in lock_names)
            else 0
            if s.strip()
            else 2
        )
    )
    prioritized = "".join(diff_sections)
    return prioritized[:max_diff_len], len(prioritized) > max_diff_len
