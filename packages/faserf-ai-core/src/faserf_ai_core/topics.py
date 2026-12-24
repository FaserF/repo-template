"""Canonical topic catalog and env/YAML thread ID loader (zero private IDs)."""

from __future__ import annotations

import json
import logging
import os
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any

logger = logging.getLogger(__name__)


@dataclass(frozen=True, slots=True)
class TopicSpec:
    """Canonical metadata for a routed AI/Telegram topic."""

    slug: str
    title: str
    badge: str
    agent_key: str

    def as_tuple(self) -> tuple[str, str, str]:
        """Return ``(title, badge, agent_key)`` tuple representation."""
        return (self.title, self.badge, self.agent_key)


CANONICAL_TOPICS: dict[str, TopicSpec] = {
    "infra": TopicSpec("infra", "Infra & Ops", "🛡️ Infra", "infra-ops"),
    "code": TopicSpec("code", "Code & Architecture", "💻 Code", "code-architect"),
    "smarthome": TopicSpec(
        "smarthome", "Smart Home & Media", "🏠 Smart Home", "smarthome-media"
    ),
    "comms": TopicSpec("comms", "Comms & Office", "📬 Comms & Office", "comms-office"),
    "qa": TopicSpec("qa", "QA & Inspection", "🔍 QA", "qa-inspector"),
    "finance": TopicSpec(
        "finance", "Finance, Contracts & Shopping", "💶 Finance", "finance-legal"
    ),
    "devices": TopicSpec(
        "devices", "Devices & Gaming PC", "🎮 Devices", "devices-worker"
    ),
    "commute": TopicSpec(
        "commute",
        "Health, Commute & Weather",
        "🚆 Mobility & Wetter",
        "health-mobility",
    ),
    "janitor": TopicSpec(
        "janitor", "Janitor & Self-Healing", "🧹 Janitor", "janitor-sre"
    ),
    "assistant": TopicSpec(
        "assistant", "Assistenz & Diverses", "✨ Assistenz", "assistant-general"
    ),
}

TOPIC_SLUGS: tuple[str, ...] = tuple(CANONICAL_TOPICS.keys())


def get_topic_spec(slug: str) -> TopicSpec:
    """Return canonical topic spec, falling back to ``assistant`` for unknown slugs."""
    normalized = slug.strip().lower()
    return CANONICAL_TOPICS.get(normalized, CANONICAL_TOPICS["assistant"])


def _coerce_thread_id(raw: Any, slug: str) -> int | None:
    if isinstance(raw, bool):
        return None
    if isinstance(raw, int) and raw > 0:
        return raw
    if isinstance(raw, str):
        cleaned = raw.strip()
        if cleaned.isdigit() and int(cleaned) > 0:
            return int(cleaned)
    logger.warning("Ignoring invalid thread ID for topic %r: %r", slug, raw)
    return None


def _parse_yaml_mapping(yaml_path: str | Path) -> dict[str, Any]:
    path = Path(yaml_path)
    if not path.is_file():
        return {}
    text = path.read_text(encoding="utf-8")
    try:
        import yaml  # type: ignore[import-untyped]
    except ImportError:
        logger.debug("PyYAML not installed; falling back to minimal YAML parser")
        parsed: dict[str, Any] = {}
        for line in text.splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#") or ":" not in stripped:
                continue
            key, val = stripped.split(":", 1)
            parsed[key.strip()] = val.strip().strip("'\"")
        return parsed
    loaded = yaml.safe_load(text)
    if not isinstance(loaded, dict):
        return {}
    nested = loaded.get("topics")
    if isinstance(nested, dict):
        return nested
    return loaded


def load_topic_thread_map(
    *,
    env: Mapping[str, str] | None = None,
    yaml_path: str | Path | None = None,
) -> dict[str, int]:
    """Load ``slug -> thread_id`` strictly from env JSON or YAML config.

    Priority: ``HERMES_TOPIC_IDS_JSON`` env var overrides ``yaml_path``.
    """
    source_env = env if env is not None else os.environ
    result: dict[str, int] = {}

    if yaml_path is not None:
        raw_yaml = _parse_yaml_mapping(yaml_path)
        for key, value in raw_yaml.items():
            slug = str(key).strip().lower()
            tid = _coerce_thread_id(value, slug)
            if tid is not None:
                result[slug] = tid

    raw_json = source_env.get("HERMES_TOPIC_IDS_JSON", "").strip()
    if raw_json:
        try:
            loaded = json.loads(raw_json)
        except json.JSONDecodeError as exc:
            logger.warning("Invalid HERMES_TOPIC_IDS_JSON payload: %s", exc)
        else:
            if isinstance(loaded, dict):
                for key, value in loaded.items():
                    slug = str(key).strip().lower()
                    tid = _coerce_thread_id(value, slug)
                    if tid is not None:
                        result[slug] = tid
            else:
                logger.warning("HERMES_TOPIC_IDS_JSON must be a JSON object")

    return result


def resolve_thread_id(
    slug: str,
    *,
    env: Mapping[str, str] | None = None,
    yaml_path: str | Path | None = None,
) -> int | None:
    """Resolve a canonical topic slug to its configured thread ID, if present."""
    thread_map = load_topic_thread_map(env=env, yaml_path=yaml_path)
    return thread_map.get(slug.strip().lower())


__all__ = [
    "CANONICAL_TOPICS",
    "TOPIC_SLUGS",
    "TopicSpec",
    "get_topic_spec",
    "load_topic_thread_map",
    "resolve_thread_id",
]
