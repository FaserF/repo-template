#!/usr/bin/env python3
"""Hybrid /fswarm orchestrator: native AGY swarm + OmniRoute, Paseo, Hermes & remote A2A."""

from __future__ import annotations

import json
import logging
import os
import re
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

from config_store import load_config, suite_data_dir
from fleet_client import a2a_call, fleet_status, load_nodes, wake_sleeping_node
from mcphub_proxy import call_mcphub_tool
from omniroute_client import chat_completion
from paseo_client import paseo_spawn, paseo_status

logger = logging.getLogger("faserf_agy_suite.fswarm")

_APPROVAL_KEYWORDS = ("gaming", "fabian-pc", "gpu", "cuda", "workstation")
_HA_KEYWORDS = ("ha-", "ha ", "hassio", "home assistant", "homeassistant", "/config", "manifest.json", "hacs", "addon", "supervisor")
_HEAVY_KEYWORDS = ("docker", "gradle", "compile", "heavy", "multi-repo", "full test", "pytest ")
_CODING_KEYWORDS = ("refactor", "pr ", "repo", "implement", "migrate", "feature", "fix ")
_INFRA_KEYWORDS = ("komodo", "wiki", "hermes", "deploy", "container", "infisical")
_RESEARCH_KEYWORDS = ("research", "review", "audit", "log", "triage", "docs", "summarize", "analyse", "analyze")

_FALLBACK_CHAINS: dict[str, list[str]] = {
    "ha": ["remote_a2a", "paseo", "hermes", "omniroute", "local_flash"],
    "heavy": ["remote_a2a", "paseo", "hermes", "omniroute", "local_flash"],
    "coding": ["paseo", "remote_a2a", "omniroute", "local_flash"],
    "infra": ["hermes", "remote_a2a", "omniroute", "local_flash"],
    "research": ["omniroute", "hermes", "local_flash"],
    "local": ["native_swarm", "omniroute", "paseo"],
}


def _state_path() -> Path:
    return suite_data_dir() / "fswarm_state.json"


def _load_state() -> dict[str, Any]:
    p = _state_path()
    if p.is_file():
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (OSError, json.JSONDecodeError) as exc:
            logger.debug("Ignoring unreadable fswarm_state.json: %s", exc)
    return {"runs": []}


def _save_run(summary: dict[str, Any]) -> None:
    state = _load_state()
    runs = list(state.get("runs") or [])
    runs.append(summary)
    state["runs"] = runs[-10:]
    state["last_run"] = summary
    p = _state_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(state, indent=2, ensure_ascii=False), encoding="utf-8")


def get_fswarm_status() -> dict[str, Any]:
    """Return persisted /fswarm execution summary and active config."""
    cfg = load_config()
    fs_cfg = cfg.get("modules", {}).get("fswarm", {})
    state = _load_state()
    return {
        "enabled": bool(fs_cfg.get("enabled", True)),
        "configured_mode": str(fs_cfg.get("mode", "hybrid")),
        "effective_mode": resolve_execution_mode(cfg),
        "low_quota_threshold_pct": int(fs_cfg.get("low_quota_threshold_pct", 15)),
        "auto_wake_nodes": bool(fs_cfg.get("auto_wake_nodes", True)),
        "backends": dict(fs_cfg.get("backends") or {}),
        "last_run": state.get("last_run"),
        "history_count": len(state.get("runs") or []),
    }


def _probe_local_quota_pct() -> float | None:
    raw = os.environ.get("AGY_LOCAL_QUOTA_PCT", "").strip()
    if raw:
        try:
            return float(raw)
        except ValueError:
            return None
    return None


def resolve_execution_mode(
    cfg: dict[str, Any] | None = None,
    *,
    local_quota_pct: float | None = None,
    force_mode: str = "",
) -> str:
    """Choose hybrid_native_swarm vs zero_host_dag based on relay & local quota."""
    active_cfg = cfg or load_config()
    fm = force_mode.strip().lower()
    if fm in ("dag", "zero_host_dag"):
        return "zero_host_dag"
    if fm in ("hybrid", "hybrid_native_swarm"):
        return "hybrid_native_swarm"
    relay_mode = str(active_cfg.get("modules", {}).get("relay", {}).get("mode") or "off").lower()
    if relay_mode in ("omniroute", "paseo"):
        return "zero_host_dag"
    threshold = float(active_cfg.get("modules", {}).get("fswarm", {}).get("low_quota_threshold_pct", 15))
    quota = local_quota_pct if local_quota_pct is not None else _probe_local_quota_pct()
    if quota is not None and quota < threshold:
        return "zero_host_dag"
    cfg_mode = str(active_cfg.get("modules", {}).get("fswarm", {}).get("mode") or "hybrid").lower()
    if cfg_mode in ("dag", "zero_host_dag"):
        return "zero_host_dag"
    return "hybrid_native_swarm"


def _classify_domain(text: str) -> str:
    low = text.lower()
    if any(k in low for k in _HA_KEYWORDS):
        return "ha"
    if any(k in low for k in _HEAVY_KEYWORDS):
        return "heavy"
    if any(k in low for k in _INFRA_KEYWORDS):
        return "infra"
    if any(k in low for k in _RESEARCH_KEYWORDS):
        return "research"
    if any(k in low for k in _CODING_KEYWORDS):
        return "coding"
    return "local"


def _split_goal(goal: str) -> list[str]:
    parts = [p.strip(" -\t") for p in re.split(r"[;\n]+", goal) if p.strip(" -\t")]
    return parts or [goal.strip()]


def _pick_target_node(domain: str, text: str) -> tuple[str, bool]:
    low = text.lower()
    if any(k in low for k in _APPROVAL_KEYWORDS):
        return "fabian-pc", True
    if domain == "ha":
        return "ha", False
    if domain == "heavy":
        return "dell", False
    if domain == "infra":
        return "oracle", False
    return "", False


def plan_fswarm(
    goal: str,
    *,
    subtasks: list[dict[str, Any]] | None = None,
    cfg: dict[str, Any] | None = None,
    local_quota_pct: float | None = None,
    force_mode: str = "",
) -> dict[str, Any]:
    """Decompose a goal into routed native + external fleet subtasks."""
    active_cfg = cfg or load_config()
    mode = resolve_execution_mode(active_cfg, local_quota_pct=local_quota_pct, force_mode=force_mode)
    fs_cfg = active_cfg.get("modules", {}).get("fswarm", {})
    backends_on = dict(fs_cfg.get("backends") or {})
    raw_tasks = subtasks if subtasks else [{"title": s, "prompt": s} for s in _split_goal(goal)]

    planned: list[dict[str, Any]] = []
    node_map = {str(n.get("name") or "").lower(): n for n in load_nodes()}
    for idx, item in enumerate(raw_tasks, start=1):
        title = str(item.get("title") or item.get("prompt") or f"task-{idx}").strip()
        prompt = str(item.get("prompt") or title).strip()
        domain = str(item.get("domain") or _classify_domain(f"{title} {prompt}")).lower()
        target_node, requires_approval = _pick_target_node(domain, f"{title} {prompt}")
        if item.get("target_node"):
            target_node = str(item["target_node"]).strip()
        node_meta = node_map.get(target_node.lower()) or {}
        if node_meta.get("require_approval"):
            requires_approval = True

        chain = list(_FALLBACK_CHAINS.get(domain, _FALLBACK_CHAINS["local"]))
        if requires_approval and chain[0] == "native_swarm":
            chain = ["remote_a2a", "omniroute", "local_flash"]
        if mode == "zero_host_dag":
            chain = [b for b in chain if b != "native_swarm"]
            if not chain:
                chain = ["omniroute", "paseo", "local_flash"]
        chain = [b for b in chain if b in ("native_swarm", "local_flash") or backends_on.get(b, True)]
        if not chain:
            chain = ["local_flash"]

        planned.append(
            {
                "id": str(item.get("id") or f"t{idx}"),
                "title": title[:120],
                "prompt": prompt,
                "domain": domain,
                "primary_backend": chain[0],
                "target_node": target_node,
                "fallback_chain": chain,
                "requires_approval": requires_approval,
                "wake_needed": bool(target_node in ("ha", "dell") and not requires_approval),
                "model_hint": "auto/fast" if domain == "research" else ("auto/smart" if domain == "infra" else "auto/coding"),
            }
        )

    return {
        "ok": True,
        "goal": goal,
        "mode": mode,
        "auto_wake_nodes": bool(fs_cfg.get("auto_wake_nodes", True)),
        "native_swarm_tasks": [t for t in planned if t["primary_backend"] == "native_swarm"],
        "external_tasks": [t for t in planned if t["primary_backend"] != "native_swarm"],
        "tasks": planned,
    }


def _find_node_url(target_node: str) -> str:
    if not target_node:
        nodes = load_nodes()
        return nodes[0]["url"] if nodes else ""
    needle = target_node.lower()
    for node in load_nodes():
        if needle in str(node.get("name") or "").lower() or needle in str(node.get("role") or "").lower():
            return str(node["url"])
    return ""


def _exec_remote_a2a(task: dict[str, Any], *, auto_wake: bool, approved: bool, timeout_s: int) -> str:
    target = task["target_node"]
    url = _find_node_url(target)
    if target and auto_wake:
        live = {str(n.get("name") or "").lower(): n for n in fleet_status(timeout=3.0)}
        info = live.get(target.lower()) or {}
        hw = info.get("hardware") if isinstance(info.get("hardware"), dict) else {}
        ram_free = hw.get("ram_free_mb")
        cpu_load = hw.get("cpu_load_pct")
        min_ram = 4096 if task["domain"] == "heavy" else 512
        if isinstance(ram_free, (int, float)) and ram_free < min_ram:
            raise RuntimeError(f"Resource guard blocked {target}: ram_free_mb={ram_free} < {min_ram}")
        if isinstance(cpu_load, (int, float)) and cpu_load >= 90:
            raise RuntimeError(f"Resource guard blocked {target}: cpu_load_pct={cpu_load} >= 90")
        if not info.get("online"):
            woke = wake_sleeping_node(target, prompt=task["prompt"], approved=approved, timeout_s=min(45, timeout_s))
            if not woke.get("ok"):
                raise RuntimeError(f"Auto-wake failed for {target}: {woke.get('error')}")
            url = _find_node_url(target) or url
    if not url:
        raise RuntimeError(f"No reachable A2A node URL for target '{target or 'default'}'")
    res = a2a_call(url, "tasks/send", {"prompt": task["prompt"], "timeout": timeout_s}, timeout=float(min(timeout_s, 60)))
    result = res.get("result") if isinstance(res, dict) else {}
    task_id = str(result.get("id") or "") if isinstance(result, dict) else ""
    if task_id and str((result.get("status") or {}).get("state") or "").lower() in ("submitted", "working"):
        deadline = time.monotonic() + min(timeout_s, 90)
        while time.monotonic() < deadline:
            time.sleep(2.0)
            poll = a2a_call(url, "tasks/get", {"id": task_id}, timeout=15.0)
            pr = poll.get("result") if isinstance(poll, dict) else {}
            state = str((pr.get("status") or {}).get("state") or "").lower()
            if state in ("completed", "failed", "canceled"):
                return json.dumps(pr, ensure_ascii=False)[:1500]
    return json.dumps(result or res, ensure_ascii=False)[:1500]


def _exec_paseo(task: dict[str, Any], *, timeout_s: int) -> str:
    spawned = paseo_spawn("", task["prompt"], mode="coding")
    agent_id = str((spawned or {}).get("id") or (spawned or {}).get("agentId") or "")
    if agent_id:
        deadline = time.monotonic() + min(timeout_s, 60)
        while time.monotonic() < deadline:
            time.sleep(2.0)
            st = paseo_status(agent_id)
            if str((st or {}).get("status") or "").lower() in ("completed", "done", "failed", "stopped"):
                return json.dumps(st, ensure_ascii=False)[:1500]
    return json.dumps(spawned, ensure_ascii=False)[:1500]


def _exec_hermes(task: dict[str, Any], *, timeout_s: int) -> str:
    res = call_mcphub_tool("hermes_delegate", {"prompt": task["prompt"], "domain": task["domain"]}, timeout_s=min(timeout_s, 60))
    if not res.get("ok"):
        raise RuntimeError(str(res.get("error") or "hermes MCPHub call failed"))
    return json.dumps(res.get("result"), ensure_ascii=False)[:1500]


def _exec_backend(backend: str, task: dict[str, Any], *, auto_wake: bool, approved: bool, timeout_s: int) -> str:
    if backend == "remote_a2a":
        return _exec_remote_a2a(task, auto_wake=auto_wake, approved=approved, timeout_s=timeout_s)
    if backend == "paseo":
        return _exec_paseo(task, timeout_s=timeout_s)
    if backend == "hermes":
        return _exec_hermes(task, timeout_s=timeout_s)
    if backend == "omniroute":
        return chat_completion(task["prompt"], model=task["model_hint"], timeout=min(timeout_s, 60))
    return f"[LOCAL_FLASH_FALLBACK] Execute subtask locally with flash subagent: {task['prompt']}"


def dispatch_fswarm(
    goal: str,
    *,
    subtasks: list[dict[str, Any]] | None = None,
    dry_run: bool = False,
    approved: bool = False,
    timeout_s: int = 180,
    cfg: dict[str, Any] | None = None,
    local_quota_pct: float | None = None,
    force_mode: str = "",
) -> dict[str, Any]:
    """Execute external /fswarm subtasks in parallel with circuit breaker and fallbacks."""
    active_cfg = cfg or load_config()
    plan = plan_fswarm(goal, subtasks=subtasks, cfg=active_cfg, local_quota_pct=local_quota_pct, force_mode=force_mode)
    if dry_run:
        return {**plan, "dry_run": True, "results": []}

    auto_wake = bool(active_cfg.get("modules", {}).get("fswarm", {}).get("auto_wake_nodes", True))
    max_workers = max(1, int(active_cfg.get("modules", {}).get("fswarm", {}).get("max_parallel_external", 6)))
    failures: dict[str, int] = {}
    results: list[dict[str, Any]] = []

    def _run_one(task: dict[str, Any]) -> dict[str, Any]:
        started = time.monotonic()
        if task["requires_approval"] and not approved:
            return {
                "id": task["id"],
                "title": task["title"],
                "ok": False,
                "blocked": "approval_required",
                "backend_used": None,
                "attempts": [],
                "output": f"Approval required before dispatching to {task['target_node']}.",
                "elapsed_ms": int((time.monotonic() - started) * 1000),
            }
        attempts: list[dict[str, Any]] = []
        for backend in task["fallback_chain"]:
            if backend == "native_swarm":
                continue
            if failures.get(backend, 0) >= 2:
                attempts.append({"backend": backend, "skipped": "circuit_open"})
                continue
            try:
                out = _exec_backend(backend, task, auto_wake=auto_wake, approved=approved, timeout_s=timeout_s)
                failures[backend] = 0
                attempts.append({"backend": backend, "ok": True})
                return {
                    "id": task["id"],
                    "title": task["title"],
                    "ok": True,
                    "backend_used": backend,
                    "attempts": attempts,
                    "output": out[:1500],
                    "elapsed_ms": int((time.monotonic() - started) * 1000),
                }
            except Exception as exc:
                from suite_logger import log_event

                log_event("warning", f"fswarm.{backend}", f"Subtask '{task['id']}' failed on {backend}: {exc}", error=exc, emit_stderr=False)
                failures[backend] = failures.get(backend, 0) + 1
                attempts.append({"backend": backend, "ok": False, "error": str(exc)[:200]})
                if failures[backend] >= 2:
                    log_event("warning", f"fswarm.{backend}", f"Circuit breaker opened for {backend} after 2 failures.", emit_stderr=False)
        return {
            "id": task["id"],
            "title": task["title"],
            "ok": False,
            "backend_used": None,
            "attempts": attempts,
            "output": "All fallback backends failed.",
            "elapsed_ms": int((time.monotonic() - started) * 1000),
        }

    ext = plan["external_tasks"]
    with ThreadPoolExecutor(max_workers=min(max_workers, max(1, len(ext)))) as pool:
        futs = [pool.submit(_run_one, t) for t in ext]
        for fut in as_completed(futs):
            results.append(fut.result())

    summary = {
        "ok": all(r["ok"] for r in results) if results else True,
        "ts": int(time.time()),
        "goal": goal[:200],
        "mode": plan["mode"],
        "native_swarm_tasks": plan["native_swarm_tasks"],
        "results": results,
    }
    _save_run(summary)
    return summary
