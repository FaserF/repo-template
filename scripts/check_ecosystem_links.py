#!/usr/bin/env python3
"""ECO001: Enforce canonical FaserF HA Store / Docs URLs in public Markdown docs."""

from __future__ import annotations

import fnmatch
import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from docs_quality_rules import SKIP_DIR_NAMES, should_skip_rel_path
from readme_ecosystem import (
    HA_DOCS_BASE_URL,
    HA_STORE_BASE_URL,
    load_ha_ecosystem_links,
)

__version__ = "12.7.4"

_FENCE_RE = re.compile(r"^ {0,3}(`{3,}|~{3,})")
_GH_HA_URL_RE = re.compile(
    r"https?://github\.com/FaserF/(ha-[A-Za-z0-9._-]+|hassio-addons)(/[^\s)`\"'>\]#]*)?(#[^\s)`\"'>\]]*)?",
    re.IGNORECASE,
)
_LEGACY_HUB_RE = re.compile(r"https?://(?:www\.)?fabiseitz\.de/ha/?(?![a-z0-9_-])", re.IGNORECASE)

_EXEMPT_SUBPATHS = (
    "/issues",
    "/releases",
    "/tags",
    "/actions",
    "/discussions",
    "/commits",
    "/commit/",
    "/pulls",
    "/pull/",
    "/security",
    "/sponsors",
    "/stargazers",
    "/forks",
    "/archive/",
    "/compare/",
    "/settings",
    "/graphs",
    "/pkgs/",
)

_EXEMPT_LINE_MARKERS = (
    "eco:keep",
    "git clone ",
    "custom repository",
    "my.home-assistant.io/redirect/",
    "app store → ⋮ → repositories",
    "app store -> repositories",
    "supervisor_add_addon_repository",
    "marketplace_repository",
    "repositories.",
    "→ repositories",
    "raw.githubusercontent.com",
    "addon_repo_url",
    "repository_url",
    "repo_url",
    "github_repo",
    "github_url",
    "source_url",
    "issue_tracker",
    "default_user_agent",
    "user_agent",
    "user-agent",
    "addon_repository",
)

_CODE_SKIP_BASENAMES = frozenset({"manifest.json"})
_CODE_SKIP_DIR_FRAGMENTS = ("/faserf_update/", "/tests/", "/test/")

_ADDON_DOC_DIR_RE = re.compile(r"^/(?:blob|tree)/(?:master|main|edge)/([^/#?]+)/?(?:README\.md|DOCS\.md)?$", re.IGNORECASE)
_ADDON_TREE_RE = re.compile(r"^/(?:blob|tree)/(?:master|main|edge)/([^/#?]+)$", re.IGNORECASE)
_INTEGRATION_DOC_RE = re.compile(r"^/(?:blob|tree)/(?:master|main)/docs/([^/#?]+)\.mdx?$", re.IGNORECASE)


@dataclass(frozen=True)
class EcoViolation:
    path: str
    line: int
    rule_id: str
    message: str


_SOURCE_BLOB_RE = re.compile(
    r"^/(?:blob|tree)/(?:[0-9a-f]{40}(?:/.*)?|(?:main|master)/.*(?:\.(?:py|sh|json|ya?ml|ts|js|toml|txt|cfg|ini)|LICENSE))$",
    re.IGNORECASE,
)


def _is_exempt_subpath(subpath: str) -> bool:
    low = subpath.lower()
    if _SOURCE_BLOB_RE.match(subpath):
        return True
    return any(low == p or low.startswith(p + "/") or low.startswith(p + "?") or p in low for p in _EXEMPT_SUBPATHS)


def _suggest_replacement(repo: str, subpath: str, fragment: str, catalog: dict[str, Any]) -> str:
    low_repo = repo.lower()
    renamed = catalog.get("renamed") if isinstance(catalog.get("renamed"), dict) else {}
    addons = catalog.get("addons") if isinstance(catalog.get("addons"), dict) else {}
    integrations = catalog.get("integrations") if isinstance(catalog.get("integrations"), dict) else {}

    if low_repo == "hassio-addons":
        m = _ADDON_DOC_DIR_RE.match(subpath) or _ADDON_TREE_RE.match(subpath)
        if m:
            dir_name = m.group(1)
            for key, meta in addons.items():
                if key.lower() == dir_name.lower() or str(meta.get("slug", "")).lower() == dir_name.lower():
                    return str(meta.get("store_url") or f"{HA_STORE_BASE_URL}{meta.get('slug', dir_name)}/")
        return HA_STORE_BASE_URL

    canonical = str(renamed.get(repo) or renamed.get(low_repo) or repo)
    entry = integrations.get(canonical) or integrations.get(canonical.lower())
    docs_url = str((entry or {}).get("docs_url") or f"{HA_DOCS_BASE_URL}{canonical}/")
    prefix = str((entry or {}).get("docs_prefix") or "")
    if subpath in ("", "/"):
        return f"{docs_url}{fragment}" if fragment else docs_url
    m_doc = _INTEGRATION_DOC_RE.match(subpath)
    if m_doc:
        page = m_doc.group(1).lower()
        route = "" if page == "index" else f"{prefix}{page}/"
        return f"{docs_url.rstrip('/')}/{route}{fragment}"
    return docs_url


def check_ecosystem_links(
    repo_root: Path,
    *,
    excludes: list[str] | None = None,
    dq_cfg: dict[str, Any] | None = None,
    files: list[str] | None = None,
    is_private: bool = False,
) -> list[EcoViolation]:
    """Run ``ECO001`` across public Markdown files in ``repo_root``."""
    if is_private:
        return []
    cfg = dq_cfg if isinstance(dq_cfg, dict) else {}
    if cfg.get("enforce_ecosystem_links", True) is False:
        return []

    root = repo_root.resolve()
    ex_pats = list(excludes or [])
    catalog = load_ha_ecosystem_links(root)
    violations: list[EcoViolation] = []

    if files:
        targets = [Path(f) if Path(f).is_absolute() else (root / f) for f in files]
    else:
        targets = []
        for dp, dns, fns in os.walk(root):
            dns[:] = [d for d in dns if d not in SKIP_DIR_NAMES]
            rel_dp = Path(dp).resolve().relative_to(root).as_posix()
            in_custom_comp = rel_dp == "custom_components" or rel_dp.startswith("custom_components/")
            for fn in sorted(fns):
                low_fn = fn.lower()
                if low_fn.endswith((".md", ".mdx")):
                    targets.append(Path(dp) / fn)
                elif in_custom_comp and low_fn not in _CODE_SKIP_BASENAMES:
                    if low_fn.endswith(".py") or low_fn == "strings.json" or (
                        "/translations" in f"/{rel_dp}" and low_fn.endswith(".json")
                    ):
                        targets.append(Path(dp) / fn)

    for path in targets:
        try:
            rel_path = path.resolve().relative_to(root).as_posix()
        except ValueError:
            continue
        if should_skip_rel_path(rel_path) or any(fnmatch.fnmatch(rel_path, pat) for pat in ex_pats):
            continue
        if rel_path.startswith(".unsupported/") or rel_path.endswith("CHANGELOG.md"):
            continue
        if any(frag in f"/{rel_path}" for frag in _CODE_SKIP_DIR_FRAGMENTS):
            continue
        is_code = rel_path.endswith((".py", ".json"))
        if is_code and path.name in _CODE_SKIP_BASENAMES:
            continue
        raw_text = path.read_text(encoding="utf-8-sig", errors="replace")
        if is_code and "AUTO-GENERATED by FaserF/repo-template" in raw_text[:240]:
            continue
        raw_lines = raw_text.splitlines()
        in_fence, fence_char = False, ""
        in_changelog_section = False
        ignore_next = False
        for idx, line in enumerate(raw_lines, start=1):
            ignored = ignore_next
            ignore_next = "docs-quality: ignore-next-line" in line
            mf = _FENCE_RE.match(line)
            if mf:
                tok = mf.group(1)
                if not in_fence:
                    in_fence, fence_char = True, tok[0]
                elif tok[0] == fence_char and line.strip().rstrip(fence_char) == "":
                    in_fence = False
                continue
            if in_fence or ignored:
                continue
            if re.match(r"^##\s+Recent\s+Changelog\b", line, re.IGNORECASE):
                in_changelog_section = True
                continue
            if in_changelog_section and re.match(r"^##\s+(?!v?\d+\.\d+|\[)", line):
                in_changelog_section = False
            if in_changelog_section:
                continue
            low_line = line.lower()
            if any(marker in low_line for marker in _EXEMPT_LINE_MARKERS):
                continue
            # Ignore inline code literals (e.g., `https://github.com/FaserF/hassio-addons`)
            line_nc = line if is_code else re.sub(r"`[^`\n]+`", " ", line)
            for mh in _LEGACY_HUB_RE.finditer(line_nc):
                violations.append(
                    EcoViolation(
                        rel_path,
                        idx,
                        "ECO001",
                        f"Legacy hub URL '{mh.group(0)}' — use {HA_STORE_BASE_URL}",
                    )
                )
            for mg in _GH_HA_URL_RE.finditer(line_nc):
                repo, subpath, frag = mg.group(1), mg.group(2) or "", mg.group(3) or ""
                if _is_exempt_subpath(subpath):
                    continue
                if repo.lower() == "hassio-addons" and subpath.startswith("/blob/") and "CHANGELOG" in subpath.upper():
                    continue
                if repo.lower() == "hassio-addons" and frag.lower() == "#edge" and "edge" in low_line:
                    continue
                suggestion = _suggest_replacement(repo, subpath, frag, catalog)
                violations.append(
                    EcoViolation(
                        rel_path,
                        idx,
                        "ECO001",
                        f"Use canonical docs/store URL '{suggestion}' instead of '{mg.group(0)}'",
                    )
                )
    return violations
