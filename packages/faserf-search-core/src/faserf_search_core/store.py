# SPDX-License-Identifier: MIT
"""PG18 pgvector + atomic JSON fallback store for FaserF Universal Search habits."""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path
from typing import Any

from .models import (
    MAX_RECENTS,
    MAX_RECORDS,
    VECTOR_DIM,
    bucket_from_hour,
    day_type_bucket,
    ema_update_vector,
    normalize_exact_query,
    normalize_prefix,
)

log = logging.getLogger("faserf.search.store")
PG_FALLBACK_EXC = (OSError, RuntimeError, ValueError, TypeError, KeyError)
_SCHEMA_READY_IDS: set[int] = set()


def load_fallback(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {"users": {}, "items": {}}
    try:
        loaded = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict):
            loaded.setdefault("users", {})
            loaded.setdefault("items", {})
            return loaded
    except (OSError, ValueError) as exc:
        log.debug("Search fallback read failed: %s", exc)
    return {"users": {}, "items": {}}


def save_fallback(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    tmp.replace(path)


def parse_pg_vector(raw: Any) -> list[float] | None:
    if isinstance(raw, list):
        return [float(x) for x in raw] if len(raw) == VECTOR_DIM else None
    text = str(raw or "").strip()
    if not (text.startswith("[") and text.endswith("]")):
        return None
    try:
        vals = [float(p) for p in text[1:-1].split(",") if p.strip()]
        return vals if len(vals) == VECTOR_DIM else None
    except ValueError:
        return None


def vector_literal(vec: list[float] | None) -> str | None:
    if not vec or len(vec) != VECTOR_DIM:
        return None
    return "[" + ",".join(f"{x:.6f}" for x in vec) + "]"


def ensure_schema(pg: Any) -> None:
    pg_id = id(pg)
    if pg_id in _SCHEMA_READY_IDS:
        return
    with pg.cursor() as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_item_vectors (
                item_id TEXT PRIMARY KEY,
                scope_id TEXT NOT NULL,
                title TEXT NOT NULL,
                subtitle TEXT NOT NULL DEFAULT '',
                metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                embedding vector(384),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS idx_search_item_vectors_hnsw
            ON search_item_vectors USING hnsw (embedding vector_cosine_ops)
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_user_habits (
                user_id TEXT NOT NULL,
                item_id TEXT NOT NULL,
                scope_id TEXT NOT NULL,
                count INT NOT NULL DEFAULT 1,
                last_used_ms BIGINT NOT NULL,
                prefix_counts_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                time_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                context_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                exact_queries_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                skip_counts_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                day_type_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                query_embedding vector(384),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                PRIMARY KEY (user_id, item_id)
            )
            """
        )
        # Idempotent migrations for pre-v12.7 tables
        cur.execute("ALTER TABLE search_user_habits ADD COLUMN IF NOT EXISTS exact_queries_json JSONB NOT NULL DEFAULT '{}'::jsonb")
        cur.execute("ALTER TABLE search_user_habits ADD COLUMN IF NOT EXISTS skip_counts_json JSONB NOT NULL DEFAULT '{}'::jsonb")
        cur.execute("ALTER TABLE search_user_habits ADD COLUMN IF NOT EXISTS day_type_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb")
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_user_recents (
                user_id TEXT PRIMARY KEY,
                recents_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
    pg.commit()
    _SCHEMA_READY_IDS.add(pg_id)


def _trim_records(records: dict[str, Any]) -> None:
    if len(records) <= MAX_RECORDS:
        return
    ordered = sorted(records.items(), key=lambda kv: int(kv[1].get("t") or 0))
    for k, _ in ordered[: len(records) - MAX_RECORDS]:
        records.pop(k, None)


def record_fallback(
    path: Path,
    user_id: str,
    item_id: str,
    scope_id: str,
    title: str,
    subtitle: str,
    query: str,
    hour: int,
    ctx_mode: str,
    item_vec: list[float] | None,
    q_vec: list[float] | None,
    *,
    event_type: str = "select",
    day_type: str | None = None,
) -> None:
    store = load_fallback(path)
    now_ms = int(time.time() * 1000)
    full_q = normalize_exact_query(query)
    user_entry = store["users"].setdefault(user_id, {"records": {}, "recents": []})
    rec = user_entry["records"].setdefault(
        item_id,
        {"id": item_id, "s": scope_id, "c": 0, "t": now_ms, "q": {}, "b": {}, "ctx": {}, "eq": {}, "sk": {}, "dw": {}},
    )
    for map_key in ("q", "b", "ctx", "eq", "sk", "dw"):
        rec.setdefault(map_key, {})

    if event_type == "skip":
        if len(full_q) >= 2:
            rec["sk"][full_q] = min(10, int(rec["sk"].get(full_q, 0)) + 1)
            rec["t"] = max(int(rec.get("t") or 0), now_ms)
        _trim_records(user_entry["records"])
        save_fallback(path, store)
        return

    store["items"][item_id] = {
        "item_id": item_id,
        "scope_id": scope_id,
        "title": title,
        "subtitle": subtitle,
        "embedding": item_vec,
        "updated_ms": now_ms,
    }
    rec["s"] = scope_id
    rec["c"] = int(rec.get("c", 0)) + 1
    rec["t"] = now_ms
    prefix = normalize_prefix(query)
    if len(prefix) >= 2:
        rec["q"][prefix] = int(rec["q"].get(prefix, 0)) + 1
    if len(full_q) >= 2:
        rec["eq"][full_q] = int(rec["eq"].get(full_q, 0)) + 1
        rec["sk"].pop(full_q, None)
    bucket = bucket_from_hour(hour)
    rec["b"][bucket] = int(rec["b"].get(bucket, 0)) + 1
    dw = day_type_bucket(day_type)
    rec["dw"][dw] = int(rec["dw"].get(dw, 0)) + 1
    rec["ctx"][ctx_mode] = int(rec["ctx"].get(ctx_mode, 0)) + 1
    if q_vec:
        rec["q_vec"] = ema_update_vector(rec.get("q_vec"), q_vec)
    cleaned_q = query.strip()
    if len(cleaned_q) >= 2:
        recents = [r for r in user_entry["recents"] if str(r).lower() != cleaned_q.lower()]
        recents.insert(0, cleaned_q)
        user_entry["recents"] = recents[:MAX_RECENTS]
    _trim_records(user_entry["records"])
    save_fallback(path, store)


def record_pg(
    pg: Any,
    user_id: str,
    item_id: str,
    scope_id: str,
    title: str,
    subtitle: str,
    query: str,
    hour: int,
    ctx_mode: str,
    item_vec: list[float] | None,
    q_vec: list[float] | None,
    *,
    event_type: str = "select",
    day_type: str | None = None,
) -> bool:
    if pg is None:
        return False
    ensure_schema(pg)
    now_ms = int(time.time() * 1000)
    prefix = normalize_prefix(query)
    full_q = normalize_exact_query(query)
    bucket = bucket_from_hour(hour)
    dw = day_type_bucket(day_type)
    with pg.cursor() as cur:
        cur.execute(
            """
            SELECT count, prefix_counts_json, time_buckets_json, context_buckets_json,
                   exact_queries_json, skip_counts_json, day_type_buckets_json, query_embedding::text
            FROM search_user_habits WHERE user_id = %s AND item_id = %s
            """,
            (user_id, item_id),
        )
        row = cur.fetchone()
        if row:
            cnt, p_j, b_j, c_j, eq_j, sk_j, dw_j, qe_txt = row
            prefixes, buckets, contexts = dict(p_j or {}), dict(b_j or {}), dict(c_j or {})
            exacts, skips, day_types = dict(eq_j or {}), dict(sk_j or {}), dict(dw_j or {})
            next_cnt = int(cnt or 0)
            prev_vec = parse_pg_vector(qe_txt)
        else:
            prefixes, buckets, contexts, exacts, skips, day_types = {}, {}, {}, {}, {}, {}
            next_cnt, prev_vec = 0, None

        if event_type == "skip":
            if len(full_q) >= 2:
                skips[full_q] = min(10, int(skips.get(full_q, 0)) + 1)
            next_vec = prev_vec
        else:
            cur.execute(
                """
                INSERT INTO search_item_vectors (item_id, scope_id, title, subtitle, embedding, updated_at)
                VALUES (%s, %s, %s, %s, %s::vector, NOW())
                ON CONFLICT (item_id) DO UPDATE SET
                    scope_id = EXCLUDED.scope_id, title = EXCLUDED.title, subtitle = EXCLUDED.subtitle,
                    embedding = COALESCE(EXCLUDED.embedding, search_item_vectors.embedding), updated_at = NOW()
                """,
                (item_id, scope_id, title, subtitle, vector_literal(item_vec)),
            )
            next_cnt += 1
            if len(prefix) >= 2:
                prefixes[prefix] = int(prefixes.get(prefix, 0)) + 1
            if len(full_q) >= 2:
                exacts[full_q] = int(exacts.get(full_q, 0)) + 1
                skips.pop(full_q, None)
            buckets[bucket] = int(buckets.get(bucket, 0)) + 1
            day_types[dw] = int(day_types.get(dw, 0)) + 1
            contexts[ctx_mode] = int(contexts.get(ctx_mode, 0)) + 1
            next_vec = ema_update_vector(prev_vec, q_vec) if q_vec else prev_vec

        cur.execute(
            """
            INSERT INTO search_user_habits
                (user_id, item_id, scope_id, count, last_used_ms, prefix_counts_json,
                 time_buckets_json, context_buckets_json, exact_queries_json,
                 skip_counts_json, day_type_buckets_json, query_embedding, updated_at)
            VALUES (%s, %s, %s, %s, %s, %s::jsonb, %s::jsonb, %s::jsonb, %s::jsonb, %s::jsonb, %s::jsonb, %s::vector, NOW())
            ON CONFLICT (user_id, item_id) DO UPDATE SET
                scope_id = EXCLUDED.scope_id, count = EXCLUDED.count, last_used_ms = EXCLUDED.last_used_ms,
                prefix_counts_json = EXCLUDED.prefix_counts_json, time_buckets_json = EXCLUDED.time_buckets_json,
                context_buckets_json = EXCLUDED.context_buckets_json,
                exact_queries_json = EXCLUDED.exact_queries_json,
                skip_counts_json = EXCLUDED.skip_counts_json,
                day_type_buckets_json = EXCLUDED.day_type_buckets_json,
                query_embedding = COALESCE(EXCLUDED.query_embedding, search_user_habits.query_embedding),
                updated_at = NOW()
            """,
            (
                user_id, item_id, scope_id, next_cnt, now_ms,
                json.dumps(prefixes), json.dumps(buckets), json.dumps(contexts),
                json.dumps(exacts), json.dumps(skips), json.dumps(day_types),
                vector_literal(next_vec),
            ),
        )
        cleaned_q = query.strip()
        if event_type != "skip" and len(cleaned_q) >= 2:
            cur.execute("SELECT recents_json FROM search_user_recents WHERE user_id = %s", (user_id,))
            rrow = cur.fetchone()
            recents = list(rrow[0]) if (rrow and isinstance(rrow[0], list)) else []
            recents = [r for r in recents if str(r).lower() != cleaned_q.lower()]
            recents.insert(0, cleaned_q)
            cur.execute(
                """
                INSERT INTO search_user_recents (user_id, recents_json, updated_at)
                VALUES (%s, %s::jsonb, NOW())
                ON CONFLICT (user_id) DO UPDATE SET recents_json = EXCLUDED.recents_json, updated_at = NOW()
                """,
                (user_id, json.dumps(recents[:MAX_RECENTS])),
            )
    pg.commit()
    return True


def clear_user_recents(pg: Any | None, fallback_path: Path, user_id: str) -> None:
    if pg is not None:
        try:
            ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute("DELETE FROM search_user_recents WHERE user_id = %s", (user_id,))
            pg.commit()
        except PG_FALLBACK_EXC as exc:
            log.debug("Failed clearing PG search recents: %s", exc)
    store = load_fallback(fallback_path)
    if user_id in store.get("users", {}):
        store["users"][user_id]["recents"] = []
        save_fallback(fallback_path, store)
