"""Deterministic repository archetype detection and static pre-scan for /swarm-review."""

from __future__ import annotations

import re
from pathlib import Path
from typing import Any

from swarm_review_context import (
    detect_compose_motion,
    detect_monorepo_details,
    is_compose_ui_file,
    iter_balanced_repo_files,
)
from swarm_review_deep_checks import run_deep_checks
from swarm_review_ha_checks import has_ha_custom_ui
from swarm_review_profiles import (
    ALL_PILLARS,
    IGNORE_DIRS,
    detect_extended_archetype,
    is_caller_only_workflow,
    is_test_file,
    is_vendored_or_generated,
    scan_specialist_line,
)

_IGNORE_DIRS = IGNORE_DIRS
_UI_EXTS = frozenset({".css", ".scss", ".html", ".tsx", ".jsx", ".vue", ".svelte"})
_CODE_EXTS = frozenset({".py", ".ts", ".tsx", ".js", ".mjs", ".jsx", ".go", ".dart", ".kt", ".java", ".cs"})
_BINARY_EXTS = frozenset({".webp", ".png", ".jpg", ".jpeg", ".gif", ".ico", ".woff2"})
_MAX_SCAN_FILES = 2500
_MAX_HITS = 20

_TODO_RE = re.compile(r"\b(?:TODO|FIXME|TBD|XXX|HACK)\b|\bTODO\s*\(|NotImplementedError|UnsupportedOperationException")
_RAISE_E_RE = re.compile(r"^\s*raise\s+e\b")
_EXCEPT_PASS_RE = re.compile(r"except[^:\n]*:\s*pass\b")
_PRIVATE_IP_RE = re.compile(r"\b(?:100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d+\.\d+|192\.168\.\d+\.\d+)\b")
_HOME_PATH_RE = re.compile(r"(?:/(?:ro" + r"ot|home/[a-zA-Z0-9_-]+)/|C:\\Users\\)")
_UNPINNED_ACTION_RE = re.compile(r"uses:\s*([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)?)@(v\d+|main|master)\b")
_OUTDATED_ACTION_RE = re.compile(r"(actions/(?:checkout|setup-python|setup-node)@[^\n#]*#\s*v([1-6])\b|actions/github-script@[^\n#]*#\s*v([1-8])\b|actions/(?:checkout|setup-python|setup-node)@v([1-6])\b|actions/github-script@v([1-8])\b)")
_MD_LINK_RE = re.compile(r"\[[^\]]+\]\(([^)#\s]+)(?:#[^)]*)?\)")
_HEX_COLOR_RE = re.compile(r"#[0-9a-fA-F]{3,8}\b")
_RISK_CALL_RE = re.compile(r"(?<!\.)\b(?:eval|exec)\s*\(|\bshell\s*=\s*True\b|\binnerHTML\s*=|\bdangerouslySetInnerHTML\b")
_LIT_UI_RE = re.compile(r"@customElement\s*\(|\bcss`|\bhtml`")
_CSS_BLOCK_RE = re.compile(r"\bcss`([^`]*)`", re.S)
_RUNTIME_TEST_DEP_RE = re.compile(r"""["']\s*(pytest(?:-[a-z0-9_.-]+)?|ruff|mypy|coverage|unittest2|tox|nox)\b""", re.I)


def _iter_repo_files(repo_path: Path, limit: int = _MAX_SCAN_FILES) -> list[Path]:
    return iter_balanced_repo_files(repo_path, limit=limit)


def _safe_read(path: Path) -> str:
    try:
        if path.stat().st_size > 250_000:
            return ""
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def _add_hit(bucket: list[str], rel: str, line_no: int, note: str) -> None:
    if len(bucket) < _MAX_HITS:
        bucket.append(f"{rel}:{line_no}: {note[:110]}" if line_no > 0 else f"{rel}: {note[:110]}")


def detect_repo_profile(repo_path: Path) -> dict[str, Any]:
    """Auto-detect archetype (incl. ha-config, jellyfin-plugin, android-app), UI, docs & verify commands."""
    root = Path(repo_path).resolve()
    ext_type = detect_extended_archetype(root)
    has_ha = (root / "custom_components").is_dir() or (root / "hacs.json").is_file()
    has_addon = (root / "config.yaml").is_file() and (root / "Dockerfile").is_file()
    has_plugin = (root / "packages" / "faserf-agy-suite" / "plugin.json").is_file() or (root / "plugin.json").is_file()
    has_pkg_json = (root / "package.json").is_file() or (root / "frontend" / "package.json").is_file()
    has_pyproject = (root / "pyproject.toml").is_file()
    has_go = (root / "go.mod").is_file()
    has_flutter = (root / "pubspec.yaml").is_file()
    balanced_files = _iter_repo_files(root)
    mono = detect_monorepo_details(root, balanced_files)
    has_ui = (
        any((root / d).is_dir() for d in ("frontend", "web", "ui", "dashboards", "themes"))
        or (root / "ui-lovelace.yaml").is_file()
        or (root / "packages" / "faserf-agy-suite" / "ui").is_dir()
        or ext_type == "android-app"
        or (has_ha and has_ha_custom_ui(root))
        or any(
            (p.parent.name == "Configuration" and p.suffix.lower() == ".html")
            or ("compose" in p.relative_to(root).parts and p.suffix.lower() == ".kt")
            for p in balanced_files
        )
    )

    archetypes: list[str] = []
    if ext_type:
        archetypes.append(ext_type)
    if "desktop" in mono["subprojects"] and "kotlin-desktop" not in archetypes:
        archetypes.append("kotlin-desktop")
    if "rust" in mono["languages"] and "rust" not in archetypes:
        archetypes.append("rust")
    if any(k in mono["subprojects"] for k in ("web", "frontend", "ui")) and "web-pwa" not in archetypes:
        archetypes.append("web-pwa")
    if any(k in mono["subprojects"] for k in ("server", "backend", "api")) and "python-backend" not in archetypes:
        archetypes.append("python-backend")
    if "docker" in mono["subprojects"] and "docker-hub" not in archetypes:
        archetypes.append("docker-hub")
    if "plugins" in mono["subprojects"] and "plugin-platform" not in archetypes:
        archetypes.append("plugin-platform")
    if has_ha and "ha-integration" not in archetypes:
        archetypes.append("ha-integration")
    if has_addon and "ha-addon" not in archetypes:
        archetypes.append("ha-addon")
    if has_plugin and "agy-plugin" not in archetypes:
        archetypes.append("agy-plugin")
    if has_flutter and "flutter" not in archetypes:
        archetypes.append("flutter")
    if has_go and "go" not in archetypes:
        archetypes.append("go")
    if has_pkg_json and not has_pyproject and "web" not in archetypes and "web-pwa" not in archetypes:
        archetypes.append("web")
    if has_pyproject and "python" not in archetypes and "python-backend" not in archetypes:
        archetypes.append("python")

    is_ha_with_panel = has_ha and set(archetypes) <= {"ha-integration", "web-pwa", "python", "python-backend"}
    if has_plugin and (root / "scripts" / "fleet_sync").is_dir():
        repo_type = "monorepo-template"
    elif is_ha_with_panel:
        repo_type = "ha-integration"
    elif len(archetypes) >= 2 or len(mono["subprojects"]) >= 2:
        repo_type = "polyglot-monorepo"
    elif archetypes:
        repo_type = archetypes[0]
    else:
        repo_type = "generic"

    languages: list[str] = []
    if has_pyproject or list(root.glob("*.py")) or has_ha:
        languages.append("python")
    if has_pkg_json or list(root.glob("*.mjs")):
        languages.append("javascript/typescript")
    if repo_type == "jellyfin-plugin" or list(root.glob("*.sln")):
        languages.append("csharp/dotnet")
    if repo_type == "android-app":
        languages.append("kotlin/android")
    if has_go:
        languages.append("go")
    if has_flutter:
        languages.append("dart")

    cmds: list[str] = []
    if has_plugin and (root / "packages" / "faserf-agy-suite").is_dir():
        cmds.extend([
            "node packages/faserf-agy-suite/scripts/sync-shared-specs.mjs --check",
            "node packages/faserf-agy-suite/scripts/generate-agy-theme.mjs --check",
            "node packages/faserf-agy-suite/scripts/build-suite-ui.mjs --check",
            "node --test packages/faserf-agy-suite/tests/theme.test.mjs",
            "pytest packages/faserf-agy-suite/tests",
            "ruff check packages/faserf-agy-suite/scripts packages/faserf-agy-suite/tests",
        ])
    elif repo_type == "jellyfin-plugin" or "jellyfin-plugin" in archetypes:
        cmds.extend(["dotnet build -c Release", "dotnet test"])
    elif repo_type == "android-app" or "android-app" in archetypes:
        app_gradle = root / "app" / "build.gradle.kts"
        has_flavor = app_gradle.is_file() and "productFlavors" in app_gradle.read_text(encoding="utf-8", errors="replace")
        if has_flavor:
            cmds.extend(["./gradlew testStandardDebugUnitTest", "./gradlew lintStandardDebug"])
        else:
            cmds.extend(["./gradlew testDebugUnitTest", "./gradlew lintDebug"])
    elif repo_type == "ha-config":
        if (root / "scripts" / "validate_automations.py").is_file():
            cmds.append("python3 scripts/validate_automations.py")
        cmds.extend(["ha core check (via ssh ha or MCPHub)"])
    elif has_pyproject:
        cmds.extend(["ruff check .", "pytest --cov --cov-report=term-missing"])
    if (root / "frontend" / "package.json").is_file():
        cmds.extend(["npm --prefix frontend run typecheck", "npm --prefix frontend run test", "npm --prefix frontend run build"])
    elif (root / "package.json").is_file():
        import json as _json

        try:
            _root_pkg = _json.loads((root / "package.json").read_text(encoding="utf-8", errors="replace"))
            _root_scripts = _root_pkg.get("scripts") if isinstance(_root_pkg, dict) else {}
        except (OSError, _json.JSONDecodeError):
            _root_scripts = {}
        if isinstance(_root_scripts, dict):
            if "test" in _root_scripts:
                cmds.append("npm test")
            if "build" in _root_scripts:
                cmds.append("npm run build")

    wf_dir = root / ".github" / "workflows"
    workflows = sorted(p.name for p in wf_dir.glob("*.y*ml")) if wf_dir.is_dir() else []
    docs = [name for name in ("README.md", "ARCHITECTURE.md", "SETUP.md", "CONTRIBUTING.md", "AGENTS.md", "SECURITY.md", "CHANGELOG.md") if (root / name).is_file()]
    if (root / "docs").is_dir():
        docs.append("docs/")

    all_langs = list(dict.fromkeys([*languages, *mono["languages"]]))
    all_cmds = list(dict.fromkeys([*cmds, *mono["verify_commands"]]))
    eff_has_ui = has_ui or any(k in mono["subprojects"] for k in ("web", "frontend", "ui", "demo-site"))

    return {
        "name": root.name, "path": str(root), "repo_type": repo_type, "archetypes": archetypes, "languages": all_langs,
        "subprojects": mono["subprojects"], "module_counts": mono["module_counts"], "has_ui": eff_has_ui,
        "has_tests": (
            (root / "tests").is_dir() or (root / "frontend" / "package.json").is_file()
            or bool(list(root.glob("*Tests*")))
            or any(is_test_file(p.relative_to(root).as_posix(), p.name) for p in balanced_files)
        ),
        "workflows": workflows, "docs": docs, "verify_commands": all_cmds,
    }


def _compose_surface_for(rel: str) -> str:
    low = f"/{rel.lower()}"
    if any(tok in low for tok in ("/desktop/", "/app-desktop/", "/jvmmain/", "/desktopmain/")) or low.rsplit("/", 1)[-1].startswith("desktop"):
        return "desktop-compose"
    return "android-compose"


def scan_repo_signals(repo_path: Path, profile: dict[str, Any] | None = None) -> dict[str, dict[str, Any]]:
    """Run fast deterministic static pre-scan across all 7 core + 3 specialist pillars."""
    root = Path(repo_path).resolve()
    prof = profile or detect_repo_profile(root)
    files = _iter_repo_files(root)

    ui_files = 0
    motion_by_surface: dict[str, dict[str, bool]] = {
        "web": {"has_motion": False, "has_reduced_motion": False},
        "android-compose": {"has_motion": False, "has_reduced_motion": False},
        "desktop-compose": {"has_motion": False, "has_reduced_motion": False},
    }
    buckets: dict[str, list[str]] = {p: [] for p in ALL_PILLARS}
    src_count = test_count = 0
    readme_seen = False
    readme_text = ""

    for fpath in files:
        rel = fpath.relative_to(root).as_posix()
        ext = fpath.suffix.lower()
        is_test = is_test_file(rel, fpath.name)
        is_vendor = is_vendored_or_generated(rel, fpath.name)
        is_workflow = rel.startswith(".github/workflows/") and ext in (".yml", ".yaml")
        is_doc = ext == ".md"
        if is_vendor and not is_workflow and not is_doc:
            continue
        if ext in _CODE_EXTS:
            if is_test:
                test_count += 1
            else:
                src_count += 1
        if ext in _UI_EXTS or (ext == ".mjs" and "ui" in rel.lower()):
            ui_files += 1
        if ext in _BINARY_EXTS:
            continue

        text = _safe_read(fpath)
        if not text:
            continue
        if rel == "README.md":
            readme_seen = True
            readme_text = text
        lines = text.splitlines()

        if (ext in _CODE_EXTS or is_workflow) and len(lines) > 500 and not is_test:
            _add_hit(buckets["bugs-logic-flow"], rel, len(lines), f"file exceeds 500-line limit ({len(lines)} lines)")

        if is_workflow:
            if "timeout-minutes" not in text and not is_caller_only_workflow(text) and "workflow_call" not in text:
                _add_hit(buckets["ci-tests-coverage"], rel, 0, "workflow missing timeout-minutes")
            if "concurrency:" not in text and "workflow_call" not in text:
                _add_hit(buckets["ci-tests-coverage"], rel, 0, "workflow missing concurrency block")
            if "permissions: write-all" in text:
                _add_hit(buckets["security-guard"], rel, 0, "workflow uses permissions: write-all")
            for idx, line in enumerate(lines, 1):
                if _UNPINNED_ACTION_RE.search(line) and "reusable-" not in line and "./.github/" not in line:
                    _add_hit(buckets["security-guard"], rel, idx, f"unpinned action: {line.strip()[:80]}")
                if _OUTDATED_ACTION_RE.search(line):
                    _add_hit(buckets["ci-tests-coverage"], rel, idx, f"outdated action version: {line.strip()[:80]}")
            continue

        if is_doc:
            if not rel.startswith("docs/archive"):
                for idx, line in enumerate(lines, 1):
                    for m in _MD_LINK_RE.finditer(line):
                        target = m.group(1).strip()
                        if target.startswith(("http://", "https://", "mailto:", "file://", "data:", "#")):
                            continue
                        if not (fpath.parent / target).exists():
                            _add_hit(buckets["docs-readme"], rel, idx, f"broken relative link: {target}")
            continue

        if ext in _UI_EXTS or (ext == ".ts" and not is_test and _LIT_UI_RE.search(text)):
            if ext == ".ts":
                ui_files += 1
            surf = motion_by_surface["web"]
            surf["has_reduced_motion"] = surf["has_reduced_motion"] or ("prefers-reduced-motion" in text)
            surf["has_motion"] = surf["has_motion"] or any(k in text for k in ("@keyframes", "transition:", "animation:"))
            if "tokens" not in rel.lower() and "theme" not in rel.lower():
                scope_txt = "\n".join(_CSS_BLOCK_RE.findall(text)) if ext == ".ts" else text
                hex_matches = _HEX_COLOR_RE.findall(scope_txt)
                if len(hex_matches) >= 6:
                    _add_hit(buckets["ui-ux-motion"], rel, 0, f"{len(hex_matches)} raw hex colors (check token usage)")
        elif ext == ".kt" and not is_test and is_compose_ui_file(rel, text):
            ui_files += 1
            cm, crm = detect_compose_motion(text)
            surf = motion_by_surface[_compose_surface_for(rel)]
            surf["has_motion"] = surf["has_motion"] or cm
            surf["has_reduced_motion"] = surf["has_reduced_motion"] or crm

        for idx, line in enumerate(lines, 1):
            if _TODO_RE.search(line) and not is_test:
                _add_hit(buckets["feature-parity"], rel, idx, line.strip())
            if ext == ".py" and not is_test:
                if _RAISE_E_RE.match(line):
                    _add_hit(buckets["bugs-logic-flow"], rel, idx, "avoid `raise e` (use `raise ... from e` or bare `raise`)")
                if _EXCEPT_PASS_RE.search(line):
                    _add_hit(buckets["bugs-logic-flow"], rel, idx, "silent `except: pass` detected")
            if not is_test and ext in _CODE_EXTS:
                if _PRIVATE_IP_RE.search(line) and "127.0.0.1" not in line:
                    _add_hit(buckets["security-guard"], rel, idx, "possible private/Tailscale IP literal")
                if _HOME_PATH_RE.search(line) and "test" not in rel.lower() and "swarm_review" not in rel:
                    _add_hit(buckets["security-guard"], rel, idx, "possible hardcoded user-home path")
                if _RISK_CALL_RE.search(line) and "swarm_review" not in rel:
                    _add_hit(buckets["security-guard"], rel, idx, f"risky call: {line.strip()[:70]}")
            scan_specialist_line(
                rel, ext, idx, line, is_test=is_test,
                eff_hits=buckets["efficiency-power"], ha_hits=buckets["ha-live-ops"],
                jf_hits=buckets["jellyfin-live-ops"], add_hit=_add_hit,
            )

    has_motion = any(s["has_motion"] for s in motion_by_surface.values())
    has_reduced_motion = any(s["has_reduced_motion"] for s in motion_by_surface.values())
    for surface, state in motion_by_surface.items():
        if state["has_motion"] and not state["has_reduced_motion"]:
            if surface == "web":
                _add_hit(buckets["ui-ux-motion"], ".", 0, "[web] CSS animations/transitions found without prefers-reduced-motion guard")
            else:
                _add_hit(buckets["ui-ux-motion"], ".", 0, f"[{surface}] Compose animations found without reduced-motion guard (ANIMATOR_DURATION_SCALE / LocalReducedMotion)")
    if "AGENTS.md" not in prof["docs"]:
        _add_hit(buckets["docs-readme"], "AGENTS.md", 0, "missing AGENTS.md")
    if prof["repo_type"] == "ha-integration" and (root / "README.md").is_file():
        eff_readme = readme_text if readme_seen else _safe_read(root / "README.md")
        if "ha-marketplace:exclude-start" not in eff_readme:
            _add_hit(buckets["docs-readme"], "README.md", 0, "missing ha-marketplace:exclude markers")

    pyproj = root / "pyproject.toml"
    if pyproj.is_file():
        dep_block = re.search(r"\[project\][\s\S]*?dependencies\s*=\s*\[([\s\S]*?)\]", _safe_read(pyproj))
        if dep_block:
            for match in _RUNTIME_TEST_DEP_RE.finditer(dep_block.group(1)):
                _add_hit(buckets["bugs-logic-flow"], "pyproject.toml", 0, f"test/lint package in runtime dependencies: {match.group(1)}")

    if prof.get("repo_type") == "ha-config" or "ha-config" in (prof.get("archetypes") or []):
        from swarm_review_ha import scan_ha_config_repo

        scan_ha_config_repo(root, buckets)

    ratio = round(test_count / max(1, src_count), 2)
    if src_count >= 5 and test_count == 0:
        _add_hit(buckets["ci-tests-coverage"], "tests/", 0, f"no test files detected for {src_count} source files")
    elif src_count >= 10 and ratio < 0.25:
        _add_hit(buckets["ci-tests-coverage"], "tests/", 0, f"low test-to-source ratio ({test_count}/{src_count} = {ratio})")

    run_deep_checks(root, buckets)

    out: dict[str, dict[str, Any]] = {p: {"hits": buckets[p]} for p in ALL_PILLARS}
    out["ui-ux-motion"].update({
        "ui_files": ui_files,
        "has_motion": has_motion,
        "has_reduced_motion": has_reduced_motion,
        "motion_by_surface": motion_by_surface,
    })
    out["docs-readme"]["docs"] = prof["docs"]
    out["ci-tests-coverage"].update({"workflows": len(prof["workflows"]), "src_files": src_count, "test_files": test_count, "test_ratio": ratio})
    return out
