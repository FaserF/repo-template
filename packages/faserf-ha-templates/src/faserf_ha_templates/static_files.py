"""Safe static file registration helpers for Home Assistant integrations."""

from __future__ import annotations

import hashlib
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from homeassistant.core import HomeAssistant


def resolve_safe_static_file(base_dir: Path, relative_path: str) -> Path | None:
    """Resolve a path strictly inside base_dir, rejecting path traversal."""
    root = base_dir.resolve()
    try:
        candidate = (root / relative_path.lstrip("/")).resolve()
        candidate.relative_to(root)
    except (ValueError, OSError):
        return None
    return candidate if candidate.is_file() else None


def file_sha256_prefix(path: Path, length: int = 16) -> str | None:
    """Return a short SHA-256 hex digest for cache-busting query strings."""
    if not path.is_file():
        return None
    return hashlib.sha256(path.read_bytes()).hexdigest()[:length]


async def async_register_static_dir(
    hass: HomeAssistant,
    *,
    url_path: str,
    directory: Path,
    flag_key: str,
    cache_headers: bool = True,
) -> bool:
    """Idempotently register a static directory with HA HTTP server."""
    if hass.data.get(flag_key) or not hasattr(hass, "http"):
        return False
    from homeassistant.components.http import StaticPathConfig

    await hass.http.async_register_static_paths(
        [StaticPathConfig(url_path, str(directory), cache_headers=cache_headers)]
    )
    hass.data[flag_key] = True
    return True
