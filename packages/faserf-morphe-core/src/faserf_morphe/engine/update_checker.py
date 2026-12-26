"""Incremental update checker and manifest persistence for patch pipelines."""

from __future__ import annotations

import json
import os
import re
import tempfile
from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from enum import StrEnum
from pathlib import Path

from faserf_morphe.models import BuildManifestEntry

_VERSION_MARKER_RE = re.compile(r"-v(\d+\.\d[\w.+\-() ]*)$")
_NUMERIC_PART_RE = re.compile(r"\d+")
_KNOWN_ARCHES = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")


class RebuildReason(StrEnum):
    """Reasons why a target artifact is scheduled for rebuild."""

    MISSING_ENTRY = "missing_entry"
    MISSING_APK = "missing_apk"
    SOURCE_CHANGED = "source_changed"
    CONFIG_VERSION_CHANGED = "config_version_changed"
    APP_VERSION_CHANGED = "app_version_changed"
    FORCED = "forced"


@dataclass(frozen=True)
class AppTargetSpec:
    """Desired build target specification."""

    app_name: str
    source: str
    arch: str = "universal"
    config_version: str = ""
    package_name: str = ""

    @property
    def key(self) -> str:
        return make_entry_key(self.app_name, self.source, self.arch)


@dataclass(frozen=True)
class RebuildPlanItem:
    """One target scheduled for rebuild with explicit diagnostic reasons."""

    target: AppTargetSpec
    reasons: tuple[RebuildReason, ...]
    previous_entry: BuildManifestEntry | None
    desired_source_sig: str
    desired_app_version: str


@dataclass(frozen=True)
class UpdatePlan:
    """Complete result of incremental update planning."""

    to_rebuild: tuple[RebuildPlanItem, ...]
    carry_over: tuple[BuildManifestEntry, ...]
    next_manifest_entries: dict[str, BuildManifestEntry] = field(default_factory=dict)

    @property
    def has_updates(self) -> bool:
        return bool(self.to_rebuild)


def make_entry_key(app_name: str, source: str, arch: str = "universal") -> str:
    """Return canonical manifest entry key ``app|source|arch``."""
    return f"{app_name}|{source}|{arch or 'universal'}"


def detect_arch_from_filename(apk_name: str, default: str = "universal") -> str:
    """Detect Android ABI token from an APK filename."""
    lowered = (apk_name or "").lower()
    for arch in _KNOWN_ARCHES:
        if arch in lowered:
            return arch
    return default


def extract_version_from_filename(apk_name: str) -> str:
    """Extract rightmost dotted version token ``-v<digits>.<digits>...`` from APK name."""
    if not apk_name:
        return ""
    stem = apk_name[:-4] if apk_name.lower().endswith(".apk") else apk_name
    matches = list(_VERSION_MARKER_RE.finditer(stem))
    if not matches:
        return ""
    return matches[-1].group(1).strip()


def compare_versions(candidate: str, current: str) -> int:
    """Compare two version strings numerically.

    Returns 1 if ``candidate > current``, -1 if ``candidate < current``, else 0.
    """
    c_parts = [int(p) for p in _NUMERIC_PART_RE.findall(candidate)]
    cur_parts = [int(p) for p in _NUMERIC_PART_RE.findall(current)]
    if not c_parts and not cur_parts:
        if candidate == current:
            return 0
        return 1 if candidate > current else -1
    max_len = max(len(c_parts), len(cur_parts))
    c_parts.extend([0] * (max_len - len(c_parts)))
    cur_parts.extend([0] * (max_len - len(cur_parts)))
    if c_parts > cur_parts:
        return 1
    if c_parts < cur_parts:
        return -1
    return 0


def load_manifest(path: Path) -> dict[str, BuildManifestEntry]:
    """Load persisted manifest.json entries keyed by ``app|source|arch``."""
    if not path.is_file():
        return {}
    raw = json.loads(path.read_text(encoding="utf-8"))
    entries_raw = raw.get("entries", raw) if isinstance(raw, dict) else {}
    if not isinstance(entries_raw, dict):
        return {}
    result: dict[str, BuildManifestEntry] = {}
    for key, value in entries_raw.items():
        if isinstance(value, dict):
            result[key] = BuildManifestEntry.from_dict(value, key_override=key)
    return result


def save_manifest(path: Path, entries: Mapping[str, BuildManifestEntry]) -> None:
    """Atomically write manifest.json encoded as UTF-8."""
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "schema_version": 1,
        "entries": {key: entry.to_dict() for key, entry in sorted(entries.items())},
    }
    encoded = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"
    fd, tmp_name = tempfile.mkstemp(dir=path.parent, prefix=".manifest-", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(encoded)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def record_successful_build(
    entries: dict[str, BuildManifestEntry],
    entry: BuildManifestEntry,
) -> dict[str, BuildManifestEntry]:
    """Return a copy of entries updated with a completed build record."""
    updated = dict(entries)
    updated[entry.key] = entry
    return updated


def plan_incremental_updates(
    targets: Sequence[AppTargetSpec],
    manifest_entries: Mapping[str, BuildManifestEntry],
    source_signatures: Mapping[str, str],
    latest_app_versions: Mapping[str, str] | None = None,
    *,
    force_full: bool = False,
    available_apks: set[str] | None = None,
) -> UpdatePlan:
    """Compare desired targets against persisted manifest entries and plan rebuilds."""
    app_versions = latest_app_versions or {}
    to_rebuild: list[RebuildPlanItem] = []
    carry_over: list[BuildManifestEntry] = []
    next_entries: dict[str, BuildManifestEntry] = {}

    for target in targets:
        key = target.key
        prev = manifest_entries.get(key)
        desired_sig = source_signatures.get(target.source, "")
        latest_ver = app_versions.get(target.app_name, "")
        reasons: list[RebuildReason] = []

        if force_full:
            reasons.append(RebuildReason.FORCED)
        if prev is None:
            reasons.append(RebuildReason.MISSING_ENTRY)
        else:
            if not prev.apk or (available_apks is not None and prev.apk not in available_apks):
                reasons.append(RebuildReason.MISSING_APK)
            if desired_sig and desired_sig != prev.source_sig:
                reasons.append(RebuildReason.SOURCE_CHANGED)
            if target.config_version and target.config_version != prev.config_version:
                reasons.append(RebuildReason.CONFIG_VERSION_CHANGED)
            elif (
                not target.config_version
                and latest_ver
                and (not prev.built_version or compare_versions(latest_ver, prev.built_version) > 0)
                and (prev.version_agnostic or not prev.version_mode)
            ):
                reasons.append(RebuildReason.APP_VERSION_CHANGED)

        if reasons:
            to_rebuild.append(
                RebuildPlanItem(
                    target=target,
                    reasons=tuple(reasons),
                    previous_entry=prev,
                    desired_source_sig=desired_sig,
                    desired_app_version=target.config_version or latest_ver,
                )
            )
            # Keep previous entry intact until a build actually completes.
            next_entries[key] = prev or BuildManifestEntry(
                key=key,
                app_name=target.app_name,
                source=target.source,
                arch=target.arch,
                config_version=target.config_version,
                package_name=target.package_name,
            )
        elif prev is not None:
            carry_over.append(prev)
            next_entries[key] = prev

    return UpdatePlan(
        to_rebuild=tuple(to_rebuild),
        carry_over=tuple(carry_over),
        next_manifest_entries=next_entries,
    )
