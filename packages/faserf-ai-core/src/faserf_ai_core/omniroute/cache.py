"""TTL/LRU cache with optional JSON persistence, coalescing, and adaptive refresh gate."""

from __future__ import annotations

import asyncio
import json
import time
from collections import OrderedDict
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from .models import (
    AdaptiveActivityTier,
    AdaptiveRefreshDecision,
    AdaptiveRefreshDecisionKind,
    AdaptiveRefreshInput,
)

EXCLUDED_ACCOUNT_SUBSTRINGS: tuple[str, ...] = ("e2e-test", "smoke-test", "bot-test")
ACTIVE_CONSUMER_WINDOW_DAYS = 45.0


class TTLLRUCache:
    """In-memory TTL + LRU cache with hit/miss metrics, JSON persistence, and async coalescing."""

    def __init__(
        self,
        *,
        max_entries: int = 512,
        default_ttl_seconds: float = 86_400.0,
        persist_path: str | Path | None = None,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self._max_entries = max(1, max_entries)
        self._default_ttl = float(default_ttl_seconds)
        self._persist_path = Path(persist_path) if persist_path is not None else None
        self._clock = clock or time.time
        self._entries: OrderedDict[str, tuple[float, Any]] = OrderedDict()
        self._in_flight: dict[str, asyncio.Future[Any]] = {}
        self.hits = 0
        self.misses = 0
        self.coalesced = 0
        if self._persist_path is not None:
            self._load()

    def get(self, key: str) -> Any | None:
        """Return cached value if present and unexpired, else ``None``."""
        entry = self._entries.get(key)
        if entry is None:
            self.misses += 1
            return None
        expires_at, value = entry
        if expires_at <= self._clock():
            self._entries.pop(key, None)
            self.misses += 1
            return None
        self._entries.move_to_end(key)
        self.hits += 1
        return value

    def set(self, key: str, value: Any, *, ttl_seconds: float | None = None) -> None:
        """Store a value with optional TTL override and persist if configured."""
        ttl = self._default_ttl if ttl_seconds is None else float(ttl_seconds)
        if ttl <= 0:
            self._entries.pop(key, None)
            return
        expires_at = self._clock() + ttl
        self._entries[key] = (expires_at, value)
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)
        if self._persist_path is not None:
            self._save()

    def delete(self, key: str) -> None:
        if self._entries.pop(key, None) is not None and self._persist_path is not None:
            self._save()

    def clear(self) -> None:
        self._entries.clear()
        if self._persist_path is not None:
            self._save()

    def stats(self) -> dict[str, int]:
        return {
            "entries": len(self._entries),
            "hits": self.hits,
            "misses": self.misses,
            "coalesced": self.coalesced,
        }

    async def get_or_compute(
        self,
        key: str,
        factory: Callable[[], Awaitable[Any]],
        *,
        ttl_seconds: float | None = None,
    ) -> Any:
        """Return cached value, coalesce concurrent in-flight misses, or invoke ``factory``."""
        cached = self.get(key)
        if cached is not None:
            return cached
        existing = self._in_flight.get(key)
        if existing is not None:
            self.coalesced += 1
            return await asyncio.shield(existing)
        loop = asyncio.get_running_loop()
        future: asyncio.Future[Any] = loop.create_future()
        self._in_flight[key] = future
        try:
            result = await factory()
            self.set(key, result, ttl_seconds=ttl_seconds)
            future.set_result(result)
            return result
        except BaseException as exc:
            if not future.done():
                future.set_exception(exc)
                # Mark retrieved so single-caller errors do not emit unretrieved-future logs;
                # coalesced waiters awaiting `future` still receive `exc`.
                future.exception()
            raise
        finally:
            self._in_flight.pop(key, None)

    def _load(self) -> None:
        assert self._persist_path is not None
        if not self._persist_path.exists():
            return
        try:
            raw = json.loads(self._persist_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return
        if not isinstance(raw, dict):
            return
        now = self._clock()
        for key, item in raw.items():
            if not isinstance(item, dict):
                continue
            expires_at = item.get("expires_at")
            if isinstance(expires_at, int | float) and expires_at > now:
                self._entries[str(key)] = (float(expires_at), item.get("value"))

    def _save(self) -> None:
        assert self._persist_path is not None
        now = self._clock()
        payload = {
            key: {"expires_at": exp, "value": val}
            for key, (exp, val) in self._entries.items()
            if exp > now
        }
        self._persist_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._persist_path.with_suffix(f"{self._persist_path.suffix}.tmp")
        tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self._persist_path)


@dataclass(frozen=True, slots=True)
class _TierSpec:
    tier: AdaptiveActivityTier
    max_inactive_days: float | None
    min_refresh_hours: float | None
    unchanged_delta_max_hours: float | None
    background_allowed: bool


_ACTIVITY_TIERS: tuple[_TierSpec, ...] = (
    _TierSpec(AdaptiveActivityTier.ACTIVE, 3.0, 24.0, 72.0, True),
    _TierSpec(AdaptiveActivityTier.MODERATE, 14.0, 72.0, 168.0, True),
    _TierSpec(AdaptiveActivityTier.LOW, 30.0, 168.0, 336.0, True),
    _TierSpec(AdaptiveActivityTier.DORMANT, None, None, None, False),
)


class ActivityAdaptiveRefreshGate:
    """Evaluates whether background AI refresh should run per ``omniroute-spec.json``."""

    def __init__(
        self,
        *,
        active_consumer_window_days: float = ACTIVE_CONSUMER_WINDOW_DAYS,
        excluded_substrings: tuple[str, ...] = EXCLUDED_ACCOUNT_SUBSTRINGS,
        skip_hidden_accounts: bool = True,
        skip_disabled_accounts: bool = True,
    ) -> None:
        self._active_consumer_window_days = active_consumer_window_days
        self._excluded_substrings = tuple(s.lower() for s in excluded_substrings)
        self._skip_hidden = skip_hidden_accounts
        self._skip_disabled = skip_disabled_accounts

    def classify_tier(self, last_activity_days_ago: float | None) -> _TierSpec:
        if last_activity_days_ago is None or last_activity_days_ago < 0:
            return _ACTIVITY_TIERS[-1]
        for spec in _ACTIVITY_TIERS:
            if spec.max_inactive_days is None or last_activity_days_ago <= spec.max_inactive_days:
                return spec
        return _ACTIVITY_TIERS[-1]

    def evaluate(self, inp: AdaptiveRefreshInput) -> AdaptiveRefreshDecision:
        """Return the canonical refresh decision and classified activity tier."""
        low_user = inp.username.strip().lower()
        if (
            (self._skip_hidden and inp.is_hidden)
            or (self._skip_disabled and inp.is_disabled)
            or any(sub in low_user for sub in self._excluded_substrings if sub)
        ):
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.SKIP_EXCLUDED_ACCOUNT,
                tier=AdaptiveActivityTier.EXCLUDED,
                reason="excluded, hidden, disabled, or test account",
            )

        tier_spec = self.classify_tier(inp.last_activity_days_ago)

        if (
            inp.last_feature_access_days_ago is None
            or inp.last_feature_access_days_ago > self._active_consumer_window_days
        ):
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.SKIP_UNUSED_FEATURE,
                tier=tier_spec.tier,
                reason="feature unused outside active consumer window",
            )

        if not tier_spec.background_allowed:
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.SKIP_DORMANT_PAUSED,
                tier=tier_spec.tier,
                reason="user inactive beyond dormant threshold",
            )

        if not inp.has_cache or inp.cache_age_hours is None:
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.REFRESH,
                tier=tier_spec.tier,
                reason="no existing cache",
            )

        has_delta = (
            inp.watched_items_delta > 0
            or inp.dismissals_delta > 0
            or inp.profile_hash_changed
        )
        if not has_delta:
            assert tier_spec.unchanged_delta_max_hours is not None
            if inp.cache_age_hours < tier_spec.unchanged_delta_max_hours:
                return AdaptiveRefreshDecision(
                    decision=AdaptiveRefreshDecisionKind.SKIP_UNCHANGED_DELTA,
                    tier=tier_spec.tier,
                    reason="no activity delta and cache within unchanged max age",
                )
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.REFRESH,
                tier=tier_spec.tier,
                reason="cache exceeded unchanged max age",
            )

        assert tier_spec.min_refresh_hours is not None
        if inp.cache_age_hours < tier_spec.min_refresh_hours:
            return AdaptiveRefreshDecision(
                decision=AdaptiveRefreshDecisionKind.SKIP_DECAY_COOLDOWN,
                tier=tier_spec.tier,
                reason="cache within tier minimum refresh cooldown",
            )
        return AdaptiveRefreshDecision(
            decision=AdaptiveRefreshDecisionKind.REFRESH,
            tier=tier_spec.tier,
            reason="activity delta present and cooldown elapsed",
        )
