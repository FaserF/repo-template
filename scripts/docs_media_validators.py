#!/usr/bin/env python3
"""Media magic-byte, frontmatter, anchor, and site-config validators for docs checks."""

from __future__ import annotations

import logging
import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from docs_quality_rules import SKIP_DIR_NAMES, UNSUPPORTED_MEDIA_EXTS

_LOGGER = logging.getLogger(__name__)
__version__ = "12.6.10"

_FENCE_RE = re.compile(r"^ {0,3}(`{3,}|~{3,})(.*)$")
_ATTR_RE = re.compile(r"""\b([a-zA-Z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
_HTML_ANCHOR_ID_RE = re.compile(r"""\b(?:id|name)\s*=\s*["']([^"']+)["']""", re.IGNORECASE)
_EXT_IGNORE_PREFIXES = (
    "http://",
    "https://",
    "//",
    "mailto:",
    "tel:",
    "data:",
    "blob:",
    "javascript:",
    "conversation://",
    "file://",
    "faserf-app:",
    "smarthome-launcher:",
    "web+smarthome:",
)
IMAGE_EXTS = frozenset({".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico", ".svg", ".avif"})
MEDIA_EXTS = IMAGE_EXTS | frozenset({".mp4", ".webm", ".mov"}) | UNSUPPORTED_MEDIA_EXTS


@dataclass(frozen=True)
class LinkMediaViolation:
    path: str
    line: int
    rule_id: str
    message: str

    def format(self) -> str:
        return f"{self.path}:{self.line} [{self.rule_id}] {self.message}"


def parse_attrs(attr_str: str) -> dict[str, str]:
    attrs: dict[str, str] = {}
    for m in _ATTR_RE.finditer(attr_str):
        val = m.group(2) if m.group(2) is not None else (m.group(3) if m.group(3) is not None else m.group(4) or "")
        attrs[m.group(1).lower()] = val
    return attrs


def split_md_dest(raw_inner: str) -> tuple[str, bool]:
    """Return (destination, has_unescaped_space)."""
    s = raw_inner.strip()
    if s.startswith("<") and ">" in s:
        end = s.index(">")
        return s[1:end].strip(), False
    title_stripped = re.sub(r"""\s+(?:"[^"]*"|'[^']*')\s*$""", "", s)
    if " " in title_stripped or "\t" in title_stripped:
        return title_stripped, True
    return title_stripped, False


def exists_exact_case(root: Path, candidate: Path) -> tuple[bool, bool]:
    """Return (exists_any_case, exact_case_match) under root."""
    try:
        resolved = candidate.resolve()
        rel_parts = resolved.relative_to(root.resolve()).parts
    except (OSError, ValueError):
        return False, False
    cur = root.resolve()
    for part in rel_parts:
        try:
            entries = os.listdir(cur)
        except OSError:
            return False, False
        if part in entries:
            cur = cur / part
            continue
        low = part.lower()
        if any(e.lower() == low for e in entries):
            return True, False
        return False, False
    return True, True


def _github_heading_slug(raw_heading: str) -> str:
    text = re.sub(r"!\[[^\]]*\]\([^)]+\)", "", raw_heading)
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    text = re.sub(r"<[^>]+>", "", text).strip().lower()
    cleaned = "".join(ch for ch in text if ch.isalnum() or ch in " -_")
    return cleaned.replace(" ", "-")


def collect_doc_anchors(raw_text: str) -> set[str]:
    """Collect GitHub heading slugs and explicit HTML id/name anchors."""
    anchors: set[str] = set()
    counts: dict[str, int] = {}
    in_fence = False
    fence_char = ""
    for line in raw_text.splitlines():
        m_f = _FENCE_RE.match(line)
        if m_f:
            tok = m_f.group(1)
            if not in_fence:
                in_fence, fence_char = True, tok[0]
            elif tok[0] == fence_char:
                in_fence = False
            continue
        if in_fence:
            continue
        for aid in _HTML_ANCHOR_ID_RE.findall(line):
            anchors.add(aid.strip().lower())
        m = re.match(r"^#{1,6}\s+(.+?)\s*$", line)
        if not m:
            continue
        base = _github_heading_slug(m.group(1))
        if not base:
            continue
        idx = counts.get(base, 0)
        counts[base] = idx + 1
        anchors.add(base if idx == 0 else f"{base}-{idx}")
    return anchors


def parse_frontmatter(raw_text: str) -> tuple[dict[str, Any] | None, str, str | None]:
    """Return (frontmatter_dict_or_none, body, error_message_or_none)."""
    lines = raw_text.splitlines()
    if not lines or lines[0].strip() != "---":
        return None, raw_text, None
    end_idx = next((i for i in range(1, len(lines)) if lines[i].strip() in ("---", "...")), None)
    if end_idx is None:
        return None, raw_text, "Unclosed YAML frontmatter delimiter '---'"
    fm_raw = "\n".join(lines[1:end_idx])
    body = "\n".join(lines[end_idx + 1 :])
    try:
        import yaml

        parsed = yaml.safe_load(fm_raw)
    except ImportError:
        return {}, body, None
    except Exception as exc:  # noqa: BLE001
        return None, body, f"Malformed YAML frontmatter: {exc}"
    if parsed is None:
        return {}, body, None
    if not isinstance(parsed, dict):
        return None, body, "YAML frontmatter must be a mapping object"
    return parsed, body, None


def check_media_bytes(file_path: Path, max_bytes: int) -> tuple[str, str] | None:
    """Return (rule_id, message) if media file is corrupt, mismatched, unsupported, or oversized."""
    ext = file_path.suffix.lower()
    if ext in UNSUPPORTED_MEDIA_EXTS:
        return ("MEDIA003", f"Unsupported media format '{ext}' for web/GitHub: {file_path.name}")
    try:
        size = file_path.stat().st_size
    except OSError as exc:
        return ("MEDIA002", f"Unreadable media file {file_path.name}: {exc}")
    if size == 0:
        return ("MEDIA002", f"Empty (0-byte) media file: {file_path.name}")
    if ext in MEDIA_EXTS and size > max_bytes:
        mb = size / (1024 * 1024)
        return ("MEDIA004", f"Oversized media file ({mb:.1f} MB > {max_bytes / (1024 * 1024):.1f} MB): {file_path.name}")
    if ext not in IMAGE_EXTS and ext not in (".mp4", ".webm"):
        return None
    try:
        head = file_path.read_bytes()[:2048]
    except OSError as exc:
        return ("MEDIA002", f"Cannot read header of {file_path.name}: {exc}")
    low_head = head[:256].lstrip().lower()
    if ext in IMAGE_EXTS and ext != ".svg" and (low_head.startswith(b"<!doctype html") or low_head.startswith(b"<html")):
        return ("MEDIA002", f"HTML content saved with image extension '{ext}': {file_path.name}")
    if ext == ".png" and not head.startswith(b"\x89PNG\r\n\x1a\n"):
        return ("MEDIA002", f"Invalid PNG magic bytes: {file_path.name}")
    if ext in (".jpg", ".jpeg") and not head.startswith(b"\xff\xd8\xff"):
        return ("MEDIA002", f"Invalid JPEG magic bytes: {file_path.name}")
    if ext == ".webp" and not (len(head) >= 12 and head[:4] == b"RIFF" and head[8:12] == b"WEBP"):
        return ("MEDIA002", f"Invalid WebP magic bytes: {file_path.name}")
    if ext == ".gif" and not head.startswith((b"GIF87a", b"GIF89a")):
        return ("MEDIA002", f"Invalid GIF magic bytes: {file_path.name}")
    if ext == ".ico" and not (head.startswith((b"\x00\x00\x01\x00", b"\x00\x00\x02\x00")) or head.startswith(b"\x89PNG")):
        return ("MEDIA002", f"Invalid ICO magic bytes: {file_path.name}")
    if ext == ".svg":
        try:
            full_svg = file_path.read_text(encoding="utf-8-sig")
        except UnicodeDecodeError:
            return ("MEDIA002", f"SVG file is not valid UTF-8: {file_path.name}")
        low_svg = full_svg.lower()
        if "<svg" not in low_svg or "</svg>" not in low_svg:
            return ("MEDIA002", f"Invalid SVG structure (missing <svg>/</svg>): {file_path.name}")
    if ext == ".mp4" and b"ftyp" not in head[4:12]:
        return ("MEDIA002", f"Invalid MP4 magic bytes: {file_path.name}")
    if ext == ".webm" and not head.startswith(b"\x1a\x45\xdf\xa3"):
        return ("MEDIA002", f"Invalid WebM magic bytes: {file_path.name}")
    return None


def build_valid_site_routes(repo_root: Path, docs_rel: str = "docs") -> set[str]:
    """Compute valid Starlight / Website output route paths for a repository."""
    routes: set[str] = {"", "/", "/index.html"}
    if (repo_root / "README.md").is_file():
        routes.add("/overview")
    if (repo_root / "SECURITY.md").is_file():
        routes.update({"/security", "/docs/security"})
    if (repo_root / "CHANGELOG.md").is_file():
        routes.update({"/changelog", "/docs/changelog"})
    docs_dir = repo_root / docs_rel
    if docs_dir.is_dir():
        routes.add("/docs")
        for dp, dns, fns in os.walk(docs_dir):
            dns[:] = [d for d in dns if d not in SKIP_DIR_NAMES]
            for fn in fns:
                rel = Path(dp, fn).relative_to(docs_dir).as_posix()
                low = rel.lower()
                if low.endswith((".md", ".mdx")):
                    slug = re.sub(r"\.mdx?$", "", low)
                    slug_no_idx = re.sub(r"/index$", "", slug)
                    routes.update({f"/{slug}", f"/{slug_no_idx}", f"/docs/{slug}", f"/docs/{slug_no_idx}"})
                else:
                    routes.update({f"/{low}", f"/docs-assets/{low}"})
    if (repo_root / "plugins" / "repository.json").is_file():
        routes.update({"/plugins-overview", "/plugins", "/docs/plugins-overview"})
    if (repo_root / ".website.yml").is_file():
        routes.update({"/demo", "/store", "/my", "/legal", "/impressum", "/privacy"})
        try:
            import yaml

            wcfg = yaml.safe_load((repo_root / ".website.yml").read_text(encoding="utf-8-sig")) or {}
            if isinstance(wcfg, dict):
                for m in wcfg.get("static_mounts") or []:
                    if isinstance(m, dict) and m.get("mount_path"):
                        routes.add("/" + str(m["mount_path"]).strip("/").lower())
                store_cfg = wcfg.get("store")
                if isinstance(store_cfg, dict) and store_cfg.get("enabled"):
                    _add_store_routes(repo_root, docs_dir, routes, yaml)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Ignoring unreadable .website.yml routes: %s", exc)
    return routes


def _add_store_routes(repo_root: Path, docs_dir: Path, routes: set[str], yaml_mod: Any) -> None:
    """Register dynamic /store/<slug> routes for add-on directories and docs/addons pages."""
    import json

    for child in repo_root.iterdir():
        if not child.is_dir() or child.name.startswith(".") or child.name in SKIP_DIR_NAMES:
            continue
        for cfg_name in ("config.yaml", "config.yml", "config.json"):
            cfg_path = child / cfg_name
            if not cfg_path.is_file():
                continue
            try:
                raw = cfg_path.read_text(encoding="utf-8-sig")
                parsed = json.loads(raw) if cfg_name.endswith(".json") else yaml_mod.safe_load(raw)
                slug = str(parsed.get("slug") or child.name).strip().lower() if isinstance(parsed, dict) else child.name.lower()
                if slug:
                    routes.add(f"/store/{slug}")
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Ignoring unreadable %s: %s", cfg_path, exc)
            break
    addons_docs = docs_dir / "addons"
    if addons_docs.is_dir():
        for doc_file in addons_docs.iterdir():
            if doc_file.is_file() and doc_file.suffix.lower() in (".md", ".mdx") and doc_file.stem.lower() != "index":
                routes.add(f"/store/{doc_file.stem.lower()}")


def check_site_config_targets(
    repo_root: Path,
    canonical_slug: str,
    max_bytes: int,
) -> tuple[list[LinkMediaViolation], str]:
    """Validate .pages.yml and .website.yml local paths & routes; return (violations, joined_text_refs)."""
    violations: list[LinkMediaViolation] = []
    text_refs: list[str] = []
    try:
        import yaml
    except ImportError:
        return violations, ""
    valid_routes = build_valid_site_routes(repo_root)
    repo_name = canonical_slug.split("/", 1)[1].lower() if "/" in canonical_slug else repo_root.name.lower()

    def _check_asset(cfg_name: str, val: Any, label: str) -> None:
        if not isinstance(val, str):
            return
        s = val.strip()
        if not s or s.startswith(_EXT_IGNORE_PREFIXES):
            return
        cand = repo_root / s.lstrip("/")
        exists, exact = exists_exact_case(repo_root, cand)
        if not exists:
            violations.append(LinkMediaViolation(cfg_name, 1, "LINK005", f"{label} target not found: {s}"))
        elif not exact:
            violations.append(LinkMediaViolation(cfg_name, 1, "LINK005", f"{label} case mismatch: {s}"))
        elif cand.is_file():
            err = check_media_bytes(cand, max_bytes)
            if err:
                violations.append(LinkMediaViolation(cfg_name, 1, err[0], f"{label}: {err[1]}"))

    def _check_route(cfg_name: str, val: Any, label: str) -> None:
        if not isinstance(val, str):
            return
        s = val.strip()
        if not s or s.startswith(_EXT_IGNORE_PREFIXES) or s.startswith("#"):
            return
        p_part = s.split("#", 1)[0].split("?", 1)[0].rstrip("/")
        norm = p_part.lower()
        if repo_name and norm.startswith(f"/{repo_name}/"):
            norm = norm[len(repo_name) + 1 :]
        elif repo_name and norm == f"/{repo_name}":
            norm = "/"
        if not norm.startswith("/"):
            norm = "/" + norm
        slug_no_ext = re.sub(r"\.(?:md|mdx|html)$", "", norm)
        if norm in valid_routes or slug_no_ext in valid_routes or (repo_root / norm.lstrip("/")).exists():
            return
        violations.append(LinkMediaViolation(cfg_name, 1, "LINK005", f"{label} route not found: {s}"))

    for cfg_name in (".pages.yml", ".website.yml"):
        p = repo_root / cfg_name
        if not p.is_file():
            continue
        raw = p.read_text(encoding="utf-8-sig", errors="replace")
        text_refs.append(raw)
        try:
            data = yaml.safe_load(raw) or {}
        except yaml.YAMLError as exc:
            violations.append(LinkMediaViolation(cfg_name, 1, "LINK005", f"Invalid YAML: {exc}"))
            continue
        if not isinstance(data, dict):
            continue
        content = data.get("content") if isinstance(data.get("content"), dict) else {}
        docs_cfg = data.get("docs") if isinstance(data.get("docs"), dict) else {}
        for dval, dlabel in ((content.get("docs_dir"), "content.docs_dir"), (docs_cfg.get("dir"), "docs.dir")):
            if isinstance(dval, str) and dval.strip() and not (repo_root / dval.strip()).is_dir():
                violations.append(LinkMediaViolation(cfg_name, 1, "LINK005", f"{dlabel} missing dir: {dval}"))
        hero = data.get("hero") if isinstance(data.get("hero"), dict) else {}
        site = data.get("site") if isinstance(data.get("site"), dict) else {}
        _check_asset(cfg_name, hero.get("image"), "hero.image")
        _check_asset(cfg_name, site.get("logo"), "site.logo")
        for key in ("screenshots", "showcase"):
            for i, item in enumerate(data.get(key) or [] if isinstance(data.get(key), list) else []):
                if isinstance(item, dict):
                    _check_asset(cfg_name, item.get("src"), f"{key}[{i}].src")
        for i, act in enumerate(hero.get("actions") or [] if isinstance(hero.get("actions"), list) else []):
            if isinstance(act, dict):
                _check_route(cfg_name, act.get("link"), f"hero.actions[{i}].link")
        for i, feat in enumerate(data.get("features") or [] if isinstance(data.get("features"), list) else []):
            if isinstance(feat, dict):
                _check_route(cfg_name, feat.get("link"), f"features[{i}].link")
        for i, ql in enumerate(data.get("quick_links") or [] if isinstance(data.get("quick_links"), list) else []):
            if isinstance(ql, dict):
                _check_route(cfg_name, ql.get("href"), f"quick_links[{i}].href")
    return violations, "\n".join(text_refs)
