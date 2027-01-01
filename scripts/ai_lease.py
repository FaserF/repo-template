"""Shared AI lease & escalation protocol preventing Actions <-> Oracle Hermes races."""

from __future__ import annotations

import datetime as dt
import hashlib
import hmac
import json
import os
import re
import urllib.error
from typing import Any

try:
    from scripts.github_api import github_request
except ImportError:
    from github_api import github_request  # type: ignore[no-redef]

try:
    from scripts.repo_config import bot_feature_enabled
except ImportError:
    try:
        from repo_config import bot_feature_enabled  # type: ignore[import-not-found,no-redef]
    except ImportError:
        def bot_feature_enabled(key: str, root: Any = ".", *, default: bool = True) -> bool:
            del key, root
            return default

__version__ = "12.7.5"

LEASE_PREFIX = "<!-- hermes-ai-lease:"
LEASE_RE = re.compile(r"<!--\s*hermes-ai-lease:\s*(\{.*?\})\s*-->", re.DOTALL)
USER_AGENT = "faserf-ai-lease/7.0.0 (+https://github.com/FaserF/repo-template)"


def _gh_request(
    path: str, token: str, method: str = "GET", body: dict[str, Any] | None = None
) -> Any:
    return github_request(
        path,
        token=token,
        method=method,
        body=body,
        timeout=20.0,
        user_agent=USER_AGENT,
    )


def _parse_iso(val: str) -> dt.datetime | None:
    if not val:
        return None
    try:
        parsed = dt.datetime.fromisoformat(val.replace("Z", "+00:00"))
        return parsed if parsed.tzinfo else parsed.replace(tzinfo=dt.UTC)
    except ValueError:
        return None


def _lease_comment_enabled() -> bool:
    raw = os.environ.get("AI_LEASE_COMMENT", "").strip().lower()
    if raw in {"false", "0", "no", "off"}:
        return False
    if raw in {"true", "1", "yes", "on"}:
        return True
    return bot_feature_enabled("ai_lease_comment", default=True)


def _find_lease_comment(
    repo: str, number: int, token: str
) -> tuple[dict[str, Any] | None, dict[str, Any]]:
    try:
        for page in range(1, 6):
            comments = (
                _gh_request(
                    f"repos/{repo}/issues/{number}/comments?per_page=100&page={page}",
                    token,
                )
                or []
            )
            for comment in comments:
                body = str(comment.get("body") or "")
                match = LEASE_RE.search(body)
                if not match:
                    continue
                try:
                    lease = json.loads(match.group(1))
                    if isinstance(lease, dict):
                        return comment, lease
                except json.JSONDecodeError:
                    continue
            if len(comments) < 100:
                break
    except (urllib.error.URLError, json.JSONDecodeError, OSError):
        return None, {}
    return None, {}


def _format_lease_body(payload: dict[str, Any]) -> str:
    return f"{LEASE_PREFIX} {json.dumps(payload, separators=(',', ':'))} -->"


def acquire_lease(
    repo: str,
    number: int,
    owner: str,
    token: str,
    run_id: str = "",
    ttl_minutes: int = 45,
) -> tuple[bool, str]:
    """Acquire an exclusive AI lease on repo#number; yield if another owner holds an active lease."""
    if not repo or number <= 0 or not token:
        return True, "lease-skipped"
    if not _lease_comment_enabled():
        return True, "lease-comment-disabled"
    now = dt.datetime.now(dt.UTC)
    comment, current = _find_lease_comment(repo, number, token)
    if current:
        holder = str(current.get("owner") or "")
        state = str(current.get("state") or "active")
        exp = _parse_iso(str(current.get("expires_at") or ""))
        if state == "active" and holder and holder != owner and exp and exp > now:
            return False, f"active lease held by {holder} until {exp.isoformat()}"

    expires_at = (now + dt.timedelta(minutes=max(5, ttl_minutes))).isoformat()
    payload = {
        "owner": owner,
        "run_id": run_id or os.environ.get("GITHUB_RUN_ID", ""),
        "state": "active",
        "expires_at": expires_at,
    }
    body = _format_lease_body(payload)
    try:
        if comment and comment.get("id"):
            _gh_request(
                f"repos/{repo}/issues/comments/{comment['id']}",
                token,
                method="PATCH",
                body={"body": body},
            )
        else:
            _gh_request(
                f"repos/{repo}/issues/{number}/comments",
                token,
                method="POST",
                body={"body": body},
            )
    except (urllib.error.URLError, OSError) as exc:
        print(f"::warning::Lease write failed (continuing fail-open): {exc}")
    return True, f"acquired by {owner}"


def release_lease(repo: str, number: int, owner: str, token: str) -> None:
    """Release an active AI lease owned by `owner`."""
    if not repo or number <= 0 or not token:
        return
    if not _lease_comment_enabled():
        return
    comment, current = _find_lease_comment(repo, number, token)
    if not comment or not current:
        return
    if str(current.get("owner") or "") not in ("", owner):
        return
    payload = {
        "owner": owner,
        "run_id": str(current.get("run_id") or ""),
        "state": "released",
        "expires_at": dt.datetime.now(dt.UTC).isoformat(),
    }
    try:
        _gh_request(
            f"repos/{repo}/issues/comments/{comment['id']}",
            token,
            method="PATCH",
            body={"body": _format_lease_body(payload)},
        )
    except (urllib.error.URLError, OSError) as exc:
        print(f"::warning::Lease release failed: {exc}")


def emit_hermes_webhook(
    event_type: str,
    payload: dict[str, Any],
    webhook_url: str,
    webhook_secret: str = "",
) -> bool:
    """POST an HMAC-SHA256 signed event payload to Hermes webhook gateway."""
    url = (webhook_url or "").strip()
    if not url:
        return False
    body = json.dumps({"type": event_type, **payload}).encode("utf-8")
    headers = {"Content-Type": "application/json", "User-Agent": USER_AGENT}
    sec = (webhook_secret or "").strip()
    if sec:
        sig = hmac.new(sec.encode("utf-8"), body, hashlib.sha256).hexdigest()
        headers["X-Hub-Signature-256"] = f"sha256={sig}"
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.status < 300
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::Hermes webhook emit failed ({event_type}): {exc}")
        return False


def escalate_to_hermes(
    repo: str,
    number: int,
    reason: str,
    token: str,
    *,
    owner: str = "actions-ai-solver",
    webhook_url: str = "",
    webhook_secret: str = "",
) -> bool:
    """Release Actions lease, apply `status:ai-blocked` label, and notify Oracle Hermes."""
    release_lease(repo, number, owner, token)
    if repo and number > 0 and token:
        try:
            _gh_request(
                f"repos/{repo}/issues/{number}/labels",
                token,
                method="POST",
                body={"labels": ["status:ai-blocked"]},
            )
        except (urllib.error.URLError, OSError) as exc:
            print(f"::warning::Could not add status:ai-blocked label: {exc}")
    return emit_hermes_webhook(
        "hermes_escalation",
        {
            "repo": repo,
            "number": number,
            "reason": reason[:1000],
            "run_id": os.environ.get("GITHUB_RUN_ID", ""),
        },
        webhook_url,
        webhook_secret,
    )
