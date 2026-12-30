#!/usr/bin/env python3
"""Generate static data, F-Droid v2 feed, Obtainium config, and HTML report for AutoMorph Portal.

Strictly generic and safe for public template repositories (no hardcoded domains or tokens).
"""

from __future__ import annotations

import argparse
import html
import json
import os
import re
import urllib.error
import urllib.request
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

DEFAULT_PACKAGE_MAP: dict[str, str] = {
    "youtube": "app.morphe.android.youtube",
    "youtube-music": "app.morphe.android.apps.youtube.music",
    "reddit": "com.reddit.frontpage",
    "soundcloud": "com.soundcloud.android",
    "google-photos": "app.morphe.android.apps.photos",
}

_KNOWN_ARCHES = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")
_APK_VER_RE = re.compile(r"-v(\d+\.\d[\w.+\-() ]*)$")


def _parse_apk_filename(apk_name: str) -> dict[str, str]:
    """Parse ``<app>-<arch>-<source>-v<version>.apk`` into structured metadata."""
    stem = apk_name[:-4] if apk_name.lower().endswith(".apk") else apk_name
    ver_match = _APK_VER_RE.search(stem)
    version = ver_match.group(1).strip() if ver_match else ""
    prefix = stem[: ver_match.start()] if ver_match else stem
    for arch in _KNOWN_ARCHES:
        token = f"-{arch}-"
        idx = prefix.lower().find(token)
        if idx > 0:
            app_name = prefix[:idx].strip("-")
            source = prefix[idx + len(token) :].strip("-")
            return {
                "app_name": app_name,
                "arch": arch,
                "source": source,
                "version": version,
            }
    return {"app_name": prefix, "arch": "universal", "source": "", "version": version}


def _resolve_package_name(
    app_name: str,
    explicit: str = "",
    patch_pkg_map: dict[str, str] | None = None,
) -> str:
    clean = explicit.strip()
    if clean:
        return clean
    key = app_name.strip().lower()
    if patch_pkg_map and patch_pkg_map.get(key):
        return patch_pkg_map[key]
    return DEFAULT_PACKAGE_MAP.get(key, f"automorph.{key.replace('-', '_')}")


def _load_json(path: Path, default: Any) -> Any:
    if not path.is_file():
        return default
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return default


def _safe_apk_name(name: str) -> bool:
    if not name or "/" in name or "\\" in name or ".." in name:
        return False
    return name.lower().endswith(".apk")


def _fetch_release_manifest(
    repo: str, tag: str, token: str
) -> tuple[dict[str, Any], dict[str, dict[str, Any]]]:
    """Fetch manifest.json and asset metadata from GitHub Releases if token & repo are available."""
    if not repo or not token:
        return {}, {}
    url = f"https://api.github.com/repos/{repo}/releases/tags/{tag}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "generate-morphe-portal/1.0",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            rel = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, ValueError):
        return {}, {}

    assets_by_name: dict[str, dict[str, Any]] = {}
    manifest_url = ""
    for asset in rel.get("assets") or []:
        name = str(asset.get("name") or "")
        if not name:
            continue
        assets_by_name[name] = {
            "size": int(asset.get("size") or 0),
            "updated_at": str(asset.get("updated_at") or ""),
            "digest": str(asset.get("digest") or ""),
        }
        if name == "manifest.json":
            manifest_url = str(asset.get("url") or "")

    manifest_data: dict[str, Any] = {}
    if manifest_url:
        m_req = urllib.request.Request(
            manifest_url,
            headers={
                "Authorization": f"Bearer {token}",
                "Accept": "application/octet-stream",
                "User-Agent": "generate-morphe-portal/1.0",
            },
        )
        try:
            with urllib.request.urlopen(m_req, timeout=30) as m_resp:
                manifest_data = json.loads(m_resp.read().decode("utf-8"))
        except (urllib.error.URLError, ValueError):
            manifest_data = {}
    return manifest_data, assets_by_name


def _build_fdroid_index(
    files: list[dict[str, Any]],
    repo_slug: str,
    live_url: str,
    timestamp_ms: int,
) -> dict[str, Any]:
    base = live_url.rstrip("/")
    packages: dict[str, Any] = {}
    for item in files:
        apk = item["apk"]
        app_name = item["app_name"]
        pkg_id = (
            item.get("package_name")
            or f"automorph.{app_name.replace('-', '_').lower()}"
        )
        version = item.get("version") or "0.0.0"
        version_code = max(1, int(item.get("version_code") or 1))
        dl_path = f"/api/download/{apk}"
        dl_url = f"{base}{dl_path}" if base else dl_path
        packages[pkg_id] = {
            "metadata": {
                "name": {"en-US": app_name.replace("-", " ").title()},
                "summary": {
                    "en-US": f"Patched {app_name} ({item['arch']}) from {item['source']}"
                },
                "added": timestamp_ms,
                "lastUpdated": timestamp_ms,
            },
            "versions": {
                version: {
                    "added": timestamp_ms,
                    "file": {
                        "name": dl_url,
                        "sha256": item.get("sha256", ""),
                        "size": item.get("size", 0),
                    },
                    "manifest": {
                        "packageName": pkg_id,
                        "versionName": version,
                        "versionCode": version_code,
                        "nativecode": [item["arch"]],
                    },
                }
            },
        }

    return {
        "repo": {
            "name": {"en-US": f"{repo_slug or 'AutoMorph'} Patched APKs"},
            "description": {"en-US": "Workflow-generated F-Droid v2 repository feed."},
            "address": f"{base}/repo" if base else "/repo",
            "timestamp": timestamp_ms,
        },
        "packages": packages,
    }


def _build_obtainium_export(
    files: list[dict[str, Any]],
    live_url: str,
) -> dict[str, Any]:
    base = live_url.rstrip("/")
    apps = []
    for item in files:
        apk = item["apk"]
        dl_path = f"/api/download/{apk}"
        apps.append(
            {
                "id": f"automorph.{item['app_name']}",
                "name": item["app_name"].replace("-", " ").title(),
                "url": f"{base}{dl_path}" if base else dl_path,
                "author": item["source"],
                "categories": ["Patched"],
                "preferredApkIndex": 0,
            }
        )
    return {"apps": apps}


def _render_report_html(
    repo_slug: str,
    generated_at: str,
    patch_list: list[dict[str, Any]],
    files: list[dict[str, Any]],
) -> str:
    rows = []
    by_app = {f["app_name"].lower(): f for f in files}
    for app in patch_list:
        name = str(app.get("app_name") or "")
        src = str(app.get("source") or "")
        entry = by_app.get(name.lower())
        ver = (
            html.escape(entry["version"])
            if entry and entry.get("version")
            else "Pending"
        )
        arch = html.escape(entry["arch"]) if entry else "—"
        apk = html.escape(entry["apk"]) if entry else "Not built yet"
        rows.append(
            f"<tr><td>{html.escape(name)}</td><td>{html.escape(src)}</td>"
            f"<td>{arch}</td><td>{ver}</td><td><code>{apk}</code></td></tr>"
        )
    table_body = (
        "\n".join(rows) or "<tr><td colspan='5'>No managed apps configured.</td></tr>"
    )
    return (
        "<!DOCTYPE html><html lang='en'><head><meta charset='utf-8'>"
        f"<title>{html.escape(repo_slug or 'AutoMorph')} Build Report</title>"
        "<style>body{font-family:system-ui,sans-serif;margin:1.5rem;color:#0f172a;background:#fff}"
        "h1{margin:0 0 .25rem}p.muted{color:#64748b;margin:0 0 1rem}"
        "table{width:100%;border-collapse:collapse;font-size:.9rem}"
        "th,td{padding:.55rem .65rem;border-bottom:1px solid #e2e8f0;text-align:left}"
        "th{background:#f8fafc;color:#475569}</style></head><body>"
        f"<h1>{html.escape(repo_slug or 'AutoMorph')} — Build Report</h1>"
        f"<p class='muted'>Generated: {html.escape(generated_at)} · "
        f"{len(patch_list)} app(s) configured · {len(files)} APK(s) published</p>"
        "<table><thead><tr><th>App</th><th>Source</th><th>Arch</th><th>Version</th><th>APK</th></tr></thead>"
        f"<tbody>{table_body}</tbody></table></body></html>\n"
    )


def generate_portal_data(
    source_dir: Path,
    out_dir: Path,
    *,
    repo_slug: str = "",
    live_url: str = "",
    release_tag: str = "latest",
    github_token: str = "",
) -> dict[str, Any]:
    patch_cfg = _load_json(source_dir / "patch-config.json", {"patch_list": []})
    patch_list = patch_cfg.get("patch_list") if isinstance(patch_cfg, dict) else []
    if not isinstance(patch_list, list):
        patch_list = []
    arch_cfg = _load_json(source_dir / "arch-config.json", [])
    if not isinstance(arch_cfg, list):
        arch_cfg = []

    patch_pkg_map: dict[str, str] = {
        str(a.get("app_name") or "").strip().lower(): str(
            a.get("package_name") or ""
        ).strip()
        for a in patch_list
        if isinstance(a, dict) and a.get("app_name") and a.get("package_name")
    }

    local_manifest = _load_json(source_dir / "manifest.json", {})
    remote_manifest, assets_by_name = _fetch_release_manifest(
        repo_slug, release_tag, github_token
    )
    manifest = remote_manifest if remote_manifest.get("entries") else local_manifest
    entries = manifest.get("entries") if isinstance(manifest, dict) else {}
    if not isinstance(entries, dict):
        entries = {}

    files: list[dict[str, Any]] = []
    seen_apks: set[str] = set()
    for entry in entries.values():
        if not isinstance(entry, dict):
            continue
        apk = str(entry.get("apk") or "").strip()
        if not _safe_apk_name(apk):
            continue
        app_name = str(entry.get("app_name") or "")
        version = str(entry.get("built_version") or entry.get("config_version") or "")
        pkg_name = _resolve_package_name(
            app_name, str(entry.get("package_name") or ""), patch_pkg_map
        )
        version_code = int(entry.get("version_code") or 0)
        asset_meta = assets_by_name.get(apk, {})
        digest = asset_meta.get("digest", "")
        sha256 = digest.removeprefix("sha256:") if digest.startswith("sha256:") else ""
        seen_apks.add(apk)
        files.append(
            {
                "app_name": app_name,
                "package_name": pkg_name,
                "source": str(entry.get("source") or ""),
                "arch": str(entry.get("arch") or "arm64-v8a"),
                "version": version,
                "version_name": version,
                "version_code": version_code,
                "apk": apk,
                "size": int(asset_meta.get("size") or 0),
                "sha256": sha256,
                "updated_at": str(asset_meta.get("updated_at") or ""),
                "download_url": f"/api/download/{apk}",
                "changelog": str(entry.get("changelog") or ""),
            }
        )

    # Reconcile release APK assets that are missing from manifest.json
    for apk_name, asset_meta in sorted(assets_by_name.items()):
        if apk_name in seen_apks or not _safe_apk_name(apk_name):
            continue
        parsed = _parse_apk_filename(apk_name)
        app_name = parsed["app_name"]
        version = parsed["version"]
        digest = asset_meta.get("digest", "")
        sha256 = digest.removeprefix("sha256:") if digest.startswith("sha256:") else ""
        files.append(
            {
                "app_name": app_name,
                "package_name": _resolve_package_name(app_name, "", patch_pkg_map),
                "source": parsed["source"],
                "arch": parsed["arch"],
                "version": version,
                "version_name": version,
                "version_code": 0,
                "apk": apk_name,
                "size": int(asset_meta.get("size") or 0),
                "sha256": sha256,
                "updated_at": str(asset_meta.get("updated_at") or ""),
                "download_url": f"/api/download/{apk_name}",
                "changelog": "",
            }
        )
    files.sort(key=lambda x: (x["app_name"].lower(), x["arch"]))

    sources = sorted(
        {str(a.get("source") or "") for a in patch_list if a.get("source")}
    )
    now = datetime.now(UTC)
    now_iso = now.isoformat().replace("+00:00", "Z")
    timestamp_ms = int(now.timestamp() * 1000)

    status = {
        "repo": repo_slug,
        "release_tag": release_tag,
        "apps": len(patch_list),
        "apks": len(files),
        "sources": len(sources),
        "updated_at": now_iso,
        "patch_list": patch_list,
        "arch_config": arch_cfg,
    }

    (out_dir / "data").mkdir(parents=True, exist_ok=True)
    (out_dir / "repo").mkdir(parents=True, exist_ok=True)
    (out_dir / "reports").mkdir(parents=True, exist_ok=True)

    (out_dir / "data" / "status.json").write_text(
        json.dumps(status, indent=2) + "\n", encoding="utf-8"
    )
    (out_dir / "data" / "files.json").write_text(
        json.dumps({"files": files, "updated_at": now_iso}, indent=2) + "\n",
        encoding="utf-8",
    )
    (out_dir / "data" / "catalog.json").write_text(
        json.dumps(
            {
                "schema_version": 1,
                "repo": repo_slug,
                "release_tag": release_tag,
                "updated_at": now_iso,
                "apps": files,
                "patch_list": patch_list,
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    (out_dir / "data" / "versions.json").write_text(
        json.dumps(
            {
                "sources": sources,
                "versions": {f["app_name"]: f["version"] for f in files},
                "updated_at": now_iso,
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    fdroid = _build_fdroid_index(files, repo_slug, live_url, timestamp_ms)
    (out_dir / "repo" / "index-v2.json").write_text(
        json.dumps(fdroid, indent=2) + "\n", encoding="utf-8"
    )
    obtainium = _build_obtainium_export(files, live_url)
    (out_dir / "obtainium.json").write_text(
        json.dumps(obtainium, indent=2) + "\n", encoding="utf-8"
    )
    (out_dir / "reports" / "latest.html").write_text(
        _render_report_html(repo_slug, now_iso, patch_list, files), encoding="utf-8"
    )
    return status


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Generate static AutoMorph portal artifacts."
    )
    parser.add_argument(
        "--source", type=Path, required=True, help="Target repo root directory"
    )
    parser.add_argument(
        "--out", type=Path, required=True, help="Portal dist output directory"
    )
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--live-url", default=os.environ.get("PORTAL_LIVE_URL", ""))
    parser.add_argument(
        "--release-tag", default=os.environ.get("RELEASE_TAG", "latest")
    )
    args = parser.parse_args()

    status = generate_portal_data(
        args.source,
        args.out,
        repo_slug=args.repo,
        live_url=args.live_url,
        release_tag=args.release_tag,
        github_token=os.environ.get("GITHUB_TOKEN", ""),
    )
    print(
        f"Generated AutoMorph portal data: apps={status['apps']} apks={status['apks']} "
        f"sources={status['sources']} out={args.out}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
