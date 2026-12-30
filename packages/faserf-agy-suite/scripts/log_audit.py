"""Cross-host live runtime log analyzer evaluating 4 criteria & building autofix plans."""

from __future__ import annotations

import hashlib
import json
import re
from datetime import UTC, datetime
from typing import Any

from log_audit_config import get_log_audit_config, parse_area_filter, resolve_areas
from log_audit_probes import collect_probes_parallel

_ERROR_RE = re.compile(
    r"\b(?:ERROR|CRITICAL|FATAL|ERR|Unhandled exception|Traceback \(most recent call last\)|Exception:|System\.[A-Za-z.]+Exception)\b",
    re.IGNORECASE,
)
_WARN_RE = re.compile(r"\b(?:WARNING|WARN|DeprecationWarning)\b", re.IGNORECASE)
_SECRET_LEAK_RE = re.compile(
    r"(?:ghp_[A-Za-z0-9]{20,}|gho_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9._\-]{24,}|password\s*[:=]\s*['\"]?[^'\"\s]{8,}|[?&](?:token|api[_-]?key|apikey|access[_-]?token|secret)=(?!\[REDACTED\])[A-Za-z0-9._\-]{16,})",
    re.IGNORECASE,
)
_EXPLICIT_LEVEL_RE = re.compile(
    r"^(?:\[\d{4}-\d{2}-\d{2}[^\]]*\]|\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?)\s+(DEBUG|INFO|WARNING|WARN|ERROR|CRITICAL|FATAL)\b",
    re.IGNORECASE,
)
_TS_ISO_RE = re.compile(r"\b\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?\b")
_TS_SYSLOG_RE = re.compile(r"^[A-Z][a-z]{2}\s+\d{1,2}\s+\d{2}:\d{2}:\d{2}\b")
_TS_HA_RE = re.compile(r"^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}(?:\.\d+)?\s+(?:DEBUG|INFO|WARNING|ERROR|CRITICAL)\b")
_TS_SERILOG_RE = re.compile(r"^\[?\d{2}:\d{2}:\d{2}\]?\s*\[(?:INF|WRN|ERR|FTL|DBG|VRB)\]")
_UUID_RE = re.compile(r"\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b", re.IGNORECASE)
_HEX_RE = re.compile(r"\b0x[0-9a-f]+\b", re.IGNORECASE)
_BARE_HEX_RE = re.compile(r"\b[0-9a-f]{12,32}\b", re.IGNORECASE)
_NUM_RE = re.compile(r"\b\d{2,}\b")


def _normalize_signature(line: str) -> str:
    txt = _TS_ISO_RE.sub("<TS>", line)
    txt = _UUID_RE.sub("<UUID>", txt)
    txt = _HEX_RE.sub("<HEX>", txt)
    txt = _BARE_HEX_RE.sub("<HEX>", txt)
    txt = _NUM_RE.sub("<N>", txt)
    return re.sub(r"\s+", " ", txt).strip()[:220]


def _fingerprint(area: str, source_id: str, kind: str, sig: str) -> str:
    digest = hashlib.sha256(f"{area}|{source_id}|{kind}|{sig}".encode("utf-8", errors="replace")).hexdigest()
    return digest[:12]


def _detect_format(lines: list[str]) -> str:
    sample = lines[:40]
    if not sample:
        return "empty"
    counts = {"json": 0, "ha": 0, "serilog": 0, "syslog": 0, "iso": 0, "plain": 0}
    for ln in sample:
        s = ln.strip()
        if s.startswith("{") and s.endswith("}"):
            try:
                json.loads(s)
                counts["json"] += 1
                continue
            except json.JSONDecodeError:
                counts["plain"] += 1
                continue
        if _TS_HA_RE.search(s):
            counts["ha"] += 1
        elif _TS_SERILOG_RE.search(s):
            counts["serilog"] += 1
        elif _TS_SYSLOG_RE.search(s):
            counts["syslog"] += 1
        elif _TS_ISO_RE.search(s):
            counts["iso"] += 1
        else:
            counts["plain"] += 1
    structured = {k: v for k, v in counts.items() if k != "plain"}
    best_k, best_v = max(structured.items(), key=lambda item: item[1])
    return best_k if best_v > 0 and best_v >= max(1, counts["plain"] // 2) else "plain"


def _compile_ignores(global_patterns: list[str], area_patterns: list[str]) -> list[re.Pattern[str]]:
    out: list[re.Pattern[str]] = []
    for raw in (*global_patterns, *area_patterns):
        if not (pat := str(raw or "").strip()):
            continue
        try:
            out.append(re.compile(pat, re.IGNORECASE))
        except re.error:
            out.append(re.compile(re.escape(pat), re.IGNORECASE))
    return out


_LVL_MAP = {"error": "error", "critical": "error", "fatal": "error", "warning": "warning", "warn": "warning", "info": "info", "debug": "info", "trace": "info"}


def _classify_line_level(line: str) -> str:
    s = line.strip()
    if s.startswith("{") and s.endswith("}"):
        try:
            lvl = _LVL_MAP.get(str(json.loads(s).get("level") or "").lower())
            if lvl:
                return lvl
        except json.JSONDecodeError:
            return "info"
    if (m := _EXPLICIT_LEVEL_RE.search(s)):
        lvl = _LVL_MAP.get(m.group(1).lower(), "info")
        if lvl != "info" or ("Traceback (most recent call last)" not in s and "Unhandled exception" not in s):
            return lvl
    return "error" if _ERROR_RE.search(line) else ("warning" if _WARN_RE.search(line) else "info")


def _evaluate_source(
    probe: dict[str, Any],
    *,
    area_cfg: dict[str, Any],
    audit_cfg: dict[str, Any],
    ignore_res: list[re.Pattern[str]],
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    findings: list[dict[str, Any]] = []
    area = str(probe.get("area") or "")
    sid = str(probe.get("id") or "")
    host = str(probe.get("host") or "")
    label = str(probe.get("label") or sid)
    optional = bool(probe.get("optional", False))
    lines: list[str] = list(probe.get("lines") or [])
    meta: dict[str, Any] = dict(probe.get("meta") or {})
    sink_cfg = audit_cfg.get("central_sink") or {}
    expected_drivers = [str(d).lower() for d in (sink_cfg.get("expected_docker_drivers") or [])]
    req_rotation = bool(sink_cfg.get("require_log_rotation", True))
    check_central = bool(audit_cfg.get("check_central_logging", True))
    check_uniform = bool(audit_cfg.get("check_uniform_format", True))
    dedup = bool(audit_cfg.get("dedup_enabled", True))

    if not probe.get("ok"):
        sev = "P2" if optional else "P0"
        findings.append({
            "fingerprint": _fingerprint(area, sid, "probe_failed", str(probe.get("error") or "")),
            "severity": sev,
            "criterion": "logged_correctly",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "probe_unreachable",
            "count": 1,
            "message": f"Probe failed: {probe.get('error') or 'unreachable'}",
            "sample": str(probe.get("error") or "")[:240],
        })
        return {
            "id": sid, "label": label, "host": host, "type": probe.get("type"), "ok": False,
            "optional": optional, "line_count": 0, "format": "none", "log_driver": meta.get("log_driver", ""),
            "error_count": 0, "warning_count": 0, "state": meta.get("state", "unreachable"),
        }, findings

    fmt = _detect_format(lines)
    driver = str(meta.get("log_driver") or "")
    log_cfg = meta.get("log_config") if isinstance(meta.get("log_config"), dict) else {}
    state = str(meta.get("state") or "running")
    secret_hits = 0
    err_buckets: dict[str, dict[str, Any]] = {}
    warn_buckets: dict[str, dict[str, Any]] = {}
    err_total = 0
    warn_total = 0

    for ln in lines:
        if any(r.search(ln) for r in ignore_res):
            continue
        if _SECRET_LEAK_RE.search(ln):
            secret_hits += 1
        lvl = _classify_line_level(ln)
        if lvl == "error":
            err_total += 1
            sig = _normalize_signature(ln) if dedup else ln[:220]
            key = _fingerprint(area, sid, "error", sig)
            bucket = err_buckets.setdefault(key, {"count": 0, "sample": ln[:260], "sig": sig})
            bucket["count"] += 1
        elif lvl == "warning":
            warn_total += 1
            sig = _normalize_signature(ln) if dedup else ln[:220]
            key = _fingerprint(area, sid, "warning", sig)
            bucket = warn_buckets.setdefault(key, {"count": 0, "sample": ln[:260], "sig": sig})
            bucket["count"] += 1

    if secret_hits:
        findings.append({
            "fingerprint": _fingerprint(area, sid, "secret_leak", "unredacted"),
            "severity": "P0",
            "criterion": "logged_correctly",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "secret_leak",
            "count": secret_hits,
            "message": f"{secret_hits} log line(s) matched potential unredacted secret pattern",
            "sample": "redacted",
        })
    if state == "running" and not lines and probe.get("type") not in ("ha_addons", "suite_logs"):
        findings.append({
            "fingerprint": _fingerprint(area, sid, "empty_stream", state),
            "severity": "P3",
            "criterion": "logged_correctly",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "empty_stream",
            "count": 1,
            "message": "Running source emitted zero log lines in the requested window",
            "sample": "",
        })

    if check_uniform and fmt == "plain" and len(lines) >= 5:
        findings.append({
            "fingerprint": _fingerprint(area, sid, "unstructured_format", fmt),
            "severity": "P3",
            "criterion": "uniform_central",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "unstructured_format",
            "count": len(lines),
            "message": "Logs lack consistent timestamped/JSON/HA/Serilog structured format",
            "sample": lines[0][:220],
        })

    if check_central and driver and driver not in ("jsonl-suite", "command"):
        if expected_drivers and driver.lower() not in expected_drivers:
            findings.append({
                "fingerprint": _fingerprint(area, sid, "unexpected_driver", driver),
                "severity": "P2",
                "criterion": "uniform_central",
                "area": area,
                "host": host,
                "source_id": sid,
                "label": label,
                "kind": "unexpected_log_driver",
                "count": 1,
                "message": f"Docker log driver '{driver}' not in expected {expected_drivers}",
                "sample": driver,
            })
        if req_rotation and driver.lower() == "json-file" and not (log_cfg.get("max-size") and log_cfg.get("max-file")):
            findings.append({
                "fingerprint": _fingerprint(area, sid, "missing_rotation", driver),
                "severity": "P2",
                "criterion": "uniform_central",
                "area": area,
                "host": host,
                "source_id": sid,
                "label": label,
                "kind": "missing_log_rotation",
                "count": 1,
                "message": "Docker json-file driver missing max-size/max-file rotation",
                "sample": json.dumps(log_cfg),
            })

    for fp, info in sorted(err_buckets.items(), key=lambda kv: -kv[1]["count"])[:15]:
        findings.append({
            "fingerprint": fp,
            "severity": "P1",
            "criterion": "no_errors",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "runtime_error",
            "count": info["count"],
            "message": info["sig"],
            "sample": info["sample"],
        })
    for fp, info in sorted(warn_buckets.items(), key=lambda kv: -kv[1]["count"])[:15]:
        findings.append({
            "fingerprint": fp,
            "severity": "P2",
            "criterion": "no_warnings",
            "area": area,
            "host": host,
            "source_id": sid,
            "label": label,
            "kind": "runtime_warning",
            "count": info["count"],
            "message": info["sig"],
            "sample": info["sample"],
        })

    summary = {
        "id": sid,
        "label": label,
        "host": host,
        "type": probe.get("type"),
        "ok": True,
        "optional": optional,
        "state": state,
        "line_count": len(lines),
        "format": fmt,
        "log_driver": driver,
        "log_rotation": bool(log_cfg.get("max-size") and log_cfg.get("max-file")) if driver == "json-file" else None,
        "error_count": err_total,
        "warning_count": warn_total,
        "meta_extra": {k: v for k, v in meta.items() if k in ("discovered_components", "addons", "plugins", "faserf_plugins")},
    }
    return summary, findings


def _build_autofix_plan(
    area_key: str, area_cfg: dict[str, Any], findings: list[dict[str, Any]], audit_cfg: dict[str, Any],
) -> list[dict[str, Any]]:
    if not findings:
        return []
    steps: list[dict[str, Any]] = []
    repo_map = area_cfg.get("repo_map") or {}
    allow_cfg = bool(audit_cfg.get("allow_live_config_edit", True))
    allow_restart = bool(audit_cfg.get("allow_live_restart", True))
    for f in findings:
        if f["severity"] == "P3" and f["kind"] == "empty_stream":
            continue
        action = "fix_code_and_redeploy" if f["kind"] in ("runtime_error", "runtime_warning", "secret_leak") else "fix_logging_config"
        if f["kind"] == "probe_unreachable":
            action = "check_host_and_service"
        steps.append({
            "fingerprint": f["fingerprint"],
            "severity": f["severity"],
            "area": area_key,
            "host": f["host"],
            "source_id": f["source_id"],
            "action": action,
            "repo_hint": repo_map,
            "allow_live_config_edit": allow_cfg,
            "allow_live_restart": allow_restart,
            "backup_command": str(area_cfg.get("backup_command") or ""),
            "verify_command": str(area_cfg.get("verify_command") or ""),
            "restart_command": str(area_cfg.get("restart_command") or ""),
            "summary": f"[{f['severity']}] {f['host']}/{f['source_id']}: {f['message'][:140]}",
        })
    return steps


def _criteria_status(findings: list[dict[str, Any]]) -> dict[str, bool]:
    return {
        "logged_correctly": not any(f["criterion"] == "logged_correctly" and f["severity"] in ("P0", "P1") for f in findings),
        "uniform_central": not any(f["criterion"] == "uniform_central" for f in findings),
        "no_errors": not any(f["criterion"] == "no_errors" for f in findings),
        "no_warnings": not any(f["criterion"] == "no_warnings" for f in findings),
    }


def run_log_audit(
    *,
    area: str | list[str] | None = None,
    hosts: str | list[str] | None = None,
    mode: str = "",
    window_hours: int | None = None,
    max_lines: int | None = None,
    dry_run: bool = False,
    cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Run cross-host live log audit across selected areas (or all enabled areas if omitted)."""
    audit_cfg = get_log_audit_config(cfg)
    eff_mode = (mode or str(audit_cfg.get("default_mode") or "autofix")).strip().lower()
    eff_window = max(1, int(window_hours if window_hours is not None else audit_cfg.get("window_hours", 24)))
    eff_max = max(10, int(max_lines if max_lines is not None else audit_cfg.get("max_lines_per_source", 500)))
    timeout_s = max(5, int(audit_cfg.get("probe_timeout_s", 25)))
    host_filter = set(parse_area_filter(hosts))
    selected = resolve_areas(audit_cfg, area)
    global_ignores = list(audit_cfg.get("ignore_patterns") or [])
    sink_cfg = audit_cfg.get("central_sink") or {}

    tasks: list[tuple[str, dict[str, Any]]] = []
    area_map: dict[str, dict[str, Any]] = {}
    for akey, acfg in selected:
        area_map[akey] = acfg
        for src in acfg.get("sources") or []:
            if not isinstance(src, dict):
                continue
            sh = str(src.get("host") or "").strip().lower()
            if host_filter and sh not in host_filter:
                continue
            tasks.append((akey, src))

    if dry_run:
        return {
            "ok": True,
            "dry_run": True,
            "mode": eff_mode,
            "window_hours": eff_window,
            "max_lines_per_source": eff_max,
            "areas": [k for k, _ in selected],
            "planned_probes": [
                {"area": k, "id": s.get("id"), "host": s.get("host"), "type": s.get("type"), "label": s.get("label")}
                for k, s in tasks
            ],
            "criteria": {"logged_correctly": True, "uniform_central": True, "no_errors": True, "no_warnings": True},
            "findings": [],
            "autofix_plan": [],
            "timestamp": datetime.now(UTC).isoformat(),
        }

    probes = collect_probes_parallel(
        tasks,
        window_hours=eff_window,
        max_lines=eff_max,
        timeout_s=timeout_s,
        max_workers=int(audit_cfg.get("max_parallel_probes", 8)),
        suite_logs_containers=sink_cfg.get("suite_logs_containers") if isinstance(sink_cfg.get("suite_logs_containers"), dict) else None,
    )

    all_findings: list[dict[str, Any]] = []
    area_reports: dict[str, dict[str, Any]] = {}
    autofix_plan: list[dict[str, Any]] = []
    hosts_seen: set[str] = set()

    for akey, acfg in selected:
        a_probes = [p for p in probes if p.get("area") == akey]
        ignore_res = _compile_ignores(global_ignores, list(acfg.get("ignore_patterns") or []))
        sources_out: list[dict[str, Any]] = []
        a_findings: list[dict[str, Any]] = []
        for p in a_probes:
            if p.get("host"):
                hosts_seen.add(str(p["host"]))
            s_out, s_findings = _evaluate_source(p, area_cfg=acfg, audit_cfg=audit_cfg, ignore_res=ignore_res)
            sources_out.append(s_out)
            a_findings.extend(s_findings)
        a_findings.sort(key=lambda f: (f["severity"], -f["count"], f["host"]))
        a_criteria = _criteria_status(a_findings)
        a_fix = _build_autofix_plan(akey, acfg, a_findings, audit_cfg) if eff_mode == "autofix" else []
        area_reports[akey] = {
            "label": str(acfg.get("label") or akey),
            "ok": all(a_criteria.values()),
            "criteria": a_criteria,
            "hosts_checked": sorted({str(s["host"]) for s in sources_out if s.get("host")}),
            "sources_checked": len(sources_out),
            "error_count": sum(int(s.get("error_count") or 0) for s in sources_out),
            "warning_count": sum(int(s.get("warning_count") or 0) for s in sources_out),
            "sources": sources_out,
            "findings": a_findings,
        }
        all_findings.extend(a_findings)
        autofix_plan.extend(a_fix)

    all_findings.sort(key=lambda f: (f["severity"], -f["count"], f["area"], f["host"]))
    overall_criteria = _criteria_status(all_findings)
    return {
        "ok": all(overall_criteria.values()),
        "dry_run": False,
        "mode": eff_mode,
        "window_hours": eff_window,
        "max_lines_per_source": eff_max,
        "areas": area_reports,
        "hosts_checked": sorted(hosts_seen),
        "sources_checked": len(probes),
        "criteria": overall_criteria,
        "error_count": sum(r["error_count"] for r in area_reports.values()),
        "warning_count": sum(r["warning_count"] for r in area_reports.values()),
        "findings": all_findings,
        "autofix_plan": autofix_plan,
        "timestamp": datetime.now(UTC).isoformat(),
    }


def format_log_audit_markdown(report: dict[str, Any]) -> str:
    """Render a compact AI/human-readable Markdown summary of a log audit report."""
    crit = report.get("criteria") or {}

    def _mark(ok: bool) -> str:
        return "PASS" if ok else "FAIL"

    lines = [
        f"## Cross-Host Log Audit (`{report.get('mode', 'autofix')}`)",
        f"- **Window:** `{report.get('window_hours')}h` | **Max lines/source:** `{report.get('max_lines_per_source')}` | **Hosts:** `{', '.join(report.get('hosts_checked') or []) or 'dry-run'}`",
        f"- **Criteria:** logged_correctly=`{_mark(bool(crit.get('logged_correctly', True)))}` · uniform_central=`{_mark(bool(crit.get('uniform_central', True)))}` · no_errors=`{_mark(bool(crit.get('no_errors', True)))}` · no_warnings=`{_mark(bool(crit.get('no_warnings', True)))}`",
    ]
    if report.get("dry_run"):
        planned = report.get("planned_probes") or []
        lines.append(f"- **Planned areas:** `{', '.join(report.get('areas') or [])}` ({len(planned)} probes)")
        for p in planned:
            lines.append(f"  - `{p['area']}` / `{p['host']}` / `{p['type']}` — {p['label']}")
        return "\n".join(lines)
    lines.append(
        f"- **Totals:** sources=`{report.get('sources_checked', 0)}` · errors=`{report.get('error_count', 0)}` · warnings=`{report.get('warning_count', 0)}` · findings=`{len(report.get('findings') or [])}`"
    )
    for akey, ar in (report.get("areas") or {}).items():
        ac = ar.get("criteria") or {}
        lines.append(
            f"\n### Area: `{akey}` ({_mark(bool(ar.get('ok', False)))}) — hosts: `{', '.join(ar.get('hosts_checked') or [])}` · errs={ar.get('error_count', 0)} · warns={ar.get('warning_count', 0)}"
        )
        lines.append(
            f"- Criteria: logged=`{_mark(bool(ac.get('logged_correctly', True)))}` uniform=`{_mark(bool(ac.get('uniform_central', True)))}` no_err=`{_mark(bool(ac.get('no_errors', True)))}` no_warn=`{_mark(bool(ac.get('no_warnings', True)))}`"
        )
        afindings = ar.get("findings") or []
        for f in afindings[:10]:
            lines.append(f"- **[{f['severity']}]** `{f['host']}/{f['source_id']}` ({f['kind']}, x{f['count']}): {f['message']}")
        if len(afindings) > 10:
            lines.append(f"- _… and {len(afindings) - 10} more finding(s) (use --format json for full list)_")
    plan = report.get("autofix_plan") or []
    if plan:
        lines.append(f"\n### Autofix Plan ({len(plan)} action(s))")
        for step in plan[:15]:
            lines.append(f"- {step['summary']} -> `{step['action']}`")
    return "\n".join(lines)
