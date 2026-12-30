#!/usr/bin/env python3
"""Shared Plugin Standard v2.x regexes, HA-style manifest defaults, and doc table generators."""

from __future__ import annotations

import re
from typing import Any

__version__ = "12.6.10"

SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9-]{1,62}[a-z0-9]$")
ISO_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")

MANIFEST_DEFAULTS: dict[str, Any] = {
    "schema_version": "2.1",
    "version": "1.0.0",
    "author": "FaserF",
    "builtin": True,
    "default_enabled": True,
    "core_protected": False,
    "removable": True,
    "allowed_domains": [],
    "companion_requirements": [],
    "secrets": [],
    "capabilities": ["settings_panel"],
    "options": {"enabled": True},
    "schema": {"enabled": "bool"},
}


def apply_manifest_defaults(data: dict[str, Any]) -> dict[str, Any]:
    """Return a copy of a parsed config.yaml map with HA-style canonical defaults filled in."""
    merged = dict(data)
    for key, default in MANIFEST_DEFAULTS.items():
        if key not in merged or merged[key] is None:
            merged[key] = dict(default) if isinstance(default, dict) else list(default) if isinstance(default, list) else default
    if isinstance(merged.get("options"), dict) and "enabled" not in merged["options"]:
        merged["options"] = {"enabled": True, **merged["options"]}
    if isinstance(merged.get("schema"), dict) and "enabled" not in merged["schema"]:
        merged["schema"] = {"enabled": "bool", **merged["schema"]}
    return merged


def render_plugin_readme(manifest: dict[str, Any]) -> str:
    """Render the canonical compact README.md for a plugin bundle from its config.yaml."""
    slug = str(manifest.get("slug") or "")
    name = str(manifest.get("name") or slug)
    desc = str(manifest.get("description") or "").strip()
    platforms = ", ".join(str(p) for p in (manifest.get("platforms") or []))
    return (
        f"# {name}\n\n"
        f"{desc}\n\n"
        f"- **Kind:** `{manifest.get('kind', '')}`\n"
        f"- **Integration Type:** `{manifest.get('integration_type', '')}`\n"
        f"- **IoT Class:** `{manifest.get('iot_class', '')}`\n"
        f"- **Quality Scale:** `{manifest.get('quality_scale', '')}`\n"
        f"- **Availability:** `{manifest.get('availability', '')}`\n"
        f"- **Engine:** `{manifest.get('engine', '')}`\n"
        f"- **Platforms:** {platforms}\n\n"
        f"See [DOCS.md](./DOCS.md) for full configuration, entities, actions, and diagnostics.\n"
    )


def render_plugin_docs_tables(manifest: dict[str, Any]) -> str:
    """Render standardized Home-Assistant-style DOCS.md metadata/options/entities/actions tables."""
    slug = str(manifest.get("slug") or "")
    name = str(manifest.get("name") or slug)
    desc = str(manifest.get("description") or "").strip()
    lines = [
        f"# {name}",
        "",
        desc,
        "",
        "## Metadata",
        "",
        "| Field | Value |",
        "| --- | --- |",
        f"| Slug | `{slug}` |",
        f"| Version | `{manifest.get('version', '1.0.0')}` |",
        f"| Kind | `{manifest.get('kind', '')}` |",
        f"| Integration Type | `{manifest.get('integration_type', '')}` |",
        f"| IoT Class | `{manifest.get('iot_class', '')}` |",
        f"| Quality Scale | `{manifest.get('quality_scale', '')}` |",
        f"| Engine | `{manifest.get('engine', '')}` |",
        "",
        "## Options",
        "",
    ]
    options = manifest.get("options") if isinstance(manifest.get("options"), dict) else {}
    schema = manifest.get("schema") if isinstance(manifest.get("schema"), dict) else {}
    if options:
        lines.extend(["| Option | Type | Default |", "| --- | --- | --- |"])
        for key, default in options.items():
            lines.append(f"| `{key}` | `{schema.get(key, 'str')}` | `{default}` |")
    else:
        lines.append("_No configurable options._")

    secrets = manifest.get("secrets") if isinstance(manifest.get("secrets"), list) else []
    lines.extend(["", "## Secrets", ""])
    if secrets:
        lines.extend([f"- `{s if isinstance(s, str) else s.get('key', '')}`" for s in secrets])
    else:
        lines.append("_None._")

    entities = manifest.get("entities") if isinstance(manifest.get("entities"), list) else []
    lines.extend(["", "## Entities", ""])
    lines.extend([f"- {e}" for e in entities] if entities else ["_None._"])

    actions = manifest.get("actions")
    lines.extend(["", "## Actions", ""])
    if isinstance(actions, dict) and actions:
        lines.extend([f"- **`{k}`**: {v}" for k, v in actions.items()])
    elif isinstance(actions, list) and actions:
        lines.extend([f"- `{a}`" for a in actions])
    else:
        lines.append("_None._")

    events = manifest.get("events") if isinstance(manifest.get("events"), list) else []
    lines.extend(["", "## Events", ""])
    lines.extend([f"- `{ev}`" for ev in events] if events else ["_None._"])
    lines.append("")
    return "\n".join(lines)
