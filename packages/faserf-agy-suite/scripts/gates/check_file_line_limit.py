#!/usr/bin/env python3
"""Universal <= 500-line file limit guard for code, docs, rules, skills, workflows & tests."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from dataclasses import asdict, dataclass
from pathlib import Path

__version__ = "12.7.6"

DEFAULT_MAX_LINES = 500
HARD_MAX_LINES = 500
MIN_REASON_LEN = 8

SKIP_DIRS = frozenset(
    {
        ".git",
        ".venv",
        ".mypy_cache",
        ".pytest_cache",
        ".astro",
        "__pycache__",
        "node_modules",
        "dist",
        "build",
        "dist_py",
        "coverage",
        "bin",
        "obj",
    }
)
AUTO_EXCLUDE_BASENAMES = frozenset(
    {
        "changelog.md",
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "uv.lock",
        "cargo.lock",
        "pubspec.lock",
        "go.sum",
        "strings.json",
        "strings.xml",
        "services.yaml",
        "coverage.xml",
        "demo-data.json",
        "project_manifest.json",
        "changelog-cache.json",
        "subapps_catalog.json",
        "virtual-subapps.v1.json",
        "ui-core.js",
    }
)
AUTO_EXCLUDE_PREFIXES = ("license", "notice", "third_party", "copying")
AUTO_EXCLUDE_PATH_FRAGMENTS = (
    "/translations/",
    "/locales/",
    "/i18n/",
    "/resources/i18n/",
    "/vendor/",
    "/static/assets/",
    "/static/dashboard/",
    "/static/panel/",
    "/node_modules/",
    "/dist/",
    "/build/",
    "/.venv/",
    "/.git/",
)
AUTO_EXCLUDE_SUFFIXES = (
    ".min.js",
    ".min.css",
    ".bundle.js",
    ".bundle.css",
    ".map",
    ".d.ts",
    ".lock",
    ".svg",
)
BINARY_EXTS = frozenset(
    {
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".ico",
        ".webp",
        ".woff",
        ".woff2",
        ".ttf",
        ".otf",
        ".pdf",
        ".zip",
        ".whl",
        ".gz",
        ".tar",
        ".mp4",
        ".mp3",
        ".db",
        ".sqlite",
        ".glb",
        ".exe",
        ".dll",
        ".pdb",
        ".so",
        ".dylib",
        ".bin",
        ".pyc",
        ".class",
        ".jar",
    }
)
CODE_EXTS = frozenset(
    {
        ".py",
        ".ts",
        ".tsx",
        ".js",
        ".jsx",
        ".mjs",
        ".cjs",
        ".go",
        ".cs",
        ".rs",
        ".dart",
        ".kt",
        ".java",
        ".cpp",
        ".c",
        ".h",
        ".hpp",
        ".php",
        ".sh",
        ".ps1",
        ".pl",
        ".rb",
    }
)


@dataclass(frozen=True)
class Violation:
    """Single file exceeding the configured line limit."""

    path: str
    lines: int
    limit: int
    hint: str


def _normalize_rel(rel: str) -> str:
    norm = rel.replace("\\", "/")
    while norm.startswith("./"):
        norm = norm[2:]
    return norm.lstrip("/")


def is_auto_excluded(rel_path: str) -> bool:
    """Return True for standard non-modular, generated, legal, i18n, or binary assets."""
    norm = _normalize_rel(rel_path)
    low = norm.lower()
    padded = f"/{low}"
    name = low.rsplit("/", 1)[-1]
    if name in AUTO_EXCLUDE_BASENAMES:
        return True
    if name.startswith(AUTO_EXCLUDE_PREFIXES):
        return True
    if any(frag in padded for frag in AUTO_EXCLUDE_PATH_FRAGMENTS):
        return True
    if low.startswith("publish/") and low.endswith(".xml"):
        return True
    if low.endswith(AUTO_EXCLUDE_SUFFIXES):
        return True
    if "lock" in name and name.endswith(".json"):
        return True
    _, dot, ext = name.rpartition(".")
    return bool(dot and f".{ext}" in BINARY_EXTS)


def _is_binary_file(path: Path) -> bool:
    try:
        with path.open("rb") as fh:
            chunk = fh.read(8192)
    except OSError:
        return True
    return b"\x00" in chunk


def _split_hint(rel_path: str) -> str:
    low = _normalize_rel(rel_path).lower()
    if low.startswith(".github/workflows/") and low.endswith((".yml", ".yaml")):
        return "Extract inline scripts into scripts/*.py or split reusable workflows."
    if low.endswith("skill.md") or "/skills/" in f"/{low}" or "/rules/" in f"/{low}":
        return (
            "Keep concise index in SKILL.md/rule and move details to references/*.md."
        )
    if low.endswith((".md", ".mdx")):
        return "Split into concise index plus linked docs/*.md sub-pages."
    if "/tests/" in f"/{low}" or low.endswith(("_test.go", ".test.ts", ".test.js")):
        return "Split test suite into cohesive feature-focused test modules."
    _, dot, ext = low.rpartition(".")
    if dot and f".{ext}" in CODE_EXTS:
        return "Split into cohesive sub-modules/partials and re-export public API."
    return "Split large file into smaller cohesive units."


def _parse_fallback_yaml(text: str) -> dict[str, object]:
    """Minimal fallback parser for line_limit block when PyYAML is unavailable."""
    max_lines: int | None = None
    excludes: list[dict[str, str]] = []
    in_section = False
    in_exclude = False
    cur: dict[str, str] | None = None
    for raw in text.splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip())
        stripped = raw.strip()
        if indent == 0:
            if cur is not None:
                excludes.append(cur)
                cur = None
            in_section = stripped.startswith("line_limit:")
            in_exclude = False
            continue
        if not in_section:
            continue
        if stripped.startswith("max_lines:"):
            val = stripped.split(":", 1)[1].split("#", 1)[0].strip()
            if val.isdigit():
                max_lines = int(val)
        elif stripped.startswith("exclude:"):
            in_exclude = True
        elif in_exclude and stripped.startswith("- "):
            if cur is not None:
                excludes.append(cur)
            cur = {}
            rest = stripped[2:].strip()
            if rest.startswith("path:"):
                cur["path"] = rest.split(":", 1)[1].strip().strip("'\"")
        elif in_exclude and cur is not None:
            for key in ("path", "reason"):
                if stripped.startswith(f"{key}:"):
                    cur[key] = stripped.split(":", 1)[1].strip().strip("'\"")
    if cur is not None:
        excludes.append(cur)
    result: dict[str, object] = {}
    if max_lines is not None:
        result["max_lines"] = max_lines
    if excludes:
        result["exclude"] = excludes
    return {"line_limit": result} if result else {}


def load_line_limit_config(
    repo_root: Path, requested_max: int = DEFAULT_MAX_LINES
) -> tuple[int, set[str], list[str]]:
    """Load and validate optional line_limit config from .github/repo-config.yml (legacy fallback: hermes-repo.yml)."""
    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        try:
            from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]
        except ImportError:
            def resolve_repo_config_path(r: Path) -> Path | None:
                for rel in (".github/repo-config.yml", ".github/hermes-repo.yml"):
                    cand = r / rel
                    if cand.is_file():
                        return cand
                return None

    errors: list[str] = []
    if requested_max > HARD_MAX_LINES:
        errors.append(
            f"--max-lines={requested_max} exceeds hard ceiling of {HARD_MAX_LINES}."
        )
        return HARD_MAX_LINES, set(), errors
    limit = requested_max
    exempt: set[str] = set()
    cfg_path = resolve_repo_config_path(repo_root)
    if cfg_path is None:
        return limit, exempt, errors
    cfg_label = cfg_path.relative_to(repo_root).as_posix()

    raw_text = cfg_path.read_text(encoding="utf-8-sig", errors="replace")
    try:
        import yaml  # type: ignore[import-untyped]

        data = yaml.safe_load(raw_text) or {}
    except ImportError:
        data = _parse_fallback_yaml(raw_text)
    except Exception as exc:  # noqa: BLE001
        errors.append(f"Failed parsing {cfg_label}: {exc}")
        return limit, exempt, errors

    block = data.get("line_limit") if isinstance(data, dict) else None
    if block is None:
        return limit, exempt, errors
    if not isinstance(block, dict):
        errors.append(f"{cfg_label}: 'line_limit' must be a mapping.")
        return limit, exempt, errors

    if "max_lines" in block:
        cfg_max = block["max_lines"]
        if not isinstance(cfg_max, int) or isinstance(cfg_max, bool) or cfg_max <= 0:
            errors.append(
                f"{cfg_label}: line_limit.max_lines must be a positive integer."
            )
        elif cfg_max > HARD_MAX_LINES:
            errors.append(
                f"{cfg_label}: line_limit.max_lines={cfg_max} exceeds hard ceiling of {HARD_MAX_LINES}."
            )
        else:
            limit = min(limit, cfg_max)

    raw_exclude = block.get("exclude") or []
    if not isinstance(raw_exclude, list):
        errors.append(f"{cfg_label}: line_limit.exclude must be a list.")
        return limit, exempt, errors

    for idx, entry in enumerate(raw_exclude):
        if not isinstance(entry, dict):
            errors.append(
                f"{cfg_label}: line_limit.exclude[{idx}] must be a mapping with 'path' and 'reason'."
            )
            continue
        raw_path = str(entry.get("path") or "").strip()
        reason = str(entry.get("reason") or "").strip()
        if not raw_path:
            errors.append(
                f"{cfg_label}: line_limit.exclude[{idx}] missing 'path'."
            )
            continue
        if any(ch in raw_path for ch in "*?[") or raw_path.endswith("/"):
            errors.append(
                f"{cfg_label}: line_limit.exclude[{idx}] path '{raw_path}' must be an explicit file (wildcards/dirs forbidden)."
            )
            continue
        if len(reason) < MIN_REASON_LEN:
            errors.append(
                f"{cfg_label}: line_limit.exclude[{idx}] path '{raw_path}' requires a reason (>= {MIN_REASON_LEN} chars)."
            )
            continue
        exempt.add(_normalize_rel(raw_path))
    return limit, exempt, errors


def _list_repo_files(repo_root: Path) -> list[str]:
    try:
        proc = subprocess.run(
            ["git", "ls-files", "-z"],
            cwd=str(repo_root),
            capture_output=True,
            check=False,
            timeout=30,
        )
        if proc.returncode == 0:
            return [
                p.decode("utf-8", errors="replace")
                for p in proc.stdout.split(b"\x00")
                if p
            ]
    except OSError as exc:
        sys.stderr.write(f"warning: git ls-files failed ({exc}); falling back to directory scan\n")
    out: list[str] = []
    for p in repo_root.rglob("*"):
        if not p.is_file() or any(part in SKIP_DIRS for part in p.parts):
            continue
        out.append(_normalize_rel(str(p.relative_to(repo_root))))
    return sorted(out)


def check_paths(
    repo_root: Path,
    rel_paths: list[str] | None = None,
    max_lines: int = DEFAULT_MAX_LINES,
) -> tuple[list[Violation], list[str]]:
    """Check selected (or all tracked) files against the <= 500-line ceiling."""
    limit, exempt, config_errors = load_line_limit_config(repo_root, max_lines)
    candidates = rel_paths if rel_paths is not None else _list_repo_files(repo_root)
    violations: list[Violation] = []
    seen: set[str] = set()
    for raw_rel in candidates:
        norm = _normalize_rel(raw_rel)
        if not norm or norm in seen or norm in exempt or is_auto_excluded(norm):
            continue
        seen.add(norm)
        full = repo_root / norm
        if not full.is_file() or _is_binary_file(full):
            continue
        try:
            line_count = len(
                full.read_text(encoding="utf-8", errors="replace").splitlines()
            )
        except OSError:
            continue
        if line_count > limit:
            violations.append(Violation(norm, line_count, limit, _split_hint(norm)))
    violations.sort(key=lambda v: (-v.lines, v.path))
    return violations, config_errors


def _write_summary(violations: list[Violation], config_errors: list[str]) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not summary_path:
        return
    lines = ["### File Line Limit Guard (<= 500 Lines)", ""]
    if config_errors:
        lines.append("**Config errors:**")
        lines.extend(f"- {err}" for err in config_errors)
        lines.append("")
    if violations:
        lines.append(f"Found **{len(violations)}** file(s) exceeding the limit:")
        lines.append("")
        lines.append("| Lines | Limit | File | Split Guidance |")
        lines.append("|---:|---:|---|---|")
        for v in violations[:100]:
            lines.append(f"| {v.lines} | {v.limit} | `{v.path}` | {v.hint} |")
        if len(violations) > 100:
            lines.append(f"\n_...and {len(violations) - 100} more file(s)._")
    elif not config_errors:
        lines.append("All checked files comply with the <= 500-line limit.")
    with open(summary_path, "a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Repository root directory")
    parser.add_argument("--files", nargs="*", help="Explicit relative files to check")
    parser.add_argument(
        "--max-lines",
        type=int,
        default=DEFAULT_MAX_LINES,
        help="Maximum allowed lines (capped at 500)",
    )
    parser.add_argument("--json-out", help="Optional path to write JSON report")
    parser.add_argument("--version", action="version", version=__version__)
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    violations, config_errors = check_paths(root, args.files, args.max_lines)
    if args.json_out:
        Path(args.json_out).write_text(
            json.dumps(
                {
                    "config_errors": config_errors,
                    "violations": [asdict(v) for v in violations],
                },
                indent=2,
            )
            + "\n",
            encoding="utf-8",
        )
    _write_summary(violations, config_errors)
    for err in config_errors:
        print(f"::error::{err}")
    for v in violations:
        print(
            f"::error file={v.path},line={v.limit + 1}::{v.path}: {v.lines} lines exceeds {v.limit}-line limit. {v.hint}"
        )
    if config_errors or violations:
        print(
            f"FAILED: {len(violations)} violation(s), {len(config_errors)} config error(s)."
        )
        return 1
    print(f"OK: all checked files are <= {args.max_lines} lines.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
