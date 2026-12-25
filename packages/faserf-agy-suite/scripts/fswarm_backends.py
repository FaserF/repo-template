"""Backend execution helpers for hybrid /fswarm (MCPHub-first A2A, Paseo, Hermes, OmniRoute)."""

from __future__ import annotations

import json
import threading
import time
from typing import Any

from config_store import load_config
from fleet_client import (
    a2a_call,
    dispatch_mcphub_fleet,
    fleet_status,
    load_nodes,
    wake_sleeping_node,
)
from fswarm_features import apply_fork_context
from fswarm_quality import (
    DEFENSIVE_REVIEW_SYSTEM,
    OMNIROUTE_CASCADE,
    validate_backend_output,
)
from fswarm_quality import exec_agx as _exec_agx_impl
from mcphub_proxy import call_mcphub_tool
from omniroute_client import chat_completion
from paseo_client import paseo_spawn, paseo_status


def find_node_url(target_node: str) -> str:
    """Resolve a target fleet node URL by name or role (never returns approval-gated nodes by default)."""
    nodes = load_nodes()
    if not target_node:
        for node in nodes:
            if not node.get("require_approval"):
                return str(node["url"])
        return ""
    needle = target_node.lower()
    for node in nodes:
        if needle in str(node.get("name") or "").lower() or needle in str(node.get("role") or "").lower():
            return str(node["url"])
    return ""


def check_node_headroom(target: str, domain: str, info: dict[str, Any], *, max_load_ratio: float = 4.0) -> None:
    """Enforce quota, RAM, busy-CPU, and load-ratio guards before dispatching to a node."""
    if info.get("quota_exhausted"):
        raise RuntimeError(f"Quota guard blocked {target}: quota_exhausted=true")
    hw = info.get("hardware") if isinstance(info.get("hardware"), dict) else {}
    ram_free = hw.get("ram_free_mb")
    min_ram = 4096 if domain == "heavy" else 512
    if isinstance(ram_free, (int, float)) and ram_free < min_ram:
        raise RuntimeError(f"Resource guard blocked {target}: ram_free_mb={ram_free} < {min_ram}")
    agents_running = int(info.get("agents_running") or 0) or (1 if info.get("running") else 0)
    cpu_load = hw.get("cpu_load_pct")
    if agents_running > 0 and isinstance(cpu_load, (int, float)) and cpu_load >= 90:
        raise RuntimeError(f"Resource guard blocked {target}: busy (agents={agents_running}, cpu_load_pct={cpu_load})")
    cpu_cnt = float(hw.get("cpu_count") or 0)
    load_1m = float(hw.get("load_1m") or 0)
    if cpu_cnt > 0 and load_1m > (max_load_ratio * cpu_cnt):
        raise RuntimeError(f"Resource guard blocked {target}: load_1m={load_1m} > {max_load_ratio * cpu_cnt}")


def select_online_node(
    target: str,
    domain: str,
    fleet_map: dict[str, dict[str, Any]],
    *,
    max_load_ratio: float = 4.0,
) -> tuple[str, dict[str, Any]]:
    """Select an explicit target node or the best online, non-approval, headroom-healthy node."""
    if target:
        return target, fleet_map.get(target.lower()) or {}
    best_name = ""
    best_info: dict[str, Any] = {}
    best_score = -1
    for key, info in fleet_map.items():
        if not info.get("online") or info.get("require_approval"):
            continue
        try:
            check_node_headroom(info.get("name") or key, domain, info, max_load_ratio=max_load_ratio)
        except RuntimeError:
            continue
        score = 10
        if domain in [str(d).lower() for d in (info.get("domains") or [])]:
            score += 50
        if info.get("transport") == "mcphub":
            score += 5
        if not info.get("running"):
            score += 8
        if score > best_score:
            best_score = score
            best_name = str(info.get("name") or key)
            best_info = info
    return best_name, best_info


def _format_output(value: Any, max_chars: int) -> str:
    if isinstance(value, str):
        return value[:max_chars]
    return json.dumps(value, ensure_ascii=False)[:max_chars]


def _quality_guard_on(cfg: dict[str, Any] | None) -> bool:
    if not isinstance(cfg, dict):
        return True
    return bool(((cfg.get("modules") or {}).get("fswarm") or {}).get("quality_guard", True))


def _prompt_with_repo(task: dict[str, Any], repo: str = "") -> str:
    target_repo = str(task.get("repo") or repo or "").strip()
    prompt = apply_fork_context(str(task["prompt"]), task.get("fork"), str(task.get("fork_context") or ""))
    if target_repo and "[Repo:" not in prompt:
        return f"[Repo: {target_repo}]\n{prompt}"
    return prompt


def exec_remote_a2a(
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
    a2a_fn: Any = None,
    url_fn: Any = None,
    headroom_fn: Any = None,
) -> str:
    """Dispatch task to remote node via MCPHub-first (when configured), falling back to direct A2A HTTP."""
    active_cfg = cfg if cfg is not None else load_config()
    eff_timeout = max(10, min(timeout_s, 300))
    call_a2a = a2a_fn or a2a_call
    resolve_url = url_fn or find_node_url
    guard = headroom_fn or check_node_headroom
    live = (
        fleet_map
        if fleet_map is not None
        else ({} if a2a_fn is not None else {str(n.get("name") or "").lower(): n for n in fleet_status(timeout=3.0)})
    )
    target, info = select_online_node(str(task.get("target_node") or ""), task["domain"], live, max_load_ratio=max_load_ratio)
    prompt = _prompt_with_repo(task, repo)
    if target:
        if info.get("online"):
            guard(target, task["domain"], info, max_load_ratio=max_load_ratio)
        elif auto_wake and a2a_fn is None:
            woke = wake_sleeping_node(target, prompt=prompt, approved=approved, timeout_s=min(45, eff_timeout))
            if not woke.get("ok"):
                raise RuntimeError(f"Auto-wake failed for {target}: {woke.get('error')}")
            ready_deadline = time.monotonic() + min(15.0, float(eff_timeout))
            while time.monotonic() < ready_deadline:
                rem = ready_deadline - time.monotonic()
                refreshed = {str(n.get("name") or "").lower(): n for n in fleet_status(timeout=min(3.0, max(0.5, rem)))}
                cand = refreshed.get(target.lower())
                if cand and cand.get("online"):
                    info = cand
                    guard(target, task["domain"], info, max_load_ratio=max_load_ratio)
                    break
                rem = ready_deadline - time.monotonic()
                if rem <= 0:
                    break
                time.sleep(min(2.0, rem))
        elif a2a_fn is None:
            raise RuntimeError(f"Target A2A node '{target}' is offline and auto_wake is disabled.")

    prefer = str(active_cfg.get("modules", {}).get("fleet", {}).get("prefer_transport") or "mcphub-first").lower()
    dispatch_tool = str(active_cfg.get("modules", {}).get("fswarm", {}).get("fleet_dispatch_tool") or "").strip()
    if a2a_fn is None and prefer == "mcphub-first" and dispatch_tool and target and info.get("online"):
        hub_res = dispatch_mcphub_fleet(target, prompt, cfg=active_cfg, approved=approved, timeout_s=eff_timeout)
        if hub_res.get("ok"):
            return validate_backend_output(
                "remote_a2a", hub_res.get("result"),
                enabled=_quality_guard_on(active_cfg),
                max_chars=max_output_chars,
                reject_rag_dump=bool(task.get("read_only")),
            )
        if info.get("transport") == "mcphub":
            raise RuntimeError(f"MCPHub fleet dispatch failed for {target}: {str(hub_res.get('error'))[:220]}")

    url = resolve_url(target)
    if not url:
        raise RuntimeError(f"No reachable A2A node URL for target '{target or 'default'}'")
    res = call_a2a(url, "tasks/send", {"prompt": prompt, "timeout": eff_timeout}, timeout=float(min(eff_timeout, 120)))
    result = res.get("result") if isinstance(res, dict) else {}
    if isinstance(result, dict):
        state = str((result.get("status") or {}).get("state") or "").lower()
        if result.get("ok") is False or state in ("failed", "rejected", "canceled"):
            raise RuntimeError(f"A2A task {state or 'failed'}: {str(result.get('output') or result)[:240]}")
        task_id = str(result.get("id") or "")
        if task_id and state in ("submitted", "working"):
            deadline = time.monotonic() + eff_timeout
            while time.monotonic() < deadline:
                rem = deadline - time.monotonic()
                if rem <= 0:
                    break
                time.sleep(min(2.0, rem))
                poll_timeout = min(15.0, max(1.0, deadline - time.monotonic()))
                poll = call_a2a(url, "tasks/get", {"id": task_id}, timeout=poll_timeout)
                pr = poll.get("result") if isinstance(poll, dict) else {}
                pstate = str((pr.get("status") or {}).get("state") or "").lower()
                if pstate in ("failed", "rejected", "canceled") or pr.get("ok") is False:
                    raise RuntimeError(f"A2A task {pstate or 'failed'}: {str(pr.get('output') or pr)[:240]}")
                if pstate == "completed":
                    return validate_backend_output("remote_a2a", pr, enabled=_quality_guard_on(active_cfg), max_chars=max_output_chars)
            raise RuntimeError(f"A2A task {task_id} timed out after {eff_timeout}s.")
    return validate_backend_output("remote_a2a", result or res, enabled=_quality_guard_on(active_cfg), max_chars=max_output_chars)


def exec_paseo(
    task: dict[str, Any],
    *,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    repo: str = "",
    max_output_chars: int = 6000,
    spawn_fn: Any = None,
    status_fn: Any = None,
) -> str:
    """Spawn and poll a Paseo coding agent with full cfg/repo propagation."""
    eff_timeout = max(10, min(timeout_s, 300))
    target_repo = str(task.get("repo") or repo or "").strip()
    spawner = spawn_fn or paseo_spawn
    poller = status_fn or paseo_status
    provider = str((cfg or {}).get("modules", {}).get("fswarm", {}).get("paseo_provider") or "").strip()
    spawn_kwargs: dict[str, Any] = {"mode": "coding", "title": task["title"]}
    if provider:
        spawn_kwargs["provider"] = provider
    spawned = spawner(target_repo, task["prompt"], **spawn_kwargs)
    status = str((spawned or {}).get("status") or "").lower()
    if status in ("error", "failed", "stopped", "canceled"):
        raise RuntimeError(f"Paseo spawn failed ({status}): {json.dumps(spawned, ensure_ascii=False)[:220]}")
    agent_id = str((spawned or {}).get("agentId") or (spawned or {}).get("id") or "")
    if agent_id:
        deadline = time.monotonic() + eff_timeout
        while time.monotonic() < deadline:
            rem = deadline - time.monotonic()
            if rem <= 0:
                break
            time.sleep(min(2.0, rem))
            st = poller(agent_id)
            pstate = str((st or {}).get("status") or "").lower()
            if pstate in ("error", "failed", "stopped", "canceled"):
                raise RuntimeError(f"Paseo agent {agent_id} {pstate}: {json.dumps(st, ensure_ascii=False)[:220]}")
            if pstate in ("idle", "closed", "completed", "done"):
                return validate_backend_output("paseo", st, enabled=_quality_guard_on(cfg), max_chars=max_output_chars)
        raise RuntimeError(f"Paseo agent {agent_id} timed out after {eff_timeout}s.")
    return validate_backend_output("paseo", spawned, enabled=_quality_guard_on(cfg), max_chars=max_output_chars)


def exec_hermes(
    task: dict[str, Any],
    *,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    repo: str = "",
    max_output_chars: int = 6000,
    mcphub_fn: Any = None,
) -> str:
    """Invoke configured Hermes specialist tool via MCPHub with optional RAG fallback."""
    fs_cfg = (cfg if cfg is not None else load_config()).get("modules", {}).get("fswarm", {})
    tool = str(fs_cfg.get("hermes_tool") or "").strip()
    if not tool:
        raise RuntimeError("Hermes MCPHub tool is not configured (set modules.fswarm.hermes_tool).")
    profiles = dict(fs_cfg.get("hermes_profiles") or {})
    domain = str(task.get("domain") or "research").lower()
    fallback_keys = ("code-architect", "research", "infra", "default") if domain in ("security", "docs", "coding") else ("default", "research")
    specialist = str(profiles.get(domain) or next((profiles[k] for k in fallback_keys if profiles.get(k)), "") or domain)
    call_hub = mcphub_fn or call_mcphub_tool
    eff_timeout = max(8, min(timeout_s, 35 if task.get("read_only") else 120))
    res = call_hub(
        tool,
        {"specialist": specialist, "prompt": _prompt_with_repo(task, repo), "async_mode": False, "mirror_to_telegram": False},
        timeout_s=eff_timeout,
    )
    if not res.get("ok"):
        err_text = str(res.get("error") or "hermes MCPHub call failed")
        err_low = err_text.lower()
        rag_tool = str(fs_cfg.get("hermes_rag_tool") or "").strip()
        is_code_audit = bool(task.get("read_only")) or domain in ("security", "docs", "coding")
        if not is_code_audit and ("profile_unknown" in err_low or "unknown specialist" in err_low) and rag_tool and domain in ("research", "infra"):
            rag_res = call_hub(rag_tool, {"query": task["prompt"][:200]}, timeout_s=min(eff_timeout, 25))
            if rag_res.get("ok"):
                return validate_backend_output("hermes", rag_res.get("result"), enabled=_quality_guard_on(cfg), max_chars=max_output_chars)
        raise RuntimeError(err_text)
    return validate_backend_output(
        "hermes", res.get("result"),
        enabled=_quality_guard_on(cfg),
        max_chars=max_output_chars,
        reject_rag_dump=bool(task.get("read_only")) or domain in ("security", "docs", "coding"),
    )


def exec_agx(
    task: dict[str, Any],
    *,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    repo: str = "",
    max_output_chars: int = 6000,
    mcphub_fn: Any = None,
    http_fn: Any = None,
) -> str:
    """Invoke AGX (Gemini Web pool) MCPHub-first with optional HTTP fallback and quality guard."""
    return _exec_agx_impl(
        task,
        _prompt_with_repo(task, repo),
        timeout_s=timeout_s,
        cfg=cfg,
        max_output_chars=max_output_chars,
        mcphub_fn=mcphub_fn,
        http_fn=http_fn,
    )


_OMNIROUTE_SEM = threading.BoundedSemaphore(4)


def exec_omniroute(
    task: dict[str, Any],
    *,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    repo: str = "",
    max_output_chars: int = 6000,
    chat_fn: Any = None,
) -> str:
    """Invoke OmniRoute with concurrency throttle, balanced cascade budget & quality guard."""
    fn = chat_fn or chat_completion
    prompt = _prompt_with_repo(task, repo)
    guard_on = _quality_guard_on(cfg)
    primary = str(task.get("model_hint") or "auto/fast").strip()
    if task.get("read_only"):
        ladder = list(dict.fromkeys(["auto/fast", "auto/coding", primary, *OMNIROUTE_CASCADE]))
    else:
        ladder = list(dict.fromkeys([primary, *OMNIROUTE_CASCADE]))
    last_err: Exception | None = None
    deadline = time.monotonic() + max(15, min(timeout_s, 90))
    use_sem = chat_fn is None
    if use_sem:
        rem_acq = max(5.0, deadline - time.monotonic() - 10.0)
        if not _OMNIROUTE_SEM.acquire(timeout=rem_acq):
            raise RuntimeError("OmniRoute concurrency slot wait timed out")
    try:
        for attempt in range(2):
            for idx, model in enumerate(ladder):
                rem = deadline - time.monotonic()
                if rem < 3.0:
                    last_err = last_err or RuntimeError("OmniRoute budget exhausted")
                    break
                models_left = max(1, len(ladder) - idx)
                reserve_fast = 15.0 if (models_left > 1 and "auto/fast" in ladder[idx + 1:]) else 0.0
                denom = max(1, models_left - (1 if reserve_fast else 0))
                per_call = max(12 if rem >= 12 else 5, min(30, int((rem - reserve_fast) / denom) + 4, int(rem)))
                try:
                    try:
                        raw = fn(prompt, model=model, system=DEFENSIVE_REVIEW_SYSTEM, timeout=per_call)
                    except TypeError:
                        raw = fn(prompt, model=model, timeout=per_call)
                    return validate_backend_output("omniroute", raw, enabled=guard_on, max_chars=max_output_chars)
                except Exception as exc:
                    last_err = exc
            if attempt == 0 and (deadline - time.monotonic()) >= 8.0 and last_err is not None:
                err_low = str(last_err).lower()
                if "timed out" in err_low or "timeout" in err_low or "429" in err_low or "502" in err_low or "503" in err_low:
                    time.sleep(min(2.0, max(0.2, (deadline - time.monotonic()) * 0.1)))
                    continue
            break
    finally:
        if use_sem:
            _OMNIROUTE_SEM.release()
    raise RuntimeError(f"OmniRoute cascade exhausted ({','.join(ladder)}): {last_err}") from last_err
