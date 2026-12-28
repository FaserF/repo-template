"""Deterministic latest-artifact selection for backup mirroring."""

from __future__ import annotations

import fnmatch
import hashlib
import json
from collections.abc import Iterable
from dataclasses import dataclass

from faserf_backup.config import ProductSpec


@dataclass(frozen=True, slots=True)
class RemoteEntry:
    """Normalized entry from `rclone lsjson`."""

    path: str
    name: str
    size: int
    mod_time: str
    is_dir: bool


@dataclass(frozen=True, slots=True)
class SelectedArtifact:
    """The single logical backup artifact chosen to mirror."""

    mode: str
    primary_name: str
    entries: tuple[RemoteEntry, ...]
    total_bytes: int

    @property
    def entry_names(self) -> tuple[str, ...]:
        return tuple(entry.name for entry in self.entries)


def select_latest(entries: Iterable[RemoteEntry], spec: ProductSpec) -> SelectedArtifact | None:
    """Select the newest logical backup artifact matching `spec`."""
    all_entries = list(entries)
    if spec.mode == "file_pattern":
        sidecar_suffixes = tuple(spec.sidecar_suffixes)
        files = [
            entry
            for entry in all_entries
            if not entry.is_dir
            and fnmatch.fnmatchcase(entry.name, spec.pattern)
            and not (sidecar_suffixes and entry.name.endswith(sidecar_suffixes))
        ]
        if not files:
            return None
        chosen = max(files, key=lambda e: (e.mod_time, e.name))
        by_name = {entry.name: entry for entry in all_entries if not entry.is_dir}
        paired = [chosen]
        for suffix in spec.sidecar_suffixes:
            sidecar_name = f"{chosen.name}{suffix}"
            if sidecar_name in by_name:
                paired.append(by_name[sidecar_name])
        total_bytes = sum(max(0, e.size) for e in paired)
        return SelectedArtifact(
            mode=spec.mode,
            primary_name=chosen.name,
            entries=tuple(paired),
            total_bytes=total_bytes,
        )

    if spec.mode == "dated_dir":
        dirs = [
            entry
            for entry in all_entries
            if entry.is_dir and fnmatch.fnmatchcase(entry.name, spec.pattern)
        ]
        if not dirs:
            return None
        chosen = max(dirs, key=lambda e: (e.name, e.mod_time))
        return SelectedArtifact(
            mode=spec.mode,
            primary_name=chosen.name,
            entries=(chosen,),
            total_bytes=max(0, chosen.size),
        )

    if spec.mode == "snapshot_dir":
        files = sorted((e for e in all_entries if not e.is_dir), key=lambda e: e.path)
        if not files:
            return None
        total_bytes = sum(max(0, e.size) for e in files)
        return SelectedArtifact(
            mode=spec.mode,
            primary_name="__snapshot__",
            entries=tuple(files),
            total_bytes=total_bytes,
        )

    raise ValueError(f"Unsupported selection mode: {spec.mode!r}")


def artifact_fingerprint(artifact: SelectedArtifact) -> str:
    """Compute a deterministic SHA-256 fingerprint for skip-if-unchanged checks."""
    payload = [
        {
            "path": entry.path,
            "name": entry.name,
            "size": entry.size,
            "mod_time": entry.mod_time,
            "is_dir": entry.is_dir,
        }
        for entry in sorted(artifact.entries, key=lambda e: (e.path, e.name))
    ]
    raw = json.dumps({"mode": artifact.mode, "entries": payload}, sort_keys=True).encode("utf-8")
    return hashlib.sha256(raw).hexdigest()
