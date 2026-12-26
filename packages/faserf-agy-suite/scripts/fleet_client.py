"""Unified zero-dependency Fleet discovery, scoring, A2A JSON-RPC 2.0, and auto-wake client."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from typing import Any

from config_store import load_config
from mcphub_proxy import call_mcphub_tool


def env_token() -> str:
    """Return the first configured cluster authentication token."""
    return (
        os.environ.get("CLUSTER_API_KEY") or os.environ.get("AGY_API_TOKEN") or os.environ.get("SUPERVISOR_TOKEN") or ""
    ).strip()


def http_json(
    url: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    token: str = "",
    timeout: float = 15.0,
) -> tuple[int, dict[str, Any]]:
    """Perform an HTTP JSON request and return (status_code, parsed_dict)."""
    headers = {"Accept": "application/json"}
    data = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip() else {}
            return resp.status, (parsed if isinstance(parsed, dict) else {"data": parsed})
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        try:
            parsed = json.loads(raw) if raw.strip() else {"error": str(exc)}
        except json.JSONDecodeError:
            parsed = {"error": raw or str(exc)}
        return exc.code, (parsed if isinstance(parsed, dict) else {"error": str(parsed)})
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return 0, {"ok": False, "error": str(exc)}


@dataclass
class CandidateNode:
    """Normalized routing candidate for hardware-, quota-, and domain-aware scoring."""

    name: str
    url: str
    runtime: str = "agy"
    role: str = "worker"
    online: bool = False
    sleeping: bool = False
    busy: bool = False
    quota_exhausted: bool = False
    quota_pct: float | None = None
    ram_free_mb: float | None = None
    cpu_load_pct: float | None = None
    battery_pct: float | None = None
    on_battery: bool = False
    require_approval: bool = False
    capabilities: tuple[str, ...] = field(default_factory=tuple)
    domains: tuple[str, ...] = field(default_factory=tuple)
    keywords: tuple[str, ...] = field(default_factory=tuple)


def load_nodes() -> list[dict[str, Any]]:
    """Discover fleet nodes from FLEET_NODES_JSON, config.json, CLUSTER_PEERS, HA_URL, and local :7681."""
    nodes: list[dict[str, Any]] = []
    seen: set[str] = set()

    def _add(item: dict[str, Any]) -> None:
        url = str(item.get("url") or "").strip().rstrip("/")
        if not url or url in seen:
            return
        seen.add(url)
        nodes.append(
            {
                "name": str(item.get("name") or url),
                "url": url,
                "role": str(item.get("role") or "worker"),
                "require_approval": bool(item.get("require_approval", False)),
                "capabilities": list(item.get("capabilities") or []),
                "domains": [str(d).strip().lower() for d in (item.get("domains") or []) if str(d).strip()],
                "keywords": [str(k).strip().lower() for k in (item.get("keywords") or []) if str(k).strip()],
                "wake_tool": str(item.get("wake_tool") or "").strip(),
                "wake_args": dict(item.get("wake_args") or {}) if isinstance(item.get("wake_args"), dict) else {},
            }
        )

    raw_json = os.environ.get("FLEET_NODES_JSON", "").strip()
    if raw_json:
        try:
            parsed = json.loads(raw_json)
            if isinstance(parsed, list):
                for entry in parsed:
                    if isinstance(entry, dict):
                        _add(entry)
        except json.JSONDecodeError as exc:
            raise RuntimeError(f"Invalid FLEET_NODES_JSON: {exc}") from exc

    cfg_nodes = load_config().get("services", {}).get("fleet_nodes") or []
    if isinstance(cfg_nodes, list):
        for entry in cfg_nodes:
            if isinstance(entry, dict):
                _add(entry)

    ha_url = os.environ.get("HA_URL", "").strip().rstrip("/")
    if ha_url:
        _add({"name": "ha", "url": ha_url, "role": "home-assistant", "capabilities": ["home-assistant"]})

    for peer in os.environ.get("CLUSTER_PEERS", "").split(","):
        p = peer.strip().rstrip("/")
        if p:
            _add({"name": p, "url": p, "role": "worker"})

    if not nodes:
        _add({"name": "local", "url": "http://127.0.0.1:7681", "role": "local"})
    return nodes


def discover_peers() -> list[str]:
    """Return unique fleet peer base URLs."""
    return [n["url"] for n in load_nodes()]


def _approval_keywords() -> tuple[str, ...]:
    configured = load_config().get("modules", {}).get("fswarm", {}).get("approval_keywords") or []
    return tuple(str(k).strip().lower() for k in configured if str(k).strip()) or ("gpu", "cuda", "workstation", "desktop")


def score_candidate(node: CandidateNode, task: str = "") -> dict[str, Any]:
    """Compute deterministic routing score enforcing RAM, CPU, battery, and approval guards."""
    low = task.lower()
    score = 0.0
    reasons: list[str] = []
    eligible = True

    if node.require_approval or (low and any(k in low for k in _approval_keywords())):
        return {
            "name": node.name,
            "url": node.url,
            "eligible": False,
            "score": -10.0,
            "reason": "approval_required",
            "reasons": ["approval_required"],
        }

    if node.ram_free_mb is not None and node.ram_free_mb < 512:
        return {"name": node.name, "url": node.url, "eligible": False, "score": -100.0, "reason": "low_ram", "reasons": ["low_ram"]}
    if node.on_battery and node.battery_pct is not None and node.battery_pct < 25:
        return {"name": node.name, "url": node.url, "eligible": False, "score": -100.0, "reason": "low_battery", "reasons": ["low_battery"]}

    if node.online:
        score += 40.0
        reasons.append("online")
    elif node.sleeping:
        score += 12.0
        reasons.append("sleeping_wakeable")
    else:
        eligible = False
        score -= 400.0
        reasons.append("offline")

    if node.quota_exhausted:
        score -= 200.0
        reasons.append("quota_exhausted")
    elif node.quota_pct is not None:
        score += max(0.0, min(100.0, node.quota_pct)) * 0.4
        reasons.append(f"quota:{round(node.quota_pct, 1)}%")

    if any(k in low for k in ("home assistant", "homeassistant", "ha ", "ha-", "hassio", "/config", "addon", "supervisor")):
        if "ha" in node.name.lower() or "home-assistant" in node.capabilities or "home-assistant" in node.role.lower():
            score += 50.0
            reasons.append("ha_domain_match")

    if any(k in low for k in ("docker", "gradle", "build", "pytest", "compile", "multi-repo", "heavy")):
        if node.ram_free_mb is not None and node.ram_free_mb >= 4096:
            score += 30.0
            reasons.append("high_ram_for_heavy")
        if "worker" in node.role.lower() or "heavy" in node.capabilities or "worker" in node.name.lower():
            score += 40.0
            reasons.append("worker_domain_match")

    if low and any(tok in low for tok in (*node.domains, *node.keywords)):
        score += 25.0
        reasons.append("domain_match")

    if node.cpu_load_pct is not None and node.cpu_load_pct >= 90.0:
        score -= 25.0
        reasons.append("cpu_saturated")
    if node.ram_free_mb is not None:
        score += min(20.0, node.ram_free_mb / 1024.0)
    if node.busy:
        score -= 18.0
        reasons.append("busy")

    return {
        "name": node.name,
        "url": node.url,
        "eligible": eligible,
        "score": round(score, 2),
        "reason": "ok" if eligible else (reasons[0] if reasons else "ineligible"),
        "reasons": reasons,
    }


def rank_candidates(candidates: list[CandidateNode], task: str = "") -> list[dict[str, Any]]:
    """Rank candidates eligible-first, highest score first."""
    scored = [score_candidate(c, task) for c in candidates]
    scored.sort(key=lambda item: (item["eligible"], item["score"]), reverse=True)
    return scored


def _extract_mcphub_json(res: dict[str, Any]) -> Any:
    """Extract JSON payload from an MCPHub tool response."""
    result = res.get("result")
    if isinstance(result, dict):
        if isinstance(result.get("structuredContent"), dict):
            return result["structuredContent"]
        content = result.get("content")
        if isinstance(content, list):
            for item in content:
                if not isinstance(item, dict):
                    continue
                text = str(item.get("text") or "").strip()
                if not text:
                    continue
                for marker in ("{", "["):
                    idx = text.find(marker)
                    if idx >= 0:
                        try:
                            return json.loads(text[idx:])
                        except json.JSONDecodeError:
                            continue
                return {"text": text}
    return result


def _fleet_status_via_mcphub(cfg: dict[str, Any], timeout: float) -> list[dict[str, Any]] | None:
    """Query fleet node status via configured MCPHub tool when prefer_transport=mcphub-first."""
    prefer = str(cfg.get("modules", {}).get("fleet", {}).get("prefer_transport") or "mcphub-first").strip().lower()
    mcphub_url = str(cfg.get("services", {}).get("mcphub_url") or "").strip()
    tool = str(cfg.get("modules", {}).get("fswarm", {}).get("fleet_status_tool") or "").strip()
    if prefer != "mcphub-first" or not mcphub_url or not tool:
        return None
    res = call_mcphub_tool(tool, {}, timeout_s=int(max(6, timeout * 2)))
    if not res.get("ok"):
        return None
    payload = _extract_mcphub_json(res)
    raw_nodes = payload.get("nodes") if isinstance(payload, dict) else (payload if isinstance(payload, list) else None)
    if not isinstance(raw_nodes, list):
        return None

    configured = load_nodes()
    meta_by_key: dict[str, dict[str, Any]] = {}
    for entry in configured:
        for key in (entry.get("name"), *(entry.get("keywords") or [])):
            tok = str(key or "").strip().lower()
            if tok and tok not in meta_by_key:
                meta_by_key[tok] = entry

    def _norm(entry: dict[str, Any], name: str, url: str, role: str, *, online: bool, detail: str, state: str, raw: dict[str, Any] | None = None) -> dict[str, Any]:
        r = raw or {}
        running = bool(r.get("running"))
        quota_ex = bool(r.get("quota_exhausted"))
        return {
            "name": name, "url": url, "role": role, "online": online, "ok": online,
            "http_status": 200 if online else 0, "detail": detail, "transport": "mcphub",
            "state": state, "acp_connected": bool(r.get("acp_connected")),
            "node": r.get("node") or name, "active_account": r.get("active_account"),
            "running": running, "agents_running": int(r.get("agents_running") or (1 if running else 0)),
            "context_usage_pct": r.get("context_usage_pct"),
            "gemini_5h_remaining_pct": r.get("gemini_5h_remaining_pct"),
            "hardware": r.get("hardware") if isinstance(r.get("hardware"), dict) else {},
            "require_approval": bool(entry.get("require_approval", False)),
            "quota_exhausted": quota_ex, "quota_available": online and not quota_ex,
            "domains": list(entry.get("domains") or []), "capabilities": list(entry.get("capabilities") or []),
        }

    merged: list[dict[str, Any]] = []
    seen_meta: set[str] = set()
    for item in raw_nodes:
        if not isinstance(item, dict):
            continue
        raw_keys = [str(item.get(k) or "").strip().lower() for k in ("node", "name", "remote_name")]
        meta = next((meta_by_key[k] for k in raw_keys if k and k in meta_by_key), {})
        name = str(meta.get("name") or item.get("node") or item.get("name") or "node")
        seen_meta.add(name.lower())
        online = bool(item.get("online"))
        state = str(item.get("state") or ("idle" if online else "offline"))
        merged.append(_norm(
            meta, name, str(meta.get("url") or item.get("url") or ""),
            str(meta.get("role") or item.get("instance_type") or "worker"),
            online=online, detail=f"mcphub:{state}" + (" (acp)" if item.get("acp_connected") else ""),
            state=state, raw=item,
        ))
    for entry in configured:
        if entry["name"].lower() not in seen_meta and entry.get("require_approval"):
            merged.append(_norm(entry, entry["name"], entry["url"], entry["role"], online=False, detail="mcphub:not_reported (approval-gated)", state="unknown"))
    return merged


def _probe_node_status(node: dict[str, Any], token: str, timeout: float) -> dict[str, Any]:
    url = node["url"]
    code, data = http_json(f"{url}/api/status", token=token, timeout=timeout)
    ok = code == 200 and bool(data.get("ok", True))
    detail = f"HTTP {code} (/api/status)" if code else str(data.get("error") or "unreachable")[:100]
    # Short-circuit on code == 0 (timeout / connection refused) to avoid 3x timeout cascades
    if not ok and code in (404, 405, 501):
        for probe in ("/.well-known/agent.json", "/health"):
            pcode, pdata = http_json(f"{url}{probe}", token=token, timeout=timeout)
            if 200 <= pcode < 300:
                ok, code, data, detail = True, pcode, pdata, f"HTTP {pcode} ({probe})"
                break
    hw = data.get("hardware") if isinstance(data.get("hardware"), dict) else {}
    return {
        "name": node["name"],
        "url": url,
        "role": node["role"],
        "online": ok,
        "ok": ok,
        "http_status": code,
        "detail": detail,
        "transport": "http",
        "node": data.get("node"),
        "active_account": data.get("active_account"),
        "running": data.get("running"),
        "agents_running": data.get("agents_running"),
        "context_usage_pct": data.get("context_usage_pct"),
        "hardware": hw,
        "require_approval": node["require_approval"],
        "quota_exhausted": bool(data.get("quota_exhausted")),
        "quota_available": bool(data.get("healthy_accounts", 0) > 0)
        or (bool(data.get("authenticated")) and not bool(data.get("quota_exhausted"))),
    }


def fleet_status(*, timeout: float = 5.0, cfg: dict[str, Any] | None = None) -> list[dict[str, Any]]:
    """Query fleet health via MCPHub-first (when configured), falling back to parallel HTTP probes."""
    active_cfg = cfg if cfg is not None else load_config()
    via_hub = _fleet_status_via_mcphub(active_cfg, timeout)
    if via_hub is not None:
        return via_hub
    token = env_token()
    nodes = load_nodes()
    if not nodes:
        return []
    with ThreadPoolExecutor(max_workers=min(8, len(nodes))) as pool:
        return list(pool.map(lambda node: _probe_node_status(node, token, timeout), nodes))


def a2a_card(url: str, *, token: str = "", timeout: float = 10.0) -> tuple[int, dict[str, Any]]:
    """Fetch a node's public A2A AgentCard."""
    return http_json(f"{url.rstrip('/')}/.well-known/agent.json", token=token or env_token(), timeout=timeout)


def a2a_rpc(
    url: str,
    method: str,
    params: dict[str, Any] | None = None,
    *,
    token: str = "",
    timeout: float = 120.0,
) -> tuple[int, dict[str, Any]]:
    """Invoke a JSON-RPC 2.0 method on an A2A endpoint and return (status, payload)."""
    endpoint = url.rstrip("/")
    if not endpoint.endswith("/a2a"):
        endpoint = f"{endpoint}/a2a"
    payload = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}
    return http_json(endpoint, method="POST", payload=payload, token=token or env_token(), timeout=timeout)


def a2a_call(
    url: str,
    method: str,
    params: dict[str, Any] | None = None,
    *,
    token: str = "",
    timeout: float = 20.0,
) -> Any:
    """Invoke a JSON-RPC 2.0 method on an A2A-compatible endpoint."""
    code, data = a2a_rpc(url, method, params, token=token, timeout=timeout)
    if code == 0 or code >= 400:
        raise RuntimeError(f"A2A HTTP {code}: {str(data.get('error') or data)[:240]}")
    return data


def dispatch_sdk_run(
    url: str,
    prompt: str,
    *,
    timeout: int = 120,
    model: str = "",
    session_id: str = "",
    cwd: str = "",
    allow_busy_fork: bool = False,
    auto_compact_pct: float | None = None,
    token: str = "",
) -> tuple[int, dict[str, Any]]:
    """Dispatch a prompt directly to a node's /api/sdk/run endpoint."""
    body: dict[str, Any] = {"prompt": prompt, "timeout": timeout}
    if model:
        body["model"] = model
    if session_id:
        body["session_id"] = session_id
    if cwd:
        body["cwd"] = cwd
    if allow_busy_fork:
        body["allow_busy_fork"] = True
    if auto_compact_pct is not None:
        body["auto_compact_threshold_pct"] = auto_compact_pct
    return http_json(
        f"{url.rstrip('/')}/api/sdk/run",
        method="POST",
        payload=body,
        token=token or env_token(),
        timeout=timeout + 15,
    )


def wake_sleeping_node(
    node_name: str,
    *,
    prompt: str = "Verify node readiness for /fswarm task dispatch.",
    approved: bool = False,
    timeout_s: int = 45,
) -> dict[str, Any]:
    """Wake a sleeping remote node using its configured wake_tool or default_wake_tool."""
    low = node_name.strip().lower()
    nodes = load_nodes()
    node_meta = next(
        (n for n in nodes if low == n["name"].lower() or low in n["role"].lower() or low in n.get("keywords", [])),
        {},
    )
    approval_kws = _approval_keywords()
    needs_approval = bool(node_meta.get("require_approval")) or any(k in low for k in approval_kws)
    if needs_approval and not approved:
        return {"ok": False, "error": f"Approval required before waking {node_name}."}
    wake_tool = str(node_meta.get("wake_tool") or "").strip()
    if wake_tool:
        wake_args = dict(node_meta.get("wake_args") or {"node_id": node_name})
        res = call_mcphub_tool(wake_tool, wake_args, timeout_s=timeout_s)
        if res.get("ok"):
            return res
    default_tool = str(load_config().get("modules", {}).get("fswarm", {}).get("default_wake_tool") or "").strip()
    if default_tool:
        return call_mcphub_tool(default_tool, {"node_id": node_name}, timeout_s=timeout_s)
    return {"ok": False, "error": f"No wake_tool configured for node '{node_name}'."}


def dispatch_mcphub_fleet(
    node_name: str,
    prompt: str,
    *,
    cfg: dict[str, Any] | None = None,
    approved: bool = False,
    timeout_s: int = 120,
) -> dict[str, Any]:
    """Dispatch a prompt to a remote fleet node via configurable MCPHub fleet_dispatch_tool."""
    active_cfg = cfg if cfg is not None else load_config()
    fs_cfg = active_cfg.get("modules", {}).get("fswarm", {})
    tool = str(fs_cfg.get("fleet_dispatch_tool") or "").strip()
    if not tool:
        return {"ok": False, "error": "modules.fswarm.fleet_dispatch_tool is not configured."}
    low = node_name.strip().lower()
    nodes = load_nodes()
    node_meta = next(
        (n for n in nodes if low == n["name"].lower() or low in n["role"].lower() or low in n.get("keywords", [])),
        {},
    )
    approval_kws = _approval_keywords()
    needs_approval = bool(node_meta.get("require_approval")) or any(k in low for k in approval_kws)
    if needs_approval and not approved:
        return {"ok": False, "error": f"Approval required before dispatching to {node_name}."}
    return call_mcphub_tool(tool, {"node": node_name, "prompt": prompt}, timeout_s=max(15, min(timeout_s, 300)))
