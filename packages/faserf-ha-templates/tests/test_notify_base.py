"""Unit tests for faserf_ha_templates.notify_base and hermes_notify_blueprint.yaml."""

from __future__ import annotations

import asyncio
from pathlib import Path

import yaml
from faserf_ha_templates import (
    CANONICAL_TOPIC_SLUGS,
    TRIAGE_TIERS,
    FaserfBotApi9NotifyEntity,
    build_bot_api9_notification_payload,
)


class _DummyNotifyEntity(FaserfBotApi9NotifyEntity):
    default_topic = "infra"

    def __init__(self) -> None:
        self.sent: list[dict[str, object]] = []

    async def _async_dispatch_payload(self, payload: dict[str, object]) -> None:
        self.sent.append(payload)


def test_notify_entity_builds_bot_api9_payload() -> None:
    entity = _DummyNotifyEntity()
    payload = asyncio.run(
        entity.async_send_message(
            "Bitte prüfen Sie Ihren Dienst.",
            title="Warnung",
            data={
                "triage_tier": "urgent",
                "tag": "svc:down",
                "replace_tag": "svc:down",
                "expandable_details": "stderr: timeout <30s>",
                "copy_buttons": [{"label": "Logs", "copy_text": "docker logs app"}],
                "feedback": True,
                "effect": "fire",
            },
        )
    )
    assert len(entity.sent) == 1
    assert payload["topic"] == "infra"
    assert payload["triage_tier"] == "urgent"
    assert payload["disable_notification"] is False
    assert payload["tag"] == "svc:down"
    assert payload["replace_tag"] == "svc:down"
    assert "Bitte prüfe deinen Dienst." in payload["text"]
    assert "<blockquote expandable>" in payload["text"]
    assert payload["message_effect_id"] == "5104841245755180586"
    rows = payload["reply_markup"]["inline_keyboard"]
    assert rows[0][0]["copy_text"] == {"text": "docker logs app"}
    assert len(rows[1]) == 3


def test_notify_payload_digest_and_unknown_fallbacks() -> None:
    payload = build_bot_api9_notification_payload(
        message="Zusammenfassung",
        topic="unknown_slug",
        triage_tier="digest",
    )
    assert payload["topic"] == "assistant"
    assert payload["triage_tier"] == "digest"
    assert payload["disable_notification"] is True


def test_hermes_notify_blueprint_has_all_topics_tiers_and_no_private_ids() -> None:
    bp_path = (
        Path(__file__).resolve().parents[3]
        / "templates"
        / "ha-integration"
        / "blueprints"
        / "hermes_notify_blueprint.yaml"
    )
    raw = bp_path.read_text(encoding="utf-8")
    forbidden = (
        "305" + "748",
        "312" + "249",
        "649" + "657901",
        "fabi" + "an",
        "fabi" + "seitz",
    )
    for token in forbidden:
        assert token not in raw.lower()

    class _HaYamlLoader(yaml.SafeLoader):
        pass

    _HaYamlLoader.add_constructor(
        "!input",
        lambda loader, node: f"!input:{loader.construct_scalar(node)}",
    )
    data = yaml.load(raw, Loader=_HaYamlLoader)  # noqa: S506
    inputs = data["blueprint"]["input"]
    topic_opts = [
        opt["value"] for opt in inputs["topic"]["selector"]["select"]["options"]
    ]
    tier_opts = [
        opt["value"] for opt in inputs["triage_tier"]["selector"]["select"]["options"]
    ]
    assert tuple(topic_opts) == CANONICAL_TOPIC_SLUGS
    assert tuple(tier_opts) == TRIAGE_TIERS
