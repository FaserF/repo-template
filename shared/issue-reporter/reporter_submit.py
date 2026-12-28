"""Submission pipeline extracted from reporter.py to keep modules <= 500 lines."""

from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from typing import Any


def _post_scrum_report(
    reporter: Any,
    event: Any,
    fp: str,
    title: str,
    body: str,
    report_target: str,
    issue_result_cls: type[Any],
) -> tuple[Any | None, str | None, str | None]:
    """Post issue report to optional Scrum Hub; returns (early_result, scrum_key, scrum_url)."""
    if report_target not in ("scrum", "both"):
        return None, None, None
    s_base = str(reporter.config.scrum_url or "").strip().rstrip("/")
    if not s_base:
        if report_target == "scrum":
            return (
                issue_result_cls(
                    "preview",
                    fp,
                    title,
                    body,
                    reason="Missing scrum_url.",
                    target="scrum",
                ),
                None,
                None,
            )
        return None, None, None

    s_headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": f"faserf-issue-reporter/{reporter.config.app_name}",
    }
    if reporter.config.scrum_token:
        s_headers["Authorization"] = f"Bearer {reporter.config.scrum_token.strip()}"
    s_payload = json.dumps(
        {
            "repo": reporter.config.repo,
            "title": title,
            "body": body,
            "labels": list(reporter.config.labels),
            "fingerprint": fp,
            "severity": str(event.context.get("severity") or "error"),
            "source_app": reporter.config.app_name,
            "app_version": reporter.config.app_version,
            "environment": dict(event.context or {}),
        }
    ).encode("utf-8")
    scrum_key: str | None = None
    scrum_url: str | None = None
    try:
        with urllib.request.urlopen(
            urllib.request.Request(
                f"{s_base}/api/scrum/issues/report",
                data=s_payload,
                headers=s_headers,
                method="POST",
            ),
            timeout=10,
        ) as resp:
            sd = json.loads(resp.read().decode("utf-8"))
        scrum_key = str(sd.get("issue_key") or "") or None
        scrum_url = str(sd.get("scrum_url") or sd.get("issue_url") or "") or None
    except (
        urllib.error.HTTPError,
        urllib.error.URLError,
        TimeoutError,
        json.JSONDecodeError,
    ) as exc:
        if report_target == "scrum":
            return (
                issue_result_cls(
                    "error",
                    fp,
                    title,
                    body,
                    reason=reporter.redact_text(str(exc)),
                    target="scrum",
                ),
                None,
                None,
            )
    if report_target == "scrum":
        result = (
            issue_result_cls(
                "submitted",
                fp,
                title,
                body,
                issue_url=scrum_url,
                issue_key=scrum_key,
                target="scrum",
            )
            if scrum_key
            else issue_result_cls(
                "preview", fp, title, body, reason="Missing scrum_url.", target="scrum"
            )
        )
        return result, scrum_key, scrum_url
    return None, scrum_key, scrum_url


def submit_issue_impl(
    reporter: Any,
    event: Any,
    *,
    issue_result_cls: type[Any],
    http_error_detail_fn: Callable[[urllib.error.HTTPError], str],
    now: float | None = None,
    force_manual: bool = False,
    token_override: str | None = None,
) -> Any:
    """Submit a redacted issue; comments on existing open duplicates instead of duplicating."""
    ts = time.monotonic() if now is None else now
    fp = reporter.compute_fingerprint(event)
    title, body = reporter._build_title_and_body(event, fp)
    active_token = (
        token_override if token_override is not None else reporter.config.token
    ).strip()

    if not reporter.config.enabled and not force_manual:
        return issue_result_cls(
            "disabled",
            fp,
            title,
            body,
            reason="Opt-in GitHub issue reporting is disabled.",
        )
    if not force_manual and not reporter._category_enabled(event.category):
        return issue_result_cls(
            "disabled",
            fp,
            title,
            body,
            reason=f"Category '{event.category}' reporting is disabled.",
        )
    noise_cat = reporter.match_noise_filter(event.error_type, event.message)
    if not force_manual and noise_cat is not None:
        return issue_result_cls(
            "filtered",
            fp,
            title,
            body,
            reason=f"Matched noise filter category '{noise_cat}'.",
        )

    with reporter._lock:
        cutoff_dedup = ts - reporter.config.dedup_window_seconds
        reporter._seen = {k: v for k, v in reporter._seen.items() if v >= cutoff_dedup}
        if fp in reporter._seen:
            return issue_result_cls(
                "deduplicated",
                fp,
                title,
                body,
                reason="Duplicate fingerprint within dedup window.",
            )
        cutoff_rate = ts - 3600.0
        reporter._sent_timestamps = [
            t for t in reporter._sent_timestamps if t >= cutoff_rate
        ]
        if len(reporter._sent_timestamps) >= reporter.config.max_per_hour:
            return issue_result_cls(
                "rate_limited",
                fp,
                title,
                body,
                reason=f"Hourly limit ({reporter.config.max_per_hour}/h) reached.",
            )
        reporter._seen[fp] = ts
        reporter._sent_timestamps.append(ts)

    safe, reasons = reporter.verify_no_leaks(title, body)
    if not safe:
        return issue_result_cls(
            "error", fp, title, body, reason=f"leak_guard_blocked:{','.join(reasons)}"
        )

    report_target = str(reporter.config.target or "github").strip().lower()
    if report_target not in ("github", "scrum", "both"):
        report_target = "github"

    if reporter.config.dry_run:
        return issue_result_cls(
            "preview", fp, title, body, reason="Dry-run mode.", target=report_target
        )

    early, scrum_key, scrum_url = _post_scrum_report(
        reporter, event, fp, title, body, report_target, issue_result_cls
    )
    if early is not None:
        return early

    if not reporter.config.repo or not active_token:
        return issue_result_cls(
            "preview",
            fp,
            title,
            body,
            issue_url=scrum_url,
            reason="Missing repo/token.",
            issue_key=scrum_key,
            target=report_target,
        )

    existing = reporter.search_open_duplicate(reporter.config.repo, active_token, fp)
    if existing and existing.get("number"):
        comment = (
            f"Occurrence reported again from `{reporter.config.app_name}` (`{reporter.config.app_version}`):\n\n"
            f"{body}"
        )
        res = reporter.post_duplicate_comment(
            reporter.config.repo, active_token, int(existing["number"]), comment, fp
        )
        res.issue_key = scrum_key
        res.target = report_target
        return res

    url = f"https://api.github.com/repos/{reporter.config.repo}/issues"
    payload = json.dumps(
        {"title": title, "body": body, "labels": list(reporter.config.labels)}
    ).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=payload,
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {active_token}",
            "Content-Type": "application/json",
            "User-Agent": f"faserf-issue-reporter/{reporter.config.app_name}",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            resp_data = json.loads(resp.read().decode("utf-8"))
            return issue_result_cls(
                status="submitted",
                fingerprint=fp,
                title=title,
                body=body,
                issue_url=str(resp_data.get("html_url") or ""),
                issue_key=scrum_key,
                target=report_target,
            )
    except urllib.error.HTTPError as exc:
        return issue_result_cls(
            "error",
            fp,
            title,
            body,
            reason=reporter.redact_text(http_error_detail_fn(exc)),
            issue_key=scrum_key,
            target=report_target,
        )
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        return issue_result_cls(
            "error",
            fp,
            title,
            body,
            reason=reporter.redact_text(str(exc)),
            issue_key=scrum_key,
            target=report_target,
        )
