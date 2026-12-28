"""Cryptographic HMAC-SHA256 Action Receipts Ledger for autonomous mutations."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import time
import uuid
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any


def sign_receipt(secret: bytes, receipt_id: str, action: str, timestamp: float) -> str:
    msg = f"{receipt_id}:{action}:{timestamp}".encode()
    return hmac.new(secret, msg, hashlib.sha256).hexdigest()[:24]


def verify_receipt_signature(secret: bytes, receipt: dict[str, Any]) -> bool:
    try:
        expected = sign_receipt(
            secret,
            str(receipt["receipt_id"]),
            str(receipt["action"]),
            float(receipt["created_at"]),
        )
    except (KeyError, TypeError, ValueError):
        return False
    return hmac.compare_digest(str(receipt.get("signature") or ""), expected)


def read_jsonl_tail(path: str | Path, *, max_bytes: int = 131072, max_lines: int = 250) -> list[dict[str, Any]]:
    p = Path(path)
    if not p.is_file():
        return []
    try:
        size = p.stat().st_size
        with p.open("rb") as fh:
            if size > max_bytes:
                fh.seek(size - max_bytes)
                raw = fh.read().decode("utf-8", errors="ignore")
                lines = raw.splitlines()[1:]
            else:
                lines = fh.read().decode("utf-8", errors="ignore").splitlines()
    except OSError:
        return []
    records: list[dict[str, Any]] = []
    for line in lines[-max_lines:]:
        line = line.strip()
        if not line:
            continue
        try:
            obj = json.loads(line)
        except json.JSONDecodeError:
            continue
        if isinstance(obj, dict):
            records.append(obj)
    return records


RollbackFn = Callable[[dict[str, Any]], Awaitable[tuple[bool, str]]]


class ActionReceiptLedger:
    """In-memory ring buffer + JSONL ledger with HMAC-SHA256 signing and verification."""

    def __init__(self, path: str | Path, secret: bytes, *, max_memory: int = 250) -> None:
        self.path = Path(path)
        self._secret = secret
        self.max_memory = max_memory
        self._cache: list[dict[str, Any]] = []
        self._handlers: dict[str, RollbackFn] = {}

    def register_rollback_handler(self, name: str, handler: RollbackFn) -> None:
        self._handlers[name] = handler

    def sign(self, receipt_id: str, action: str, timestamp: float) -> str:
        return sign_receipt(self._secret, receipt_id, action, timestamp)

    def verify(self, receipt: dict[str, Any]) -> bool:
        return verify_receipt_signature(self._secret, receipt)

    def load(self) -> list[dict[str, Any]]:
        if self._cache:
            return self._cache
        self._cache = read_jsonl_tail(self.path, max_lines=self.max_memory)
        return self._cache

    def record(
        self,
        action: str,
        summary: str,
        *,
        actor: str = "hermes",
        parameters: dict[str, Any] | None = None,
        previous_state: dict[str, Any] | None = None,
        rollback_handler: str = "default",
    ) -> dict[str, Any]:
        now = time.time()
        receipt_id = f"rcpt_{int(now)}_{uuid.uuid4().hex[:8]}"
        receipt = {
            "receipt_id": receipt_id,
            "action": action,
            "summary": summary,
            "actor": actor,
            "parameters": parameters or {},
            "previous_state": previous_state or {},
            "rollback_handler": rollback_handler,
            "status": "applied",
            "signature": self.sign(receipt_id, action, now),
            "created_at": now,
        }
        self.load()
        self._cache.append(receipt)
        if len(self._cache) > self.max_memory:
            self._cache.pop(0)
        self.append_disk(receipt)
        return receipt

    def append_disk(self, receipt: dict[str, Any]) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.path.open("a", encoding="utf-8") as fh:
            fh.write(json.dumps(receipt, ensure_ascii=False) + "\n")

    def persist_all(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".tmp")
        with tmp.open("w", encoding="utf-8") as fh:
            for item in self._cache:
                fh.write(json.dumps(item, ensure_ascii=False) + "\n")
        os.replace(tmp, self.path)

    def find(self, receipt_id: str) -> dict[str, Any] | None:
        for item in self.load():
            if item.get("receipt_id") == receipt_id:
                return item
        return None
