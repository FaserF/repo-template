#!/usr/bin/env python3
"""Universal Multi-Language Project Statistics Collector (v2 unified schema).

Compatible with repo-template (`code.by_group`, `tests.{files,cases}`),
AegisBot (`code.{backend,frontend,other}.subareas`, contributors, deps), and
ShieldDNS (`code.{backend,frontend,other,total}`, `tests.{backend,frontend,total}`).
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import re
import sys
from pathlib import Path
from typing import Any

try:
    from scripts.stats_meta import (
        collect_contributors,
        collect_dependencies,
        get_git_info,
        should_skip_stats_write,
        update_readme,
        write_meta_outputs,
    )
except ImportError:
    from stats_meta import (  # type: ignore[import-not-found,no-redef]
        collect_contributors,
        collect_dependencies,
        get_git_info,
        should_skip_stats_write,
        update_readme,
        write_meta_outputs,
    )

__version__ = "12.6.10"

EXT_GROUPS: dict[str, set[str]] = {
    "python": {".py"},
    "web": {".js", ".jsx", ".ts", ".tsx", ".mjs", ".cjs", ".css", ".scss", ".astro", ".html"},
    "go": {".go"},
    "kotlin": {".kt", ".kts", ".xml"},
    "rust": {".rs"},
    "dotnet": {".cs"},
    "dart": {".dart"},
    "php": {".php"},
    "docker": set(),
    "shell": {".sh", ".ps1"},
    "docs": {".md", ".mdx"},
    "config": {".yml", ".yaml", ".toml", ".json"},
}
EXCLUDE_DIRS = {
    ".git", "node_modules", "dist", "build", "coverage", ".pytest_cache", ".mypy_cache",
    ".ruff_cache", "__pycache__", ".venv", "venv", ".astro", ".dart_tool", ".gradle",
    "bin", "obj", "target", ".tmp-e2e-shots", ".tmp-ui-shots",
}
EXCLUDE_FILE_SUFFIXES = (".g.dart", ".freezed.dart")
EXCLUDE_FILE_NAMES = frozenset({
    "project_stats.json", "contributors.json", "contributors_fallback.json", "dependencies.json",
})
TEST_PATTERNS: dict[str, re.Pattern[str]] = {
    ".py": re.compile(r"^\s*(?:async\s+)?def\s+test_", re.MULTILINE),
    ".js": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".jsx": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".ts": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".tsx": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".mjs": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".go": re.compile(r"^func\s+Test\w+\(", re.MULTILINE),
    ".kt": re.compile(r"@Test\b"),
    ".kts": re.compile(r"@Test\b"),
    ".rs": re.compile(r"#\[(?:tokio::)?test\]"),
    ".cs": re.compile(r"\[(?:Fact|Theory|Test|TestMethod)(?:\([^\]]*\))?\]"),
    ".dart": re.compile(r"^\s*test(?:Widgets)?\s*\(", re.MULTILINE),
    ".php": re.compile(r"function\s+test\w+\(|@test\b"),
}
_DEFAULT_BACKEND_DIRS = ("backend", "server", "api", "custom_components", "src/backend")
_DEFAULT_FRONTEND_DIRS = ("frontend", "web", "ui", "frontend-template", "src/frontend")
_DOCKER_COMPOSE_RE = re.compile(r"^(?:docker-)?compose(?:[.\-][^/]+)?\.ya?ml$", re.IGNORECASE)
_TEST_DIR_NAMES = frozenset({"tests", "test", "__tests__", "androidtest", "integration_test"})
_FRONTEND_GROUPS = frozenset({"web", "dart"})
_OTHER_GROUPS = frozenset({"docs", "config", "shell", "docker"})


def load_stats_config(repo_root: Path, config_path: Path | None = None) -> dict[str, Any]:
    """Load declarative ``.github/stats-config.json`` if present."""
    target = config_path or (repo_root / ".github" / "stats-config.json")
    if not target.is_file():
        return {}
    try:
        data = json.loads(target.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}


def _classify_file_group(fname: str, ext: str) -> str | None:
    low = fname.lower()
    if low == "dockerfile" or low.startswith("dockerfile.") or _DOCKER_COMPOSE_RE.match(low):
        return "docker"
    return next((g for g, exts in EXT_GROUPS.items() if ext in exts), None)


def _count_clean_lines(content: str, strip_ps_sig: bool) -> int:
    if not strip_ps_sig:
        return sum(1 for line in content.splitlines() if line.strip())
    count, in_sig = 0, False
    for line in content.splitlines():
        s = line.strip()
        if not s:
            continue
        if "# SIG # Begin signature block" in s:
            in_sig = True
        elif "# SIG # End signature block" in s:
            in_sig = False
        elif not in_sig:
            count += 1
    return count


def _count_ha_addons(repo_root: Path, exclude_dirs: set[str]) -> int:
    """Count Home Assistant add-on directories containing config + Dockerfile/build metadata."""
    folders = [repo_root, *(c for c in sorted(repo_root.iterdir()) if c.is_dir() and c.name not in exclude_dirs)]
    if (addons_dir := repo_root / "addons").is_dir():
        folders.extend(c for c in sorted(addons_dir.iterdir()) if c.is_dir() and c.name not in exclude_dirs)
    seen: set[Path] = set()
    count = 0
    for folder in folders:
        if folder in seen:
            continue
        seen.add(folder)
        cfg = next((folder / n for n in ("config.yaml", "config.yml", "config.json") if (folder / n).is_file()), None)
        if cfg is None:
            continue
        if (folder / "Dockerfile").is_file() or (folder / "build.yaml").is_file():
            count += 1
            continue
        try:
            text = cfg.read_text(encoding="utf-8", errors="ignore")
            if "slug:" in text and "version:" in text:
                count += 1
        except OSError:
            continue
    return count


def _compile_subareas(raw: Any) -> tuple[dict[str, list[tuple[str, re.Pattern[str]]]], list[tuple[str, re.Pattern[str]]]]:
    nested: dict[str, list[tuple[str, re.Pattern[str]]]] = {}
    flat: list[tuple[str, re.Pattern[str]]] = []
    if isinstance(raw, dict):
        for key, val in raw.items():
            if isinstance(val, dict) and key in ("backend", "frontend", "other"):
                nested[key] = [(str(n), re.compile(str(p))) for n, p in val.items()]
            elif isinstance(val, str):
                flat.append((str(key), re.compile(val)))
    return nested, flat


def _classify_area_and_subarea(
    rel_posix: str, group: str, backend_dirs: tuple[str, ...], frontend_dirs: tuple[str, ...],
    nested_sub: dict[str, list[tuple[str, re.Pattern[str]]]], flat_sub: list[tuple[str, re.Pattern[str]]],
) -> tuple[str, str]:
    rel_low = rel_posix.lower()
    if any(rel_low == d or rel_low.startswith(d + "/") for d in frontend_dirs):
        area = "frontend"
    elif any(rel_low == d or rel_low.startswith(d + "/") for d in backend_dirs):
        area = "backend"
    elif rel_low.startswith(("docs/", "scripts/", ".github/")) or group in _OTHER_GROUPS:
        area = "other"
    else:
        area = "frontend" if group in _FRONTEND_GROUPS else "backend"
    for name, pat in (*nested_sub.get(area, ()), *flat_sub):
        if pat.search(rel_posix):
            return area, name
    if area == "other":
        for prefix, label in (("docs/", "Documentation"), ("scripts/", "Scripts & Automation"), (".github/", "CI/CD Configuration")):
            if rel_low.startswith(prefix):
                return area, label
        return area, "Project Configuration"
    return area, group.capitalize()


def _is_test_file(fname: str, rel_parts: tuple[str, ...]) -> bool:
    low = fname.lower()
    return (
        low.startswith("test_") or ".test." in low or ".spec." in low
        or low.endswith(("_test.go", "tests.cs", "test.cs", "_test.dart", "test.kt", "tests.kt", "_test.rs"))
        or any(part.lower() in _TEST_DIR_NAMES for part in rel_parts[:-1])
    )


def collect_stats(repo_root: Path, *, config_path: Path | None = None) -> dict[str, Any]:
    """Collect unified v2 file, LOC, subarea, git, add-on, and test statistics."""
    cfg = load_stats_config(repo_root, config_path)
    exclude_dirs = set(EXCLUDE_DIRS) | {str(d) for d in cfg.get("exclude_dirs", ())}
    backend_dirs = tuple(str(d).strip("/").lower() for d in cfg.get("backend_dirs", _DEFAULT_BACKEND_DIRS))
    frontend_dirs = tuple(str(d).strip("/").lower() for d in cfg.get("frontend_dirs", _DEFAULT_FRONTEND_DIRS))
    nested_sub, flat_sub = _compile_subareas(cfg.get("subareas"))
    version_file = repo_root / "VERSION"
    version = version_file.read_text(encoding="utf-8").strip() if version_file.is_file() else "unknown"
    commit_id, commit_count = get_git_info(repo_root)

    by_group: dict[str, dict[str, int]] = {g: {"files": 0, "lines": 0} for g in EXT_GROUPS}
    areas: dict[str, dict[str, Any]] = {k: {"files": 0, "lines": 0, "subareas": {}} for k in ("backend", "frontend", "other")}
    test_areas: dict[str, dict[str, int]] = {
        "backend": {"files": 0, "tests": 0, "cases": 0}, "frontend": {"files": 0, "tests": 0, "cases": 0}
    }

    for root_str, dirs, files in os.walk(repo_root):
        dirs[:] = sorted(d for d in dirs if d not in exclude_dirs)
        for fname in sorted(files):
            if fname in EXCLUDE_FILE_NAMES or fname.lower().endswith(EXCLUDE_FILE_SUFFIXES):
                continue
            path = Path(root_str) / fname
            ext = path.suffix.lower()
            group = _classify_file_group(fname, ext)
            if group is None:
                continue
            try:
                content = path.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            loc = _count_clean_lines(content, strip_ps_sig=(ext == ".ps1"))
            rel = path.relative_to(repo_root)
            by_group[group]["files"] += 1
            by_group[group]["lines"] += loc
            area, subarea = _classify_area_and_subarea(rel.as_posix(), group, backend_dirs, frontend_dirs, nested_sub, flat_sub)
            areas[area]["files"] += 1
            areas[area]["lines"] += loc
            sub_bucket = areas[area]["subareas"].setdefault(subarea, {"files": 0, "lines": 0})
            sub_bucket["files"] += 1
            sub_bucket["lines"] += loc

            if (pat := TEST_PATTERNS.get(ext)) is not None:
                is_test = _is_test_file(fname, rel.parts)
                matches = len(pat.findall(content)) if (is_test or ext == ".rs") else 0
                if is_test or (ext == ".rs" and matches > 0):
                    tb = "frontend" if (area == "frontend" or group in _FRONTEND_GROUPS) else "backend"
                    test_areas[tb]["files"] += 1
                    test_areas[tb]["tests"] += matches
                    test_areas[tb]["cases"] += matches

    t_files = test_areas["backend"]["files"] + test_areas["frontend"]["files"]
    t_cases = test_areas["backend"]["cases"] + test_areas["frontend"]["cases"]
    return {
        "repo": repo_root.name, "version": version, "commit_id": commit_id, "commit_count": commit_count,
        "generated_at": datetime.datetime.now(datetime.UTC).isoformat(),
        "addons_count": _count_ha_addons(repo_root, exclude_dirs),
        "code": {
            "by_group": {k: v for k, v in by_group.items() if v["files"] > 0},
            "backend": areas["backend"], "frontend": areas["frontend"], "other": areas["other"],
            "total": {"files": sum(v["files"] for v in areas.values()), "lines": sum(v["lines"] for v in areas.values())},
        },
        "tests": {
            "files": t_files, "cases": t_cases,
            "backend": test_areas["backend"], "frontend": test_areas["frontend"],
            "total": {"files": t_files, "tests": t_cases, "cases": t_cases},
        },
    }


def _write_json_file(path: Path, stats: dict[str, Any], no_churn: bool) -> None:
    if no_churn and should_skip_stats_write(path, stats):
        print(f"[collect_stats] Stats JSON unchanged, skipping write: {path}", file=sys.stderr)
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(stats, indent=2) + "\n", encoding="utf-8")
    print(f"[collect_stats] Stats JSON written to {path}", file=sys.stderr)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Collect unified v2 multi-language repository statistics.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--out", default="", help="Output JSON path")
    parser.add_argument("--json", action="store_true", help="Write JSON output using --out, config, or default")
    parser.add_argument("--contributors", action="store_true", help="Collect contributors.json metadata")
    parser.add_argument("--update-fallback", action="store_true", help="Update contributors_fallback.json")
    parser.add_argument("--deps", action="store_true", help="Collect dependencies.json metadata")
    parser.add_argument("--readme", action="store_true", help="Update README.md statistics section")
    parser.add_argument("--no-churn", action="store_true", help="Skip rewriting unchanged JSON files")
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve()
    cfg = load_stats_config(repo_root)
    stats = collect_stats(repo_root)
    out_arg = args.out or (str(cfg["out"]) if (args.json and cfg.get("out")) else "")
    if args.json and not out_arg:
        out_arg = str(repo_root / "frontend" / "src" / "assets" / "project_stats.json")
    out_path = (Path(out_arg) if Path(out_arg).is_absolute() else repo_root / out_arg) if out_arg else None

    if out_path is not None:
        _write_json_file(out_path, stats, args.no_churn)
        for extra in cfg.get("extra_outputs", ()) if args.json else ():
            ep = Path(str(extra))
            _write_json_file(ep if ep.is_absolute() else repo_root / ep, stats, args.no_churn)
        if args.contributors or args.update_fallback or args.deps:
            write_meta_outputs(
                repo_root, out_path.parent, write_contributors=args.contributors,
                update_fallback=args.update_fallback, write_deps=args.deps, no_churn=args.no_churn,
            )
    if args.readme:
        update_readme(repo_root, stats)
    if out_path is None and not args.readme:
        payload: dict[str, Any] = dict(stats)
        if args.contributors or args.update_fallback:
            payload["contributors"] = collect_contributors(repo_root) or []
        if args.deps:
            payload["dependencies"] = collect_dependencies(repo_root)
        print(json.dumps(payload, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
