"""Opt-in GitHub Issue Reporter service for faserf-agy-suite (ha-sentinel & jellyfin-issue-reporter level).

Features:
- Strict opt-in (default OFF in public repo; modes: preview | comment_on_duplicate | auto_submit).
- Auth priority: local `gh auth token` CLI -> GITHUB_TOKEN/GH_TOKEN env -> auth.local.json (Device Flow / PAT).
- Uses centralized repo-template SharedSpecs (`vendor_shared/reporter.py`).
- Leak-guard, noise filtering, volatile-token SHA-256 dedup, hourly rate limit, drafts & persistent retry outbox.
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

_SCRIPTS_DIR = Path(__file__).resolve().parent
if str(_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(_SCRIPTS_DIR))

from auth_manager import load_auth, save_auth  # noqa: E402
from config_store import load_config, suite_data_dir  # noqa: E402

_VENDOR_DIR = Path(__file__).resolve().parent / "vendor_shared"
if str(_VENDOR_DIR) not in sys.path:
    sys.path.insert(0, str(_VENDOR_DIR))

from reporter import GitHubIssueReporter, IssueEvent, IssueReporterConfig, IssueResult  # noqa: E402

RETRY_BACKOFF_S: tuple[float, ...] = (30.0, 120.0, 600.0, 1800.0)
MAX_OUTBOX_ATTEMPTS = 5
MAX_DRAFTS = 50
DEFAULT_REPO = "FaserF/repo-template"


def _drafts_path() -> Path:
    return suite_data_dir() / "issue_drafts.json"


def _outbox_path() -> Path:
    return suite_data_dir() / "issue_outbox.json"


def _read_json_list(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        return []
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return [x for x in data if isinstance(x, dict)] if isinstance(data, list) else []
    except (OSError, json.JSONDecodeError) as exc:
        sys.stderr.write(f"[issue_reporter] failed reading {path.name}: {exc}\n")
        return []


def _write_json_list(path: Path, items: list[dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(items, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(path)


_GH_AUTH_CACHE: tuple[float, tuple[str, str, str]] | None = None
_GH_AUTH_TTL_S = 300.0


def _gh_cli_token(*, fast: bool = False) -> tuple[str, str]:
    gh = shutil.which("gh")
    if not gh:
        return "", ""
    try:
        tok_proc = subprocess.run([gh, "auth", "token"], capture_output=True, text=True, timeout=1.5 if fast else 5, check=False)
        token = tok_proc.stdout.strip() if tok_proc.returncode == 0 else ""
        if not token:
            return "", ""
        if fast:
            return token, ""
        user_proc = subprocess.run(
            [gh, "api", "user", "--jq", ".login"],
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        user = user_proc.stdout.strip() if user_proc.returncode == 0 else ""
        return token, user
    except (OSError, subprocess.TimeoutExpired):
        return "", ""


def resolve_github_token(*, fast: bool = False) -> tuple[str, str, str]:
    """Return (token, source, login) without logging raw tokens."""
    global _GH_AUTH_CACHE
    for env_key in ("GITHUB_TOKEN", "GH_TOKEN"):
        val = os.environ.get(env_key, "").strip()
        if val:
            return val, f"env:{env_key}", ""
    now = time.monotonic()
    if _GH_AUTH_CACHE is not None and (now - _GH_AUTH_CACHE[0]) < _GH_AUTH_TTL_S:
        cached = _GH_AUTH_CACHE[1]
        if fast or cached[2] or cached[1] != "gh-cli":
            return cached
    auth = load_auth()
    gh = auth.get("github") if isinstance(auth.get("github"), dict) else {}
    tok = str(gh.get("token") or "").strip()
    if tok:
        result = (tok, str(gh.get("method") or "pat"), str(gh.get("login") or ""))
        _GH_AUTH_CACHE = (now, result)
        return result
    gh_tok, gh_user = _gh_cli_token(fast=fast)
    if gh_tok:
        result = (gh_tok, "gh-cli", gh_user)
        _GH_AUTH_CACHE = (now, result)
        return result
    return "", "missing", ""


def github_auth_status(*, fast: bool = False) -> dict[str, Any]:
    """Return redacted GitHub authentication status."""
    tok, source, login = resolve_github_token(fast=fast)
    return {
        "authenticated": bool(tok),
        "source": source,
        "login": login,
        "gh_cli_available": bool(shutil.which("gh")),
    }


def validate_and_save_github_pat(token: str, *, method: str = "pat") -> dict[str, Any]:
    """Validate a GitHub token against /user and persist it in auth.local.json."""
    clean = token.strip()
    if not clean:
        raise ValueError("GitHub token must not be empty.")
    req = urllib.request.Request(
        "https://api.github.com/user",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {clean}",
            "User-Agent": "faserf-agy-suite/1.7",
        },
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"GitHub token validation failed (HTTP {exc.code}). Check 'repo' scope.") from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise RuntimeError(f"GitHub API unreachable: {exc}") from exc
    global _GH_AUTH_CACHE
    _GH_AUTH_CACHE = None
    login = str(data.get("login") or "")
    auth = load_auth()
    auth["github"] = {"token": clean, "login": login, "method": method, "updated_at": int(time.time())}
    save_auth(auth)
    return {"ok": True, "authenticated": True, "login": login, "method": method}


def clear_github_auth() -> dict[str, Any]:
    """Remove stored GitHub token from auth.local.json (does not touch system gh CLI)."""
    global _GH_AUTH_CACHE
    _GH_AUTH_CACHE = None
    auth = load_auth()
    auth.pop("github", None)
    save_auth(auth)
    return {"ok": True, "cleared": True}


def start_github_device_flow(client_id: str, *, scope: str = "public_repo") -> dict[str, Any]:
    """Start GitHub OAuth Device Flow matching jellyfin-plugin-issue-reporter."""
    if not client_id.strip():
        raise ValueError("GitHub OAuth App client_id is required for Device Flow (or use gh CLI / PAT).")
    body = urllib.parse.urlencode({"client_id": client_id.strip(), "scope": scope}).encode("utf-8")
    req = urllib.request.Request(
        "https://github.com/login/device/code",
        data=body,
        headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    if data.get("error"):
        raise RuntimeError(f"GitHub Device Flow error: {data.get('error_description') or data['error']}")
    return {
        "ok": True,
        "device_code": str(data.get("device_code") or ""),
        "user_code": str(data.get("user_code") or ""),
        "verification_uri": str(data.get("verification_uri") or "https://github.com/login/device"),
        "interval": int(data.get("interval") or 5),
        "expires_in": int(data.get("expires_in") or 900),
    }


def poll_github_device_flow(client_id: str, device_code: str) -> dict[str, Any]:
    """Poll GitHub OAuth Device Flow once; saves validated token when approved."""
    body = urllib.parse.urlencode(
        {
            "client_id": client_id.strip(),
            "device_code": device_code.strip(),
            "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        "https://github.com/login/oauth/access_token",
        data=body,
        headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    if data.get("access_token"):
        return validate_and_save_github_pat(str(data["access_token"]), method="device_flow")
    return {"ok": False, "pending": data.get("error") == "authorization_pending", "error": str(data.get("error") or "pending")}


def _build_reporter(cfg: dict[str, Any] | None = None, *, dry_run: bool = False) -> tuple[GitHubIssueReporter, dict[str, Any]]:
    conf = cfg or load_config()
    ir = conf.get("modules", {}).get("issue_reporter") or {}
    tok, _, _ = resolve_github_token()
    rcfg = IssueReporterConfig(
        enabled=bool(ir.get("enabled", False)),
        repo=str(ir.get("repo") or DEFAULT_REPO).strip(),
        token=tok,
        app_name="faserf-agy-suite",
        app_version=str(conf.get("version") or "1.7.0"),
        max_per_hour=int(ir.get("max_per_hour") or 5),
        dedup_window_seconds=float(ir.get("dedup_window_seconds") or 3600),
        dry_run=dry_run,
        specs_dir=_VENDOR_DIR,
        target=str(ir.get("target") or os.environ.get("ISSUE_REPORTER_TARGET") or "github").strip().lower(),
        scrum_url=str(ir.get("scrum_url") or os.environ.get("CEVLON_SCRUM_URL") or "").strip(),
        scrum_token=str(ir.get("scrum_token") or os.environ.get("CEVLON_SCRUM_TOKEN") or "").strip(),
    )
    return GitHubIssueReporter(rcfg), ir


def _save_draft(res: IssueResult, repo: str, status: str) -> None:
    drafts = [d for d in _read_json_list(_drafts_path()) if d.get("fingerprint") != res.fingerprint]
    drafts.append(
        {
            "fingerprint": res.fingerprint,
            "repo": repo,
            "title": res.title,
            "body": res.body,
            "status": status,
            "issue_url": res.issue_url or "",
            "reason": res.reason or "",
            "ts": int(time.time()),
        }
    )
    _write_json_list(_drafts_path(), drafts[-MAX_DRAFTS:])


def _enqueue_outbox(res: IssueResult, repo: str, error: str) -> None:
    box = _read_json_list(_outbox_path())
    if any(x.get("fingerprint") == res.fingerprint for x in box):
        return
    box.append(
        {
            "fingerprint": res.fingerprint,
            "repo": repo,
            "title": res.title,
            "body": res.body,
            "attempt": 1,
            "next_retry_ts": time.time() + RETRY_BACKOFF_S[0],
            "last_error": error[:200],
        }
    )
    _write_json_list(_outbox_path(), box[-50:])


def capture_error(
    error_type: str,
    message: str,
    *,
    category: str = "backend",
    stack_trace: str = "",
    context: dict[str, Any] | None = None,
    force_preview: bool = False,
) -> dict[str, Any]:
    """Process an error through SharedSpecs filter, leak-guard, dedup, draft or submit."""
    reporter, ir = _build_reporter(dry_run=force_preview)
    event = IssueEvent(
        category=category,
        error_type=error_type,
        message=message,
        stack_trace=stack_trace,
        context=context or {},
    )
    if force_preview:
        res = reporter.preview_issue(event)
        _save_draft(res, reporter.config.repo, "preview")
        return {"status": res.status, "fingerprint": res.fingerprint, "title": res.title, "body": res.body}

    if not reporter.config.enabled:
        return {"status": "disabled", "fingerprint": reporter.compute_fingerprint(event)}

    mode = str(ir.get("mode") or "preview").lower()
    noise = reporter.match_noise_filter(error_type, message)
    if noise is not None:
        return {"status": "filtered", "reason": f"noise:{noise}"}

    if mode == "preview":
        res = reporter.preview_issue(event)
        _save_draft(res, reporter.config.repo, "preview")
        return {"status": "preview", "fingerprint": res.fingerprint, "title": res.title}

    if mode == "comment_on_duplicate" and reporter.config.token:
        fp = reporter.compute_fingerprint(event)
        dup = reporter.search_open_duplicate(reporter.config.repo, reporter.config.token, fp)
        if dup and dup.get("number"):
            cres = reporter.post_duplicate_comment(
                reporter.config.repo,
                reporter.config.token,
                int(dup["number"]),
                f"Another redacted occurrence detected in `{reporter.config.app_name}` (`{reporter.config.app_version}`):\n\n```text\n{message[:400]}\n```",
                fp,
            )
            _save_draft(cres, reporter.config.repo, cres.status)
            return {"status": cres.status, "fingerprint": fp, "issue_url": cres.issue_url, "reason": cres.reason}

    res = reporter.submit_issue(event)
    _save_draft(res, reporter.config.repo, res.status)
    if res.status == "error" and "leak_guard" not in (res.reason or "") and "HTTP 401" not in (res.reason or "") and "HTTP 403" not in (res.reason or ""):
        _enqueue_outbox(res, reporter.config.repo, res.reason or "submit_error")
    return {"status": res.status, "fingerprint": res.fingerprint, "issue_url": res.issue_url, "reason": res.reason}


def list_drafts() -> list[dict[str, Any]]:
    """Return recent redacted issue drafts & submissions."""
    return list(reversed(_read_json_list(_drafts_path())))


def submit_draft(fingerprint: str) -> dict[str, Any]:
    """Submit a stored redacted draft explicitly to GitHub."""
    drafts = _read_json_list(_drafts_path())
    target = next((d for d in drafts if d.get("fingerprint") == fingerprint), None)
    if target is None:
        return {"ok": False, "error": f"Draft '{fingerprint}' not found."}
    tok, _, _ = resolve_github_token()
    if not tok:
        return {"ok": False, "error": "No GitHub token available. Sign in via `gh auth login` or Settings UI."}
    reporter, _ = _build_reporter()
    ok, reasons = reporter.verify_no_leaks(str(target["title"]), str(target["body"]))
    if not ok:
        return {"ok": False, "error": f"Leak guard blocked submission: {', '.join(reasons)}"}
    repo = str(target.get("repo") or reporter.config.repo)
    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/issues",
        data=json.dumps({"title": target["title"], "body": target["body"], "labels": ["bug", "auto-reported"]}).encode("utf-8"),
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {tok}",
            "Content-Type": "application/json",
            "User-Agent": "faserf-agy-suite/1.7",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        target["status"] = "submitted"
        target["issue_url"] = str(data.get("html_url") or "")
        _write_json_list(_drafts_path(), drafts)
        return {"ok": True, "status": "submitted", "issue_url": target["issue_url"]}
    except urllib.error.HTTPError as exc:
        return {"ok": False, "error": f"GitHub API HTTP {exc.code}: check repository permissions."}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {"ok": False, "error": str(exc)}


def flush_outbox() -> dict[str, Any]:
    """Retry queued failed issue submissions whose backoff elapsed."""
    box = _read_json_list(_outbox_path())
    now = time.time()
    kept: list[dict[str, Any]] = []
    submitted = 0
    for item in box:
        if float(item.get("next_retry_ts") or 0) > now:
            kept.append(item)
            continue
        _save_draft(
            IssueResult(status="preview", fingerprint=str(item["fingerprint"]), title=str(item["title"]), body=str(item["body"])),
            str(item.get("repo") or DEFAULT_REPO),
            "retrying",
        )
        res = submit_draft(str(item["fingerprint"]))
        if res.get("ok"):
            submitted += 1
            continue
        attempt = int(item.get("attempt") or 1) + 1
        if attempt <= MAX_OUTBOX_ATTEMPTS:
            delay = RETRY_BACKOFF_S[min(attempt - 1, len(RETRY_BACKOFF_S) - 1)]
            item["attempt"] = attempt
            item["next_retry_ts"] = now + delay
            item["last_error"] = str(res.get("error") or "")[:200]
            kept.append(item)
    _write_json_list(_outbox_path(), kept)
    return {"ok": True, "submitted": submitted, "remaining": len(kept)}


def get_issue_reporter_status(*, fast: bool = False) -> dict[str, Any]:
    """Return compact issue reporter status for UI/doctor/CLI."""
    ir = load_config().get("modules", {}).get("issue_reporter") or {}
    return {
        "enabled": bool(ir.get("enabled", False)),
        "mode": str(ir.get("mode") or "preview"),
        "repo": str(ir.get("repo") or DEFAULT_REPO),
        "max_per_hour": int(ir.get("max_per_hour") or 5),
        "auth": github_auth_status(fast=fast),
        "drafts_count": len(_read_json_list(_drafts_path())),
        "outbox_count": len(_read_json_list(_outbox_path())),
    }
