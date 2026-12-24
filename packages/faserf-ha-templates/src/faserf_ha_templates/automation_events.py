"""Standardized cross-integration Hermes domain event emitter for Home Assistant."""

from __future__ import annotations

import inspect
import logging
import re
from collections.abc import Mapping
from datetime import UTC, datetime
from typing import Any

logger = logging.getLogger(__name__)

HERMES_DOMAIN_EVENT_TYPE = "faserf_hermes_domain_event"
EVENT_SCHEMA_VERSION = "1.0.0"

VALID_EVENT_SEVERITIES: tuple[str, ...] = (
    "debug",
    "info",
    "normal",
    "digest",
    "warning",
    "urgent",
    "critical",
)

_SLUG_RE = re.compile(r"[^a-z0-9_.-]+")

_SEVERITY_TO_TRIAGE_TIER: dict[str, str] = {
    "debug": "digest",
    "digest": "digest",
    "info": "normal",
    "normal": "normal",
    "warning": "normal",
    "urgent": "urgent",
    "critical": "urgent",
}


def _normalize_slug(value: str, fallback: str) -> str:
    cleaned = _SLUG_RE.sub("_", value.strip().lower()).strip("_")
    return cleaned or fallback


def build_hermes_domain_event_data(
    domain: str,
    event_kind: str,
    payload: Mapping[str, Any] | None = None,
    severity: str = "normal",
    *,
    entry_id: str | None = None,
    area_id: str | None = None,
    idempotency_key: str | None = None,
) -> dict[str, Any]:
    """Construct a normalized cross-integration Hermes event payload."""
    norm_domain = _normalize_slug(domain, "unknown")
    norm_kind = _normalize_slug(event_kind, "state_changed")
    norm_severity = severity.strip().lower()
    if norm_severity not in VALID_EVENT_SEVERITIES:
        logger.debug(
            "Unknown event severity %r for %s; using 'normal'", severity, norm_domain
        )
        norm_severity = "normal"

    body = dict(payload or {})
    event_data: dict[str, Any] = {
        "schema_version": EVENT_SCHEMA_VERSION,
        "domain": norm_domain,
        "event_kind": norm_kind,
        "severity": norm_severity,
        "triage_tier": _SEVERITY_TO_TRIAGE_TIER[norm_severity],
        "timestamp": datetime.now(tz=UTC).isoformat(),
        "payload": body,
    }
    if entry_id:
        event_data["entry_id"] = str(entry_id)
    if area_id:
        event_data["area_id"] = str(area_id)
    eff_idem = idempotency_key or (
        str(body["idempotency_key"]) if body.get("idempotency_key") else None
    )
    if eff_idem:
        event_data["idempotency_key"] = eff_idem
    return event_data


async def async_emit_hermes_domain_event(
    hass: Any,
    domain: str,
    event_kind: str,
    payload: Mapping[str, Any] | None = None,
    severity: str = "normal",
    *,
    entry_id: str | None = None,
    area_id: str | None = None,
    idempotency_key: str | None = None,
) -> dict[str, Any]:
    """Emit standardized ``faserf_hermes_domain_event`` on the Home Assistant event bus."""
    event_data = build_hermes_domain_event_data(
        domain=domain,
        event_kind=event_kind,
        payload=payload,
        severity=severity,
        entry_id=entry_id,
        area_id=area_id,
        idempotency_key=idempotency_key,
    )
    bus = getattr(hass, "bus", None)
    fire_fn = getattr(bus, "async_fire", None)
    if callable(fire_fn):
        try:
            maybe_coro = fire_fn(HERMES_DOMAIN_EVENT_TYPE, event_data)
            if inspect.isawaitable(maybe_coro):
                await maybe_coro
        except Exception as exc:
            logger.warning(
                "Failed firing %s for %s.%s: %s",
                HERMES_DOMAIN_EVENT_TYPE,
                event_data["domain"],
                event_data["event_kind"],
                exc,
            )
    else:
        logger.debug("hass.bus.async_fire unavailable; returning dry event payload")
    return event_data


__all__ = [
    "EVENT_SCHEMA_VERSION",
    "HERMES_DOMAIN_EVENT_TYPE",
    "VALID_EVENT_SEVERITIES",
    "async_emit_hermes_domain_event",
    "build_hermes_domain_event_data",
]
