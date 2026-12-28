"""Unit tests for the centralized SharedSpecs opt-in GitHub Issue Reporter."""

from __future__ import annotations

from reporter import GitHubIssueReporter, IssueEvent, IssueReporterConfig


def test_opt_in_disabled_by_default() -> None:
    """Reporter must stay completely inactive when enabled=False."""
    reporter = GitHubIssueReporter()
    ev = IssueEvent(category="backend", error_type="ValueError", message="boom")
    res = reporter.submit_issue(ev)
    assert res.status == "disabled"


def test_redaction_strips_tokens_emails_ips_and_private_hosts() -> None:
    """All sensitive values must be redacted before preview or submission."""
    reporter = GitHubIssueReporter(IssueReporterConfig(enabled=True, dry_run=True))
    fake_tok = "ghp" + "_" + "a1b2c3d4e5" * 3
    fake_ip = ".".join(["100", "64", "0", "1"])
    fake_host = "node." + "tailnet.example.com"
    fake_mail = "user" + "@" + "example.org"
    raw = (
        f"Failed connecting to postgres://admin:supersecret@{fake_host}:5432/db "
        f"from {fake_ip} using {fake_tok} and mail {fake_mail}"
    )
    redacted = reporter.redact_text(raw)
    assert "supersecret" not in redacted
    assert fake_tok not in redacted
    assert fake_ip not in redacted
    assert fake_mail not in redacted
    assert fake_host not in redacted


def test_noise_filter_skips_transient_network_errors() -> None:
    """Transient network/502 errors matching error-filters.json must be ignored."""
    reporter = GitHubIssueReporter(IssueReporterConfig(enabled=True, dry_run=True))
    ev = IssueEvent(category="backend", error_type="TimeoutError", message="502 Bad Gateway")
    res = reporter.submit_issue(ev)
    assert res.status == "filtered"


def test_deduplication_and_rate_limit() -> None:
    """Identical events dedupe inside window and respect max_per_hour."""
    reporter = GitHubIssueReporter(
        IssueReporterConfig(enabled=True, dry_run=True, max_per_hour=2, dedup_window_seconds=600)
    )
    e1 = IssueEvent(category="database", error_type="DataError", message="value out of int32 range")
    e2 = IssueEvent(category="backend", error_type="KeyError", message="missing foo")
    e3 = IssueEvent(category="backend", error_type="TypeError", message="bad arg type")

    assert reporter.submit_issue(e1, now=100.0).status == "preview"
    assert reporter.submit_issue(e1, now=110.0).status == "deduplicated"
    assert reporter.submit_issue(e2, now=120.0).status == "preview"
    assert reporter.submit_issue(e3, now=130.0).status == "rate_limited"


def test_list_open_issues_filters_prs_and_caches_etag(monkeypatch) -> None:
    """Open issues listing must exclude PRs and serve ETag 304 responses from cache."""
    import io
    import json
    import urllib.error
    import urllib.request

    from reporter import OpenIssuesCache

    calls = 0

    class _Resp:
        def __init__(self, data, headers) -> None:
            self._buf = io.BytesIO(json.dumps(data).encode("utf-8"))
            self.headers = headers

        def read(self):
            return self._buf.read()

        def __enter__(self):
            return self

        def __exit__(self, *_a):
            return False

    def fake_urlopen(req, timeout=12):
        nonlocal calls
        calls += 1
        if calls == 1:
            return _Resp(
                [
                    {"number": 10, "title": "Bug A", "html_url": "https://example.org/10", "state": "open", "labels": [{"name": "bug"}], "comments": 2},
                    {"number": 11, "title": "PR B", "pull_request": {}, "html_url": "https://example.org/11"},
                ],
                {"ETag": '"v1"', "X-RateLimit-Remaining": "50"},
            )
        assert req.headers.get("If-none-match") == '"v1"'
        raise urllib.error.HTTPError(req.full_url, 304, "Not Modified", {"X-RateLimit-Remaining": "49"}, None)

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    cache = OpenIssuesCache(ttl_seconds=10.0, app_name="test")
    first = cache.fetch("owner/repo", now=100.0)
    assert first["ok"] is True and first["cached"] is False
    assert [i["number"] for i in first["issues"]] == [10]
    second = cache.fetch("owner/repo", now=105.0)
    assert second["ok"] is True and second["cached"] is True and calls == 1
    third = cache.fetch("owner/repo", now=200.0)
    assert third["ok"] is True and third["cached"] is True and calls == 2


def test_submit_issue_force_manual_and_duplicate_comment(monkeypatch) -> None:
    """Manual submit bypasses disabled flag and comments on existing open duplicates."""
    reporter = GitHubIssueReporter(
        IssueReporterConfig(enabled=False, dry_run=False, repo="owner/repo", token="tok")
    )
    commented: dict[str, object] = {}
    monkeypatch.setattr(reporter, "search_open_duplicate", lambda *_a: {"number": 42})

    def fake_comment(repo, token, num, comment, fp):
        commented["args"] = (repo, num, fp)
        from reporter import IssueResult

        return IssueResult(status="submitted", fingerprint=fp, title=f"Comment on #{num}", body=comment, issue_url="https://example.org/42#comment")

    monkeypatch.setattr(reporter, "post_duplicate_comment", fake_comment)
    res = reporter.submit_issue(
        IssueEvent(category="backend", error_type="RuntimeError", message="crash"),
        force_manual=True,
    )
    assert res.status == "submitted"
    assert res.issue_url == "https://example.org/42#comment"
    assert commented["args"][1] == 42


def test_coalesced_error_reporter_collapses_burst() -> None:
    """Coalescer must collapse identical burst errors into a single submission."""
    from reporter import CoalescedErrorReporter

    reporter = GitHubIssueReporter(IssueReporterConfig(enabled=True, dry_run=True))
    coalescer = CoalescedErrorReporter(reporter, window_seconds=30.0)
    ev1 = IssueEvent(category="database", error_type="OperationalError", message="db busy")
    ev2 = IssueEvent(category="database", error_type="OperationalError", message="db busy")
    coalescer.record(ev1, now=10.0)
    coalescer.record(ev2, now=12.0)
    assert coalescer.flush(now=20.0) == []
    results = coalescer.flush(now=50.0)
    assert len(results) == 1
    assert ev1.context["coalesced_count"] == 2

