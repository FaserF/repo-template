"""Standardized state export/restore backup hooks with SHA-256 integrity checks."""

from __future__ import annotations

import hashlib
import json
from collections.abc import Callable, Mapping
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

BACKUP_FORMAT_VERSION = "1.0.0"

Migrator = Callable[[dict[str, Any], str], dict[str, Any]]


def _canonical_json(data: Any) -> bytes:
    return json.dumps(
        data, sort_keys=True, separators=(",", ":"), ensure_ascii=False
    ).encode("utf-8")


def compute_checksum(data: Any) -> str:
    """Return hex SHA-256 checksum of canonical JSON representation."""
    return hashlib.sha256(_canonical_json(data)).hexdigest()


def export_state(
    service: str,
    state: Mapping[str, Any],
    *,
    schema_version: str = "1.0.0",
    metadata: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    """Wrap service state into a checksummed, versioned backup envelope."""
    payload = dict(state)
    envelope: dict[str, Any] = {
        "format_version": BACKUP_FORMAT_VERSION,
        "service": service,
        "schema_version": schema_version,
        "exported_at": datetime.now(tz=UTC).isoformat(),
        "checksum": compute_checksum(payload),
        "state": payload,
    }
    if metadata:
        envelope["metadata"] = dict(metadata)
    return envelope


def restore_state(
    envelope: Mapping[str, Any],
    *,
    expected_service: str | None = None,
    target_schema_version: str | None = None,
    migrator: Migrator | None = None,
    verify_checksum: bool = True,
) -> dict[str, Any]:
    """Validate checksum/service and optionally migrate a backup envelope's state."""
    if not isinstance(envelope, Mapping) or "state" not in envelope:
        raise ValueError("Invalid backup envelope: missing 'state' key")
    service = str(envelope.get("service") or "")
    if expected_service and service != expected_service:
        raise ValueError(
            f"Backup service mismatch: expected {expected_service!r}, got {service!r}"
        )
    state = envelope["state"]
    if not isinstance(state, dict):
        raise ValueError("Invalid backup envelope: 'state' must be a JSON object")
    if verify_checksum:
        expected_sum = str(envelope.get("checksum") or "")
        actual_sum = compute_checksum(state)
        if not expected_sum or expected_sum != actual_sum:
            raise ValueError(
                f"Backup checksum verification failed: expected {expected_sum!r}, got {actual_sum!r}"
            )
    result = dict(state)
    from_ver = str(envelope.get("schema_version") or "1.0.0")
    if target_schema_version and from_ver != target_schema_version:
        if migrator is None:
            raise ValueError(
                f"Backup schema version {from_ver!r} does not match target {target_schema_version!r} and no migrator provided"
            )
        result = migrator(result, from_ver)
    return result


def write_backup_file(path: str | Path, envelope: Mapping[str, Any]) -> Path:
    """Persist a backup envelope atomically as UTF-8 JSON."""
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(target.suffix + ".tmp")
    tmp.write_text(
        json.dumps(envelope, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    tmp.replace(target)
    return target


def read_backup_file(path: str | Path) -> dict[str, Any]:
    """Load a backup envelope from disk."""
    raw = json.loads(Path(path).read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise ValueError("Backup file root must be a JSON object")
    return raw


__all__ = [
    "BACKUP_FORMAT_VERSION",
    "Migrator",
    "compute_checksum",
    "export_state",
    "read_backup_file",
    "restore_state",
    "write_backup_file",
]
