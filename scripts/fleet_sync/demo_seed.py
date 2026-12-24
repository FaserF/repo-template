"""Demo fixture seeding helper extracted from repo_files.py."""

from __future__ import annotations

import json
import logging
from pathlib import Path

from .models import ChangeEntry, SyncChangeSet

log = logging.getLogger("fleet_template_sync")


def seed_demo_fixture_if_missing(
    clone_path: Path,
    repo_type: str,
    changes: SyncChangeSet,
    template_dir: Path,
) -> None:
    """Seed canonical tests/fixtures/demo-data.json for HA integrations if absent."""
    dst = clone_path / "tests" / "fixtures" / "demo-data.json"
    tpl = template_dir / "frontend-template" / "scaffold" / "demo-data.json.template"
    if repo_type != "ha-integration" or dst.is_file() or not tpl.is_file():
        return

    domain = clone_path.name.replace("ha-", "").replace("-", "_")
    title = domain.replace("_", " ").title()
    cc_dir = clone_path / "custom_components"
    if cc_dir.is_dir():
        for manifest_path in sorted(cc_dir.glob("*/manifest.json")):
            try:
                manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
                if isinstance(manifest, dict):
                    domain = str(manifest.get("domain") or manifest_path.parent.name)
                    title = str(manifest.get("name") or title)
                    break
            except (OSError, json.JSONDecodeError) as err:
                log.debug("Could not parse %s: %s", manifest_path, err)

    slug = domain.replace("_", "-")
    panel_element = f"{slug}-panel"
    panel_entry = f"custom_components/{domain}/static/panel/{slug}-panel.js"
    content = (
        tpl.read_text(encoding="utf-8")
        .replace("__DOMAIN__", domain)
        .replace("__TITLE__", title)
        .replace("__PANEL_ELEMENT__", panel_element)
        .replace("__PANEL_ENTRY__", panel_entry)
    )
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(content, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            "tests/fixtures/demo-data.json",
            "added",
            note="Seeded shared test & Pages preview demo fixture",
        )
    )
