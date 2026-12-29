# SPDX-License-Identifier: MIT
"""Reusable aiohttp RouteTableDef factory for FaserF Universal Search PG18 vector API."""

from __future__ import annotations

import logging
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any

from .models import (
    ALLOWED_CONTEXTS,
    ALLOWED_EVENT_TYPES,
    EXPLICIT_EXTERNAL_MIN_LENGTH,
    EXTERNAL_MIN_LENGTH,
    MAX_RECENTS,
    MAX_RECORDS,
    clean_slug,
    cosine,
)
from .store import (
    PG_FALLBACK_EXC,
    ensure_schema,
    load_fallback,
    record_fallback,
    record_pg,
    vector_literal,
)

log = logging.getLogger("faserf.search.routes")


def create_search_vector_routes(
    *,
    get_pg: Callable[[], Any],
    fetch_embedding: Callable[[str], Awaitable[list[float] | None]],
    redact_text: Callable[[str], str],
    require_auth: Callable[[Any], str],
    get_fallback_path: Callable[[], Path],
) -> Any:
    """Create `aiohttp.web.RouteTableDef` serving `/api/v1/search/{signals,profile,semantic}`."""
    from aiohttp import web

    routes = web.RouteTableDef()

    @routes.post("/api/v1/search/signals")
    async def post_search_signal(request: web.Request) -> web.Response:
        user_id = require_auth(request)
        try:
            body = await request.json()
        except (ValueError, TypeError):
            return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
        if not isinstance(body, dict):
            return web.json_response({"ok": False, "error": "invalid_body"}, status=400)

        event_raw = str(body.get("event_type") or "select").strip().lower()
        event_type = event_raw if event_raw in ALLOWED_EVENT_TYPES else "select"
        item_id = str(body.get("item_id") or "").strip()[:180]
        scope_id = clean_slug(str(body.get("scope_id") or "apps"), "apps")
        title = redact_text(str(body.get("title") or item_id).strip()[:160])
        subtitle = redact_text(str(body.get("subtitle") or "").strip()[:220])
        query = redact_text(str(body.get("query") or "").strip()[:120])
        hour = max(0, min(23, int(body.get("hour_of_day") or 12)))
        day_type = str(body.get("day_type") or "").strip() or None
        ctx_raw = str(body.get("context_mode") or "home").strip().lower()
        ctx_mode = ctx_raw if ctx_raw in ALLOWED_CONTEXTS else "home"

        if not item_id or (event_type != "skip" and not title):
            return web.json_response({"ok": False, "error": "item_id_and_title_required"}, status=400)

        item_vec = None if event_type == "skip" else await fetch_embedding(f"{title} {subtitle} {scope_id}".strip())
        q_vec = None if event_type == "skip" or len(query) < 2 else await fetch_embedding(query)

        backend = "pgvector"
        try:
            ok = record_pg(
                get_pg(), user_id, item_id, scope_id, title, subtitle, query,
                hour, ctx_mode, item_vec, q_vec, event_type=event_type, day_type=day_type,
            )
            if not ok:
                backend = "json_fallback"
                record_fallback(
                    get_fallback_path(), user_id, item_id, scope_id, title, subtitle, query,
                    hour, ctx_mode, item_vec, q_vec, event_type=event_type, day_type=day_type,
                )
        except PG_FALLBACK_EXC as exc:
            log.debug("PG18 search signal fallback to JSON: %s", exc)
            backend = "json_fallback"
            record_fallback(
                get_fallback_path(), user_id, item_id, scope_id, title, subtitle, query,
                hour, ctx_mode, item_vec, q_vec, event_type=event_type, day_type=day_type,
            )

        return web.json_response(
            {"ok": True, "backend": backend, "item_id": item_id, "event_type": event_type, "context_mode": ctx_mode}
        )

    @routes.get("/api/v1/search/profile")
    async def get_search_profile(request: web.Request) -> web.Response:
        user_id = require_auth(request)
        try:
            pg = get_pg()
            if pg is not None:
                ensure_schema(pg)
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        SELECT item_id, scope_id, count, last_used_ms,
                               prefix_counts_json, time_buckets_json, context_buckets_json,
                               exact_queries_json, skip_counts_json, day_type_buckets_json
                        FROM search_user_habits WHERE user_id = %s
                        ORDER BY last_used_ms DESC LIMIT %s
                        """,
                        (user_id, MAX_RECORDS),
                    )
                    rows = cur.fetchall()
                    cur.execute("SELECT recents_json FROM search_user_recents WHERE user_id = %s", (user_id,))
                    rrow = cur.fetchone()
                records = [
                    {
                        "id": r[0], "s": r[1], "c": int(r[2] or 0), "t": int(r[3] or 0),
                        "q": dict(r[4] or {}), "b": dict(r[5] or {}), "ctx": dict(r[6] or {}),
                        "eq": dict(r[7] or {}), "sk": dict(r[8] or {}), "dw": dict(r[9] or {}),
                    }
                    for r in rows
                ]
                recents = list(rrow[0]) if (rrow and isinstance(rrow[0], list)) else []
                return web.json_response({"ok": True, "backend": "pgvector", "records": records, "recents": recents[:MAX_RECENTS]})
        except PG_FALLBACK_EXC as exc:
            log.debug("PG18 search profile fallback to JSON: %s", exc)

        store = load_fallback(get_fallback_path())
        user_entry = store["users"].get(user_id, {"records": {}, "recents": []})
        records = [{k: v for k, v in rec.items() if k != "q_vec"} for rec in user_entry.get("records", {}).values()]
        return web.json_response(
            {"ok": True, "backend": "json_fallback", "records": records[:MAX_RECORDS], "recents": list(user_entry.get("recents", []))[:MAX_RECENTS]}
        )

    @routes.get("/api/v1/search/semantic")
    async def get_semantic_search(request: web.Request) -> web.Response:
        user_id = require_auth(request)
        q = (request.query.get("q") or "").strip()
        explicit = (request.query.get("explicit") or "0") in ("1", "true", "yes")
        scope = (request.query.get("scope") or "all").strip().lower()
        limit = max(1, min(25, int(request.query.get("limit") or 8)))
        min_len = EXPLICIT_EXTERNAL_MIN_LENGTH if explicit else EXTERNAL_MIN_LENGTH
        if len(q) < min_len:
            return web.json_response({"ok": True, "items": [], "gated": True, "min_length": min_len})

        q_vec = await fetch_embedding(q)
        q_lit = vector_literal(q_vec)
        try:
            pg = get_pg()
            if pg is not None:
                ensure_schema(pg)
                items: list[dict[str, Any]] = []
                with pg.cursor() as cur:
                    if q_lit:
                        cur.execute(
                            """
                            SELECT i.item_id, i.scope_id, i.title, i.subtitle,
                                   GREATEST(0.0, 1.0 - (i.embedding <=> %s::vector)) AS sim,
                                   COALESCE(h.count, 0) AS habit_cnt
                            FROM search_item_vectors i
                            LEFT JOIN search_user_habits h ON h.item_id = i.item_id AND h.user_id = %s
                            WHERE i.embedding IS NOT NULL AND (%s = 'all' OR i.scope_id = %s)
                            ORDER BY i.embedding <=> %s::vector LIMIT %s
                            """,
                            (q_lit, user_id, scope, scope, q_lit, limit),
                        )
                        for r in cur.fetchall():
                            sim = float(r[4] or 0.0)
                            if sim >= 0.20:
                                items.append({"id": r[0], "scope_id": r[1], "title": r[2], "subtitle": r[3], "score": round(min(1.0, sim + min(0.15, int(r[5] or 0) * 0.02)), 4)})
                    else:
                        like = f"%{q}%"
                        cur.execute(
                            """
                            SELECT item_id, scope_id, title, subtitle FROM search_item_vectors
                            WHERE (%s = 'all' OR scope_id = %s) AND (title ILIKE %s OR subtitle ILIKE %s)
                            ORDER BY updated_at DESC LIMIT %s
                            """,
                            (scope, scope, like, like, limit),
                        )
                        for r in cur.fetchall():
                            items.append({"id": r[0], "scope_id": r[1], "title": r[2], "subtitle": r[3], "score": 0.65})
                return web.json_response({"ok": True, "backend": "pgvector", "items": items})
        except PG_FALLBACK_EXC as exc:
            log.debug("PG18 semantic search fallback to JSON: %s", exc)

        store = load_fallback(get_fallback_path())
        ql = q.lower()
        scored: list[dict[str, Any]] = []
        for meta in store.get("items", {}).values():
            if scope != "all" and meta.get("scope_id") != scope:
                continue
            title, subtitle = str(meta.get("title") or ""), str(meta.get("subtitle") or "")
            score = max(cosine(q_vec, meta.get("embedding")) if q_vec else 0.0, 0.62 if (ql in title.lower() or ql in subtitle.lower()) else 0.0)
            if score >= 0.25:
                scored.append({"id": meta["item_id"], "scope_id": meta.get("scope_id", "all"), "title": title, "subtitle": subtitle, "score": round(score, 4)})
        scored.sort(key=lambda x: x["score"], reverse=True)
        return web.json_response({"ok": True, "backend": "json_fallback", "items": scored[:limit]})

    return routes
