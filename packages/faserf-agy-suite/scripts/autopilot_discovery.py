"""Zero-token multi-source candidate discovery across the 6 /autopilot priority domains."""

from __future__ import annotations

import logging
import os
import re
from pathlib import Path
from typing import Any

from autopilot_config import AUTOPILOT_DOMAINS
from autopilot_git_ci import inspect_ci_and_pr_feedback
from autopilot_memory import is_semantically_duplicate
from scrum_bridge import scrum_list
from swarm_review_scan import scan_repo_signals

logger = logging.getLogger("faserf_agy_suite.autopilot_discovery")

_DOMAIN_PRIORITY: dict[str, int] = {d: i for i, d in enumerate(AUTOPILOT_DOMAINS)}
_PRIO_RANK: dict[str, int] = {"P0": 0, "P1": 1, "P2": 2, "P3": 3}

# Lightweight security-guidance checks (inspired by anthropics/claude-plugins-official, MIT)
_SEC_GUIDANCE_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("unsafe_eval", re.compile(r"\beval\s*\(")),
    ("unsafe_exec", re.compile(r"\bexec\s*\(")),
    ("shell_true", re.compile(r"\bshell\s*=\s*True\b")),
    ("pickle_loads", re.compile(r"\bpickle\.loads?\s*\(")),
    ("yaml_load_unsafe", re.compile(r"\byaml\.load\s*\([^)]*\)(?!.*SafeLoader)")),
    ("inner_html", re.compile(r"\b(?:innerHTML|dangerouslySetInnerHTML)\b")),
)
_SCAN_EXTS = frozenset({".py", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".kt"})
_SKIP_PATH_SEGMENTS: tuple[str, ...] = (
    "node_modules/", ".git/", "dist/", "build/", "__pycache__/", ".venv/",
    "skills.disabled/", ".disabled/", ".cache/", ".faserf-swarm/", ".quotanap/",
    "vendor/", "coverage/",
)
_SELF_SCANNER_SKIP = frozenset({
    "autopilot_discovery.py",
    "autopilot_sanity.py",
    "swarm_review_profiles.py",
    "check_kotlin_safety.py",
})


def _matches_focus_area(files: list[str], text: str, focus_areas: list[str]) -> bool:
    if not focus_areas:
        return True
    blob = " ".join([*(f.lower() for f in files), text.lower()])
    return any(area in blob for area in focus_areas)


_SKIP_DIR_NAMES = frozenset(seg.rstrip("/") for seg in _SKIP_PATH_SEGMENTS) | frozenset({"tests", "__tests__"})


def scan_security_guidance(repo_root: Path, focus_areas: list[str] | None = None, *, limit: int = 8) -> list[dict[str, Any]]:
    """Lightweight static check for common dangerous APIs (prunes skipped dirs up front)."""
    hits: list[str] = []
    areas = [a.lower() for a in (focus_areas or []) if a]
    checked = 0
    for dirpath, dirnames, filenames in os.walk(repo_root):
        dirnames[:] = sorted(d for d in dirnames if d not in _SKIP_DIR_NAMES)
        dp = Path(dirpath)
        for fname in sorted(filenames):
            fpath = dp / fname
            if fpath.suffix.lower() not in _SCAN_EXTS or fname in _SELF_SCANNER_SKIP:
                continue
            if "test" in fname.lower():
                continue
            rel = fpath.relative_to(repo_root).as_posix()
            if rel.startswith("tests/") or "/tests/" in rel or "/__tests__/" in rel:
                continue
            if areas and not any(a in rel.lower() for a in areas):
                continue
            checked += 1
            if checked > 400:
                break
            try:
                text = fpath.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            in_py_doc = False
            for idx, line in enumerate(text.splitlines(), start=1):
                stripped = line.lstrip()
                if stripped.startswith(("#", "//", "*")):
                    continue
                if fpath.suffix.lower() == ".py":
                    tc = stripped.count('"""') + stripped.count("'''")
                    if tc % 2 == 1:
                        in_py_doc = not in_py_doc
                        continue
                    if in_py_doc or (tc >= 2 and stripped.startswith(('"""', "'''"))):
                        continue
                for tag, rx in _SEC_GUIDANCE_PATTERNS:
                    if rx.search(line):
                        hits.append(f"{rel}:{idx} [{tag}]")
                        if len(hits) >= limit:
                            return [{
                                "id": "scan:security_guidance",
                                "source": "static_scan",
                                "domain": "security",
                                "priority": "P1",
                                "title": f"Review unsafe API usage (security-guidance: {len(hits)} finding(s))",
                                "description": "; ".join(hits[:5]),
                                "files": list(dict.fromkeys(h.split(":", 1)[0] for h in hits))[:6],
                                "estimated_files": max(1, min(len(hits), 4)),
                                "in_flight": False,
                            }]
        if checked > 400:
            break
    if not hits:
        return []
    return [{
        "id": "scan:security_guidance",
        "source": "static_scan",
        "domain": "security",
        "priority": "P1",
        "title": f"Review unsafe API usage (security-guidance: {len(hits)} finding(s))",
        "description": "; ".join(hits[:5]),
        "files": list(dict.fromkeys(h.split(":", 1)[0] for h in hits))[:6],
        "estimated_files": max(1, min(len(hits), 4)),
        "in_flight": False,
    }]

_PILLAR_DOMAIN_MAP: tuple[tuple[str, str, str, str], ...] = (
    ("security-guard", "security", "P0", "Remediate security / privacy / SHA-pin findings"),
    ("bugs-logic-flow", "bugs", "P1", "Fix bugs, exception hygiene, and logic findings"),
    ("ui-ux-motion", "ui-ux", "P2", "Improve UI/UX, contrast, accessibility, and reduced-motion"),
    ("feature-parity", "incomplete-todos", "P2", "Resolve incomplete features, TODOs, stubs, or parity gaps"),
    ("docs-readme", "incomplete-todos", "P2", "Sync docs, README links, and AGENTS metadata"),
    ("efficiency-power", "optimizations", "P2", "Apply efficiency, performance, and resource optimizations"),
    ("ci-tests-coverage", "optimizations", "P2", "Harden CI invariants and expand test coverage"),
)


def _scrum_domain(task: dict[str, Any]) -> str:
    labels = {str(lbl).lower() for lbl in (task.get("labels") or [])}
    kind = str(task.get("kind") or "").lower()
    if "security" in labels or kind == "security":
        return "security"
    if "bug" in labels or kind == "bug":
        return "bugs"
    if "area:frontend" in labels or "ui" in str(task.get("title") or "").lower():
        return "ui-ux"
    if kind in ("feature", "proposal") or "enhancement" in labels:
        return "new-features"
    return "incomplete-todos"


def _collect_scrum_candidates(repo_root: Path) -> list[dict[str, Any]]:
    repo_name = repo_root.resolve().name.lower()
    out: list[dict[str, Any]] = []
    try:
        res = scrum_list(timeout=4.0)
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("Scrum board candidate discovery skipped: %s", exc)
        return out
    if not res.get("ok") or not isinstance(res.get("tasks"), list):
        return out
    for t in res["tasks"]:
        if not isinstance(t, dict):
            continue
        status = str(t.get("status") or "").lower()
        if status not in ("running", "queued", "planned", "in_review", "paused_quota"):
            continue
        if str(t.get("kind") or "").lower() == "proposal" and status == "planned":
            continue
        haystack = f"{t.get('repo_path') or ''} {t.get('repo_full_name') or ''}".lower()
        tokens = set(re.split(r"[/\\:\s_-]+", haystack))
        if repo_name not in tokens and f"/{repo_name}" not in haystack and not (repo_name == "smarthome-launcher" and "cevlon" in haystack):
            continue
        out.append({
            "id": str(t.get("task_id") or t.get("issue_key") or ""),
            "issue_key": str(t.get("issue_key") or ""),
            "source": "scrum_board",
            "domain": _scrum_domain(t),
            "priority": str(t.get("priority") or "P2").upper(),
            "title": str(t.get("title") or "").strip(),
            "description": str(t.get("prompt") or "")[:600],
            "files": [],
            "estimated_files": 2 if status == "running" else 3,
            "in_flight": status in ("running", "in_review", "paused_quota"),
        })
    return out


def _collect_static_candidates(repo_root: Path) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    try:
        pillars = scan_repo_signals(repo_root)
    except Exception as exc:  # noqa: BLE001
        logger.debug("Static scan candidate discovery skipped: %s", exc)
        return out
    for pillar, domain, prio, label in _PILLAR_DOMAIN_MAP:
        pdata = pillars.get(pillar) if isinstance(pillars, dict) else None
        hits = pdata.get("hits") if isinstance(pdata, dict) else None
        if not isinstance(hits, list) or not hits:
            continue
        files = [str(h).split(":", 1)[0].strip() for h in hits[:8] if str(h).strip()]
        uniq_files = [f for f in dict.fromkeys(files) if f and f != "."][:6]
        sample = "; ".join(str(h)[:100] for h in hits[:3])
        out.append({
            "id": f"scan:{pillar}",
            "source": "static_scan",
            "domain": domain,
            "priority": prio,
            "title": f"{label} ({len(hits)} finding(s))",
            "description": f"Pillar `{pillar}` in {repo_root.name}: {sample}",
            "files": uniq_files,
            "estimated_files": max(1, min(len(uniq_files) or 2, 6)),
            "in_flight": False,
        })
    return out


def _collect_feature_proposal_slot(repo_root: Path, session: dict[str, Any]) -> list[dict[str, Any]]:
    slots: list[dict[str, Any]] = []
    focus_areas = [str(a).strip().lower() for a in (session.get("focus_areas") or []) if str(a).strip()]
    custom = str(session.get("custom_instructions") or "").strip()
    if focus_areas:
        area_label = ", ".join(focus_areas[:3])
        if "optimizations" in (session.get("domains") or []):
            slots.append({
                "id": f"focus:modernize:{focus_areas[0]}",
                "source": "roadmap_analysis",
                "domain": "optimizations",
                "priority": "P2",
                "title": f"Modernize & harden focused area ({area_label})",
                "description": (
                    f"Audit `{area_label}` for silent-failure patterns, comment drift, outdated APIs, "
                    f"missing tests, and performance wins. {custom}".strip()
                ),
                "files": [],
                "estimated_files": 4,
                "in_flight": False,
            })
        if "new-features" in (session.get("domains") or []):
            slots.append({
                "id": f"focus:feature:{focus_areas[0]}",
                "source": "roadmap_analysis",
                "domain": "new-features",
                "priority": "P2",
                "title": f"Expand focused area ({area_label}) with high-ROI feature",
                "description": (
                    f"Implement a cohesive small/medium feature improvement in `{area_label}` via PR (left open for review), "
                    f"or submit a complex_epic Scrum proposal if > 8 files. {custom}".strip()
                ),
                "files": [],
                "estimated_files": 4,
                "in_flight": False,
            })
        return slots
    if "new-features" not in (session.get("domains") or []):
        return []
    title = f"Plan high-value feature proposal: {custom[:90]}" if custom else f"Propose highest-ROI architectural enhancement for {repo_root.name}"
    return [{
        "id": "feature:proposal_slot",
        "source": "roadmap_analysis",
        "domain": "new-features",
        "priority": "P3",
        "title": title,
        "description": custom or "Identify one cohesive, non-speculative feature epic and submit design_spec_md to Cevlon Scrum Board.",
        "files": [],
        "estimated_files": 8,
        "complexity_hint": "complex_epic",
        "in_flight": False,
    }]


def _is_dependency_bot_pr(cand: dict[str, Any]) -> bool:
    if cand.get("source") != "pr_review":
        return False
    branch = str(cand.get("branch") or "").strip().lower()
    if branch.startswith(("renovate/", "dependabot/")):
        return True
    title = str(cand.get("title") or "").strip().lower()
    clean = re.sub(r"^remediate\s+pr\s+#\d+:\s*", "", title)
    return clean.startswith(("fix(deps):", "chore(deps):", "build(deps):"))


def _remote_sort_rank(item: dict[str, Any], focus_areas: list[str]) -> tuple[int, int]:
    src = item.get("source")
    prio = _PRIO_RANK.get(str(item.get("priority") or "P2").upper(), 2)
    if not focus_areas:
        if src in ("ci_failure", "pr_review"):
            return 0, prio
        return (1 if item.get("in_flight") else (2 if str(item.get("id") or "").startswith("focus:") else 3)), prio
    branch = str(item.get("branch") or "").strip().lower()
    cand_text = f"{item.get('title') or ''} {item.get('description') or ''}"
    matches_focus = _matches_focus_area(list(item.get("files") or []), cand_text, focus_areas)
    if src == "ci_failure":
        return (0, prio) if branch in ("main", "master", "") or matches_focus else (4, prio)
    if src == "pr_review":
        if matches_focus:
            return 0, prio
        if _is_dependency_bot_pr(item):
            return 5, max(prio, 3)
        return 4, prio
    return (1 if item.get("in_flight") else (2 if str(item.get("id") or "").startswith("focus:") else 3)), prio


_DOMAIN_DEEP_SWEEPS: dict[str, tuple[str, str]] = {
    "bugs": ("Deep bug, crash & lifecycle audit", "Audit `{mod}` for runtime crashes, lifecycle leaks, race conditions, and unhandled errors; fix & verify."),
    "ui-ux": ("Deep UI/UX, a11y & i18n sweep", "Audit `{mod}` for focus/keyboard a11y, responsive/TV ergonomics, theme tokens, and hardcoded UI strings; fix & verify."),
    "incomplete-todos": ("Complete unfinished flows, TODOs & parity sweep", "Find and finish stubbed actions, TODO/FIXME markers, dead buttons, and partial routes in `{mod}`; verify."),
    "security": ("Deep security, auth & input-hardening sweep", "Audit `{mod}` for injection, auth/permission gaps, unsafe parsing, and secret leaks; harden & verify."),
    "optimizations": ("Test coverage, perf & dead-code cleanup sweep", "Add missing high-value tests, remove dead code/duplication, and tighten hot paths in `{mod}`; verify."),
}


def _discover_repo_modules(repo_root: Path, focus_areas: list[str], *, limit: int = 12) -> list[str]:
    found: list[str] = []
    for name in ("app", "core", "desktop", "web", "server", "src", "scripts"):
        if (repo_root / name).is_dir():
            found.append(name)
    for parent in ("feature", "packages", "plugins"):
        pdir = repo_root / parent
        if not pdir.is_dir():
            continue
        try:
            for child in sorted(pdir.iterdir()):
                if child.is_dir() and not child.name.startswith("."):
                    found.append(f"{parent}/{child.name}")
        except OSError:
            continue
    if focus_areas:
        filtered = [m for m in found if any(a in m.lower() for a in focus_areas)]
        if filtered:
            found = filtered
    return found[:limit] or ["."]


def _collect_deepening_rotation_slots(repo_root: Path, session: dict[str, Any]) -> list[dict[str, Any]]:
    """Generate domain-strict rotating deep-audit waves to sustain work until wrap_up window."""
    allowed = [str(d) for d in (session.get("domains") or []) if str(d) in _DOMAIN_DEEP_SWEEPS]
    if not allowed:
        return []
    focus_areas = [str(a).strip().lower() for a in (session.get("focus_areas") or []) if str(a).strip()]
    modules = _discover_repo_modules(repo_root, focus_areas, limit=4)
    out: list[dict[str, Any]] = []
    if "bugs" in allowed:
        out.append({
            "id": "rotate:bugs:ci_verify", "source": "deepening_rotation", "domain": "bugs", "priority": "P3",
            "title": "Post-push CI & regression verification sweep",
            "description": f"Verify latest GitHub Actions / test runs on {repo_root.name}, inspect any warnings or regressions, and fix root causes.",
            "files": [], "estimated_files": 2, "in_flight": False,
        })
    for mod in modules:
        for dom in allowed:
            label, desc_tpl = _DOMAIN_DEEP_SWEEPS[dom]
            out.append({
                "id": f"rotate:{dom}:{mod}", "source": "deepening_rotation", "domain": dom, "priority": "P3",
                "title": f"{label}: {mod}", "description": desc_tpl.format(mod=mod),
                "files": [mod] if mod != "." else [], "estimated_files": 3, "in_flight": False,
            })
    return out


def discover_candidates(
    repo_root: Path,
    session: dict[str, Any],
    quota_env: dict[str, Any],
    *,
    seen_titles: list[str] | None = None,
    include_ci: bool = True,
    include_scrum: bool = True,
) -> list[dict[str, Any]]:
    """Discover, deduplicate, filter by domain/quota band, and rank wave candidates."""
    allowed_domains = set(session.get("domains") or AUTOPILOT_DOMAINS)
    focus_areas = [str(a).strip().lower() for a in (session.get("focus_areas") or []) if str(a).strip()]
    seen = list(seen_titles or [])
    raw: list[dict[str, Any]] = []
    if include_ci:
        try:
            raw.extend(inspect_ci_and_pr_feedback(repo_root))
        except Exception as exc:  # noqa: BLE001
            logger.debug("CI/PR feedback discovery skipped: %s", exc)
    if include_scrum:
        raw.extend(_collect_scrum_candidates(repo_root))
    raw.extend(scan_security_guidance(repo_root, focus_areas=focus_areas))
    raw.extend(_collect_static_candidates(repo_root))
    raw.extend(_collect_deepening_rotation_slots(repo_root, session))
    raw.extend(_collect_feature_proposal_slot(repo_root, session))

    max_files = int(quota_env.get("max_files_per_wave") or 8)
    closing = quota_env.get("band") == "topic_closing"
    repo_name = repo_root.resolve().name
    filtered: list[dict[str, Any]] = []
    for cand in raw:
        dom = str(cand.get("domain") or "optimizations")
        is_p0_remote = cand.get("source") in ("ci_failure", "pr_review")
        if not is_p0_remote and dom not in allowed_domains:
            continue
        if focus_areas and not is_p0_remote and not cand.get("id", "").startswith("focus:"):
            cand_text = f"{cand.get('title') or ''} {cand.get('description') or ''}"
            if not _matches_focus_area(list(cand.get("files") or []), cand_text, focus_areas):
                continue
        if is_semantically_duplicate(repo_name, str(cand.get("title") or ""), seen, check_pg=False):
            continue
        est = int(cand.get("estimated_files") or 1)
        if closing and not cand.get("in_flight") and cand.get("complexity_hint") != "complex_epic" and est > max(2, max_files):
            continue
        filtered.append(cand)

    def _sort_key(item: dict[str, Any]) -> tuple[int, int, int, int, int]:
        src_rank, prio = _remote_sort_rank(item, focus_areas)
        return (src_rank, prio, _DOMAIN_PRIORITY.get(str(item.get("domain") or "optimizations"), 4), int(item.get("estimated_files") or 3) if closing else 0, len(str(item.get("title") or "")))

    filtered.sort(key=_sort_key)
    return filtered
