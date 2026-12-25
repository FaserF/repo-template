"""Centralized MQTT Auto-Discovery & mutual service discovery helper for FaserF HA add-ons."""

from __future__ import annotations

import json
import logging
import os
import time
from dataclasses import dataclass, field
from typing import Any

import aiohttp

_LOGGER = logging.getLogger("ha_addon_base.mqtt")


@dataclass(slots=True)
class MqttBrokerConfig:
    host: str
    port: int = 1883
    username: str = ""
    password: str = ""
    ssl: bool = False
    topic_prefix: str = "faserf"
    discovery_prefix: str = "homeassistant"


@dataclass(slots=True)
class MutualServiceAnnouncement:
    service: str
    instance_id: str
    version: str
    base_url: str
    capabilities: list[str] = field(default_factory=list)
    auth_modes: list[str] = field(
        default_factory=lambda: ["oidc_pkce", "tv_qr_pairing"]
    )
    ws_url: str = ""
    bootstrap_api: str = ""
    backup_api: str = ""
    mqtt_prefix: str = "faserf"

    def to_payload(self) -> dict[str, Any]:
        """Serialize announcement without secrets (enforces mutual-discovery-spec.json)."""
        payload: dict[str, Any] = {
            "service": self.service,
            "instance_id": self.instance_id,
            "version": self.version,
            "base_url": self.base_url.rstrip("/"),
            "capabilities": list(self.capabilities),
            "auth_modes": list(self.auth_modes),
            "mqtt_prefix": self.mqtt_prefix,
            "updated_at": int(time.time()),
        }
        if self.ws_url:
            payload["ws_url"] = self.ws_url
        if self.bootstrap_api:
            payload["bootstrap_api"] = self.bootstrap_api
        if self.backup_api:
            payload["backup_api"] = self.backup_api
        return payload

    def topic(self) -> str:
        prefix = self.mqtt_prefix.strip().strip("/") or "faserf"
        return f"{prefix}/discovery/{self.service}/{self.instance_id}"


def build_ha_discovery_topic(
    component: str, object_id: str, discovery_prefix: str = "homeassistant"
) -> str:
    prefix = discovery_prefix.strip().strip("/") or "homeassistant"
    return f"{prefix}/{component}/{object_id}/config"


def build_ha_entity_payload(
    *,
    device_id: str,
    entity_key: str,
    name: str,
    device_info: dict[str, Any],
    availability_topic: str,
    extra: dict[str, Any],
) -> str:
    payload: dict[str, Any] = {
        "name": name,
        "unique_id": f"{device_id}_{entity_key}",
        "availability_topic": availability_topic,
        "payload_available": "online",
        "payload_not_available": "offline",
        "device": device_info,
    }
    payload.update(extra)
    return json.dumps(payload, separators=(",", ":"))


async def discover_supervisor_mqtt(
    *,
    base_url: str = "http://supervisor",
    token: str | None = None,
    topic_prefix: str = "faserf",
) -> MqttBrokerConfig | None:
    """Resolve HA Mosquitto MQTT service credentials from Supervisor /services/mqtt."""
    sup_tok = (
        token if token is not None else os.environ.get("SUPERVISOR_TOKEN", "")
    ).strip()
    if not sup_tok:
        env_host = os.environ.get("MQTT_HOST", "").strip()
        if not env_host:
            return None
        return MqttBrokerConfig(
            host=env_host,
            port=int(os.environ.get("MQTT_PORT", "1883")),
            username=os.environ.get("MQTT_USERNAME", ""),
            password=os.environ.get("MQTT_PASSWORD", ""),
            ssl=os.environ.get("MQTT_SSL", "").lower() in ("1", "true", "yes"),
            topic_prefix=topic_prefix,
        )

    headers = {"Authorization": f"Bearer {sup_tok}"}
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                f"{base_url.rstrip('/')}/services/mqtt",
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=5),
            ) as resp:
                if resp.status != 200:
                    _LOGGER.debug(
                        "Supervisor /services/mqtt returned HTTP %d", resp.status
                    )
                    return None
                data = (await resp.json()).get("data") or {}
                host = str(data.get("host") or "").strip()
                if not host:
                    return None
                return MqttBrokerConfig(
                    host=host,
                    port=int(data.get("port") or 1883),
                    username=str(data.get("username") or ""),
                    password=str(data.get("password") or ""),
                    ssl=bool(data.get("ssl", False)),
                    topic_prefix=topic_prefix,
                )
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        _LOGGER.debug("Supervisor MQTT discovery failed: %s", exc)
        return None
