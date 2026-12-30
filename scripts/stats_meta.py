#!/usr/bin/env python3
"""Metadata helpers for scripts/collect_stats.py (git, contributors, deps, README)."""

from __future__ import annotations

import datetime
import json
import os
import re
import subprocess
import sys
import tomllib
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

_DEP_RULES: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("Testing", ("test", "vitest", "playwright", "coverage", "mock", "junit", "assert")),
    ("Database", ("sql", "db", "postgres", "alembic", "database", "redis", "sqlite")),
    ("Security", ("crypt", "auth", "security", "jwt", "msal", "token", "hash", "webauthn", "tls")),
    ("Styling", ("tailwind", "css", "postcss", "style", "autoprefixer", "font")),
    ("Core Framework", ("fastapi", "uvicorn", "starlette", "react", "vue", "svelte", "flutter", "ktor")),
    ("Development", ("eslint", "typescript", "vite", "prettier", "ruff", "lint", "mypy", "clippy")),
    ("Scheduler", ("scheduler", "apscheduler", "cron", "celery")),
    ("API / Connectivity", ("httpx", "axios", "request", "http", "aiohttp", "mqtt")),
    ("UI Components", ("lucide", "icon", "flow", "dagre", "diagram", "widget", "chart")),
)
_AREA_CAT = {
    "backend": "Backend Utility", "frontend": "Frontend Utility", "dotnet": "DotNet",
    "rust": "Rust", "mobile": "Mobile / JVM", "dart": "Dart / Flutter", "other": "Other",
}
_BOT_TOKENS = ("[bot]", "dependabot", "renovate", "github-actions", "noreply")
_PY_SPEC_RE = re.compile(r"^([A-Za-z0-9_.\-]+)(?:\[[^\]]+\])?\s*(?:[~=!<>]=?|===)?\s*([A-Za-z0-9.\-+*]+)?")


def _run_git(repo_root: Path, args: list[str]) -> str | None:
    try:
        res = subprocess.run(
            ["git", *args], cwd=repo_root, capture_output=True, text=True,
            encoding="utf-8", errors="replace", check=False,
        )
        return res.stdout if res.returncode == 0 else None
    except OSError:
        return None


def get_git_info(repo_root: Path) -> tuple[str, int]:
    """Return ``(short_commit_id, commit_count)`` using git or ``GIT_COMMIT`` env."""
    commit_id = (_run_git(repo_root, ["rev-parse", "--short", "HEAD"]) or "").strip() or "unknown"
    if commit_id == "unknown" and os.environ.get("GIT_COMMIT"):
        commit_id = os.environ["GIT_COMMIT"][:7]
    raw_cnt = (_run_git(repo_root, ["rev-list", "--count", "HEAD"]) or "").strip()
    return commit_id, int(raw_cnt) if raw_cnt.isdigit() else 0


def _resolve_contributor(name: str, email: str) -> tuple[str, str, bool]:
    """Derive ``(username, profile_url, is_bot)`` offline without hardcoded emails."""
    clean, low_n, low_e = name.strip() or "unknown", name.strip().lower(), email.strip().lower()
    if m := re.match(r"^(?:\d+\+)?([^@]+)@users\.noreply\.github\.com$", low_e):
        login = m.group(1)
        is_bot = "[bot]" in login or "bot" in low_n
        slug = login.replace("[bot]", "")
        return login, f"https://github.com/{'apps/' if is_bot else ''}{slug}", is_bot
    if any(tok in low_n or tok in low_e for tok in _BOT_TOKENS):
        base = clean.replace("[bot]", "").strip()
        return f"{base}[bot]", f"https://github.com/apps/{re.sub(r'\\s+', '-', base.lower())}", True
    user = re.sub(r"\s+", "", clean)
    return user, f"https://github.com/{user}", False


def collect_contributors(repo_root: Path) -> list[dict[str, Any]] | None:
    """Collect contributor summary from local git history (no hardcoded identities)."""
    out = _run_git(repo_root, ["log", "--format=%aN%x1f%aE%x1f%aI"])
    if not out or not out.strip():
        return None
    agg: dict[str, dict[str, Any]] = {}
    for line in out.splitlines():
        parts = line.split("\x1f")
        if len(parts) != 3:
            continue
        name, email, day = parts[0].strip(), parts[1].strip(), parts[2].strip()[:10]
        user, url, is_bot = _resolve_contributor(name, email)
        if user not in agg:
            agg[user] = {
                "username": user, "name": name,
                "commit_count": 1, "last_commit_date": day, "profile_url": url, "is_bot": is_bot,
            }
        else:
            agg[user]["commit_count"] += 1
            agg[user]["last_commit_date"] = max(agg[user]["last_commit_date"], day)
    return sorted(agg.values(), key=lambda item: (-int(item["commit_count"]), str(item["username"]).lower()))


def check_contributors_changed(
    old_list: list[dict[str, Any]], new_list: list[dict[str, Any]], min_single_diff: int = 50
) -> bool:
    """Return True when contributor metadata changed beyond churn thresholds."""
    old_map = {str(x.get("username")): x for x in old_list}
    new_map = {str(x.get("username")): x for x in new_list}
    if len(old_list) != len(new_list) or set(old_map) != set(new_map):
        return True
    diffs: list[int] = []
    for user, cur in new_map.items():
        prev = old_map[user]
        if any(prev.get(k) != cur.get(k) for k in ("name", "profile_url", "is_bot")):
            return True
        delta = abs(int(cur.get("commit_count", 0)) - int(prev.get("commit_count", 0)))
        if delta:
            diffs.append(delta)
    return (diffs[0] >= min_single_diff) if len(diffs) == 1 else len(diffs) > 1


def classify_dependency(name: str, default_area: str = "other") -> str:
    """Normalize a dependency name into a fleet-standard category."""
    low = name.lower()
    return next((cat for cat, kws in _DEP_RULES if any(k in low for k in kws)), _AREA_CAT.get(default_area, "Other"))


def _add_dep(out: list[dict[str, str]], seen: set[tuple[str, str]], name: str, ver: str, src: str, area: str) -> None:
    clean = name.strip()
    if clean and (key := (clean.lower(), src)) not in seen:
        seen.add(key)
        out.append({"name": clean, "category": classify_dependency(clean, area), "version": ver.strip() or "unknown", "source": src})


def _load_toml(path: Path) -> dict[str, Any]:
    try:
        return tomllib.loads(path.read_text(encoding="utf-8", errors="ignore"))
    except (OSError, tomllib.TOMLDecodeError):
        return {}


def _read_lines(path: Path) -> list[str]:
    try:
        return path.read_text(encoding="utf-8", errors="ignore").splitlines()
    except OSError:
        return []


def _parse_requirements(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    for raw in _read_lines(path):
        line = raw.split("#", 1)[0].strip()
        if line and not line.startswith(("-", "git+", "http://", "https://")) and (m := _PY_SPEC_RE.match(line)):
            _add_dep(out, seen, m.group(1), m.group(2) or "unknown", "pypi", "backend")


def _parse_pyproject(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    proj = _load_toml(path).get("project", {})
    if not isinstance(proj, dict):
        return
    specs = [str(s) for s in proj.get("dependencies", []) if isinstance(proj.get("dependencies"), list)]
    for grp in (proj.get("optional-dependencies") or {}).values():
        if isinstance(grp, list):
            specs.extend(str(s) for s in grp)
    for spec in specs:
        if m := _PY_SPEC_RE.match(spec.strip()):
            _add_dep(out, seen, m.group(1), m.group(2) or "unknown", "pypi", "backend")


def _parse_package_json(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    try:
        data = json.loads(path.read_text(encoding="utf-8", errors="ignore"))
    except (OSError, json.JSONDecodeError):
        return
    for section, area in (("dependencies", "frontend"), ("devDependencies", "other")):
        block = data.get(section) if isinstance(data, dict) else None
        if isinstance(block, dict):
            for name, ver in block.items():
                _add_dep(out, seen, str(name), str(ver).lstrip("^~>= "), "npm", area)


def _parse_go_mod(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    in_block = False
    for raw in _read_lines(path):
        line = raw.split("//", 1)[0].strip()
        if line.startswith("require ("):
            in_block = True
        elif in_block and line == ")":
            in_block = False
        else:
            target = line.removeprefix("require ").strip() if line.startswith("require ") else (line if in_block else "")
            parts = target.split()
            if len(parts) >= 2 and not parts[0].startswith(("(", ")")):
                _add_dep(out, seen, parts[0], parts[1], "go", "backend")


def _parse_cargo_toml(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    data = _load_toml(path)
    for section in ("dependencies", "dev-dependencies"):
        for name, val in (data.get(section) or {}).items() if isinstance(data.get(section), dict) else ():
            ver = val if isinstance(val, str) else (val.get("version", "unknown") if isinstance(val, dict) else "unknown")
            _add_dep(out, seen, str(name), str(ver), "cargo", "rust")


def _parse_pubspec(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    section = ""
    for raw in _read_lines(path):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        if not raw.startswith((" ", "\t")) and raw.rstrip().endswith(":"):
            section = raw.rstrip(": \t")
        elif section in ("dependencies", "dev_dependencies") and re.match(r"^  [A-Za-z0-9_]+:", raw):
            name, _, rest = raw.strip().partition(":")
            _add_dep(out, seen, name, rest.strip().lstrip("^~>= ") or "sdk", "pub", "dart")


def _parse_gradle_catalog(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    data = _load_toml(path)
    vers = data.get("versions") if isinstance(data.get("versions"), dict) else {}
    libs = data.get("libraries") if isinstance(data.get("libraries"), dict) else {}
    for alias, entry in libs.items():
        if isinstance(entry, str) and ":" in entry:
            parts = entry.split(":")
            _add_dep(out, seen, ":".join(parts[:2]), parts[2] if len(parts) > 2 else "unknown", "maven", "mobile")
        elif isinstance(entry, dict):
            mod = str(entry.get("module") or f"{entry.get('group', '')}:{entry.get('name', '')}".strip(":") or alias)
            vo = entry.get("version", "unknown")
            ver = str(vers.get(vo["ref"], vo["ref"])) if isinstance(vo, dict) and "ref" in vo else str(vo)
            _add_dep(out, seen, mod, ver, "maven", "mobile")


def _parse_csproj(path: Path, out: list[dict[str, str]], seen: set[tuple[str, str]]) -> None:
    try:
        root = ET.fromstring(path.read_text(encoding="utf-8", errors="ignore"))
    except (OSError, ET.ParseError):
        return
    for elem in root.iter():
        if elem.tag.endswith("PackageReference"):
            _add_dep(out, seen, elem.attrib.get("Include", ""), elem.attrib.get("Version", "unknown"), "nuget", "dotnet")


def collect_dependencies(repo_root: Path) -> list[dict[str, str]]:
    """Collect normalized dependencies across fleet ecosystems."""
    deps: list[dict[str, str]] = []
    seen: set[tuple[str, str]] = set()
    for p in sorted({
        *repo_root.glob("requirements*.txt"),
        *repo_root.glob("backend/requirements*.txt"),
        *repo_root.glob("server/requirements*.txt"),
    }):
        _parse_requirements(p, deps, seen)
    for rel, fn in (
        ("pyproject.toml", _parse_pyproject), ("backend/pyproject.toml", _parse_pyproject),
        ("server/pyproject.toml", _parse_pyproject),
        ("package.json", _parse_package_json), ("frontend/package.json", _parse_package_json),
        ("web/package.json", _parse_package_json),
        ("go.mod", _parse_go_mod), ("backend/go.mod", _parse_go_mod),
        ("Cargo.toml", _parse_cargo_toml), ("backend/Cargo.toml", _parse_cargo_toml),
        ("pubspec.yaml", _parse_pubspec),
    ):
        if (target := repo_root / rel).is_file():
            fn(target, deps, seen)
    for cat in sorted({*repo_root.glob("gradle/libs.versions.toml"), *repo_root.glob("*/gradle/libs.versions.toml")}):
        _parse_gradle_catalog(cat, deps, seen)
    for csproj in sorted(repo_root.rglob("*.csproj")):
        if not any(part in ("bin", "obj", ".git", "node_modules") for part in csproj.parts):
            _parse_csproj(csproj, deps, seen)
    return sorted(deps, key=lambda d: (d["name"].lower(), d["source"]))


def should_skip_stats_write(path: Path, new_stats: dict[str, Any], min_commit_diff: int = 5) -> bool:
    """Return True if an existing stats file is structurally unchanged."""
    if not path.is_file():
        return False
    try:
        old = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return False
    same_struct = all(old.get(k) == new_stats.get(k) for k in ("version", "code", "tests"))
    return same_struct and abs(int(new_stats.get("commit_count", 0)) - int(old.get("commit_count", 0))) < min_commit_diff


def _write_if_changed(path: Path, payload: Any, no_churn: bool, label: str) -> None:
    if no_churn and path.is_file():
        try:
            if json.loads(path.read_text(encoding="utf-8")) == payload:
                return
        except (OSError, json.JSONDecodeError) as exc:
            print(f"[collect_stats] Ignoring unreadable {path}: {exc}", file=sys.stderr)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"[collect_stats] {label} written to {path}", file=sys.stderr)


def write_meta_outputs(
    repo_root: Path, assets_dir: Path, *,
    write_contributors: bool = False, update_fallback: bool = False,
    write_deps: bool = False, no_churn: bool = False,
) -> dict[str, Any]:
    """Write contributors/deps JSON sidecars to ``assets_dir`` and return payload."""
    result: dict[str, Any] = {}
    assets_dir.mkdir(parents=True, exist_ok=True)
    if write_deps:
        result["dependencies"] = collect_dependencies(repo_root)
        _write_if_changed(assets_dir / "dependencies.json", result["dependencies"], no_churn, "Dependencies JSON")
    if (write_contributors or update_fallback) and (contribs := collect_contributors(repo_root)) is not None:
        result["contributors"] = contribs
        if write_contributors:
            _write_if_changed(assets_dir / "contributors.json", contribs, no_churn, "Contributors JSON")
        if update_fallback:
            fb_path = assets_dir / "contributors_fallback.json"
            old_fb = json.loads(fb_path.read_text(encoding="utf-8")) if fb_path.is_file() else []
            if not fb_path.is_file() or check_contributors_changed(old_fb, contribs):
                _write_if_changed(fb_path, contribs, False, "Contributors fallback")
    return result


def update_readme(repo_root: Path, stats: dict[str, Any]) -> bool:
    """Update README stats marker block or ``## 📊 Project Statistics`` section."""
    readme_path = repo_root / "README.md"
    if not readme_path.is_file():
        return False
    c, t = stats["code"], stats["tests"]
    rows: list[str] = []
    for key, label in (("backend", "Backend"), ("frontend", "Frontend"), ("other", "Other")):
        rows.append(f"| **{label}** | **{c[key]['files']}** | **{c[key]['lines']}** |")
        rows.extend(f"| ↳ *{n}* | {d['files']} | {d['lines']} |" for n, d in sorted(c[key].get("subareas", {}).items()))
    rows.append(f"| **Total** | **{c['total']['files']}** | **{c['total']['lines']}** |")
    ts = datetime.datetime.now(datetime.UTC).strftime("%Y-%m-%d %H:%M UTC")
    block = (
        "## 📊 Project Statistics\n\n| Category | File Count | Lines of Code |\n| :--- | :---: | :---: |\n"
        + "\n".join(rows)
        + "\n\n## 🧪 Test Statistics\n\n| Category | Test Files | Total Tests |\n| :--- | :---: | :---: |\n"
        f"| **Backend** | {t['backend']['files']} | {t['backend']['tests']} |\n"
        f"| **Frontend** | {t['frontend']['files']} | {t['frontend']['tests']} |\n"
        f"| **Total** | **{t['total']['files']}** | **{t['total']['tests']}** |\n\n"
        f"*Last updated: {ts} (Commit: `{stats.get('commit_id', 'unknown')}`)*"
    )
    content = readme_path.read_text(encoding="utf-8")
    marker_pat = re.compile(r"<!--\s*STATS:START\s*-->.*?<!--\s*STATS:END\s*-->", re.DOTALL)
    if marker_pat.search(content):
        updated = marker_pat.sub(f"<!-- STATS:START -->\n{block}\n<!-- STATS:END -->", content, count=1)
    elif "## 📊 Project Statistics" in content:
        updated = re.sub(r"(?s)## 📊 Project Statistics.*?(?=\n## (?!🧪 Test Statistics)|\Z)", block, content, count=1)
    else:
        return False
    if updated != content:
        readme_path.write_text(updated, encoding="utf-8")
        print(f"[collect_stats] README.md updated at {ts}", file=sys.stderr)
        return True
    return False
