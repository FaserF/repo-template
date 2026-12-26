"""Domain classification, node selection, and state persistence for /fswarm."""

from __future__ import annotations

import json
import logging
import os
import re
import threading
from pathlib import Path
from typing import Any

from config_store import suite_data_dir
from fswarm_features import sanitize_backend_health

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
_APPROVAL_CONTEXT_CUT_RE = re.compile(r"\n\s*GROUNDED REPO EVIDENCE:.*$", re.S | re.I)

_STATE_LOCK = threading.Lock()


def state_path() -> Path:
    return suite_data_dir() / "fswarm_state.json"


def load_state() -> dict[str, Any]:
    p = state_path()
    if p.is_file():
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (OSError, json.JSONDecodeError) as exc:
            logger.debug("Ignoring unreadable fswarm_state.json: %s", exc)
    return {"runs": []}


def save_run(summary: dict[str, Any]) -> None:
    with _STATE_LOCK:
        state = load_state()
        runs = list(state.get("runs") or [])
        runs.append(summary)
        state["runs"] = runs[-30:]
        state["last_run"] = summary
        state["backend_health"] = sanitize_backend_health(state.get("backend_health"), summary.get("results") or [])
        p = state_path()
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.parent / f"{p.name}.{os.getpid()}.{threading.get_ident()}.tmp"
        try:
            tmp.write_text(json.dumps(state, indent=2, ensure_ascii=False), encoding="utf-8")
            tmp.replace(p)
        except OSError:
            tmp.unlink(missing_ok=True)
            raise


def format_fswarm_status(cfg: dict[str, Any], effective_mode: str, state: dict[str, Any]) -> dict[str, Any]:
    """Build persisted /fswarm execution summary dictionary."""
    fs_cfg = cfg.get("modules", {}).get("fswarm", {})
    return {
        "enabled": bool(fs_cfg.get("enabled", True)),
        "configured_mode": str(fs_cfg.get("mode", "hybrid")),
        "effective_mode": effective_mode,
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


def classify_domain(text: str) -> str:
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


def split_goal(goal: str) -> list[str]:
    parts = [p.strip(" -\t") for p in re.split(r"[;\n]+", goal) if p.strip(" -\t")]
    return parts or [goal.strip()]


def pick_target_node(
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
        if any(tok and re.search(rf"\b{re.escape(tok)}\b", low) for tok in names) and not is_readonly_audit:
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
