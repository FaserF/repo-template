"""Cross-platform GitHub Release update-manifest client for EXE/APK/companion artifacts."""

from __future__ import annotations

import fnmatch
import hashlib
import json
import urllib.error
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any


@dataclass(slots=True)
class UpdateCandidate:
    target: str
    artifact_type: str
    installed_version: str
    latest_version: str
    update_available: bool
    asset_name: str = ""
    download_url: str = ""
    release_url: str = ""
    release_summary: str = ""
    checksum_url: str = ""


def normalize_version(raw: str) -> str:
    return raw.strip().removeprefix("v").removeprefix("V")


def _version_key(raw: str) -> tuple[tuple[int, ...], int, str]:
    clean = normalize_version(raw)
    base, _, pre = clean.partition("-")
    parts = tuple(int(p) for p in base.split(".") if p.isdigit())
    # Stable release ranks higher than prerelease with the same numeric version
    return (parts or (0,), 0 if pre else 1, pre)


def is_remote_newer(current: str, remote: str) -> bool:
    if not remote.strip():
        return False
    return _version_key(remote) > _version_key(current)


def silent_install_args(installer_path: Path, mode: str = "inno_silent") -> list[str]:
    if mode == "nsis":
        return [str(installer_path), "/S"]
    if mode == "msiexec_quiet":
        return ["msiexec", "/i", str(installer_path), "/qn", "/norestart"]
    return [
        str(installer_path),
        "/VERYSILENT",
        "/SUPPRESSMSGBOXES",
        "/NORESTART",
        "/CLOSEAPPLICATIONS",
    ]


def verify_sha256(file_path: Path, expected_hex: str) -> bool:
    digest = hashlib.sha256()
    with file_path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest().lower() == expected_hex.strip().lower()


def parse_sha256sums(raw_text: str, asset_name: str) -> str:
    for line in raw_text.splitlines():
        parts = line.strip().split()
        if len(parts) >= 2 and parts[-1].lstrip("*") == asset_name:
            return parts[0]
    return ""


def select_release_asset(
    release: dict[str, Any], asset_patterns: list[str]
) -> tuple[str, str, str]:
    assets = release.get("assets") or []
    matched_name = ""
    matched_url = ""
    checksum_url = ""
    for item in assets:
        name = str(item.get("name") or "")
        url = str(item.get("browser_download_url") or "")
        if name.upper() == "SHA256SUMS.TXT":
            checksum_url = url
        if not matched_url and any(
            fnmatch.fnmatch(name, pat) for pat in asset_patterns
        ):
            matched_name = name
            matched_url = url
    return matched_name, matched_url, checksum_url


def check_github_release(
    *,
    target: str,
    repo: str,
    current_version: str,
    artifact_type: str = "windows_exe",
    asset_patterns: list[str] | None = None,
    channel: str = "stable",
    timeout: int = 15,
) -> UpdateCandidate:
    patterns = asset_patterns or (
        ["*.apk"] if artifact_type == "android_apk" else ["*-setup.exe", "*.exe"]
    )
    api = (
        f"https://api.github.com/repos/{repo}/releases?per_page=5"
        if channel == "prerelease"
        else f"https://api.github.com/repos/{repo}/releases/latest"
    )
    req = urllib.request.Request(
        api,
        headers={
            "Accept": "application/vnd.github+json",
            "User-Agent": f"faserf-updater/{target}",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = json.loads(resp.read().decode("utf-8"))
    release = raw[0] if isinstance(raw, list) and raw else raw
    if not isinstance(release, dict):
        return UpdateCandidate(target, artifact_type, current_version, "", False)
    tag = str(release.get("tag_name") or "").strip()
    asset_name, download_url, checksum_url = select_release_asset(release, patterns)
    avail = bool(download_url) and is_remote_newer(current_version, tag)
    return UpdateCandidate(
        target=target,
        artifact_type=artifact_type,
        installed_version=current_version,
        latest_version=tag,
        update_available=avail,
        asset_name=asset_name,
        download_url=download_url,
        release_url=str(release.get("html_url") or ""),
        release_summary=str(release.get("body") or "")[:400],
        checksum_url=checksum_url,
    )


def download_with_progress(
    url: str,
    dest: Path,
    *,
    on_progress: Callable[[int], None] | None = None,
    timeout: int = 60,
) -> Path:
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": "faserf-updater"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        total = int(resp.headers.get("Content-Length") or "0")
        downloaded = 0
        last_pct = -1
        with dest.open("wb") as fh:
            while True:
                chunk = resp.read(65536)
                if not chunk:
                    break
                fh.write(chunk)
                downloaded += len(chunk)
                if total > 0 and on_progress is not None:
                    pct = min(100, int((downloaded * 100) / total))
                    if pct != last_pct:
                        last_pct = pct
                        on_progress(pct)
    if on_progress is not None and last_pct < 100:
        on_progress(100)
    return dest
