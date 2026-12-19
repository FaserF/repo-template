"""Shared entity DeviceInfo builder and base helpers for FaserF HA integrations."""

from __future__ import annotations

from typing import Any


def build_device_info(
    *,
    domain: str,
    identifier: str,
    name: str,
    manufacturer: str = "FaserF",
    model: str | None = None,
    sw_version: str | None = None,
    configuration_url: str | None = None,
    docs_url: str | None = None,
    entry_type: Any = None,
) -> dict[str, Any]:
    """Build a Home Assistant DeviceInfo dict with optional Starlight docs fallback URL."""
    info: dict[str, Any] = {
        "identifiers": {(domain, identifier)},
        "name": name,
        "manufacturer": manufacturer,
    }
    if model:
        info["model"] = model
    if sw_version:
        info["sw_version"] = sw_version
    url = configuration_url or docs_url
    if url:
        info["configuration_url"] = url
    if entry_type is not None:
        info["entry_type"] = entry_type
    return info
