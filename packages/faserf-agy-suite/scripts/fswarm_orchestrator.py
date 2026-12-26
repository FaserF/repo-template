#!/usr/bin/env python3
"""Hybrid /fswarm orchestrator: native AGY swarm + OmniRoute, Paseo, Hermes & remote A2A."""

from __future__ import annotations

import logging
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

import fswarm_backends as fb
import fswarm_routing as fr
from config_store import load_config
from fleet_client import a2a_call, fleet_status, load_nodes
from fswarm_features import (
    DEFAULT_MODEL_HINTS,
    build_routing_summary,
    enrich_task_official_fields,
    expand_swarm_tasks,
    is_backend_in_cooldown,
    is_deterministic_infra_error,
    maybe_sync_swarm_pane,
    reorder_chain_by_health,
    resolve_backend_timeout,
    resolve_readonly_audit_chain,
)
from fswarm_features import FALLBACK_CHAINS as _FALLBACK_CHAINS
from fswarm_selftest import probe_local_quota_pct as _probe_local_quota_pct
from mcphub_proxy import call_mcphub_tool
from omniroute_client import chat_completion
from paseo_client import paseo_spawn, paseo_status
from swarm_pane import build_swarm_pane_plan, model_hotswap_spec

logger = logging.getLogger("faserf_agy_suite.fswarm")

# Backwards-compatible aliases used by tests and fswarm_selftest.
_find_node_url = fb.find_node_url
_check_node_headroom = fb.check_node_headroom
_state_path = fr.state_path
_load_state = fr.load_state
_save_run = fr.save_run
_classify_domain = fr.classify_domain
_split_goal = fr.split_goal
_pick_target_node = fr.pick_target_node


def get_fswarm_status() -> dict[str, Any]:
    """Return persisted /fswarm execution summary and active config."""
    cfg = load_config()
    return fr.format_fswarm_status(cfg, resolve_execution_mode(cfg), _load_state())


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
    if fm in ("subagent", "subagent_hybrid"):
        return "subagent_hybrid"
    relay_mode = str(active_cfg.get("modules", {}).get("relay", {}).get("mode") or "off").lower()
    if relay_mode in ("omniroute", "paseo", "agx"):
        return "zero_host_dag"
    threshold = float(active_cfg.get("modules", {}).get("fswarm", {}).get("low_quota_threshold_pct", 15))
    quota = local_quota_pct if local_quota_pct is not None else _probe_local_quota_pct()
    if quota is not None and quota < threshold:
        return "zero_host_dag"
    cfg_mode = str(active_cfg.get("modules", {}).get("fswarm", {}).get("mode") or "hybrid").lower()
    if cfg_mode in ("dag", "zero_host_dag"):
        return "zero_host_dag"
    if cfg_mode in ("subagent", "subagent_hybrid"):
        return "subagent_hybrid"
    return "hybrid_native_swarm"


def plan_fswarm(
    goal: str, *, subtasks: list[dict[str, Any]] | None = None, cfg: dict[str, Any] | None = None,
    local_quota_pct: float | None = None, force_mode: str = "", repo: str = "", strict_zero_host: bool | None = None,
) -> dict[str, Any]:
    """Decompose a goal into routed native + external fleet subtasks."""
    active_cfg = cfg or load_config()
    mode = resolve_execution_mode(active_cfg, local_quota_pct=local_quota_pct, force_mode=force_mode)
    fs_cfg = active_cfg.get("modules", {}).get("fswarm", {})
    backends_on = dict(fs_cfg.get("backends") or {})
    raw_tasks = expand_swarm_tasks(subtasks if subtasks else [{"title": s, "prompt": s} for s in _split_goal(goal)])
    strict_zero = bool(fs_cfg.get("strict_zero_host", False)) if strict_zero_host is None else bool(strict_zero_host)
    is_external_repo = bool(repo and Path(repo).resolve() != Path.cwd().resolve())

    planned: list[dict[str, Any]] = []
    nodes = load_nodes()
    node_map = {str(n.get("name") or "").lower(): n for n in nodes}
    health = _load_state().get("backend_health") or {}
    approval_kws = [str(k) for k in (fs_cfg.get("approval_keywords") or ["gpu", "cuda", "workstation", "desktop"])]
    default_wake = str(fs_cfg.get("default_wake_tool") or "").strip()
    ro_suffixes = tuple(
        f"-audit-{p}" for p in (
            "ui-ux-motion", "security-guard", "docs-readme",
            "feature-parity", "bugs-logic-flow", "ci-tests-coverage", "efficiency-power",
        )
    )
    for idx, item in enumerate(raw_tasks, start=1):
        title = str(item.get("title") or item.get("prompt") or f"task-{idx}").strip()
        prompt = str(item.get("prompt") or title).strip()
        domain = str(item.get("domain") or _classify_domain(f"{title} {prompt}")).lower()
        is_ro_audit = bool(item.get("read_only")) or str(item.get("id") or "").endswith(ro_suffixes)
        target_node, requires_approval = _pick_target_node(domain, f"{title}\n{prompt}", nodes, approval_kws, is_readonly_audit=is_ro_audit)
        if item.get("target_node"):
            target_node = str(item["target_node"]).strip()
        node_meta = node_map.get(target_node.lower()) or {}
        if node_meta.get("require_approval"):
            requires_approval = True

        custom_chain = item.get("fallback_chain")
        if isinstance(custom_chain, list) and custom_chain:
            chain = list(custom_chain)
        elif is_ro_audit:
            chain = reorder_chain_by_health(resolve_readonly_audit_chain(domain, fs_cfg), health)
        else:
            chain = reorder_chain_by_health(list(_FALLBACK_CHAINS.get(domain, _FALLBACK_CHAINS["local"])), health)
        if requires_approval and chain[0] == "native_swarm":
            chain = ["remote_a2a", "agx", "omniroute", "local_flash"]
        if mode == "zero_host_dag":
            chain = [b for b in chain if b != "native_swarm"] or ["agx", "omniroute", "paseo", "local_flash"]
        chain = [b for b in chain if b in ("native_swarm", "local_flash") or backends_on.get(b, True)] or (
            [] if strict_zero else ["local_flash"]
        )
        if mode == "zero_host_dag" and strict_zero:
            chain = [b for b in chain if b != "local_flash"]
        elif "local_flash" not in chain and mode == "zero_host_dag":
            chain.append("local_flash")

        task_repo = str(item.get("repo") or item.get("cwd") or repo or "").strip()
        official = enrich_task_official_fields(item, is_external_repo=is_external_repo)
        planned.append(
            {
                "id": str(item.get("id") or f"t{idx}"),
                "title": title[:120],
                "prompt": prompt,
                "domain": domain,
                "repo": task_repo,
                "primary_backend": chain[0] if chain else "none",
                "target_node": target_node,
                "fallback_chain": chain,
                "requires_approval": requires_approval,
                "wake_needed": bool((node_meta.get("wake_tool") or default_wake) and target_node and not requires_approval),
                "model_hint": str(item.get("model_hint") or DEFAULT_MODEL_HINTS.get(domain, "auto/coding")),
                "fork_context": str(item.get("fork_context") or "").strip(),
                **official,
            }
        )

    native_tasks = [t for t in planned if t["primary_backend"] == "native_swarm"]
    external_tasks = [t for t in planned if t["primary_backend"] != "native_swarm"]
    subagent_tasks: list[dict[str, Any]] = []
    if mode == "subagent_hybrid":
        subagent_tasks = [
            {
                **t,
                "execution": "subagent",
                "disjoint_ownership": True,
                "role": f"{t['domain'].title()} Surface Worker",
            }
            for t in native_tasks
        ]
    pane_tasks = {t["id"]: t["title"] for t in planned}
    pane_threads = []
    if subagent_tasks:
        pane_threads.append({"id": "t-subagent", "title": "Disjoint Subagent Workers", "goal": "Execute surface-partitioned edits/audits in parallel subagents.", "tasks": [t["id"] for t in subagent_tasks]})
    elif native_tasks:
        pane_threads.append({"id": "t-native", "title": "Native AGY Swarm", "goal": "Execute local workspace subtasks in parallel.", "tasks": [t["id"] for t in native_tasks]})
    if external_tasks:
        pane_threads.append({"id": "t-fleet", "title": "External Fleet Offload", "goal": "Run offloaded subtasks on OmniRoute, Paseo, Hermes, AGX or A2A.", "tasks": [t["id"] for t in external_tasks]})
    swarm_pane_plan = build_swarm_pane_plan(
        goal_title=f"Hybrid Swarm: {goal[:36]}",
        goal_line=f"{len(subagent_tasks or native_tasks)} local and {len(external_tasks)} fleet subtasks routed in parallel.",
        tasks=pane_tasks,
        threads=pane_threads,
    )
    return {
        "ok": True, "goal": goal, "repo": repo, "mode": mode,
        "auto_wake_nodes": bool(fs_cfg.get("auto_wake_nodes", True)),
        "write_swarm_pane": bool(fs_cfg.get("write_swarm_pane", True)),
        "swarm_pane_plan": swarm_pane_plan,
        "model_hotswap": model_hotswap_spec(),
        "native_swarm_tasks": native_tasks,
        "subagent_tasks": subagent_tasks,
        "external_tasks": external_tasks,
        "tasks": planned,
    }


def _exec_remote_a2a(task: dict[str, Any], **kw: Any) -> str:
    return fb.exec_remote_a2a(
        task, **kw,
        a2a_fn=a2a_call if a2a_call is not fb.a2a_call else None,
        url_fn=_find_node_url if _find_node_url is not fb.find_node_url else None,
        headroom_fn=_check_node_headroom if _check_node_headroom is not fb.check_node_headroom else None,
    )


def _exec_paseo(task: dict[str, Any], **kw: Any) -> str:
    return fb.exec_paseo(task, **kw, spawn_fn=paseo_spawn if paseo_spawn is not fb.paseo_spawn else None, status_fn=paseo_status if paseo_status is not fb.paseo_status else None)


def _exec_hermes(task: dict[str, Any], **kw: Any) -> str:
    return fb.exec_hermes(task, **kw, mcphub_fn=call_mcphub_tool if call_mcphub_tool is not fb.call_mcphub_tool else None)


def _exec_backend(
    backend: str, task: dict[str, Any], *, auto_wake: bool, approved: bool, timeout_s: int,
    cfg: dict[str, Any] | None = None, repo: str = "", fleet_map: dict[str, dict[str, Any]] | None = None,
    max_load_ratio: float = 4.0, max_output_chars: int = 6000,
) -> tuple[bool, str]:
    """Execute one backend. Returns (succeeded_externally, output)."""
    if backend == "remote_a2a":
        return True, _exec_remote_a2a(task, auto_wake=auto_wake, approved=approved, timeout_s=timeout_s, cfg=cfg, repo=repo, fleet_map=fleet_map, max_load_ratio=max_load_ratio, max_output_chars=max_output_chars)
    if backend == "paseo":
        return True, _exec_paseo(task, timeout_s=timeout_s, cfg=cfg, repo=repo, max_output_chars=max_output_chars)
    if backend == "hermes":
        return True, _exec_hermes(task, timeout_s=timeout_s, cfg=cfg, repo=repo, max_output_chars=max_output_chars)
    if backend == "agx":
        return True, fb.exec_agx(task, timeout_s=timeout_s, cfg=cfg, repo=repo, max_output_chars=max_output_chars, mcphub_fn=call_mcphub_tool if call_mcphub_tool is not fb.call_mcphub_tool else None)
    if backend == "omniroute":
        return True, fb.exec_omniroute(task, timeout_s=timeout_s, cfg=cfg, repo=repo, max_output_chars=max_output_chars, chat_fn=chat_completion if chat_completion is not fb.chat_completion else None)
    return False, f"[LOCAL_FLASH_FALLBACK] Execute subtask locally with native swarm/subagent: {task['prompt']}"


def dispatch_fswarm(
    goal: str, *, subtasks: list[dict[str, Any]] | None = None, dry_run: bool = False,
    approved: bool = False, timeout_s: int | None = None, cfg: dict[str, Any] | None = None,
    local_quota_pct: float | None = None, force_mode: str = "", repo: str = "",
    persist: bool = True, conv_id: str = "", strict_zero_host: bool | None = None,
    category: str = "fswarm",
) -> dict[str, Any]:
    """Execute external /fswarm subtasks in parallel with thread-safe circuit breaker."""
    active_cfg = cfg or load_config()
    plan = plan_fswarm(goal, subtasks=subtasks, cfg=active_cfg, local_quota_pct=local_quota_pct, force_mode=force_mode, repo=repo, strict_zero_host=strict_zero_host)
    if dry_run:
        return {**plan, "dry_run": True, "results": [], "fallback_tasks": []}
    fs_cfg = active_cfg.get("modules", {}).get("fswarm", {})
    strict_zero = bool(fs_cfg.get("strict_zero_host", False)) if strict_zero_host is None else bool(strict_zero_host)
    task_budget_s = max(15, min(300, int(timeout_s if timeout_s is not None else (fs_cfg.get("task_timeout_s") or 115))))
    auto_wake = bool(fs_cfg.get("auto_wake_nodes", True))
    max_load_ratio = float(fs_cfg.get("max_load_ratio", 4.0))
    max_output_chars = max(500, int(fs_cfg.get("max_output_chars", 6000)))
    max_workers = max(1, int(fs_cfg.get("max_parallel_external", 4)))
    health_snapshot = _load_state().get("backend_health") or {}
    ext = plan["external_tasks"]
    fleet_map: dict[str, dict[str, Any]] = {}
    if any("remote_a2a" in t["fallback_chain"] and not (t["requires_approval"] and not approved) for t in ext):
        fleet_map = {str(n.get("name") or "").lower(): n for n in fleet_status(timeout=3.0)}

    cb_lock = threading.Lock()
    failures: dict[tuple[str, str], int] = {}
    results: list[dict[str, Any]] = []

    def _run_one(task: dict[str, Any]) -> dict[str, Any]:
        started = time.monotonic()
        if task["requires_approval"] and not approved:
            return {
                "id": task["id"], "title": task["title"], "ok": False,
                "blocked": "approval_required", "needs_local_fallback": False,
                "backend_used": None, "attempts": [],
                "output": f"Approval required before dispatching to {task['target_node']}.",
                "elapsed_ms": int((time.monotonic() - started) * 1000),
            }
        target_key = str(task.get("target_node") or "").strip().lower()
        task_deadline = started + task_budget_s
        attempts: list[dict[str, Any]] = []
        chain = task["fallback_chain"]
        for idx, backend in enumerate(chain):
            if backend == "native_swarm":
                continue
            rem_s = task_deadline - time.monotonic()
            if backend != "local_flash" and rem_s <= 3.0:
                attempts.append({"backend": backend, "skipped": "budget_exhausted"})
                break
            cb_key = (backend, target_key)
            with cb_lock:
                if backend != "local_flash" and failures.get(cb_key, 0) >= 2:
                    attempts.append({"backend": backend, "skipped": "circuit_open"})
                    continue
            has_more = any(b != "local_flash" for b in chain[idx + 1:])
            if backend != "local_flash" and has_more and is_backend_in_cooldown(backend, health_snapshot):
                attempts.append({"backend": backend, "skipped": "cooldown"})
                continue
            b_timeout = resolve_backend_timeout(backend, rem_s, fs_cfg, has_fallback=has_more)
            att_t0 = time.monotonic()
            try:
                external_ok, out = _exec_backend(
                    backend, task, auto_wake=auto_wake, approved=approved, timeout_s=b_timeout,
                    cfg=active_cfg, repo=repo, fleet_map=fleet_map, max_load_ratio=max_load_ratio, max_output_chars=max_output_chars,
                )
                att_ms = int((time.monotonic() - att_t0) * 1000)
                if not external_ok:
                    attempts.append({"backend": backend, "ok": False, "fallback": "local_required", "elapsed_ms": att_ms})
                    return {"id": task["id"], "title": task["title"], "ok": False, "needs_local_fallback": True, "backend_used": "local_flash", "attempts": attempts, "output": out[:max_output_chars], "prompt_chars": len(task["prompt"]), "elapsed_ms": int((time.monotonic() - started) * 1000)}
                with cb_lock:
                    failures[cb_key] = 0
                attempts.append({"backend": backend, "ok": True, "elapsed_ms": att_ms})
                res_row: dict[str, Any] = {"id": task["id"], "title": task["title"], "ok": True, "needs_local_fallback": False, "backend_used": backend, "attempts": attempts, "output": out[:max_output_chars], "prompt_chars": len(task["prompt"]), "elapsed_ms": int((time.monotonic() - started) * 1000)}
                if backend == "omniroute":
                    from omniroute_client import get_last_usage

                    usage = get_last_usage()
                    if usage:
                        res_row["usage"] = usage
                return res_row
            except Exception as exc:
                from suite_logger import log_event

                att_ms = int((time.monotonic() - att_t0) * 1000)
                log_event("warning", f"fswarm.{backend}", f"Subtask '{task['id']}' failed on {backend}: {exc}", error=exc, emit_stderr=False)
                with cb_lock:
                    inc = 2 if is_deterministic_infra_error(str(exc)) else 1
                    failures[cb_key] = failures.get(cb_key, 0) + inc
                    tripped = failures[cb_key] >= 2
                attempts.append({"backend": backend, "ok": False, "error": str(exc)[:200], "elapsed_ms": att_ms})
                if tripped:
                    log_event("warning", f"fswarm.{backend}", f"Circuit breaker opened for {f'{backend}:{target_key}' if target_key else backend} after 2 failures.", emit_stderr=False)
        return {"id": task["id"], "title": task["title"], "ok": False, "needs_local_fallback": not strict_zero, "strict_zero_host": strict_zero, "backend_used": None, "attempts": attempts, "output": "All fallback backends failed.", "prompt_chars": len(task["prompt"]), "elapsed_ms": int((time.monotonic() - started) * 1000)}

    with ThreadPoolExecutor(max_workers=min(max_workers, max(1, len(ext)))) as pool:
        futs = [pool.submit(_run_one, t) for t in ext]
        for fut in as_completed(futs):
            results.append(fut.result())

    fallback_tasks = [r for r in results if r.get("needs_local_fallback")]
    routing_summary = build_routing_summary(results, plan["native_swarm_tasks"])
    pane_path = maybe_sync_swarm_pane(conv_id, plan.get("swarm_pane_plan") or {}) if conv_id else None
    summary = {
        "ok": all(r["ok"] for r in results) if results else True,
        "ts": int(time.time()), "category": category or "fswarm",
        "goal": goal[:200], "repo": repo, "mode": plan["mode"],
        "native_swarm_tasks": plan["native_swarm_tasks"], "fallback_tasks": fallback_tasks,
        "routing_summary": routing_summary, "swarm_pane_path": pane_path, "results": results,
    }
    if persist:
        _save_run(summary)
        from telemetry_store import record_fswarm_run

        record_fswarm_run(summary, category=category or "fswarm")
    return summary


def selftest_fswarm(*, cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Run non-destructive live verification across all /fswarm decisions and backends."""
    from fswarm_selftest import run_fswarm_selftest

    return run_fswarm_selftest(cfg=cfg)
