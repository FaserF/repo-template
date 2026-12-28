"""PostgreSQL pgvector recall, semantic deduplication, and wave learning for /autopilot."""

from __future__ import annotations

import logging
import re
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

from project_state import mark_project_fresh
from vector_client import (
    DEFAULT_SOURCES,
    hybrid_search,
    make_chunk_id,
    redact_secrets,
    upsert_chunks,
)
from vector_client import load_config as load_vector_config

logger = logging.getLogger("faserf_agy_suite.autopilot_memory")

_TOKEN_RE = re.compile(r"[a-z0-9]{3,}")


def _jaccard_similarity(a: str, b: str) -> float:
    ta, tb = set(_TOKEN_RE.findall(a.lower())), set(_TOKEN_RE.findall(b.lower()))
    return len(ta & tb) / len(ta | tb) if (ta and tb) else 0.0


def recall_repo_context(repo_root: Path, focus_query: str = "", *, limit: int = 6) -> dict[str, Any]:
    """Query PostgreSQL pgvector for repo architecture notes, lessons, and [pinned] guardrails."""
    repo_name = repo_root.resolve().name
    query = f"{repo_name} {focus_query or 'architecture bugs security conventions pinned'}".strip()
    vcfg = load_vector_config()
    if not vcfg.query_enabled or not vcfg.is_db_configured:
        return {"ok": True, "enabled": False, "hits": [], "pinned": [], "reason": "pgvector_not_configured"}
    try:
        hits = hybrid_search(query, cfg=vcfg, sources=DEFAULT_SOURCES, limit=limit, timeout=1.5)
    except Exception as exc:  # noqa: BLE001
        logger.debug("pgvector recall skipped: %s", exc)
        return {"ok": False, "enabled": True, "hits": [], "pinned": [], "error": str(exc)[:160]}
    pinned = [h for h in hits if "[pinned]" in str(h.get("content") or "").lower() or "[pinned]" in str(h.get("title") or "").lower()]
    return {"ok": True, "enabled": True, "query": query, "hits": hits, "pinned": pinned}


def is_semantically_duplicate(repo_name: str, title: str, seen_titles: list[str], *, threshold: float = 0.86, check_pg: bool = True) -> bool:
    clean_title = (title or "").strip()
    if not clean_title:
        return True
    if any(_jaccard_similarity(clean_title, prior) >= threshold for prior in seen_titles):
        return True
    if not check_pg:
        return False
    vcfg = load_vector_config()
    if not vcfg.query_enabled or not vcfg.is_db_configured:
        return False
    try:
        hits = hybrid_search(f"{repo_name} {clean_title}", cfg=vcfg, sources=("agy_lesson",), limit=3, timeout=1.0)
        return any(float(h.get("score") or 0.0) >= threshold and _jaccard_similarity(clean_title, str(h.get("title") or "")) >= 0.65 for h in hits)
    except Exception as exc:  # noqa: BLE001
        logger.debug("pgvector dedup check failed open: %s", exc)
    return False


def record_wave_learning(repo_root: Path, wave_summary: dict[str, Any], *, pinned: bool = False, ttl_days: int = 30) -> dict[str, Any]:
    """Persist distilled autopilot wave lessons into pgvector and refresh project fingerprint."""
    repo_name = repo_root.resolve().name
    title = redact_secrets(str(wave_summary.get("title") or "Autopilot wave lesson")).strip()[:180]
    outcome = str(wave_summary.get("outcome") or "completed").strip()
    lesson = redact_secrets(str(wave_summary.get("lesson") or wave_summary.get("summary") or "")).strip()
    domain = str(wave_summary.get("domain") or "general").strip()
    issue_key = str(wave_summary.get("issue_key") or "").strip()
    tag = "[pinned]" if pinned else f"[expires_at:{(datetime.now(UTC) + timedelta(days=ttl_days)).strftime('%Y-%m-%d')}]"
    lines = [f"{tag} repo={repo_name} domain={domain} outcome={outcome}" + (f" key={issue_key}" if issue_key else ""), f"Title: {title}"]
    if lesson:
        lines.append(f"Lesson: {lesson}")
    files = wave_summary.get("files") or []
    if files:
        lines.append("Files: " + ", ".join(str(f) for f in files[:10]))

    pg_written, pg_error = 0, ""
    vcfg = load_vector_config()
    if vcfg.is_db_configured and vcfg.learn_lessons:
        chunk = {
            "chunk_id": make_chunk_id("ap_lsn", f"{repo_name}:{issue_key or title}:{outcome}"),
            "source_type": "agy_lesson",
            "source_id": str(wave_summary.get("session_id") or "autopilot"),
            "title": f"[{repo_name}] {title}"[:220],
            "content": "\n".join(lines)[:3000],
            "metadata": {"repo": repo_name, "domain": domain, "outcome": outcome, "issue_key": issue_key, "pinned": pinned, "source": "autopilot"},
        }
        try:
            pg_written = upsert_chunks([chunk], cfg=vcfg)
        except Exception as exc:  # noqa: BLE001
            pg_error = str(exc)[:180]
            logger.debug("pgvector lesson upsert skipped: %s", exc)

    fresh_ok = False
    try:
        mark_project_fresh(repo_root)
        fresh_ok = True
    except (OSError, ValueError) as exc:
        logger.debug("Project fingerprint refresh skipped: %s", exc)
    tuning_ok = False
    try:
        from stats_engine import apply_tuning_suggestion, compute_stats

        st = compute_stats(time_range="7d", include_external=False)
        suggestions = ((st.get("efficiency") or {}).get("tuning_suggestions") or [])
        applied = 0
        for sug in suggestions:
            if isinstance(sug, dict) and sug.get("safe_auto") and sug.get("id"):
                if apply_tuning_suggestion(str(sug["id"]), time_range="7d").get("ok"):
                    applied += 1
        tuning_ok = applied > 0
    except Exception as exc:  # noqa: BLE001
        logger.debug("Telemetry tuning skipped: %s", exc)
    return {"ok": True, "pg_written": pg_written, "pg_error": pg_error, "project_refreshed": fresh_ok, "tuning_applied": tuning_ok, "tag": tag}
