"""Change tracking models and version extraction helpers."""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass, field
from pathlib import Path

from .constants import TEMPLATE_INTERNAL_SCRIPTS


@dataclass
class ChangeEntry:
    """Represents a single tracked file/script/workflow change for PR notes."""

    name: str
    action: str  # added, updated, removed, centralized
    old_ver: str = "—"
    new_ver: str = "—"
    note: str = ""


@dataclass
class SyncChangeSet:
    """Aggregated changes detected during a repository template sync."""

    repo_full_name: str
    repo_type: str
    workflows: list[ChangeEntry] = field(default_factory=list)
    scripts: list[ChangeEntry] = field(default_factory=list)
    configs: list[ChangeEntry] = field(default_factory=list)

    def has_changes(self) -> bool:
        return bool(self.workflows or self.scripts or self.configs)


def extract_script_version(text: str) -> str:
    """Extract ``__version__ = '...'`` from a Python script."""
    m = re.search(r"""^__version__\s*=\s*["']([^"']+)["']""", text, re.MULTILINE)
    return m.group(1) if m else "legacy"


def file_sha12(text: str) -> str:
    """Short stable digest for detecting workflow content changes."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:12]


def collect_template_script_versions(template_dir: Path) -> dict[str, str]:
    """Return mapping of template runner script filenames to their ``__version__``."""
    scripts_dir = template_dir / "scripts"
    if not scripts_dir.is_dir():
        return {}
    versions: dict[str, str] = {}
    for p in sorted(scripts_dir.glob("*.py")):
        if p.name in TEMPLATE_INTERNAL_SCRIPTS:
            continue
        versions[p.name] = extract_script_version(p.read_text(encoding="utf-8"))
    return versions


def extract_workflow_ref(text: str) -> str:
    """Extract referenced template version/tag from a caller workflow YAML."""
    m = re.search(
        r"FaserF/repo-template/\.github/workflows/[^@\s]+@([^\s#]+)(?:\s*#\s*(v[\w.-]+))?",
        text,
    )
    if not m:
        return "custom/legacy"
    ref, comment_ver = m.group(1), m.group(2)
    return comment_ver or ref
