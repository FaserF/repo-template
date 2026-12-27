"""Generic MCPHub/ADB and MQTT fleet deployment triggers (zero hardcoded hosts)."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from typing import Any, Protocol

from faserf_morphe.models import DeployTarget, ReleaseArtifact


class HttpPoster(Protocol):
    """Injectable HTTP POST callable returning (status_code, body, response_headers)."""

    def __call__(
        self,
        url: str,
        payload: dict[str, Any],
        *,
        headers: dict[str, str],
        timeout: int,
    ) -> tuple[int, str, dict[str, str]]: ...


@dataclass(frozen=True)
class DeployResult:
    """Outcome of triggering deployment against a single DeployTarget."""

    target_name: str
    transport: str
    success: bool
    skipped: bool = False
    status_code: int = 0
    detail: str = ""


def resolve_package_name(
    apk_name: str,
    package_map: Mapping[str, str] | None = None,
) -> str:
    """Resolve Android package ID from an explicit caller-supplied prefix map."""
    if not package_map or not apk_name:
        return ""
    lowered = apk_name.lower()
    for prefix in sorted(package_map, key=len, reverse=True):
        if lowered.startswith(prefix.lower()):
            return package_map[prefix]
    return ""


def _default_http_post(
    url: str,
    payload: dict[str, Any],
    *,
    headers: dict[str, str],
    timeout: int,
) -> tuple[int, str, dict[str, str]]:
    req_headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
        **headers,
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers=req_headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return (
                resp.status,
                resp.read().decode("utf-8", errors="replace"),
                resp_headers,
            )
    except urllib.error.HTTPError as exc:
        resp_headers = {k.lower(): v for k, v in exc.headers.items()} if exc.headers else {}
        return exc.code, exc.read().decode("utf-8", errors="replace"), resp_headers
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return 0, f"Network error: {exc}", {}


def _build_auth_headers(target: DeployTarget) -> dict[str, str]:
    headers = dict(target.headers)
    if target.token and "Authorization" not in headers:
        headers["Authorization"] = f"Bearer {target.token}"
    return headers


def deploy_to_mcphub_adb(
    target: DeployTarget,
    artifacts: Sequence[ReleaseArtifact],
    *,
    http_post: HttpPoster | None = None,
    tool_name: str = "smarthome-launcher-launcher_install_apk",
) -> DeployResult:
    """Trigger APK installation through a configured MCPHub Streamable HTTP endpoint."""
    if not target.enabled:
        return DeployResult(target.name, target.transport, True, skipped=True, detail="disabled")
    if not target.endpoint:
        return DeployResult(target.name, target.transport, False, detail="missing endpoint")
    if not artifacts:
        return DeployResult(target.name, target.transport, True, skipped=True, detail="no artifacts")

    poster = http_post or _default_http_post
    headers = _build_auth_headers(target)

    init_payload = {
        "jsonrpc": "2.0",
        "id": 0,
        "method": "initialize",
        "params": {
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": {"name": "faserf-morphe-core", "version": "0.1.0"},
        },
    }
    init_status, init_body, init_headers = poster(
        target.endpoint,
        init_payload,
        headers=headers,
        timeout=min(target.timeout_seconds, 30),
    )
    if init_status >= 400 or init_status == 0:
        return DeployResult(
            target.name,
            target.transport,
            False,
            status_code=init_status,
            detail=f"MCP initialize failed: {init_body[:200]}",
        )

    session_id = init_headers.get("mcp-session-id", "")
    if session_id:
        headers["mcp-session-id"] = session_id

    for idx, artifact in enumerate(artifacts, start=1):
        call_payload = {
            "jsonrpc": "2.0",
            "id": idx,
            "method": "tools/call",
            "params": {
                "name": tool_name,
                "arguments": {
                    "device": target.device_id,
                    "apk_name": artifact.name,
                    "url": artifact.url,
                    "sha256": artifact.sha256,
                    "package_name": artifact.package_name,
                },
            },
        }
        status, body, _ = poster(
            target.endpoint,
            call_payload,
            headers=headers,
            timeout=target.timeout_seconds,
        )
        if status >= 400 or status == 0:
            return DeployResult(
                target.name,
                target.transport,
                False,
                status_code=status,
                detail=f"ADB deploy failed for {artifact.name}: {body[:200]}",
            )

    return DeployResult(
        target.name,
        target.transport,
        True,
        status_code=200,
        detail=f"dispatched {len(artifacts)} artifact(s)",
    )


def publish_mqtt_trigger(
    target: DeployTarget,
    artifacts: Sequence[ReleaseArtifact],
    *,
    http_post: HttpPoster | None = None,
) -> DeployResult:
    """Publish a generic MQTT update trigger payload to a configured HTTP bridge."""
    if not target.enabled:
        return DeployResult(target.name, target.transport, True, skipped=True, detail="disabled")
    if not target.endpoint:
        return DeployResult(target.name, target.transport, False, detail="missing endpoint")
    if not artifacts:
        return DeployResult(target.name, target.transport, True, skipped=True, detail="no artifacts")

    poster = http_post or _default_http_post
    headers = _build_auth_headers(target)
    payload = {
        "topic": target.topic,
        "device_id": target.device_id,
        "artifacts": [
            {
                "name": item.name,
                "app_name": item.app_name,
                "package_name": item.package_name,
                "version": item.version,
                "version_code": item.version_code,
                "arch": item.arch,
                "sha256": item.sha256,
                "url": item.url,
            }
            for item in artifacts
        ],
    }
    status, body, _ = poster(
        target.endpoint,
        payload,
        headers=headers,
        timeout=target.timeout_seconds,
    )
    ok = 200 <= status < 300
    return DeployResult(
        target.name,
        target.transport,
        ok,
        status_code=status,
        detail=body[:200] if not ok else f"published {len(artifacts)} artifact(s)",
    )


def deploy_to_targets(
    targets: Sequence[DeployTarget],
    artifacts: Sequence[ReleaseArtifact],
    *,
    http_post: HttpPoster | None = None,
) -> list[DeployResult]:
    """Dispatch artifacts to all configured targets based on transport type."""
    results: list[DeployResult] = []
    for target in targets:
        transport = target.transport.lower().strip()
        if transport == "mcphub_adb":
            results.append(deploy_to_mcphub_adb(target, artifacts, http_post=http_post))
        elif transport == "mqtt":
            results.append(publish_mqtt_trigger(target, artifacts, http_post=http_post))
        else:
            results.append(
                DeployResult(
                    target.name,
                    target.transport,
                    False,
                    detail=f"unsupported transport {target.transport!r}",
                )
            )
    return results
