"""Unit tests for faserf_ai_core.topics."""

from __future__ import annotations

import json
from pathlib import Path

from faserf_ai_core.topics import (
    CANONICAL_TOPICS,
    get_topic_spec,
    load_topic_thread_map,
    resolve_thread_id,
)


def test_canonical_topics_contract() -> None:
    expected = {
        "infra": ("Infra & Ops", "🛡️ Infra", "infra-ops"),
        "code": ("Code & Architecture", "💻 Code", "code-architect"),
        "smarthome": ("Smart Home & Media", "🏠 Smart Home", "smarthome-media"),
        "comms": ("Comms & Office", "📬 Comms & Office", "comms-office"),
        "qa": ("QA & Inspection", "🔍 QA", "qa-inspector"),
        "finance": ("Finance, Contracts & Shopping", "💶 Finance", "finance-legal"),
        "devices": ("Devices & Gaming PC", "🎮 Devices", "devices-worker"),
        "commute": (
            "Health, Commute & Weather",
            "🚆 Mobility & Wetter",
            "health-mobility",
        ),
        "janitor": ("Janitor & Self-Healing", "🧹 Janitor", "janitor-sre"),
        "assistant": ("Assistenz & Diverses", "✨ Assistenz", "assistant-general"),
    }
    assert set(CANONICAL_TOPICS.keys()) == set(expected.keys())
    for slug, tup in expected.items():
        assert CANONICAL_TOPICS[slug].as_tuple() == tup


def test_get_topic_spec_fallback() -> None:
    assert get_topic_spec("INFRA").agent_key == "infra-ops"
    assert get_topic_spec("nonexistent").slug == "assistant"


def test_load_topic_thread_map_env_and_yaml(tmp_path: Path) -> None:
    cfg = tmp_path / "topics.yaml"
    cfg.write_text(
        "topics:\n  infra: 101\n  code: '202'\n  bad: nope\n", encoding="utf-8"
    )

    env = {"HERMES_TOPIC_IDS_JSON": json.dumps({"code": 999, "qa": "303", "zero": 0})}
    mapping = load_topic_thread_map(env=env, yaml_path=cfg)
    assert mapping == {"infra": 101, "code": 999, "qa": 303}
    assert resolve_thread_id("qa", env=env, yaml_path=cfg) == 303
    assert resolve_thread_id("assistant", env=env, yaml_path=cfg) is None


def test_load_topic_thread_map_invalid_json_returns_empty() -> None:
    assert load_topic_thread_map(env={"HERMES_TOPIC_IDS_JSON": "{broken"}) == {}
