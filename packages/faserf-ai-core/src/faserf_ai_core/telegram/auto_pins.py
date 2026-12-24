"""Pinned live status dashboard rendering with volatile-timestamp-free hashing."""

from __future__ import annotations

import hashlib
import html
import re
from collections.abc import Sequence
from dataclasses import dataclass, field

from .html_renderer import render_expandable_block

_VOLATILE_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(
        r"\b\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2})?(?:Z|[+-]\d{2}:?\d{2})?\b"
    ),
    re.compile(r"\b\d{2}\.\d{2}\.\d{4}\s+\d{2}:\d{2}(?::\d{2})?\b"),
    re.compile(r"\b\d{2}:\d{2}(?::\d{2})?\s*Uhr\b", re.IGNORECASE),
    re.compile(r"<i>Stand:[^<]*</i>", re.IGNORECASE),
)


@dataclass(frozen=True, slots=True)
class PinnedDashboardSpec:
    """Data specification for a pinned topic/group live status card."""

    badge: str
    title: str
    summary: str
    metrics: Sequence[tuple[str, str]] = field(default_factory=tuple)
    alerts: Sequence[str] = field(default_factory=tuple)
    updated_at: str | None = None
    footer: str | None = None


def render_pinned_dashboard(spec: PinnedDashboardSpec) -> str:
    """Render a compact HTML dashboard suitable for Telegram pin updates."""
    sections = [
        f"<b>{html.escape(spec.badge.strip())} · {html.escape(spec.title.strip())}</b>",
        html.escape(spec.summary.strip()),
    ]
    if spec.metrics:
        metric_lines = [
            f"• <b>{html.escape(str(label))}:</b> <code>{html.escape(str(value))}</code>"
            for label, value in spec.metrics
        ]
        sections.append("\n".join(metric_lines))
    if spec.alerts:
        alert_text = "\n".join(f"• {a.strip()}" for a in spec.alerts if a.strip())
        if alert_text:
            sections.append(render_expandable_block("Aktive Hinweise", alert_text))
    if spec.footer and spec.footer.strip():
        sections.append(html.escape(spec.footer.strip()))
    if spec.updated_at and spec.updated_at.strip():
        sections.append(f"<i>Stand: {html.escape(spec.updated_at.strip())}</i>")
    return "\n\n".join(sections)


def compute_dashboard_hash(rendered_html: str) -> str:
    """Compute SHA-256 hash after stripping volatile timestamp substrings."""
    normalized = rendered_html
    for pattern in _VOLATILE_PATTERNS:
        normalized = pattern.sub("", normalized)
    normalized = re.sub(r"\s+", " ", normalized).strip()
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()


def should_update_pin(
    previous_hash: str | None,
    rendered_html: str,
) -> tuple[bool, str]:
    """Return ``(changed, new_hash)`` ignoring timestamp-only mutations."""
    new_hash = compute_dashboard_hash(rendered_html)
    return (previous_hash != new_hash, new_hash)


__all__ = [
    "PinnedDashboardSpec",
    "compute_dashboard_hash",
    "render_pinned_dashboard",
    "should_update_pin",
]
