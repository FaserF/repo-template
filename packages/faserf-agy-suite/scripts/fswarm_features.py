"""Official Google Antigravity swarm parity helpers for hybrid /fswarm.

Covers:
- 5-backend intelligent domain routing (agx, agy/native_swarm/remote_a2a, omniroute, paseo, hermes)
- `tasks` sharded fan-out (`<id>-1..k`)
- `n` homogeneous parallel copies (`<id>-1..n`)
- `fork` context propagation (`fork="coordinator"` or member name)
- `workspace` semantics (`inherit`, `share`, `branch`)
- Live `swarm_pane` plan.json synchronization
- Token-saving routing telemetry (`routing_summary`)
"""

from __future__ import annotations

from pathlib import Path
from typing import Any

from swarm_pane import model_hotswap_spec, write_swarm_pane_plan

FALLBACK_CHAINS: dict[str, list[str]] = {
    "ha": ["remote_a2a", "paseo", "hermes", "agx", "omniroute", "local_flash"],
    "heavy": ["remote_a2a", "paseo", "hermes", "agx", "omniroute", "local_flash"],
    "coding": ["paseo", "remote_a2a", "agx", "omniroute", "hermes", "local_flash"],
    "security": ["hermes", "agx", "omniroute", "paseo", "local_flash"],
    "docs": ["omniroute", "agx", "hermes", "paseo", "local_flash"],
    "infra": ["hermes", "remote_a2a", "agx", "omniroute", "local_flash"],
    "research": ["agx", "omniroute", "hermes", "paseo", "local_flash"],
    "local": ["native_swarm", "paseo", "agx", "omniroute", "hermes", "local_flash"],
}

DEFAULT_MODEL_HINTS: dict[str, str] = {
    "docs": "auto/fast",
    "research": "auto/coding",
    "security": "auto/coding",
    "infra": "auto/coding",
    "coding": "auto/coding",
    "ha": "auto/coding",
    "heavy": "auto/coding",
    "local": "auto/coding",
}

DEFAULT_READONLY_AUDIT_CHAINS: dict[str, list[str]] = {
    "docs": ["omniroute", "hermes", "agx", "local_flash"],
    "security": ["omniroute", "hermes", "agx", "local_flash"],
    "default": ["omniroute", "hermes", "agx", "local_flash"],
}

DEFAULT_BACKEND_TIMEOUTS_S: dict[str, int] = {
    "agx": 30,
    "hermes": 55,
    "omniroute": 50,
    "paseo": 90,
    "remote_a2a": 60,
}

DEFAULT_COOLDOWN_S = 300
HEALTH_DECAY_SECONDS = 1800


def is_backend_in_cooldown(
    backend: str,
    health: dict[str, Any] | None,
    *,
    now_ts: int | None = None,
    cooldown_s: int = DEFAULT_COOLDOWN_S,
) -> bool:
    """Return True if a backend recently hit repeated or deterministic infra failures."""
    if not health or backend in ("native_swarm", "local_flash"):
        return False
    st = health.get(backend)
    if not isinstance(st, dict):
        return False
    import time

    cur = int(time.time()) if now_ts is None else int(now_ts)
    last_fail_ts = int(st.get("last_fail_ts") or 0)
    if last_fail_ts <= 0 or (cur - last_fail_ts) >= cooldown_s:
        return False
    consec = int(st.get("consecutive_fails") or 0)
    last_err = str(st.get("last_error") or "")
    return consec >= 3 or (consec >= 1 and is_deterministic_infra_error(last_err))

EXTERNAL_BACKENDS: frozenset[str] = frozenset({"agx", "omniroute", "paseo", "hermes", "remote_a2a"})

_FAST_FAIL_MARKERS: tuple[str, ...] = (
    "http 400",
    "http 500",
    "http 502",
    "http 503",
    "http 504",
    "opencode binary not found",
    "binary not found",
    "profile_unknown",
    "unknown specialist",
    "not configured",
    "status=failed",
    "timed out and was cancelled",
    "timed out after",
    "worker stalled",
    "elapsed=0.0",
    "mcp error: terminated",
    ": terminated",
)


def is_deterministic_infra_error(err_text: str) -> bool:
    """Return True for infra errors where retrying the same backend immediately wastes budget."""
    low = str(err_text or "").lower()
    return any(m in low for m in _FAST_FAIL_MARKERS)


def reorder_chain_by_health(
    chain: list[str],
    health: dict[str, Any] | None,
    *,
    now_ts: int | None = None,
    decay_s: int = HEALTH_DECAY_SECONDS,
) -> list[str]:
    """Promote healthy fast external backends ahead of recently failing ones; decay stale failures to half-open."""
    if not health or len(chain) <= 2:
        return list(chain)
    import time

    cur_ts = int(time.time()) if now_ts is None else int(now_ts)
    tail = [b for b in chain if b in ("native_swarm", "local_flash")]
    ext = [b for b in chain if b not in ("native_swarm", "local_flash")]

    def _score(idx_b: tuple[int, str]) -> tuple[int, int, int]:
        idx, backend = idx_b
        st = health.get(backend)
        if not isinstance(st, dict):
            return (1, 0, idx)
        ok_cnt = int(st.get("ok") or 0)
        fail_cnt = int(st.get("fail") or 0)
        avg_ms = int(st.get("avg_ms") or 0)
        last_err = str(st.get("last_error") or "")
        last_fail_ts = int(st.get("last_fail_ts") or 0)
        stale_fail = last_fail_ts > 0 and (cur_ts - last_fail_ts) >= decay_s
        if stale_fail and fail_cnt > 0:
            # Half-open recovery probe: stale failures drop back to neutral tier.
            return (1, avg_ms or 30000, idx)
        if fail_cnt > ok_cnt or (fail_cnt > 0 and is_deterministic_infra_error(last_err)):
            return (2, avg_ms or 999999, idx)
        if ok_cnt > 0 and fail_cnt == 0:
            return (0, avg_ms or 5000, idx)
        return (1, avg_ms or 50000, idx)

    ordered = [b for _, b in sorted(enumerate(ext), key=_score)]
    return ordered + tail


def resolve_readonly_audit_chain(domain: str, fs_cfg: dict[str, Any] | None = None) -> list[str]:
    """Return configured fallback chain for read-only audit subtasks."""
    cfg_chains = (fs_cfg or {}).get("readonly_audit_chains")
    chains = cfg_chains if isinstance(cfg_chains, dict) else {}
    raw = chains.get(domain) or chains.get("default") or DEFAULT_READONLY_AUDIT_CHAINS.get(domain) or DEFAULT_READONLY_AUDIT_CHAINS["default"]
    return [str(b).strip().lower() for b in raw if str(b).strip()] if isinstance(raw, list) and raw else list(DEFAULT_READONLY_AUDIT_CHAINS["default"])


def resolve_backend_timeout(
    backend: str,
    remaining_s: float,
    fs_cfg: dict[str, Any] | None = None,
    *,
    has_fallback: bool = False,
) -> int:
    """Compute per-backend timeout capped by remaining wall-clock budget and fallback reserve."""
    cfg_caps = (fs_cfg or {}).get("backend_timeouts_s")
    caps = cfg_caps if isinstance(cfg_caps, dict) else {}
    raw_cap = caps.get(backend, DEFAULT_BACKEND_TIMEOUTS_S.get(backend, 45))
    cap = float(raw_cap) if isinstance(raw_cap, (int, float)) else 45.0
    if has_fallback and remaining_s > 28.0:
        budget = min(cap, max(10.0, remaining_s - 22.0))
    else:
        budget = min(cap, max(5.0, remaining_s))
    return max(5, int(budget))


def expand_swarm_tasks(raw_tasks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Expand `tasks` shards and `n` homogeneous copies using official swarm naming (`<id>-k`)."""
    expanded: list[dict[str, Any]] = []
    for idx, item in enumerate(raw_tasks, start=1):
        base_id = str(item.get("id") or f"t{idx}").strip()
        base_title = str(item.get("title") or item.get("prompt") or base_id).strip()
        base_prompt = str(item.get("prompt") or base_title).strip()
        slices = [str(s).strip() for s in (item.get("tasks") or []) if str(s).strip()]
        copies = max(1, int(item.get("n") or 1))

        if len(slices) > 1:
            for k, sl in enumerate(slices, start=1):
                clone = dict(item)
                clone["id"] = f"{base_id}-{k}"
                clone["title"] = f"{base_title} [{sl[:28]}]"
                clone["prompt"] = f"[Shard {k}/{len(slices)}: {sl}]\n{base_prompt}"
                clone["shard"] = sl
                clone["tasks"] = []
                clone["n"] = 1
                expanded.append(clone)
        elif copies > 1:
            for k in range(1, copies + 1):
                clone = dict(item)
                clone["id"] = f"{base_id}-{k}"
                clone["title"] = f"{base_title} (#{k})"
                clone["prompt"] = f"[Worker copy {k}/{copies}]\n{base_prompt}"
                clone["n"] = 1
                expanded.append(clone)
        else:
            clone = dict(item)
            clone["id"] = base_id
            clone["title"] = base_title
            clone["prompt"] = base_prompt
            expanded.append(clone)
    return expanded


def apply_fork_context(prompt: str, fork: str | None, fork_context: str = "") -> str:
    """Propagate coordinator/member context into forked external workers."""
    if not fork and not fork_context:
        return prompt
    header_parts: list[str] = []
    if fork:
        header_parts.append(f"fork={fork}")
    header = f"[Inherited Context ({', '.join(header_parts)})]" if header_parts else "[Inherited Context]"
    if fork_context.strip():
        return f"{header}\n{fork_context.strip()[:1600]}\n\n{prompt}"
    return f"{header}\n{prompt}"


def normalize_workspace(raw: str | None, *, is_external_repo: bool = False, is_readonly: bool = False) -> str:
    """Validate official swarm workspace modes (`inherit`, `share`, `branch`)."""
    ws = str(raw or "").strip().lower()
    if ws in ("inherit", "share", "branch"):
        return ws
    if is_external_repo or is_readonly:
        return "inherit"
    return "share"


def build_routing_summary(results: list[dict[str, Any]], native_tasks: list[dict[str, Any]]) -> dict[str, Any]:
    """Compute per-backend counts and estimated AGY host-token offload ratio."""
    counts: dict[str, int] = {
        "agx": 0,
        "omniroute": 0,
        "paseo": 0,
        "hermes": 0,
        "remote_a2a": 0,
        "native_swarm": len(native_tasks),
        "local_flash": 0,
        "failed": 0,
    }
    for r in results:
        backend = str(r.get("backend_used") or "").strip().lower()
        if not r.get("ok"):
            if backend == "local_flash":
                counts["local_flash"] += 1
            else:
                counts["failed"] += 1
        elif backend in counts:
            counts[backend] += 1
        else:
            counts["failed"] += 1

    external_ok = sum(counts[b] for b in EXTERNAL_BACKENDS)
    total = external_ok + counts["native_swarm"] + counts["local_flash"] + counts["failed"]
    offload_pct = round((external_ok / total) * 100.0, 1) if total > 0 else 0.0
    return {
        "total_tasks": total,
        "external_succeeded": external_ok,
        "agy_host_offload_pct": offload_pct,
        "by_backend": {k: v for k, v in counts.items() if v > 0},
    }


def maybe_sync_swarm_pane(
    conv_id: str,
    pane_plan: dict[str, Any],
    *,
    app_data_dir: Path | None = None,
) -> str | None:
    """Best-effort write of official Swarm UI `plan.json` when a conversation id is supplied."""
    cid = str(conv_id or "").strip()
    if not cid or not pane_plan:
        return None
    try:
        path = write_swarm_pane_plan(cid, pane_plan, app_data_dir=app_data_dir)
        return str(path)
    except (OSError, ValueError):
        return None


def enrich_task_official_fields(item: dict[str, Any], *, is_external_repo: bool = False) -> dict[str, Any]:
    """Attach official swarm metadata (`workspace`, `fork`, `model_hotswap`, `shard`)."""
    domain = str(item.get("domain") or "local").lower()
    is_ro = domain in ("research", "docs", "security")
    fork = str(item.get("fork") or "").strip() or None
    return {
        "workspace": normalize_workspace(item.get("workspace"), is_external_repo=is_external_repo, is_readonly=is_ro),
        "fork": fork,
        "shard": str(item.get("shard") or "").strip() or None,
        "model_hotswap": model_hotswap_spec(),
    }


def update_backend_health(existing: dict[str, Any] | None, results: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    """Aggregate rolling per-backend success/failure/latency & cooldown telemetry."""
    import time

    now_ts = int(time.time())
    health: dict[str, dict[str, Any]] = {
        k: dict(v) for k, v in (existing or {}).items() if isinstance(v, dict)
    }
    for res in results:
        elapsed = int(res.get("elapsed_ms") or 0)
        for att in res.get("attempts") or []:
            backend = str(att.get("backend") or "").strip().lower()
            if not backend or backend == "local_flash":
                continue
            entry = health.setdefault(backend, {"ok": 0, "fail": 0, "avg_ms": 0, "last_error": "", "consecutive_fails": 0, "last_fail_ts": 0})
            if att.get("ok"):
                att_ms = int(att.get("elapsed_ms") or elapsed or 0)
                prev_ok = int(entry.get("ok") or 0)
                prev_avg = int(entry.get("avg_ms") or 0)
                entry["ok"] = prev_ok + 1
                entry["avg_ms"] = int(((prev_avg * prev_ok) + att_ms) / (prev_ok + 1)) if att_ms > 0 else prev_avg
                entry["last_error"] = ""
                entry["consecutive_fails"] = 0
            elif not att.get("skipped"):
                entry["fail"] = int(entry.get("fail") or 0) + 1
                entry["consecutive_fails"] = int(entry.get("consecutive_fails") or 0) + 1
                entry["last_fail_ts"] = now_ts
                entry["last_error"] = str(att.get("error") or att.get("fallback") or "")[:180]
    return health


def sanitize_backend_health(existing: dict[str, Any] | None, results: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    """Update backend health strictly from well-formed attempt records."""
    filtered: list[dict[str, Any]] = []
    for res in results:
        if not isinstance(res, dict):
            continue
        atts = [a for a in (res.get("attempts") or []) if isinstance(a, dict) and str(a.get("backend") or "").strip()]
        if atts:
            filtered.append({**res, "attempts": atts})
    return update_backend_health(existing, filtered)
