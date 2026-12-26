"""Safety-critical tests for ApprovalLedger and Telegram callback_data limits."""

from __future__ import annotations

import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from aegisbot_bridge import render_approval_card  # noqa: E402
from unified_approvals import ApprovalLedger, is_destructive_prompt  # noqa: E402


def test_destructive_classifier() -> None:
    assert is_destructive_prompt("Run rm -rf /tmp/build") is True
    assert is_destructive_prompt("git push --force origin main") is True
    assert is_destructive_prompt("Deploy to production cluster") is True
    assert is_destructive_prompt("Wake fabian-pc for CUDA build") is True
    assert is_destructive_prompt("Custom risky keyword", extra_patterns=["nuke-it"]) is False
    assert is_destructive_prompt("Please nuke-it now", extra_patterns=["nuke-it"]) is True
    assert is_destructive_prompt("Should we use pytest or unittest for this helper?") is False


def test_safe_question_auto_replies_after_grace(tmp_path: Path) -> None:
    ledger = ApprovalLedger(tmp_path / "approvals.sqlite")
    try:
        rec, created = ledger.create_or_dedup(
            source="agy_question",
            dedup_key="safe-1",
            title="Formatting choice",
            prompt="Should I sort imports alphabetically?",
            auto_reply_minutes=20,
            idle_auto_reply_enabled=True,
            never_auto_approve_destructive=True,
            now_ts=1000.0,
        )
        assert created is True
        assert rec["destructive"] is False
        assert rec["auto_reply_at"] == 2200.0
        assert ledger.pop_due_safe_auto_replies(now_ts=2199.0) == []
        due = ledger.pop_due_safe_auto_replies(now_ts=2200.0)
        assert len(due) == 1
        assert due[0]["approval_id"] == rec["approval_id"]
    finally:
        ledger.close()


def test_destructive_and_gated_sources_never_auto_reply(tmp_path: Path) -> None:
    ledger = ApprovalLedger(tmp_path / "approvals.sqlite")
    try:
        cases = [
            ("agy_permission", "Should I sort imports?"),
            ("paseo_permission", "Continue with formatting?"),
            ("gaming_pc", "Looks totally benign"),
            ("guardian", "Simple confirmation"),
            ("agy_question", "Should I run rm -rf /var/lib/data?"),
            ("agy_question", "Ready to deploy to production?"),
        ]
        for idx, (src, prompt) in enumerate(cases):
            rec, _ = ledger.create_or_dedup(
                source=src,
                dedup_key=f"gate-{idx}",
                prompt=prompt,
                auto_reply_minutes=1,
                idle_auto_reply_enabled=True,
                never_auto_approve_destructive=False,  # Even if caller passes False, hard invariant blocks gated sources!
                now_ts=1000.0,
            )
            assert rec["destructive"] is True, f"{src}/{prompt} must be flagged destructive"
            assert rec["auto_reply_at"] is None, f"{src}/{prompt} must NEVER arm auto_reply_at"

        # Advance far into the future — ZERO items may be returned.
        assert ledger.pop_due_safe_auto_replies(now_ts=9999999.0) == []
    finally:
        ledger.close()


def test_dedup_expiry_and_callback_bytes(tmp_path: Path) -> None:
    ledger = ApprovalLedger(tmp_path / "approvals.sqlite")
    try:
        rec1, c1 = ledger.create_or_dedup(source="agy_question", dedup_key="dup-key", prompt="Use dark mode?", now_ts=100.0)
        rec2, c2 = ledger.create_or_dedup(source="agy_question", dedup_key="dup-key", prompt="Use dark mode?", now_ts=200.0)
        assert c1 is True and c2 is False
        assert rec1["approval_id"] == rec2["approval_id"]
        assert len(rec1["approval_id"]) == 10

        _t, _b, kb, _d = render_approval_card(rec1)
        for row in kb:
            for btn in row:
                assert len(btn["callback_data"].encode("utf-8")) <= 64

        expired = ledger.expire_stale(ttl_minutes=10, now_ts=100.0 + 11 * 60)
        assert expired == 1
        assert ledger.list_pending() == []
    finally:
        ledger.close()
