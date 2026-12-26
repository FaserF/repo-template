"""Native Hermes Agent plugin entrypoint for FaserF AGY Suite (v1.7.0)."""

from __future__ import annotations

import sys
from pathlib import Path
from typing import Any

_SCRIPTS_DIR = str(Path(__file__).resolve().parent / "scripts")
if _SCRIPTS_DIR not in sys.path:
    sys.path.insert(0, _SCRIPTS_DIR)


def register(ctx: Any) -> None:
    """Register AGY/Paseo/Quota/Fleet tools, commands, callbacks, dashboard, and watchers."""
    from hermes_plugin_entry import register_plugin

    register_plugin(ctx)


__all__ = ["register"]
