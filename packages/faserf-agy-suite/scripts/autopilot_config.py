"""Defaults and deterministic slash-command parser for /autopilot and /quota-burn."""

from __future__ import annotations

import copy
import re
import time
from typing import Any

AUTOPILOT_DOMAINS: tuple[str, ...] = (
    "security",
    "bugs",
    "ui-ux",
    "incomplete-todos",
    "optimizations",
    "new-features",
)

DEFAULT_AUTOPILOT_CONFIG: dict[str, Any] = {
    "enabled": True,
    "default_duration_minutes": 120,
    "min_duration_minutes": 60,
    "duration_tolerance_minutes": 20,
    "grill_me_before_start": True,
    "burn_floor_pct": 1.0,
    "sanity_min_score": 0.70,
    "max_direct_main_files": 6,
    "max_wave_retries": 2,
    "stagnation_limit": 3,
    "max_turn_waves": 25,
    "push_interval_waves": 1,
    "auto_merge_non_feature_prs": True,
    "dev_deploy_mode": "safe_auto",
    "infisical_project_slug": "Jarvis-Fleet",
    "infisical_project_id": "",
    "infisical_env": "prod",
    "domains": list(AUTOPILOT_DOMAINS),
}

_SLASH_PREFIX_RE = re.compile(r"^\s*(/(?:autopilot|quota-burn))(?:\s+(.*))?$", re.I | re.S)
_DURATION_RE = re.compile(r"\b(\d+(?:[.,]\d+)?)\s*(h|hr|hrs|hour|hours|stunde|stunden|m|min|mins|minute|minutes|minuten)\b", re.I)
_AREA_RE = re.compile(r"(?<!\S)(?:area|module|focus|bereich):([^\s;]+)", re.I)
_SUBCOMMAND_WORDS = frozenset({"status", "stop", "cancel", "resume", "drain", "start"})

_DOMAIN_ALIASES: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("security", ("security", "sicherheit", "vuln", "cve", "owasp", "secrets", "auth")),
    ("bugs", ("bug", "bugs", "fix", "fixes", "fehler", "crash", "regression")),
    ("ui-ux", ("ui", "ux", "css", "a11y", "accessibility", "motion", "layout", "design")),
    ("incomplete-todos", ("todo", "todos", "fixme", "incomplete", "unvollständig", "stub", "parity", "fehlt", "fehlend", "missing")),
    ("optimizations", ("optim", "perf", "performance", "efficiency", "refactor", "cleanup", "speed", "memory")),
    ("new-features", ("feature", "features", "neu", "neue", "enhancement", "epic", "idea", "funktionalität", "functionality")),
)
_EXACT_BOUNDARY_ALIASES = frozenset({"ui", "ux", "css", "neu", "fix", "auth", "cve", "fehlt", "missing"})

_FLAG_PATTERNS: tuple[tuple[str, str], ...] = (
    ("--no-deploy", "no_deploy"),
    ("--deploy-prod", "deploy_prod"),
    ("--dry-run", "dry_run"),
    ("--drain", "drain"),
    ("--no-push", "no_push"),
    ("--no-merge", "no_merge"),
    ("--no-telegram", "no_telegram"),
    ("--no-grill", "no_grill"),
    ("--yes", "no_grill"),
)


def merged_autopilot_config(cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Return effective autopilot config merged over defaults."""
    out = copy.deepcopy(DEFAULT_AUTOPILOT_CONFIG)
    raw = ((cfg or {}).get("modules") or {}).get("autopilot")
    if isinstance(raw, dict):
        for k, v in raw.items():
            if k in out:
                out[k] = copy.deepcopy(v)
    return out


def is_autopilot_prompt(text: str) -> bool:
    """Return True when prompt starts with /autopilot or /quota-burn."""
    return bool(_SLASH_PREFIX_RE.match(str(text or "")))


def _parse_duration_minutes(text: str) -> int | None:
    match = _DURATION_RE.search(text)
    if not match:
        return None
    val = float(match.group(1).replace(",", "."))
    unit = match.group(2).lower()
    minutes = val * 60.0 if unit.startswith(("h", "s")) else val
    return max(5, min(720, round(minutes)))


def _extract_domains(text: str) -> list[str]:
    low = text.lower()
    found: list[str] = []
    for canonical, aliases in _DOMAIN_ALIASES:
        matched = False
        for alias in aliases:
            pat = (
                rf"(?<![a-z0-9]){re.escape(alias)}(?![a-z0-9])"
                if alias in _EXACT_BOUNDARY_ALIASES
                else rf"(?<![a-z0-9]){re.escape(alias)}"
            )
            if re.search(pat, low):
                matched = True
                break
        if matched:
            found.append(canonical)
    return found


def compute_tolerance_minutes(target_min: int, configured_tol: int = 20) -> int:
    """Scale tolerance proportionally for short runs while honoring the configured cap."""
    safe_target = max(5, int(target_min or 0))
    safe_tol = max(5, int(configured_tol or 20))
    return min(safe_tol, max(5, round(safe_target * 0.2)))


def assess_grill_me_gaps(
    *,
    focus_areas: list[str],
    explicit_domains: bool,
    explicit_duration: int | None,
    flags: dict[str, bool],
) -> list[str]:
    """Identify ambiguous or high-leverage dimensions to clarify via pre-start /grill-me."""
    gaps: list[str] = []
    if not focus_areas:
        gaps.append("scope_areas")
    if not explicit_domains:
        gaps.append("domains")
    if explicit_duration is None:
        gaps.append("duration")
    if not any(flags.get(k) for k in ("no_push", "no_merge", "no_deploy", "deploy_prod")):
        gaps.append("delivery_policy")
    gaps.append("quality_bar")
    return gaps


def compute_duration_window(session: dict[str, Any], now_ts: int | None = None) -> dict[str, Any]:
    """Compute [soft_min, target, hard_max] timestamps and lifecycle phase for a session."""
    now = int(time.time()) if now_ts is None else int(now_ts)
    started_at = int(session.get("resumed_at") or session.get("started_at") or now)
    deadline_ts = int(session.get("deadline_ts") or 0)
    tol_min = max(0, int(session.get("duration_tolerance_minutes") or 0))
    target_min = int(session.get("target_duration_minutes") or 0)
    if target_min <= 0 and deadline_ts > started_at:
        target_min = max(1, round((deadline_ts - started_at) / 60.0))
    soft_min_end_ts = int(session.get("soft_min_end_ts") or session.get("min_end_ts") or 0)
    hard_deadline_ts = int(
        session.get("hard_deadline_ts")
        or (deadline_ts + tol_min * 60 if deadline_ts and tol_min > 0 else deadline_ts)
    )
    elapsed_min = round(max(0, now - started_at) / 60.0, 1)
    soft_min_min = round(max(0, soft_min_end_ts - started_at) / 60.0) if soft_min_end_ts > 0 else 0
    hard_max_min = round(max(0, hard_deadline_ts - started_at) / 60.0) if hard_deadline_ts > 0 else target_min
    rem_min = max(0.0, round((soft_min_end_ts - now) / 60.0, 1)) if soft_min_end_ts > 0 else 0.0
    rem_target = max(0.0, round((deadline_ts - now) / 60.0, 1)) if deadline_ts > 0 else 0.0
    rem_hard = max(0.0, round((hard_deadline_ts - now) / 60.0, 1)) if hard_deadline_ts > 0 else 0.0

    if deadline_ts <= 0:
        phase = "main"
    elif hard_deadline_ts > 0 and now >= hard_deadline_ts:
        phase = "expired"
    elif now >= deadline_ts:
        phase = "grace"
    elif soft_min_end_ts > 0 and now >= soft_min_end_ts:
        phase = "wrap_up"
    elif soft_min_end_ts > 0 and now < soft_min_end_ts:
        phase = "main"
    else:
        phase = "wrap_up"

    return {
        "phase": phase,
        "started_at": started_at,
        "soft_min_end_ts": soft_min_end_ts,
        "deadline_ts": deadline_ts,
        "hard_deadline_ts": hard_deadline_ts,
        "elapsed_min": elapsed_min,
        "soft_min_min": soft_min_min,
        "target_min": target_min,
        "hard_max_min": hard_max_min,
        "tolerance_min": tol_min,
        "remaining_to_min_min": rem_min,
        "remaining_to_target_min": rem_target,
        "remaining_to_hard_min": rem_hard,
    }


def parse_autopilot_args(raw_text: str, *, default_cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Parse /autopilot or /quota-burn command text into a normalized run spec."""
    defaults = copy.deepcopy(DEFAULT_AUTOPILOT_CONFIG)
    if isinstance(default_cfg, dict):
        defaults.update(default_cfg)

    text = str(raw_text or "").strip()
    m = _SLASH_PREFIX_RE.match(text)
    command = m.group(1).lower() if m else "/autopilot"
    body = ((m.group(2) if m else text) or "").strip()

    flags: dict[str, bool] = {}
    cleaned = body
    for tok, key in _FLAG_PATTERNS:
        pat = re.compile(rf"(?<!\S){re.escape(tok)}(?!\S)", re.I)
        if pat.search(cleaned):
            flags[key] = True
            cleaned = pat.sub(" ", cleaned)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()

    action = "start"
    mode = "drain" if command == "/quota-burn" or flags.get("drain") else "full"
    parts = cleaned.split(None, 1) if cleaned else []
    if parts and parts[0].lower() in _SUBCOMMAND_WORDS:
        sub = parts[0].lower()
        rest = parts[1].strip() if len(parts) > 1 else ""
        if sub == "drain":
            action, mode, cleaned = "start", "drain", rest
        elif sub == "start":
            action, cleaned = "start", rest
        elif sub in ("stop", "cancel"):
            action, cleaned = "stop", rest
        else:
            action, cleaned = sub, rest

    focus_areas: list[str] = []
    for raw_area in _AREA_RE.findall(cleaned):
        for part in raw_area.split(","):
            tok = part.strip().strip("./,:").lower()
            if tok and tok not in focus_areas:
                focus_areas.append(tok)
    if focus_areas:
        cleaned = re.sub(r"\s+", " ", _AREA_RE.sub(" ", cleaned)).strip()

    explicit_duration = _parse_duration_minutes(cleaned)
    if explicit_duration is not None:
        cleaned_focus = re.sub(r"\s+", " ", _DURATION_RE.sub(" ", cleaned)).strip(" ,;:-")
    else:
        cleaned_focus = cleaned

    cfg_tol = int(defaults.get("duration_tolerance_minutes", 20))
    if mode == "drain":
        target_min, min_min, tol_min, adaptive_extend = explicit_duration or 45, 0, 0, False
    elif explicit_duration is not None:
        target_min = explicit_duration
        tol_min = compute_tolerance_minutes(target_min, cfg_tol)
        min_min = max(5, target_min - tol_min)
        adaptive_extend = False
    else:
        target_min = int(defaults.get("default_duration_minutes", 120))
        tol_min = compute_tolerance_minutes(target_min, cfg_tol)
        min_min = int(defaults.get("min_duration_minutes", 60))
        adaptive_extend = True

    extracted_domains = _extract_domains(cleaned_focus)
    explicit_domains = bool(extracted_domains)
    domains = extracted_domains or list(defaults.get("domains") or AUTOPILOT_DOMAINS)
    allow_prod = bool(flags.get("deploy_prod"))
    dev_deploy_mode = "off" if flags.get("no_deploy") else ("prod_allowed" if allow_prod else str(defaults.get("dev_deploy_mode") or "safe_auto"))
    grill_me_required = bool(
        action == "start"
        and mode != "drain"
        and not flags.get("dry_run")
        and not flags.get("no_grill")
        and bool(defaults.get("grill_me_before_start", True))
    )
    grill_me_gaps = (
        assess_grill_me_gaps(
            focus_areas=focus_areas,
            explicit_domains=explicit_domains,
            explicit_duration=explicit_duration,
            flags=flags,
        )
        if grill_me_required
        else []
    )

    return {
        "command": command,
        "action": action,
        "mode": mode,
        "target_duration_minutes": target_min,
        "min_duration_minutes": min_min,
        "duration_tolerance_minutes": tol_min,
        "explicit_duration_minutes": explicit_duration,
        "adaptive_extend": adaptive_extend,
        "burn_floor_pct": float(defaults.get("burn_floor_pct", 1.0)),
        "sanity_min_score": float(defaults.get("sanity_min_score", 0.70)),
        "max_direct_main_files": int(defaults.get("max_direct_main_files", 6)),
        "max_wave_retries": int(defaults.get("max_wave_retries", 2)),
        "stagnation_limit": int(defaults.get("stagnation_limit", 3)),
        "max_turn_waves": int(defaults.get("max_turn_waves", 25)),
        "push_interval_waves": int(defaults.get("push_interval_waves", 1)),
        "auto_merge_non_feature_prs": False if flags.get("no_merge") else bool(defaults.get("auto_merge_non_feature_prs", True)),
        "allow_push": not bool(flags.get("no_push")),
        "allow_telegram": not bool(flags.get("no_telegram")),
        "dry_run": bool(flags.get("dry_run")),
        "no_grill": bool(flags.get("no_grill")),
        "grill_me_required": grill_me_required,
        "grill_me_gaps": grill_me_gaps,
        "dev_deploy_mode": dev_deploy_mode,
        "allow_prod_deploy": allow_prod,
        "domains": domains,
        "explicit_domains": explicit_domains,
        "focus_areas": focus_areas,
        "deep_focus_mode": bool(focus_areas),
        "custom_instructions": cleaned_focus,
    }
