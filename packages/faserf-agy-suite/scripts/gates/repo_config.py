#!/usr/bin/env python3
"""Canonical resolver and loader for `.github/repo-config.yml` (legacy fallback: `.github/hermes-repo.yml`)."""

from __future__ import annotations

from pathlib import Path
from typing import Any

try:
    import yaml  # type: ignore[import-untyped]
except ImportError:  # pragma: no cover - optional fallback for minimal runners
    yaml = None  # type: ignore[assignment]

__version__ = "12.7.2"

REPO_CONFIG_REL_PATHS: tuple[Path, ...] = (
    Path(".github/repo-config.yml"),
    Path(".github/hermes-repo.yml"),
)


def resolve_repo_config_path(root: Path = Path(".")) -> Path | None:
    """Return `.github/repo-config.yml` when present, falling back to `.github/hermes-repo.yml`."""
    base = Path(root)
    for rel in REPO_CONFIG_REL_PATHS:
        candidate = base / rel
        if candidate.is_file():
            return candidate
    return None


def load_repo_config(root: Path = Path(".")) -> dict[str, Any]:
    """Load the repository configuration mapping from `.github/repo-config.yml` (or legacy fallback).

    Returns an empty dict when no config file exists, PyYAML is unavailable,
    or the file cannot be read/parsed as a YAML mapping.
    """
    cfg_path = resolve_repo_config_path(root)
    if cfg_path is None or yaml is None:
        return {}
    try:
        raw_text = cfg_path.read_text(encoding="utf-8-sig")
        loaded = yaml.safe_load(raw_text)
    except (OSError, ValueError, yaml.YAMLError):
        return {}
    return dict(loaded) if isinstance(loaded, dict) else {}


def bot_feature_enabled(
    key: str, root: Path = Path("."), *, default: bool = True
) -> bool:
    """Return True unless `.github/repo-config.yml` explicitly sets `bots.<key>: false`."""
    cfg = load_repo_config(root)
    bots = cfg.get("bots")
    if isinstance(bots, dict) and key in bots:
        val = bots[key]
        if isinstance(val, bool):
            return val
        if isinstance(val, str):
            return val.strip().lower() not in {"false", "0", "no", "off"}
    return default


__all__ = [
    "REPO_CONFIG_REL_PATHS",
    "bot_feature_enabled",
    "load_repo_config",
    "resolve_repo_config_path",
]
