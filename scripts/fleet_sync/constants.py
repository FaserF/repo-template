"""Shared constants for the FaserF fleet template synchronizer."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

TEMPLATE_REPO = "FaserF/repo-template"
# Floating major tag that downstream caller workflows pin to (``@v8``).
TEMPLATE_VERSION = "v11"
TEMPLATE_MAJOR = 11
# Fallback full release used for wheel URLs / ``template_version`` when the
# repository ``VERSION`` file is still on an older major (pre-release window).
TEMPLATE_RELEASE_FALLBACK = "11.0.0"
# Shared Renovate preset every child extends (``renovate/default.json``).
RENOVATE_PRESET = "github>FaserF/repo-template//renovate/default"
RENOVATE_JELLYFIN_PRESET = "github>FaserF/repo-template//renovate/jellyfin-plugin"
RENOVATE_SCHEMA = "https://docs.renovatebot.com/renovate-schema.json"

# Files retired in v6 child repositories (deleted during sync).
RETIRED_FILES: tuple[str, ...] = (
    "renovate.json",
    ".github/workflows/auto-labeler.yml",
    ".github/workflows/fleet-sync.yml",
    "uv.lock",
    "mypy.ini",
    "pytest.ini",
)

# Extra retired files deleted only in ``ha-integration`` child repositories.
HA_INTEGRATION_RETIRED_FILES: tuple[str, ...] = (".pre-commit-config.yaml",)

# npm packages centralized inside ``@faserf/toolchain`` (dropped from child frontend/package.json).
TOOLCHAIN_PROVIDED_NPM_DEPS: frozenset[str] = frozenset(
    {
        "typescript",
        "@types/node",
        "vitest",
        "vite",
        "lit",
        "happy-dom",
        "vite-plugin-compression2",
        "eslint",
        "@eslint/js",
        "globals",
        "prettier",
        "@vitest/coverage-v8",
        "typescript-eslint",
        "@vitejs/plugin-react",
        "tailwindcss",
        "@tailwindcss/vite",
    }
)

# Python test/lint packages centralized inside ``faserf-ha-templates[test]``.
TOOLCHAIN_PROVIDED_PY_TEST_DEPS: frozenset[str] = frozenset(
    {
        "bandit",
        "coverage",
        "freezegun",
        "homeassistant",
        "mypy",
        "pre-commit",
        "pytest",
        "pytest-asyncio",
        "pytest-cov",
        "pytest-homeassistant-custom-component",
        "pytest-socket",
        "pytest-timeout",
        "pytest-xdist",
        "ruff",
        "syrupy",
        "types-python-dateutil",
        "types-pyyaml",
        "types-requests",
    }
)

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
    {"fleet_template_sync.py", "version_stamp.py", "collect_stats.py", "stats_meta.py"}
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


def resolve_template_release(template_dir: Path | None = None) -> str:
    """Return the full template release (``X.Y.Z``) used for pinned wheel URLs.

    Reads ``VERSION`` from the template checkout; falls back to
    ``TEMPLATE_RELEASE_FALLBACK`` when the file is missing or still on an
    older major than ``TEMPLATE_MAJOR``.
    """
    version_file = (template_dir or REPO_ROOT) / "VERSION"
    try:
        raw = version_file.read_text(encoding="utf-8").strip().lstrip("v")
    except OSError:
        return TEMPLATE_RELEASE_FALLBACK
    core = raw.split("-", 1)[0]
    parts = core.split(".")
    if len(parts) != 3 or not all(p.isdigit() for p in parts):
        return TEMPLATE_RELEASE_FALLBACK
    if int(parts[0]) < TEMPLATE_MAJOR:
        return TEMPLATE_RELEASE_FALLBACK
    return core
