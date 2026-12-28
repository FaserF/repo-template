"""In-memory runtime secret bootstrap via MCPHub Infisical (never prints or writes secrets)."""

from __future__ import annotations

import json
import logging
import os
from typing import Any

logger = logging.getLogger("faserf_agy_suite.autopilot_secrets")

DEFAULT_SECRET_KEYS: tuple[str, ...] = (
    "OMNIROUTE_API_KEY",
    "GITHUB_TOKEN",
    "MCPHUB_TOKEN",
    "CEVLON_HUB_URL",
    "CEVLON_MCP_TOKEN",
    "CEVLON_SCRUM_TOKEN",
    "SCRUM_WEBHOOK_TOKEN",
    "HUB_API_TOKEN",
    "AEGISBOT_CONNECTOR_TOKEN",
    "AGY_VECTOR_PG_PASSWORD",
    "AGY_API_TOKEN",
)
_SECRET_ALIASES: dict[str, tuple[str, ...]] = {
    "CEVLON_SCRUM_TOKEN": ("CEVLON_MCP_TOKEN",),
    "HUB_API_TOKEN": ("CEVLON_MCP_TOKEN",),
}


def _extract_secret_map(raw_result: Any) -> dict[str, str]:
    """Parse MCPHub/Infisical tool response into {KEY: VALUE} strictly in memory."""
    out: dict[str, str] = {}

    def _walk(obj: Any) -> None:
        if isinstance(obj, str):
            text = obj.strip()
            if text.startswith(("{", "[")):
                try:
                    _walk(json.loads(text))
                except ValueError:
                    return
            return
        if isinstance(obj, list):
            for item in obj:
                _walk(item)
            return
        if not isinstance(obj, dict):
            return
        if isinstance(obj.get("content"), list):
            for block in obj["content"]:
                if isinstance(block, dict) and block.get("text"):
                    _walk(block["text"])
        key = str(obj.get("secretKey") or obj.get("key") or obj.get("name") or "").strip()
        val = obj.get("secretValue")
        if val is None and "value" in obj and key:
            val = obj.get("value")
        if key and isinstance(val, str) and val and key.replace("_", "").isalnum() and key.upper() == key:
            out[key] = val
            return
        for nested_key in ("secrets", "data", "result", "items"):
            if nested_key in obj:
                _walk(obj[nested_key])

    _walk(raw_result)
    return out


def _resolve_project_id(project_slug: str, env_slug: str) -> str:
    env_pid = os.environ.get("INFISICAL_PROJECT_ID", "").strip()
    if env_pid:
        return env_pid
    try:
        from config_store import load_config

        cfg = load_config(include_env=False)
        ap_cfg = (cfg.get("modules") or {}).get("autopilot") or {}
        cfg_pid = str(ap_cfg.get("infisical_project_id") or "").strip()
        if cfg_pid:
            return cfg_pid
    except (OSError, ValueError, KeyError) as exc:
        logger.debug("Config Infisical project ID lookup skipped: %s", exc)
    return ""


def bootstrap_infisical_secrets(
    needed_keys: tuple[str, ...] = DEFAULT_SECRET_KEYS,
    *,
    project_slug: str = "Jarvis-Fleet",
    env_slug: str = "prod",
    project_id: str = "",
) -> dict[str, Any]:
    """Resolve missing runtime secrets into os.environ via MCPHub Infisical.

    NEVER logs, prints, persists, or returns secret values — only key-presence metadata.
    """
    already_set = [k for k in needed_keys if os.environ.get(k, "").strip()]
    missing = [k for k in needed_keys if k not in already_set]
    if not missing:
        return {"ok": True, "source": "env", "resolved_keys": [], "already_set": already_set, "missing_keys": []}

    pid = (project_id or "").strip() or _resolve_project_id(project_slug, env_slug)
    if not pid:
        return {"ok": False, "source": "infisical_skipped", "reason": "missing_project_id", "resolved_keys": [], "already_set": already_set, "missing_keys": missing}

    try:
        from mcphub_proxy import call_mcphub_tool

        res = call_mcphub_tool(
            "infisical-list-secrets",
            {"projectId": pid, "environmentSlug": env_slug, "secretPath": "/", "expandSecretReferences": True},
            timeout_s=15,
        )
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("MCPHub Infisical fetch failed: %s", exc)
        return {"ok": False, "source": "mcphub_error", "reason": str(exc)[:160], "resolved_keys": [], "already_set": already_set, "missing_keys": missing}

    if not res.get("ok"):
        return {"ok": False, "source": "mcphub_error", "reason": str(res.get("error") or "infisical_call_failed")[:160], "resolved_keys": [], "already_set": already_set, "missing_keys": missing}

    secret_map = _extract_secret_map(res.get("result"))
    resolved: list[str] = []
    for k in missing:
        val = secret_map.get(k)
        if not val:
            for alias in _SECRET_ALIASES.get(k, ()):
                val = secret_map.get(alias)
                if val:
                    break
        if val:
            os.environ[k] = val
            resolved.append(k)
    still_missing = [k for k in missing if k not in resolved]
    return {"ok": True, "source": "mcphub_infisical", "project_slug": project_slug, "env": env_slug, "resolved_keys": resolved, "already_set": already_set, "missing_keys": still_missing}
