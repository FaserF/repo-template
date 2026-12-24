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
