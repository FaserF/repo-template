"""Reusable Home Assistant Fleet A2A aggregation and orchestration helpers."""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

A2A_PROTOCOL_VERSION = "0.2"


def build_fleet_agent_card(
    *,
    name: str,
    description: str,
    url: str,
    version: str,
    peers: list[dict[str, Any]],
    capabilities: list[str] | None = None,
    metadata: dict[str, Any] | None = None,
    default_input_modes: list[str] | None = None,
    default_output_modes: list[str] | None = None,
) -> dict[str, Any]:
    """Aggregate peer A2A cards/descriptors into a fleet-level AgentCard."""
    aggregated_skills: list[dict[str, Any]] = []
    seen_skill_keys: set[tuple[str, str]] = set()
    peer_summaries: list[dict[str, Any]] = []
    online_count = 0

    for peer in peers:
        peer_id = str(
            peer.get("id") or peer.get("node_id") or peer.get("name") or "unknown"
        )
        online = bool(peer.get("online", True))
        if online:
            online_count += 1
        peer_summaries.append(
            {
                "id": peer_id,
                "name": str(peer.get("name") or peer_id),
                "online": online,
                "url": str(peer.get("url") or ""),
            }
        )
        for skill in peer.get("skills") or ():
            if not isinstance(skill, dict):
                continue
            skill_id = str(skill.get("id") or skill.get("name") or "")
            key = (peer_id, skill_id)
            if key in seen_skill_keys:
                continue
            seen_skill_keys.add(key)
            entry = dict(skill)
            entry.setdefault("peer", peer_id)
            aggregated_skills.append(entry)

    merged_meta: dict[str, Any] = {
        "fleet_size": len(peers),
        "online_peers": online_count,
        "peers": peer_summaries,
    }
    if metadata:
        merged_meta.update(metadata)

    return {
        "name": name,
        "description": description,
        "url": url,
        "version": version,
        "protocolVersion": A2A_PROTOCOL_VERSION,
        "capabilities": list(
            capabilities
            if capabilities is not None
            else ["agents/discover", "agents/status", "a2a_orchestrate"]
        ),
        "defaultInputModes": list(
            default_input_modes
            if default_input_modes is not None
            else ["text/plain", "application/json"]
        ),
        "defaultOutputModes": list(
            default_output_modes
            if default_output_modes is not None
            else ["text/plain", "application/json"]
        ),
        "skills": aggregated_skills,
        "metadata": merged_meta,
    }


def wrap_a2a_error(
    peer: str,
    error: Exception | str,
    *,
    code: int = -32603,
) -> dict[str, Any]:
    """Return a normalized A2A peer error entry."""
    return {
        "peer": peer,
        "ok": False,
        "result": None,
        "error": {"code": code, "message": str(error)},
        "score": 0.0,
    }


def orchestrate_a2a_results(
    results: list[dict[str, Any]],
    *,
    strategy: str = "best",
    selector: Callable[[dict[str, Any]], float] | None = None,
) -> dict[str, Any]:
    """Aggregate peer responses for ``a2a_orchestrate`` (``best`` or ``all``)."""
    succeeded: list[dict[str, Any]] = []
    failed: list[dict[str, Any]] = []

    for entry in results:
        peer = str(entry.get("peer") or entry.get("node_id") or "unknown")
        has_error = bool(entry.get("error"))
        is_ok = bool(entry.get("ok", not has_error)) and not has_error
        if is_ok:
            succeeded.append(dict(entry, peer=peer, ok=True))
        else:
            err = entry.get("error")
            if not isinstance(err, dict):
                err = {"code": -32603, "message": str(err or "Unknown peer error")}
            failed.append(
                {
                    "peer": peer,
                    "ok": False,
                    "result": None,
                    "error": err,
                    "score": float(entry.get("score") or 0.0),
                }
            )

    mode = strategy.strip().lower()
    if mode == "all":
        return {
            "ok": bool(succeeded),
            "strategy": "all",
            "total": len(results),
            "succeeded_count": len(succeeded),
            "failed_count": len(failed),
            "results": succeeded,
            "errors": failed,
        }

    score_fn = selector or (lambda item: float(item.get("score") or 0.0))
    if not succeeded:
        return {
            "ok": False,
            "strategy": "best",
            "total": len(results),
            "selected": None,
            "error": (
                failed[0]["error"]
                if failed
                else {"code": -32603, "message": "No peer results available"}
            ),
            "errors": failed,
        }

    best = max(succeeded, key=score_fn)
    return {
        "ok": True,
        "strategy": "best",
        "total": len(results),
        "selected": best,
        "result": best.get("result"),
        "errors": failed,
    }


__all__ = [
    "A2A_PROTOCOL_VERSION",
    "build_fleet_agent_card",
    "orchestrate_a2a_results",
    "wrap_a2a_error",
]
