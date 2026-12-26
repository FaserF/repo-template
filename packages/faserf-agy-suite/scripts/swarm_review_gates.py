"""Decision-gate classifier for grill-critical /swarm-review mode."""

from __future__ import annotations

from typing import Any

_CRITICAL_KEYWORDS = (
    "initial:",
    "state-wipe",
    "entity_id",
    "rename",
    "restart",
    "trusted_networks",
    "auth",
    "webhook",
    "live-drift",
    "only_on_live",
    "content_drifted",
    "secret",
    "redacted",
    "shell_command",
    "allow_live_restart",
)

_SAFE_KEYWORDS = (
    "broken relative link",
    "missing timeout-minutes",
    "missing concurrency",
    "outdated action version",
    "unpinned action",
    "missing agents.md",
    "missing ha-marketplace:exclude",
    "trailing",
    "unused",
    "not_from:",
    "strptime",
)


def classify_signal(pillar: str, hit: str) -> str:
    """Classify a single pre-scan signal as 'critical_decision' or 'safe_autofix'."""
    low = hit.lower()
    if pillar in ("ha-live-ops", "ha-integration-live-ops", "jellyfin-live-ops", "android-live-ops"):
        if any(tok in low for tok in _CRITICAL_KEYWORDS):
            return "critical_decision"
    if any(tok in low for tok in _CRITICAL_KEYWORDS):
        return "critical_decision"
    if any(tok in low for tok in _SAFE_KEYWORDS):
        return "safe_autofix"
    if pillar in ("docs-readme", "ci-tests-coverage"):
        return "safe_autofix"
    return "critical_decision" if "behavior" in low or "threshold" in low or "mode:" in low else "safe_autofix"


def build_decision_gate(signals: dict[str, dict[str, Any]], mode: str) -> dict[str, Any]:
    """Build grill-critical classification summary for ask_question gating."""
    critical: list[dict[str, str]] = []
    safe: list[dict[str, str]] = []
    for pillar, payload in (signals or {}).items():
        for hit in (payload or {}).get("hits") or ():
            bucket = classify_signal(pillar, str(hit))
            entry = {"pillar": pillar, "signal": str(hit), "bucket": bucket}
            if bucket == "critical_decision":
                critical.append(entry)
            else:
                safe.append(entry)
    return {
        "mode": mode,
        "requires_grill_me": mode == "grill-critical" and bool(critical),
        "critical_count": len(critical),
        "safe_autofix_count": len(safe),
        "critical_decisions": critical[:40],
        "safe_autofixes": safe[:40],
        "instruction": (
            "Gate every item in critical_decisions via ask_question (/grill-me) before launching Phase 3 fixers."
            if mode == "grill-critical"
            else "Standard mode; review critical_decisions manually if modifying live systems or state."
        ),
    }
