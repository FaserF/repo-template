"""Shared constants for the FaserF fleet template synchronizer."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

TEMPLATE_REPO = "FaserF/repo-template"
# Floating major tag that downstream caller workflows pin to (``@v5``).
TEMPLATE_VERSION = "v5"

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"
BOT_APP_LINK = "https://github.com/apps/faserf-hermes-agent"

SYNC_BRANCH = "chore/standardize-hermes-template"

PILOT_REPOS = [
    "FaserF/ShieldDNS",
    "FaserF/hassio-addons",
    "FaserF/ha-openwrt",
    "FaserF/ha-whatsapp",
]

PAIRED_SYNC_CONFIGS: dict[str, dict[str, Any]] = {
    "FaserF/ha-whatsapp": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "whatsapp",
    },
    "FaserF/ha-traderepublic": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "traderepublic",
    },
    "FaserF/EntraMirror": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "EntraMirror",
        "sync_mode": "bump",
        "bump_level": "patch",
    },
    "FaserF/AegisBot": {
        "enabled": True,
        "counterpart_repo": "FaserF/hassio-addons",
        "counterpart_type": "ha-addon",
        "counterpart_app": "AegisBot",
        "sync_mode": "bump",
        "bump_level": "patch",
    },
}

CALVER_REPOS = {"FaserF/ha-db_infoscreen", "FaserF/ha-rewe"}

# Scripts in ``scripts/`` that belong to the template itself and are never
# reported as centrally versioned runner scripts.
TEMPLATE_INTERNAL_SCRIPTS = frozenset(
    {"fleet_template_sync.py", "template_sync_lib.py", "version_stamp.py"}
)

SCRIPTS_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = SCRIPTS_DIR.parent


def _default_template_dir() -> Path:
    env_dir = os.environ.get("TEMPLATE_DIR")
    if env_dir:
        return Path(env_dir)
    return REPO_ROOT


TEMPLATE_LOCAL_DIR = _default_template_dir()
FRONTEND_TEMPLATE_DIR = REPO_ROOT / "frontend-template"
FLEET_MANIFEST = REPO_ROOT / "fleet.yml"
