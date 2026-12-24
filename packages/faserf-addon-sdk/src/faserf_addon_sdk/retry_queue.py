"""Disk-backed async webhook and service retry queue for add-ons and Hub servers."""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import time
import uuid
from collections.abc import Awaitable, Callable, Mapping, Sequence
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

logger = logging.getLogger(__name__)
ADDON_RETRY_BACKOFF_S: tuple[float, ...] = (5.0, 30.0, 120.0, 600.0, 1800.0)


def _derive_job_key(target: str, payload: Mapping[str, Any]) -> str:
    explicit = payload.get("idempotency_key") or payload.get("id")
    if isinstance(explicit, str) and explicit.strip():
        return f"{target}:{explicit.strip()}"
    digest = hashlib.sha256(
        json.dumps({"target": target, "payload": dict(payload)}, sort_keys=True).encode(
            "utf-8"
        )
    ).hexdigest()[:20]
    return f"{target}:job-{digest}"


@dataclass(slots=True)
class QueuedServiceJob:
    """Persisted webhook or upstream service delivery job."""

    job_id: str
    target: str
    payload: dict[str, Any]
    idempotency_key: str
    replace_tag: str | None = None
    headers: dict[str, str] = field(default_factory=dict)
    attempt: int = 0
    next_retry_ts: float = 0.0
    created_ts: float = 0.0
    occurrence_count: int = 1
    reconcile_silent: bool = False
    last_error: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, raw: Mapping[str, Any]) -> QueuedServiceJob:
        return cls(
            job_id=str(raw["job_id"]),
            target=str(raw["target"]),
            payload=dict(raw.get("payload") or {}),
            idempotency_key=str(raw["idempotency_key"]),
            replace_tag=str(raw["replace_tag"]) if raw.get("replace_tag") else None,
            headers={str(k): str(v) for k, v in dict(raw.get("headers") or {}).items()},
            attempt=int(raw.get("attempt", 0)),
            next_retry_ts=float(raw.get("next_retry_ts", 0.0)),
            created_ts=float(raw.get("created_ts", 0.0)),
            occurrence_count=max(1, int(raw.get("occurrence_count", 1))),
            reconcile_silent=bool(raw.get("reconcile_silent", False)),
            last_error=str(raw["last_error"]) if raw.get("last_error") else None,
        )


def _atomic_write_json(path: Path, doc: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(path)


class DiskBackedRetryQueue:
    """Async disk-backed retry queue with idempotency & replace_tag coalescing."""

    def __init__(
        self,
        storage_path: str | Path,
        *,
        backoff_schedule_s: Sequence[float] = ADDON_RETRY_BACKOFF_S,
        max_attempts: int = 10,
        max_jobs: int = 1000,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self.storage_path = Path(storage_path)
        self.backoff_schedule_s = tuple(float(x) for x in backoff_schedule_s) or (5.0,)
        self.max_attempts = max(1, int(max_attempts))
        self.max_jobs = max(1, int(max_jobs))
        self._clock = clock or time.time
        self._jobs: list[QueuedServiceJob] = []
        self._lock = asyncio.Lock()

    def __len__(self) -> int:
        return len(self._jobs)

    def pending_jobs(self, target: str | None = None) -> list[QueuedServiceJob]:
        return (
            list(self._jobs)
            if target is None
            else [j for j in self._jobs if j.target == target]
        )

    def backoff_for_attempt(self, attempt: int) -> float:
        return self.backoff_schedule_s[
            min(max(0, attempt), len(self.backoff_schedule_s) - 1)
        ]

    async def load(self) -> None:
        async with self._lock:
            if not self.storage_path.is_file():
                self._jobs = []
                return
            doc = json.loads(
                await asyncio.to_thread(self.storage_path.read_text, "utf-8")
            )
            items = doc.get("jobs", []) if isinstance(doc, Mapping) else []
            self._jobs = [
                QueuedServiceJob.from_dict(i) for i in items if isinstance(i, Mapping)
            ][-self.max_jobs :]

    async def _save_unlocked(self) -> None:
        await asyncio.to_thread(
            _atomic_write_json,
            self.storage_path,
            {"version": 1, "jobs": [j.to_dict() for j in self._jobs]},
        )

    async def enqueue(
        self,
        target: str,
        payload: Mapping[str, Any],
        *,
        idempotency_key: str | None = None,
        replace_tag: str | None = None,
        headers: Mapping[str, str] | None = None,
        reconcile_silent: bool = False,
        last_error: str | None = None,
    ) -> QueuedServiceJob:
        now = self._clock()
        idem = (idempotency_key or "").strip() or _derive_job_key(target, payload)
        rep = (replace_tag or str(payload.get("replace_tag") or "")).strip() or None
        async with self._lock:
            existing = next((j for j in self._jobs if j.idempotency_key == idem), None)
            by_tag = False
            if existing is None and rep is not None:
                existing = next(
                    (
                        j
                        for j in self._jobs
                        if j.target == target and j.replace_tag == rep
                    ),
                    None,
                )
                by_tag = existing is not None
            if existing is not None:
                if by_tag:
                    existing.occurrence_count += 1
                existing.payload = dict(payload)
                existing.reconcile_silent = (
                    existing.reconcile_silent or reconcile_silent
                )
                if headers:
                    existing.headers.update(
                        {str(k): str(v) for k, v in headers.items()}
                    )
                if last_error:
                    existing.last_error = last_error
                job = existing
            else:
                job = QueuedServiceJob(
                    job_id=uuid.uuid4().hex,
                    target=target,
                    payload=dict(payload),
                    idempotency_key=idem,
                    replace_tag=rep,
                    headers={str(k): str(v) for k, v in (headers or {}).items()},
                    next_retry_ts=now + self.backoff_for_attempt(0),
                    created_ts=now,
                    reconcile_silent=reconcile_silent,
                    last_error=last_error,
                )
                self._jobs = [*self._jobs, job][-self.max_jobs :]
            await self._save_unlocked()
            return job

    async def drain_due(
        self,
        sender: Callable[[QueuedServiceJob], Awaitable[bool | None]],
        *,
        health_probe: Callable[[str], Awaitable[bool]] | None = None,
        force_on_healthy: bool = True,
    ) -> list[str]:
        if not self._jobs:
            return []
        now, delivered, healthy_cache, changed = self._clock(), [], {}, False
        async with self._lock:
            remaining: list[QueuedServiceJob] = []
            for job in self._jobs:
                if health_probe is not None:
                    if job.target not in healthy_cache:
                        try:
                            healthy_cache[job.target] = bool(
                                await health_probe(job.target)
                            )
                        except Exception as exc:
                            logger.debug(
                                "Retry health probe failed for %s: %s", job.target, exc
                            )
                            healthy_cache[job.target] = False
                    if not healthy_cache[job.target]:
                        remaining.append(job)
                        continue
                if not (
                    (healthy_cache.get(job.target, False) and force_on_healthy)
                    or now >= job.next_retry_ts
                ):
                    remaining.append(job)
                    continue
                try:
                    if await sender(job) is False:
                        raise RuntimeError("sender_returned_false")
                    delivered.append(job.job_id)
                    changed = True
                except Exception as exc:
                    changed = True
                    job.attempt += 1
                    job.last_error = str(exc)
                    if job.attempt >= self.max_attempts:
                        logger.warning(
                            "Dropping dead-letter job %s: %s", job.job_id, exc
                        )
                    else:
                        job.next_retry_ts = now + self.backoff_for_attempt(job.attempt)
                        remaining.append(job)
            self._jobs = remaining
            if changed:
                await self._save_unlocked()
        return delivered


__all__ = ["ADDON_RETRY_BACKOFF_S", "DiskBackedRetryQueue", "QueuedServiceJob"]
