"""Shared OIDC account-sync state and JSON-backed store for @FaserF services."""

from __future__ import annotations

import json
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class LinkedAccountRecord:
    """Represents a single linked external/OIDC provider account."""

    provider: str
    subject: str
    display_name: str = ""
    email: str = ""
    status: str = "active"
    token_expires_at: float | None = None
    last_synced_at: float = 0.0
    scopes: tuple[str, ...] = ()

    def is_token_healthy(self, now: float | None = None, skew_seconds: float = 60.0) -> bool:
        if self.status != "active":
            return False
        if self.token_expires_at is None:
            return True
        ts = time.time() if now is None else now
        return self.token_expires_at > (ts + skew_seconds)

    def to_dict(self) -> dict[str, Any]:
        raw = asdict(self)
        raw["scopes"] = list(self.scopes)
        return raw

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> LinkedAccountRecord:
        exp = data.get("token_expires_at")
        return cls(
            provider=str(data.get("provider") or "").strip(),
            subject=str(data.get("subject") or "").strip(),
            display_name=str(data.get("display_name") or ""),
            email=str(data.get("email") or ""),
            status=str(data.get("status") or "active"),
            token_expires_at=float(exp) if exp is not None else None,
            last_synced_at=float(data.get("last_synced_at") or 0.0),
            scopes=tuple(str(s) for s in (data.get("scopes") or ())),
        )


@dataclass(frozen=True)
class OidcAccountSyncState:
    """Aggregate sync health snapshot suitable for HA sensors & REST APIs."""

    linked_count: int
    healthy_count: int
    expired_providers: tuple[str, ...] = ()
    last_sync_at: float = 0.0
    accounts: tuple[LinkedAccountRecord, ...] = field(default_factory=tuple)

    def to_dict(self) -> dict[str, Any]:
        return {
            "linked_count": self.linked_count,
            "healthy_count": self.healthy_count,
            "expired_providers": list(self.expired_providers),
            "last_sync_at": self.last_sync_at,
            "token_health": "ok" if not self.expired_providers else "expiring",
            "accounts": [acc.to_dict() for acc in self.accounts],
        }


class OidcAccountSyncStore:
    """JSON-backed store tracking linked OIDC providers and sync health."""

    def __init__(self, path: Path) -> None:
        self._path = path
        self._records: dict[str, LinkedAccountRecord] = {}
        self._load()

    def _load(self) -> None:
        if not self._path.is_file():
            return
        try:
            payload = json.loads(self._path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return
        if not isinstance(payload, dict):
            return
        for row in payload.get("accounts") or []:
            if isinstance(row, dict) and row.get("provider"):
                rec = LinkedAccountRecord.from_dict(row)
                if rec.provider:
                    self._records[rec.provider] = rec

    def _save(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        payload = {"accounts": [r.to_dict() for r in sorted(self._records.values(), key=lambda x: x.provider)]}
        tmp = self._path.with_suffix(".tmp")
        tmp.write_text(json.dumps(payload, indent=2, sort_keys=True), encoding="utf-8")
        tmp.replace(self._path)

    def upsert(self, record: LinkedAccountRecord) -> LinkedAccountRecord:
        if not record.provider.strip():
            raise ValueError("provider must not be blank")
        ts = record.last_synced_at or time.time()
        stored = LinkedAccountRecord(
            provider=record.provider.strip().lower(),
            subject=record.subject.strip(),
            display_name=record.display_name,
            email=record.email,
            status=record.status,
            token_expires_at=record.token_expires_at,
            last_synced_at=ts,
            scopes=record.scopes,
        )
        self._records[stored.provider] = stored
        self._save()
        return stored

    def unlink(self, provider: str) -> bool:
        removed = self._records.pop(provider.strip().lower(), None)
        if removed is None:
            return False
        self._save()
        return True

    def list_accounts(self) -> list[LinkedAccountRecord]:
        return sorted(self._records.values(), key=lambda x: x.provider)

    def get_state(self, now: float | None = None) -> OidcAccountSyncState:
        ts = time.time() if now is None else now
        accounts = tuple(self.list_accounts())
        healthy = [a for a in accounts if a.is_token_healthy(now=ts)]
        expired = tuple(a.provider for a in accounts if not a.is_token_healthy(now=ts))
        last_sync = max((a.last_synced_at for a in accounts), default=0.0)
        return OidcAccountSyncState(
            linked_count=len(accounts),
            healthy_count=len(healthy),
            expired_providers=expired,
            last_sync_at=last_sync,
            accounts=accounts,
        )
