"""Ref-counted runtime-guarded LLM API registration helper (HA 2026.11+)."""

from __future__ import annotations

import asyncio
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from homeassistant.core import CALLBACK_TYPE, HomeAssistant


def llm_tools_supported() -> bool:
    """Return True when the running HA core supports LLM ToolResult APIs."""
    try:
        from homeassistant.helpers import llm
    except ImportError:
        return False
    return hasattr(llm, "ToolResult") and hasattr(llm, "LLM_API_HOME_ASSISTANT")


async def async_register_refcounted_llm_api(
    hass: HomeAssistant,
    *,
    domain: str,
    api_instance: Any,
) -> CALLBACK_TYPE | None:
    """Register an LLM API once across multiple config entries with ref-counted unload."""
    if not llm_tools_supported():
        return None
    from homeassistant.core import callback
    from homeassistant.helpers import llm

    lock_key = f"{domain}_llm_lock"
    refs_key = f"{domain}_llm_refs"
    unload_key = f"{domain}_llm_unload"

    lock: asyncio.Lock = hass.data.setdefault(lock_key, asyncio.Lock())
    async with lock:
        refs = hass.data.get(refs_key, 0)
        if refs == 0:
            hass.data[unload_key] = llm.async_register_api(hass, api_instance)
        hass.data[refs_key] = refs + 1

    @callback
    def _async_release() -> None:
        remaining = max(0, hass.data.get(refs_key, 1) - 1)
        hass.data[refs_key] = remaining
        if remaining == 0 and (unload := hass.data.pop(unload_key, None)) is not None:
            unload()

    return _async_release
