#!/usr/bin/env python3
"""Deterministic documentation, README, badge, and link quality gate for FaserF repos."""

from __future__ import annotations

import argparse
import fnmatch
import json
import logging
import os
import re
import subprocess
import sys
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger(__name__)

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from docs_quality_rules import (  # noqa: E402
    BADGE_FORBIDDEN_PATTERNS,
    GERMAN_STOPWORDS,
    GERMAN_WORD_RE,
    HEADING_EMOJI_RE,
    HYPE_ALL_PATTERNS,
    HYPE_USER_INTRO_PATTERNS,
    INTRO_VOLATILE_PATTERNS,
    META_DISCLAIMER_PATTERNS,
    USER_TECH_JARGON_PATTERNS,
    classify_doc_tier,
    should_skip_rel_path,
)

__version__ = "12.0.5"

_LINK_RE = re.compile(r"\[[^\]]*\]\(([^)#\s]+)(?:#[^)\s]*)?\)")
_ANCHOR_RE = re.compile(r"\[[^\]]*\]\(#([^)\s]+)\)")
_WF_BADGE_RE = re.compile(
    r"img\.shields\.io/github/actions/workflow/status/([^/]+/[^/]+)/([^/?\s)]+)"
)
_SHIELDS_BADGE_RE = re.compile(r"https?://img\.shields\.io/[^\s)\"'>]+")
_IGNORE_PREFIXES = (
    "http://",
    "https://",
    "mailto:",
    "tel:",
    "data:",
    "conversation://",
    "file://",
)
_FENCE_RE = re.compile(r"^ {0,3}(`{3,}|~{3,})")


@dataclass(frozen=True)
class Violation:
    path: str
    line: int
    rule_id: str
    message: str

    def format(self) -> str:
        return f"{self.path}:{self.line} [{self.rule_id}] {self.message}"


def _load_cfg(repo_root: Path) -> dict[str, Any]:
    try:
        from scripts.repo_config import load_repo_config
    except ImportError:
        try:
            from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]
        except ImportError:
            return {}
    return load_repo_config(repo_root)


def _detect_canonical_slug(repo_root: Path, cfg: dict[str, Any]) -> str:
    identity_file = repo_root / "app-identity.json"
    if identity_file.is_file():
        try:
            data = json.loads(identity_file.read_text(encoding="utf-8-sig"))
            if isinstance(data, dict) and str(data.get("repoSlug") or "").strip():
                return str(data["repoSlug"]).strip()
        except (OSError, json.JSONDecodeError) as exc:
            _LOGGER.debug("Ignoring unreadable %s: %s", identity_file, exc)
    readme_cfg = cfg.get("readme") if isinstance(cfg.get("readme"), dict) else {}
    if readme_cfg.get("repo_slug"):
        return str(readme_cfg["repo_slug"]).strip()
    owner = str(readme_cfg.get("owner") or "").strip()
    name = str(readme_cfg.get("repo_name") or "").strip()
    if owner and name:
        return f"{owner}/{name}"
    try:
        res = subprocess.run(
            ["git", "-C", str(repo_root), "remote", "get-url", "origin"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        m = re.search(
            r"github\.com[:/]([^/\s]+/[^/\s]+?)(?:\.git)?/?$",
            (res.stdout or "").strip(),
        )
        if m:
            return m.group(1)
    except (OSError, subprocess.SubprocessError) as exc:
        _LOGGER.debug("git remote detection failed in %s: %s", repo_root, exc)
    env_repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    return env_repo if "/" in env_repo else ""


def _strip_code_keep_lines(text: str) -> tuple[list[str], list[bool]]:
    """Return lines with fenced code blocks blanked and per-line ignore flags."""
    raw_lines = text.splitlines()
    clean_lines: list[str] = []
    ignore_flags: list[bool] = []
    in_fence = False
    fence_char = ""
    fence_len = 0
    ignore_next = False
    for line in raw_lines:
        ignore_flags.append(ignore_next)
        ignore_next = "docs-quality: ignore-next-line" in line
        m = _FENCE_RE.match(line)
        if m:
            token = m.group(1)
            if not in_fence:
                in_fence = True
                fence_char = token[0]
                fence_len = len(token)
            elif token[0] == fence_char and len(token) >= fence_len:
                in_fence = False
            clean_lines.append("")
            continue
        if in_fence:
            clean_lines.append("")
            continue
        # Blank inline code spans to avoid flagging code literals/identifiers
        clean_lines.append(re.sub(r"`[^`\n]+`", " ", line))
    return clean_lines, ignore_flags


def _github_heading_slug(raw_heading: str) -> str:
    text = re.sub(r"!\[[^\]]*\]\([^)]+\)", "", raw_heading)
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    text = re.sub(r"<[^>]+>", "", text).strip().lower()
    # Strip punctuation/emojis while keeping word chars, spaces, hyphens, underscores
    cleaned = "".join(ch for ch in text if ch.isalnum() or ch in " -_")
    # GitHub replaces each space with '-' without collapsing consecutive spaces
    return cleaned.replace(" ", "-")


def _collect_heading_anchors(raw_text: str) -> set[str]:
    anchors: set[str] = set()
    counts: dict[str, int] = {}
    in_fence = False
    for line in raw_text.splitlines():
        if _FENCE_RE.match(line):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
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


def _detect_license_type(repo_root: Path) -> str:
    for name in ("LICENSE", "LICENSE.md", "LICENSE.txt"):
        lic = repo_root / name
        if not lic.is_file():
            continue
        head = lic.read_text(encoding="utf-8-sig", errors="ignore")[:1000].lower()
        if "gnu general public license" in head:
            return "GPL"
        if "gnu affero general public license" in head:
            return "AGPL"
        if "apache license" in head and "version 2.0" in head:
            return "Apache-2.0"
        if "mit license" in head or "permission is hereby granted, free of charge" in head:
            return "MIT"
    return ""


def _check_prose_lines(
    rel_path: str,
    tier: str,
    clean_lines: list[str],
    raw_lines: list[str],
    ignore_flags: list[bool],
) -> list[Violation]:
    violations: list[Violation] = []
    seen_first_h2 = False
    in_support_section = False
    for idx, (clean, raw, ignored) in enumerate(
        zip(clean_lines, raw_lines, ignore_flags), start=1
    ):
        if ignored:
            continue
        stripped = raw.strip()
        if stripped.startswith("## "):
            seen_first_h2 = True
            in_support_section = "support" in stripped.lower()
        if not clean.strip():
            continue
        # Strip markdown link URLs so filenames/slugs are not flagged as prose hype/meta
        prose = re.sub(r"\]\([^)]+\)", "]()", clean)
        # DOC001: German prose detection
        if GERMAN_WORD_RE.search(prose):
            violations.append(
                Violation(rel_path, idx, "DOC001", f"Non-English (German) word detected: {prose.strip()[:80]}")
            )
        else:
            words = re.findall(r"[a-zäöüß]+", prose.lower())
            hits = {w for w in words if w in GERMAN_STOPWORDS}
            if len(hits) >= 3:
                violations.append(
                    Violation(rel_path, idx, "DOC001", f"Non-English (German) sentence detected: {sorted(hits)[:5]}")
                )
        # DOC002: Meta / defensive disclaimers
        for label, pat in META_DISCLAIMER_PATTERNS:
            if pat.search(prose):
                violations.append(Violation(rel_path, idx, "DOC002", f"Forbidden {label}"))
        # DOC003: Hype / marketing exaggeration
        for label, pat in HYPE_ALL_PATTERNS:
            if pat.search(prose):
                violations.append(Violation(rel_path, idx, "DOC003", f"Forbidden {label}"))
        if tier == "user" and not seen_first_h2:
            for label, pat in HYPE_USER_INTRO_PATTERNS:
                if pat.search(prose):
                    violations.append(Violation(rel_path, idx, "DOC003", f"Forbidden {label}"))
        # DOC004: Volatile hardcoded versions/counts in user-facing intro
        if tier == "user" and not seen_first_h2:
            for label, pat in INTRO_VOLATILE_PATTERNS:
                if pat.search(raw):
                    violations.append(Violation(rel_path, idx, "DOC004", label))
        # DOC005: Developer/bot/implementation jargon in README.md
        if rel_path == "README.md":
            for label, pat in USER_TECH_JARGON_PATTERNS:
                if pat.search(raw if label.startswith("bot commands") else prose):
                    violations.append(Violation(rel_path, idx, "DOC005", label))
        # BADGE003: Enforce flat-square style in README.md outside Support buttons
        if rel_path == "README.md" and not in_support_section:
            for url in _SHIELDS_BADGE_RE.findall(raw):
                if "style=" in url and "style=flat-square" not in url:
                    violations.append(
                        Violation(rel_path, idx, "BADGE003", f"Badge must use style=flat-square: {url[:80]}")
                    )
    return violations


def _check_badges_and_links(
    repo_root: Path,
    rel_path: str,
    raw_text: str,
    raw_lines: list[str],
    ignore_flags: list[bool],
    *,
    canonical_slug: str,
    existing_wfs: set[str],
    is_private: bool,
) -> list[Violation]:
    violations: list[Violation] = []
    file_dir = (repo_root / rel_path).parent
    in_fence = False
    for idx, (raw, ignored) in enumerate(zip(raw_lines, ignore_flags), start=1):
        if _FENCE_RE.match(raw):
            in_fence = not in_fence
            continue
        if in_fence or ignored:
            continue
        # Strip inline code spans so doc specs/examples in backticks are not flagged as live badges
        badge_line = re.sub(r"`[^`\n]+`", " ", raw)
        # BADGE001: Forbidden/broken badge URLs
        for label, pat in BADGE_FORBIDDEN_PATTERNS:
            if pat.search(badge_line):
                violations.append(Violation(rel_path, idx, "BADGE001", f"Forbidden badge: {label}"))
        # BADGE002: Workflow badge slug & existence
        for w_slug, wf_file in _WF_BADGE_RE.findall(badge_line):
            if wf_file not in existing_wfs:
                violations.append(
                    Violation(rel_path, idx, "BADGE002", f"Workflow badge targets missing file: {wf_file}")
                )
            if canonical_slug and w_slug.lower() != canonical_slug.lower():
                violations.append(
                    Violation(
                        rel_path,
                        idx,
                        "BADGE002",
                        f"Workflow badge slug '{w_slug}' != canonical '{canonical_slug}'",
                    )
                )
        # BADGE004: Private repo dynamic GitHub badges
        if is_private and "img.shields.io/github/" in badge_line:
            violations.append(
                Violation(rel_path, idx, "BADGE004", "Private repo must not use dynamic img.shields.io/github/ badge")
            )
        # LINK001: Relative file links (strip inline code & jinja)
        line_no_code = re.sub(r"`[^`\n]+`", " ", re.sub(r"\{\{.*?\}\}", "", raw))
        for m in _LINK_RE.finditer(line_no_code):
            target = m.group(1).strip()
            if not target or target.startswith(_IGNORE_PREFIXES):
                continue
            if "{{" in target or (target.startswith("{") and target.endswith("}")):
                continue
            candidate = (repo_root / target.lstrip("/")) if target.startswith("/") else (file_dir / target)
            if not candidate.resolve().exists():
                violations.append(
                    Violation(rel_path, idx, "LINK001", f"Broken relative link: {target}")
                )
    # LINK002: Same-file anchors in README.md
    if rel_path == "README.md":
        anchors = _collect_heading_anchors(raw_text)
        in_fence = False
        for idx, (raw, ignored) in enumerate(zip(raw_lines, ignore_flags), start=1):
            if _FENCE_RE.match(raw):
                in_fence = not in_fence
                continue
            if in_fence or ignored:
                continue
            line_no_code = re.sub(r"`[^`\n]+`", " ", raw)
            for anchor in _ANCHOR_RE.findall(line_no_code):
                if anchor.lower() not in anchors:
                    violations.append(
                        Violation(rel_path, idx, "LINK002", f"Broken internal anchor: #{anchor}")
                    )
    return violations


def _check_readme_style(
    repo_root: Path,
    raw_text: str,
    raw_lines: list[str],
    dq_cfg: dict[str, Any],
) -> list[Violation]:
    violations: list[Violation] = []
    if not any(re.match(r"^#\s+\S+", ln) for ln in raw_lines):
        violations.append(Violation("README.md", 1, "STYLE001", "README.md is missing an H1 title"))
    require_emojis = bool(dq_cfg.get("require_heading_emojis", True))
    if require_emojis:
        in_fence = False
        for idx, ln in enumerate(raw_lines, start=1):
            if _FENCE_RE.match(ln):
                in_fence = not in_fence
                continue
            if in_fence:
                continue
            m = re.match(r"^##\s+(.+?)\s*$", ln)
            if m and not HEADING_EMOJI_RE.match(m.group(1)):
                violations.append(
                    Violation("README.md", idx, "STYLE001", f"H2 heading should start with standard emoji: ## {m.group(1)}")
                )
    lic_type = _detect_license_type(repo_root)
    if lic_type == "GPL" and re.search(r"Distributed under the \[MIT License\]", raw_text):
        violations.append(
            Violation("README.md", 1, "STYLE001", "README claims MIT License but LICENSE file is GPL")
        )
    elif lic_type == "Apache-2.0" and re.search(r"Distributed under the \[MIT License\]", raw_text):
        violations.append(
            Violation("README.md", 1, "STYLE001", "README claims MIT License but LICENSE file is Apache-2.0")
        )
    return violations


def check_repo(
    repo_root: Path,
    *,
    badges_only: bool = False,
    files: list[str] | None = None,
) -> list[Violation]:
    """Run all configured documentation quality checks on ``repo_root``."""
    cfg = _load_cfg(repo_root)
    dq_cfg = cfg.get("docs_quality") if isinstance(cfg.get("docs_quality"), dict) else {}
    excludes = [str(x) for x in (dq_cfg.get("exclude") or []) if isinstance(x, str)]
    canonical_slug = _detect_canonical_slug(repo_root, cfg)
    is_private = cfg.get("private") is True
    wf_dir = repo_root / ".github" / "workflows"
    existing_wfs = {p.name for p in wf_dir.glob("*.y*ml")} if wf_dir.is_dir() else set()

    if files:
        targets = [Path(f) if Path(f).is_absolute() else (repo_root / f) for f in files]
    else:
        targets = [p for p in sorted(repo_root.rglob("*.md")) if p.is_file()]

    violations: list[Violation] = []
    for path in targets:
        try:
            rel_path = path.resolve().relative_to(repo_root.resolve()).as_posix()
        except ValueError:
            continue
        if should_skip_rel_path(rel_path):
            continue
        if any(fnmatch.fnmatch(rel_path, pat) for pat in excludes):
            continue
        raw_text = path.read_text(encoding="utf-8-sig", errors="replace")
        raw_lines = raw_text.splitlines()
        clean_lines, ignore_flags = _strip_code_keep_lines(raw_text)
        tier = classify_doc_tier(rel_path)

        violations.extend(
            _check_badges_and_links(
                repo_root,
                rel_path,
                raw_text,
                raw_lines,
                ignore_flags,
                canonical_slug=canonical_slug,
                existing_wfs=existing_wfs,
                is_private=is_private,
            )
        )
        if not badges_only:
            violations.extend(_check_prose_lines(rel_path, tier, clean_lines, raw_lines, ignore_flags))
            if rel_path == "README.md":
                violations.extend(_check_readme_style(repo_root, raw_text, raw_lines, dq_cfg))
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path("."), help="Repository root")
    parser.add_argument("--badges-only", action="store_true", help="Only validate badges and links")
    parser.add_argument("--json", action="store_true", help="Emit violations as JSON")
    parser.add_argument("files", nargs="*", help="Optional subset of markdown paths")
    args = parser.parse_args(argv)
    violations = check_repo(
        args.repo_root.resolve(),
        badges_only=args.badges_only,
        files=args.files or None,
    )
    if args.json:
        print(json.dumps([asdict(v) for v in violations], indent=2))
    else:
        for v in violations:
            print(v.format(), file=sys.stderr)
        if violations:
            print(f"\nFound {len(violations)} documentation quality violation(s).", file=sys.stderr)
    return 1 if violations else 0


if __name__ == "__main__":
    raise SystemExit(main())
