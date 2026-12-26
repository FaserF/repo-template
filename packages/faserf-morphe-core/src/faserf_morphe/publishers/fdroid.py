"""AutoMorph catalog.json and F-Droid index-v2.json generators."""

from __future__ import annotations

import json
import os
import tempfile
import time
from collections.abc import Mapping
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from faserf_morphe.models import BuildManifestEntry


@dataclass(frozen=True)
class FDroidRepoConfig:
    """Repository metadata used to populate F-Droid index-v2.json headers."""

    name: str
    address: str
    description: str = "Private patched APK repository"
    icon: str = ""
    locale: str = "en-US"
    mirrors: tuple[str, ...] = ()
    categories: dict[str, dict[str, dict[str, str]]] = field(default_factory=dict)
    timestamp_ms: int | None = None


def _resolve_download_url(entry: BuildManifestEntry, base_url: str) -> str:
    if entry.download_url:
        return entry.download_url
    cleaned = base_url.rstrip("/")
    if cleaned and entry.apk:
        return f"{cleaned}/{entry.apk}"
    return entry.apk


def generate_automorph_catalog(
    entries: Mapping[str, BuildManifestEntry],
    *,
    base_url: str = "",
    repo_name: str = "AutoMorph Catalog",
    updated_at_ms: int | None = None,
) -> dict[str, Any]:
    """Generate an AutoMorph-compatible ``catalog.json`` dictionary."""
    timestamp = int(time.time() * 1000) if updated_at_ms is None else updated_at_ms
    apps: list[dict[str, Any]] = []

    for key in sorted(entries):
        entry = entries[key]
        if not entry.apk:
            continue
        download_url = _resolve_download_url(entry, base_url)
        apps.append(
            {
                "id": entry.key,
                "app_id": entry.app_name,
                "app_name": entry.app_name,
                "name": entry.app_name,
                "package_name": entry.package_name,
                "source": entry.source,
                "arch": entry.arch,
                "apk": entry.apk,
                "version": entry.built_version,
                "version_code": entry.version_code,
                "sha256": entry.sha256,
                "size": entry.size,
                "url": download_url,
                "download_url": download_url,
                "icon_url": entry.icon_url,
            }
        )

    return {
        "schema_version": 1,
        "name": repo_name,
        "updated_at": timestamp,
        "apps": apps,
    }


def generate_fdroid_index_v2(
    entries: Mapping[str, BuildManifestEntry],
    repo_config: FDroidRepoConfig,
    *,
    base_url: str = "",
) -> dict[str, Any]:
    """Generate an F-Droid ``index-v2.json`` document from build manifest entries."""
    now_ms = int(time.time() * 1000) if repo_config.timestamp_ms is None else repo_config.timestamp_ms
    locale = repo_config.locale

    repo_header: dict[str, Any] = {
        "name": {locale: repo_config.name},
        "description": {locale: repo_config.description},
        "address": repo_config.address,
        "timestamp": now_ms,
        "categories": repo_config.categories or {"patched": {"name": {locale: "Patched"}}},
    }
    if repo_config.mirrors:
        repo_header["mirrors"] = [{"url": mirror} for mirror in repo_config.mirrors]
    if repo_config.icon:
        repo_header["icon"] = {locale: {"name": repo_config.icon}}

    packages: dict[str, dict[str, Any]] = {}
    for key in sorted(entries):
        entry = entries[key]
        if not entry.apk:
            continue
        pkg_id = entry.package_name or f"local.{entry.app_name}"
        added_ms = entry.added_ms or now_ms
        version_key = entry.sha256 or f"{pkg_id}-{entry.built_version or '0'}-{entry.arch}"

        pkg_obj = packages.get(pkg_id)
        if pkg_obj is None:
            metadata: dict[str, Any] = {
                "added": added_ms,
                "lastUpdated": added_ms,
                "categories": ["patched"],
                "name": {locale: entry.app_name},
                "summary": {locale: f"Patched via {entry.source}"},
            }
            if entry.icon_url:
                metadata["icon"] = {locale: {"name": entry.icon_url}}
            pkg_obj = {"metadata": metadata, "versions": {}}
            packages[pkg_id] = pkg_obj
        else:
            metadata = pkg_obj["metadata"]
            metadata["added"] = min(int(metadata["added"]), added_ms)
            metadata["lastUpdated"] = max(int(metadata["lastUpdated"]), added_ms)

        manifest_block: dict[str, Any] = {
            "versionName": entry.built_version or "0.0.0",
            "versionCode": int(entry.version_code or 0),
        }
        if entry.arch and entry.arch != "universal":
            manifest_block["nativecode"] = [entry.arch]

        pkg_obj["versions"][version_key] = {
            "added": added_ms,
            "file": {
                "name": _resolve_download_url(entry, base_url),
                "sha256": entry.sha256,
                "size": int(entry.size or 0),
            },
            "manifest": manifest_block,
        }

    return {"repo": repo_header, "packages": packages}


def write_json_atomic(path: Path, payload: Mapping[str, Any]) -> None:
    """Atomically write a UTF-8 JSON document to ``path``."""
    path.parent.mkdir(parents=True, exist_ok=True)
    encoded = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"
    fd, tmp_name = tempfile.mkstemp(dir=path.parent, prefix=".json-", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(encoded)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise
