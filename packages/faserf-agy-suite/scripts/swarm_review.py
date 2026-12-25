"""Universal modular 7+2 pillar /swarm-review planner, static pre-scanner, and runner."""

from __future__ import annotations

import re
from pathlib import Path
from typing import Any

from config_store import load_config
from fswarm_orchestrator import dispatch_fswarm, resolve_execution_mode
from swarm_pane import (
    build_swarm_pane_plan,
    model_hotswap_spec,
    screenshot_brief_instruction,
)
from swarm_review_context import (
    build_pillar_context_bundle,
    detect_compose_motion,
    detect_monorepo_details,
    is_compose_ui_file,
    iter_balanced_repo_files,
    verify_review_outputs,
)
from swarm_review_profiles import (
    ALL_PILLARS,
    HYBRID_OFFLOAD_PILLARS,
    IGNORE_DIRS,
    PILLAR_ALIASES,
    PILLAR_SPECS,
    build_live_prechecks,
    default_live_adapters,
    detect_extended_archetype,
    is_caller_only_workflow,
    is_test_file,
    is_vendored_or_generated,
    scan_specialist_line,
    select_pillars_for_profile,
    slugify_repo_prefix,
)

__all__ = [
    "ALL_PILLARS", "PILLAR_ALIASES", "PILLAR_SPECS", "detect_repo_profile",
    "format_review_markdown", "parse_pillars", "plan_swarm_review",
    "run_swarm_review", "scan_repo_signals",
]

_IGNORE_DIRS = IGNORE_DIRS
_UI_EXTS = frozenset({".css", ".scss", ".html", ".tsx", ".jsx", ".vue", ".svelte"})
_CODE_EXTS = frozenset({".py", ".ts", ".tsx", ".js", ".mjs", ".jsx", ".go", ".dart", ".kt", ".java", ".cs"})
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


def parse_pillars(raw: str | list[str] | None, *, cfg: dict[str, Any] | None = None) -> list[str]:
    """Normalize explicit pillar selector string/list into canonical names."""
    chosen, _skipped = select_pillars_for_profile({"repo_type": "generic", "has_ui": True}, raw, cfg=cfg)
    return chosen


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
    has_ui = (
        any((root / d).is_dir() for d in ("frontend", "web", "ui"))
        or (root / "packages" / "faserf-agy-suite" / "ui").is_dir()
        or ext_type == "android-app"
        or any(
            (p.parent.name == "Configuration" and p.suffix.lower() == ".html")
            or ("compose" in p.relative_to(root).parts and p.suffix.lower() == ".kt")
            for p in _iter_repo_files(root)
        )
    )

    if has_plugin and (root / "scripts" / "fleet_sync").is_dir():
        repo_type = "monorepo-template"
    elif ext_type:
        repo_type = ext_type
    elif has_ha:
        repo_type = "ha-integration"
    elif has_addon:
        repo_type = "ha-addon"
    elif has_plugin:
        repo_type = "agy-plugin"
    elif has_flutter:
        repo_type = "flutter"
    elif has_go:
        repo_type = "go"
    elif has_pkg_json and not has_pyproject:
        repo_type = "web"
    elif has_pyproject:
        repo_type = "python"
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
    elif repo_type == "jellyfin-plugin":
        cmds.extend(["dotnet build -c Release", "dotnet test"])
    elif repo_type == "android-app":
        cmds.extend(["./gradlew testDebugUnitTest", "./gradlew lintDebug"])
    elif repo_type == "ha-config":
        cmds.extend(["ha core check (via ssh ha or MCPHub)"])
    elif has_pyproject:
        cmds.extend(["ruff check .", "pytest --cov --cov-report=term-missing"])
    if (root / "frontend" / "package.json").is_file():
        cmds.extend(["npm --prefix frontend run typecheck", "npm --prefix frontend run test", "npm --prefix frontend run build"])
    elif (root / "package.json").is_file():
        cmds.extend(["npm test", "npm run build"])

    wf_dir = root / ".github" / "workflows"
    workflows = sorted(p.name for p in wf_dir.glob("*.y*ml")) if wf_dir.is_dir() else []
    docs = [name for name in ("README.md", "AGENTS.md", "SECURITY.md", "CHANGELOG.md") if (root / name).is_file()]
    if (root / "docs").is_dir():
        docs.append("docs/")

    mono = detect_monorepo_details(root, _iter_repo_files(root))
    all_langs = list(dict.fromkeys([*languages, *mono["languages"]]))
    all_cmds = list(dict.fromkeys([*cmds, *mono["verify_commands"]]))
    eff_has_ui = has_ui or any(k in mono["subprojects"] for k in ("web", "frontend", "ui", "demo-site"))

    return {
        "name": root.name, "path": str(root), "repo_type": repo_type, "languages": all_langs,
        "subprojects": mono["subprojects"], "module_counts": mono["module_counts"], "has_ui": eff_has_ui,
        "has_tests": (
            (root / "tests").is_dir() or (root / "frontend" / "package.json").is_file()
            or bool(list(root.glob("*Tests*")))
            or any(is_test_file(p.relative_to(root).as_posix(), p.name) for p in _iter_repo_files(root))
        ),
        "workflows": workflows, "docs": docs, "verify_commands": all_cmds,
    }


def scan_repo_signals(repo_path: Path, profile: dict[str, Any] | None = None) -> dict[str, dict[str, Any]]:
    """Run fast deterministic static pre-scan across all 7 core + 2 specialist pillars."""
    root = Path(repo_path).resolve()
    prof = profile or detect_repo_profile(root)
    files = _iter_repo_files(root)

    ui_files, has_reduced_motion, has_motion = 0, False, False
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
            has_reduced_motion = has_reduced_motion or ("prefers-reduced-motion" in text)
            has_motion = has_motion or any(k in text for k in ("@keyframes", "transition:", "animation:"))
            if "tokens" not in rel.lower() and "theme" not in rel.lower():
                scope_txt = "\n".join(_CSS_BLOCK_RE.findall(text)) if ext == ".ts" else text
                hex_matches = _HEX_COLOR_RE.findall(scope_txt)
                if len(hex_matches) >= 6:
                    _add_hit(buckets["ui-ux-motion"], rel, 0, f"{len(hex_matches)} raw hex colors (check token usage)")
        elif ext == ".kt" and not is_test and is_compose_ui_file(rel, text):
            ui_files += 1
            cm, crm = detect_compose_motion(text)
            has_motion = has_motion or cm
            has_reduced_motion = has_reduced_motion or crm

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

    if has_motion and not has_reduced_motion:
        _add_hit(buckets["ui-ux-motion"], ".", 0, "CSS animations/transitions found without prefers-reduced-motion guard")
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

    ratio = round(test_count / max(1, src_count), 2)
    if src_count >= 5 and test_count == 0:
        _add_hit(buckets["ci-tests-coverage"], "tests/", 0, f"no test files detected for {src_count} source files")
    elif src_count >= 10 and ratio < 0.25:
        _add_hit(buckets["ci-tests-coverage"], "tests/", 0, f"low test-to-source ratio ({test_count}/{src_count} = {ratio})")

    out: dict[str, dict[str, Any]] = {p: {"hits": buckets[p]} for p in ALL_PILLARS}
    out["ui-ux-motion"].update({"ui_files": ui_files, "has_motion": has_motion, "has_reduced_motion": has_reduced_motion})
    out["docs-readme"]["docs"] = prof["docs"]
    out["ci-tests-coverage"].update({"workflows": len(prof["workflows"]), "src_files": src_count, "test_files": test_count, "test_ratio": ratio})
    return out


def plan_swarm_review(
    repo_path: str | Path = ".",
    *,
    pillars: str | list[str] | None = "all",
    mode: str = "autopilot",
    force_fswarm_mode: str = "",
    cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build an Official-Swarm-Mode modular review, fix, verify & final-review plan."""
    active_cfg = cfg or load_config()
    root = Path(repo_path).resolve()
    sr_cfg = active_cfg.get("modules", {}).get("swarm_review", {})
    profile = detect_repo_profile(root)
    selected, skipped = select_pillars_for_profile(profile, pillars, cfg=active_cfg)
    signals = scan_repo_signals(root, profile)
    fswarm_mode = resolve_execution_mode(active_cfg, force_mode=force_fswarm_mode)
    live_adapters = default_live_adapters(active_cfg)
    worker_prefix = slugify_repo_prefix(profile["name"])
    is_external = root != Path.cwd().resolve()
    fixer_workspace = "inherit" if is_external else "share"
    offload_pillars = sorted(p for p in selected if p in HYBRID_OFFLOAD_PILLARS)

    use_pane = bool(sr_cfg.get("write_swarm_pane", True))
    use_shots = bool(sr_cfg.get("screenshot_timeline", True)) and profile["has_ui"]
    allow_fork = bool(sr_cfg.get("allow_fork_workers", True))
    hotswap = model_hotswap_spec() if sr_cfg.get("model_hotswap_on_quota", True) else None
    shot_note = f" {screenshot_brief_instruction()}" if use_shots else ""

    audits: list[dict[str, Any]] = []
    fixers: list[dict[str, Any]] = []
    for pillar in selected:
        spec = PILLAR_SPECS[pillar]
        sig = signals[pillar]
        exec_target = "fswarm" if (fswarm_mode == "zero_host_dag" or pillar in HYBRID_OFFLOAD_PILLARS) else "native_swarm"
        ui_extra = shot_note if pillar == "ui-ux-motion" else ""
        context_bundle = build_pillar_context_bundle(root, profile, pillar, sig)
        prompt = (
            f"[{pillar}] Authorized defensive static review of '{profile['name']}' "
            f"({profile['repo_type']}, langs={profile['languages']}).\n"
            f"Checklist: {spec['checklist']}{ui_extra}\n\n"
            f"GROUNDED REPO EVIDENCE:\n{context_bundle}\n\n"
            "Return prioritized P0-P3 findings strictly grounded in the evidence above with exact "
            "file paths, line numbers, root cause, and concrete minimal fix."
        )
        shard_tasks = [h.split(":")[0] for h in sig["hits"][:4]] if len(sig["hits"]) >= 8 else []
        audits.append({
            "id": f"{worker_prefix}-audit-{pillar}", "pillar": pillar, "title": f"Audit: {spec['title']}",
            "domain": spec["domain"], "repo": str(root), "workspace": "inherit", "execution": exec_target,
            "model_hint": "auto/coding" if pillar != "docs-readme" else "auto/fast",
            "signals_count": len(sig["hits"]), "signals": sig, "prompt": prompt,
            "tasks": shard_tasks, "n": 1, "screenshot_timeline": bool(pillar == "ui-ux-motion" and use_shots),
            "fork": "coordinator" if allow_fork else None,
        })
        fixers.append({
            "id": f"{worker_prefix}-fix-{pillar}", "pillar": pillar, "title": f"Fix: {spec['title']}",
            "workspace": fixer_workspace, "disjoint_ownership_required": is_external, "ownership": spec["ownership"],
            "fork": "coordinator" if allow_fork else None,
            "screenshot_timeline": bool(pillar == "ui-ux-motion" and use_shots),
        })

    task_map = {f"{worker_prefix}-{a['pillar']}": a["title"] for a in audits}
    mon_id, ver_id, rev_id = f"{worker_prefix}-monitor", f"{worker_prefix}-verifier", f"{worker_prefix}-reviewer"
    if sr_cfg.get("enable_monitor", True):
        task_map[mon_id] = "Stall monitor (swarm_monitor 3m cron)"
    task_map[ver_id] = "Run builds, lint, types, tests & coverage"
    if sr_cfg.get("enable_final_reviewer", True):
        task_map[rev_id] = "Independent adversarial diff gate"

    threads = [
        {"id": "t-product", "title": "UI/UX, Docs & Live Ops", "goal": "Polish UI/motion, docs, parity, and live system ops.", "tasks": [f"{worker_prefix}-{p}" for p in selected if p in ("ui-ux-motion", "docs-readme", "feature-parity", "ha-live-ops", "jellyfin-live-ops")]},
        {"id": "t-quality", "title": "Security, Logic, Efficiency & CI", "goal": "Harden security, fix bugs, save power & expand CI/coverage.", "tasks": [f"{worker_prefix}-{p}" for p in selected if p in ("security-guard", "bugs-logic-flow", "efficiency-power", "ci-tests-coverage")]},
        {"id": "t-gate", "title": "Verify & Final Gate", "goal": "Verify checks green and pass independent diff review.", "tasks": [k for k in (ver_id, rev_id, mon_id) if k in task_map]},
    ]
    pane_plan = build_swarm_pane_plan(
        goal_title=f"Swarm Review: {profile['name']}",
        goal_line=f"{len(selected)} pillars, verify, final gate, commit each.",
        tasks=task_map,
        threads=threads,
    )

    return {
        "ok": True, "repo": str(root), "repo_profile": profile, "mode": mode, "fswarm_mode": fswarm_mode,
        "worker_prefix": worker_prefix, "is_external_repo": is_external, "hybrid_offload_pillars": offload_pillars,
        "pillars": selected, "skipped_pillars": skipped, "live_adapters": live_adapters,
        "live_prechecks": build_live_prechecks(profile, live_adapters),
        "enable_browser_checks": bool(sr_cfg.get("enable_browser_checks", True)) and profile["has_ui"],
        "enable_monitor": bool(sr_cfg.get("enable_monitor", True)),
        "enable_final_reviewer": bool(sr_cfg.get("enable_final_reviewer", True)),
        "write_swarm_pane": use_pane, "screenshot_timeline": use_shots,
        "allow_fork_workers": allow_fork, "model_hotswap": hotswap,
        "signals": signals, "swarm_pane_plan": pane_plan,
        "monitor_brief": "Load builtin swarm_monitor skill. Watch board with 3-min daemon cron; wake any stalled member. Go dormant on [done].",
        "phase1_audits": audits,
        "phase2_consolidation_rules": [
            "Deduplicate overlapping findings across active pillars.",
            "Rank strictly P0 (critical/security/breakage) -> P1 (bugs/CI/efficiency) -> P2 (parity/docs/a11y) -> P3 (polish).",
            "Assign strictly disjoint file ownership per fixer worker; commit atomically after every completed subtask.",
        ],
        "phase3_fixers": fixers,
        "phase4_verifier": {"id": ver_id, "commands": profile["verify_commands"], "browser_check": bool(sr_cfg.get("enable_browser_checks", True)) and profile["has_ui"]},
        "phase5_final_reviewer": {"id": rev_id, "fork": "coordinator" if allow_fork else None, "rule": "Read-only independent gatekeeper. Never edited Phase 3 files. Reviews full git diff against active pillars, Dec 2026 standards, efficiency/power, coverage delta, and privacy rules. Must post APPROVE before [done]."},
    }


def format_review_markdown(result: dict[str, Any]) -> str:
    """Render a compact Markdown summary suitable for terminal, PR comments, and Step Summary."""
    prof = result.get("repo_profile") or {}
    signals = result.get("signals") or {}
    skipped = result.get("skipped_pillars") or []
    lines = [
        f"## Swarm Review — `{prof.get('name', 'repo')}` (`{prof.get('repo_type', 'generic')}`)", "",
        f"- **Mode:** `{result.get('mode', 'audit-only')}` · **Orchestrator:** `{result.get('fswarm_mode', 'hybrid_native_swarm')}`",
        f"- **Active Pillars ({len(result.get('pillars', []))}):** {', '.join(f'`{p}`' for p in result.get('pillars', []))}",
    ]
    if skipped:
        lines.append(f"- **Auto-Skipped ({len(skipped)}):** {', '.join(f'`{p}`' for p in skipped)}")
    lines.extend([
        f"- **Verify Commands:** `{len(prof.get('verify_commands') or [])}` · **Workflows:** `{len(prof.get('workflows') or [])}`", "",
        "### Pre-Scan Signals", "", "| Pillar | Hits | Top Signal |", "| :--- | ---: | :--- |",
    ])
    for pillar in result.get("pillars", []):
        hits = (signals.get(pillar) or {}).get("hits") or []
        top = hits[0].replace("|", "\\|") if hits else "clean"
        lines.append(f"| `{pillar}` | {len(hits)} | {top[:90]} |")
    dispatch_obj = result.get("dispatch") or {}
    routing = dispatch_obj.get("routing_summary") or {}
    if routing:
        by_b = ", ".join(f"`{k}`={v}" for k, v in (routing.get("by_backend") or {}).items())
        lines.append(f"- **Routing:** {by_b} · **AGY Offload:** `{routing.get('agy_host_offload_pct', 0)}%`")
    qr = result.get("quality_review") or {}
    if qr:
        lines.append(f"- **Quality Review:** grounding_ok=`{qr.get('grounding_ok')}` · flagged=`{len(qr.get('flagged_hallucinations') or [])}`")
    dispatch_res = dispatch_obj.get("results") or []
    if dispatch_res:
        lines.extend(["", "### External `/fswarm` Audit Results", ""])
        for item in dispatch_res:
            status = "OK" if item.get("ok") else ("LOCAL_FALLBACK" if item.get("needs_local_fallback") else "FAILED")
            lines.append(f"- **`{item.get('id')}`** (`{item.get('backend_used') or 'none'}`): **{status}** — {str(item.get('output') or '')[:220]}")
    return "\n".join(lines) + "\n"


def run_swarm_review(
    repo_path: str | Path = ".", *, pillars: str | list[str] | None = "all", mode: str = "audit-only",
    dry_run: bool = False, force_fswarm_mode: str = "", strict_zero_host: bool = False,
    timeout_s: int | None = None, cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Plan and execute read-only external pillar audits via /fswarm, flagging local fallbacks honestly."""
    active_cfg = cfg or load_config()
    eff_mode = "zero_host_dag" if strict_zero_host else force_fswarm_mode
    plan = plan_swarm_review(repo_path, pillars=pillars, mode=mode, force_fswarm_mode=eff_mode, cfg=active_cfg)
    fswarm_audits = [a for a in plan["phase1_audits"] if a.get("execution") == "fswarm"]
    native_audits = [a for a in plan["phase1_audits"] if a.get("execution") != "fswarm"]
    subtasks = [
        {"id": a["id"], "title": a["title"], "prompt": a["prompt"], "domain": a["domain"], "repo": a["repo"],
         "model_hint": a.get("model_hint") or "auto/coding", "workspace": a.get("workspace") or "inherit",
         "fork": a.get("fork"), "read_only": True}
        for a in fswarm_audits
    ]
    if dry_run or not subtasks:
        res = {**plan, "dry_run": dry_run, "native_swarm_audits": native_audits, "dispatch": {"ok": True, "dry_run": dry_run, "results": [], "fallback_tasks": []}}
    else:
        dispatch = dispatch_fswarm(
            f"Swarm review audit for {plan['repo_profile']['name']}",
            subtasks=subtasks, cfg=active_cfg, force_mode="zero_host_dag", repo=plan["repo"],
            persist=True, timeout_s=110 if timeout_s is None else timeout_s, strict_zero_host=True if strict_zero_host else None,
        )
        res = {**plan, "dry_run": False, "native_swarm_audits": native_audits, "dispatch": dispatch,
               "quality_review": verify_review_outputs(Path(plan["repo"]), dispatch.get("results") or [])}
    res["markdown"] = format_review_markdown(res)
    return res
