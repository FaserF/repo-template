"""Canonical zero-bloat 5-axis label taxonomy shared by GitHub and Cevlon Scrum."""

from __future__ import annotations

import json
import re
from typing import Any

__all__ = [
    "AREA_LABELS",
    "CANONICAL_LABELS",
    "FIXED_LABELS",
    "LABEL_METADATA",
    "PRIORITY_LABELS",
    "STATUS_LABELS",
    "TYPE_LABELS",
    "infer_area_labels",
    "is_canonical_label",
    "normalize_labels",
    "sanitize_labels",
    "set_exclusive_label",
    "severity_to_priority_label",
    "status_to_label",
]

TYPE_LABELS: frozenset[str] = frozenset(
    {"bug", "enhancement", "proposal", "security", "documentation", "dependencies", "breaking-change"}
)
PRIORITY_LABELS: frozenset[str] = frozenset({"priority:p0", "priority:p1"})
STATUS_LABELS: frozenset[str] = frozenset(
    {
        "status:needs-info",
        "status:ai-ready",
        "status:in-progress",
        "status:ai-blocked",
        "status:in-review",
    }
)
FIXED_LABELS: frozenset[str] = frozenset(
    {"fixed:dev", "fixed:beta", "fixed:rc", "fixed:stable"}
)
AREA_LABELS: frozenset[str] = frozenset(
    {"area:frontend", "area:backend", "area:android", "area:ci", "area:ha"}
)
CANONICAL_LABELS: frozenset[str] = (
    TYPE_LABELS | PRIORITY_LABELS | STATUS_LABELS | FIXED_LABELS | AREA_LABELS
)

LABEL_METADATA: dict[str, dict[str, str]] = {
    "bug": {"color": "d73a4a", "axis": "type", "description": "Something is broken or crashing"},
    "enhancement": {"color": "0e8a16", "axis": "type", "description": "New feature or improvement"},
    "proposal": {"color": "7057ff", "axis": "type", "description": "Architectural or complex feature proposal awaiting approval"},
    "security": {"color": "b60205", "axis": "type", "description": "Security vulnerability or hardening"},
    "documentation": {"color": "0075ca", "axis": "type", "description": "Documentation update or fix"},
    "dependencies": {"color": "0366d6", "axis": "type", "description": "Dependency or lockfile update"},
    "breaking-change": {"color": "e11d48", "axis": "type", "description": "Backwards-incompatible change"},
    "priority:p0": {"color": "b60205", "axis": "priority", "description": "Critical outage, crash, or security issue"},
    "priority:p1": {"color": "d93f0b", "axis": "priority", "description": "High-impact bug or regression"},
    "status:needs-info": {"color": "fbca04", "axis": "status", "description": "Waiting for info or repro steps"},
    "status:ai-ready": {"color": "1d76db", "axis": "status", "description": "Ready for autonomous AI pickup"},
    "status:in-progress": {"color": "5319e7", "axis": "status", "description": "Actively being implemented"},
    "status:ai-blocked": {"color": "b60205", "axis": "status", "description": "Blocked or needs human help"},
    "status:in-review": {"color": "0e8a16", "axis": "status", "description": "PR open or awaiting review"},
    "fixed:dev": {"color": "c5def5", "axis": "fixed", "description": "Fix merged to dev/default branch"},
    "fixed:beta": {"color": "f9d0c4", "axis": "fixed", "description": "Fix included in a beta prerelease"},
    "fixed:rc": {"color": "fef2c0", "axis": "fixed", "description": "Fix included in a release candidate"},
    "fixed:stable": {"color": "0e8a16", "axis": "fixed", "description": "Fix published in a stable release"},
    "area:frontend": {"color": "1f77b4", "axis": "area", "description": "Web UI, PWA, panel, or styling"},
    "area:backend": {"color": "2ca02c", "axis": "area", "description": "API server, database, or core services"},
    "area:android": {"color": "3ddc84", "axis": "area", "description": "Android TV, phone app, or Gradle modules"},
    "area:ci": {"color": "6f42c1", "axis": "area", "description": "Workflows, release, or tooling scripts"},
    "area:ha": {"color": "41bdf5", "axis": "area", "description": "Home Assistant integration or add-on"},
}

_ADDON_AREA_RE = re.compile(r"^area:addon/[a-z0-9][a-z0-9_-]{0,48}$")
_EXCLUSIVE_PREFIXES: tuple[str, ...] = ("status:", "fixed:", "priority:")

_SCRUM_STATUS_TO_LABEL: dict[str, str | None] = {
    "backlog": None,
    "planned": "status:ai-ready",
    "queued": "status:ai-ready",
    "running": "status:in-progress",
    "paused_quota": "status:ai-blocked",
    "failed": "status:ai-blocked",
    "in_review": "status:in-review",
    "awaiting_release": None,
    "done": None,
}


def normalize_labels(raw: Any) -> list[str]:
    """Normalize JSON string, list, tuple, or set into deduplicated lowercase strings."""
    items: list[Any]
    if isinstance(raw, str):
        stripped = raw.strip()
        if not stripped:
            return []
        if stripped.startswith("["):
            try:
                parsed = json.loads(stripped)
                items = parsed if isinstance(parsed, list) else [stripped]
            except ValueError:
                items = [p.strip() for p in stripped.split(",")]
        else:
            items = [p.strip() for p in stripped.split(",")]
    elif isinstance(raw, (list, tuple, set)):
        items = list(raw)
    else:
        return []
    out: list[str] = []
    seen: set[str] = set()
    for item in items:
        lbl = str(item or "").strip().lower()
        if lbl and lbl not in seen:
            seen.add(lbl)
            out.append(lbl)
    return out


def is_canonical_label(label: str) -> bool:
    """Return True when `label` belongs to the canonical 5-axis taxonomy."""
    low = str(label or "").strip().lower()
    return low in CANONICAL_LABELS or bool(_ADDON_AREA_RE.match(low))


def set_exclusive_label(labels: list[str], group_prefix: str, new_label: str | None) -> list[str]:
    """Replace all labels starting with `group_prefix` with `new_label` (or clear if None)."""
    prefix = group_prefix.lower()
    kept = [lbl for lbl in normalize_labels(labels) if not lbl.startswith(prefix)]
    if new_label:
        cand = new_label.strip().lower()
        if cand and cand not in kept:
            kept.append(cand)
    return kept


def status_to_label(scrum_status: str) -> str | None:
    """Map a Scrum board column status to its canonical `status:*` label (or None)."""
    return _SCRUM_STATUS_TO_LABEL.get(str(scrum_status or "").strip().lower())


def severity_to_priority_label(severity: str) -> str | None:
    """Map severity to high-signal `priority:p0` / `priority:p1` (omit p2/p3 bloat)."""
    low = str(severity or "").strip().lower()
    if low in ("critical", "fatal", "crash", "p0"):
        return "priority:p0"
    if low in ("error", "anr", "p1"):
        return "priority:p1"
    return None


def infer_area_labels(files_or_text: list[str] | str) -> list[str]:
    """Infer canonical `area:*` labels from changed file paths or free text."""
    found: set[str] = set()
    if isinstance(files_or_text, list):
        for raw in files_or_text:
            p = str(raw or "").replace("\\", "/").lower()
            while p.startswith("./"):
                p = p[2:]
            if any(tok in p for tok in ("frontend/", "web/", "frontend-template/")) or p.endswith((".tsx", ".css")):
                found.add("area:frontend")
            if p.startswith(("server/", "packages/", "go/")) and p.endswith((".py", ".go")):
                found.add("area:backend")
            if p.startswith(("app/", "core/", "feature/", "android-packages/")) or p.endswith(".kt"):
                found.add("area:android")
            if p.startswith((".github/", "scripts/")):
                found.add("area:ci")
            if p.startswith("custom_components/") or p.endswith("config.yaml"):
                found.add("area:ha")
        return sorted(found)

    text = str(files_or_text or "").lower()
    if re.search(r"\b(ui|frontend|panel|web|css|pwa|dashboard|modal|dialog)\b", text):
        found.add("area:frontend")
    if re.search(r"\b(backend|api|server|database|sqlite|mariadb|postgres|webhook)\b", text):
        found.add("area:backend")
    if re.search(r"\b(android|kotlin|compose|gradle|apk|tv)\b", text):
        found.add("area:android")
    if re.search(r"\b(workflow|github actions|ci/cd|release|labeler|linter)\b", text):
        found.add("area:ci")
    if re.search(r"\b(home assistant|hass|supervisor|add-?on|integration|entity)\b", text):
        found.add("area:ha")
    return sorted(found)


def sanitize_labels(raw: Any) -> list[str]:
    """Keep only canonical 5-axis labels and enforce mutual exclusivity on status/fixed/priority."""
    cleaned: list[str] = []
    for lbl in normalize_labels(raw):
        if not is_canonical_label(lbl):
            continue
        matched_prefix = next((p for p in _EXCLUSIVE_PREFIXES if lbl.startswith(p)), None)
        if matched_prefix:
            cleaned = set_exclusive_label(cleaned, matched_prefix, lbl)
        elif lbl not in cleaned:
            cleaned.append(lbl)
    return cleaned
