"""Multi-repo Fleet Wave / Batch Review planner & resumable P0-P3 Master Findings Ledger."""

from __future__ import annotations

import json
import logging
import re
import time
from pathlib import Path
from typing import Any

from swarm_review_scan import detect_repo_profile, scan_repo_signals

_SEVERITY_KEYS: tuple[str, ...] = ("P0", "P1", "P2", "P3")


def parse_fleet_manifest(fleet_yml: str | Path) -> list[dict[str, Any]]:
    """Parse repository entries from fleet.yml using stdlib only (no PyYAML dependency)."""
    path = Path(fleet_yml)
    if not path.is_file():
        return []
    repos: list[dict[str, Any]] = []
    in_repos = False
    current: dict[str, Any] | None = None
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if not raw.startswith(" ") and stripped.endswith(":"):
            if current:
                repos.append(current)
                current = None
            in_repos = stripped == "repos:"
            continue
        if not in_repos:
            continue
        m_item = re.match(r"^\s*-\s*name:\s*(\S+)", raw)
        if m_item:
            if current:
                repos.append(current)
            current = {"name": m_item.group(1).strip("'\"")}
            continue
        if current is None:
            continue
        m_kv = re.match(r"^\s{4}([a-zA-Z_][a-zA-Z0-9_]*):\s*(.+?)\s*$", raw)
        if m_kv:
            key, val = m_kv.group(1), m_kv.group(2).strip("'\"")
            if val.lower() in ("true", "false"):
                current[key] = val.lower() == "true"
            else:
                current[key] = val
    if current:
        repos.append(current)
    return repos


def _score_repo(repo_dir: Path) -> dict[str, Any]:
    profile = detect_repo_profile(repo_dir)
    signals = scan_repo_signals(repo_dir, profile)
    total_hits = sum(len(v.get("hits") or []) for v in signals.values())
    pillar_counts = {k: len(v.get("hits") or []) for k, v in signals.items() if v.get("hits")}
    return {
        "name": repo_dir.name,
        "path": str(repo_dir),
        "repo_type": profile["repo_type"],
        "has_ui": profile["has_ui"],
        "signal_total": total_hits,
        "pillar_counts": pillar_counts,
    }


def plan_fleet_review(
    fleet_yml: str | Path,
    repos_root: str | Path,
    *,
    archetype: str = "ha-integration",
    include_forks: bool = False,
    wave_size: int = 5,
    repos: list[str] | None = None,
    scan: bool = True,
) -> dict[str, Any]:
    """Partition target fleet repositories into severity-ordered review waves."""
    root = Path(repos_root).resolve()
    entries = parse_fleet_manifest(fleet_yml)
    allowed = {r.strip() for r in (repos or []) if r.strip()}
    selected: list[dict[str, Any]] = []

    if entries:
        for entry in entries:
            name = str(entry.get("name") or "")
            if not name:
                continue
            if allowed and name not in allowed:
                continue
            if archetype and archetype != "all" and str(entry.get("type") or "") != archetype:
                continue
            if not include_forks and bool(entry.get("fork", False)):
                continue
            repo_dir = root / name
            if not repo_dir.is_dir():
                continue
            info = _score_repo(repo_dir) if scan else {"name": name, "path": str(repo_dir), "repo_type": str(entry.get("type") or archetype), "has_ui": False, "signal_total": 0, "pillar_counts": {}}
            info["fork"] = bool(entry.get("fork", False))
            selected.append(info)
    elif allowed:
        for name in sorted(allowed):
            repo_dir = root / name
            if repo_dir.is_dir():
                info = _score_repo(repo_dir) if scan else {"name": name, "path": str(repo_dir), "repo_type": archetype, "has_ui": False, "signal_total": 0, "pillar_counts": {}}
                info["fork"] = False
                selected.append(info)

    selected.sort(key=lambda item: (-int(item.get("signal_total") or 0), item["name"]))
    eff_wave_size = max(1, min(int(wave_size or 5), 20))
    waves: list[dict[str, Any]] = []
    for idx in range(0, len(selected), eff_wave_size):
        chunk = selected[idx : idx + eff_wave_size]
        wave_num = (idx // eff_wave_size) + 1
        for item in chunk:
            item["wave"] = wave_num
        waves.append({"wave": wave_num, "repos": [c["name"] for c in chunk], "count": len(chunk), "signal_sum": sum(int(c.get("signal_total") or 0) for c in chunk)})

    return {
        "ok": True,
        "archetype": archetype,
        "total_repos": len(selected),
        "wave_size": eff_wave_size,
        "waves": waves,
        "repos": selected,
    }


def load_ledger(path: str | Path) -> dict[str, Any]:
    """Load an existing JSON ledger or return an empty template structure."""
    p = Path(path)
    if not p.is_file():
        return {"version": 1, "created_at": int(time.time()), "updated_at": int(time.time()), "title": "Fleet Swarm Review Ledger", "prod_recommendations": [], "repos": {}}
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            data.setdefault("repos", {})
            data.setdefault("prod_recommendations", [])
            return data
    except (OSError, json.JSONDecodeError) as exc:
        logging.getLogger(__name__).debug("fleet ledger load skipped: %s", exc)
    return {"version": 1, "created_at": int(time.time()), "updated_at": int(time.time()), "title": "Fleet Swarm Review Ledger", "prod_recommendations": [], "repos": {}}


def save_ledger(path: str | Path, ledger: dict[str, Any]) -> Path:
    """Atomically write ledger JSON as UTF-8."""
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    ledger["updated_at"] = int(time.time())
    tmp = p.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(ledger, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(p)
    return p


def init_ledger(path: str | Path, fleet_plan: dict[str, Any], *, title: str = "HA Integrations Deep Review Ledger") -> dict[str, Any]:
    """Initialize a resumable ledger from a plan_fleet_review() output."""
    ledger = load_ledger(path)
    ledger["title"] = title
    ledger["archetype"] = fleet_plan.get("archetype", "ha-integration")
    for item in fleet_plan.get("repos") or []:
        name = str(item["name"])
        existing = ledger["repos"].get(name) or {}
        ledger["repos"][name] = {
            "name": name,
            "wave": int(item.get("wave") or existing.get("wave") or 1),
            "path": str(item.get("path") or existing.get("path") or ""),
            "status": str(existing.get("status") or "pending"),
            "has_ui": bool(item.get("has_ui", existing.get("has_ui", False))),
            "signal_total": int(item.get("signal_total") or existing.get("signal_total") or 0),
            "counts": dict(existing.get("counts") or dict.fromkeys(_SEVERITY_KEYS, 0)),
            "fixed_counts": dict(existing.get("fixed_counts") or dict.fromkeys(_SEVERITY_KEYS, 0)),
            "findings": list(existing.get("findings") or []),
            "ha_dev_verified": bool(existing.get("ha_dev_verified", False)),
            "playwright_checked": bool(existing.get("playwright_checked", False)),
            "commits": list(existing.get("commits") or []),
            "notes": str(existing.get("notes") or ""),
        }
    save_ledger(path, ledger)
    return ledger


def update_ledger_entry(
    path: str | Path,
    repo: str,
    *,
    status: str | None = None,
    wave: int | None = None,
    counts: dict[str, int] | None = None,
    fixed_counts: dict[str, int] | None = None,
    findings: list[dict[str, Any]] | None = None,
    append_findings: list[dict[str, Any]] | None = None,
    ha_dev_verified: bool | None = None,
    playwright_checked: bool | None = None,
    commits: list[str] | None = None,
    notes: str | None = None,
) -> dict[str, Any]:
    """Update a single repository entry inside the Master Findings Ledger atomically."""
    ledger = load_ledger(path)
    entry = ledger["repos"].setdefault(repo, {
        "name": repo, "wave": wave or 1, "status": "pending", "has_ui": False, "signal_total": 0,
        "counts": dict.fromkeys(_SEVERITY_KEYS, 0), "fixed_counts": dict.fromkeys(_SEVERITY_KEYS, 0),
        "findings": [], "ha_dev_verified": False, "playwright_checked": False, "commits": [], "notes": "",
    })
    if status is not None:
        entry["status"] = status
    if wave is not None:
        entry["wave"] = int(wave)
    if counts is not None:
        entry["counts"] = {k: int(counts.get(k, 0)) for k in _SEVERITY_KEYS}
    if fixed_counts is not None:
        entry["fixed_counts"] = {k: int(fixed_counts.get(k, 0)) for k in _SEVERITY_KEYS}
    if findings is not None:
        entry["findings"] = list(findings)
    if append_findings:
        entry["findings"] = [*list(entry.get("findings") or []), *append_findings]
    if ha_dev_verified is not None:
        entry["ha_dev_verified"] = bool(ha_dev_verified)
    if playwright_checked is not None:
        entry["playwright_checked"] = bool(playwright_checked)
    if commits is not None:
        existing_c = list(entry.get("commits") or [])
        entry["commits"] = list(dict.fromkeys([*existing_c, *commits]))
    if notes is not None:
        entry["notes"] = notes
    save_ledger(path, ledger)
    return entry


def render_ledger_markdown(ledger: dict[str, Any]) -> str:
    """Render a compact, scannable Markdown Master Findings Ledger."""
    repos_map = ledger.get("repos") or {}
    items = sorted(repos_map.values(), key=lambda x: (int(x.get("wave") or 99), str(x.get("name") or "")))
    totals = {k: sum(int((r.get("counts") or {}).get(k, 0)) for r in items) for k in _SEVERITY_KEYS}
    fixed = {k: sum(int((r.get("fixed_counts") or {}).get(k, 0)) for r in items) for k in _SEVERITY_KEYS}
    done = sum(1 for r in items if r.get("status") in ("pushed", "done", "verified"))
    ha_ok = sum(1 for r in items if r.get("ha_dev_verified"))
    pw_ok = sum(1 for r in items if r.get("playwright_checked"))

    lines = [
        f"# {ledger.get('title') or 'Fleet Swarm Review Ledger'}", "",
        f"- **Progress:** `{done}/{len(items)}` repos completed · **HA Dev verified:** `{ha_ok}` · **Playwright checked:** `{pw_ok}`",
        f"- **Findings (Found / Fixed):** P0 `{totals['P0']}/{fixed['P0']}` · P1 `{totals['P1']}/{fixed['P1']}` · P2 `{totals['P2']}/{fixed['P2']}` · P3 `{totals['P3']}/{fixed['P3']}`", "",
        "| Wave | Repo | Status | P0 | P1 | P2 | P3 | HA Dev | UI/PW | Commits | Notes |",
        "| ---: | :--- | :--- | ---: | ---: | ---: | ---: | :---: | :---: | :--- | :--- |",
    ]
    for r in items:
        c = r.get("counts") or {}
        cm = ", ".join(f"`{s[:7]}`" for s in (r.get("commits") or [])) or "-"
        note = str(r.get("notes") or "").replace("|", "/").replace("\n", " ")[:90]
        lines.append(
            f"| {r.get('wave', '-')} | `{r.get('name')}` | `{r.get('status', 'pending')}` "
            f"| {c.get('P0', 0)} | {c.get('P1', 0)} | {c.get('P2', 0)} | {c.get('P3', 0)} "
            f"| {'OK' if r.get('ha_dev_verified') else '-'} | {'OK' if r.get('playwright_checked') else '-'} | {cm} | {note} |"
        )
    recs = ledger.get("prod_recommendations") or []
    if recs:
        lines.extend(["", "## HA Prod Recommendations (Read-Only)", ""])
        lines.extend(f"- {rec}" for rec in recs)

    detail_repos = [r for r in items if r.get("findings")]
    if detail_repos:
        lines.extend(["", "## Detailed Findings Catalog", ""])
        for r in detail_repos:
            lines.append(f"### `{r.get('name')}` (Wave {r.get('wave')})")
            for f in r.get("findings") or []:
                sev = f.get("severity", "P2")
                st = f.get("status", "open")
                loc = f.get("location", "")
                msg = str(f.get("summary") or f.get("message") or "").replace("\n", " ")
                loc_str = f" (`{loc}`)" if loc else ""
                lines.append(f"- **[{sev}]** `{st}`{loc_str}: {msg}")
            lines.append("")
    return "\n".join(lines).rstrip() + "\n"
