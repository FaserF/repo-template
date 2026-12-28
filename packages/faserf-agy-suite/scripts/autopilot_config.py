"""Defaults and deterministic slash-command parser for /autopilot and /quota-burn."""

from __future__ import annotations

import copy
import re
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
    ("incomplete-todos", ("todo", "todos", "fixme", "incomplete", "unvollständig", "stub", "parity")),
    ("optimizations", ("optim", "perf", "performance", "efficiency", "refactor", "cleanup", "speed", "memory")),
    ("new-features", ("feature", "features", "neu", "neue", "enhancement", "epic", "idea")),
)
_EXACT_BOUNDARY_ALIASES = frozenset({"ui", "ux", "css", "neu", "fix", "auth", "cve"})

_FLAG_PATTERNS: tuple[tuple[str, str], ...] = (
    ("--no-deploy", "no_deploy"),
    ("--deploy-prod", "deploy_prod"),
    ("--dry-run", "dry_run"),
    ("--drain", "drain"),
    ("--no-push", "no_push"),
    ("--no-merge", "no_merge"),
    ("--no-telegram", "no_telegram"),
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

    if mode == "drain":
        target_min, min_min, adaptive_extend = explicit_duration or 45, 0, False
    elif explicit_duration is not None:
        target_min = explicit_duration
        min_min = min(explicit_duration, int(defaults.get("min_duration_minutes", 60)))
        adaptive_extend = False
    else:
        target_min = int(defaults.get("default_duration_minutes", 120))
        min_min = int(defaults.get("min_duration_minutes", 60))
        adaptive_extend = True

    domains = _extract_domains(cleaned_focus) or list(defaults.get("domains") or AUTOPILOT_DOMAINS)
    allow_prod = bool(flags.get("deploy_prod"))
    dev_deploy_mode = "off" if flags.get("no_deploy") else ("prod_allowed" if allow_prod else str(defaults.get("dev_deploy_mode") or "safe_auto"))

    return {
        "command": command,
        "action": action,
        "mode": mode,
        "target_duration_minutes": target_min,
        "min_duration_minutes": min_min,
        "adaptive_extend": adaptive_extend,
        "burn_floor_pct": float(defaults.get("burn_floor_pct", 1.0)),
        "sanity_min_score": float(defaults.get("sanity_min_score", 0.70)),
        "max_direct_main_files": int(defaults.get("max_direct_main_files", 6)),
        "max_wave_retries": int(defaults.get("max_wave_retries", 2)),
        "stagnation_limit": int(defaults.get("stagnation_limit", 3)),
        "max_turn_waves": int(defaults.get("max_turn_waves", 8)),
        "push_interval_waves": int(defaults.get("push_interval_waves", 1)),
        "auto_merge_non_feature_prs": False if flags.get("no_merge") else bool(defaults.get("auto_merge_non_feature_prs", True)),
        "allow_push": not bool(flags.get("no_push")),
        "allow_telegram": not bool(flags.get("no_telegram")),
        "dry_run": bool(flags.get("dry_run")),
        "dev_deploy_mode": dev_deploy_mode,
        "allow_prod_deploy": allow_prod,
        "domains": domains,
        "explicit_domains": bool(_extract_domains(cleaned_focus)),
        "focus_areas": focus_areas,
        "deep_focus_mode": bool(focus_areas),
        "custom_instructions": cleaned_focus,
    }
