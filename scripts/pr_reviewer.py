"""Automated OmniRoute PR Reviewer & Safe Auto-Fix Engine for @FaserF Fleet."""

from __future__ import annotations

import json
import os
import py_compile
import re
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
except ModuleNotFoundError:
    urllib.request.urlretrieve(
        "https://raw.githubusercontent.com/FaserF/repo-template/main/scripts/ai_context_helpers.py",
        _HERE / "ai_context_helpers.py",
    )
    from ai_context_helpers import (
        OmniRouteUnavailableError,
        call_omniroute,
        soft_fail,
    )

__version__ = "2.0.0"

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


def _gh_json(
    url: str,
    headers: dict[str, str],
    data: dict[str, Any] | None = None,
    method: str = "GET",
) -> Any:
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


def _valid_diff_lines(diff_text: str) -> dict[str, set[int]]:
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

    pr_data = _gh_json(f"https://api.github.com/repos/{repo}/pulls/{pr_num}", headers)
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
        for r in _gh_json(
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

    diff_headers = {**headers, "Accept": "application/vnd.github.v3.diff"}
    try:
        with urllib.request.urlopen(
            urllib.request.Request(
                f"https://api.github.com/repos/{repo}/pulls/{pr_num}",
                headers=diff_headers,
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

    secret_findings = scan_diff_secrets(diff_text)
    if is_dependency_pr(pr_data, changed_files) and not secret_findings:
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

    status_cid = None
    review_mode, max_diff_len, routed_model = classify_pr(
        changed_files, diff_line_count, model
    )
    try:
        for sc in _gh_json(
            f"https://api.github.com/repos/{repo}/issues/{pr_num}/comments", headers
        ):
            if MARKER in (sc.get("body") or ""):
                status_cid = sc.get("id")
                break
        in_prog = f"{MARKER}\n> 🔄 **FaserF Hermes Agent Reviewer:** Analysis in progress...  \n> **Engine:** OmniRoute (`{routed_model}` · `{review_mode}`)"
        if status_cid:
            _gh_json(
                f"https://api.github.com/repos/{repo}/issues/comments/{status_cid}",
                headers,
                {"body": in_prog},
                method="PATCH",
            )
        else:
            status_cid = _gh_json(
                f"https://api.github.com/repos/{repo}/issues/{pr_num}/comments",
                headers,
                {"body": in_prog},
                method="POST",
            ).get("id")
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"Status note: {exc}")

    autocommitted_notes: list[str] = []
    py_touched = [f for f in changed_files if f.endswith(".py") and Path(f).is_file()]
    if can_autocommit and py_touched:
        if shutil.which("ruff") is None:
            subprocess.run(
                ["python", "-m", "pip", "install", "--quiet", "ruff"], check=False
            )
        if shutil.which("ruff"):
            subprocess.run(
                [
                    "ruff",
                    "check",
                    "--select",
                    "F401,I001,W291,W292,W293",
                    "--fix",
                    *py_touched,
                ],
                check=False,
            )
            subprocess.run(["ruff", "format", *py_touched], check=False)
            for pf in py_touched:
                try:
                    py_compile.compile(pf, doraise=True)
                except py_compile.PyCompileError:
                    subprocess.run(["git", "checkout", "--", pf], check=False)
            det_diff = subprocess.run(
                ["git", "diff", "--name-only"],
                capture_output=True,
                text=True,
                check=False,
            ).stdout.splitlines()
            if det_diff:
                autocommitted_notes.append(
                    f"Auto-cleaned imports/whitespace in `{', '.join(det_diff)}`"
                )

    repo_rules = ""
    for cfg_p, limit in (("AGENTS.md", 2500), (".github/hermes-repo.yml", 1000)):
        if Path(cfg_p).is_file():
            repo_rules += (
                f"\n--- {cfg_p} ---\n"
                + Path(cfg_p).read_text(encoding="utf-8", errors="replace")[:limit]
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
        cr_data = _gh_json(
            f"https://api.github.com/repos/{repo}/commits/{commit_sha}/check-runs?per_page=50",
            headers,
        )
        for cr in cr_data.get("check_runs", []):
            cname = cr.get("name", "")
            if "hermes" in cname.lower():
                continue
            if cr.get("conclusion") in ("failure", "timed_out", "action_required"):
                ci_failures.append(f"- {cname}: {cr.get('conclusion')}")
    except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
        print(f"Check-runs lookup note: {exc}")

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
    prioritized_diff = "".join(diff_sections)
    is_diff_truncated = len(prioritized_diff) > max_diff_len
    analyzed_diff = prioritized_diff[:max_diff_len]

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

    remaining_findings = list(secret_findings)
    for f in parsed.get("findings", []):
        applied = False
        fpath = f.get("path", "")
        old_s = f.get("old_snippet", "")
        new_s = f.get("new_snippet", "")
        if (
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
        ):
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
            remaining_findings.append(f)

    if can_autocommit:
        git_dirty = subprocess.run(
            ["git", "status", "--porcelain"],
            capture_output=True,
            text=True,
            check=False,
        ).stdout.strip()
        if git_dirty and head_ref:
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
            if subprocess.run(
                ["git", "diff", "--cached", "--name-only"],
                capture_output=True,
                text=True,
                check=False,
            ).stdout.strip():
                subprocess.run(
                    [
                        "git",
                        "commit",
                        "-m",
                        "chore(review): apply safe non-breaking review fixes",
                    ],
                    check=True,
                )
                push_res = subprocess.run(
                    ["git", "push", "origin", f"HEAD:{head_ref}"],
                    capture_output=True,
                    text=True,
                    check=False,
                )
                if push_res.returncode == 0:
                    commit_sha = subprocess.run(
                        ["git", "rev-parse", "HEAD"],
                        capture_output=True,
                        text=True,
                        check=False,
                    ).stdout.strip()
                else:
                    autocommitted_notes.clear()

    findings = remaining_findings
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
            try:
                _gh_json(
                    f"https://api.github.com/repos/{repo}/issues/comments/{status_cid}",
                    headers,
                    {
                        "body": f"{MARKER}\n> ℹ️ **FaserF Hermes Agent Reviewer:** AI review skipped (upstream unavailable); deterministic secret/hygiene checks passed."
                    },
                    method="PATCH",
                )
            except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
                print(f"Status skip note: {exc}")
        return 0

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
    if parsed.get("short_summary"):
        body_lines.append(f"**Summary:** {parsed['short_summary']}\n")
    body_lines.extend(
        [
            "### ⚡ Quick Actions",
            "- [ ] 🔄 Re-run review (`@faserf-hermes-agent review`) · 📚 Update docs (`@faserf-hermes-agent doc`) · ⚡ Auto-fix (`@faserf-hermes-agent resolve`)",
            f"---\n**Decision:** `{event}` | **Reviewer:** faserf-hermes-agent[bot]",
        ]
    )
    top_body = "\n".join(body_lines)

    valid_lines = _valid_diff_lines(diff_text)
    inline_comments = []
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

    review_payload: dict[str, Any] = {
        "commit_id": commit_sha,
        "body": top_body,
        "event": event,
    }
    if inline_comments:
        review_payload["comments"] = inline_comments
    try:
        _gh_json(
            f"https://api.github.com/repos/{repo}/pulls/{pr_num}/reviews",
            headers,
            review_payload,
            method="POST",
        )
    except urllib.error.HTTPError:
        _gh_json(
            f"https://api.github.com/repos/{repo}/pulls/{pr_num}/reviews",
            headers,
            {"commit_id": commit_sha, "body": top_body, "event": event},
            method="POST",
        )

    elapsed = int(time.time() - start_time)
    done_body = f"{MARKER}\n> ✅ **FaserF Hermes Agent Reviewer:** Completed in `{elapsed}s` (`{review_mode}`).  \n> **Verdict:** `{event}` ({len(findings)} findings, {len(autocommitted_notes)} auto-committed fixes)"
    if status_cid:
        try:
            _gh_json(
                f"https://api.github.com/repos/{repo}/issues/comments/{status_cid}",
                headers,
                {"body": done_body},
                method="PATCH",
            )
        except (urllib.error.URLError, json.JSONDecodeError, OSError) as exc:
            print(f"Status finish note: {exc}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
