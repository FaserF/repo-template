"""Zero-token multi-source candidate discovery across the 6 /autopilot priority domains."""

from __future__ import annotations

import logging
from pathlib import Path
from typing import Any

from autopilot_config import AUTOPILOT_DOMAINS
from autopilot_git_ci import inspect_ci_and_pr_feedback
from autopilot_memory import is_semantically_duplicate
from scrum_bridge import scrum_list
from swarm_review_scan import scan_repo_signals

logger = logging.getLogger("faserf_agy_suite.autopilot_discovery")

_DOMAIN_PRIORITY: dict[str, int] = {d: i for i, d in enumerate(AUTOPILOT_DOMAINS)}
_PRIO_RANK: dict[str, int] = {"P0": 0, "P1": 1, "P2": 2, "P3": 3}

_PILLAR_DOMAIN_MAP: tuple[tuple[str, str, str, str], ...] = (
    ("security-guard", "security", "P0", "Remediate security / privacy / SHA-pin findings"),
    ("bugs-logic-flow", "bugs", "P1", "Fix bugs, exception hygiene, and logic findings"),
    ("ui-ux-motion", "ui-ux", "P2", "Improve UI/UX, contrast, accessibility, and reduced-motion"),
    ("feature-parity", "incomplete-todos", "P2", "Resolve incomplete features, TODOs, stubs, or parity gaps"),
    ("docs-readme", "incomplete-todos", "P2", "Sync docs, README links, and AGENTS metadata"),
    ("efficiency-power", "optimizations", "P2", "Apply efficiency, performance, and resource optimizations"),
    ("ci-tests-coverage", "optimizations", "P2", "Harden CI invariants and expand test coverage"),
)


def _scrum_domain(task: dict[str, Any]) -> str:
    labels = {str(lbl).lower() for lbl in (task.get("labels") or [])}
    kind = str(task.get("kind") or "").lower()
    if "security" in labels or kind == "security":
        return "security"
    if "bug" in labels or kind == "bug":
        return "bugs"
    if "area:frontend" in labels or "ui" in str(task.get("title") or "").lower():
        return "ui-ux"
    if kind in ("feature", "proposal") or "enhancement" in labels:
        return "new-features"
    return "incomplete-todos"


def _collect_scrum_candidates(repo_root: Path) -> list[dict[str, Any]]:
    repo_name = repo_root.resolve().name.lower()
    out: list[dict[str, Any]] = []
    try:
        res = scrum_list(timeout=4.0)
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("Scrum board candidate discovery skipped: %s", exc)
        return out
    if not res.get("ok") or not isinstance(res.get("tasks"), list):
        return out
    for t in res["tasks"]:
        if not isinstance(t, dict):
            continue
        status = str(t.get("status") or "").lower()
        if status not in ("running", "queued", "planned", "in_review", "paused_quota"):
            continue
        if str(t.get("kind") or "").lower() == "proposal" and status == "planned":
            continue
        haystack = f"{t.get('repo_path') or ''} {t.get('repo_full_name') or ''}".lower()
        if repo_name not in haystack and not (repo_name == "smarthome-launcher" and "cevlon" in haystack):
            continue
        out.append({
            "id": str(t.get("task_id") or t.get("issue_key") or ""),
            "issue_key": str(t.get("issue_key") or ""),
            "source": "scrum_board",
            "domain": _scrum_domain(t),
            "priority": str(t.get("priority") or "P2").upper(),
            "title": str(t.get("title") or "").strip(),
            "description": str(t.get("prompt") or "")[:600],
            "files": [],
            "estimated_files": 2 if status == "running" else 3,
            "in_flight": status in ("running", "in_review", "paused_quota"),
        })
    return out


def _collect_static_candidates(repo_root: Path) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    try:
        pillars = scan_repo_signals(repo_root)
    except Exception as exc:  # noqa: BLE001
        logger.debug("Static scan candidate discovery skipped: %s", exc)
        return out
    for pillar, domain, prio, label in _PILLAR_DOMAIN_MAP:
        pdata = pillars.get(pillar) if isinstance(pillars, dict) else None
        hits = pdata.get("hits") if isinstance(pdata, dict) else None
        if not isinstance(hits, list) or not hits:
            continue
        files = [str(h).split(":", 1)[0].strip() for h in hits[:8] if str(h).strip()]
        uniq_files = [f for f in dict.fromkeys(files) if f and f != "."][:6]
        sample = "; ".join(str(h)[:100] for h in hits[:3])
        out.append({
            "id": f"scan:{pillar}",
            "source": "static_scan",
            "domain": domain,
            "priority": prio,
            "title": f"{label} ({len(hits)} finding(s))",
            "description": f"Pillar `{pillar}` in {repo_root.name}: {sample}",
            "files": uniq_files,
            "estimated_files": max(1, min(len(uniq_files) or 2, 6)),
            "in_flight": False,
        })
    return out


def _collect_feature_proposal_slot(repo_root: Path, session: dict[str, Any]) -> list[dict[str, Any]]:
    if "new-features" not in (session.get("domains") or []):
        return []
    custom = str(session.get("custom_instructions") or "").strip()
    title = f"Plan high-value feature proposal: {custom[:90]}" if custom else f"Propose highest-ROI architectural enhancement for {repo_root.name}"
    return [{
        "id": "feature:proposal_slot",
        "source": "roadmap_analysis",
        "domain": "new-features",
        "priority": "P3",
        "title": title,
        "description": custom or "Identify one cohesive, non-speculative feature epic and submit design_spec_md to Cevlon Scrum Board.",
        "files": [],
        "estimated_files": 8,
        "complexity_hint": "complex_epic",
        "in_flight": False,
    }]


def discover_candidates(
    repo_root: Path,
    session: dict[str, Any],
    quota_env: dict[str, Any],
    *,
    seen_titles: list[str] | None = None,
    include_ci: bool = True,
    include_scrum: bool = True,
) -> list[dict[str, Any]]:
    """Discover, deduplicate, filter by domain/quota band, and rank wave candidates."""
    allowed_domains = set(session.get("domains") or AUTOPILOT_DOMAINS)
    seen = list(seen_titles or [])
    raw: list[dict[str, Any]] = []
    if include_ci:
        try:
            raw.extend(inspect_ci_and_pr_feedback(repo_root))
        except Exception as exc:  # noqa: BLE001
            logger.debug("CI/PR feedback discovery skipped: %s", exc)
    if include_scrum:
        raw.extend(_collect_scrum_candidates(repo_root))
    raw.extend(_collect_static_candidates(repo_root))
    raw.extend(_collect_feature_proposal_slot(repo_root, session))

    max_files = int(quota_env.get("max_files_per_wave") or 8)
    closing = quota_env.get("band") == "topic_closing"
    repo_name = repo_root.resolve().name
    filtered: list[dict[str, Any]] = []
    for cand in raw:
        dom = str(cand.get("domain") or "optimizations")
        if cand.get("source") not in ("ci_failure", "pr_review") and dom not in allowed_domains:
            continue
        if is_semantically_duplicate(repo_name, str(cand.get("title") or ""), seen, check_pg=False):
            continue
        est = int(cand.get("estimated_files") or 1)
        if closing and not cand.get("in_flight") and cand.get("complexity_hint") != "complex_epic" and est > max(2, max_files):
            continue
        filtered.append(cand)

    def _sort_key(item: dict[str, Any]) -> tuple[int, int, int, int, int]:
        src_rank = 0 if item.get("source") in ("ci_failure", "pr_review") else (1 if item.get("in_flight") else 2)
        return (src_rank, _PRIO_RANK.get(str(item.get("priority") or "P2").upper(), 2), _DOMAIN_PRIORITY.get(str(item.get("domain") or "optimizations"), 4), int(item.get("estimated_files") or 3) if closing else 0, len(str(item.get("title") or "")))

    filtered.sort(key=_sort_key)
    return filtered
