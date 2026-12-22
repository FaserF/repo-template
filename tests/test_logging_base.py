"""Unit tests for faserf_ha_templates.logging_base."""

from __future__ import annotations

import importlib.util
import logging
import sys
from pathlib import Path
from types import SimpleNamespace

_ROOT = Path(__file__).resolve().parents[1]
_MOD_PATH = (
    _ROOT
    / "packages"
    / "faserf-ha-templates"
    / "src"
    / "faserf_ha_templates"
    / "logging_base.py"
)


def _load_logging_base():
    spec = importlib.util.spec_from_file_location("test_logging_base_mod", _MOD_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["test_logging_base_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


lb = _load_logging_base()


def test_parse_log_level_variants() -> None:
    assert lb.parse_log_level("DEBUG") == ("debug", logging.DEBUG)
    assert lb.parse_log_level("warn") == ("warning", logging.WARNING)
    assert lb.parse_log_level("invalid", default="error") == ("error", logging.ERROR)


def test_load_log_config_precedence() -> None:
    entry = SimpleNamespace(
        options={"log_level": "debug", "enable_frontend_log_forwarding": False},
        data={"log_level": "warning", "enable_frontend_log_forwarding": True},
    )
    cfg = lb.load_log_config(entry)
    assert cfg.level_name == "debug"
    assert cfg.level == logging.DEBUG
    assert cfg.enable_frontend_log_forwarding is False

    data_only = SimpleNamespace(options={}, data={"log_level": "error"})
    assert lb.load_log_config(data_only).level == logging.ERROR
    assert lb.load_log_config(None).level == logging.INFO


def test_secret_redacting_filter_scrubs_tokens_and_pii() -> None:
    redactor = lb.SecretRedactingFilter()
    raw = (
        "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abc123def456 "
        "password=supersecret email=alice@example.com ip=192.168.1.42 "
        "url=https://user:pass123@example.org/hook"
    )
    cleaned = redactor.redact(raw)
    assert "supersecret" not in cleaned
    assert "alice@example.com" not in cleaned
    assert "192.168.1.42" not in cleaned
    assert "pass123" not in cleaned
    assert "[REDACTED_EMAIL]" in cleaned
    assert "[REDACTED_IP]" in cleaned
    assert "[REDACTED_CRED]@" in cleaned


def test_setup_integration_logging_idempotent_and_ring_buffer() -> None:
    name = "custom_components.test_unified_log"
    logger = logging.getLogger(name)
    logger.handlers.clear()
    logger.filters.clear()

    entry = SimpleNamespace(options={"log_level": "debug"}, data={})
    l1, b1, f1 = lb.setup_integration_logging(
        "test_unified_log", entry, logger=logger, buffer_size=20
    )
    l2, b2, f2 = lb.setup_integration_logging(
        "test_unified_log", entry, logger=logger, buffer_size=20
    )
    assert l1 is l2
    assert b1 is b2
    assert f1 is f2
    assert l1.level == logging.DEBUG

    l1.warning(
        "token=abc123secret failed", extra={"origin": "frontend", "trace_id": "tr-1"}
    )
    l1.info("backend ready")

    all_entries = b1.query(limit=10)
    assert len(all_entries) == 2
    assert "abc123secret" not in all_entries[0]["message"]
    assert all_entries[0]["origin"] == "frontend"
    assert all_entries[0]["trace_id"] == "tr-1"

    fe_only = b1.query(origin="frontend")
    assert len(fe_only) == 1
    assert b1.query(level="info")[0]["message"] == "backend ready"

    lb.apply_log_level_from_entry(
        l1, SimpleNamespace(options={"log_level": "error"}, data={})
    )
    assert l1.level == logging.ERROR


def test_mirror_matches_package() -> None:
    mirror = _ROOT / "templates" / "ha-integration" / "logging_base.py"
    assert mirror.read_text(encoding="utf-8") == _MOD_PATH.read_text(encoding="utf-8")
