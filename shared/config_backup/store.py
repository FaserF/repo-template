"""Atomic single-latest-per-device backup storage with SHA-256 deduplication."""

from __future__ import annotations

import hashlib
import json
import os
import re
import time
from pathlib import Path
from typing import Any

_SAFE_ID_RE = re.compile(r"^[a-zA-Z0-9._-]{1,64}$")
MAX_BACKUP_BYTES = 128 * 1024 * 1024


def sanitize_device_id(raw: str) -> str:
    clean = raw.strip()
    if not _SAFE_ID_RE.match(clean):
        raise ValueError(f"Invalid backup/device identifier: {raw!r}")
    return clean


def detect_archive_format(raw: bytes, filename: str = "", content_type: str = "") -> str:
    if raw.startswith(b"PK\x03\x04"):
        return "zip"
    if filename.lower().endswith(".zip") or "zip" in content_type.lower():
        return "zip"
    stripped = raw.lstrip()
    if stripped.startswith(b"{") or filename.lower().endswith(".json") or "json" in content_type.lower():
        return "json"
    return "zip"


def _atomic_write_bytes(target: Path, data: bytes) -> None:
    tmp = target.with_name(f".{target.name}.{os.getpid()}.tmp")
    tmp.write_bytes(data)
    tmp.replace(target)


class SingleLatestBackupStore:
    """Stores strictly 1 `latest` backup per `device_id` (or configurable `max_count`)."""

    def __init__(self, base_dir: Path, max_count: int = 1) -> None:
        self.base_dir = Path(base_dir)
        self.max_count = max(1, int(max_count))
        self.base_dir.mkdir(parents=True, exist_ok=True)

    def _dev_dir(self, device_id: str) -> Path:
        return self.base_dir / sanitize_device_id(device_id)

    def list_device(self, device_id: str) -> list[dict[str, Any]]:
        dev_dir = self._dev_dir(device_id)
        if not dev_dir.is_dir():
            return []
        items: list[dict[str, Any]] = []
        seen_ids: set[str] = set()
        for meta_path in sorted(dev_dir.glob("*.meta.json"), reverse=True):
            try:
                meta = json.loads(meta_path.read_text(encoding="utf-8"))
                bid = meta["backup_id"]
                fmt = meta.get("format", "zip")
                ext = "json" if fmt == "json" else "zip"
                if (dev_dir / f"{bid}.{ext}").is_file() or (dev_dir / f"{bid}.zip").is_file():
                    items.append(meta)
                    seen_ids.add(bid)
            except (OSError, ValueError, KeyError):
                continue
        for meta_path in sorted(dev_dir.glob("*.json"), reverse=True):
            if meta_path.name.endswith(".meta.json"):
                continue
            try:
                meta = json.loads(meta_path.read_text(encoding="utf-8"))
                if not isinstance(meta, dict) or "backup_id" not in meta:
                    continue
                bid = meta["backup_id"]
                if bid in seen_ids:
                    continue
                if (dev_dir / f"{bid}.zip").is_file():
                    items.append(meta)
                    seen_ids.add(bid)
            except (OSError, ValueError, KeyError):
                continue
        items.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
        return items

    def list_devices(self) -> list[dict[str, Any]]:
        if not self.base_dir.is_dir():
            return []
        out: list[dict[str, Any]] = []
        for child in sorted(self.base_dir.iterdir()):
            if not child.is_dir():
                continue
            try:
                items = self.list_device(child.name)
            except ValueError:
                continue
            if items:
                out.append(items[0])
        out.sort(key=lambda x: int(x.get("last_checked_at") or x.get("created_at") or 0), reverse=True)
        return out

    def get_latest_meta(self, device_id: str) -> dict[str, Any] | None:
        items = self.list_device(device_id)
        return items[0] if items else None

    def get_archive_path(self, device_id: str, backup_id: str | None = None) -> tuple[Path, dict[str, Any]] | None:
        dev_dir = self._dev_dir(device_id)
        if backup_id is None:
            meta = self.get_latest_meta(device_id)
            if not meta:
                return None
            bid = meta["backup_id"]
        else:
            bid = sanitize_device_id(backup_id)
            meta_path = dev_dir / f"{bid}.meta.json"
            if not meta_path.is_file():
                meta_path = dev_dir / f"{bid}.json"
            if not meta_path.is_file():
                return None
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
        ext = "json" if meta.get("format") == "json" else "zip"
        for candidate in (dev_dir / f"{bid}.{ext}", dev_dir / f"{bid}.zip", dev_dir / f"{bid}.json"):
            if candidate.is_file():
                return candidate, meta
        return None

    def save_backup(
        self,
        *,
        device_id: str,
        raw: bytes,
        platform: str = "android_tv",
        app_version: str = "",
        note: str = "",
        content_sha256: str = "",
        auto: bool = False,
        filename: str = "",
        content_type: str = "",
    ) -> dict[str, Any]:
        dev = sanitize_device_id(device_id)
        if not raw or len(raw) > MAX_BACKUP_BYTES:
            raise ValueError("Backup archive empty or exceeds size limit.")
        now = int(time.time())
        sha256 = hashlib.sha256(raw).hexdigest()
        effective_content_sha = content_sha256.strip().lower() or sha256
        fmt = detect_archive_format(raw, filename, content_type)
        dev_dir = self._dev_dir(dev)
        dev_dir.mkdir(parents=True, exist_ok=True)

        existing = self.get_latest_meta(dev)
        if existing and (
            existing.get("content_sha256") == effective_content_sha
            or existing.get("sha256") == sha256
        ):
            existing["last_checked_at"] = now
            meta_file = dev_dir / f"{existing['backup_id']}.meta.json"
            _atomic_write_bytes(meta_file, json.dumps(existing).encode("utf-8"))
            self._prune(dev_dir, dev)
            return {"ok": True, "unchanged": True, "backup": existing}

        backup_id = "latest" if self.max_count == 1 else f"{int(time.time() * 1000)}_{sha256[:8]}"
        ext = "json" if fmt == "json" else "zip"
        other_ext = "zip" if ext == "json" else "json"
        _atomic_write_bytes(dev_dir / f"{backup_id}.{ext}", raw)
        if self.max_count == 1:
            (dev_dir / f"{backup_id}.{other_ext}").unlink(missing_ok=True)
        meta = {
            "backup_id": backup_id,
            "device_id": dev,
            "platform": platform.strip() or "android_tv",
            "created_at": now,
            "last_checked_at": now,
            "size_bytes": len(raw),
            "sha256": sha256,
            "content_sha256": effective_content_sha,
            "format": fmt,
            "app_version": app_version.strip(),
            "note": note.strip()[:200],
            "auto": bool(auto),
        }
        _atomic_write_bytes(dev_dir / f"{backup_id}.meta.json", json.dumps(meta).encode("utf-8"))
        self._prune(dev_dir, dev)
        return {"ok": True, "unchanged": False, "backup": meta}

    def delete_backup(self, device_id: str, backup_id: str) -> bool:
        bid = sanitize_device_id(backup_id)
        dev_dir = self._dev_dir(device_id)
        targets = [dev_dir / f"{bid}.zip", dev_dir / f"{bid}.json", dev_dir / f"{bid}.meta.json"]
        existed = any(p.is_file() for p in targets)
        for p in targets:
            p.unlink(missing_ok=True)
        return existed

    def _prune(self, dev_dir: Path, device_id: str) -> None:
        all_items = self.list_device(device_id)
        keep_ids = {item["backup_id"] for item in all_items[: self.max_count]}
        for path in list(dev_dir.iterdir()):
            if not path.is_file() or path.name.startswith("."):
                continue
            stem = path.name[:-len(".meta.json")] if path.name.endswith(".meta.json") else path.stem
            if stem not in keep_ids:
                path.unlink(missing_ok=True)
