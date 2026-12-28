#!/usr/bin/env python3
"""Centralized git-log changelog cache generator for Plugin Standard v2.0 (zero deps)."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path
from typing import Any
from urllib.parse import quote

SCHEMA_VERSION = "2.1"
__version__ = "12.4.2"
DEFAULT_APP_SCHEME = "faserf-app"
MAX_COMMITS = 15

CONV_TYPE_RE = re.compile(
    r"^(feat|fix|refactor|docs|chore|perf|test|style|build|ci)(?:\([^)]*\))?!?:\s*",
    re.IGNORECASE,
)
ISO_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def parse_commit_type(subject: str) -> str:
    """Return normalized conventional commit type or 'change'."""
    match = CONV_TYPE_RE.match(subject.strip())
    if not match:
        return "change"
    raw = match.group(1).lower()
    return raw if raw in {"feat", "fix", "refactor", "docs", "chore", "perf", "test"} else "change"


def _git_lines(repo_root: Path, args: list[str]) -> list[str]:
    try:
        proc = subprocess.run(
            ["git", *args],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
        )
    except OSError:
        return []
    if proc.returncode != 0:
        return []
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def collect_git_history(
    repo_root: Path,
    rel_target: str,
    repo_url: str,
    max_commits: int = MAX_COMMITS,
) -> dict[str, Any]:
    """Collect recent commits, created/updated ISO dates, and total commit count for a path."""
    clean_repo = repo_url.rstrip("/")
    log_lines = _git_lines(
        repo_root,
        [
            "log",
            "--follow",
            f"--max-count={max_commits}",
            "--format=%H%x1f%h%x1f%cs%x1f%s",
            "--",
            rel_target,
        ],
    )
    changelog: list[dict[str, str]] = []
    for line in log_lines:
        parts = line.split("\x1f", 3)
        if len(parts) != 4:
            continue
        sha, short_sha, date_str, subject = parts
        if not ISO_DATE_RE.match(date_str):
            continue
        changelog.append(
            {
                "date": date_str,
                "sha": sha,
                "short_sha": short_sha,
                "subject": subject,
                "type": parse_commit_type(subject),
                "commit_url": f"{clean_repo}/commit/{sha}" if clean_repo else "",
            }
        )

    added_lines = _git_lines(
        repo_root,
        ["log", "--diff-filter=A", "--follow", "--format=%cs", "--", rel_target],
    )
    valid_added = [d for d in added_lines if ISO_DATE_RE.match(d)]
    count_lines = _git_lines(repo_root, ["rev-list", "--count", "HEAD", "--", rel_target])
    commit_count = int(count_lines[0]) if count_lines and count_lines[0].isdigit() else len(changelog)

    return {
        "updated_at": changelog[0]["date"] if changelog else "",
        "created_at": valid_added[-1] if valid_added else (changelog[-1]["date"] if changelog else ""),
        "commit_count": max(commit_count, len(changelog)),
        "changelog": changelog,
    }


def build_plugin_urls(
    slug: str,
    rel_path: str,
    repo_url: str,
    site_url: str,
    app_scheme: str = DEFAULT_APP_SCHEME,
    kind: str = "plugin",
) -> dict[str, str]:
    """Build canonical public v2.0 URLs (unified /store/<slug>/ docs + /my/ links)."""
    clean_repo = repo_url.rstrip("/")
    clean_site = site_url.rstrip("/")
    enc = quote(slug, safe="-_")
    if kind == "audio":
        return {
            "store_url": f"{clean_site}/store/?tab=audio&q={enc}" if clean_site else "",
            "docs_url": f"{clean_site}/store/?tab=audio&q={enc}" if clean_site else "",
            "source_url": f"{clean_repo}/blob/main/{rel_path}" if clean_repo else "",
            "issues_url": f"{clean_repo}/issues/new?title={quote(f'[Audio Extension: {slug}] ', safe='')}&labels=plugin" if clean_repo else "",
            "my_url": f"{clean_site}/my/?redirect=audio&id={enc}" if clean_site else "",
            "app_link": f"{app_scheme}://store/audio/{enc}",
        }
    if kind == "example":
        return {
            "store_url": f"{clean_site}/store/?tab=examples&q={enc}" if clean_site else "",
            "docs_url": f"{clean_repo}/tree/main/{rel_path}" if clean_repo else "",
            "source_url": f"{clean_repo}/tree/main/{rel_path}" if clean_repo else "",
            "issues_url": f"{clean_repo}/issues/new?title={quote(f'[Plugin Example: {slug}] ', safe='')}&labels=plugin" if clean_repo else "",
            "my_url": f"{clean_site}/my/?redirect=store&tab=examples" if clean_site else "",
            "app_link": f"{app_scheme}://store?tab=official",
        }
    store_page = f"{clean_site}/store/{enc}/" if clean_site else ""
    return {
        "store_url": store_page,
        "docs_url": store_page,
        "source_url": f"{clean_repo}/tree/main/{rel_path}" if clean_repo else "",
        "issues_url": f"{clean_repo}/issues/new?title={quote(f'[Plugin: {slug}] ', safe='')}&labels=plugin" if clean_repo else "",
        "my_url": f"{clean_site}/my/?redirect=plugin&slug={enc}" if clean_site else "",
        "app_link": f"{app_scheme}://store/plugin/{enc}",
    }


def generate_changelog_cache(
    repo_root: Path,
    *,
    plugins_dir: Path | None = None,
    site_url: str = "",
    app_scheme: str = DEFAULT_APP_SCHEME,
    max_commits: int = MAX_COMMITS,
) -> dict[str, Any]:
    """Build deterministic v2.0 changelog cache dict for plugins, audio extensions, and examples."""
    pdir = (plugins_dir or (repo_root / "plugins")).resolve()
    repo_file = pdir / "repository.json"
    repo_meta = json.loads(repo_file.read_text(encoding="utf-8"))
    repo_url = str(repo_meta.get("url") or "").rstrip("/")
    rel_plugins_root = pdir.relative_to(repo_root.resolve()).as_posix()

    plugins_out: dict[str, dict[str, Any]] = {}
    for entry in sorted(repo_meta.get("plugins", []), key=lambda x: str(x.get("slug", ""))):
        slug = str(entry.get("slug") or "").strip()
        rel_sub = str(entry.get("path") or slug).strip("/")
        if not slug or ".." in rel_sub:
            continue
        rel_target = f"{rel_plugins_root}/{rel_sub}"
        hist = collect_git_history(repo_root, rel_target, repo_url, max_commits=max_commits)
        urls = build_plugin_urls(slug, rel_target, repo_url, site_url, app_scheme, kind="plugin")
        plugins_out[slug] = {
            "slug": slug,
            "version": str(entry.get("version") or "0.0.0"),
            "path": rel_sub,
            **hist,
            **urls,
        }

    audio_out: dict[str, dict[str, Any]] = {}
    audio_index_rel = str(repo_meta.get("audio_extensions_index") or "").strip("/")
    audio_index_path = pdir / audio_index_rel if audio_index_rel else None
    if audio_index_path and audio_index_path.is_file():
        audio_data = json.loads(audio_index_path.read_text(encoding="utf-8"))
        for ext in sorted(audio_data.get("extensions", []), key=lambda x: str(x.get("id", ""))):
            ext_id = str(ext.get("id") or "").strip()
            script_rel = str(ext.get("script_path") or ext.get("script") or "").strip("/")
            if not ext_id or ".." in script_rel:
                continue
            rel_base = f"{rel_plugins_root}/{Path(audio_index_rel).parent.as_posix()}"
            rel_target = f"{rel_base}/{script_rel}" if script_rel else f"{rel_plugins_root}/{audio_index_rel}"
            hist = collect_git_history(repo_root, rel_target, repo_url, max_commits=max_commits)
            urls = build_plugin_urls(ext_id, rel_target, repo_url, site_url, app_scheme, kind="audio")
            audio_out[ext_id] = {
                "id": ext_id,
                "version": str(ext.get("version") or "0.0.0"),
                "script_path": script_rel,
                **hist,
                **urls,
            }

    examples_out: dict[str, dict[str, Any]] = {}
    examples_dir = pdir / "examples"
    if examples_dir.is_dir():
        for child in sorted(examples_dir.iterdir(), key=lambda p: p.name):
            if not child.is_dir() or not (child / "config.yaml").is_file():
                continue
            slug = child.name
            rel_target = f"{rel_plugins_root}/examples/{slug}"
            hist = collect_git_history(repo_root, rel_target, repo_url, max_commits=max_commits)
            urls = build_plugin_urls(slug, rel_target, repo_url, site_url, app_scheme, kind="example")
            examples_out[slug] = {"slug": slug, "path": f"examples/{slug}", **hist, **urls}

    return {
        "schema_version": SCHEMA_VERSION,
        "repo_url": repo_url,
        "site_url": site_url.rstrip("/"),
        "app_scheme": app_scheme,
        "plugins": dict(sorted(plugins_out.items())),
        "audio_extensions": dict(sorted(audio_out.items())),
        "examples": dict(sorted(examples_out.items())),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate plugins/changelog-cache.json (v2.0) from git log.")
    parser.add_argument("--repo-root", type=Path, default=Path.cwd())
    parser.add_argument("--plugins-dir", type=Path, default=None)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--site-url", default="")
    parser.add_argument("--app-scheme", default=DEFAULT_APP_SCHEME)
    parser.add_argument("--max-commits", type=int, default=MAX_COMMITS)
    parser.add_argument("--check", action="store_true", help="Fail if output is missing or out of date.")
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    plugins_dir = (args.plugins_dir or (repo_root / "plugins")).resolve()
    out_path = (args.output or (plugins_dir / "changelog-cache.json")).resolve()
    payload = generate_changelog_cache(
        repo_root,
        plugins_dir=plugins_dir,
        site_url=args.site_url,
        app_scheme=args.app_scheme,
        max_commits=args.max_commits,
    )
    rendered = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"

    if args.check:
        if not out_path.is_file():
            print(f"plugin_changelog: MISSING {out_path}", file=sys.stderr)
            return 1
        shallow = _git_lines(repo_root, ["rev-parse", "--is-shallow-repository"])
        if shallow and shallow[0] == "true":
            existing_obj = json.loads(out_path.read_text(encoding="utf-8"))
            if existing_obj.get("schema_version") != SCHEMA_VERSION or not isinstance(existing_obj.get("plugins"), dict):
                print(f"plugin_changelog: INVALID {out_path}", file=sys.stderr)
                return 1
            print(
                f"plugin_changelog: OK (shallow clone, schema v{SCHEMA_VERSION}, "
                f"{len(existing_obj['plugins'])} plugins)"
            )
            return 0
        if out_path.read_text(encoding="utf-8") != rendered:
            print(f"plugin_changelog: STALE {out_path}", file=sys.stderr)
            return 1
        print(
            f"plugin_changelog: OK ({len(payload['plugins'])} plugins, "
            f"{len(payload['audio_extensions'])} audio, {len(payload['examples'])} examples)"
        )
        return 0

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(rendered, encoding="utf-8")
    print(
        f"plugin_changelog: wrote {out_path} ({len(payload['plugins'])} plugins, "
        f"{len(payload['audio_extensions'])} audio, {len(payload['examples'])} examples)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
