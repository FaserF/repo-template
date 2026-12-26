"""GitHub Releases and upstream APK downloader with atomic SHA-256 verification."""

from __future__ import annotations

import fnmatch
import hashlib
import os
import re
import tempfile
from collections.abc import Callable, Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

_REPO_SLUG_RE = re.compile(r"^[A-Za-z0-9_.\-]+/[A-Za-z0-9_.\-]+$")
_SHA256_HEX_RE = re.compile(r"^[0-9a-fA-F]{64}$")
_CHUNK_SIZE = 1024 * 256
_DEFAULT_USER_AGENT = "faserf-morphe-core/0.1"
_CF_BLOCK_STATUSES = frozenset({403, 429, 503})
_CF_BODY_MARKERS = (
    "__cf_chl", "cf-browser-verification", "just a moment...",
    "attention required! | cloudflare", "enable javascript and cookies to continue",
    "checking your browser before accessing",
)

MirrorHook = Callable[[str], str]


class DownloadError(RuntimeError):
    """Raised when downloading or verifying a release asset or APK fails."""


class MirrorBlockedError(DownloadError):
    """Raised when a mirror or CDN blocks automated access (e.g. Cloudflare)."""


@dataclass(frozen=True)
class DownloadedAsset:
    """Verified downloaded file metadata returned by downloader helpers."""

    path: Path
    name: str
    version: str
    sha256: str
    size: int
    url: str
    repo: str = ""


def _default_http_session() -> Any:
    try:
        import requests
    except ImportError as exc:
        raise DownloadError("requests required; install faserf-morphe-core[http]") from exc
    return requests.Session()


def _validate_http_url(url: str) -> str:
    cleaned = (url or "").strip()
    parsed = urlparse(cleaned)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise DownloadError(f"Unsupported or invalid download URL: {url!r}")
    return cleaned


def _normalize_sha256(value: str) -> str:
    cleaned = (value or "").strip()
    if cleaned.lower().startswith("sha256:"):
        cleaned = cleaned.split(":", 1)[1].strip()
    if cleaned and not _SHA256_HEX_RE.match(cleaned):
        raise DownloadError(f"Invalid SHA-256 digest format: {value!r}")
    return cleaned.lower()


def _header_get(headers: Mapping[str, Any] | None, name: str) -> str:
    target = name.lower()
    for key, val in (headers or {}).items():
        if str(key).lower() == target:
            return str(val or "")
    return ""


def is_cloudflare_blocked(
    status_code: int,
    headers: Mapping[str, Any] | None = None,
    body_snippet: str = "",
) -> bool:
    """Return True when HTTP response signals Cloudflare/bot challenge blocking."""
    if "challenge" in _header_get(headers, "cf-mitigated").lower():
        return True
    lowered = (body_snippet or "").lower()
    if any(marker in lowered for marker in _CF_BODY_MARKERS):
        return True
    if status_code in _CF_BLOCK_STATUSES:
        return "cloudflare" in _header_get(headers, "server").lower() or bool(
            _header_get(headers, "cf-ray")
        )
    return False


def _read_body_snippet(response: Any, limit: int = 4096) -> str:
    text = getattr(response, "text", None)
    if isinstance(text, str):
        return text[:limit]
    content = getattr(response, "content", None)
    if isinstance(content, (bytes, bytearray)):
        return bytes(content[:limit]).decode("utf-8", errors="ignore")
    return ""


def _iter_response_chunks(response: Any, chunk_size: int = _CHUNK_SIZE) -> Any:
    iter_content = getattr(response, "iter_content", None)
    if callable(iter_content):
        return iter_content(chunk_size=chunk_size)
    content = getattr(response, "content", b"")
    if isinstance(content, (bytes, bytearray)):
        return (bytes(content[i : i + chunk_size]) for i in range(0, len(content), chunk_size))
    raise DownloadError("HTTP response exposes neither iter_content() nor bytes content")


def fetch_github_release_metadata(
    repo: str,
    *,
    tag: str = "latest",
    token: str = "",
    http_session: Any = None,
    timeout: int = 30,
) -> dict[str, Any]:
    """Fetch GitHub release JSON metadata for ``owner/repo`` and ``tag``."""
    slug = (repo or "").strip()
    if not _REPO_SLUG_RE.match(slug):
        raise DownloadError(f"Invalid GitHub repository slug: {repo!r}")
    clean_tag = (tag or "latest").strip()
    suffix = "latest" if clean_tag == "latest" else f"tags/{clean_tag}"
    url = f"https://api.github.com/repos/{slug}/releases/{suffix}"
    headers = {"Accept": "application/vnd.github+json", "User-Agent": _DEFAULT_USER_AGENT}
    if token:
        headers["Authorization"] = f"Bearer {token}"

    session = http_session if http_session is not None else _default_http_session()
    try:
        response = session.get(url, headers=headers, timeout=timeout)
    except Exception as exc:
        raise DownloadError(f"GitHub release request failed for {slug}: {exc}") from exc

    status = int(getattr(response, "status_code", 0) or 0)
    resp_headers = getattr(response, "headers", None) or {}
    if status != 200:
        if is_cloudflare_blocked(status, resp_headers, _read_body_snippet(response)):
            raise MirrorBlockedError(f"GitHub release API blocked for {slug} (HTTP {status})")
        raise DownloadError(f"GitHub release API returned HTTP {status} for {slug} ({clean_tag})")
    try:
        payload = response.json()
    except Exception as exc:
        raise DownloadError(f"Invalid JSON from GitHub release API for {slug}") from exc
    if not isinstance(payload, dict):
        raise DownloadError(f"Unexpected GitHub release payload type for {slug}")
    return payload


def select_release_asset(release_data: Mapping[str, Any], asset_glob: str) -> dict[str, Any]:
    """Select the first release asset matching ``asset_glob`` (sorted by name)."""
    pattern = (asset_glob or "").strip().lower()
    if not pattern:
        raise DownloadError("Asset glob pattern must not be empty")
    assets = release_data.get("assets")
    if not isinstance(assets, list):
        raise DownloadError("Release metadata does not contain an assets list")
    matches = sorted(
        (
            a
            for a in assets
            if isinstance(a, dict)
            and isinstance(a.get("name"), str)
            and fnmatch.fnmatchcase(a["name"].lower(), pattern)
            and a.get("browser_download_url")
        ),
        key=lambda item: str(item["name"]),
    )
    if not matches:
        names = [str(a.get("name", "")) for a in assets if isinstance(a, dict)]
        raise DownloadError(f"No release asset matching {asset_glob!r} (available: {names})")
    return matches[0]


def extract_expected_sha256(asset_data: Mapping[str, Any]) -> str:
    """Extract normalized SHA-256 digest from a GitHub release asset object."""
    digest = asset_data.get("digest")
    return _normalize_sha256(digest) if isinstance(digest, str) and digest.strip() else ""


def download_file_atomic(
    url: str,
    dest_path: Path,
    *,
    expected_sha256: str = "",
    headers: Mapping[str, str] | None = None,
    http_session: Any = None,
    timeout: int = 120,
    reject_html: bool = True,
) -> tuple[str, int]:
    """Atomically download ``url`` to ``dest_path`` and verify optional SHA-256."""
    safe_url = _validate_http_url(url)
    target_digest = _normalize_sha256(expected_sha256)
    req_headers = {"User-Agent": _DEFAULT_USER_AGENT, **(headers or {})}
    session = http_session if http_session is not None else _default_http_session()
    try:
        response = session.get(safe_url, headers=req_headers, stream=True, timeout=timeout)
    except Exception as exc:
        raise DownloadError(f"Download request failed for {safe_url}: {exc}") from exc

    status = int(getattr(response, "status_code", 0) or 0)
    resp_headers = getattr(response, "headers", None) or {}
    if status != 200:
        if is_cloudflare_blocked(status, resp_headers, _read_body_snippet(response)):
            raise MirrorBlockedError(f"Download blocked by Cloudflare/bot protection (HTTP {status}) at {safe_url}")
        raise DownloadError(f"Download failed with HTTP {status} for {safe_url}")
    if reject_html and "text/html" in _header_get(resp_headers, "content-type").lower():
        if is_cloudflare_blocked(status, resp_headers, _read_body_snippet(response)):
            raise MirrorBlockedError(f"Cloudflare HTML challenge returned instead of binary at {safe_url}")
        raise DownloadError(f"Mirror returned HTML page instead of binary artifact at {safe_url}")

    dest_path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=dest_path.parent, prefix=".dl-", suffix=".tmp")
    tmp_path = Path(tmp_name)
    hasher = hashlib.sha256()
    total_bytes = 0
    try:
        with os.fdopen(fd, "wb") as handle:
            for chunk in _iter_response_chunks(response):
                if not chunk:
                    continue
                handle.write(chunk)
                hasher.update(chunk)
                total_bytes += len(chunk)
        if total_bytes == 0:
            raise DownloadError(f"Downloaded file is empty: {safe_url}")
        actual = hasher.hexdigest()
        if target_digest and actual != target_digest:
            raise DownloadError(f"SHA-256 mismatch for {dest_path.name}: expected {target_digest}, got {actual}")
        os.replace(tmp_path, dest_path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise
    return actual, total_bytes


def download_github_release_asset(
    repo: str,
    asset_glob: str,
    dest_dir: Path,
    *,
    tag: str = "latest",
    token: str = "",
    expected_sha256: str = "",
    http_session: Any = None,
    timeout: int = 120,
) -> DownloadedAsset:
    """Fetch metadata for ``repo`` release, match ``asset_glob``, and download atomically."""
    release = fetch_github_release_metadata(repo, tag=tag, token=token, http_session=http_session, timeout=min(timeout, 60))
    asset = select_release_asset(release, asset_glob)
    asset_name = str(asset["name"])
    download_url = str(asset["browser_download_url"])
    headers = {"Accept": "application/octet-stream"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    dest_path = dest_dir / asset_name
    sha256, size = download_file_atomic(
        download_url,
        dest_path,
        expected_sha256=expected_sha256 or extract_expected_sha256(asset),
        headers=headers,
        http_session=http_session,
        timeout=timeout,
    )
    return DownloadedAsset(dest_path, asset_name, str(release.get("tag_name") or "").strip(), sha256, size, download_url, repo)


def download_upstream_apk(
    url: str,
    dest_path: Path,
    *,
    version: str = "",
    expected_sha256: str = "",
    headers: Mapping[str, str] | None = None,
    mirror_hook: MirrorHook | None = None,
    http_session: Any = None,
    timeout: int = 180,
) -> DownloadedAsset:
    """Download an upstream APK from an explicit URL or via ``mirror_hook``."""
    resolved_url = mirror_hook(url) if mirror_hook is not None else url
    if not resolved_url or not resolved_url.strip():
        raise DownloadError("No upstream APK URL provided and mirror hook returned empty")
    sha256, size = download_file_atomic(
        resolved_url, dest_path, expected_sha256=expected_sha256, headers=headers, http_session=http_session, timeout=timeout
    )
    return DownloadedAsset(dest_path, dest_path.name, version, sha256, size, resolved_url)
