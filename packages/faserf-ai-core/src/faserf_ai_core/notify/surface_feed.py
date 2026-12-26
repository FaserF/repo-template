"""Unified ambient surface projection, privacy redaction, and adaptive 1-to-2 spotlight selection."""

from __future__ import annotations

import time
from collections.abc import Iterable, Mapping
from typing import Any

MAX_STATUS_PILLS = 3
COMMUTE_HOURS: frozenset[int] = frozenset({6, 7, 8, 9, 16, 17, 18, 19})
URGENT_TIERS: frozenset[str] = frozenset({"urgent", "critical"})
PINNABLE_KINDS: frozenset[str] = frozenset({"camera_alert", "live_appliance", "weather_warning", "fleet_critical"})
MESSAGING_TOPICS: frozenset[str] = frozenset({"comms", "messaging", "chat"})


def redact_notice_for_shared_screen(
    notice: Mapping[str, Any],
    *,
    living_room_privacy: bool = True,
) -> dict[str, Any]:
    """Redact raw private messaging body on shared TV surfaces while keeping triage metadata."""
    out = dict(notice)
    if not living_room_privacy:
        return out
    topic = str(out.get("topic") or "").strip().lower()
    category = str(out.get("category") or "").strip().lower()
    is_chat = topic in MESSAGING_TOPICS or "chat" in category or "message" in category
    if not is_chat:
        return out
    summary = str(out.get("privacy_redacted_summary") or "").strip()
    if not summary:
        badge = str(out.get("badge") or out.get("title") or "Messages").strip()
        count = max(1, int(out.get("occurrence_count") or out.get("badge_count") or 1))
        summary = f"{count} new message" if count == 1 else f"{count} new messages"
        out["title"] = badge
    out["message"] = summary
    out["expandable_details"] = None
    out["redacted"] = True
    return out


def _score_item(item: Mapping[str, Any], *, now_ms: int, local_hour: int) -> float:
    tier = str(item.get("triage_tier") or "normal").lower()
    kind = str(item.get("kind") or "notification").lower()
    base = 100.0 if tier == "critical" else (85.0 if tier == "urgent" else (55.0 if tier == "normal" else 35.0))
    if kind == "camera_alert":
        base += 40.0
    elif kind == "weather_warning":
        base += 30.0
    elif kind == "live_appliance":
        base += 28.0
    elif kind == "fleet_critical":
        base += 35.0
    elif kind == "commute" and local_hour in COMMUTE_HOURS:
        base += 25.0
    elif kind == "ai_briefing":
        base += 12.0
    elif kind == "calendar":
        base += 14.0
    elif kind == "news":
        base += 4.0
    created_ms = int(item.get("created_at_ms") or 0)
    if created_ms > 0 and kind in ("news", "ai_briefing", "media_pick", "notification"):
        age_hours = max(0.0, (now_ms - created_ms) / 3_600_000.0)
        base -= min(22.0, age_hours * 1.8)
    return base


def _is_pinnable(item: Mapping[str, Any]) -> bool:
    tier = str(item.get("triage_tier") or "normal").lower()
    kind = str(item.get("kind") or "").lower()
    if tier in URGENT_TIERS:
        return True
    return kind in PINNABLE_KINDS and tier != "silent"


def _dwell_multiplier(item: Mapping[str, Any]) -> float:
    return 2.0 if _is_pinnable(item) else 1.0


def project_ambient_surface_feed(
    *,
    notices: Iterable[Mapping[str, Any]] = (),
    appliances: Iterable[Mapping[str, Any]] = (),
    insights: Iterable[Mapping[str, Any]] = (),
    fleet_pill: str | None = None,
    status_pills: Iterable[str] = (),
    excluded_titles: Iterable[str] = (),
    toggles: Mapping[str, bool] | None = None,
    now_ms: int | None = None,
    local_hour: int = 12,
    rotation_index: int = 0,
) -> dict[str, Any]:
    """Project heterogeneous notifications and widgets into a ranked adaptive 1-to-2 spotlight stage."""
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    cfg = dict(toggles or {})
    show_notifications = cfg.get("show_notifications", True)
    show_appliances = cfg.get("show_appliances", True)
    show_fleet_pill = cfg.get("show_fleet_pill", True)
    privacy = cfg.get("living_room_chat_privacy", True)
    excluded = {str(t).strip().lower() for t in excluded_titles if str(t).strip()}

    items: list[dict[str, Any]] = []
    seen_keys: set[str] = set()

    def _add(entry: dict[str, Any]) -> None:
        title = str(entry.get("title") or "").strip()
        if not title or title.lower() in excluded:
            return
        dedup_key = f"{entry.get('kind', '')}:{title.lower()}"
        if dedup_key in seen_keys:
            return
        seen_keys.add(dedup_key)
        entry["dwell_multiplier"] = _dwell_multiplier(entry)
        entry["score"] = round(_score_item(entry, now_ms=ts, local_hour=local_hour), 2)
        items.append(entry)

    if show_notifications:
        for raw in notices:
            red = redact_notice_for_shared_screen(raw, living_room_privacy=privacy)
            tier = str(red.get("triage_tier") or "normal").lower()
            topic = str(red.get("topic") or "smarthome").lower()
            if topic == "infra" and tier != "critical":
                continue
            exp = int(red.get("expires_at_ms") or 0)
            if exp > 0 and exp <= ts:
                continue
            kind = "camera_alert" if (red.get("camera_entity_id") or red.get("snapshot_url")) else (
                "fleet_critical" if topic == "infra" else "notification"
            )
            _add(
                {
                    "id": str(red.get("replace_tag") or red.get("id") or f"notice_{len(items)}"),
                    "kind": kind,
                    "triage_tier": tier,
                    "badge": str(red.get("badge") or topic.upper()),
                    "icon": "📷" if kind == "camera_alert" else ("⚠️" if tier in URGENT_TIERS else "🔔"),
                    "title": str(red.get("title") or red.get("message") or ""),
                    "subtitle": str(red.get("message") or "") if red.get("title") else "",
                    "accent_hex": str(red.get("accent_hex") or ("#EF4444" if tier == "critical" else "#38BDF8")),
                    "image_url": str(red.get("snapshot_url") or red.get("media_url") or ""),
                    "camera_entity_id": str(red.get("camera_entity_id") or ""),
                    "live_card": red.get("live_card"),
                    "created_at_ms": int(red.get("timestamp_ms") or ts),
                }
            )

    if show_appliances:
        for app in appliances:
            name = str(app.get("name") or "").strip()
            if not name:
                continue
            urgent = bool(app.get("urgent", False))
            pct = app.get("progress_percent")
            eta = str(app.get("eta_label") or "").strip()
            sub = " · ".join(p for p in (str(app.get("state_label") or "").strip(), f"{pct}%" if pct is not None else "", eta) if p)
            _add(
                {
                    "id": f"app_{app.get('id') or name}",
                    "kind": "live_appliance",
                    "triage_tier": "urgent" if urgent else "normal",
                    "badge": "LIVE TIMER",
                    "icon": str(app.get("icon") or "⏱️"),
                    "title": name,
                    "subtitle": sub,
                    "accent_hex": "#EF4444" if urgent else str(app.get("accent_hex") or "#F59E0B"),
                    "live_card": {
                        "progress": int(pct) if pct is not None else None,
                        "eta_text": eta,
                        "status_text": str(app.get("state_label") or ""),
                    },
                    "created_at_ms": ts,
                }
            )

    for ins in insights:
        cat = str(ins.get("category") or "INSIGHT").upper()
        tier = str(ins.get("triage_tier") or ("urgent" if "WARN" in cat or "ALERT" in cat else "ambient")).lower()
        kind = str(ins.get("kind") or _infer_insight_kind(cat)).lower()
        if kind == "ai_briefing" and not cfg.get("show_ai_briefing", True):
            continue
        if kind == "commute" and not cfg.get("show_transit", True):
            continue
        if kind == "calendar" and not cfg.get("show_calendar", True):
            continue
        if kind == "news" and not cfg.get("show_news", True):
            continue
        if kind == "media_pick" and not cfg.get("show_media_picks", True):
            continue
        if kind == "fleet_critical" and tier != "critical":
            continue
        _add(
            {
                "id": str(ins.get("id") or f"ins_{len(items)}"),
                "kind": kind,
                "triage_tier": tier,
                "badge": cat,
                "icon": str(ins.get("icon") or "✨"),
                "title": str(ins.get("title") or ""),
                "subtitle": str(ins.get("subtitle") or ""),
                "accent_hex": str(ins.get("accent_hex") or ins.get("accent") or "#38BDF8"),
                "qr_url": str(ins.get("qr_url") or ""),
                "qr_caption": str(ins.get("qr_caption") or ""),
                "image_url": str(ins.get("image_url") or ""),
                "created_at_ms": int(ins.get("created_at_ms") or ts),
            }
        )

    items.sort(key=lambda it: float(it.get("score") or 0.0), reverse=True)
    pinned = next((it for it in items if _is_pinnable(it)), None)
    rotating = [it for it in items if pinned is None or it["id"] != pinned["id"]]
    if pinned is not None:
        secondary = rotating[rotation_index % len(rotating)] if rotating else None
        primary = pinned
    else:
        primary = rotating[rotation_index % len(rotating)] if rotating else None
        secondary = None

    pills: list[str] = []
    for raw_pill in status_pills:
        val = str(raw_pill or "").strip()
        if val and val not in pills:
            pills.append(val)
    if show_fleet_pill and fleet_pill and str(fleet_pill).strip() and str(fleet_pill).strip() not in pills:
        pills.append(str(fleet_pill).strip())

    return {
        "primary_card": primary,
        "secondary_card": secondary,
        "items": items,
        "status_pills": pills[:MAX_STATUS_PILLS],
        "rotation_count": len(rotating) if pinned is not None else len(items),
        "has_pinned_alert": pinned is not None,
    }


def _infer_insight_kind(category: str) -> str:
    if "WARN" in category or "WETTER" in category:
        return "weather_warning"
    if "COMMUTE" in category or "TRANSIT" in category or "BAHN" in category:
        return "commute"
    if "CALENDAR" in category or "TERMIN" in category:
        return "calendar"
    if "NEWS" in category or "NACHRICHT" in category:
        return "news"
    if "MEDIA" in category or "EMPFEHLUNG" in category or "PLAYING" in category:
        return "media_pick"
    if "FLEET" in category or "SWARM" in category or "INFRA" in category or "CONTAINER" in category:
        return "fleet_critical"
    return "ai_briefing"


__all__ = [
    "MAX_STATUS_PILLS",
    "project_ambient_surface_feed",
    "redact_notice_for_shared_screen",
]
