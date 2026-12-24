"""Hybrid pgvector (384d HNSW / halfvec) + tsv_simple GIN + pg_trgm RRF store helpers."""

from __future__ import annotations

import json
import logging
import re
from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from typing import Any

from .embedder import TieredOnnxEmbedder, tokenize_lexical

logger = logging.getLogger(__name__)

_IDENT_RE = re.compile(r"^[a-zA-Z_][a-zA-Z0-9_.]*$")
_ITERATIVE_SCAN_MODES = frozenset({"relaxed_order", "strict_order", "off"})


@dataclass(frozen=True, slots=True)
class HybridSearchHit:
    """Unified hybrid retrieval result combining vector and lexical scores."""

    doc_id: str
    content: str
    score: float
    vector_score: float = 0.0
    lexical_score: float = 0.0
    metadata: dict[str, Any] = field(default_factory=dict)


def _validate_identifier(name: str) -> str:
    if not _IDENT_RE.match(name):
        raise ValueError(f"Unsafe SQL identifier: {name!r}")
    return name


def format_pgvector_literal(vector: Sequence[float]) -> str:
    """Serialize a float vector to pgvector literal syntax ``[0.1,0.2,...]``."""
    return "[" + ",".join(f"{float(v):.6f}" for v in vector) + "]"


def reciprocal_rank_fusion(
    vector_ranks: Sequence[str], lexical_ranks: Sequence[str], k: int = 60
) -> list[tuple[str, float]]:
    """Combine ranked doc ID lists using Reciprocal Rank Fusion (RRF)."""
    if k <= 0:
        raise ValueError("k must be positive")
    scores: dict[str, float] = {}
    for rank, doc_id in enumerate(vector_ranks, start=1):
        scores[doc_id] = scores.get(doc_id, 0.0) + (1.0 / (k + rank))
    for rank, doc_id in enumerate(lexical_ranks, start=1):
        scores[doc_id] = scores.get(doc_id, 0.0) + (1.0 / (k + rank))
    return sorted(scores.items(), key=lambda item: (-item[1], item[0]))


def _is_missing_trgm_error(exc: Exception) -> bool:
    if "undefinedfunction" in type(exc).__name__.lower():
        return True
    msg = str(exc).lower()
    return any(
        m in msg
        for m in (
            "similarity(",
            "pg_trgm",
            "gin_trgm_ops",
            "operator does not exist: text % text",
        )
    )


class HybridPgVectorStore:
    """SQL builder and async runner for PostgreSQL pgvector/halfvec(384) + tsv_simple + pg_trgm."""

    def __init__(
        self,
        table_name: str = "ai_memory_chunks",
        *,
        dims: int = 384,
        rrf_k: int = 60,
        ts_config: str = "simple",
        fts_column: str | None = "tsv_simple",
        use_halfvec: bool = False,
        iterative_scan: str | None = "relaxed_order",
    ) -> None:
        self.table_name = _validate_identifier(table_name)
        self.dims = int(dims)
        self.rrf_k = int(rrf_k)
        self.ts_config = _validate_identifier(ts_config)
        self.fts_column = _validate_identifier(fts_column) if fts_column else None
        self.use_halfvec = bool(use_halfvec)
        if iterative_scan is not None and iterative_scan not in _ITERATIVE_SCAN_MODES:
            raise ValueError(f"Unsupported iterative_scan mode: {iterative_scan!r}")
        self.iterative_scan = iterative_scan
        self._trgm_available: bool = True

    def _fts_expr(self, *, use_expression_fallback: bool = False) -> str:
        if self.fts_column and not use_expression_fallback:
            return self.fts_column
        return f"to_tsvector('{self.ts_config}', coalesce(content, ''))"

    def build_schema_sql(self, *, include_trgm: bool = True) -> str:
        """Build idempotent DDL for pgvector/halfvec HNSW + GIN tsv_simple + GIN pg_trgm."""
        tbl, pfx = self.table_name, self.table_name.replace(".", "_")
        trgm_ext = "CREATE EXTENSION IF NOT EXISTS pg_trgm;\n" if include_trgm else ""
        trgm_idx = (
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_content_trgm ON {tbl} USING gin (content gin_trgm_ops);\n"
            if include_trgm
            else ""
        )
        tsv_def = f"tsvector GENERATED ALWAYS AS (to_tsvector('{self.ts_config}', coalesce(content, ''))) STORED"
        return (
            f"CREATE EXTENSION IF NOT EXISTS vector;\n{trgm_ext}"
            f"CREATE TABLE IF NOT EXISTS {tbl} (\n"
            "    doc_id TEXT PRIMARY KEY,\n"
            "    scope_key TEXT NOT NULL DEFAULT 'default',\n"
            "    content TEXT NOT NULL,\n"
            f"    embedding vector({self.dims}) NOT NULL,\n"
            f"    content_tsv {tsv_def},\n"
            f"    tsv_simple {tsv_def},\n"
            "    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,\n"
            "    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()\n"
            ");\n"
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_embedding_hnsw ON {tbl} USING hnsw (embedding vector_cosine_ops);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_embedding_halfvec_hnsw ON {tbl} USING hnsw ((embedding::halfvec({self.dims})) halfvec_cosine_ops);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_content_tsv ON {tbl} USING gin (content_tsv);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_tsv_simple ON {tbl} USING gin (tsv_simple);\n"
            f"{trgm_idx}"
            f"CREATE INDEX IF NOT EXISTS idx_{pfx}_scope ON {tbl} (scope_key);\n"
        )

    def build_upsert_sql(self) -> str:
        """Return parameterized upsert SQL for asyncpg-style positional parameters."""
        return (
            f"INSERT INTO {self.table_name} (doc_id, scope_key, content, embedding, metadata, updated_at) "
            "VALUES ($1, $2, $3, $4::vector, $5::jsonb, NOW()) "
            "ON CONFLICT (doc_id) DO UPDATE SET scope_key = EXCLUDED.scope_key, "
            "content = EXCLUDED.content, embedding = EXCLUDED.embedding, "
            "metadata = EXCLUDED.metadata, updated_at = NOW();"
        )

    def build_hybrid_search_sql(
        self,
        *,
        include_trgm: bool = True,
        use_halfvec: bool | None = None,
        use_fts_expression: bool = False,
    ) -> str:
        """Return RRF SQL joining HNSW/halfvec cosine distance, tsv_simple, and optional pg_trgm."""
        half = self.use_halfvec if use_halfvec is None else bool(use_halfvec)
        dist = (
            f"((embedding::halfvec({self.dims})) <=> $1::halfvec({self.dims}))"
            if half
            else "(embedding <=> $1::vector)"
        )
        fts = self._fts_expr(use_expression_fallback=use_fts_expression)
        tsq = f"plainto_tsquery('{self.ts_config}', $2)"
        lex_sc = (
            f"(ts_rank_cd({fts}, {tsq}) + similarity(content, $2) * 0.5)"
            if include_trgm
            else f"ts_rank_cd({fts}, {tsq})"
        )
        lex_wh = (
            f"({fts} @@ {tsq} OR content % $2)" if include_trgm else f"({fts} @@ {tsq})"
        )
        return (
            "WITH vec AS (\n"
            f"    SELECT doc_id, content, metadata, 1.0 - {dist} AS vector_score,\n"
            f"           ROW_NUMBER() OVER (ORDER BY {dist}) AS v_rank\n"
            f"    FROM {self.table_name} WHERE ($3::text IS NULL OR scope_key = $3::text)\n"
            f"    ORDER BY {dist} LIMIT $4\n"
            "), lex AS (\n"
            f"    SELECT doc_id, content, metadata, {lex_sc} AS lexical_score,\n"
            f"           ROW_NUMBER() OVER (ORDER BY {lex_sc} DESC) AS l_rank\n"
            f"    FROM {self.table_name} WHERE ($3::text IS NULL OR scope_key = $3::text) AND {lex_wh}\n"
            "    LIMIT $4\n"
            ")\n"
            "SELECT COALESCE(vec.doc_id, lex.doc_id) AS doc_id,\n"
            "       COALESCE(vec.content, lex.content) AS content,\n"
            "       COALESCE(vec.metadata, lex.metadata) AS metadata,\n"
            "       COALESCE(vec.vector_score, 0.0) AS vector_score,\n"
            "       COALESCE(lex.lexical_score, 0.0) AS lexical_score,\n"
            f"       (COALESCE(1.0 / ({self.rrf_k} + vec.v_rank), 0.0) + COALESCE(1.0 / ({self.rrf_k} + lex.l_rank), 0.0)) AS score\n"
            "FROM vec FULL OUTER JOIN lex ON vec.doc_id = lex.doc_id\n"
            "ORDER BY score DESC LIMIT $5;"
        )

    async def _apply_iterative_scan(self, conn: Any) -> bool:
        if not self.iterative_scan:
            return False
        try:
            await conn.execute("SAVEPOINT faserf_hnsw_scan;")
            await conn.execute(
                f"SET LOCAL hnsw.iterative_scan = '{self.iterative_scan}';"
            )
            await conn.execute("RELEASE SAVEPOINT faserf_hnsw_scan;")
            return True
        except Exception as exc:
            logger.debug("hnsw.iterative_scan fallback activated: %s", exc)
            try:
                await conn.execute("ROLLBACK TO SAVEPOINT faserf_hnsw_scan;")
            except Exception as rb_exc:
                logger.debug(
                    "Savepoint rollback skipped outside transaction: %s", rb_exc
                )
            return False

    async def ensure_schema(self, conn: Any) -> None:
        """Execute idempotent schema DDL, degrading cleanly if pg_trgm is unavailable."""
        try:
            await conn.execute(self.build_schema_sql(include_trgm=self._trgm_available))
        except Exception as exc:
            if self._trgm_available and _is_missing_trgm_error(exc):
                logger.warning(
                    "pg_trgm unavailable (%s); retrying schema without trigram index",
                    exc,
                )
                self._trgm_available = False
                await conn.execute(self.build_schema_sql(include_trgm=False))
            else:
                raise

    async def upsert(
        self,
        conn: Any,
        *,
        doc_id: str,
        content: str,
        embedding: Sequence[float],
        scope_key: str = "default",
        metadata: Mapping[str, Any] | None = None,
    ) -> None:
        """Insert or update a document chunk and its 384d vector."""
        await conn.execute(
            self.build_upsert_sql(),
            doc_id,
            scope_key,
            content,
            format_pgvector_literal(embedding),
            json.dumps(dict(metadata or {}), ensure_ascii=False),
        )

    async def search(
        self,
        conn: Any,
        *,
        query_text: str,
        query_embedding: Sequence[float],
        scope_key: str | None = None,
        limit: int = 10,
        candidate_limit: int = 40,
        use_halfvec: bool | None = None,
    ) -> list[HybridSearchHit]:
        """Run hybrid RRF search with iterative HNSW scan and graceful pg_trgm fallback."""
        await self._apply_iterative_scan(conn)
        params = (
            format_pgvector_literal(query_embedding),
            query_text,
            scope_key,
            max(limit, candidate_limit),
            limit,
        )
        use_expr = False
        try:
            rows = await conn.fetch(
                self.build_hybrid_search_sql(
                    include_trgm=self._trgm_available, use_halfvec=use_halfvec
                ),
                *params,
            )
        except Exception as exc:
            if self._trgm_available and _is_missing_trgm_error(exc):
                logger.warning(
                    "pg_trgm unavailable during search (%s); degrading to FTS-only", exc
                )
                self._trgm_available = False
            elif self.fts_column and self.fts_column in str(exc):
                logger.debug(
                    "Column %s absent (%s); using FTS expression", self.fts_column, exc
                )
                use_expr = True
            else:
                raise
            rows = await conn.fetch(
                self.build_hybrid_search_sql(
                    include_trgm=self._trgm_available,
                    use_halfvec=use_halfvec,
                    use_fts_expression=use_expr,
                ),
                *params,
            )
        return [
            HybridSearchHit(
                doc_id=str(r["doc_id"]),
                content=str(r["content"]),
                score=float(r["score"]),
                vector_score=float(r["vector_score"]),
                lexical_score=float(r["lexical_score"]),
                metadata=json.loads(r["metadata"])
                if isinstance(r["metadata"], str)
                else dict(r["metadata"] or {}),
            )
            for r in rows
        ]

    @staticmethod
    def rank_in_memory(
        *,
        query_text: str,
        query_embedding: Sequence[float],
        documents: Sequence[tuple[str, str, Sequence[float], dict[str, Any]]],
        k: int = 60,
        limit: int = 10,
    ) -> list[HybridSearchHit]:
        """In-memory hybrid RRF ranker mirroring PostgreSQL query semantics."""
        q_tokens = set(tokenize_lexical(query_text))
        vec_scores, lex_scores, doc_map = {}, {}, {}
        for doc_id, content, emb, meta in documents:
            doc_map[doc_id] = (content, meta)
            vec_scores[doc_id] = TieredOnnxEmbedder.cosine_similarity(
                query_embedding, emb
            )
            d_tokens = set(tokenize_lexical(content))
            lex_scores[doc_id] = (
                len(q_tokens & d_tokens) / max(len(q_tokens), 1) if q_tokens else 0.0
            )
        v_ranked = [
            d for d, _ in sorted(vec_scores.items(), key=lambda i: (-i[1], i[0]))
        ]
        l_ranked = [
            d
            for d, s in sorted(lex_scores.items(), key=lambda i: (-i[1], i[0]))
            if s > 0.0
        ]
        return [
            HybridSearchHit(
                did,
                doc_map[did][0],
                sc,
                vec_scores[did],
                lex_scores[did],
                doc_map[did][1],
            )
            for did, sc in reciprocal_rank_fusion(v_ranked, l_ranked, k=k)[:limit]
        ]


__all__ = [
    "HybridPgVectorStore",
    "HybridSearchHit",
    "format_pgvector_literal",
    "reciprocal_rank_fusion",
]
