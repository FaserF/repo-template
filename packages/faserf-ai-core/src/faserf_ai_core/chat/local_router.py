"""Offline bilingual (DE/EN) intent router using regex, BM25/fuzzy & optional ONNX."""

from __future__ import annotations

import math
import re
from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass, field
from difflib import SequenceMatcher
from typing import Any

from ..vector.embedder import TieredOnnxEmbedder, tokenize_lexical
from .action_registry import ActionRegistry, ActionSpec, RoleLevel


@dataclass(frozen=True, slots=True)
class RouteMatch:
    """Matched action intent returned by ``LocalIntentRouter`` without any LLM."""

    action_id: str
    confidence: float
    method: str
    args: dict[str, Any] = field(default_factory=dict)


class LocalIntentRouter:
    """Zero-LLM bilingual router: regex -> BM25/fuzzy -> optional 384d embeddings."""

    def __init__(
        self,
        registry: ActionRegistry,
        *,
        embedder: TieredOnnxEmbedder | None = None,
        min_lexical_score: float = 0.45,
        min_vector_score: float = 0.72,
    ) -> None:
        self.registry = registry
        self.embedder = embedder
        self.min_lexical_score = min_lexical_score
        self.min_vector_score = min_vector_score
        self._compiled_patterns: dict[str, list[re.Pattern[str]]] = {}
        self._action_vectors: dict[str, list[float]] = {}

    def _spec_corpus_text(self, spec: ActionSpec) -> str:
        parts = [spec.label, spec.description, *spec.keywords_de, *spec.keywords_en]
        return " ".join(p for p in parts if p)

    def _get_patterns(self, spec: ActionSpec) -> list[re.Pattern[str]]:
        cached = self._compiled_patterns.get(spec.action_id)
        if cached is not None:
            return cached
        compiled = [re.compile(pat, re.IGNORECASE) for pat in spec.patterns]
        self._compiled_patterns[spec.action_id] = compiled
        return compiled

    def _bm25_fuzzy_score(
        self,
        query: str,
        q_tokens: list[str],
        spec: ActionSpec,
        idf: dict[str, float],
        avg_dl: float,
    ) -> float:
        doc_tokens = tokenize_lexical(self._spec_corpus_text(spec))
        if not q_tokens or not doc_tokens:
            return 0.0
        tf = Counter(doc_tokens)
        dl = len(doc_tokens)
        k1 = 1.5
        b = 0.75
        bm25 = 0.0
        for tok in set(q_tokens):
            freq = tf.get(tok, 0)
            if freq <= 0:
                continue
            denom = freq + k1 * (1.0 - b + b * (dl / max(avg_dl, 1.0)))
            bm25 += idf.get(tok, 1.0) * ((freq * (k1 + 1.0)) / denom)
        max_possible = sum(idf.get(t, 1.0) * (k1 + 1.0) for t in set(q_tokens))
        bm25_norm = min(1.0, bm25 / max(max_possible, 1e-6))

        candidates = (spec.label, *spec.keywords_de, *spec.keywords_en)
        q_low = query.lower().strip()
        fuzzy = max(
            (SequenceMatcher(None, q_low, cand.lower()).ratio() for cand in candidates),
            default=0.0,
        )
        return round(max(bm25_norm, fuzzy * 0.92, bm25_norm * 0.65 + fuzzy * 0.35), 4)

    def match_sync(
        self,
        text: str,
        *,
        actor_role: RoleLevel | int = RoleLevel.INSTANCE_ADMIN,
    ) -> RouteMatch | None:
        """Synchronously match intent via regex and BM25/fuzzy scoring."""
        clean = text.strip()
        if not clean:
            return None
        allowed = self.registry.list_for_role(actor_role)
        if not allowed:
            return None

        for spec in allowed:
            for pattern in self._get_patterns(spec):
                hit = pattern.search(clean)
                if hit:
                    return RouteMatch(
                        action_id=spec.action_id,
                        confidence=0.98,
                        method="regex",
                        args=dict(hit.groupdict()),
                    )

        q_tokens = tokenize_lexical(clean)
        doc_token_sets = [
            set(tokenize_lexical(self._spec_corpus_text(s))) for s in allowed
        ]
        n_docs = len(allowed)
        avg_dl = sum(len(ds) for ds in doc_token_sets) / max(n_docs, 1)
        df: Counter[str] = Counter()
        for ds in doc_token_sets:
            for tok in ds:
                df[tok] += 1
        idf = {
            tok: math.log(1.0 + (n_docs - freq + 0.5) / (freq + 0.5))
            for tok, freq in df.items()
        }

        best_spec: ActionSpec | None = None
        best_score = 0.0
        for spec in allowed:
            score = self._bm25_fuzzy_score(clean, q_tokens, spec, idf, avg_dl)
            if score > best_score:
                best_score = score
                best_spec = spec

        if best_spec is not None and best_score >= self.min_lexical_score:
            return RouteMatch(
                action_id=best_spec.action_id,
                confidence=best_score,
                method="lexical",
            )
        return None

    async def match(
        self,
        text: str,
        *,
        actor_role: RoleLevel | int = RoleLevel.INSTANCE_ADMIN,
    ) -> RouteMatch | None:
        """Match intent via regex, BM25/fuzzy, and optional 384d vector similarity."""
        direct = self.match_sync(text, actor_role=actor_role)
        if direct is not None:
            return direct
        if self.embedder is None:
            return None
        allowed = self.registry.list_for_role(actor_role)
        if not allowed:
            return None

        missing: list[ActionSpec] = [
            s for s in allowed if s.action_id not in self._action_vectors
        ]
        if missing:
            embeddings = await self.embedder.embed_batch(
                [self._spec_corpus_text(s) for s in missing]
            )
            for spec, emb in zip(missing, embeddings, strict=True):
                self._action_vectors[spec.action_id] = emb.vector

        q_vec = (await self.embedder.embed_text(text)).vector
        best_spec: ActionSpec | None = None
        best_sim = -1.0
        for spec in allowed:
            sim = self.embedder.cosine_similarity(
                q_vec, self._action_vectors[spec.action_id]
            )
            if sim > best_sim:
                best_sim = sim
                best_spec = spec

        if best_spec is not None and best_sim >= self.min_vector_score:
            return RouteMatch(
                action_id=best_spec.action_id,
                confidence=round(best_sim, 4),
                method="vector",
            )
        return None

    def invalidate_cache(self, action_ids: Sequence[str] | None = None) -> None:
        """Clear cached pattern/embedding state after registry updates."""
        if action_ids is None:
            self._compiled_patterns.clear()
            self._action_vectors.clear()
            return
        for aid in action_ids:
            self._compiled_patterns.pop(aid, None)
            self._action_vectors.pop(aid, None)


__all__ = ["LocalIntentRouter", "RouteMatch"]
