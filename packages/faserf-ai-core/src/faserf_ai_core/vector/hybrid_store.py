"""Hybrid pgvector (384d HNSW) + tsvector GIN + pg_trgm RRF store helpers."""

from __future__ import annotations

import json
import re
from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from typing import Any

from .embedder import TieredOnnxEmbedder, tokenize_lexical

_IDENT_RE = re.compile(r"^[a-zA-Z_][a-zA-Z0-9_.]*$")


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
    vector_ranks: Sequence[str],
    lexical_ranks: Sequence[str],
    k: int = 60,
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


class HybridPgVectorStore:
    """SQL builder and async runner for PostgreSQL pgvector(384) + tsvector + pg_trgm."""

    def __init__(
        self,
        table_name: str = "ai_memory_chunks",
        *,
        dims: int = 384,
        rrf_k: int = 60,
        ts_config: str = "simple",
    ) -> None:
        self.table_name = _validate_identifier(table_name)
        self.dims = dims
        self.rrf_k = rrf_k
        self.ts_config = _validate_identifier(ts_config)

    def build_schema_sql(self) -> str:
        """Build idempotent DDL for pgvector HNSW + GIN tsvector + GIN pg_trgm."""
        tbl = self.table_name
        idx_prefix = tbl.replace(".", "_")
        return (
            "CREATE EXTENSION IF NOT EXISTS vector;\n"
            "CREATE EXTENSION IF NOT EXISTS pg_trgm;\n"
            f"CREATE TABLE IF NOT EXISTS {tbl} (\n"
            "    doc_id TEXT PRIMARY KEY,\n"
            "    scope_key TEXT NOT NULL DEFAULT 'default',\n"
            "    content TEXT NOT NULL,\n"
            f"    embedding vector({self.dims}) NOT NULL,\n"
            f"    content_tsv tsvector GENERATED ALWAYS AS (to_tsvector('{self.ts_config}', coalesce(content, ''))) STORED,\n"
            "    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,\n"
            "    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()\n"
            ");\n"
            f"CREATE INDEX IF NOT EXISTS idx_{idx_prefix}_embedding_hnsw "
            f"ON {tbl} USING hnsw (embedding vector_cosine_ops);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{idx_prefix}_content_tsv "
            f"ON {tbl} USING gin (content_tsv);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{idx_prefix}_content_trgm "
            f"ON {tbl} USING gin (content gin_trgm_ops);\n"
            f"CREATE INDEX IF NOT EXISTS idx_{idx_prefix}_scope "
            f"ON {tbl} (scope_key);\n"
        )

    def build_upsert_sql(self) -> str:
        """Return parameterized upsert SQL for asyncpg-style positional parameters."""
        tbl = self.table_name
        return (
            f"INSERT INTO {tbl} (doc_id, scope_key, content, embedding, metadata, updated_at) "
            "VALUES ($1, $2, $3, $4::vector, $5::jsonb, NOW()) "
            "ON CONFLICT (doc_id) DO UPDATE SET "
            "scope_key = EXCLUDED.scope_key, "
            "content = EXCLUDED.content, "
            "embedding = EXCLUDED.embedding, "
            "metadata = EXCLUDED.metadata, "
            "updated_at = NOW();"
        )

    def build_hybrid_search_sql(self) -> str:
        """Return RRF SQL joining HNSW vector distance, tsvector, and pg_trgm."""
        tbl = self.table_name
        return (
            "WITH vec AS (\n"
            "    SELECT doc_id, content, metadata,\n"
            "           1.0 - (embedding <=> $1::vector) AS vector_score,\n"
            "           ROW_NUMBER() OVER (ORDER BY embedding <=> $1::vector) AS v_rank\n"
            f"    FROM {tbl}\n"
            "    WHERE ($3::text IS NULL OR scope_key = $3::text)\n"
            "    ORDER BY embedding <=> $1::vector\n"
            "    LIMIT $4\n"
            "), lex AS (\n"
            "    SELECT doc_id, content, metadata,\n"
            f"           (ts_rank_cd(content_tsv, plainto_tsquery('{self.ts_config}', $2)) "
            "            + similarity(content, $2) * 0.5) AS lexical_score,\n"
            "           ROW_NUMBER() OVER (\n"
            f"               ORDER BY (ts_rank_cd(content_tsv, plainto_tsquery('{self.ts_config}', $2)) "
            "                         + similarity(content, $2) * 0.5) DESC\n"
            "           ) AS l_rank\n"
            f"    FROM {tbl}\n"
            "    WHERE ($3::text IS NULL OR scope_key = $3::text)\n"
            f"      AND (content_tsv @@ plainto_tsquery('{self.ts_config}', $2) OR content % $2)\n"
            "    LIMIT $4\n"
            ")\n"
            "SELECT COALESCE(vec.doc_id, lex.doc_id) AS doc_id,\n"
            "       COALESCE(vec.content, lex.content) AS content,\n"
            "       COALESCE(vec.metadata, lex.metadata) AS metadata,\n"
            "       COALESCE(vec.vector_score, 0.0) AS vector_score,\n"
            "       COALESCE(lex.lexical_score, 0.0) AS lexical_score,\n"
            f"       (COALESCE(1.0 / ({self.rrf_k} + vec.v_rank), 0.0) "
            f"        + COALESCE(1.0 / ({self.rrf_k} + lex.l_rank), 0.0)) AS score\n"
            "FROM vec FULL OUTER JOIN lex ON vec.doc_id = lex.doc_id\n"
            "ORDER BY score DESC\n"
            "LIMIT $5;"
        )

    async def ensure_schema(self, conn: Any) -> None:
        """Execute idempotent schema DDL on an asyncpg-compatible connection."""
        await conn.execute(self.build_schema_sql())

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
    ) -> list[HybridSearchHit]:
        """Run hybrid RRF search against PostgreSQL and return typed hits."""
        rows = await conn.fetch(
            self.build_hybrid_search_sql(),
            format_pgvector_literal(query_embedding),
            query_text,
            scope_key,
            max(limit, candidate_limit),
            limit,
        )
        hits: list[HybridSearchHit] = []
        for row in rows:
            raw_meta = row["metadata"]
            meta = (
                json.loads(raw_meta)
                if isinstance(raw_meta, str)
                else dict(raw_meta or {})
            )
            hits.append(
                HybridSearchHit(
                    doc_id=str(row["doc_id"]),
                    content=str(row["content"]),
                    score=float(row["score"]),
                    vector_score=float(row["vector_score"]),
                    lexical_score=float(row["lexical_score"]),
                    metadata=meta,
                )
            )
        return hits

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
        vec_scores: dict[str, float] = {}
        lex_scores: dict[str, float] = {}
        doc_map: dict[str, tuple[str, dict[str, Any]]] = {}

        for doc_id, content, emb, meta in documents:
            doc_map[doc_id] = (content, meta)
            vec_scores[doc_id] = TieredOnnxEmbedder.cosine_similarity(
                query_embedding, emb
            )
            d_tokens = set(tokenize_lexical(content))
            overlap = (
                len(q_tokens & d_tokens) / max(len(q_tokens), 1) if q_tokens else 0.0
            )
            lex_scores[doc_id] = overlap

        v_ranked = [
            did
            for did, _ in sorted(
                vec_scores.items(), key=lambda item: (-item[1], item[0])
            )
        ]
        l_ranked = [
            did
            for did, sc in sorted(
                lex_scores.items(), key=lambda item: (-item[1], item[0])
            )
            if sc > 0.0
        ]
        fused = reciprocal_rank_fusion(v_ranked, l_ranked, k=k)[:limit]
        return [
            HybridSearchHit(
                doc_id=did,
                content=doc_map[did][0],
                score=score,
                vector_score=vec_scores.get(did, 0.0),
                lexical_score=lex_scores.get(did, 0.0),
                metadata=doc_map[did][1],
            )
            for did, score in fused
        ]


__all__ = [
    "HybridPgVectorStore",
    "HybridSearchHit",
    "format_pgvector_literal",
    "reciprocal_rank_fusion",
]
