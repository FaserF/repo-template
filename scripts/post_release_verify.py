#!/usr/bin/env python3
"""Post-release artifact integrity check and HMAC-signed Hermes webhook notifier."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from io import BytesIO
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

USER_AGENT = (
    "faserf-post-release-verify/7.0.0 (+https://github.com/FaserF/repo-template)"
)


def _download(url: str, token: str = "", timeout: int = 45) -> bytes:
    headers = {"User-Agent": USER_AGENT, "Accept": "application/octet-stream"}
    parsed = urllib.parse.urlparse(url)
    if token and parsed.scheme == "https" and (parsed.hostname or "").lower() == "api.github.com":
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def _download_release_asset(
    repo: str, tag: str, asset_name: str, token: str = "", timeout: int = 45
) -> bytes:
    url = f"https://github.com/{repo}/releases/download/{tag}/{asset_name}"
    try:
        return _download(url, token=token, timeout=timeout)
    except urllib.error.HTTPError as exc:
        if exc.code != 404 or not token:
            raise
    api_url = f"https://api.github.com/repos/{repo}/releases/tags/{tag}"
    req = urllib.request.Request(
        api_url,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        release_data = json.loads(resp.read().decode("utf-8"))
    for asset in release_data.get("assets") or []:
        if asset.get("name") == asset_name and asset.get("url"):
            return _download(str(asset["url"]), token=token, timeout=timeout)
    raise urllib.error.HTTPError(url, 404, f"Asset {asset_name} not found", req.headers, None)


def emit_release_webhook(
    event_type: str,
    payload: dict[str, Any],
    webhook_url: str,
    webhook_secret: str = "",
) -> bool:
    """Send HMAC-SHA256 signed release notification to Hermes webhook gateway."""
    if not webhook_url:
        return False
    body = json.dumps({"type": event_type, **payload}).encode("utf-8")
    headers = {"Content-Type": "application/json", "User-Agent": USER_AGENT}
    if webhook_secret:
        sig = hmac.new(webhook_secret.encode("utf-8"), body, hashlib.sha256).hexdigest()
        headers["X-Hub-Signature-256"] = f"sha256={sig}"
    req = urllib.request.Request(webhook_url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            print(f"Release webhook sent ({event_type}, HTTP {resp.status}).")
            return resp.status < 300
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::Release webhook delivery failed: {exc}")
        return False


def verify_hacs_zip(repo_root: Path, repo: str, tag: str, token: str = "") -> list[str]:
    """Verify published HACS zip downloads cleanly and carries matching manifest version."""
    hacs_path = repo_root / "hacs.json"
    if not hacs_path.is_file():
        return []
    hacs_cfg = json.loads(hacs_path.read_text(encoding="utf-8-sig"))
    if not hacs_cfg.get("zip_release"):
        return []
    manifests = sorted(repo_root.glob("custom_components/*/manifest.json"))
    if not manifests:
        return [
            "hacs.json enables zip_release but no custom_components/*/manifest.json found"
        ]
    manifest_data = json.loads(manifests[0].read_text(encoding="utf-8-sig"))
    domain = manifest_data.get("domain", manifests[0].parent.name)
    zip_name = hacs_cfg.get("filename") or f"{domain}.zip"
    expected_ver = tag.lstrip("vV")
    url = f"https://github.com/{repo}/releases/download/{tag}/{zip_name}"
    try:
        raw = _download_release_asset(repo, tag, zip_name, token=token)
        with zipfile.ZipFile(BytesIO(raw)) as zf:
            if "manifest.json" not in zf.namelist():
                return [f"Published HACS zip {zip_name} missing root manifest.json"]
            zip_manifest = json.loads(zf.read("manifest.json").decode("utf-8-sig"))
            actual_ver = str(zip_manifest.get("version", "")).lstrip("vV")
            if expected_ver and actual_ver and actual_ver != expected_ver:
                return [
                    f"HACS zip manifest version {actual_ver} != release {expected_ver}"
                ]
    except (
        urllib.error.URLError,
        zipfile.BadZipFile,
        OSError,
        json.JSONDecodeError,
    ) as exc:
        return [f"Failed verifying HACS zip {url}: {exc}"]
    print(f"Verified HACS zip: {zip_name} (v{expected_ver})")
    return []


def verify_jellyfin_manifest(repo_root: Path, token: str = "") -> list[str]:
    """Verify published Jellyfin zip URL downloads and matches manifest.json MD5 checksum."""
    manifest_path = repo_root / "manifest.json"
    meta_path = repo_root / "meta.json"
    if not (
        manifest_path.is_file() and meta_path.is_file() and any(repo_root.glob("*.sln"))
    ):
        return []
    meta = json.loads(meta_path.read_text(encoding="utf-8-sig"))
    manifest = json.loads(manifest_path.read_text(encoding="utf-8-sig"))
    guid = str(meta.get("guid", "")).lower()
    for entry in manifest:
        if str(entry.get("guid", "")).lower() != guid:
            continue
        versions = entry.get("versions") or []
        if not versions:
            return ["manifest.json entry has no versions"]
        latest = versions[0]
        src_url = str(latest.get("sourceUrl", ""))
        expected_md5 = str(latest.get("checksum", "")).lower()
        if not src_url or not expected_md5:
            return ["manifest.json latest version missing sourceUrl or checksum"]
        try:
            raw = _download(src_url, token=token)
        except (urllib.error.URLError, OSError) as exc:
            return [f"Failed downloading Jellyfin release asset {src_url}: {exc}"]
        actual_md5 = hashlib.md5(raw, usedforsecurity=False).hexdigest().lower()
        if actual_md5 != expected_md5:
            return [
                f"Jellyfin MD5 mismatch: manifest={expected_md5}, asset={actual_md5}"
            ]
        print(f"Verified Jellyfin asset checksum: {src_url} ({actual_md5})")
        return []
    return [f"No manifest.json entry matched meta.json guid={guid}"]


def verify_demo_url(demo_url: str) -> list[str]:
    """Smoke-check optional live demo URL and demo-manifest.json."""
    if not demo_url:
        return []
    base = demo_url.rstrip("/")
    errors: list[str] = []
    for target in (f"{base}/", f"{base}/demo-manifest.json"):
        req = urllib.request.Request(target, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                if resp.status >= 400:
                    errors.append(f"Demo endpoint {target} returned HTTP {resp.status}")
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            errors.append(f"Failed verifying demo endpoint {target}: {exc}")
    if not errors:
        print(f"Verified live demo URL: {base}/")
    return errors


def main() -> int:
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    tag = os.environ.get("RELEASE_TAG", "")
    version = os.environ.get("RELEASE_VERSION", tag.lstrip("vV"))
    token = os.environ.get("GH_TOKEN", "")
    webhook_url = os.environ.get("HERMES_WEBHOOK_URL", "").strip()
    webhook_secret = os.environ.get("HERMES_WEBHOOK_SECRET", "").strip()
    demo_url = os.environ.get("DEMO_URL", "").strip()
    skip_gates = os.environ.get("SKIP_GATES", "false").lower() == "true"

    root = Path.cwd()
    errors: list[str] = []
    if repo and tag:
        errors.extend(verify_hacs_zip(root, repo, tag, token=token))
        errors.extend(verify_jellyfin_manifest(root, token=token))
    if demo_url:
        errors.extend(verify_demo_url(demo_url))

    ok = not errors
    emit_release_webhook(
        "release_verified" if ok else "release_verification_failed",
        {
            "repo": repo,
            "tag": tag,
            "version": version,
            "skip_gates": skip_gates,
            "errors": errors[:10],
            "html_url": f"https://github.com/{repo}/releases/tag/{tag}"
            if repo and tag
            else "",
        },
        webhook_url,
        webhook_secret,
    )
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write(
                f"### Post-Release Verification (`{tag}`): `{'PASS' if ok else 'FAIL'}`\n"
            )
            if skip_gates:
                fh.write(
                    "> [!WARNING]\n> Emergency `skip_gates=true` override was used for this release.\n"
                )
            for err in errors:
                fh.write(f"- ❌ {err}\n")
            fh.write("\n")
    if errors:
        for err in errors:
            print(f"::error::{err}")
        return 1
    print(f"Post-release verification passed for {repo}@{tag}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
