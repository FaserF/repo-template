"""Retention policy and compaction summaries for routine & group vector memories."""

from __future__ import annotations

import time
from collections import Counter
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from typing import Any


@dataclass(frozen=True, slots=True)
class RetentionPolicy:
    """Lifecycle policy deciding expiration and durable promotion of memory entries."""

    routine_days: int = 30
    group_days: int = 60
    promote_min_hits: int = 3

    def max_age_seconds(self, scope: str = "routine") -> int:
        """Return max retention age in seconds for a scope (``routine`` or ``group``)."""
        days = (
            self.group_days if scope.strip().lower() == "group" else self.routine_days
        )
        return max(0, days) * 86400

    def should_promote(self, hit_count: int, *, pinned: bool = False) -> bool:
        """Return True when an entry merits promotion to durable long-term memory."""
        return pinned or hit_count >= self.promote_min_hits

    def should_expire(
        self,
        *,
        created_at: float,
        scope: str = "routine",
        hit_count: int = 0,
        pinned: bool = False,
        now: float | None = None,
    ) -> bool:
        """Return True when an entry exceeded retention without promotion."""
        if self.should_promote(hit_count, pinned=pinned):
            return False
        ref_now = time.time() if now is None else now
        return (ref_now - created_at) > self.max_age_seconds(scope)

    def partition_entries(
        self,
        entries: Sequence[Mapping[str, Any]],
        *,
        now: float | None = None,
    ) -> tuple[list[dict[str, Any]], list[dict[str, Any]], list[dict[str, Any]]]:
        """Split entries into ``(promote, keep, expire)`` buckets."""
        ref_now = time.time() if now is None else now
        promote: list[dict[str, Any]] = []
        keep: list[dict[str, Any]] = []
        expire: list[dict[str, Any]] = []
        for raw in entries:
            item = dict(raw)
            hit_count = int(item.get("hit_count", 0))
            pinned = bool(item.get("pinned", False))
            scope = str(item.get("scope", "routine"))
            created_at = float(item.get("created_at", ref_now))
            if self.should_promote(hit_count, pinned=pinned):
                promote.append(item)
            elif self.should_expire(
                created_at=created_at,
                scope=scope,
                hit_count=hit_count,
                pinned=pinned,
                now=ref_now,
            ):
                expire.append(item)
            else:
                keep.append(item)
        return promote, keep, expire


def build_compaction_summary(entries: Sequence[Mapping[str, Any]]) -> str:
    """Build a compact human-readable summary of expired/compacted entries."""
    if not entries:
        return "Keine Einträge zur Verdichtung."

    topics: Counter[str] = Counter()
    highlights: list[str] = []
    for entry in entries:
        topic = str(entry.get("topic") or entry.get("scope") or "general").strip()
        topics[topic] += 1
        summary = str(entry.get("summary") or entry.get("content") or "").strip()
        if summary and len(highlights) < 5:
            snippet = summary.replace("\n", " ")
            if len(snippet) > 100:
                snippet = snippet[:97].rstrip() + "…"
            highlights.append(f"- [{topic}] {snippet}")

    topic_line = ", ".join(f"{k}: {v}" for k, v in topics.most_common(5))
    lines = [
        f"Verdichtete Einträge: {len(entries)} ({topic_line})",
        *highlights,
    ]
    return "\n".join(lines)


__all__ = ["RetentionPolicy", "build_compaction_summary"]
