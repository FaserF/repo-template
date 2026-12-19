"""Shared Lovelace / dashboard bundle discovery and versioned resource helpers."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any


def load_dashboard_bundle_manifest(bundle_dir: Path) -> dict[str, Any]:
    """Load a dashboard bundle JSON manifest if present."""
    for name in ("bundle.json", "manifest.json"):
        path = bundle_dir / name
        if path.is_file():
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
                return data if isinstance(data, dict) else {}
            except (OSError, json.JSONDecodeError):
                return {}
    return {}


def list_dashboard_js_assets(bundle_dir: Path) -> list[Path]:
    """Return sorted JavaScript files inside a dashboard bundle directory."""
    if not bundle_dir.is_dir():
        return []
    return sorted(p for p in bundle_dir.iterdir() if p.is_file() and p.suffix == ".js")
