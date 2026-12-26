"""Defaults, env overrides, and live validation for `modules.telegram_control`."""

from __future__ import annotations

import copy
import os
from typing import Any

DEFAULT_TELEGRAM_CONTROL: dict[str, Any] = {
    "enabled": True,
    "topic_code": "code",
    "topic_infra": "infra",
    "commands_enabled": {
        "agy": True,
        "paseo": True,
        "quota": True,
        "fleet": True,
        "legacy_agy_aliases": True,
    },
    "proactive_alerts": {
        "permissions": True,
        "waiting_questions": True,
        "quota_low": True,
        "quota_exhausted": True,
        "quota_reset": True,
        "session_started": False,
        "session_stalled": True,
        "session_compacted": True,
        "session_completed": True,
        "session_failed": True,
        "node_power_prompts": True,
        "gaming_pc_approval": True,
    },
    "quota_warn_pct": 20,
    "quota_critical_pct": 10,
    "auto_relay_threshold_pct": 15,
    "quota_poll_interval_s": 120,
    "idle_auto_reply_enabled": True,
    "idle_auto_reply_minutes": 20,
    "idle_auto_reply_model": "auto/fast",
    "never_auto_approve_destructive": True,
    "extra_destructive_patterns": [],
    "paseo_ws_enabled": True,
    "agy_ws_enabled": True,
    "webhooks_enabled": True,
    "webhook_secret_env": "AGY_WEBHOOK_SECRET",
    "system_prompt_summary_enabled": True,
    "delegation_provider_enabled": True,
    "approval_transport_enabled": True,
    "card_style": {
        "expandable_details": True,
        "copy_buttons": True,
        "in_place_edit": True,
        "show_auto_reply_button": True,
        "show_switch_account_button": True,
    },
    "grace_stalled_minutes": 15,
    "approval_ttl_minutes": 1440,
}

_ENV_MAP: tuple[tuple[str, str, str], ...] = (
    ("AGY_SUITE_TG_ENABLED", "enabled", "bool"),
    ("AGY_SUITE_TG_TOPIC_CODE", "topic_code", "str"),
    ("AGY_SUITE_TG_TOPIC_INFRA", "topic_infra", "str"),
    ("AGY_SUITE_TG_QUOTA_WARN", "quota_warn_pct", "int"),
    ("AGY_SUITE_TG_QUOTA_CRIT", "quota_critical_pct", "int"),
    ("AGY_SUITE_TG_AUTO_RELAY", "auto_relay_threshold_pct", "int"),
    ("AGY_SUITE_TG_QUOTA_POLL_S", "quota_poll_interval_s", "int"),
    ("AGY_SUITE_TG_IDLE_AUTO_REPLY", "idle_auto_reply_enabled", "bool"),
    ("AGY_SUITE_TG_IDLE_MINUTES", "idle_auto_reply_minutes", "int"),
    ("AGY_SUITE_TG_IDLE_MODEL", "idle_auto_reply_model", "str"),
    ("AGY_SUITE_TG_NEVER_DESTRUCTIVE", "never_auto_approve_destructive", "bool"),
    ("AGY_SUITE_TG_PASEO_WS", "paseo_ws_enabled", "bool"),
    ("AGY_SUITE_TG_AGY_WS", "agy_ws_enabled", "bool"),
    ("AGY_SUITE_TG_WEBHOOKS", "webhooks_enabled", "bool"),
    ("AGY_SUITE_TG_WEBHOOK_SECRET_ENV", "webhook_secret_env", "str"),
    ("AGY_SUITE_TG_PROMPT_SUMMARY", "system_prompt_summary_enabled", "bool"),
    ("AGY_SUITE_TG_DELEGATION", "delegation_provider_enabled", "bool"),
    ("AGY_SUITE_TG_APPROVAL_TRANSPORT", "approval_transport_enabled", "bool"),
    ("AGY_SUITE_TG_STALLED_MINUTES", "grace_stalled_minutes", "int"),
    ("AGY_SUITE_TG_APPROVAL_TTL_MINUTES", "approval_ttl_minutes", "int"),
)


def _deep_merge(base: dict[str, Any], override: dict[str, Any]) -> dict[str, Any]:
    out = copy.deepcopy(base)
    for k, v in override.items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = _deep_merge(out[k], v)
        else:
            out[k] = copy.deepcopy(v)
    return out


def _parse_bool(raw: str) -> bool | None:
    val = raw.strip().lower()
    if val in {"1", "true", "yes", "on"}:
        return True
    if val in {"0", "false", "no", "off"}:
        return False
    return None


def coerce_config_value(dotted_key: str, raw_value: str) -> Any:
    """Coerce a CLI/chat string value into the type expected by DEFAULT_TELEGRAM_CONTROL."""
    node: Any = DEFAULT_TELEGRAM_CONTROL
    for seg in dotted_key.split("."):
        if isinstance(node, dict) and seg in node:
            node = node[seg]
        else:
            node = None
            break
    if isinstance(node, bool):
        parsed = _parse_bool(raw_value)
        if parsed is None:
            raise ValueError(f"Expected boolean for {dotted_key}, got {raw_value!r}")
        return parsed
    if isinstance(node, int) and not isinstance(node, bool):
        return int(raw_value)
    if isinstance(node, list):
        return [item.strip() for item in raw_value.split(",") if item.strip()]
    return raw_value.strip()


def merge_telegram_control_config(
    disk_section: dict[str, Any] | None = None,
    ctx_settings: dict[str, Any] | None = None,
    *,
    include_env: bool = True,
) -> dict[str, Any]:
    """Deep-merge defaults -> disk config -> Hermes ctx settings -> AGY_SUITE_TG_* env vars."""
    merged = copy.deepcopy(DEFAULT_TELEGRAM_CONTROL)
    if isinstance(disk_section, dict):
        merged = _deep_merge(merged, disk_section)
    if isinstance(ctx_settings, dict):
        merged = _deep_merge(merged, ctx_settings)
    if include_env:
        for env_key, cfg_key, kind in _ENV_MAP:
            raw = os.environ.get(env_key, "").strip()
            if not raw:
                continue
            if kind == "bool":
                parsed_b = _parse_bool(raw)
                if parsed_b is not None:
                    merged[cfg_key] = parsed_b
            elif kind == "int":
                try:
                    merged[cfg_key] = int(raw)
                except ValueError:
                    continue
            else:
                merged[cfg_key] = raw
    # Hard safety clamps
    merged["quota_warn_pct"] = max(1, min(100, int(merged.get("quota_warn_pct", 20))))
    merged["quota_critical_pct"] = max(0, min(100, int(merged.get("quota_critical_pct", 10))))
    merged["auto_relay_threshold_pct"] = max(0, min(100, int(merged.get("auto_relay_threshold_pct", 15))))
    merged["quota_poll_interval_s"] = max(15, min(3600, int(merged.get("quota_poll_interval_s", 120))))
    merged["idle_auto_reply_minutes"] = max(1, min(1440, int(merged.get("idle_auto_reply_minutes", 20))))
    merged["grace_stalled_minutes"] = max(1, min(720, int(merged.get("grace_stalled_minutes", 15))))
    merged["approval_ttl_minutes"] = max(5, min(10080, int(merged.get("approval_ttl_minutes", 1440))))
    return merged
