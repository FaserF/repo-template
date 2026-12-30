"""Universal modular 7+2 pillar /swarm-review planner, static pre-scanner, and runner."""

from __future__ import annotations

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
    verify_review_outputs,
)
from swarm_review_gates import build_decision_gate
from swarm_review_ha import run_ha_live_sync_audit
from swarm_review_profiles import (
    ALL_PILLARS,
    HYBRID_OFFLOAD_PILLARS,
    PILLAR_ALIASES,
    PILLAR_SPECS,
    build_live_prechecks,
    default_live_adapters,
    select_pillars_for_profile,
    slugify_repo_prefix,
)
from swarm_review_scan import detect_repo_profile, scan_repo_signals

__all__ = [
    "ALL_PILLARS",
    "PILLAR_ALIASES",
    "PILLAR_SPECS",
    "detect_repo_profile",
    "format_review_markdown",
    "parse_pillars",
    "plan_swarm_review",
    "run_swarm_review",
    "scan_repo_signals",
]


def parse_pillars(raw: str | list[str] | None, *, cfg: dict[str, Any] | None = None) -> list[str]:
    """Normalize explicit pillar selector string/list into canonical names."""
    chosen, _skipped = select_pillars_for_profile({"repo_type": "generic", "has_ui": True}, raw, cfg=cfg)
    return chosen


def _build_surface_shards(profile: dict[str, Any], worker_prefix: str) -> list[dict[str, Any]]:
    """Build strictly disjoint surface shards for deep-sharded polyglot monorepo reviews."""
    subp = profile.get("subprojects") or {}
    mc = profile.get("module_counts") or {}
    archetypes = set(profile.get("archetypes") or [])
    shards: list[dict[str, Any]] = []
    if "app" in mc or "core" in mc:
        shards.append({"id": f"{worker_prefix}-shard-app-core", "surface": "android-app-core", "paths": [p for p in ("app/", "core/", "settings.gradle.kts", "build.gradle.kts") if p.rstrip("/") in mc or p.endswith(".kts")], "ownership": "app/, core/, root Gradle files"})
    if "feature" in mc:
        shards.append({"id": f"{worker_prefix}-shard-features", "surface": "android-features", "paths": ["feature/", *(["plugins/"] if "plugins" in subp or "plugins" in mc else [])], "ownership": "feature/, plugins/"})
    if "server" in subp or "backend" in subp or "api" in subp:
        srv = next(k for k in ("server", "backend", "api") if k in subp)
        shards.append({"id": f"{worker_prefix}-shard-server", "surface": "server", "paths": [f"{srv}/"], "ownership": f"{srv}/"})
    if any(k in subp for k in ("web", "frontend", "ui", "demo-site", "e2e")):
        web_paths = [f"{k}/" for k in ("web", "frontend", "ui", "demo-site", "e2e") if k in subp or k in mc]
        shards.append({"id": f"{worker_prefix}-shard-web", "surface": "web-e2e", "paths": web_paths, "ownership": ", ".join(web_paths)})
    if "desktop" in subp or any(v == "rust" for v in subp.values()):
        d_paths = ["desktop/"] if "desktop" in subp else [f"{k}/" for k, v in subp.items() if v == "rust"]
        shards.append({"id": f"{worker_prefix}-shard-desktop", "surface": "desktop-native", "paths": d_paths, "ownership": ", ".join(d_paths)})
    if "jellyfin-plugin" in archetypes:
        root_path = Path(str(profile.get("path") or "."))
        plugin_dirs = sorted(
            d for d in root_path.iterdir()
            if d.is_dir() and not d.name.endswith(".Tests") and any(d.glob("*.csproj"))
        ) if root_path.is_dir() else []
        p_root = plugin_dirs[0] if plugin_dirs else None
        if p_root is not None:
            p_rel = p_root.name
            dotnet_groups = (
                ("dotnet-api", "dotnet-api-controllers", ("Controllers", "Filters", "Api")),
                ("dotnet-providers", "dotnet-providers", ("Providers", "Channels")),
                ("dotnet-services", "dotnet-services", ("Services", "ScheduledTasks", "Virtual", "Models")),
                ("dotnet-features", "dotnet-features", ("Features",)),
                ("plugin-ui", "plugin-ui-web", ("Configuration", "Web")),
            )
            for sid, surf, dirs in dotnet_groups:
                present = [f"{p_rel}/{d}/" for d in dirs if (p_root / d).is_dir()]
                if sid == "dotnet-api":
                    present.extend(f"{p_rel}/{f.name}" for f in sorted(p_root.glob("Plugin*.cs")))
                if sid == "plugin-ui" and (root_path / "package.json").is_file():
                    present.append("package.json")
                if present:
                    shards.append({"id": f"{worker_prefix}-shard-{sid}", "surface": surf, "paths": present, "ownership": ", ".join(present)})
        proxy_dirs = [k for k, v in subp.items() if v == "node/proxy"]
        if proxy_dirs:
            proxy_paths = [f"{k}/" for k in proxy_dirs]
            shards.append({"id": f"{worker_prefix}-shard-node-proxy", "surface": "node-proxy", "paths": proxy_paths, "ownership": ", ".join(proxy_paths)})
    if profile.get("workflows") or profile.get("docs"):
        shards.append({"id": f"{worker_prefix}-shard-ci-docs", "surface": "ci-docs", "paths": [".github/workflows/", "docs/", "scripts/", "README.md", "ARCHITECTURE.md"], "ownership": ".github/workflows/, docs/, scripts/, root docs"})
    return shards


def _build_ui_surface_shards(root: Path, profile: dict[str, Any], worker_prefix: str) -> list[dict[str, Any]]:
    """Build disjoint UI surface shards for ui-multiplatform reviews."""
    subp = profile.get("subprojects") or {}
    mc = profile.get("module_counts") or {}
    archetypes = {str(a) for a in (profile.get("archetypes") or [])}
    shards: list[dict[str, Any]] = []

    web_paths = [f"{d}/" for d in ("web", "frontend", "ui", "demo-site", "e2e") if d in subp or d in mc or (root / d).is_dir()]
    if (root / "packages" / "faserf-agy-suite" / "ui").is_dir():
        web_paths.append("packages/faserf-agy-suite/ui/")
    if web_paths:
        shards.append({"id": f"{worker_prefix}-ui-web-pwa", "surface": "web-pwa", "paths": web_paths, "ownership": ", ".join(web_paths)})

    is_android = "android-app" in archetypes or profile.get("repo_type") == "android-app" or (root / "settings.gradle.kts").is_file() or (root / "settings.gradle").is_file()
    android_paths = [f"{d}/" for d in ("app", "feature") if is_android and (d in mc or (root / d).is_dir())]
    if android_paths:
        shards.append({"id": f"{worker_prefix}-ui-android-tv-phone", "surface": "android-tv-phone", "paths": android_paths, "ownership": ", ".join(android_paths)})

    desktop_paths = [f"{d}/" for d in ("app-desktop", "desktop") if d in subp or d in mc or (root / d).is_dir()]
    if not desktop_paths and "kotlin-desktop" in archetypes:
        desktop_paths = ["desktop/"]
    if desktop_paths:
        shards.append({"id": f"{worker_prefix}-ui-desktop-compose", "surface": "desktop-compose", "paths": desktop_paths, "ownership": ", ".join(desktop_paths)})

    ds_paths = [
        f"{d}/" for d in ("designsystem", "design-system", "shared-tokens", "frontend-template/shared-tokens")
        if (root / d).is_dir()
    ]
    for parent in ("core", "shared", "packages"):
        pdir = root / parent
        if pdir.is_dir():
            for child in sorted(pdir.iterdir()):
                if child.is_dir() and any(tok in child.name.lower() for tok in ("design", "theme", "token", "ui-core")):
                    rel_child = f"{child.relative_to(root).as_posix()}/"
                    if rel_child not in ds_paths:
                        ds_paths.append(rel_child)
    if ds_paths:
        shards.append({"id": f"{worker_prefix}-ui-shared-designsystem", "surface": "shared-designsystem", "paths": ds_paths, "ownership": ", ".join(ds_paths)})
    return shards


def plan_swarm_review(
    repo_path: str | Path = ".",
    *,
    pillars: str | list[str] | None = "all",
    mode: str = "",
    force_fswarm_mode: str = "",
    cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build an Official-Swarm-Mode modular review, fix, verify & final-review plan."""
    active_cfg = cfg or load_config()
    root = Path(repo_path).resolve()
    sr_cfg = active_cfg.get("modules", {}).get("swarm_review", {})
    req_mode = (mode or str(sr_cfg.get("default_mode") or "autopilot")).strip() or "autopilot"
    profile = detect_repo_profile(root)
    arch_override = str(sr_cfg.get("archetype_override") or "").strip()
    if arch_override and arch_override != "auto":
        profile["repo_type"] = arch_override
        if arch_override not in (profile.get("archetypes") or []):
            profile["archetypes"] = [arch_override, *(profile.get("archetypes") or [])]
    selected, skipped = select_pillars_for_profile(profile, pillars, cfg=active_cfg)
    signals = scan_repo_signals(root, profile)
    fswarm_mode = resolve_execution_mode(active_cfg, force_mode=force_fswarm_mode)
    live_adapters = default_live_adapters(active_cfg)
    worker_prefix = slugify_repo_prefix(profile["name"])
    is_external = root != Path.cwd().resolve()
    fixer_workspace = "inherit" if is_external else "share"
    offload_pillars = sorted(p for p in selected if p in HYBRID_OFFLOAD_PILLARS)

    auto_threshold = int(sr_cfg.get("auto_deep_sharded_surfaces", 3) or 3)
    auto_file_threshold = int(sr_cfg.get("auto_deep_sharded_files", 250) or 250)
    detected_surfaces = max(len(profile.get("subprojects") or {}), len(profile.get("archetypes") or []))
    ci_sig = signals.get("ci-tests-coverage") or {}
    total_code_files = int(ci_sig.get("src_files") or 0) + int(ci_sig.get("test_files") or 0)
    eff_mode = req_mode
    candidate_shards = _build_surface_shards(profile, worker_prefix)
    if req_mode == "autopilot" and (
        detected_surfaces >= auto_threshold
        or (total_code_files >= auto_file_threshold and len(candidate_shards) >= 2)
    ):
        eff_mode = "deep-sharded"
    decision_gate = build_decision_gate(signals, eff_mode)
    live_sync_report: dict[str, Any] | None = None
    if eff_mode == "live-sync-audit" and profile.get("repo_type") == "ha-config":
        live_sync_report = run_ha_live_sync_audit(root, live_adapters.get("ha") or {})
        if live_sync_report.get("warnings"):
            for warn in live_sync_report["warnings"]:
                signals.setdefault("ha-live-ops", {"hits": []})["hits"].append(f"live-config: {warn}")
    if eff_mode == "ui-multiplatform":
        surface_shards = _build_ui_surface_shards(root, profile, worker_prefix)
    elif eff_mode == "deep-sharded":
        surface_shards = candidate_shards
    else:
        surface_shards = []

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
        is_ui_mp = eff_mode == "ui-multiplatform" and pillar == "ui-ux-motion" and bool(surface_shards)
        ui_extra = shot_note if pillar == "ui-ux-motion" else ""
        if is_ui_mp:
            ui_extra += (
                f" Multi-platform shards: {', '.join(s['surface'] for s in surface_shards)} "
                "(include Android TV D-pad & Compose Desktop xvfb checks where applicable)."
            )
        context_bundle = build_pillar_context_bundle(root, profile, pillar, sig)
        prompt = (
            f"[{pillar}] Authorized defensive static review of '{profile['name']}' "
            f"({profile['repo_type']}, langs={profile['languages']}).\n"
            f"Checklist: {spec['checklist']}{ui_extra}\n\n"
            f"GROUNDED REPO EVIDENCE:\n{context_bundle}\n\n"
            "Return prioritized P0-P3 findings strictly grounded in the evidence above with exact "
            "file paths, line numbers, root cause, and concrete minimal fix."
        )
        shard_tasks = [s["surface"] for s in surface_shards] if is_ui_mp else ([h.split(":")[0] for h in sig["hits"][:4]] if len(sig["hits"]) >= 8 else [])
        audits.append({
            "id": f"{worker_prefix}-audit-{pillar}", "pillar": pillar, "title": f"Audit: {spec['title']}",
            "domain": spec["domain"], "repo": str(root), "workspace": "inherit", "execution": exec_target,
            "model_hint": "auto/coding" if pillar != "docs-readme" else "auto/fast",
            "signals_count": len(sig["hits"]), "signals": sig, "prompt": prompt,
            "tasks": shard_tasks, "n": len(surface_shards) if is_ui_mp else 1,
            "surface_shards": surface_shards if is_ui_mp else [],
            "screenshot_timeline": bool(pillar == "ui-ux-motion" and use_shots),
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
        {"id": "t-product", "title": "UI/UX, Docs & Live Ops", "goal": "Polish UI/motion, docs, parity, and live system ops.", "tasks": [f"{worker_prefix}-{p}" for p in selected if p in ("ui-ux-motion", "docs-readme", "feature-parity", "ha-live-ops", "ha-integration-live-ops", "jellyfin-live-ops", "android-live-ops")]},
        {"id": "t-quality", "title": "Security, Logic, Efficiency & CI", "goal": "Harden security, fix bugs, save power & expand CI/coverage.", "tasks": [f"{worker_prefix}-{p}" for p in selected if p in ("security-guard", "bugs-logic-flow", "efficiency-power", "ci-tests-coverage")]},
        {"id": "t-gate", "title": "Verify & Final Gate", "goal": "Verify checks green and pass independent diff review.", "tasks": [k for k in (ver_id, rev_id, mon_id) if k in task_map]},
    ]
    pane_plan = build_swarm_pane_plan(
        goal_title=f"Swarm Review: {profile['name']}",
        goal_line=f"{len(selected)} pillars, {len(surface_shards)} shards, verify, final gate, commit each." if surface_shards else f"{len(selected)} pillars, verify, final gate, commit each.",
        tasks=task_map,
        threads=threads,
    )

    rl_cfg = active_cfg.get("modules", {}).get("review_lens", {})
    rl_chain = [s for s in (rl_cfg.get("fallback_chain") or []) if isinstance(s, dict) and s.get("backend")]

    return {
        "ok": True, "repo": str(root), "repo_profile": profile, "mode": eff_mode, "requested_mode": req_mode, "fswarm_mode": fswarm_mode,
        "surface_shards": surface_shards,
        "decision_gate": decision_gate,
        "live_sync_report": live_sync_report,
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
        "phase5_final_reviewer": {
            "id": rev_id,
            "fork": "coordinator" if allow_fork else None,
            "rule": "Read-only independent gatekeeper. Never edited Phase 3 files. Reviews full git diff against active pillars, Late-2026 standards, efficiency/power, coverage delta, and privacy rules. Must post APPROVE before [done].",
            "three_lens_enabled": bool(rl_cfg.get("enabled", True)),
            "fallback_chain": rl_chain,
            "lenses": {
                "blind_diff": {"agent": "blind-edge-hunter", "tool": "suite_lens_review", "args": {"lens": "blind", "cwd": str(root)}},
                "acceptance": {"agent": "acceptance-auditor", "tool": "suite_lens_review", "args": {"lens": "acceptance", "cwd": str(root)}},
                "docs_adr_bdr": {"agent": "doc-auditor", "rule": "1 file per ADR/BDR + INDEX.md update"},
            },
        },
    }


def format_review_markdown(result: dict[str, Any]) -> str:
    """Render a compact Markdown summary suitable for terminal, PR comments, and Step Summary."""
    prof = result.get("repo_profile") or {}
    signals = result.get("signals") or {}
    skipped = result.get("skipped_pillars") or []
    shards = result.get("surface_shards") or []
    lines = [
        f"## Swarm Review — `{prof.get('name', 'repo')}` (`{prof.get('repo_type', 'generic')}`)", "",
        f"- **Mode:** `{result.get('mode', 'audit-only')}` · **Orchestrator:** `{result.get('fswarm_mode', 'hybrid_native_swarm')}`",
        f"- **Active Pillars ({len(result.get('pillars', []))}):** {', '.join(f'`{p}`' for p in result.get('pillars', []))}",
    ]
    if shards:
        shard_labels = ", ".join(f"`{s.get('surface')}`" for s in shards)
        lines.append(f"- **Surface Shards ({len(shards)}):** {shard_labels}")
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
    if (mode or "").strip().lower() == "log-audit" or (
        isinstance(pillars, str) and "log-audit" in pillars.lower()
    ):
        from log_audit import format_log_audit_markdown, run_log_audit

        audit_rep = run_log_audit(mode="audit-only", dry_run=dry_run, cfg=active_cfg)
        return {
            "ok": audit_rep.get("ok", False),
            "mode": "log-audit",
            "dry_run": dry_run,
            "log_audit": audit_rep,
            "markdown": format_log_audit_markdown(audit_rep),
        }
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
        import time as _time

        from review_state import create_review_run, save_review_run

        run_id = f"sr-{slugify_repo_prefix(plan['repo_profile']['name'])}-{int(_time.time() * 1000) % 10_000_000}"
        run_rec = create_review_run(
            run_id=run_id,
            lens="swarm_review",
            cwd=plan["repo"],
            chain=[{"backend": str(a.get("domain") or "audit"), "pillar": a["pillar"]} for a in fswarm_audits],
        )
        try:
            dispatch = dispatch_fswarm(
                f"Swarm review audit for {plan['repo_profile']['name']}",
                subtasks=subtasks, cfg=active_cfg, force_mode="zero_host_dag", repo=plan["repo"],
                persist=True, timeout_s=110 if timeout_s is None else timeout_s,
                strict_zero_host=True if strict_zero_host else None, category="swarm_review",
            )
        except TypeError:
            dispatch = dispatch_fswarm(
                f"Swarm review audit for {plan['repo_profile']['name']}",
                subtasks=subtasks, cfg=active_cfg, force_mode="zero_host_dag", repo=plan["repo"],
                persist=True, timeout_s=110 if timeout_s is None else timeout_s,
                strict_zero_host=True if strict_zero_host else None,
            )
        qr = verify_review_outputs(Path(plan["repo"]), dispatch.get("results") or [])
        run_rec["status"] = "completed" if dispatch.get("ok") else "partial_failure"
        run_rec["verdict"] = "APPROVE" if (dispatch.get("ok") and qr.get("grounding_ok")) else "REVIEW"
        run_rec["attempts"] = [
            {
                "id": r.get("id"), "backend": r.get("backend_used") or "none",
                "ok": bool(r.get("ok")), "elapsed_ms": int(r.get("elapsed_ms") or 0),
                "output_chars": len(str(r.get("output") or "")),
            }
            for r in (dispatch.get("results") or []) if isinstance(r, dict)
        ]
        run_rec["output_preview"] = (
            f"{sum(1 for r in (dispatch.get('results') or []) if r.get('ok'))}/{len(dispatch.get('results') or [])} ok"
            f" · grounding_ok={qr.get('grounding_ok')} · flagged={len(qr.get('flagged_hallucinations') or [])}"
        )
        save_review_run(run_rec)
        res = {**plan, "dry_run": False, "native_swarm_audits": native_audits, "dispatch": dispatch,
               "review_run_id": run_id, "quality_review": qr}
    res["markdown"] = format_review_markdown(res)
    return res
