#!/usr/bin/env python3
"""Canonical resolver and transparent-master logo extractor for `app-identity.json`."""

from __future__ import annotations

import json
import re
from collections import deque
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

IDENTITY_FILENAME = "app-identity.json"
_SEMVER_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)")


def derive_version_code(version: str) -> int:
    """Derive monotonically increasing Android versionCode from SemVer (`major*100000 + minor*1000 + patch`)."""
    match = _SEMVER_RE.match(str(version or "").strip())
    if not match:
        return 0
    major, minor, patch = int(match.group(1)), int(match.group(2)), int(match.group(3))
    return major * 100_000 + minor * 1_000 + patch


def load_raw_identity(repo_root: Path) -> dict[str, Any]:
    """Load raw JSON mapping from `<repo_root>/app-identity.json`."""
    path = Path(repo_root) / IDENTITY_FILENAME
    if not path.is_file():
        raise FileNotFoundError(f"Missing {IDENTITY_FILENAME} at {path}")
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"{IDENTITY_FILENAME} must contain a JSON object")
    return data


def _normalize_url_trailing_slash(url: str) -> str:
    clean = str(url or "").strip()
    if not clean:
        return ""
    return clean if clean.endswith("/") else f"{clean}/"


def _normalize_domain(raw_domain: str) -> str:
    clean = str(raw_domain or "").strip()
    clean = re.sub(r"^https?://", "", clean, flags=re.IGNORECASE)
    return clean.strip("/")


def _normalize_base_path(raw_base: str) -> str:
    clean = str(raw_base or "").strip()
    if not clean or clean == "/":
        return "/"
    return f"/{clean.strip('/')}"


def resolve_identity(repo_root: Path) -> dict[str, Any]:
    """Resolve `app-identity.json` with auto-derived repo, Pages, GHCR, and logo defaults."""
    raw = load_raw_identity(repo_root)
    repo_slug = str(raw.get("repoSlug") or "").strip().strip("/")
    repo_owner, repo_name = "", ""
    if "/" in repo_slug:
        repo_owner, repo_name = repo_slug.split("/", 1)
    elif repo_slug:
        repo_name = repo_slug

    display_name = str(raw.get("displayName") or raw.get("appName") or repo_name or "App").strip()
    short_name = str(raw.get("shortName") or display_name).strip()
    slug = str(raw.get("slug") or repo_name or short_name).strip().lower()
    branch = str(raw.get("branch") or "main").strip() or "main"
    version = str(raw.get("version") or "").strip().lstrip("vV")
    raw_code = raw.get("versionCode")
    version_code = int(raw_code) if isinstance(raw_code, int) and not isinstance(raw_code, bool) else derive_version_code(version)

    repo_url = str(raw.get("repoUrl") or (f"https://github.com/{repo_slug}" if repo_slug else "")).strip().rstrip("/")
    releases_url = f"{repo_url}/releases" if repo_url else ""
    changelog_url = f"{repo_url}/blob/{branch}/CHANGELOG.md" if repo_url else ""

    custom_domain = _normalize_domain(str(raw.get("customDomain") or ""))
    manual_pages_url = _normalize_url_trailing_slash(str(raw.get("pagesUrl") or ""))
    if custom_domain:
        pages_url = f"https://{custom_domain}/"
        pages_base_path = "/"
    elif manual_pages_url:
        pages_url = manual_pages_url
        pages_base_path = _normalize_base_path(
            str(raw.get("pagesBasePath") or (f"/{repo_name}" if repo_name else "/"))
        )
    elif repo_owner and repo_name:
        if repo_name.lower() == f"{repo_owner.lower()}.github.io":
            pages_url = f"https://{repo_owner.lower()}.github.io/"
            pages_base_path = "/"
        else:
            pages_url = f"https://{repo_owner.lower()}.github.io/{repo_name}/"
            pages_base_path = f"/{repo_name}"
    else:
        pages_url = ""
        pages_base_path = "/"

    default_image_repo = (
        f"ghcr.io/{repo_owner.lower()}/{slug}-hub" if repo_owner and slug else ""
    )
    image_repo = str(raw.get("imageRepo") or default_image_repo).strip()
    image_package_name = image_repo.rsplit("/", 1)[-1] if image_repo else ""

    exe_name = str(raw.get("exeName") or raw.get("artifactPrefix") or short_name or display_name).strip()
    if exe_name.lower().endswith(".exe"):
        exe_name = exe_name[:-4]
    artifact_prefix = str(raw.get("artifactPrefix") or exe_name).strip()
    uri_scheme = str(raw.get("uriScheme") or slug).strip().lower()
    package_id = str(raw.get("packageId") or raw.get("appId") or "").strip()
    mdns_service = str(raw.get("mdnsService") or (f"_{slug}-hub._tcp.local." if slug else "")).strip()
    service_id = str(raw.get("serviceId") or (f"{slug}-hub" if slug else "")).strip()

    raw_logo = raw.get("logo") if isinstance(raw.get("logo"), dict) else {}
    logo_source = str(raw_logo.get("source") or raw.get("iconSource") or "").strip()
    bg_color = str(raw_logo.get("backgroundColor") or raw.get("backgroundColor") or "#0B1220").strip()
    theme_color = str(raw_logo.get("themeColor") or raw.get("themeColor") or "#0EA5E9").strip()
    logo_targets = dict(raw_logo.get("targets") or {}) if isinstance(raw_logo.get("targets"), dict) else {}

    return {
        **raw,
        "displayName": display_name,
        "shortName": short_name,
        "subtitle": str(raw.get("subtitle") or "").strip(),
        "description": str(raw.get("description") or "").strip(),
        "slug": slug,
        "serviceId": service_id,
        "exeName": exe_name,
        "artifactPrefix": artifact_prefix,
        "uriScheme": uri_scheme,
        "repoSlug": repo_slug,
        "repoOwner": repo_owner,
        "repoName": repo_name,
        "branch": branch,
        "repoUrl": repo_url,
        "releasesUrl": releases_url,
        "changelogUrl": changelog_url,
        "customDomain": custom_domain,
        "pagesUrl": pages_url,
        "pagesBasePath": pages_base_path,
        "pagesHost": re.sub(r"^https?://", "", pages_url).rstrip("/"),
        "imageRepo": image_repo,
        "imagePackageName": image_package_name,
        "windowsArtifactName": f"{slug}-windows-x64" if slug else "windows-x64",
        "packageId": package_id,
        "mdnsService": mdns_service,
        "version": version,
        "versionCode": version_code,
        "logo": {
            "source": logo_source,
            "backgroundColor": bg_color,
            "themeColor": theme_color,
            "targets": logo_targets,
        },
        "sync": dict(raw.get("sync") or {}) if isinstance(raw.get("sync"), dict) else {},
    }


def _color_dist_from_white(r: int, g: int, b: int) -> float:
    return ((255 - r) ** 2 + (255 - g) ** 2 + (255 - b) ** 2) ** 0.5


def extract_transparent_master(
    src: Path,
    dest: Path,
    *,
    size: int = 1024,
    margin_ratio: float = 0.08,
    bg_threshold: int = 242,
    soft_band: int = 58,
) -> dict[str, Any]:
    """Convert a uniform-white-background raster icon into a halo-free transparent RGBA PNG."""
    from PIL import Image

    with Image.open(src) as opened:
        img = opened.convert("RGBA")
    w, h = img.size
    px = img.load()
    assert px is not None

    max_white_dist = _color_dist_from_white(bg_threshold, bg_threshold, bg_threshold)
    soft_outer_dist = max_white_dist + float(soft_band)

    def _is_seed_bg(x: int, y: int) -> bool:
        r, g, b, a = px[x, y]
        if a < 10:
            return True
        return _color_dist_from_white(r, g, b) <= max_white_dist

    visited = bytearray(w * h)
    bg_mask = bytearray(w * h)
    queue: deque[tuple[int, int]] = deque()

    for x in range(w):
        for y in (0, h - 1):
            idx = y * w + x
            if not visited[idx] and _is_seed_bg(x, y):
                visited[idx] = 1
                queue.append((x, y))
    for y in range(h):
        for x in (0, w - 1):
            idx = y * w + x
            if not visited[idx] and _is_seed_bg(x, y):
                visited[idx] = 1
                queue.append((x, y))

    while queue:
        cx, cy = queue.popleft()
        bg_mask[cy * w + cx] = 1
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                nidx = ny * w + nx
                if not visited[nidx] and _is_seed_bg(nx, ny):
                    visited[nidx] = 1
                    queue.append((nx, ny))

    # Clear pure exterior background pixels.
    for y in range(h):
        row = y * w
        for x in range(w):
            if bg_mask[row + x]:
                px[x, y] = (0, 0, 0, 0)

    # Anti-aliased soft-edge decontamination within 2px of exterior flood-fill.
    frontier = bytearray(w * h)
    cur = bytearray(bg_mask)
    for _ in range(2):
        nxt = bytearray(cur)
        for y in range(h):
            row = y * w
            for x in range(w):
                idx = row + x
                if cur[idx]:
                    continue
                if (
                    (x > 0 and cur[idx - 1])
                    or (x + 1 < w and cur[idx + 1])
                    or (y > 0 and cur[idx - w])
                    or (y + 1 < h and cur[idx + w])
                ):
                    frontier[idx] = 1
                    nxt[idx] = 1
        cur = nxt

    for y in range(h):
        row = y * w
        for x in range(w):
            idx = row + x
            if not frontier[idx]:
                continue
            r, g, b, _ = px[x, y]
            dist = _color_dist_from_white(r, g, b)
            if dist <= max_white_dist:
                px[x, y] = (0, 0, 0, 0)
            elif dist < soft_outer_dist:
                alpha_f = (dist - max_white_dist) / (soft_outer_dist - max_white_dist)
                alpha_f = max(0.0, min(1.0, alpha_f))
                if alpha_f <= 0.05:
                    px[x, y] = (0, 0, 0, 0)
                else:
                    # Decontaminate white matte: c_fg = (c_obs - (1 - a) * 255) / a
                    inv = 1.0 - alpha_f
                    nr = max(0, min(255, round((r - inv * 255.0) / alpha_f)))
                    ng = max(0, min(255, round((g - inv * 255.0) / alpha_f)))
                    nb = max(0, min(255, round((b - inv * 255.0) / alpha_f)))
                    px[x, y] = (nr, ng, nb, round(alpha_f * 255.0))

    # Tight bbox crop of visible foreground and center on transparent square canvas.
    alpha_mask = img.getchannel("A").point(lambda v: 255 if v > 8 else 0)
    bbox = alpha_mask.getbbox()
    if bbox is None:
        raise ValueError(f"No foreground pixels detected in {src}")
    cropped = img.crop(bbox)
    cw, ch = cropped.size
    inner_max = max(1, round(size * (1.0 - 2.0 * margin_ratio)))
    scale = inner_max / max(cw, ch)
    nw, nh = max(1, round(cw * scale)), max(1, round(ch * scale))
    resized = cropped.resize((nw, nh), Image.Resampling.LANCZOS)

    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.paste(resized, ((size - nw) // 2, (size - nh) // 2), resized)

    dest.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(dest, format="PNG", optimize=True)

    cpx = canvas.load()
    assert cpx is not None
    corners = [cpx[0, 0][3], cpx[size - 1, 0][3], cpx[0, size - 1][3], cpx[size - 1, size - 1][3]]
    alpha_bytes = canvas.getchannel("A").tobytes()
    total = len(alpha_bytes)
    transparent_count = sum(1 for a in alpha_bytes if a == 0)
    opaque_count = sum(1 for a in alpha_bytes if a >= 250)
    return {
        "dest": str(dest),
        "size": [size, size],
        "mode": canvas.mode,
        "corner_alphas": corners,
        "transparent_ratio": round(transparent_count / total, 4),
        "opaque_ratio": round(opaque_count / total, 4),
    }


__all__ = [
    "IDENTITY_FILENAME",
    "derive_version_code",
    "extract_transparent_master",
    "load_raw_identity",
    "resolve_identity",
]
