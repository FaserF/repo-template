"""Unit tests for faserf_ai_core.vector modules."""

from __future__ import annotations

import asyncio
import math

from faserf_ai_core.vector import (
    HybridPgVectorStore,
    RetentionPolicy,
    SemanticCoalescer,
    TieredOnnxEmbedder,
    build_compaction_summary,
    reciprocal_rank_fusion,
)


def test_tiered_embedder_lexical_fallback_and_similarity() -> None:
    embedder = TieredOnnxEmbedder(http_url="")
    res_a = asyncio.run(embedder.embed_text("Docker container restart alert on node"))
    res_b = asyncio.run(embedder.embed_text("Docker container restart alert on node"))
    res_c = asyncio.run(embedder.embed_text("Einkaufsliste Äpfel Milch Brot kaufen"))

    assert res_a.backend == "lexical_hash"
    assert res_a.dims == 384
    assert len(res_a.vector) == 384
    norm = math.sqrt(sum(v * v for v in res_a.vector))
    assert abs(norm - 1.0) < 1e-6
    assert abs(embedder.cosine_similarity(res_a.vector, res_b.vector) - 1.0) < 1e-6
    assert embedder.cosine_similarity(res_a.vector, res_c.vector) < 0.5


def test_tiered_embedder_batch_and_zero_vectors() -> None:
    embedder = TieredOnnxEmbedder(http_url="")
    batch = asyncio.run(embedder.embed_batch(["hello world", ""]))
    assert len(batch) == 2
    assert batch[1].vector == [0.0] * 384
    assert embedder.cosine_similarity(batch[0].vector, batch[1].vector) == 0.0
    assert embedder.cosine_similarity([1.0], [1.0, 2.0]) == 0.0


def test_rrf_and_pgvector_store_sql_builders() -> None:
    fused = reciprocal_rank_fusion(["a", "b", "c"], ["b", "d", "a"], k=60)
    assert fused[0][0] in {"a", "b"}
    assert dict(fused)["b"] > dict(fused)["c"]

    store = HybridPgVectorStore("fleet_memory", dims=384, rrf_k=60)
    ddl = store.build_schema_sql()
    assert "vector(384)" in ddl
    assert "vector_cosine_ops" in ddl
    assert "gin (content_tsv)" in ddl
    assert "gin_trgm_ops" in ddl

    upsert_sql = store.build_upsert_sql()
    assert "ON CONFLICT (doc_id) DO UPDATE" in upsert_sql
    search_sql = store.build_hybrid_search_sql()
    assert "FULL OUTER JOIN lex" in search_sql


def test_pgvector_store_async_helpers_and_in_memory_rank() -> None:
    class FakeConn:
        def __init__(self) -> None:
            self.calls: list[tuple[str, tuple[object, ...]]] = []

        async def execute(self, sql: str, *args: object) -> None:
            self.calls.append((sql, args))

        async def fetch(self, sql: str, *args: object) -> list[dict[str, object]]:
            self.calls.append((sql, args))
            return [
                {
                    "doc_id": "d1",
                    "content": "Backup OK",
                    "metadata": '{"topic":"infra"}',
                    "vector_score": 0.91,
                    "lexical_score": 0.80,
                    "score": 0.032,
                }
            ]

    store = HybridPgVectorStore("test_mem")
    conn = FakeConn()
    emb = [0.0] * 384
    emb[0] = 1.0
    asyncio.run(store.upsert(conn, doc_id="d1", content="Backup OK", embedding=emb))
    hits = asyncio.run(store.search(conn, query_text="Backup", query_embedding=emb))
    assert len(hits) == 1
    assert hits[0].metadata == {"topic": "infra"}

    in_mem = store.rank_in_memory(
        query_text="backup ok",
        query_embedding=emb,
        documents=[
            ("d1", "backup ok on node", emb, {}),
            ("d2", "unrelated recipe", [0.0] * 384, {}),
        ],
    )
    assert in_mem[0].doc_id == "d1"


def test_semantic_coalescer_normal_and_urgent_rules() -> None:
    now = 1_000_000.0
    embedder = TieredOnnxEmbedder(http_url="")
    coalescer = SemanticCoalescer(
        embedder,
        similarity_threshold=0.86,
        window_seconds=21600,
        clock=lambda: now,
    )

    first_text = "Container api-gateway restarted unexpectedly on worker"
    first_emb = asyncio.run(embedder.embed_text(first_text))
    d1 = asyncio.run(
        coalescer.evaluate(scope_key="infra", text=first_text, tag="restart:api")
    )
    assert d1.should_edit is False
    coalescer.record_sent(
        scope_key="infra",
        message_id=42,
        text=first_text,
        vector=first_emb.vector,
        tag="restart:api",
    )

    # Semantically identical normal alert coalesces onto message 42
    d2 = asyncio.run(
        coalescer.evaluate(
            scope_key="infra",
            text="Container api-gateway restarted unexpectedly on worker",
            tag=None,
        )
    )
    assert d2.should_edit is True
    assert d2.target_message_id == 42
    assert d2.occurrence_count == 2

    # Urgent alert with distinct tag bypasses suppression
    d3 = asyncio.run(
        coalescer.evaluate(
            scope_key="infra",
            text=first_text,
            tag="disk:critical",
            triage_tier="urgent",
        )
    )
    assert d3.should_edit is False

    # Urgent alert matching replace_tag edits existing message
    d4 = asyncio.run(
        coalescer.evaluate(
            scope_key="infra",
            text="Container api-gateway restarted again",
            tag="restart:api",
            triage_tier="urgent",
            replace_tag="restart:api",
        )
    )
    assert d4.should_edit is True
    assert d4.target_message_id == 42
    assert d4.occurrence_count == 3

    # After window expiry it should no longer coalesce
    now += 22000
    d5 = asyncio.run(
        coalescer.evaluate(scope_key="infra", text=first_text, tag="restart:api")
    )
    assert d5.should_edit is False


def test_retention_policy_and_compaction_summary() -> None:
    policy = RetentionPolicy(routine_days=30, group_days=60, promote_min_hits=3)
    now = 100 * 86400.0
    entries = [
        {"topic": "infra", "summary": "Frequent fix", "hit_count": 4, "created_at": 0},
        {
            "topic": "qa",
            "summary": "Old routine log",
            "hit_count": 0,
            "created_at": 0,
            "scope": "routine",
        },
        {
            "topic": "code",
            "summary": "Recent note",
            "hit_count": 1,
            "created_at": now - 86400,
            "scope": "routine",
        },
        {
            "topic": "comms",
            "summary": "Old group note",
            "hit_count": 0,
            "created_at": now - 70 * 86400,
            "scope": "group",
        },
    ]
    promote, keep, expire = policy.partition_entries(entries, now=now)
    assert len(promote) == 1
    assert len(keep) == 1
    assert len(expire) == 2

    summary = build_compaction_summary(expire)
    assert "Verdichtete Einträge: 2" in summary
    assert "qa" in summary
    assert "comms" in summary
    assert build_compaction_summary([]) == "Keine Einträge zur Verdichtung."


def test_pgvector_halfvec_iterative_scan_and_trgm_degradation() -> None:
    store = HybridPgVectorStore("mem_half", dims=384, use_halfvec=True)
    half_sql = store.build_hybrid_search_sql()
    assert "(embedding::halfvec(384)) <=> $1::halfvec(384)" in half_sql
    assert "tsv_simple" in half_sql

    class UndefinedFunctionError(Exception):
        pass

    class DegradingConn:
        def __init__(self) -> None:
            self.executed: list[str] = []
            self.fetches: list[str] = []

        async def execute(self, sql: str, *_args: object) -> None:
            self.executed.append(sql)
            if "hnsw.iterative_scan" in sql:
                raise RuntimeError(
                    "unrecognized configuration parameter hnsw.iterative_scan"
                )
            if "pg_trgm" in sql:
                raise UndefinedFunctionError("extension pg_trgm is not available")

        async def fetch(self, sql: str, *_args: object) -> list[dict[str, object]]:
            self.fetches.append(sql)
            if "similarity(" in sql:
                raise UndefinedFunctionError(
                    "function similarity(text, text) does not exist"
                )
            return [
                {
                    "doc_id": "hv1",
                    "content": "Halfvec hit",
                    "metadata": {},
                    "vector_score": 0.95,
                    "lexical_score": 0.75,
                    "score": 0.033,
                }
            ]

    conn = DegradingConn()
    emb = [0.0] * 384
    emb[0] = 1.0

    # Test search first when pg_trgm fails dynamically with UndefinedFunctionError
    store_dyn = HybridPgVectorStore("mem_dyn", use_halfvec=True)
    hits = asyncio.run(
        store_dyn.search(conn, query_text="Halfvec", query_embedding=emb)
    )
    assert len(hits) == 1
    assert hits[0].doc_id == "hv1"
    assert any("SAVEPOINT faserf_hnsw_scan" in s for s in conn.executed)
    assert any("ROLLBACK TO SAVEPOINT faserf_hnsw_scan" in s for s in conn.executed)
    assert len(conn.fetches) == 2
    assert "similarity(" in conn.fetches[0]
    assert "similarity(" not in conn.fetches[1]

    # ensure_schema also degrades gracefully when pg_trgm extension cannot be created
    store_ddl = HybridPgVectorStore("mem_ddl")
    asyncio.run(store_ddl.ensure_schema(conn))
    assert "pg_trgm" not in conn.executed[-1]
