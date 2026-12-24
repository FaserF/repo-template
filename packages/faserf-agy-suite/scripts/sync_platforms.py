#!/usr/bin/env python3
"""Cross-platform SSoT exporter for OpenCode, Paseo, and Kilo Code.

Pulls skills and rules from `packages/faserf-agy-suite/` and writes platform-safe
copies while preventing self-routing loops (e.g., Paseo never delegates to Paseo).
"""

from __future__ import annotations

import json
import shutil
from pathlib import Path
from typing import Any

from config_store import plugin_root

SELF_EXCLUDE: dict[str, set[str]] = {
    "agy": set(),
    "opencode": {"suite-settings"},
    "paseo": {"paseo", "suite-settings"},
    "kilo": {"suite-settings"},
}


def _rewrite_rules_for_platform(rules_md: str, platform: str) -> str:
    header = (
        f"<!-- Generated from faserf-agy-suite SSoT for platform: {platform} -->\n"
        f"> **Platform self-routing guard:** Running on `{platform}` — "
        f"never delegate work back to `{platform}` itself.\n\n"
    )
    return header + rules_md.strip() + "\n"


def sync_platform(
    platform: str,
    target_dir: Path,
    *,
    dry_run: bool = False,
    root: Path | None = None,
) -> dict[str, Any]:
    """Export active skills + adapted AGENTS.md to another agent runtime."""
    if platform not in SELF_EXCLUDE:
        raise ValueError(f"Unsupported platform: {platform}")
    base = root or plugin_root()
    excluded = SELF_EXCLUDE[platform]
    skills_src = base / "skills"
    skills_dst = target_dir / "skills"
    rules_src = base / "rules" / "AGENTS.md"
    rules_dst = target_dir / "AGENTS.md"

    synced_skills: list[str] = []
    skipped_skills: list[str] = []

    if skills_src.is_dir():
        for child in sorted(skills_src.iterdir()):
            if not child.is_dir() or not (child / "SKILL.md").is_file():
                continue
            if child.name in excluded:
                skipped_skills.append(child.name)
                continue
            synced_skills.append(child.name)
            if not dry_run:
                dst = skills_dst / child.name
                skills_dst.mkdir(parents=True, exist_ok=True)
                if dst.exists():
                    shutil.rmtree(dst)
                shutil.copytree(child, dst)

    rules_written = False
    if rules_src.is_file():
        adapted = _rewrite_rules_for_platform(rules_src.read_text(encoding="utf-8"), platform)
        if not dry_run:
            target_dir.mkdir(parents=True, exist_ok=True)
            rules_dst.write_text(adapted, encoding="utf-8")
        rules_written = True

    manifest = {
        "platform": platform,
        "source": str(base),
        "target": str(target_dir),
        "dry_run": dry_run,
        "synced_skills": synced_skills,
        "skipped_self_or_ui": skipped_skills,
        "rules_written": rules_written,
    }
    if not dry_run:
        target_dir.mkdir(parents=True, exist_ok=True)
        (target_dir / ".faserf-agy-suite-sync.json").write_text(
            json.dumps(manifest, indent=2) + "\n",
            encoding="utf-8",
        )
    return manifest
