"""Unit tests for faserf-hub-core primitives."""

from __future__ import annotations

import xml.etree.ElementTree as ET
from pathlib import Path

import pytest
from faserf_hub_core import (
    ActionReceiptLedger,
    NotifyFailoverOutbox,
    TtlDedupCache,
    classify_needs_background_worker,
    find_entry_nodes,
    safe_xml_fromstring,
    sanitize_text_for_speech,
    validate_flow_graph,
)


def test_action_receipt_ledger_signs_and_verifies(tmp_path: Path) -> None:
    ledger = ActionReceiptLedger(tmp_path / "receipts.jsonl", b"test-secret", max_memory=10)
    r = ledger.record("ha.toggle", "Toggled light", previous_state={"entity_id": "light.desk", "state": "off"})
    assert ledger.verify(r) is True
    tampered = dict(r, action="ha.delete")
    assert ledger.verify(tampered) is False

    reloaded = ActionReceiptLedger(tmp_path / "receipts.jsonl", b"test-secret", max_memory=10)
    assert len(reloaded.load()) == 1
    assert reloaded.find(r["receipt_id"]) is not None


def test_automation_graph_xml_and_validation() -> None:
    root = safe_xml_fromstring("<flow><step id='1'/></flow>")
    assert root.tag == "flow"
    try:
        from defusedxml.common import DefusedXmlException

        xml_errors: tuple[type[Exception], ...] = (ET.ParseError, DefusedXmlException)
    except ImportError:
        xml_errors = (ET.ParseError,)
    with pytest.raises(xml_errors):
        safe_xml_fromstring("<!DOCTYPE lolz [<!ENTITY lol 'lol'>]><a/>")

    valid_flow = {"nodes": [{"id": "t1"}, {"id": "a1"}], "edges": [{"from": "t1", "to": "a1"}]}
    assert validate_flow_graph(valid_flow) == []
    assert find_entry_nodes(valid_flow) == ["t1"]

    bad_flow = {"nodes": [{"id": "t1"}, {"id": "t1"}], "edges": [{"from": "t1", "to": "missing"}]}
    errs = validate_flow_graph(bad_flow)
    assert any("duplicate" in e for e in errs)
    assert any("unknown node" in e for e in errs)


def test_voice_talker_classifier_and_speech_sanitizer() -> None:
    assert classify_needs_background_worker("Implementiere ein neues Feature") is True
    assert classify_needs_background_worker("Wie spät ist es?") is False
    assert classify_needs_background_worker("a" * 225) is True
    assert sanitize_text_for_speech("Check [docs](https://example.com) ```code``` **now**") == "Check docs now"


def test_notify_failover_outbox_and_dedup(tmp_path: Path) -> None:
    dedup = TtlDedupCache(default_ttl_s=10.0)
    assert dedup.seen_recently("k1", now=100.0) is False
    assert dedup.seen_recently("k1", now=105.0) is True
    assert dedup.seen_recently("k1", now=115.0) is False

    outbox = NotifyFailoverOutbox(tmp_path / "outbox.db")
    eid = outbox.enqueue("sendMessage", {"text": "hi"}, error="timeout", delay_sec=5.0, now=1000.0)
    assert eid > 0
    assert len(outbox.list_entries()) == 1
    assert outbox.list_due(now=1001.0) == []
    due = outbox.list_due(now=1006.0)
    assert len(due) == 1
    next_at = outbox.reschedule(eid, 1, "still down", now=1006.0)
    assert next_at > 1006.0
    outbox.mark_delivered(eid)
    assert outbox.list_entries() == []
