"""Unit tests for faserf_ha_templates.scraping_base."""

from __future__ import annotations

import sys
from datetime import date, datetime
from pathlib import Path

import pytest

sys.path.insert(
    0,
    str(
        Path(__file__).resolve().parent.parent
        / "packages"
        / "faserf-ha-templates"
        / "src"
    ),
)

from faserf_ha_templates.scraping_base import (
    CooldownGuard,
    ScrapingParseError,
    compute_backoff_seconds,
    extract_form_fields,
    format_data_volume,
    format_data_volume_detailed,
    generate_totp_code,
    is_night_quiet_window,
    is_valid_totp_secret,
    parse_data_size_mb,
    parse_date,
    parse_eur_amount,
    parse_german_number,
    rewrite_css_paths,
    rewrite_html_paths,
    validate_proxy_token,
)


def test_localized_parsers() -> None:
    assert parse_german_number("1.234,56") == 1234.56
    assert parse_data_size_mb("3,00 GB") == 3072.0
    assert parse_data_size_mb("431,00 MB") == 431.0
    assert format_data_volume(3072.0) == (3, "GB")
    assert format_data_volume(431.0) == (0.42, "GB")
    assert format_data_volume(42.56) == (42.6, "MB")
    assert format_data_volume_detailed(2641.0) == "2.58 GB (2641.0 MB)"
    assert parse_eur_amount("1.234,50 EUR") == 1234.5
    assert parse_eur_amount("-2,50 €") == -2.5
    assert parse_date("31.12.2024") == date(2024, 12, 31)
    assert parse_date("2024-12-15") == date(2024, 12, 15)


def test_extract_form_fields() -> None:
    html = (
        '<form id="login" action="/auth/check">'
        '<input type="hidden" name="_token" value="abc">'
        '<input type="text" name="user" value="">'
        "</form>"
    )
    action, fields = extract_form_fields(html, form_id="login")
    assert action == "/auth/check"
    assert fields == {"_token": "abc", "user": ""}
    with pytest.raises(ScrapingParseError):
        extract_form_fields("<p>no form</p>", form_id="missing")


def test_proxy_rewriting_and_token_validation() -> None:
    html = b'<a href="/start">Start</a><img src="/a.png"><a href="https://x.de">X</a>'
    out = rewrite_html_paths(html, "/api/my/proxy/t1")
    assert b'href="/api/my/proxy/t1/start"' in out
    assert b'src="/api/my/proxy/t1/a.png"' in out
    assert b'href="https://x.de"' in out

    css = b"body{background:url(/bg.png)}"
    assert b"url(/api/my/proxy/t1/bg.png)" in rewrite_css_paths(css, "/api/my/proxy/t1")
    assert validate_proxy_token("abc", "abc") is True
    assert validate_proxy_token("abc", "xyz") is False
    assert validate_proxy_token("abc", None) is False


def test_anti_ban_helpers() -> None:
    assert is_night_quiet_window(datetime(2026, 1, 1, 23, 30)) is True
    assert is_night_quiet_window(datetime(2026, 1, 1, 5, 59)) is True
    assert is_night_quiet_window(datetime(2026, 1, 1, 12, 0)) is False
    assert compute_backoff_seconds(0) == 0
    assert compute_backoff_seconds(1) == 900
    assert compute_backoff_seconds(10) == 21600

    guard = CooldownGuard(cooldown_seconds=60)
    assert guard.try_acquire(now_monotonic=100.0) is True
    assert guard.try_acquire(now_monotonic=120.0) is False
    assert guard.try_acquire(now_monotonic=161.0) is True


def test_totp_rfc6238() -> None:
    secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    assert is_valid_totp_secret(secret) is True
    assert is_valid_totp_secret("123456") is False
    assert generate_totp_code(secret, for_time=59) == "287082"
