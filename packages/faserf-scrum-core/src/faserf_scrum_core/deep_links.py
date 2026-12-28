"""Sanitized bidirectional deep-link builders across Cevlon Hub, AGY Headless, HA Sentinel & GitHub."""

from __future__ import annotations

import re
from typing import Any
from urllib.parse import quote, urlencode, urlsplit, urlunsplit

__all__ = [
    "build_agy_task_url",
    "build_cevlon_board_url",
    "build_cevlon_issue_url",
    "build_sentinel_issue_url",
    "build_task_jump_links",
    "sanitize_base_url",
]

_SAFE_KEY_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")


def sanitize_base_url(url: str) -> str:
    """Allow only http(s) URLs (without userinfo/query/fragment) or safe relative `/...` paths."""
    raw = str(url or "").strip()
    if not raw:
        return ""
    if raw.startswith("/") and not raw.startswith("//"):
        clean = raw.split("?", 1)[0].split("#", 1)[0].rstrip("/")
        return clean or "/"
    parsed = urlsplit(raw)
    if parsed.scheme.lower() not in ("http", "https") or not parsed.hostname:
        return ""
    host = parsed.hostname
    if ":" in host and not host.startswith("["):
        host = f"[{host}]"
    netloc = f"{host}:{parsed.port}" if parsed.port else host
    path = parsed.path.rstrip("/")
    return urlunsplit((parsed.scheme.lower(), netloc, path, "", ""))


def _safe_token(val: str) -> str:
    s = str(val or "").strip()
    return s if _SAFE_KEY_RE.match(s) else ""


def build_cevlon_issue_url(base_url: str, issue_key: str) -> str:
    """Build deep-link to a specific Scrum card in Cevlon Hub (`#/scrum/CEV-42`)."""
    key = _safe_token(issue_key)
    base = sanitize_base_url(base_url)
    if not key:
        return f"{base}/#/scrum" if base else "#/scrum"
    return f"{base}/#/scrum/{quote(key, safe='')}" if base else f"#/scrum/{quote(key, safe='')}"


def build_cevlon_board_url(
    base_url: str,
    *,
    repo: str = "",
    status: str = "",
) -> str:
    """Build deep-link to Cevlon Hub Scrum board with optional repo/status filter."""
    base = sanitize_base_url(base_url)
    params = {k: v for k, v in (("repo", repo.strip()), ("status", status.strip())) if v}
    suffix = f"#/scrum?{urlencode(params)}" if params else "#/scrum"
    return f"{base}/{suffix}" if base else suffix


def build_agy_task_url(
    agy_base_url: str,
    *,
    issue_key: str = "",
    session_id: str = "",
) -> str:
    """Build deep-link from Cevlon Hub to AGY Headless Web UI / HA panel."""
    base = sanitize_base_url(agy_base_url)
    if not base:
        return ""
    params = {
        k: v
        for k, v in (("task", _safe_token(issue_key)), ("session", _safe_token(session_id)))
        if v
    }
    if not params:
        return base
    return f"{base}?{urlencode(params)}"


def build_sentinel_issue_url(
    sentinel_base_url: str,
    *,
    issue_key: str = "",
    repo: str = "",
    target: str = "",
) -> str:
    """Build deep-link from Cevlon Hub / AGY to HA Sentinel panel."""
    base = sanitize_base_url(sentinel_base_url)
    if not base:
        return ""
    params = {
        k: v
        for k, v in (
            ("issue", _safe_token(issue_key)),
            ("repo", repo.strip()),
            ("target", target.strip()),
        )
        if v
    }
    if not params:
        return base
    return f"{base}?{urlencode(params)}"


def _safe_github_url(url: str) -> str:
    raw = str(url or "").strip()
    if not raw:
        return ""
    parsed = urlsplit(raw)
    if (
        parsed.scheme.lower() == "https"
        and (parsed.hostname or "").lower() == "github.com"
        and not parsed.username
        and not parsed.password
    ):
        return raw
    return ""


def build_task_jump_links(
    task: dict[str, Any],
    peer_urls: dict[str, str] | None = None,
) -> dict[str, str]:
    """Compute sanitized bidirectional jump links for a Scrum task card."""
    peers = peer_urls or {}
    key = str(task.get("issue_key") or task.get("task_id") or "").strip()
    repo = str(task.get("repo_full_name") or "").strip()
    session_id = str(task.get("session_id") or "").strip()

    cevlon = build_cevlon_issue_url(peers.get("cevlon_board_url") or "", key)
    agy = build_agy_task_url(
        peers.get("agy_headless_url") or "",
        issue_key=key,
        session_id=session_id,
    )
    sentinel = build_sentinel_issue_url(
        peers.get("ha_sentinel_url") or "",
        issue_key=key,
        repo=repo,
    )
    links: dict[str, str] = {"cevlon": cevlon}
    if agy:
        links["agy"] = agy
    if sentinel:
        links["sentinel"] = sentinel
    gh_issue = _safe_github_url(str(task.get("issue_url") or ""))
    if gh_issue and task.get("issue_number"):
        links["github_issue"] = gh_issue
    gh_pr = _safe_github_url(str(task.get("pr_url") or ""))
    if gh_pr:
        links["github_pr"] = gh_pr
    gh_rel = _safe_github_url(str(task.get("release_url") or ""))
    if gh_rel:
        links["github_release"] = gh_rel
    return links
