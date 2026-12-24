"""Budgeted Telegram streaming via sendMessageDraft with editMessageText fallback."""

from __future__ import annotations

import logging
import time
from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import dataclass
from typing import Any

logger = logging.getLogger(__name__)


@dataclass(frozen=True, slots=True)
class DraftUpdatePlan:
    """Budget decision for the next streaming draft emission."""

    should_emit: bool
    method: str
    text: str
    is_final: bool


class DraftStreamBudgeter:
    """Throttle Telegram streaming edits and clean up orphan progress bubbles."""

    def __init__(
        self,
        min_interval_ms: int = 450,
        min_char_delta: int = 24,
        *,
        clock_ms: Callable[[], int] | None = None,
    ) -> None:
        self.min_interval_ms = max(0, min_interval_ms)
        self.min_char_delta = max(1, min_char_delta)
        self._clock_ms = clock_ms or (lambda: int(time.monotonic() * 1000))
        self._last_emit_ms: int | None = None
        self._last_text: str = ""
        self._orphan_message_ids: list[int | str] = []

    def should_emit(self, text: str, *, force: bool = False) -> bool:
        """Return True if interval and character delta budgets allow an update."""
        if not text:
            return False
        if text == self._last_text:
            return False
        if force or self._last_emit_ms is None:
            return True
        now_ms = self._clock_ms()
        elapsed = now_ms - self._last_emit_ms
        delta = abs(len(text) - len(self._last_text))
        return elapsed >= self.min_interval_ms and delta >= self.min_char_delta

    def record_emit(self, text: str) -> None:
        """Record that ``text`` was successfully emitted to Telegram."""
        self._last_emit_ms = self._clock_ms()
        self._last_text = text

    def plan_update(
        self,
        text: str,
        *,
        method: str = "sendMessageDraft",
        is_final: bool = False,
    ) -> DraftUpdatePlan:
        """Compute whether and how to emit ``text``."""
        emit = self.should_emit(text, force=is_final)
        return DraftUpdatePlan(
            should_emit=emit,
            method=method,
            text=text,
            is_final=is_final,
        )

    def register_progress_message(self, message_id: int | str) -> None:
        """Track a temporary progress bubble so it can be deleted after completion."""
        if message_id not in self._orphan_message_ids:
            self._orphan_message_ids.append(message_id)

    def pop_orphan_message_ids(self) -> list[int | str]:
        """Drain tracked orphan progress message IDs."""
        ids = list(self._orphan_message_ids)
        self._orphan_message_ids.clear()
        return ids

    async def stream_with_fallback(
        self,
        chunks: AsyncIterator[str],
        *,
        send_draft: Callable[[str], Awaitable[Any]] | None = None,
        edit_message: Callable[[str], Awaitable[Any]] | None = None,
        delete_message: Callable[[int | str], Awaitable[Any]] | None = None,
    ) -> str:
        """Stream chunks via ``sendMessageDraft`` falling back to ``editMessageText``."""
        buffer = ""
        draft_available = send_draft is not None
        async for chunk in chunks:
            buffer += chunk
            if not self.should_emit(buffer):
                continue
            if draft_available and send_draft is not None:
                try:
                    await send_draft(buffer)
                    self.record_emit(buffer)
                    continue
                except Exception as exc:
                    logger.debug(
                        "sendMessageDraft failed (%s); falling back to editMessageText",
                        exc,
                    )
                    draft_available = False
            if edit_message is not None:
                await edit_message(buffer)
                self.record_emit(buffer)

        if buffer and buffer != self._last_text and edit_message is not None:
            await edit_message(buffer)
            self.record_emit(buffer)

        if delete_message is not None:
            for orphan_id in self.pop_orphan_message_ids():
                try:
                    await delete_message(orphan_id)
                except Exception as exc:
                    logger.debug(
                        "Failed deleting orphan progress message %s: %s",
                        orphan_id,
                        exc,
                    )
        return buffer


__all__ = ["DraftStreamBudgeter", "DraftUpdatePlan"]
