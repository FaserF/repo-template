"""Wave 1A root unit tests for shared wire schemas and faserf_addon_sdk push/retry modules."""

from __future__ import annotations

import asyncio
import json
import sys
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[1]
for pkg in ("faserf-ai-core", "faserf-ha-templates", "faserf-addon-sdk"):
    src_dir = str(REPO_ROOT / "packages" / pkg / "src")
    if src_dir not in sys.path:
        sys.path.insert(0, src_dir)

from faserf_addon_sdk import (  # noqa: E402
    ADDON_RETRY_BACKOFF_S,
    DiskBackedRetryQueue,
    NtfyWakePublisher,
    QueuedServiceJob,
    build_ntfy_wake_payload,
    format_webpush_payload,
    make_aiohttp_push_routes,
)
from faserf_ai_core import NotificationEnvelope, PresenceAttentionState  # noqa: E402


def test_shared_notification_wire_schemas_match_dataclasses() -> None:
    env_schema_path = (
        REPO_ROOT / "shared" / "notifications" / "notification-envelope.schema.json"
    )
    att_schema_path = (
        REPO_ROOT / "shared" / "notifications" / "presence-attention.schema.json"
    )

    env_schema = json.loads(env_schema_path.read_text(encoding="utf-8"))
    att_schema = json.loads(att_schema_path.read_text(encoding="utf-8"))

    for schema in (env_schema, att_schema):
        dumped = json.dumps(schema).lower()
        assert schema["$schema"] == "https://json-schema.org/draft/2020-12/schema"
        assert "fabi" + "seitz" not in dumped
        assert "100.64." not in dumped
    assert env_schema["version"] == "2.0.0"
    assert att_schema["version"] == "1.0.0"

    env = NotificationEnvelope(
        id="e-100", topic="infra", triage_tier="normal", message="Ping"
    )
    env_keys = set(env.to_dict().keys())
    env_schema_keys = set(env_schema["properties"].keys())
    assert env_keys <= env_schema_keys
    assert set(env_schema["required"]) <= env_keys

    att = PresenceAttentionState(
        device_id="tv-1", platform="android_tv", last_active_ts=123.0
    )
    assert set(att.to_dict().keys()) == set(att_schema["properties"].keys())


def test_addon_sdk_webpush_ntfy_publisher_and_routes() -> None:
    wp = format_webpush_payload(
        title="Hub Alert",
        message="Update bereit",
        notification_id="n-1",
        topic="infra",
        triage_tier="urgent",
        actions=[{"id": "apply", "label": "Installieren"}],
        url="/updates",
    )
    assert wp["requireInteraction"] is True
    assert wp["silent"] is False
    assert wp["actions"] == [{"action": "apply", "title": "Installieren"}]
    assert wp["data"]["url"] == "/updates"

    wake = build_ntfy_wake_payload(
        ntfy_topic="faserf-wake",
        message="wake",
        triage_tier="digest",
    )
    assert wake["priority"] == 2

    sent_calls: list[tuple[str, dict[str, Any], dict[str, str]]] = []

    async def _fake_transport(
        url: str, payload: dict[str, Any], headers: dict[str, str], _timeout: float
    ) -> dict[str, Any]:
        sent_calls.append((url, payload, headers))
        return {"id": "ntfy-msg-1"}

    pub = NtfyWakePublisher(
        "https://ntfy.example.org/",
        default_topic="launcher-wake",
        auth_token="tok_secret_99",
        transport=_fake_transport,
    )
    res = asyncio.run(pub.publish_wake(triage_tier="urgent", title="Wake"))
    assert res["ok"] is True
    assert res["id"] == "ntfy-msg-1"
    assert sent_calls[0][1]["priority"] == 5
    assert sent_calls[0][2]["Authorization"] == "Bearer tok_secret_99"

    async def _err_transport(*_args: Any) -> dict[str, Any]:
        raise RuntimeError("auth failed for tok_secret_99")

    pub_err = NtfyWakePublisher(
        "https://ntfy.example.org",
        default_topic="launcher-wake",
        auth_token="tok_secret_99",
        transport=_err_transport,
    )
    err_res = asyncio.run(pub_err.publish_wake())
    assert err_res["ok"] is False
    assert "tok_secret_99" not in err_res["error"]

    routes = make_aiohttp_push_routes(
        vapid_public_key="BPubKey123", ntfy_server_url="https://ntfy.example.org"
    )
    assert len(routes) == 3


def test_addon_sdk_disk_backed_retry_queue(tmp_path: Path) -> None:
    assert ADDON_RETRY_BACKOFF_S == (5.0, 30.0, 120.0, 600.0, 1800.0)
    now = 50_000.0
    q_path = tmp_path / "retry_jobs.json"
    queue = DiskBackedRetryQueue(q_path, clock=lambda: now)

    j1 = asyncio.run(
        queue.enqueue(
            "aegisbot_webhook",
            {"text": "Alert 1"},
            idempotency_key="job-1",
            replace_tag="svc:db",
        )
    )
    j2 = asyncio.run(
        queue.enqueue(
            "aegisbot_webhook",
            {"text": "Alert 2"},
            idempotency_key="job-2",
            replace_tag="svc:db",
            reconcile_silent=True,
        )
    )
    assert j1.job_id == j2.job_id
    assert j2.occurrence_count == 2
    assert j2.reconcile_silent is True

    reloaded = DiskBackedRetryQueue(q_path, clock=lambda: now)
    asyncio.run(reloaded.load())
    assert len(reloaded) == 1

    delivered_payloads: list[QueuedServiceJob] = []

    async def _sender(job: QueuedServiceJob) -> bool:
        delivered_payloads.append(job)
        return True

    async def _probe(target: str) -> bool:
        return target == "aegisbot_webhook"

    done = asyncio.run(reloaded.drain_due(_sender, health_probe=_probe))
    assert len(done) == 1
    assert len(reloaded) == 0
    assert delivered_payloads[0].reconcile_silent is True
