"""Shared hub runtime primitives for @FaserF services."""

from .action_receipts import (
    ActionReceiptLedger,
    RollbackFn,
    read_jsonl_tail,
    sign_receipt,
    verify_receipt_signature,
)
from .automation_graph import (
    find_entry_nodes,
    safe_xml_fromstring,
    validate_flow_graph,
)
from .notify_failover_core import (
    NotifyFailoverOutbox,
    TtlDedupCache,
)
from .plugin_hub import PluginHubService
from .voice_talker_core import (
    HEAVY_WORK_RE,
    classify_needs_background_worker,
    sanitize_text_for_speech,
)

__all__ = [
    "HEAVY_WORK_RE",
    "ActionReceiptLedger",
    "NotifyFailoverOutbox",
    "PluginHubService",
    "RollbackFn",
    "TtlDedupCache",
    "classify_needs_background_worker",
    "find_entry_nodes",
    "read_jsonl_tail",
    "safe_xml_fromstring",
    "sanitize_text_for_speech",
    "sign_receipt",
    "validate_flow_graph",
    "verify_receipt_signature",
]
