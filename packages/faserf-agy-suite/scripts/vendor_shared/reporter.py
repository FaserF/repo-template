"""Centralized opt-in GitHub Issue Reporter backed by FaserF/repo-template SharedSpecs.

Zero mandatory third-party dependencies (uses Python standard library only).
Reads ``redactor-rules.json``, ``error-filters.json``, ``dedup-spec.json``, and
``template-conventions.json`` from the same directory (or an explicit ``specs_dir``).
"""

from __future__ import annotations

import hashlib
import json
import re
import sys
import threading
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

try:
    from .github_helpers import (
        DEFAULT_GITHUB_OAUTH_CLIENT_ID,
        CoalescedErrorReporter,
        OpenIssuesCache,
        poll_device_flow,
        resolve_oauth_client_id,
        start_device_flow,
    )
except ImportError:
    _here = str(Path(__file__).resolve().parent)
    if _here not in sys.path:
        sys.path.insert(0, _here)
    from github_helpers import (  # type: ignore[no-redef]
        DEFAULT_GITHUB_OAUTH_CLIENT_ID,
        CoalescedErrorReporter,
        OpenIssuesCache,
        poll_device_flow,
        resolve_oauth_client_id,
        start_device_flow,
    )

__all__ = [
    "DEFAULT_GITHUB_OAUTH_CLIENT_ID",
    "CoalescedErrorReporter",
    "GitHubIssueReporter",
    "IssueEvent",
    "IssueReporterConfig",
    "IssueResult",
    "OpenIssuesCache",
    "SharedSpecBundle",
    "poll_device_flow",
    "resolve_oauth_client_id",
    "start_device_flow",
]

_DEFAULT_SPECS_DIR = Path(__file__).resolve().parent


def _py_replacement(repl: str) -> str:
    """Convert JS-style ``$1`` backreferences in SharedSpecs into Python ``\\1``."""
    return re.sub(r"\$(\d+)", r"\\\1", repl.replace("\\", "\\\\"))


@dataclass(slots=True)
class IssueReporterConfig:
    """Runtime configuration for strict opt-in GitHub issue reporting."""

    enabled: bool = False
    repo: str = ""
    token: str = ""
    app_name: str = "app"
    app_version: str = "unknown"
    report_backend: bool = True
    report_database: bool = True
    report_frontend: bool = True
    max_per_hour: int = 5
    dedup_window_seconds: float = 3600.0
    dry_run: bool = False
    labels: tuple[str, ...] = ("bug",)
    specs_dir: Path | None = None
    target: str = "github"
    scrum_url: str = ""
    scrum_token: str = ""


@dataclass(slots=True)
class IssueEvent:
    """Normalized error event eligible for opt-in GitHub issue reporting."""

    category: str  # "backend" | "database" | "frontend" | "bot"
    error_type: str
    message: str
    stack_trace: str = ""
    context: dict[str, Any] = field(default_factory=dict)


@dataclass(slots=True)
class IssueResult:
    """Outcome of previewing or submitting an ``IssueEvent``."""

    status: str  # "disabled" | "filtered" | "deduplicated" | "rate_limited" | "preview" | "submitted" | "error"
    fingerprint: str
    title: str
    body: str
    issue_url: str | None = None
    reason: str | None = None
    issue_key: str | None = None
    target: str = "github"


_LEAK_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("private_key", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
    (
        "github_token",
        re.compile(
            r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b|\bgithub_pat_[A-Za-z0-9_]{20,255}\b"
        ),
    ),
    (
        "jwt",
        re.compile(
            r"\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"
        ),
    ),
    (
        "api_token",
        re.compile(
            r"\b(?:sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16})\b"
        ),
    ),
    (
        "private_domain",
        re.compile(
            r"\b[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\.[a-zA-Z0-9-]+)*\.(?:tailnet\.[a-zA-Z0-9.-]+|ts\.net|local|lan|home\.arpa|internal|fritz\.box)\b",
            re.IGNORECASE,
        ),
    ),
    (
        "tailscale_ip",
        re.compile(r"\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3}\b"),
    ),
    ("email", re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")),
)


def _http_error_detail(exc: urllib.error.HTTPError) -> str:
    raw = ""
    try:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        parsed = json.loads(raw) if raw.strip() else {}
        if isinstance(parsed, dict) and parsed.get("message"):
            return f"HTTP {exc.code}: {parsed['message']}"
    except OSError, json.JSONDecodeError:
        raw = raw[:180]
    return f"HTTP {exc.code}: {raw.strip()[:180] or exc.reason}"


class SharedSpecBundle:
    """Compiled regex rules loaded from ``shared/issue-reporter/*.json``."""

    def __init__(self, specs_dir: Path | None = None) -> None:
        base = Path(specs_dir) if specs_dir is not None else _DEFAULT_SPECS_DIR
        redactor = self._load_json(base / "redactor-rules.json")
        filters = self._load_json(base / "error-filters.json")
        dedup = self._load_json(base / "dedup-spec.json")
        conventions = self._load_json(base / "template-conventions.json")

        self.scrubbers: list[tuple[re.Pattern[str], str]] = []
        for rule in redactor.get("scrubbers", []):
            flags = re.IGNORECASE if rule.get("ignore_case") else 0
            self.scrubbers.append(
                (
                    re.compile(rule["pattern"], flags),
                    _py_replacement(rule["replacement"]),
                )
            )

        self.noise_patterns: list[tuple[str, re.Pattern[str]]] = []
        for group_name, patterns in filters.items():
            if group_name in {"$schema", "version"} or not isinstance(patterns, list):
                continue
            for pat in patterns:
                self.noise_patterns.append((group_name, re.compile(pat, re.IGNORECASE)))

        self.volatile_patterns: list[tuple[re.Pattern[str], str]] = []
        for vp in dedup.get("volatile_patterns", []):
            flags = re.IGNORECASE if vp.get("ignore_case") else 0
            self.volatile_patterns.append(
                (re.compile(vp["pattern"], flags), _py_replacement(vp["replacement"]))
            )

        self.max_headline_length: int = int(conventions.get("max_headline_length", 86))
        noise_prefix = conventions.get("title_noise_prefix_pattern", "")
        self.title_noise_prefix_re: re.Pattern[str] | None = (
            re.compile(noise_prefix, re.IGNORECASE) if noise_prefix else None
        )
        self.redaction_disclosure: str = str(
            conventions.get(
                "redaction_disclosure",
                "All credentials, tokens, hosts, and personal identifiers were redacted prior to submission.",
            )
        )

    @staticmethod
    def _load_json(path: Path) -> dict[str, Any]:
        if not path.is_file():
            return {}
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}


class GitHubIssueReporter:
    """Thread-safe opt-in issue reporter with redaction, filtering, dedup & rate limiting."""

    def __init__(self, config: IssueReporterConfig | None = None) -> None:
        self.config = config or IssueReporterConfig()
        self._specs = SharedSpecBundle(self.config.specs_dir)
        self._lock = threading.Lock()
        self._seen: dict[str, float] = {}
        self._sent_timestamps: list[float] = []
        self._issues_cache = OpenIssuesCache(app_name=self.config.app_name)

    def list_open_issues(
        self,
        repo: str | None = None,
        token: str | None = None,
        limit: int = 30,
        labels: tuple[str, ...] | None = None,
        force: bool = False,
        now: float | None = None,
    ) -> dict[str, Any]:
        """Return ETag-cached open GitHub issues (PRs excluded)."""
        return self._issues_cache.fetch(
            repo or self.config.repo,
            token=token if token is not None else self.config.token,
            limit=limit,
            labels=labels,
            force=force,
            redact_fn=self.redact_text,
            now=now,
        )

    def redact_text(self, text: str) -> str:
        """Apply all SharedSpecs privacy/secret scrubbers to arbitrary text."""
        out = text or ""
        for pat, repl in self._specs.scrubbers:
            out = pat.sub(repl, out)
        return out

    def verify_no_leaks(self, title: str, body: str) -> tuple[bool, list[str]]:
        """Post-redaction leak guard matching ha-sentinel invariants."""
        blob = f"{title}\n{body}"
        reasons = [name for name, pat in _LEAK_PATTERNS if pat.search(blob)]
        return (len(reasons) == 0), reasons

    def search_open_duplicate(
        self,
        repo: str,
        token: str,
        fingerprint: str,
    ) -> dict[str, Any] | None:
        """Look up an existing open issue carrying the same fingerprint marker."""
        if not repo or not token or not fingerprint:
            return None
        from urllib.parse import quote

        query = quote(f'repo:{repo} is:issue is:open "fingerprint: {fingerprint}"')
        url = f"https://api.github.com/search/issues?q={query}&per_page=1"
        req = urllib.request.Request(
            url,
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {token}",
                "User-Agent": f"faserf-issue-reporter/{self.config.app_name}",
            },
            method="GET",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            items = data.get("items") or []
            return items[0] if items and isinstance(items[0], dict) else None
        except urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError:
            return None

    def post_duplicate_comment(
        self,
        repo: str,
        token: str,
        issue_number: int,
        comment: str,
        fingerprint: str,
    ) -> IssueResult:
        """Post a redacted occurrence comment onto an existing open duplicate issue."""
        safe_comment = self.redact_text(comment)[:2000]
        ok, reasons = self.verify_no_leaks("", safe_comment)
        if not ok:
            return IssueResult(
                status="error",
                fingerprint=fingerprint,
                title=f"Issue #{issue_number}",
                body=safe_comment,
                reason=f"leak_guard_blocked:{','.join(reasons)}",
            )
        url = f"https://api.github.com/repos/{repo}/issues/{issue_number}/comments"
        req = urllib.request.Request(
            url,
            data=json.dumps({"body": safe_comment}).encode("utf-8"),
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {token}",
                "Content-Type": "application/json",
                "User-Agent": f"faserf-issue-reporter/{self.config.app_name}",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            return IssueResult(
                status="submitted",
                fingerprint=fingerprint,
                title=f"Comment on #{issue_number}",
                body=safe_comment,
                issue_url=str(data.get("html_url") or ""),
            )
        except urllib.error.HTTPError as exc:
            return IssueResult(
                status="error",
                fingerprint=fingerprint,
                title=f"Comment on #{issue_number}",
                body=safe_comment,
                reason=self.redact_text(_http_error_detail(exc)),
            )
        except (
            urllib.error.URLError,
            TimeoutError,
            OSError,
            json.JSONDecodeError,
        ) as exc:
            return IssueResult(
                status="error",
                fingerprint=fingerprint,
                title=f"Comment on #{issue_number}",
                body=safe_comment,
                reason=self.redact_text(str(exc)),
            )

    def match_noise_filter(self, error_type: str, message: str) -> str | None:
        """Return matching noise category from ``error-filters.json``, or None."""
        blob = f"{error_type}: {message}"
        for group_name, pat in self._specs.noise_patterns:
            if pat.search(blob):
                return group_name
        return None

    def compute_fingerprint(self, event: IssueEvent) -> str:
        """Build a stable SHA-256 fingerprint across volatile tokens."""
        normalized = self.redact_text(
            f"{event.category}|{event.error_type}|{event.message}"
        )
        for pat, repl in self._specs.volatile_patterns:
            normalized = pat.sub(repl, normalized)
        top_frame = ""
        for line in (event.stack_trace or "").splitlines():
            stripped = line.strip()
            if stripped.startswith("File ") or stripped.startswith("at "):
                top_frame = self.redact_text(stripped)[:160]
        payload = f"{normalized.strip()}|{top_frame}"
        return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:16]

    def _category_enabled(self, category: str) -> bool:
        cat = category.lower()
        if cat == "frontend":
            return self.config.report_frontend
        if cat in {"database", "db"}:
            return self.config.report_database
        return self.config.report_backend

    def _build_title_and_body(
        self, event: IssueEvent, fingerprint: str
    ) -> tuple[str, str]:
        raw_msg = self.redact_text(event.message).replace("\n", " ").strip()
        if self._specs.title_noise_prefix_re is not None:
            raw_msg = self._specs.title_noise_prefix_re.sub("", raw_msg).strip()
        prefix = f"[{event.category}] {event.error_type}: "
        budget = max(16, self._specs.max_headline_length - len(prefix))
        headline = raw_msg[:budget] + ("…" if len(raw_msg) > budget else "")
        title = f"{prefix}{headline}"

        redacted_stack = self.redact_text(event.stack_trace)[:4000]
        redacted_ctx = self.redact_text(
            json.dumps(event.context, default=str, ensure_ascii=False)
        )[:1200]
        body_lines = [
            f"<!-- fingerprint: {fingerprint} -->",
            f"**App:** `{self.config.app_name}` (`{self.config.app_version}`)",
            f"**Category:** `{event.category}`",
            f"**Error:** `{event.error_type}`",
            f"**Fingerprint:** `{fingerprint}`",
            "",
            "### Message",
            "```text",
            self.redact_text(event.message)[:1500],
            "```",
        ]
        if redacted_stack:
            body_lines.extend(["", "### Stack Trace", "```text", redacted_stack, "```"])
        if event.context:
            body_lines.extend(["", "### Context", "```json", redacted_ctx, "```"])
        body_lines.extend(["", f"> {self._specs.redaction_disclosure}"])
        return title, "\n".join(body_lines)

    def preview_issue(self, event: IssueEvent) -> IssueResult:
        """Render the exact redacted GitHub issue payload without any network call."""
        fp = self.compute_fingerprint(event)
        title, body = self._build_title_and_body(event, fp)
        return IssueResult(status="preview", fingerprint=fp, title=title, body=body)

    def submit_issue(
        self,
        event: IssueEvent,
        *,
        now: float | None = None,
        force_manual: bool = False,
        token_override: str | None = None,
    ) -> IssueResult:
        """Submit a redacted issue; comments on existing open duplicates instead of duplicating."""
        ts = time.monotonic() if now is None else now
        fp = self.compute_fingerprint(event)
        title, body = self._build_title_and_body(event, fp)
        active_token = (
            token_override if token_override is not None else self.config.token
        ).strip()

        if not self.config.enabled and not force_manual:
            return IssueResult(
                "disabled",
                fp,
                title,
                body,
                reason="Opt-in GitHub issue reporting is disabled.",
            )
        if not force_manual and not self._category_enabled(event.category):
            return IssueResult(
                "disabled",
                fp,
                title,
                body,
                reason=f"Category '{event.category}' reporting is disabled.",
            )
        noise_cat = self.match_noise_filter(event.error_type, event.message)
        if not force_manual and noise_cat is not None:
            return IssueResult(
                "filtered",
                fp,
                title,
                body,
                reason=f"Matched noise filter category '{noise_cat}'.",
            )

        with self._lock:
            cutoff_dedup = ts - self.config.dedup_window_seconds
            self._seen = {k: v for k, v in self._seen.items() if v >= cutoff_dedup}
            if fp in self._seen:
                return IssueResult(
                    "deduplicated",
                    fp,
                    title,
                    body,
                    reason="Duplicate fingerprint within dedup window.",
                )
            cutoff_rate = ts - 3600.0
            self._sent_timestamps = [
                t for t in self._sent_timestamps if t >= cutoff_rate
            ]
            if len(self._sent_timestamps) >= self.config.max_per_hour:
                return IssueResult(
                    "rate_limited",
                    fp,
                    title,
                    body,
                    reason=f"Hourly limit ({self.config.max_per_hour}/h) reached.",
                )
            self._seen[fp] = ts
            self._sent_timestamps.append(ts)

        safe, reasons = self.verify_no_leaks(title, body)
        if not safe:
            return IssueResult(
                "error",
                fp,
                title,
                body,
                reason=f"leak_guard_blocked:{','.join(reasons)}",
            )

        report_target = str(self.config.target or "github").strip().lower()
        if report_target not in ("github", "scrum", "both"):
            report_target = "github"

        if self.config.dry_run:
            return IssueResult(
                "preview", fp, title, body, reason="Dry-run mode.", target=report_target
            )

        scrum_key: str | None = None
        scrum_url: str | None = None
        if report_target in ("scrum", "both"):
            s_base = str(self.config.scrum_url or "").strip().rstrip("/")
            if s_base:
                s_headers = {
                    "Content-Type": "application/json",
                    "Accept": "application/json",
                    "User-Agent": f"faserf-issue-reporter/{self.config.app_name}",
                }
                if self.config.scrum_token:
                    s_headers["Authorization"] = (
                        f"Bearer {self.config.scrum_token.strip()}"
                    )
                s_payload = json.dumps(
                    {
                        "repo": self.config.repo,
                        "title": title,
                        "body": body,
                        "labels": list(self.config.labels),
                        "fingerprint": fp,
                        "severity": str(event.context.get("severity") or "error"),
                        "source_app": self.config.app_name,
                        "app_version": self.config.app_version,
                        "environment": dict(event.context or {}),
                    }
                ).encode("utf-8")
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
                    scrum_url = (
                        str(sd.get("scrum_url") or sd.get("issue_url") or "") or None
                    )
                except (
                    urllib.error.HTTPError,
                    urllib.error.URLError,
                    TimeoutError,
                    json.JSONDecodeError,
                ) as exc:
                    if report_target == "scrum":
                        return IssueResult(
                            "error",
                            fp,
                            title,
                            body,
                            reason=self.redact_text(str(exc)),
                            target="scrum",
                        )
                if report_target == "scrum":
                    return (
                        IssueResult(
                            "submitted",
                            fp,
                            title,
                            body,
                            issue_url=scrum_url,
                            issue_key=scrum_key,
                            target="scrum",
                        )
                        if scrum_key
                        else IssueResult(
                            "preview",
                            fp,
                            title,
                            body,
                            reason="Missing scrum_url.",
                            target="scrum",
                        )
                    )
            elif report_target == "scrum":
                return IssueResult(
                    "preview",
                    fp,
                    title,
                    body,
                    reason="Missing scrum_url.",
                    target="scrum",
                )

        if not self.config.repo or not active_token:
            return IssueResult(
                "preview",
                fp,
                title,
                body,
                issue_url=scrum_url,
                reason="Missing repo/token.",
                issue_key=scrum_key,
                target=report_target,
            )

        existing = self.search_open_duplicate(self.config.repo, active_token, fp)
        if existing and existing.get("number"):
            comment = (
                f"Occurrence reported again from `{self.config.app_name}` (`{self.config.app_version}`):\n\n"
                f"{body}"
            )
            res = self.post_duplicate_comment(
                self.config.repo, active_token, int(existing["number"]), comment, fp
            )
            res.issue_key = scrum_key
            res.target = report_target
            return res

        url = f"https://api.github.com/repos/{self.config.repo}/issues"
        payload = json.dumps(
            {"title": title, "body": body, "labels": list(self.config.labels)}
        ).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=payload,
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {active_token}",
                "Content-Type": "application/json",
                "User-Agent": f"faserf-issue-reporter/{self.config.app_name}",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                resp_data = json.loads(resp.read().decode("utf-8"))
                return IssueResult(
                    status="submitted",
                    fingerprint=fp,
                    title=title,
                    body=body,
                    issue_url=str(resp_data.get("html_url") or ""),
                    issue_key=scrum_key,
                    target=report_target,
                )
        except urllib.error.HTTPError as exc:
            return IssueResult(
                "error",
                fp,
                title,
                body,
                reason=self.redact_text(_http_error_detail(exc)),
                issue_key=scrum_key,
                target=report_target,
            )
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
            return IssueResult(
                "error",
                fp,
                title,
                body,
                reason=self.redact_text(str(exc)),
                issue_key=scrum_key,
                target=report_target,
            )
