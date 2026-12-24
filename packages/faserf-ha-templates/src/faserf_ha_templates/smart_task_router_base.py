"""Zero-LLM-token deterministic workload router and candidate scorer."""

from __future__ import annotations

import re
from typing import Any

WORKLOAD_TYPES: tuple[str, ...] = (
    "ha",
    "gateway_media",
    "heavy_build_test",
    "gpu",
    "general_code",
    "quick",
)

_DOMAIN_SYNONYMS: dict[str, frozenset[str]] = {
    "ha": frozenset({"ha", "homeassistant", "home_assistant", "config", "hass"}),
    "gateway_media": frozenset(
        {"gateway_media", "gateway", "media", "proxy", "bot", "telegram"}
    ),
    "heavy_build_test": frozenset(
        {"heavy_build_test", "heavy", "build", "test", "ci", "android", "docker"}
    ),
    "gpu": frozenset({"gpu", "cuda", "rocm", "rtx", "ml", "inference", "vision"}),
    "general_code": frozenset({"general_code", "code", "dev", "coding"}),
    "quick": frozenset({"quick", "fast", "chat", "triage"}),
}

_GPU_RE = re.compile(
    r"\b(?:cuda|rocm|vram|rtx|gpu|whisper|stable\s+diffusion|flux|ollama|llama\.cpp|"
    r"pytorch|tensorrt|fine[- ]?tune|blender|nvenc)\b",
    re.IGNORECASE,
)
_HA_RE = re.compile(
    r"(?:/config\b|\b(?:home\s*assistant|homeassistant|hass|lovelace|esphome|"
    r"custom_components|entity_id|zigbee|z-?wave|automation|blueprint|mqtt)\b)",
    re.IGNORECASE,
)
_GATEWAY_MEDIA_RE = re.compile(
    r"\b(?:jellyfin|plex|emby|radarr|sonarr|lidarr|prowlarr|immich|frigate|"
    r"traefik|nginx|caddy|reverse\s+proxy|gateway|telegram\s+bot|webhook|"
    r"adguard|pihole|dns)\b",
    re.IGNORECASE,
)
_HEAVY_RE = re.compile(
    r"\b(?:gradle|android|apk|aar|docker\s+build|buildx|compile|cargo|cmake|"
    r"full\s+test\s+suite|pytest|vitest|playwright|e2e|monorepo|migration|"
    r"vite\s+build|npm\s+run\s+build|mypy)\b",
    re.IGNORECASE,
)
_QUICK_RE = re.compile(
    r"\b(?:explain|summari[sz]e|status|what\s+is|how\s+does|typo|rename|ping|help|list)\b",
    re.IGNORECASE,
)

_HINT_MAP: dict[str, str] = {
    "ha": "ha",
    "homeassistant": "ha",
    "home_assistant": "ha",
    "config": "ha",
    "gateway": "gateway_media",
    "media": "gateway_media",
    "gateway_media": "gateway_media",
    "build": "heavy_build_test",
    "test": "heavy_build_test",
    "ci": "heavy_build_test",
    "android": "heavy_build_test",
    "heavy": "heavy_build_test",
    "heavy_build_test": "heavy_build_test",
    "gpu": "gpu",
    "ml": "gpu",
    "code": "general_code",
    "general_code": "general_code",
    "quick": "quick",
    "fast": "quick",
}


def infer_workload_type(
    prompt: str,
    *,
    domain_hint: str = "",
    workload_type: str = "",
    repo: str = "",
) -> str:
    """Deterministically infer the canonical workload type with zero LLM tokens."""
    explicit = workload_type.strip().lower()
    if explicit in WORKLOAD_TYPES:
        return explicit

    hint = domain_hint.strip().lower()
    if hint in _HINT_MAP:
        return _HINT_MAP[hint]

    repo_l = repo.strip().lower()
    text = f"{repo} {prompt}".strip()
    if _GPU_RE.search(text):
        return "gpu"
    if _HA_RE.search(text) or repo_l.startswith("ha-") or "/ha-" in repo_l:
        return "ha"
    if _GATEWAY_MEDIA_RE.search(text):
        return "gateway_media"
    if _HEAVY_RE.search(text):
        return "heavy_build_test"
    if len(prompt.strip()) <= 140 and _QUICK_RE.search(prompt):
        return "quick"
    return "general_code"


def _candidate_id(candidate: dict[str, Any]) -> str:
    return str(
        candidate.get("id") or candidate.get("node_id") or candidate.get("name") or ""
    ).strip()


def _effective_quota_pct(candidate: dict[str, Any]) -> float | None:
    if isinstance(candidate.get("quota_pct"), (int, float)):
        return float(candidate["quota_pct"])
    parts = [
        float(candidate[k])
        for k in ("quota_7d_pct", "quota_5h_pct")
        if isinstance(candidate.get(k), (int, float))
    ]
    return min(parts) if parts else None


def score_candidate(
    candidate: dict[str, Any],
    workload: str,
    *,
    prefer_runtime: str = "auto",
    auto_wake: bool = True,
) -> dict[str, Any]:
    """Score a single fleet node candidate for the given workload type."""
    node_id = _candidate_id(candidate)
    node_id_l = node_id.lower()
    profile = str(candidate.get("profile") or "").strip().lower()
    domains = {str(d).lower() for d in candidate.get("domains") or ()}
    capabilities = {str(c).lower() for c in candidate.get("capabilities") or ()}
    tags = {str(t).lower() for t in candidate.get("tags") or ()}
    all_traits = domains | capabilities | tags
    synonyms = _DOMAIN_SYNONYMS.get(workload, frozenset({workload.lower()}))

    reasons: list[str] = []
    eligible = True
    approval_required = "gaming" in tags or "gaming" in node_id_l
    if approval_required:
        eligible = False
        reasons.append("gaming node requires explicit approval")

    # 1. Domain affinity
    domain_score = 0.0
    if all_traits & synonyms:
        domain_score += 40.0
        reasons.append(f"domain affinity matched {workload}")

    ram_raw = candidate.get("ram_free_mb")
    ram_free_mb = float(ram_raw) if isinstance(ram_raw, (int, float)) else None
    is_low_ram_gateway = (
        profile in ("low_ram_gateway", "arm64_gateway")
        or "low_ram_gateway" in tags
        or "arm64_gateway" in tags
    )
    if (
        workload == "heavy_build_test"
        and is_low_ram_gateway
        and ram_free_mb is not None
        and ram_free_mb < 6144.0
    ):
        domain_score -= 50.0
        reasons.append("low free RAM on gateway node for heavy build/test")

    # 2. Quota headroom
    quota_score = 0.0
    quota_pct = _effective_quota_pct(candidate)
    if quota_pct is not None:
        clamped = max(0.0, min(100.0, quota_pct))
        quota_score = round(clamped * 0.30, 2)
    else:
        quota_score = 15.0
    if bool(candidate.get("quota_exhausted")) or candidate.get("tos_healthy") is False:
        quota_score -= 100.0
        eligible = False
        reasons.append("quota exhausted or ToS unhealthy")

    # 3. Hardware headroom (0..20)
    hw_score = 0.0
    if ram_free_mb is not None:
        hw_score += max(0.0, min(8.0, (ram_free_mb / 8192.0) * 8.0))
    else:
        hw_score += 4.0

    cpu_raw = candidate.get("cpu_load_pct")
    if isinstance(cpu_raw, (int, float)):
        hw_score += max(0.0, min(7.0, ((100.0 - float(cpu_raw)) / 100.0) * 7.0))
    else:
        hw_score += 3.5

    disk_raw = candidate.get("disk_free_gb")
    if isinstance(disk_raw, (int, float)):
        hw_score += max(0.0, min(5.0, (float(disk_raw) / 50.0) * 5.0))
    else:
        hw_score += 2.5

    thermal_raw = candidate.get("thermal_c")
    if isinstance(thermal_raw, (int, float)) and float(thermal_raw) >= 80.0:
        hw_score -= 10.0
        reasons.append(f"high thermal {thermal_raw}C")
    if bool(candidate.get("on_battery")):
        hw_score -= 10.0
        reasons.append("running on battery")
    hw_score = round(hw_score, 2)

    # 4. Availability & active load
    online = bool(candidate.get("online", True))
    wake_supported = bool(candidate.get("wake_supported", False))
    active = int(candidate.get("active_tasks") or 0) + int(
        candidate.get("agents_running") or 0
    )
    wake_required = False
    avail_score = 0.0
    if online:
        state = "online"
        if active == 0:
            avail_score += 10.0
        else:
            avail_score -= 10.0 * active
            reasons.append(f"{active} active task(s)")
    elif wake_supported and auto_wake and workload == "heavy_build_test":
        state = "sleeping_wakeable"
        wake_required = True
        avail_score -= 5.0
        reasons.append("sleeping wakeable worker")
    else:
        state = "offline"
        avail_score -= 100.0
        eligible = False
        reasons.append("node offline")

    # 5. Optional runtime preference bonus
    runtime_score = 0.0
    pref = prefer_runtime.strip().lower()
    if pref and pref != "auto":
        node_rt = str(candidate.get("runtime") or "").strip().lower()
        node_rts = {str(r).strip().lower() for r in candidate.get("runtimes") or ()}
        if pref == node_rt or pref in node_rts:
            runtime_score = 5.0
            reasons.append(f"preferred runtime {pref}")

    total = round(
        domain_score + quota_score + hw_score + avail_score + runtime_score, 2
    )
    return {
        "id": node_id,
        "name": str(candidate.get("name") or node_id),
        "score": total,
        "eligible": eligible,
        "approval_required": approval_required,
        "state": state,
        "wake_required": wake_required,
        "breakdown": {
            "domain": round(domain_score, 2),
            "quota": round(quota_score, 2),
            "hardware": hw_score,
            "availability": round(avail_score, 2),
            "runtime": runtime_score,
        },
        "reasons": reasons,
        "candidate": candidate,
    }


def rank_candidates(
    candidates: list[dict[str, Any]],
    prompt: str,
    *,
    domain_hint: str = "",
    workload_type: str = "",
    repo: str = "",
    prefer_runtime: str = "auto",
    target_node: str = "",
    auto_wake: bool = True,
) -> dict[str, Any]:
    """Infer workload, score all candidates, and select the best target."""
    workload = infer_workload_type(
        prompt, domain_hint=domain_hint, workload_type=workload_type, repo=repo
    )
    target_l = target_node.strip().lower()
    scored = [
        score_candidate(c, workload, prefer_runtime=prefer_runtime, auto_wake=auto_wake)
        for c in candidates
    ]

    def _matches_target(item: dict[str, Any]) -> bool:
        if not target_l:
            return False
        return target_l in (item["id"].lower(), item["name"].lower())

    scored.sort(
        key=lambda item: (
            _matches_target(item),
            item["eligible"],
            item["score"],
            not item["wake_required"],
            item["id"],
        ),
        reverse=True,
    )

    selected: dict[str, Any] | None = None
    if target_l:
        for item in scored:
            if _matches_target(item):
                selected = item
                break
    else:
        for item in scored:
            if item["eligible"]:
                selected = item
                break

    return {
        "workload_type": workload,
        "selected": selected,
        "candidates": scored,
    }


__all__ = [
    "WORKLOAD_TYPES",
    "infer_workload_type",
    "rank_candidates",
    "score_candidate",
]
