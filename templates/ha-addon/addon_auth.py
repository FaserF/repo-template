"""Backward-compatible re-export shim for ``faserf_addon_sdk.addon_auth``.

The canonical implementation lives in ``packages/faserf-addon-sdk/src/faserf_addon_sdk/addon_auth.py``.
Downstream add-ons should install ``faserf-addon-sdk`` and import directly from
``faserf_addon_sdk.addon_auth``.
"""

from __future__ import annotations

import sys
from pathlib import Path

try:
    from faserf_addon_sdk import addon_auth as _impl
except ImportError:
    _sdk_src = (
        Path(__file__).resolve().parents[2] / "packages" / "faserf-addon-sdk" / "src"
    )
    if _sdk_src.is_dir() and str(_sdk_src) not in sys.path:
        sys.path.insert(0, str(_sdk_src))
    from faserf_addon_sdk import addon_auth as _impl  # type: ignore[no-redef]

from faserf_addon_sdk.addon_auth import *  # noqa: F403

__all__ = list(
    getattr(_impl, "__all__", [n for n in dir(_impl) if not n.startswith("_")])
)
