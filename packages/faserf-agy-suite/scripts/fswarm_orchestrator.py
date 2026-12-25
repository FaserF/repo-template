#!/usr/bin/env python3
"""Hybrid /fswarm orchestrator: native AGY swarm + OmniRoute, Paseo, Hermes & remote A2A."""

from __future__ import annotations

import json
import logging
import re
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

import fswarm_backends as fb
from config_store import load_config, suite_data_dir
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
    sanitize_backend_health,
)
from fswarm_features import FALLBACK_CHAINS as _FALLBACK_CHAINS
from fswarm_selftest import probe_local_quota_pct as _probe_local_quota_pct
from mcphub_proxy import call_mcphub_tool
from omniroute_client import chat_completion
from paseo_client import paseo_spawn, paseo_status
from swarm_pane import build_swarm_pane_plan, model_hotswap_spec

logger = logging.getLogger("faserf_agy_suite.fswarm")

_HA_RE = re.compile(
    r"\b(?:ha-[a-z0-9_]+|hassio|home\s*assistant|homeassistant|manifest\.json|hacs|add-?ons?|supervisor)\b|/config\b",
    re.IGNORECASE,
)
_HEAVY_RE = re.compile(r"\b(?:docker|gradle|compile|heavy|multi-repo|full\s+test|pytest)\b", re.IGNORECASE)
_INFRA_RE = re.compile(r"\b(?:infra|wiki|hermes|deploy|containers?|secrets?|tailscale|wartung)\b", re.IGNORECASE)
_SECURITY_RE = re.compile(r"\b(?:owasp|cve|secrets?|privacy|pii|security|sicherheits?|auth|oidc|csrf|xss)\b", re.IGNORECASE)
_DOCS_RE = re.compile(r"\b(?:readme|docs?|documentation|changelog|agents\.md|wiki|dokumentation)\b", re.IGNORECASE)
_RESEARCH_RE = re.compile(
    r"\b(?:research|review|audit|logs?|triage|summarize|analy[sz]e|analysiere|zusammenfassung|prüfe|übersicht)\b",
    re.IGNORECASE,
)
_CODING_RE = re.compile(r"\b(?:refactor|pr|repo|implement|migrate|feature|fix|bugfix|patch)\b", re.IGNORECASE)

# Backwards-compatible aliases used by tests and fswarm_selftest.
_find_node_url = fb.find_node_url
_check_node_headroom = fb.check_node_headroom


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
        "max_load_ratio": float(fs_cfg.get("max_load_ratio", 4.0)),
        "max_output_chars": int(fs_cfg.get("max_output_chars", 6000)),
        "paseo_provider": str(fs_cfg.get("paseo_provider") or ""),
        "agx_tool": str(fs_cfg.get("agx_tool") or ""),
        "agx_status_tool": str(fs_cfg.get("agx_status_tool") or ""),
        "quality_guard": bool(fs_cfg.get("quality_guard", True)),
        "strict_zero_host": bool(fs_cfg.get("strict_zero_host", False)),
        "default_wake_tool": str(fs_cfg.get("default_wake_tool") or ""),
        "fleet_status_tool": str(fs_cfg.get("fleet_status_tool") or ""),
        "fleet_dispatch_tool": str(fs_cfg.get("fleet_dispatch_tool") or ""),
        "hermes_tool": str(fs_cfg.get("hermes_tool") or ""),
        "auto_wake_nodes": bool(fs_cfg.get("auto_wake_nodes", True)),
        "backends": dict(fs_cfg.get("backends") or {}),
        "backend_health": dict(state.get("backend_health") or {}),
        "last_run": state.get("last_run"),
        "history_count": len(state.get("runs") or []),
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


_STATE_LOCK = threading.Lock()


def _save_run(summary: dict[str, Any]) -> None:
    with _STATE_LOCK:
        state = _load_state()
        runs = list(state.get("runs") or [])
        runs.append(summary)
        state["runs"] = runs[-10:]
        state["last_run"] = summary
        state["backend_health"] = sanitize_backend_health(state.get("backend_health"), summary.get("results") or [])
        p = _state_path()
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(state, indent=2, ensure_ascii=False), encoding="utf-8")
        tmp.replace(p)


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
    if _HA_RE.search(text):
        return "ha"
    if _HEAVY_RE.search(text):
        return "heavy"
    if _INFRA_RE.search(text):
        return "infra"
    if _SECURITY_RE.search(text):
        return "security"
    if _DOCS_RE.search(text):
        return "docs"
    if _RESEARCH_RE.search(text):
        return "research"
    if _CODING_RE.search(text):
        return "coding"
    return "local"


def _split_goal(goal: str) -> list[str]:
    parts = [p.strip(" -\t") for p in re.split(r"[;\n]+", goal) if p.strip(" -\t")]
    return parts or [goal.strip()]


_APPROVAL_CONTEXT_CUT_RE = re.compile(r"\n\s*GROUNDED REPO EVIDENCE:.*$", re.S | re.I)


def _pick_target_node(
    domain: str,
    text: str,
    nodes: list[dict[str, Any]],
    approval_keywords: list[str],
    *,
    is_readonly_audit: bool = False,
) -> tuple[str, bool]:
    # Never let inline repository excerpts/module names (e.g. "desktop/") trigger hardware approval gates.
    instruction = _APPROVAL_CONTEXT_CUT_RE.sub("", text)
    low = instruction.lower()
    for node in nodes:
        if not node.get("require_approval"):
            continue
        names = [str(node.get("name") or "").lower(), *(str(k).lower() for k in (node.get("keywords") or []))]
        if any(tok and re.search(rf"\b{re.escape(tok)}\b", low) for tok in names):
            if not is_readonly_audit:
                return str(node.get("name") or "approval-gated-node"), True
    if not is_readonly_audit:
        for kw in approval_keywords:
            tok = kw.strip().lower()
            if tok and re.search(rf"\b{re.escape(tok)}\b", low):
                gated = next((str(n["name"]) for n in nodes if n.get("require_approval")), "approval-gated-node")
                return gated, True
    if domain in ("coding", "research", "security", "docs", "local"):
        return "", False
    for node in nodes:
        if node.get("require_approval"):
            continue
        if domain in [str(d).lower() for d in (node.get("domains") or [])]:
            return str(node["name"]), False
    role_hints = {
        "ha": ("home-assistant", "addon", "ha"),
        "heavy": ("worker", "heavy", "docker", "gradle"),
        "infra": ("infra", "primary", "edge"),
    }
    hints = role_hints.get(domain, ())
    for node in nodes:
        if node.get("require_approval"):
            continue
        hay = " ".join([str(node.get("role") or ""), *(str(c) for c in (node.get("capabilities") or []))]).lower()
        if hints and any(h in hay for h in hints):
            return str(node["name"]), False
    return "", False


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
    for idx, item in enumerate(raw_tasks, start=1):
        title = str(item.get("title") or item.get("prompt") or f"task-{idx}").strip()
        prompt = str(item.get("prompt") or title).strip()
        domain = str(item.get("domain") or _classify_domain(f"{title} {prompt}")).lower()
        is_ro_audit = bool(item.get("read_only")) or str(item.get("id") or "").endswith(
            tuple(f"-audit-{p}" for p in ("ui-ux-motion", "security-guard", "docs-readme", "feature-parity", "bugs-logic-flow", "ci-tests-coverage", "efficiency-power"))
        )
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
    pane_tasks = {t["id"]: t["title"] for t in planned}
    pane_threads = []
    if native_tasks:
        pane_threads.append({"id": "t-native", "title": "Native AGY Swarm", "goal": "Execute local workspace subtasks in parallel.", "tasks": [t["id"] for t in native_tasks]})
    if external_tasks:
        pane_threads.append({"id": "t-fleet", "title": "External Fleet Offload", "goal": "Run offloaded subtasks on OmniRoute, Paseo, Hermes or A2A.", "tasks": [t["id"] for t in external_tasks]})
    swarm_pane_plan = build_swarm_pane_plan(
        goal_title=f"Hybrid Swarm: {goal[:36]}",
        goal_line=f"{len(native_tasks)} native and {len(external_tasks)} fleet subtasks routed in parallel.",
        tasks=pane_tasks,
        threads=pane_threads,
    )
    return {
        "ok": True,
        "goal": goal,
        "repo": repo,
        "mode": mode,
        "auto_wake_nodes": bool(fs_cfg.get("auto_wake_nodes", True)),
        "write_swarm_pane": bool(fs_cfg.get("write_swarm_pane", True)),
        "swarm_pane_plan": swarm_pane_plan,
        "model_hotswap": model_hotswap_spec(),
        "native_swarm_tasks": native_tasks,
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
    backend: str,
    task: dict[str, Any],
    *,
    auto_wake: bool,
    approved: bool,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    repo: str = "",
    fleet_map: dict[str, dict[str, Any]] | None = None,
    max_load_ratio: float = 4.0,
    max_output_chars: int = 6000,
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
        "ts": int(time.time()),
        "goal": goal[:200],
        "repo": repo,
        "mode": plan["mode"],
        "native_swarm_tasks": plan["native_swarm_tasks"],
        "fallback_tasks": fallback_tasks,
        "routing_summary": routing_summary,
        "swarm_pane_path": pane_path,
        "results": results,
    }
    if persist:
        _save_run(summary)
        from telemetry_store import record_fswarm_run

        record_fswarm_run(summary)
    return summary


def selftest_fswarm(*, cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Run non-destructive live verification across all /fswarm decisions and backends."""
    from fswarm_selftest import run_fswarm_selftest

    return run_fswarm_selftest(cfg=cfg)
