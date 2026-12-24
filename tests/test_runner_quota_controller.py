"""Unit tests for scripts/runner_quota_controller.py."""

from __future__ import annotations

import datetime as dt

from scripts import runner_quota_controller as rqc


def test_parse_legacy_billing_payload() -> None:
    snap = rqc.parse_legacy_billing_payload(
        {
            "included_minutes": 2000,
            "total_minutes_used": 1850,
            "total_paid_minutes_used": 0,
        }
    )
    assert snap.source == "billing_api"
    assert snap.remaining_minutes == 150.0
    assert snap.remaining_pct == 7.5


def test_parse_enhanced_billing_payload() -> None:
    snap = rqc.parse_enhanced_billing_payload(
        {
            "usageItems": [
                {"product": "actions", "unitType": "Minutes", "quantity": 400},
                {"product": "packages", "unitType": "Gigabytes", "quantity": 10},
            ]
        },
        default_included=2000.0,
    )
    assert snap.source == "enhanced_billing_api"
    assert snap.remaining_minutes == 1600.0
    assert snap.remaining_pct == 80.0


def test_decide_runner_state_hysteresis() -> None:
    # Low percentage (<10%) -> false
    low_pct = rqc.QuotaSnapshot("billing_api", 2000.0, 1850.0)
    assert (
        rqc.decide_runner_state(low_pct, billing_error_seen=False).use_github_runners
        is False
    )

    # Low absolute minutes (<200m even if pct >10%) -> false
    low_abs = rqc.QuotaSnapshot("billing_api", 1000.0, 820.0)
    assert (
        rqc.decide_runner_state(low_abs, billing_error_seen=False).use_github_runners
        is False
    )

    # Hold band (10-25% and >=200m) -> None (keep existing)
    hold = rqc.QuotaSnapshot("billing_api", 2000.0, 1600.0)
    assert (
        rqc.decide_runner_state(hold, billing_error_seen=False).use_github_runners
        is None
    )

    # Healthy (>25%) -> true
    healthy = rqc.QuotaSnapshot("billing_api", 2000.0, 500.0)
    assert (
        rqc.decide_runner_state(healthy, billing_error_seen=False).use_github_runners
        is True
    )

    # Billing error overrides even healthy quota
    assert (
        rqc.decide_runner_state(healthy, billing_error_seen=True).use_github_runners
        is False
    )

    # Manual override wins over everything
    assert (
        rqc.decide_runner_state(
            low_pct, billing_error_seen=True, force_state=True
        ).use_github_runners
        is True
    )


def test_decide_runner_state_fallback_without_billing_api() -> None:
    unavail = rqc.QuotaSnapshot("unavailable")
    assert (
        rqc.decide_runner_state(
            unavail, billing_error_seen=False, today=dt.date(2026, 12, 1)
        ).use_github_runners
        is True
    )
    assert (
        rqc.decide_runner_state(
            unavail, billing_error_seen=False, today=dt.date(2026, 12, 24)
        ).use_github_runners
        is None
    )


def test_is_billing_error_text() -> None:
    assert rqc.is_billing_error_text(
        "The job was not started because recent account payments have failed or your spending limit needs to be increased."
    )
    assert not rqc.is_billing_error_text("AssertionError: expected 1 == 2")


def test_repo_opt_out_parsing(monkeypatch) -> None:
    import base64

    content = base64.b64encode(b"runners:\n  auto_manage: false\n").decode("ascii")
    monkeypatch.setattr(rqc, "_gh_api_json", lambda _ep: {"content": content})
    assert rqc.is_repo_opted_out("FaserF/demo") is True

    content_on = base64.b64encode(b"runners:\n  auto_manage: true\n").decode("ascii")
    monkeypatch.setattr(rqc, "_gh_api_json", lambda _ep: {"content": content_on})
    assert rqc.is_repo_opted_out("FaserF/demo") is False
