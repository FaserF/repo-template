"""Monorepo-aware balanced file scanning, Compose UI detection & grounded context bundling."""

from __future__ import annotations

import os
import re
import subprocess
from collections import deque
from pathlib import Path
from typing import Any

from swarm_review_profiles import IGNORE_DIRS

_COMPOSE_UI_RE = re.compile(r"@Composable\b|\b(?:Scaffold|LazyColumn|LazyRow|Box|Column|Row|Surface)\s*\(")
_COMPOSE_MOTION_RE = re.compile(
    r"\b(?:animate(?:Float|Dp|Color|Int|Offset)?AsState|AnimatedVisibility|AnimatedContent|updateTransition|Crossfade)\b"
)
_REDUCED_MOTION_RE = re.compile(
    r"prefers-reduced-motion|ANIMATOR_DURATION_SCALE|LocalReducedMotion|reducedMotion|isReduceMotionEnabled",
    re.I,
)
_SUBPROJECT_WEB_DIRS: tuple[str, ...] = ("frontend", "web", "ui", "demo-site", "e2e")
_SUBPROJECT_PY_DIRS: tuple[str, ...] = ("server", "backend", "api")
_MAX_SNIPPET_LINES = 3
_MAX_SNIPPET_HITS = 8


def iter_balanced_repo_files(repo_path: Path, limit: int = 2500) -> list[Path]:
    """Traverse top-level & depth-2 multi-module directories round-robin so large monorepos sample every module fairly."""
    root = Path(repo_path).resolve()
    root_files: list[Path] = []
    buckets: dict[str, deque[Path]] = {}
    depth2_parents = frozenset({"feature", "core", "packages", "crates", "services", "apps"})

    try:
        entries = sorted(root.iterdir(), key=lambda p: p.name)
    except OSError:
        return []

    def _enqueue_dir(bucket_key: str, target_dir: Path) -> None:
        q: deque[Path] = deque()
        for cur, dirs, files in os.walk(target_dir):
            dirs[:] = sorted(d for d in dirs if d not in IGNORE_DIRS and d != ".git")
            for fname in sorted(files):
                q.append(Path(cur) / fname)
                if len(q) >= limit:
                    break
            if len(q) >= limit:
                break
        if q:
            buckets[bucket_key] = q

    for entry in entries:
        if entry.is_file():
            root_files.append(entry)
            continue
        if not entry.is_dir() or entry.name in IGNORE_DIRS or entry.name == ".git":
            continue
        if entry.name in depth2_parents:
            try:
                children = sorted(entry.iterdir(), key=lambda p: p.name)
            except OSError:
                continue
            direct_q: deque[Path] = deque()
            for child in children:
                if child.is_file():
                    direct_q.append(child)
                elif child.is_dir() and child.name not in IGNORE_DIRS and child.name != ".git":
                    _enqueue_dir(f"{entry.name}/{child.name}", child)
            if direct_q:
                buckets[entry.name] = direct_q
        else:
            _enqueue_dir(entry.name, entry)

    found: list[Path] = list(root_files[:limit])
    if len(found) >= limit:
        return found[:limit]

    # Always include .github/workflows first for CI/security coverage
    for priority_key in (".github", "docs", "scripts"):
        q = buckets.pop(priority_key, None)
        if q:
            while q and len(found) < limit:
                found.append(q.popleft())

    active = list(buckets.keys())
    while active and len(found) < limit:
        next_active: list[str] = []
        for key in active:
            q = buckets[key]
            if q:
                found.append(q.popleft())
                if len(found) >= limit:
                    break
            if q:
                next_active.append(key)
        active = next_active
    return found


def is_compose_ui_file(rel: str, text: str) -> bool:
    """Detect Jetpack Compose / Android UI source files."""
    if not rel.endswith(".kt"):
        return False
    low = rel.lower()
    if any(tok in low for tok in ("screen.kt", "overlay", "shell.kt", "dialog.kt", "sheet.kt", "/ui/", "/compose/")):
        return True
    return bool(_COMPOSE_UI_RE.search(text))


def detect_compose_motion(text: str) -> tuple[bool, bool]:
    """Return (has_motion, has_reduced_motion) for Compose/Kotlin or CSS/TSX text."""
    return bool(_COMPOSE_MOTION_RE.search(text)), bool(_REDUCED_MOTION_RE.search(text))


def detect_monorepo_details(root: Path, files: list[Path]) -> dict[str, Any]:
    """Detect multi-language subprojects, module file counts, and verify commands."""
    languages: set[str] = set()
    subprojects: dict[str, str] = {}
    verify_cmds: list[str] = []
    module_counts: dict[str, int] = {}

    for f in files:
        try:
            parts = f.relative_to(root).parts
        except ValueError:
            continue
        top = parts[0] if len(parts) > 1 else "(root)"
        module_counts[top] = module_counts.get(top, 0) + 1
        ext = f.suffix.lower()
        if ext in (".kt", ".java"):
            languages.add("kotlin/android")
        elif ext in (".ts", ".tsx", ".js", ".jsx", ".mjs"):
            languages.add("javascript/typescript")
        elif ext == ".py":
            languages.add("python")
        elif ext == ".go":
            languages.add("go")
        elif ext == ".cs":
            languages.add("csharp/dotnet")
        elif ext == ".dart":
            languages.add("dart")
        elif ext == ".rs":
            languages.add("rust")

    for d in _SUBPROJECT_WEB_DIRS:
        pkg = root / d / "package.json"
        if pkg.is_file():
            subprojects[d] = "node/web"
            verify_cmds.extend(_read_npm_verify_cmds(d, pkg))

    # Detect depth-1 Node proxy/service subprojects (e.g. consumet-proxy/) with runnable scripts
    try:
        top_dirs = sorted(p for p in root.iterdir() if p.is_dir() and p.name not in IGNORE_DIRS and p.name not in _SUBPROJECT_WEB_DIRS and not p.name.startswith("."))
    except OSError:
        top_dirs = []
    for sub in top_dirs:
        pkg = sub / "package.json"
        if pkg.is_file():
            npm_cmds = _read_npm_verify_cmds(sub.name, pkg)
            if npm_cmds:
                subprojects[sub.name] = "node/proxy"
                verify_cmds.extend(npm_cmds)

    for d in _SUBPROJECT_PY_DIRS:
        sub = root / d
        if sub.is_dir() and ((sub / "pyproject.toml").is_file() or any(sub.rglob("*.py"))):
            subprojects[d] = "python"
            verify_cmds.append(f"ruff check {d}")
            if (sub / "tests").is_dir() or any(sub.rglob("test_*.py")):
                verify_cmds.append(f"pytest {d}")

    if (root / "desktop" / "build.gradle.kts").is_file() or (root / "desktop" / "app" / "build.gradle.kts").is_file():
        subprojects["desktop"] = "kotlin/desktop"
        root_settings = root / "settings.gradle.kts"
        has_root_desktop = root_settings.is_file() and ":app-desktop" in root_settings.read_text(encoding="utf-8", errors="replace")
        if has_root_desktop:
            verify_cmds.append("./gradlew :app-desktop:test")
        elif (root / "desktop" / "settings.gradle.kts").is_file():
            verify_cmds.append("./desktop/gradlew -p desktop :app:test")
        else:
            verify_cmds.append("./gradlew :desktop:app:test")

    for cargo in sorted(root.glob("**/Cargo.toml")):
        rel_parts = cargo.relative_to(root).parts
        if any(p in IGNORE_DIRS for p in rel_parts) or len(rel_parts) > 3:
            continue
        subprojects[cargo.parent.relative_to(root).as_posix()] = "rust"
        languages.add("rust")
        verify_cmds.append(f"cargo test --manifest-path {cargo.relative_to(root).as_posix()}")
        break

    if (root / "Dockerfile").is_file():
        subprojects["docker"] = "docker"

    if (root / "scripts" / "check-privacy.py").is_file():
        verify_cmds.append("python3 scripts/check-privacy.py")

    if (root / "plugins").is_dir():
        subprojects["plugins"] = "plugins"

    return {
        "languages": sorted(languages),
        "subprojects": subprojects,
        "module_counts": dict(sorted(module_counts.items(), key=lambda kv: -kv[1])[:12]),
        "verify_commands": list(dict.fromkeys(verify_cmds)),
    }


def _read_npm_verify_cmds(subdir: str, pkg_path: Path) -> list[str]:
    import json

    try:
        data = json.loads(pkg_path.read_text(encoding="utf-8", errors="replace"))
    except (OSError, json.JSONDecodeError):
        return []
    scripts = data.get("scripts") if isinstance(data, dict) else {}
    if not isinstance(scripts, dict):
        return []
    out: list[str] = []
    for name in ("typecheck", "lint", "test", "build"):
        if name in scripts:
            out.append(f"npm --prefix {subdir} run {name}")
    return out


def _git_status_summary(root: Path, max_lines: int = 25) -> list[str]:
    try:
        proc = subprocess.run(
            ["git", "-C", str(root), "status", "--short"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return []
        return [line.rstrip() for line in proc.stdout.splitlines()[:max_lines]]
    except (OSError, subprocess.SubprocessError):
        return []


def _snippet_for_hit(root: Path, hit: str) -> str:
    m = re.match(r"^([^:]+):(\d+):", hit)
    if not m:
        return ""
    rel, line_s = m.group(1), m.group(2)
    target = (root / rel).resolve()
    if root not in target.parents or not target.is_file():
        return ""
    try:
        line_no = int(line_s)
        lines = target.read_text(encoding="utf-8", errors="replace").splitlines()
    except (OSError, ValueError):
        return ""
    lo = max(1, line_no - 1)
    hi = min(len(lines), line_no + (_MAX_SNIPPET_LINES - 2))
    if lo > len(lines):
        return ""
    body = " | ".join(f"{n}:{lines[n - 1].strip()[:90]}" for n in range(lo, hi + 1))
    return f"  ctx> {body}"


def _read_json_safe(path: Path) -> dict[str, Any]:
    import json

    try:
        data = json.loads(path.read_text(encoding="utf-8", errors="replace"))
        return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}


def _pillar_extra_evidence(root: Path, profile: dict[str, Any], pillar: str, sig: dict[str, Any]) -> list[str]:
    extra: list[str] = []
    if pillar == "docs-readme":
        docs = profile.get("docs") or []
        extra.append(f"Docs present: {', '.join(docs)}")
        readme = root / "README.md"
        if readme.is_file():
            excerpt_lines = [
                f"{i}: {ln}" for i, ln in enumerate(readme.read_text(encoding="utf-8", errors="replace").splitlines()[:35], start=1)
            ]
            clipped: list[str] = []
            total = 0
            for ln in excerpt_lines:
                if total + len(ln) + 1 > 2800:
                    clipped.append("... (truncated cleanly at line boundary)")
                    break
                clipped.append(ln)
                total += len(ln) + 1
            extra.append("README.md (lines 1-35):\n" + "\n".join(clipped))
    elif pillar == "ci-tests-coverage":
        wfs = profile.get("workflows") or []
        extra.append(
            f"Workflows ({len(wfs)}): {', '.join(wfs[:24])} | "
            f"src={sig.get('src_files', 0)} tests={sig.get('test_files', 0)} ratio={sig.get('test_ratio', 0)}"
        )
        wf_dir = root / ".github" / "workflows"
        if wf_dir.is_dir():
            for wf in sorted(wf_dir.glob("*.y*ml"))[:6]:
                lines_wf = wf.read_text(encoding="utf-8", errors="replace").splitlines()[:45]
                extra.append(f"--- .github/workflows/{wf.name} ---\n" + "\n".join(lines_wf))
    elif pillar == "ui-ux-motion":
        extra.append(
            f"UI files={sig.get('ui_files', 0)} has_motion={sig.get('has_motion')} "
            f"has_reduced_motion={sig.get('has_reduced_motion')}"
        )
        panel_src = root / "frontend" / "panel" / "src"
        if panel_src.is_dir():
            ts_files = sorted(p.name for p in panel_src.glob("*.ts") if not p.name.endswith(".test.ts"))
            if ts_files:
                extra.append(f"frontend/panel/src ({len(ts_files)} TS modules): {', '.join(ts_files[:24])}")
            util_hits = 0
            for tf in panel_src.glob("*.ts"):
                if tf.name.endswith(".test.ts"):
                    continue
                try:
                    util_hits += len(re.findall(r"\b[a-z]+-u-[a-f0-9]{6}\b", tf.read_text(encoding="utf-8", errors="replace")))
                except OSError:
                    continue
            if util_hits:
                extra.append(f"Notice: {util_hits} generated hashed utility class references (*-u-xxxxxx) in frontend/panel/src")
        fe_pkg = root / "frontend" / "package.json"
        if fe_pkg.is_file():
            pkg = _read_json_safe(fe_pkg)
            deps = {**(pkg.get("dependencies") or {}), **(pkg.get("devDependencies") or {})}
            extra.append(f"frontend/package.json: name={pkg.get('name')} deps={sorted(deps.keys())}")
        web_pkg = root / "web" / "package.json"
        if web_pkg.is_file():
            pkg = _read_json_safe(web_pkg)
            deps = {**(pkg.get("dependencies") or {}), **(pkg.get("devDependencies") or {})}
            extra.append(f"web/package.json: name={pkg.get('name')} tokens={deps.get('@faserf/tokens', 'none')} deps={len(deps)}")
        if (root / "frontend" / "shared").is_dir():
            cnt = sum(1 for p in (root / "frontend" / "shared").rglob("*") if p.is_file())
            extra.append(f"Notice: frontend/shared/ contains {cnt} files (verify if vendored/dead)")
    elif pillar == "feature-parity":
        pj = root / "plugins" / "repository.json"
        if pj.is_file():
            pdata = _read_json_safe(pj)
            plist = pdata.get("plugins") if isinstance(pdata, dict) else []
            extra.append(f"plugins/repository.json: entries={len(plist) if isinstance(plist, list) else 0}")
        if (root / "Dockerfile").is_file():
            extra.append("Dockerfile present (verify runtime deps, healthcheck, .dockerignore)")
        for meta in ("hacs.json", "custom_components"):
            p = root / meta
            if meta == "hacs.json" and p.is_file():
                h = _read_json_safe(p)
                extra.append(f"hacs.json: homeassistant={h.get('homeassistant')} zip_release={h.get('zip_release')}")
        manifests = list((root / "custom_components").glob("*/manifest.json")) if (root / "custom_components").is_dir() else []
        if manifests:
            m = _read_json_safe(manifests[0])
            extra.append(f"manifest.json: domain={m.get('domain')} version={m.get('version')} reqs={len(m.get('requirements') or [])}")
        views = sorted(p.name for p in (root / "frontend" / "panel" / "src" / "views").glob("*.ts")) if (root / "frontend" / "panel" / "src" / "views").is_dir() else []
        if views:
            extra.append(f"Frontend views ({len(views)}): {', '.join(views[:12])}")
    elif pillar in ("bugs-logic-flow", "efficiency-power"):
        sized: list[tuple[int, str]] = []
        for f in iter_balanced_repo_files(root, limit=600):
            if f.suffix.lower() not in (".py", ".ts", ".js", ".kt") or "static" in f.parts or "node_modules" in f.parts:
                continue
            try:
                if f.stat().st_size > 200_000:
                    continue
                lc = len(f.read_text(encoding="utf-8", errors="replace").splitlines())
                if lc >= 400:
                    sized.append((lc, f.relative_to(root).as_posix()))
            except OSError:
                continue
        if sized:
            top = ", ".join(f"{p}({n}L)" for n, p in sorted(sized, reverse=True)[:10])
            extra.append(f"Largest source files (>=400L): {top}")
    elif pillar == "security-guard":
        bp_dir = root / "blueprints"
        if bp_dir.is_dir():
            bps = sorted(p.relative_to(root).as_posix() for p in bp_dir.rglob("*.y*ml"))
            if bps:
                extra.append(f"Blueprints ({len(bps)}): {', '.join(bps[:8])}")
        diag = list((root / "custom_components").glob("*/diagnostics.py")) if (root / "custom_components").is_dir() else []
        if diag:
            has_redact = "ISSUE_KEYS_TO_REDACT" in diag[0].read_text(encoding="utf-8", errors="replace")
            extra.append(f"{diag[0].relative_to(root).as_posix()}: ISSUE_KEYS_TO_REDACT={has_redact}")
    return extra


def build_pillar_context_bundle(
    root: Path,
    profile: dict[str, Any],
    pillar: str,
    sig: dict[str, Any],
    *,
    max_chars: int = 5600,
) -> str:
    """Build compact, file-grounded inline evidence so stateless backends analyze real repo code."""
    parts: list[str] = []
    mod_counts = profile.get("module_counts") or {}
    if mod_counts:
        mod_str = ", ".join(f"{k}={v}" for k, v in list(mod_counts.items())[:10])
        parts.append(f"Modules: {mod_str}")

    subp = profile.get("subprojects") or {}
    if subp:
        parts.append("Subprojects: " + ", ".join(f"{k}({v})" for k, v in subp.items()))

    dirty = _git_status_summary(root)
    if dirty:
        parts.append("Uncommitted files:\n" + "\n".join(dirty[:20]))

    hits = list(sig.get("hits") or [])
    if hits:
        hit_lines: list[str] = []
        for idx, h in enumerate(hits[:20]):
            hit_lines.append(f"- {h}")
            if idx < _MAX_SNIPPET_HITS:
                snip = _snippet_for_hit(root, h)
                if snip:
                    hit_lines.append(snip)
        parts.append(f"Pre-scan findings ({len(hits)}):\n" + "\n".join(hit_lines))
    else:
        parts.append("Pre-scan findings: 0 automated hits (inspect module/docs metadata below).")

    parts.extend(_pillar_extra_evidence(root, profile, pillar, sig))

    bundle = "\n\n".join(parts)
    if len(bundle) > max_chars:
        return bundle[: max_chars - 24] + "\n... [context truncated]"
    return bundle


_CITED_PATH_RE = re.compile(r"`((?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+\.(?:py|kt|kts|java|ts|tsx|js|mjs|css|html|md|yml|yaml|json|xml))`")
_UNCLOSED_COMMENT_CLAIM_RE = re.compile(r"(?:unclosed|missing[^\n]{0,40}-->|malformed)[^\n]{0,80}(?:comment|exclude-end|-->)", re.I)


def verify_review_outputs(root: Path, results: list[dict[str, Any]]) -> dict[str, Any]:
    """Deterministically check pillar outputs for hallucinated file paths or false HTML-comment claims."""
    repo = Path(root).resolve()
    flagged: list[dict[str, str]] = []
    verified = 0
    for item in results:
        if not item.get("ok"):
            continue
        verified += 1
        pid = str(item.get("id") or "")
        text = str(item.get("output") or "")
        seen_paths: set[str] = set()
        for m in _CITED_PATH_RE.finditer(text):
            rel = m.group(1).strip()
            if rel in seen_paths or rel.startswith(("http://", "https://")):
                continue
            seen_paths.add(rel)
            if not (repo / rel).exists():
                flagged.append({"pillar": pid, "kind": "missing_path", "detail": f"cited path does not exist: {rel}"})
        if _UNCLOSED_COMMENT_CLAIM_RE.search(text) and "README.md" in text:
            readme = repo / "README.md"
            if readme.is_file():
                rt = readme.read_text(encoding="utf-8", errors="replace")
                if rt.count("<!--") == rt.count("-->"):
                    flagged.append({"pillar": pid, "kind": "false_unclosed_comment", "detail": "README.md has balanced <!-- and --> delimiters"})
    return {"verified_pillars": verified, "flagged_hallucinations": flagged, "grounding_ok": not flagged}
