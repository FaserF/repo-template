"""Vector embedding, hybrid pgvector RRF, coalescing, and retention primitives."""

from __future__ import annotations

from .coalescer import CoalesceDecision, SemanticCoalescer
from .embedder import (
    EmbeddingResult,
    TieredOnnxEmbedder,
    lexical_hash_embedding,
    tokenize_lexical,
)
from .hybrid_store import (
    HybridPgVectorStore,
    HybridSearchHit,
    reciprocal_rank_fusion,
)
from .retention import RetentionPolicy, build_compaction_summary

__all__ = [
    "CoalesceDecision",
    "EmbeddingResult",
    "HybridPgVectorStore",
    "HybridSearchHit",
    "RetentionPolicy",
    "SemanticCoalescer",
    "TieredOnnxEmbedder",
    "build_compaction_summary",
    "lexical_hash_embedding",
    "reciprocal_rank_fusion",
    "tokenize_lexical",
]
