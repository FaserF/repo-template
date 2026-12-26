"""Lightweight PostgreSQL pgvector + OpenAI-compatible Embedding client."""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any

log = logging.getLogger("faserf.agy_memory")

VECTOR_SOURCE_ID = "agy_headless_chats"
DEFAULT_SOURCES: tuple[str, ...] = (
    "agy_lesson",
    "agy_artifact",
    "agy_chat",
    "infra_doc",
    "openwiki",
    "episodic_chat",
    "ha_integration_repo",
    "ha_live_state",
)

_PREFIX_SECRET_RE = re.compile(
    r"\b(sk-(?:ant-|proj-)?|hskey-|mcphub[_-]|gh[pousr]_|github_pat_|inf_sec_|AIza|ya29\.)"
    r"([A-Za-z0-9_\-.]{8,})\b"
)
_KV_SECRET_RE = re.compile(
    r"(?i)\b(password|passwd|secret|api[_-]?key|access[_-]?token|auth[_-]?token|"
    r"client[_-]?secret|bot[_-]?token|jwt[_-]?secret|pgpassword)"
    r"(\s*[:=]\s*['\"]?)([^\s'\"`,;}{]{6,})(['\"]?)"
)
_GENERIC_SECRET_RE = re.compile(
    r"(?i)-----BEGIN[ A-Z0-9_-]+PRIVATE KEY-----[\s\S]*?-----END[ A-Z0-9_-]+PRIVATE KEY-----|"
    r"\bbot\d{6,12}:[A-Za-z0-9_-]{20,}\b|"
    r"(?<=Bearer\s)[A-Za-z0-9_.\-/+=]{16,}"
)
_EMAIL_JWT_RE = re.compile(
    r"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b"
)


def redact_secrets(text: str) -> str:
    """Redact API keys, tokens, JWTs, and private keys before storage or display."""
    if not text:
        return ""
    cleaned = _PREFIX_SECRET_RE.sub(
        lambda m: f"{m.group(1).rstrip('_-')}-***", str(text)
    )
    cleaned = _KV_SECRET_RE.sub(r"\1\2[REDACTED_SECRET]\4", cleaned)
    cleaned = _EMAIL_JWT_RE.sub("[REDACTED_JWT]", cleaned)
    return _GENERIC_SECRET_RE.sub("[REDACTED_SECRET]", cleaned)


def env_bool(name: str, default: bool = False) -> bool:
    """Parse a boolean environment variable cleanly."""
    raw = os.environ.get(name, "").strip().lower()
    if not raw:
        return default
    return raw in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class VectorConfig:
    """Runtime connection settings loaded solely from environment variables."""

    query_enabled: bool
    sync_enabled: bool
    learn_lessons: bool
    pg_dsn: str
    pg_host: str
    pg_port: int
    pg_user: str
    pg_password: str
    pg_database: str
    embed_url: str
    node_name: str
    omniroute_url: str
    omniroute_api_key: str

    @property
    def is_db_configured(self) -> bool:
        return bool(self.pg_dsn or (self.pg_host and self.pg_user and self.pg_database))

    def build_dsn(self) -> str:
        if self.pg_dsn:
            return self.pg_dsn
        from urllib.parse import quote_plus

        pw = f":{quote_plus(self.pg_password)}" if self.pg_password else ""
        return f"postgresql://{quote_plus(self.pg_user)}{pw}@{self.pg_host}:{self.pg_port}/{self.pg_database}"


def load_config() -> VectorConfig:
    """Load vector memory config from environment variables."""
    pg_dsn = os.environ.get("AGY_VECTOR_PG_DSN", "").strip()
    pg_host = (
        os.environ.get("AGY_VECTOR_PG_HOST") or os.environ.get("PGHOST") or ""
    ).strip()
    pg_port_raw = (
        os.environ.get("AGY_VECTOR_PG_PORT") or os.environ.get("PGPORT") or "5432"
    )
    pg_user = (
        os.environ.get("AGY_VECTOR_PG_USER") or os.environ.get("PGUSER") or "mcphub"
    ).strip()
    pg_password = (
        os.environ.get("AGY_VECTOR_PG_PASSWORD")
        or os.environ.get("PGPASSWORD")
        or os.environ.get("MCPHUB_POSTGRES_PASSWORD")
        or ""
    ).strip()
    pg_database = (
        os.environ.get("AGY_VECTOR_PG_DATABASE")
        or os.environ.get("PGDATABASE")
        or "hermes_memory"
    ).strip()
    embed_url = os.environ.get("AGY_VECTOR_EMBED_URL", "").strip()
    omniroute_url = os.environ.get("OMNIROUTE_URL", "").strip().rstrip("/")
    omniroute_api_key = os.environ.get("OMNIROUTE_API_KEY", "").strip()
    if embed_url and not embed_url.rstrip("/").endswith("/embeddings"):
        embed_url = embed_url.rstrip("/") + "/v1/embeddings"
    elif not embed_url and omniroute_url:
        embed_url = (
            f"{omniroute_url}/embeddings"
            if omniroute_url.endswith("/v1")
            else f"{omniroute_url}/v1/embeddings"
        )
    return VectorConfig(
        query_enabled=env_bool("AGY_VECTOR_QUERY_ENABLED", default=True),
        sync_enabled=env_bool("AGY_VECTOR_SYNC_ENABLED", default=False),
        learn_lessons=env_bool("AGY_VECTOR_LEARN_LESSONS", default=True),
        pg_dsn=pg_dsn,
        pg_host=pg_host,
        pg_port=int(pg_port_raw) if pg_port_raw.isdigit() else 5432,
        pg_user=pg_user,
        pg_password=pg_password,
        pg_database=pg_database,
        embed_url=embed_url,
        node_name=(
            os.environ.get("AGY_NODE") or os.environ.get("HOSTNAME") or "unknown"
        ).strip(),
        omniroute_url=omniroute_url,
        omniroute_api_key=omniroute_api_key,
    )


def make_chunk_id(prefix: str, key: str) -> str:
    """Build a deterministic short primary key for rag_chunks."""
    digest = hashlib.sha256(key.encode("utf-8", errors="ignore")).hexdigest()[:20]
    return f"{prefix}_{digest}"


def _connect_pg(cfg: VectorConfig, connect_timeout: int = 2) -> Any:
    """Open a short-lived PostgreSQL connection using psycopg v3 (or psycopg2 fallback)."""
    dsn = cfg.build_dsn()
    try:
        import psycopg

        return psycopg.connect(dsn, connect_timeout=connect_timeout)
    except ImportError:
        import psycopg2

        return psycopg2.connect(dsn, connect_timeout=connect_timeout)


def fetch_embedding(
    text: str, cfg: VectorConfig, *, is_query: bool = True, timeout: float = 0.85
) -> list[float] | None:
    """Fetch a 384-d normalized embedding from the configured OpenAI-compatible endpoint."""
    cleaned = redact_secrets(text).strip()[:1500]
    if not cleaned or not cfg.embed_url:
        return None
    low = cleaned.lower()
    if not (low.startswith("query: ") or low.startswith("passage: ")):
        cleaned = f"{'query' if is_query else 'passage'}: {cleaned}"
    payload = json.dumps({"input": [cleaned], "model": "local-onnx-int8"}).encode(
        "utf-8"
    )
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if cfg.omniroute_api_key:
        headers["Authorization"] = f"Bearer {cfg.omniroute_api_key}"
    req = urllib.request.Request(
        cfg.embed_url,
        data=payload,
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read(200_000).decode("utf-8", errors="replace"))
        vec = ((data.get("data") or [{}])[0]).get("embedding")
        if isinstance(vec, list) and len(vec) == 384:
            return [float(x) for x in vec]
    except (urllib.error.URLError, TimeoutError, ValueError, KeyError) as exc:
        log.debug("Embedding fetch skipped: %s", exc)
    return None


def hybrid_search(
    query: str,
    cfg: VectorConfig | None = None,
    *,
    sources: tuple[str, ...] | None = None,
    limit: int = 5,
    timeout: float = 0.85,
) -> list[dict[str, Any]]:
    """Run hybrid cosine + PostgreSQL FTS reciprocal-rank search against rag_chunks."""
    conf = cfg or load_config()
    if not conf.query_enabled or not conf.is_db_configured:
        return []
    clean_q = (query or "").strip()
    if not clean_q:
        return []
    lim = max(1, min(int(limit), 20))
    src_filter = list(sources) if sources else list(DEFAULT_SOURCES)
    vec = fetch_embedding(clean_q, conf, is_query=True, timeout=timeout)
    try:
        with _connect_pg(conf, connect_timeout=2) as conn:
            with conn.cursor() as cur:
                if vec is not None:
                    vec_str = "[" + ",".join(f"{x:.6f}" for x in vec) + "]"
                    cur.execute(
                        """
                        SELECT chunk_id, source_type, title, content, metadata_json,
                               (0.65 * (1.0 - (embedding <=> %s::vector)))
                               + (0.35 * LEAST(1.0, ts_rank_cd(tsv_simple, plainto_tsquery('simple', %s)))) AS score
                        FROM rag_chunks
                        WHERE embedding IS NOT NULL
                          AND source_type = ANY(%s)
                          AND (valid_until IS NULL OR valid_until > NOW())
                        ORDER BY score DESC
                        LIMIT %s
                        """,
                        (vec_str, clean_q[:240], src_filter, lim),
                    )
                else:
                    cur.execute(
                        """
                        SELECT chunk_id, source_type, title, content, metadata_json,
                               LEAST(1.0, ts_rank_cd(tsv_simple, plainto_tsquery('simple', %s))) AS score
                        FROM rag_chunks
                        WHERE source_type = ANY(%s)
                          AND (valid_until IS NULL OR valid_until > NOW())
                          AND tsv_simple @@ plainto_tsquery('simple', %s)
                        ORDER BY score DESC
                        LIMIT %s
                        """,
                        (clean_q[:240], src_filter, clean_q[:240], lim),
                    )
                rows = cur.fetchall()
    except Exception as exc:  # noqa: BLE001
        log.debug("Hybrid PG search failed open: %s", exc)
        return []

    results: list[dict[str, Any]] = []
    for chunk_id, src_type, title, content, meta, score in rows:
        meta_dict = meta if isinstance(meta, dict) else {}
        if isinstance(meta, str):
            try:
                parsed = json.loads(meta)
                meta_dict = parsed if isinstance(parsed, dict) else {}
            except ValueError:
                meta_dict = {}
        results.append(
            {
                "chunk_id": str(chunk_id),
                "source_type": str(src_type),
                "title": redact_secrets(str(title or "")),
                "content": redact_secrets(str(content or "")),
                "metadata": meta_dict,
                "score": round(float(score or 0.0), 4),
            }
        )
    return results


def upsert_chunks(chunks: list[dict[str, Any]], cfg: VectorConfig | None = None) -> int:
    """Redact, embed, and upsert distilled chunks into rag_chunks and update vector_sources."""
    conf = cfg or load_config()
    if not chunks or not conf.is_db_configured:
        return 0
    written = 0
    with _connect_pg(conf, connect_timeout=4) as conn:
        with conn.cursor() as cur:
            for item in chunks:
                title = redact_secrets(str(item.get("title") or ""))[:240]
                content = redact_secrets(str(item.get("content") or ""))[:6000]
                if not content.strip():
                    continue
                src_type = str(item.get("source_type") or "agy_chat")
                src_id = str(item.get("source_id") or "")
                chunk_id = str(
                    item.get("chunk_id")
                    or make_chunk_id(src_type[:8], f"{src_id}:{title}")
                )
                meta = (
                    item.get("metadata")
                    if isinstance(item.get("metadata"), dict)
                    else {}
                )
                meta.setdefault("node", conf.node_name)
                vec = fetch_embedding(
                    f"{title}\n{content}", conf, is_query=False, timeout=3.0
                )
                vec_str = (
                    "[" + ",".join(f"{x:.6f}" for x in vec) + "]"
                    if vec is not None
                    else None
                )
                cur.execute(
                    """
                    INSERT INTO rag_chunks
                        (chunk_id, source_type, source_id, title, content, metadata_json, embedding, updated_at)
                    VALUES (%s, %s, %s, %s, %s, %s::jsonb, %s::vector, NOW())
                    ON CONFLICT (chunk_id) DO UPDATE SET
                        source_type = EXCLUDED.source_type,
                        title = EXCLUDED.title,
                        content = EXCLUDED.content,
                        metadata_json = EXCLUDED.metadata_json,
                        embedding = COALESCE(EXCLUDED.embedding, rag_chunks.embedding),
                        updated_at = NOW()
                    """,
                    (
                        chunk_id,
                        src_type,
                        src_id,
                        title,
                        content,
                        json.dumps(meta, ensure_ascii=False),
                        vec_str,
                    ),
                )
                written += 1
            cur.execute(
                """
                INSERT INTO vector_sources (id, source_name, last_synced_at, items_indexed, status)
                VALUES (%s, %s, NOW()::text, %s, 'active')
                ON CONFLICT (id) DO UPDATE SET
                    last_synced_at = NOW()::text,
                    items_indexed = (
                        SELECT COUNT(*) FROM rag_chunks WHERE source_type IN ('agy_chat', 'agy_artifact', 'agy_lesson')
                    ),
                    status = 'active'
                """,
                (
                    VECTOR_SOURCE_ID,
                    "Antigravity Headless Distilled Chats & Lessons",
                    written,
                ),
            )
        conn.commit()
    return written


def get_vector_stats(cfg: VectorConfig | None = None) -> dict[str, Any]:
    """Return compact telemetry suitable for /status and Home Assistant sensors."""
    conf = cfg or load_config()
    base: dict[str, Any] = {
        "sync_enabled": conf.sync_enabled,
        "query_enabled": conf.query_enabled,
        "learn_lessons": conf.learn_lessons,
        "db_configured": conf.is_db_configured,
        "db_reachable": False,
        "indexed_chats": 0,
        "indexed_artifacts": 0,
        "learned_lessons": 0,
        "total_agy_items": 0,
        "last_sync_at": None,
    }
    if not conf.is_db_configured:
        return base
    try:
        with _connect_pg(conf, connect_timeout=2) as conn:
            with conn.cursor() as cur:
                cur.execute(
                    """
                    SELECT source_type, COUNT(*), MAX(updated_at)
                    FROM rag_chunks
                    WHERE source_type IN ('agy_chat', 'agy_artifact', 'agy_lesson')
                    GROUP BY source_type
                    """
                )
                last_dt = None
                for stype, cnt, mx in cur.fetchall():
                    n = int(cnt or 0)
                    if stype == "agy_chat":
                        base["indexed_chats"] = n
                    elif stype == "agy_artifact":
                        base["indexed_artifacts"] = n
                    elif stype == "agy_lesson":
                        base["learned_lessons"] = n
                    if mx and (last_dt is None or mx > last_dt):
                        last_dt = mx
                base["db_reachable"] = True
                base["total_agy_items"] = (
                    base["indexed_chats"]
                    + base["indexed_artifacts"]
                    + base["learned_lessons"]
                )
                base["last_sync_at"] = last_dt.isoformat() if last_dt else None
    except Exception as exc:  # noqa: BLE001
        log.debug("Vector stats query skipped: %s", exc)
    return base
