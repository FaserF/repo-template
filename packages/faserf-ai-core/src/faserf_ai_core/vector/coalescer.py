"""Semantic alert coalescing to collapse duplicate alerts into live-card edits."""

from __future__ import annotations

import hashlib
import html
import time
from collections.abc import Callable, Sequence
from dataclasses import dataclass

from .embedder import TieredOnnxEmbedder


@dataclass(frozen=True, slots=True)
class CoalesceDecision:
    """Result indicating whether to edit an existing alert or send a new message."""

    should_edit: bool
    target_message_id: int | str | None
    occurrence_count: int
    similarity: float
    dedup_key: str
    delta_html: str


@dataclass(slots=True)
class _TrackedAlert:
    scope_key: str
    message_id: int | str
    text: str
    vector: list[float]
    tag: str | None
    created_at: float
    updated_at: float
    occurrence_count: int = 1


def _make_dedup_key(scope_key: str, tag: str | None, text: str) -> str:
    seed = f"{scope_key}|{tag or ''}|{text.strip().lower()[:160]}"
    return hashlib.sha256(seed.encode("utf-8")).hexdigest()[:16]


class SemanticCoalescer:
    """Collapse repeated or semantically similar notifications inside a time window."""

    def __init__(
        self,
        embedder: TieredOnnxEmbedder,
        similarity_threshold: float = 0.86,
        window_seconds: int = 21600,
        *,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self.embedder = embedder
        self.similarity_threshold = similarity_threshold
        self.window_seconds = window_seconds
        self._clock = clock or time.time
        self._records: dict[str, list[_TrackedAlert]] = {}

    def _prune(self, scope_key: str, now: float) -> list[_TrackedAlert]:
        items = self._records.get(scope_key, [])
        fresh = [r for r in items if (now - r.updated_at) <= self.window_seconds]
        self._records[scope_key] = fresh
        return fresh

    async def evaluate(
        self,
        *,
        scope_key: str,
        text: str,
        tag: str | None = None,
        triage_tier: str = "normal",
        replace_tag: str | None = None,
    ) -> CoalesceDecision:
        """Decide whether a candidate alert should coalesce onto an earlier message."""
        now = self._clock()
        fresh = self._prune(scope_key, now)
        tier = triage_tier.strip().lower()
        embedded = await self.embedder.embed_text(text)
        vec = embedded.vector
        dedup_key = _make_dedup_key(scope_key, tag, text)

        if tier == "urgent":
            match_tag = replace_tag or tag
            if match_tag:
                for rec in reversed(fresh):
                    if rec.tag and rec.tag == match_tag:
                        count = rec.occurrence_count + 1
                        rec.occurrence_count = count
                        rec.updated_at = now
                        sim = self.embedder.cosine_similarity(vec, rec.vector)
                        delta = f"<b>×{count}</b> · {html.escape(text.strip())}"
                        return CoalesceDecision(
                            should_edit=True,
                            target_message_id=rec.message_id,
                            occurrence_count=count,
                            similarity=sim,
                            dedup_key=_make_dedup_key(scope_key, match_tag, rec.text),
                            delta_html=delta,
                        )
            return CoalesceDecision(
                should_edit=False,
                target_message_id=None,
                occurrence_count=1,
                similarity=0.0,
                dedup_key=dedup_key,
                delta_html=html.escape(text.strip()),
            )

        best_rec: _TrackedAlert | None = None
        best_sim = -1.0
        for rec in reversed(fresh):
            if replace_tag and rec.tag == replace_tag:
                best_rec = rec
                best_sim = 1.0
                break
            if tag and rec.tag and rec.tag == tag:
                best_rec = rec
                best_sim = 1.0
                break
            sim = self.embedder.cosine_similarity(vec, rec.vector)
            if sim >= self.similarity_threshold and sim > best_sim:
                best_rec = rec
                best_sim = sim

        if best_rec is not None:
            count = best_rec.occurrence_count + 1
            best_rec.occurrence_count = count
            best_rec.updated_at = now
            delta = (
                f"<i>Wiederholt (×{count}, Δ={best_sim:.2f}):</i> "
                f"{html.escape(text.strip())}"
            )
            return CoalesceDecision(
                should_edit=True,
                target_message_id=best_rec.message_id,
                occurrence_count=count,
                similarity=best_sim,
                dedup_key=_make_dedup_key(scope_key, best_rec.tag, best_rec.text),
                delta_html=delta,
            )

        return CoalesceDecision(
            should_edit=False,
            target_message_id=None,
            occurrence_count=1,
            similarity=max(0.0, best_sim),
            dedup_key=dedup_key,
            delta_html=html.escape(text.strip()),
        )

    def record_sent(
        self,
        *,
        scope_key: str,
        message_id: int | str,
        text: str,
        vector: Sequence[float],
        tag: str | None = None,
    ) -> None:
        """Store a newly sent message so subsequent alerts can coalesce onto it."""
        now = self._clock()
        fresh = self._prune(scope_key, now)
        fresh.append(
            _TrackedAlert(
                scope_key=scope_key,
                message_id=message_id,
                text=text,
                vector=[float(x) for x in vector],
                tag=tag,
                created_at=now,
                updated_at=now,
                occurrence_count=1,
            )
        )


__all__ = ["CoalesceDecision", "SemanticCoalescer"]
