"""Modular archetype profiles, pillar specs & specialist signals for /swarm-review."""

from __future__ import annotations

import os
import re
from pathlib import Path
from typing import Any

CORE_PILLARS: tuple[str, ...] = (
    "ui-ux-motion",
    "security-guard",
    "docs-readme",
    "feature-parity",
    "bugs-logic-flow",
    "ci-tests-coverage",
    "efficiency-power",
)

LIVE_PILLARS: tuple[str, ...] = (
    "ha-live-ops",
    "ha-integration-live-ops",
    "jellyfin-live-ops",
    "android-live-ops",
)

ALL_PILLARS: tuple[str, ...] = (*CORE_PILLARS, *LIVE_PILLARS)

PILLAR_ALIASES: dict[str, str] = {
    "ui": "ui-ux-motion", "ux": "ui-ux-motion", "motion": "ui-ux-motion", "animations": "ui-ux-motion", "ui-ux-motion": "ui-ux-motion",
    "sec": "security-guard", "security": "security-guard", "privacy": "security-guard", "security-guard": "security-guard",
    "doc": "docs-readme", "docs": "docs-readme", "readme": "docs-readme", "docs-readme": "docs-readme",
    "feature": "feature-parity", "features": "feature-parity", "parity": "feature-parity", "todo": "feature-parity", "tbd": "feature-parity", "feature-parity": "feature-parity",
    "bug": "bugs-logic-flow", "bugs": "bugs-logic-flow", "logic": "bugs-logic-flow", "flow": "bugs-logic-flow", "bugs-logic-flow": "bugs-logic-flow",
    "ci": "ci-tests-coverage", "test": "ci-tests-coverage", "tests": "ci-tests-coverage", "coverage": "ci-tests-coverage", "ci-tests-coverage": "ci-tests-coverage",
    "eff": "efficiency-power", "efficiency": "efficiency-power", "perf": "efficiency-power", "power": "efficiency-power", "energy": "efficiency-power", "battery": "efficiency-power", "strom": "efficiency-power", "efficiency-power": "efficiency-power",
    "ha": "ha-live-ops", "ha-ops": "ha-live-ops", "ha-config": "ha-live-ops", "homeassistant": "ha-live-ops", "ha-live-ops": "ha-live-ops",
    "ha-int": "ha-integration-live-ops", "ha-integration": "ha-integration-live-ops", "ha-dev": "ha-integration-live-ops", "hacs": "ha-integration-live-ops", "ha-integration-live-ops": "ha-integration-live-ops",
    "jf": "jellyfin-live-ops", "jellyfin": "jellyfin-live-ops", "seerr": "jellyfin-live-ops", "jellyfin-live-ops": "jellyfin-live-ops",
    "android": "android-live-ops", "adb": "android-live-ops", "apk": "android-live-ops", "android-live-ops": "android-live-ops",
}

PILLAR_SPECS: dict[str, dict[str, str]] = {
    "ui-ux-motion": {
        "title": "UI, UX, Accessibility & Motion",
        "domain": "research",
        "ownership": "UI templates, CSS/tokens, frontend/Compose components, SVG/animations, UI tests",
        "checklist": "WCAG 2.2 AA contrast & focus rings, @faserf/tokens@11 oklch() usage, Android TV D-pad focus & FocusRequester checks, Compose Desktop xvfb headless screenshot/smoke checks, smooth transitions/animations, per-surface prefers-reduced-motion / LocalReducedMotion guard, CLS/layout-shift stability, empty/loading/error states, responsive viewports, and headless/Playwright checks where runnable.",
    },
    "security-guard": {
        "title": "Security, Privacy & OWASP 2025/2026",
        "domain": "security",
        "ownership": "Auth/RBAC/OIDC, diagnostics redaction, input validation, secret/privacy guards, workflow permissions",
        "checklist": "Defensive first-party code quality review: verify zero hardcoded secrets/tokens/personal domains/RFC1918/Tailscale IPs/user-home paths, safe subprocess/eval/innerHTML usage, auth/CSRF/WebSocket permission checks, redaction (e.g. ISSUE_KEYS_TO_REDACT), least-privilege CI permissions, and SHA-pinned Actions.",
    },
    "docs-readme": {
        "title": "README, Docs & Metadata Sync",
        "domain": "docs",
        "ownership": "README.md, docs/, AGENTS.md, changelog/metadata references",
        "checklist": "Broken relative markdown links, stale versions/counts/CLI flags/env vars, AGENTS.md alignment, HA Marketplace exclude markers (ONLY on ha-integration repos), clear quickstart & troubleshooting. Report only verifiable issues in provided evidence.",
    },
    "feature-parity": {
        "title": "Feature Parity, TODO/TBD & Promises",
        "domain": "research",
        "ownership": "Incomplete features, dead config keys, stubs matching README/docs/UI claims",
        "checklist": "Resolve or accurately document TODO/FIXME/TBD/XXX/NotImplementedError/stub paths; verify every feature promised in README/docs/UI/schema is implemented end-to-end (UI <-> backend/CLI/MCP <-> tests).",
    },
    "bugs-logic-flow": {
        "title": "Bugs, Logic, Flow & Code Hygiene",
        "domain": "coding",
        "ownership": "Runtime logic modules, coordinators, clients, error handling, dependency manifests",
        "checklist": "State-machine/race/timeout/retry bugs, exception hygiene (no `raise e`, no silent `except: pass`), HA 2026.12+ UpdateFailedUnreachable vs UpdateFailed semantics, UTF-8 explicit I/O, files <= 500 lines, no test deps in runtime [project].dependencies.",
    },
    "ci-tests-coverage": {
        "title": "CI Workflows, Tests & Coverage",
        "domain": "docs",
        "ownership": ".github/workflows/*.yml, test suites, coverage configs, verification scripts",
        "checklist": "Late-2026 CI invariants (checkout@v7, setup-python@v7, setup-node@v7, github-script@v9, SHA-pinning, finite timeout-minutes on non-caller jobs, cancel-in-progress rules), measure coverage (pytest --cov / vitest --coverage / dotnet test), add missing unit/regression tests for untested critical paths.",
    },
    "efficiency-power": {
        "title": "Efficiency, Optimization & Power Saving",
        "domain": "research",
        "ownership": "Polling/caching/batching, HTTP resilience, bundle sizes, idle CPU/RAM/battery/energy usage",
        "checklist": "Eliminate tight polling loops, short sleeps, uncached repeated HTTP calls, and redundant refreshes; apply ETag/caching/debounce/batching; trim bundle size & re-renders; optimize Android battery/wake-locks/Doze, HA recorder/standby/energy automations, and token/compute efficiency.",
    },
    "ha-live-ops": {
        "title": "HA Live System, Automations, Add-ons & Repairs",
        "domain": "ha",
        "ownership": "configuration.yaml, automations.yaml, scripts.yaml, dashboards/, blueprints/, packages/",
        "checklist": "BACKUP-FIRST via configured backup_tool before any live change. Inspect live HA via SSH/MCPHub: system health (CPU/RAM/disk), Core & Supervisor logs/errors, Repairs, Add-ons (updates/idle waste), Automations/Blueprints (loops, /1m polling, redundancy), Notifications, Lovelace Dashboards, and Energy/Standby savings. Apply safe YAML fixes in Git + validate with ha core check; ask before destructive live actions (removing add-ons, core restart, breaking entity renames).",
    },
    "ha-integration-live-ops": {
        "title": "HA Integration Quality, Translations & Dev Smoke",
        "domain": "ha",
        "ownership": "manifest.json, hacs.json, strings.json, translations/*.json, diagnostics.py, config_flow.py, custom_components/*",
        "checklist": "Correlate read-only HA Prod logs/repairs with code; verify HACS/manifest quality_scale, EN+DE translation parity & clear data_description tooltips, HA 2026.12+ UpdateFailedUnreachable/runtime_data/async_step_reconfigure/diagnostics redaction, zero event-loop blocking I/O, and active HA Dev deploy/check_config/restart/log smoke verification.",
    },
    "jellyfin-live-ops": {
        "title": "Jellyfin & Seerr Live Ops, ABI & Plugin Deploy",
        "domain": "heavy",
        "ownership": "*.csproj, *.cs, build.yaml, meta.json, plugin config UI, Jellyfin/Seerr integration",
        "checklist": "Inspect live Jellyfin (version/ABI, installed plugins, libraries, active sessions, logs via configured MCPHub tools/SSH) and Seerr request/sync health. Audit C#/.NET 9/10 ABI compatibility, async I/O (no .Result/.Wait() deadlocks), caching/HTTP resilience, unit tests, dotnet build/test. When allow_deploy_restart=true, deploy built plugin DLL, restart Jellyfin via configured restart_tool, and verify post-restart logs show clean load with zero errors.",
    },
    "android-live-ops": {
        "title": "Android Live ADB, APK Install & Logcat Smoke",
        "domain": "heavy",
        "ownership": "app/, AndroidManifest.xml, debug APK build & ADB smoke testbed verification",
        "checklist": "Build debug APK, install onto configured Android testbed (adb_host / adb_tool), clear logcat, launch package_id, exercise core screens/navigation/new UI controls, verify zero Fatal Exception/ANR/crash entries in logcat -d *:E, and capture UI dump/screenshot.",
    },
}

_ARCHETYPE_PILLARS: dict[str, tuple[str, ...]] = {
    "ha-config": ("ha-live-ops", "security-guard", "bugs-logic-flow", "efficiency-power", "feature-parity", "docs-readme", "ci-tests-coverage"),
    "ha-integration": ("ha-integration-live-ops", "ui-ux-motion", "security-guard", "bugs-logic-flow", "efficiency-power", "feature-parity", "docs-readme", "ci-tests-coverage"),
    "jellyfin-plugin": ("jellyfin-live-ops", "security-guard", "bugs-logic-flow", "efficiency-power", "feature-parity", "docs-readme", "ci-tests-coverage"),
    "android-app": CORE_PILLARS,
}

IGNORE_DIRS: frozenset[str] = frozenset({
    ".git", ".gradle", ".kotlin", ".idea", "node_modules", ".venv", "venv",
    "__pycache__", ".pytest_cache", ".ruff_cache", ".mypy_cache",
    "dist", "build", ".astro", "coverage", "htmlcov", ".next", "bin", "obj",
})

_TIGHT_POLL_RE = re.compile(r"\b(?:time\.sleep|asyncio\.sleep)\(\s*0?(?:\.\d+|1(?:\.0)?)\s*\)|\bminutes:\s*['\"]?/1['\"]?\b|\bseconds:\s*['\"]?/\d{1,2}['\"]?\b|\bscan_interval['\"]?\s*[:=]\s*(?:[1-9]|1\d|2\d)\b")
_SYNC_BLOCK_CS_RE = re.compile(r"\.(?:Result\b|Wait\s*\(|GetAwaiter\s*\(\s*\)\s*\.GetResult\s*\()")
_ASPNET_RESULT_RE = re.compile(
    r"(?:\b(?:context|executed|filterContext|actionContext|resultContext|executingContext)\s*\.\s*Result\b"
    r"|\.\s*Result\s*=(?!=)"
    r"|\.\s*Result\s+(?:is|as)\b"
    r"|\bIsCompletedSuccessfully\b"
    r"|TaskStatus\.RanToCompletion)"
)
_WAKELOCK_RE = re.compile(r"(?:newWakeLock|WakeLock|\.acquire\(|AlarmManager\.setRepeating|GlobalScope\.launch)")
_FREQUENT_TP_RE = re.compile(r"platform:\s*time_pattern|trigger:\s*time_pattern")
_JF_PKG_RE = re.compile(r"(?:Jellyfin\.Controller|MediaBrowser\.Controller|Jellyfin\.Model)", re.I)


def default_live_adapters(cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Return normalized live adapter configuration (zero hardcoded private values)."""
    raw = ((cfg or {}).get("modules") or {}).get("swarm_review", {}).get("live_adapters") or {}
    ha_raw = raw.get("ha") if isinstance(raw.get("ha"), dict) else {}
    ha_dev_raw = raw.get("ha_dev") if isinstance(raw.get("ha_dev"), dict) else {}
    jf_raw = raw.get("jellyfin") if isinstance(raw.get("jellyfin"), dict) else {}
    se_raw = raw.get("seerr") if isinstance(raw.get("seerr"), dict) else {}
    an_raw = raw.get("android") if isinstance(raw.get("android"), dict) else {}
    return {
        "ha": {
            "ssh_host": str(ha_raw.get("ssh_host") or "").strip(),
            "backup_tool": str(ha_raw.get("backup_tool") or "").strip(),
            "check_config_tool": str(ha_raw.get("check_config_tool") or "").strip(),
            "restart_tool": str(ha_raw.get("restart_tool") or "").strip(),
            "allow_live_restart": bool(ha_raw.get("allow_live_restart", False)),
        },
        "ha_dev": {
            "ssh_host": str(ha_dev_raw.get("ssh_host") or "").strip(),
            "config_dir": str(ha_dev_raw.get("config_dir") or "").strip(),
            "container_name": str(ha_dev_raw.get("container_name") or "").strip(),
            "url": str(ha_dev_raw.get("url") or "").strip(),
            "check_config_tool": str(ha_dev_raw.get("check_config_tool") or "").strip(),
            "logs_tool": str(ha_dev_raw.get("logs_tool") or "").strip(),
            "prod_ssh_host": str(ha_dev_raw.get("prod_ssh_host") or "").strip(),
            "allow_deploy_reload": bool(ha_dev_raw.get("allow_deploy_reload", False)),
        },
        "jellyfin": {
            "ssh_host": str(jf_raw.get("ssh_host") or "").strip(),
            "plugin_dir": str(jf_raw.get("plugin_dir") or "").strip(),
            "info_tool": str(jf_raw.get("info_tool") or "").strip(),
            "libraries_tool": str(jf_raw.get("libraries_tool") or "").strip(),
            "sessions_tool": str(jf_raw.get("sessions_tool") or "").strip(),
            "restart_tool": str(jf_raw.get("restart_tool") or "").strip(),
            "allow_deploy_restart": bool(jf_raw.get("allow_deploy_restart", False)),
        },
        "seerr": {"status_tool": str(se_raw.get("status_tool") or "").strip()},
        "android": {
            "adb_host": str(an_raw.get("adb_host") or "").strip(),
            "adb_tool": str(an_raw.get("adb_tool") or "").strip(),
            "package_id": str(an_raw.get("package_id") or "").strip(),
            "apk_build_cmd": str(an_raw.get("apk_build_cmd") or "").strip(),
            "allow_install_smoke": bool(an_raw.get("allow_install_smoke", False)),
        },
    }


def _has_pruned_file(root: Path, predicate: Any) -> bool:
    for cur, dirs, files in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in IGNORE_DIRS)
        cur_path = Path(cur)
        for fname in sorted(files):
            if predicate(cur_path, fname):
                return True
    return False


def detect_extended_archetype(root: Path) -> str | None:
    """Detect specialized archetypes: ha-config, jellyfin-plugin, android-app."""
    if (root / "configuration.yaml").is_file() and (
        (root / "automations.yaml").is_file() or (root / "scripts.yaml").is_file() or (root / "dashboards").is_dir() or (root / "packages").is_dir()
    ):
        return "ha-config"
    csprojs = list(root.glob("*.csproj")) + list(root.glob("*/*.csproj"))
    if any(_JF_PKG_RE.search(p.read_text(encoding="utf-8", errors="replace")) for p in csprojs[:12]):
        return "jellyfin-plugin"
    if (root / "build.yaml").is_file() and (csprojs or list(root.glob("*.sln"))):
        return "jellyfin-plugin"
    if (root / "settings.gradle.kts").is_file() or (root / "settings.gradle").is_file():
        if (root / "app" / "src" / "main").is_dir() or _has_pruned_file(root, lambda _d, f: f == "AndroidManifest.xml"):
            return "android-app"
    return None


def select_pillars_for_profile(
    profile: dict[str, Any],
    raw_pillars: str | list[str] | None,
    *,
    cfg: dict[str, Any] | None = None,
) -> tuple[list[str], list[str]]:
    """Return (selected_pillars, skipped_pillars) honoring archetype auto-selection."""
    sr_cfg = ((cfg or {}).get("modules") or {}).get("swarm_review") or {}
    auto_select = bool(sr_cfg.get("auto_select_by_archetype", True))
    is_all = not raw_pillars or (isinstance(raw_pillars, str) and raw_pillars.strip().lower() in ("all", "*"))

    if not is_all:
        tokens = raw_pillars if isinstance(raw_pillars, list) else re.split(r"[,\s]+", str(raw_pillars))
        chosen = [PILLAR_ALIASES[t.strip().lower()] for t in tokens if t.strip().lower() in PILLAR_ALIASES]
        unique = list(dict.fromkeys(chosen)) or list(CORE_PILLARS)
        skipped = [p for p in ALL_PILLARS if p not in unique]
        return unique, skipped

    repo_type = str(profile.get("repo_type") or "generic")
    archetypes = [str(a) for a in (profile.get("archetypes") or ([repo_type] if repo_type else []))]
    has_ui = bool(profile.get("has_ui", False))
    android_adapter = ((sr_cfg.get("live_adapters") or {}).get("android") or {})
    android_live_on = bool(str(android_adapter.get("adb_host") or android_adapter.get("adb_tool") or "").strip())
    if auto_select and repo_type in _ARCHETYPE_PILLARS:
        base = list(_ARCHETYPE_PILLARS[repo_type])
        if repo_type == "ha-integration" and not has_ui and "ui-ux-motion" in base:
            base = [p for p in base if p != "ui-ux-motion"]
        if repo_type in ("jellyfin-plugin", "ha-config") and has_ui and "ui-ux-motion" not in base:
            base.insert(1, "ui-ux-motion")
        if "android-app" in archetypes and android_live_on and "android-live-ops" not in base:
            base.append("android-live-ops")
        skipped = [p for p in ALL_PILLARS if p not in base]
        return base, skipped

    configured = sr_cfg.get("default_pillars")
    if isinstance(configured, list) and configured:
        base = list(dict.fromkeys(PILLAR_ALIASES[str(x).strip().lower()] for x in configured if str(x).strip().lower() in PILLAR_ALIASES))
    else:
        base = list(CORE_PILLARS)
    if auto_select and not has_ui and "ui-ux-motion" in base:
        base = [p for p in base if p != "ui-ux-motion"]
    if auto_select and "ha-config" in archetypes and "ha-live-ops" not in base:
        base.append("ha-live-ops")
    if auto_select and "jellyfin-plugin" in archetypes and "jellyfin-live-ops" not in base:
        base.append("jellyfin-live-ops")
    if auto_select and "android-app" in archetypes and android_live_on and "android-live-ops" not in base:
        base.append("android-live-ops")
    skipped = [p for p in ALL_PILLARS if p not in base]
    return base, skipped


def scan_specialist_line(
    rel: str,
    ext: str,
    idx: int,
    line: str,
    *,
    is_test: bool,
    eff_hits: list[str],
    ha_hits: list[str],
    jf_hits: list[str],
    add_hit: Any,
) -> None:
    """Inspect one source/config line for efficiency-power, ha-live-ops & jellyfin-live-ops signals."""
    if is_test:
        return
    if _TIGHT_POLL_RE.search(line) and "swarm_review" not in rel:
        add_hit(eff_hits, rel, idx, f"tight poll/sleep/interval: {line.strip()[:70]}")
    if ext in (".kt", ".java") and _WAKELOCK_RE.search(line):
        add_hit(eff_hits, rel, idx, f"battery/wake-lock risk: {line.strip()[:70]}")
    if ext in (".yaml", ".yml") and _FREQUENT_TP_RE.search(line):
        add_hit(ha_hits, rel, idx, f"time_pattern trigger (check efficiency): {line.strip()[:70]}")
    if ext == ".cs" and _SYNC_BLOCK_CS_RE.search(line) and not _ASPNET_RESULT_RE.search(line):
        add_hit(jf_hits, rel, idx, f"blocking async call (.Result/.Wait): {line.strip()[:70]}")


def is_caller_only_workflow(text: str) -> bool:
    """Return True if every job in a workflow calls a reusable workflow (cannot set timeout-minutes)."""
    uses_reusable = bool(re.search(r"^\s+uses:\s*(?:\./\.github/workflows/|[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/\.github/workflows/)", text, re.M))
    has_runs_on = bool(re.search(r"^\s+runs-on:", text, re.M))
    return uses_reusable and not has_runs_on


HYBRID_OFFLOAD_PILLARS: frozenset[str] = frozenset({
    "docs-readme",
    "ci-tests-coverage",
    "security-guard",
    "feature-parity",
})

_VENDOR_NAME_RE = re.compile(r"(?:\.min\.(?:js|css)|\.bundle\.js|^ui-core(?:-lit)?\.(?:js|css))$", re.I)
_TEST_NAME_RE = re.compile(r"(?:\.test\.|\.spec\.|^test_.*|_test\.go$|Test\.(?:kt|java)$|Tests\.cs$)")


def is_test_file(rel: str, name: str) -> bool:
    """Detect test files across Python, JS/TS, Go, Gradle/Android, and C#/.NET."""
    padded = f"/{rel}"
    if any(tok in padded for tok in ("/tests/", "/src/test/", "/src/androidTest/", "/__tests__/", "Tests/")):
        return True
    if rel.startswith("tests/"):
        return True
    return bool(_TEST_NAME_RE.search(name))


def is_vendored_or_generated(rel: str, name: str) -> bool:
    """Skip vendored bundles, license HTML, and generated static assets during signal scans."""
    padded = f"/{rel}"
    if any(tok in padded for tok in ("/assets/licenses/", "/static/", "/vendor/")):
        return True
    return bool(_VENDOR_NAME_RE.search(name))


def slugify_repo_prefix(name: str, max_len: int = 10) -> str:
    """Return a short lowercase swarm roster prefix for a repository name."""
    parts = [p for p in re.split(r"[^a-zA-Z0-9]+", name.lower()) if p]
    if not parts:
        return "repo"
    if len(parts) >= 2:
        abbr = "".join(p[0] for p in parts[:4])
        if len(abbr) >= 2:
            return abbr[:max_len]
    return re.sub(r"[^a-z0-9]", "", parts[0])[:max_len] or "repo"


def build_live_prechecks(profile: dict[str, Any], live_adapters: dict[str, Any]) -> list[dict[str, str]]:
    """Build mandatory live pre-checks for ha-config, jellyfin-plugin & android-app archetypes."""
    rtype = str(profile.get("repo_type") or "")
    archetypes = {str(a) for a in (profile.get("archetypes") or [rtype])}
    out: list[dict[str, str]] = []
    if "ha-config" in archetypes:
        ha = live_adapters.get("ha") or {}
        host = str(ha.get("ssh_host") or "ha")
        btool = str(ha.get("backup_tool") or "home-assistant-ha_manage_backup")
        out.append({"id": "ha-backup-first", "required": "true", "command": f"mcphub:{btool} (fallback: ssh {host} \"ha backups new --name pre-swarm-review\")"})
        out.append({"id": "ha-core-check", "required": "true", "command": f"ssh {host} \"ha core check\""})
    if "ha-integration" in archetypes:
        hd = live_adapters.get("ha_dev") or {}
        check_tool = str(hd.get("check_config_tool") or "").strip()
        ssh_host = str(hd.get("ssh_host") or "").strip()
        container = str(hd.get("container_name") or "").strip()
        if check_tool:
            out.append({"id": "ha-dev-check-config", "required": "true", "command": f"mcphub:{check_tool}"})
        elif ssh_host and container:
            out.append({"id": "ha-dev-check-config", "required": "true", "command": f"ssh {ssh_host} \"docker exec {container} python -m homeassistant --script check_config -c /config\""})
        prod_host = str(hd.get("prod_ssh_host") or "").strip()
        if prod_host:
            out.append({"id": "ha-prod-logs-readonly", "required": "false", "command": f"ssh {prod_host} \"ha core logs -n 500\""})
    if "jellyfin-plugin" in archetypes:
        jf = live_adapters.get("jellyfin") or {}
        host = str(jf.get("ssh_host") or "oracle")
        out.append({"id": "jf-system-info", "required": "true", "command": f"mcphub:{jf.get('info_tool') or 'jellyfin-jellyfin_get_system_info'}"})
        if not str(jf.get("plugin_dir") or "").strip():
            out.append({"id": "jf-discover-plugin-dir", "required": "true", "command": f"ssh {host} \"docker inspect jellyfin --format '{{{{range .Mounts}}}}{{{{.Source}}}} -> {{{{.Destination}}}}{{{{println}}}}{{{{end}}}}'\""})
    if "android-app" in archetypes:
        an = live_adapters.get("android") or {}
        adb_host = str(an.get("adb_host") or "").strip()
        adb_tool = str(an.get("adb_tool") or "").strip()
        if adb_host or adb_tool:
            target = adb_tool or f"adb connect {adb_host} && adb -s {adb_host} get-state"
            out.append({"id": "android-adb-check", "required": "true", "command": target})
    return out
