#!/usr/bin/env python3
"""Link, anchor, media, format, embed, and content-structure checks for FaserF docs."""

from __future__ import annotations

import argparse
import fnmatch
import json
import os
import re
import sys
from dataclasses import asdict
from pathlib import Path
from typing import Any
from urllib.parse import unquote

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from docs_media_validators import (  # noqa: E402
    _EXT_IGNORE_PREFIXES,
    _FENCE_RE,
    LinkMediaViolation,
    build_valid_site_routes,
    check_media_bytes,
    check_site_config_targets,
    collect_doc_anchors,
    exists_exact_case,
    parse_attrs,
    parse_frontmatter,
    split_md_dest,
)
from docs_quality_rules import (  # noqa: E402
    GITHUB_SPECIAL_REL_RE,
    MAX_IMAGE_BYTES_DEFAULT,
    PLACEHOLDER_PATTERNS,
    SKIP_DIR_NAMES,
    VALID_MERMAID_STARTER_RE,
    should_skip_rel_path,
)

__version__ = "12.6.10"

_INLINE_IMG_RE = re.compile(r"!\[([^\]]*)\]\(([^)\n]+)\)")
_INLINE_LINK_RE = re.compile(r"(?<!!)\[([^\]]*)\]\(([^)\n]+)\)")
_REF_DEF_RE = re.compile(r"^\s{0,3}\[([^\]]+)\]:\s*(\S+)")
_REF_IMG_RE = re.compile(r"!\[([^\]]*)\]\[([^\]]*)\]")
_HTML_TAG_RE = re.compile(r"<(img|source|video|iframe|embed|object|a)\b([^>]*)>", re.IGNORECASE)
_SELF_GH_RE = re.compile(
    r"^https?://(?:github\.com/([^/]+/[^/]+)/(?:blob|tree|raw)/([^/]+)/"
    r"|raw\.githubusercontent\.com/([^/]+/[^/]+)/([^/]+)/)([^#?\s]+)(?:#([^?\s]+))?",
    re.IGNORECASE,
)
_PAGES_URL_RE = re.compile(r"^https?://([^./]+)\.github\.io/([^/#?\s]+)(/[^#?\s]*)?", re.IGNORECASE)


def check_links_and_media(
    repo_root: Path,
    *,
    canonical_slug: str = "",
    excludes: list[str] | None = None,
    dq_cfg: dict[str, Any] | None = None,
    files: list[str] | None = None,
) -> list[LinkMediaViolation]:
    """Run LINK001-005, MEDIA001-005, and CONTENT001-004 across ``repo_root``."""
    root = repo_root.resolve()
    cfg = dq_cfg if isinstance(dq_cfg, dict) else {}
    ex_pats = list(excludes or [])
    max_mb = float(cfg.get("max_image_mb", 5))
    max_bytes = int(max_mb * 1024 * 1024) if max_mb > 0 else MAX_IMAGE_BYTES_DEFAULT
    owner_lower, repo_lower = (
        (canonical_slug.split("/", 1)[0].lower(), canonical_slug.split("/", 1)[1].lower())
        if "/" in canonical_slug
        else ("", root.name.lower())
    )
    valid_routes = build_valid_site_routes(root)
    violations, cfg_text_refs = check_site_config_targets(root, canonical_slug, max_bytes)

    all_md: list[Path] = []
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in SKIP_DIR_NAMES]
        for fn in sorted(fns):
            if fn.lower().endswith((".md", ".mdx")):
                all_md.append(Path(dp) / fn)
    targets = [Path(f) if Path(f).is_absolute() else (root / f) for f in files] if files else all_md
    anchor_cache: dict[Path, set[str]] = {}
    checked_media: set[Path] = set()
    all_link_corpus: list[tuple[str, str]] = [("__config__", cfg_text_refs)]

    def _anchors_for(p: Path) -> set[str]:
        rp = p.resolve()
        if rp not in anchor_cache:
            anchor_cache[rp] = (
                collect_doc_anchors(rp.read_text(encoding="utf-8-sig", errors="replace")) if rp.is_file() else set()
            )
        return anchor_cache[rp]

    def _validate_target(
        rel_path: str, file_dir: Path, idx: int, raw_t: str, *, is_media: bool, has_space: bool = False
    ) -> None:
        if has_space:
            violations.append(
                LinkMediaViolation(rel_path, idx, "MEDIA001" if is_media else "LINK001", f"Unescaped space in path: {raw_t}")
            )
            return
        t = raw_t.strip()
        if not t or t.startswith("{{") or (t.startswith("{") and t.endswith("}")):
            return
        mg = _SELF_GH_RE.match(t)
        if mg and canonical_slug:
            gh_slug = (mg.group(1) or mg.group(3) or "").lower()
            gh_branch = (mg.group(2) or mg.group(4) or "").lower()
            gh_path = unquote((mg.group(5) or "").rstrip("/"))
            gh_anchor = (mg.group(6) or "").lower()
            if gh_slug == canonical_slug.lower() and gh_branch in ("main", "master", "head") and gh_path:
                cand = root / gh_path
                exists, exact = exists_exact_case(root, cand)
                if not exists:
                    violations.append(LinkMediaViolation(rel_path, idx, "LINK003", f"Self-repo GitHub URL target missing: {gh_path}"))
                elif not exact:
                    violations.append(LinkMediaViolation(rel_path, idx, "LINK003", f"Self-repo GitHub URL case mismatch: {gh_path}"))
                elif gh_anchor and cand.is_file() and cand.suffix.lower() in (".md", ".mdx"):
                    if gh_anchor not in _anchors_for(cand):
                        violations.append(LinkMediaViolation(rel_path, idx, "LINK002", f"Broken anchor in self-repo URL: #{gh_anchor}"))
            return
        mp = _PAGES_URL_RE.match(t)
        if mp and owner_lower and repo_lower and mp.group(1).lower() == owner_lower and mp.group(2).lower() == repo_lower:
            sub = unquote((mp.group(3) or "/").rstrip("/")).lower() or "/"
            if sub not in valid_routes and not (root / sub.lstrip("/")).exists():
                violations.append(LinkMediaViolation(rel_path, idx, "LINK004", f"Broken GitHub Pages URL route: {t}"))
            return
        if t.startswith(_EXT_IGNORE_PREFIXES):
            return
        if t.startswith("#"):
            anc = unquote(t[1:]).lower()
            if anc and anc not in _anchors_for(root / rel_path):
                violations.append(LinkMediaViolation(rel_path, idx, "LINK002", f"Broken internal anchor: #{anc}"))
            return
        path_part, _, frag_part = t.partition("#")
        path_part = unquote(path_part.split("?", 1)[0]).strip()
        if not path_part:
            return
        if repo_lower and path_part.lower().startswith(f"/{repo_lower}/"):
            sub = path_part[len(repo_lower) + 1 :].rstrip("/").lower() or "/"
            if sub not in valid_routes and not (root / sub.lstrip("/")).exists():
                violations.append(LinkMediaViolation(rel_path, idx, "LINK004", f"Broken site-root route: {path_part}"))
            return
        if rel_path in ("SECURITY.md", "CONTRIBUTING.md") and GITHUB_SPECIAL_REL_RE.match(path_part):
            return
        cand = (root / path_part.lstrip("/")) if path_part.startswith("/") else (file_dir / path_part)
        exists, exact = exists_exact_case(root, cand)
        code = "MEDIA001" if is_media else "LINK001"
        if not exists:
            docs_root = root / "docs"
            if not is_media and not path_part.startswith("/") and (file_dir == docs_root or docs_root in file_dir.parents):
                route_cand = "/" + path_part.strip("/").lower()
                if route_cand in valid_routes:
                    return
            hint = f" (did you mean {path_part}.md?)" if (not is_media and Path(f"{cand}.md").is_file()) else ""
            violations.append(LinkMediaViolation(rel_path, idx, code, f"Broken local {'media' if is_media else 'link'}: {path_part}{hint}"))
            return
        if not exact:
            violations.append(LinkMediaViolation(rel_path, idx, code, f"Path case mismatch: {path_part}"))
        if is_media and cand.is_file() and cand.resolve() not in checked_media:
            checked_media.add(cand.resolve())
            m_err = check_media_bytes(cand, max_bytes)
            if m_err:
                violations.append(LinkMediaViolation(rel_path, idx, m_err[0], m_err[1]))
        if frag_part and cand.is_file() and cand.suffix.lower() in (".md", ".mdx"):
            anc = unquote(frag_part).lower()
            if anc and anc not in _anchors_for(cand):
                violations.append(LinkMediaViolation(rel_path, idx, "LINK002", f"Broken cross-file anchor: {path_part}#{anc}"))

    for path in targets:
        try:
            rel_path = path.resolve().relative_to(root).as_posix()
        except ValueError:
            continue
        if should_skip_rel_path(rel_path) or any(fnmatch.fnmatch(rel_path, pat) for pat in ex_pats):
            continue
        raw_text = path.read_text(encoding="utf-8-sig", errors="replace")
        all_link_corpus.append((rel_path, raw_text))
        fm_data, body_text, fm_err = parse_frontmatter(raw_text)
        if fm_err:
            violations.append(LinkMediaViolation(rel_path, 1, "CONTENT003", fm_err))
        is_splash = isinstance(fm_data, dict) and str(fm_data.get("template") or "").lower() == "splash"
        if not is_splash and path.name.lower() not in ("changelog.md", "license.md"):
            stripped_body = re.sub(r"^#\s+.*$", "", body_text, count=1, flags=re.MULTILINE).strip()
            if len(re.sub(r"\s+", "", stripped_body)) < 25:
                violations.append(LinkMediaViolation(rel_path, 1, "CONTENT001", f"Empty or stub document ({len(stripped_body)} chars body)"))

        raw_lines = raw_text.splitlines()
        ref_defs: dict[str, str] = {}
        in_fence, fence_char, fence_lang, fence_start = False, "", "", 0
        fence_lines: list[str] = []
        ignore_next = False
        for idx, line in enumerate(raw_lines, start=1):
            ignored = ignore_next
            ignore_next = "docs-quality: ignore-next-line" in line
            mf = _FENCE_RE.match(line)
            if mf:
                tok, info = mf.group(1), mf.group(2).strip().lower()
                if not in_fence:
                    in_fence, fence_char, fence_lang, fence_start, fence_lines = True, tok[0], info.split()[0] if info else "", idx, []
                elif tok[0] == fence_char and line.strip().rstrip(fence_char) == "":
                    if fence_lang == "mermaid":
                        first_stmt = next((fl.strip() for fl in fence_lines if fl.strip() and not fl.strip().startswith("%%")), "")
                        if not any(fl.strip() for fl in fence_lines):
                            violations.append(LinkMediaViolation(rel_path, fence_start, "MEDIA005", "Empty Mermaid diagram block"))
                        elif not first_stmt or not VALID_MERMAID_STARTER_RE.match(first_stmt):
                            violations.append(LinkMediaViolation(rel_path, fence_start, "MEDIA005", f"Invalid Mermaid diagram header: {first_stmt[:40]}"))
                    in_fence = False
                continue
            if in_fence:
                fence_lines.append(line)
                continue
            if ignored:
                continue
            line_nc = re.sub(r"`[^`\n]+`", " ", line)
            for label, pat in PLACEHOLDER_PATTERNS:
                if pat.search(line_nc):
                    violations.append(LinkMediaViolation(rel_path, idx, "CONTENT002", f"Unresolved {label}"))
            mr = _REF_DEF_RE.match(line_nc)
            if mr:
                ref_defs[mr.group(1).strip().lower()] = mr.group(2).strip()
                _validate_target(rel_path, path.parent, idx, mr.group(2).strip(), is_media=False)
            # Validate inline images first and replace with placeholder so badge links [![a](img)](url) validate both
            def _handle_img(m: re.Match[str]) -> str:
                alt_txt, inner = m.group(1).strip(), m.group(2)
                if not alt_txt:
                    violations.append(LinkMediaViolation(rel_path, idx, "MEDIA004", "Image is missing alt text"))
                dest, has_sp = split_md_dest(inner)
                _validate_target(rel_path, path.parent, idx, dest, is_media=True, has_space=has_sp)
                return "IMG"

            line_no_imgs = _INLINE_IMG_RE.sub(_handle_img, line_nc)
            for m in _INLINE_LINK_RE.finditer(line_no_imgs):
                dest, has_sp = split_md_dest(m.group(2))
                _validate_target(rel_path, path.parent, idx, dest, is_media=False, has_space=has_sp)
            for m_ri in _REF_IMG_RE.finditer(line_no_imgs):
                alt_txt, ref_key = m_ri.group(1).strip(), (m_ri.group(2) or m_ri.group(1)).strip().lower()
                if not alt_txt:
                    violations.append(LinkMediaViolation(rel_path, idx, "MEDIA004", "Reference image is missing alt text"))
                if ref_key in ref_defs:
                    _validate_target(rel_path, path.parent, idx, ref_defs[ref_key], is_media=True)
            for mh in _HTML_TAG_RE.finditer(line_no_imgs):
                tag, attrs = mh.group(1).lower(), parse_attrs(mh.group(2))
                if tag == "img":
                    role = attrs.get("role", "").lower()
                    if not attrs.get("alt", "").strip() and attrs.get("aria-hidden", "").lower() != "true" and role != "presentation":
                        violations.append(LinkMediaViolation(rel_path, idx, "MEDIA004", "HTML <img> is missing non-empty alt attribute"))
                    if attrs.get("src"):
                        _validate_target(rel_path, path.parent, idx, attrs["src"], is_media=True)
                elif tag == "a" and attrs.get("href"):
                    _validate_target(rel_path, path.parent, idx, attrs["href"], is_media=False)
                elif tag in ("source", "video", "iframe", "embed"):
                    if attrs.get("src"):
                        _validate_target(rel_path, path.parent, idx, attrs["src"], is_media=True)
                    if attrs.get("poster"):
                        _validate_target(rel_path, path.parent, idx, attrs["poster"], is_media=True)
                    for part in (attrs.get("srcset") or "").split(","):
                        sp = part.strip().split()[0] if part.strip() else ""
                        if sp:
                            _validate_target(rel_path, path.parent, idx, sp, is_media=True)
                elif tag == "object" and attrs.get("data"):
                    _validate_target(rel_path, path.parent, idx, attrs["data"], is_media=True)
        if in_fence:
            violations.append(LinkMediaViolation(rel_path, fence_start, "MEDIA005", "Unclosed fenced code block at EOF"))

    if not files and not cfg.get("allow_orphan_docs"):
        orphan_ignores = [str(x) for x in (cfg.get("orphan_ignore") or []) if isinstance(x, str)]
        if (root / "docs").is_dir():
            for p in sorted(all_md):
                rel = p.resolve().relative_to(root).as_posix()
                if not rel.startswith("docs/") or should_skip_rel_path(rel):
                    continue
                if rel in ("docs/index.md", "docs/index.mdx", "docs/README.md", "docs/screenshots/README.md"):
                    continue
                if any(fnmatch.fnmatch(rel, pat) for pat in ex_pats + orphan_ignores):
                    continue
                fname, stem = p.name.lower(), p.stem.lower()
                sub_slug = re.sub(r"\.mdx?$", "", rel[len("docs/") :]).lower()
                if not any(
                    other_rel != rel
                    and (fname in txt.lower() or f"/{sub_slug}" in txt.lower() or f"({stem})" in txt.lower() or f"/{stem}/" in txt.lower())
                    for other_rel, txt in all_link_corpus
                ):
                    violations.append(
                        LinkMediaViolation(rel, 1, "CONTENT004", "Orphaned doc file not linked from README, index, other docs, or site config")
                    )
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path("."), help="Repository root")
    parser.add_argument("--slug", default="", help="Canonical owner/repo slug")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    parser.add_argument("files", nargs="*", help="Optional subset of markdown files")
    args = parser.parse_args(argv)
    res = check_links_and_media(args.repo_root.resolve(), canonical_slug=args.slug, files=args.files or None)
    if args.json:
        print(json.dumps([asdict(v) for v in res], indent=2))
    else:
        for v in res:
            print(v.format(), file=sys.stderr)
        if res:
            print(f"\nFound {len(res)} link/media/content violation(s).", file=sys.stderr)
    return 1 if res else 0


if __name__ == "__main__":
    raise SystemExit(main())
