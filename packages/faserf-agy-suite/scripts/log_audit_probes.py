"""Cross-host live runtime log probes (docker, HA, add-ons, Jellyfin, suite JSONL)."""

from __future__ import annotations

import json
import shlex
from concurrent.futures import ThreadPoolExecutor, as_completed
from typing import Any

from ssh_client import ssh_exec
from suite_logger import redact

_LOG_META_SEP = "___FASERF_LOG_META___"
_LIST_SEP = "___FASERF_LIST___"


def _parse_meta_and_logs(raw: str) -> tuple[dict[str, Any], list[str], list[str]]:
    """Split shell output into structured meta dict, optional discovered items, and log lines."""
    meta: dict[str, Any] = {}
    items: list[str] = []
    body = raw or ""
    if _LIST_SEP in body:
        item_part, body = body.split(_LIST_SEP, 1)
        items = [ln.strip() for ln in item_part.splitlines() if ln.strip() and not ln.strip().startswith(_LOG_META_SEP)]
    if _LOG_META_SEP in body:
        meta_part, body = body.split(_LOG_META_SEP, 1)
        for line in meta_part.splitlines():
            if "|" in line:
                parts = line.split("|", 2)
                if len(parts) == 3:
                    state, driver, cfg_json = (p.strip() for p in parts)
                    try:
                        log_cfg = json.loads(cfg_json) if cfg_json else {}
                    except json.JSONDecodeError:
                        log_cfg = {}
                    meta = {"state": state, "log_driver": driver, "log_config": log_cfg if isinstance(log_cfg, dict) else {}}
                    break
    lines = [redact(ln) for ln in body.splitlines() if ln.strip()]
    return meta, items, lines


def _docker_logs_cmd(q_name: str, max_lines: int) -> str:
    """Seek-friendly docker logs with LogPath JSON-tail fallback if daemon hangs."""
    n = int(max_lines)
    py_tail = (
        f"lp=$(docker inspect {q_name} --format '{{{{.LogPath}}}}' 2>/dev/null || true); "
        f"if [ -n \"$lp\" ] && [ -r \"$lp\" ]; then "
        f"tail -n {n} \"$lp\" | python3 -c \"import json,sys; "
        f"[print(json.loads(l).get('log','').rstrip()) for l in sys.stdin if l.strip()]\" 2>/dev/null || tail -n {n} \"$lp\"; "
        f"fi"
    )
    return f"(timeout 12 docker logs --tail {n} {q_name} 2>&1 || ({py_tail})) || true"


def _probe_docker(
    host: str, container: str, window_hours: int, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    _ = window_hours
    q_name = shlex.quote(container)
    cmd = (
        f"docker inspect {q_name} --format '{{{{.State.Status}}}}|{{{{.HostConfig.LogConfig.Type}}}}|{{{{json .HostConfig.LogConfig.Config}}}}' 2>/dev/null || echo 'missing||{{}}';"
        f" echo '{_LOG_META_SEP}';"
        f" {_docker_logs_cmd(q_name, max_lines)}"
    )
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or res.get("output") or "ssh failed")[:240], "lines": [], "meta": {}}
    meta, _, lines = _parse_meta_and_logs(str(res.get("output") or ""))
    if meta.get("state") == "missing":
        return {"ok": False, "missing": True, "error": f"container '{container}' not found on {host}", "lines": [], "meta": meta}
    return {"ok": True, "meta": meta, "lines": lines[-max_lines:], "transport": res.get("transport", "")}


def _probe_ha_core(
    host: str, source: dict[str, Any], window_hours: int, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    components = [str(c).strip().lower() for c in (source.get("components") or []) if str(c).strip()]
    faserf_only = bool(source.get("faserf_only", True))
    py_discover = (
        "python3 -c 'import json; from pathlib import Path; "
        "cc=Path(\"/config/custom_components\"); out=[]; "
        "for d in sorted(cc.iterdir()) if cc.is_dir() else []: "
        "  m=d/\"manifest.json\"; "
        "  if not m.is_file(): continue; "
        "  txt=m.read_text(encoding=\"utf-8\", errors=\"replace\").lower(); "
        "  if \"faserf\" in txt: out.append(d.name); "
        "print(\"\\n\".join(out))' 2>/dev/null || true"
    )
    cmd = (
        f"({py_discover}); echo '{_LIST_SEP}';"
        f" docker inspect homeassistant --format '{{{{.State.Status}}}}|{{{{.HostConfig.LogConfig.Type}}}}|{{{{json .HostConfig.LogConfig.Config}}}}' 2>/dev/null || echo 'unknown||{{}}';"
        f" echo '{_LOG_META_SEP}';"
        f" (tail -n {int(max_lines * 2)} /config/home-assistant.log 2>/dev/null || ha core logs --lines {int(max_lines * 2)} 2>/dev/null || docker logs --since {int(window_hours)}h --tail {int(max_lines * 2)} homeassistant 2>&1) || true"
    )
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or res.get("output") or "ssh failed")[:240], "lines": [], "meta": {}}
    meta, discovered, lines = _parse_meta_and_logs(str(res.get("output") or ""))
    target_comps = components or (discovered if faserf_only else [])
    if components:
        lowered_targets = [f"custom_components.{c}" for c in components] + components
        lines = [ln for ln in lines if any(tok in ln.lower() for tok in lowered_targets)]
    return {
        "ok": True,
        "meta": {**meta, "discovered_components": discovered, "filtered_components": target_comps},
        "lines": lines[-max_lines:],
        "transport": res.get("transport", ""),
    }


def _probe_ha_supervisor(
    host: str, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    half = max(50, max_lines // 2)
    cmd = (
        f"docker inspect hassio_supervisor --format '{{{{.State.Status}}}}|{{{{.HostConfig.LogConfig.Type}}}}|{{{{json .HostConfig.LogConfig.Config}}}}' 2>/dev/null || echo 'unknown||{{}}';"
        f" echo '{_LOG_META_SEP}';"
        f" (echo '[supervisor]'; ha supervisor logs --lines {half} 2>/dev/null || docker logs --tail {half} hassio_supervisor 2>&1);"
        f" (echo '[dns]'; ha dns logs --lines {half} 2>/dev/null || docker logs --tail {half} hassio_dns 2>&1)"
    )
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or res.get("output") or "ssh failed")[:240], "lines": [], "meta": {}}
    meta, _, lines = _parse_meta_and_logs(str(res.get("output") or ""))
    return {"ok": True, "meta": meta, "lines": lines[-max_lines:], "transport": res.get("transport", "")}


def _probe_ha_addons(
    host: str, source: dict[str, Any], window_hours: int, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    prefixes = [str(p).strip().lower() for p in (source.get("addon_prefixes") or []) if str(p).strip()]
    wanted = [str(a).strip().lower() for a in (source.get("addons") or []) if str(a).strip()]
    list_cmd = "docker ps --format '{{.Names}}' 2>/dev/null | grep '^app_' | sort || true"
    res_list = ssh_exec(host, list_cmd, timeout_s=timeout_s)
    if not res_list.get("ok"):
        return {"ok": False, "error": str(res_list.get("error") or "ssh failed")[:240], "lines": [], "meta": {}}
    all_addons = [ln.strip() for ln in str(res_list.get("output") or "").splitlines() if ln.strip().startswith("app_")]
    matched: list[str] = []
    for name in all_addons:
        low = name.lower()
        if wanted:
            if any(w in low for w in wanted):
                matched.append(name)
        elif prefixes:
            if any(low.startswith(p) for p in prefixes):
                matched.append(name)
        else:
            matched.append(name)
    if not matched:
        return {"ok": True, "meta": {"state": "running", "addons": [], "log_driver": "", "log_config": {}}, "lines": [], "transport": res_list.get("transport", "")}
    per_addon = max(25, max_lines // max(1, len(matched)))
    parts: list[str] = []
    for name in matched[:15]:
        qn = shlex.quote(name)
        parts.append(f"echo '=== {name} ==='; {_docker_logs_cmd(qn, per_addon)}")
    insp_args = " ".join(shlex.quote(n) for n in matched[:15])
    cmd = (
        f"docker inspect {insp_args} --format '{{{{.Name}}}}|{{{{.State.Status}}}}|{{{{.HostConfig.LogConfig.Type}}}}|{{{{json .HostConfig.LogConfig.Config}}}}' 2>/dev/null || true;"
        f" echo '{_LOG_META_SEP}'; " + "; ".join(parts)
    )
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or "ssh failed")[:240], "lines": [], "meta": {"addons": matched}}
    raw = str(res.get("output") or "")
    addon_meta: dict[str, Any] = {}
    body = raw
    if _LOG_META_SEP in raw:
        m_part, body = raw.split(_LOG_META_SEP, 1)
        for ln in m_part.splitlines():
            segs = ln.split("|", 3)
            if len(segs) == 4:
                nm = segs[0].strip().lstrip("/")
                try:
                    lcfg = json.loads(segs[3].strip()) if segs[3].strip() else {}
                except json.JSONDecodeError:
                    lcfg = {}
                addon_meta[nm] = {"state": segs[1].strip(), "log_driver": segs[2].strip(), "log_config": lcfg}
    lines = [redact(ln) for ln in body.splitlines() if ln.strip()]
    first_meta = next(iter(addon_meta.values()), {})
    return {
        "ok": True,
        "meta": {
            "state": first_meta.get("state", "running"),
            "log_driver": first_meta.get("log_driver", ""),
            "log_config": first_meta.get("log_config", {}),
            "addons": matched,
            "addon_log_configs": addon_meta,
        },
        "lines": lines[-max_lines:],
        "transport": res.get("transport", ""),
    }


def _probe_jellyfin(
    host: str, source: dict[str, Any], window_hours: int, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    _ = window_hours
    container = str(source.get("container") or "jellyfin").strip()
    plugins_dir = str(source.get("plugins_dir") or "/config/data/plugins").strip()
    qc, qp = shlex.quote(container), shlex.quote(plugins_dir)
    cmd = (
        f"docker exec {qc} ls -1 {qp} 2>/dev/null | sort || true; echo '{_LIST_SEP}';"
        f" docker inspect {qc} --format '{{{{.State.Status}}}}|{{{{.HostConfig.LogConfig.Type}}}}|{{{{json .HostConfig.LogConfig.Config}}}}' 2>/dev/null || echo 'missing||{{}}';"
        f" echo '{_LOG_META_SEP}';"
        f" {_docker_logs_cmd(qc, max_lines)}"
    )
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or res.get("output") or "ssh failed")[:240], "lines": [], "meta": {}}
    meta, plugins, lines = _parse_meta_and_logs(str(res.get("output") or ""))
    if meta.get("state") == "missing":
        return {"ok": False, "missing": True, "error": f"container '{container}' not found on {host}", "lines": [], "meta": meta}
    keywords = [str(k).lower() for k in (source.get("plugin_keywords") or []) if str(k).strip()]
    faserf_plugins = [p for p in plugins if any(kw in p.lower() for kw in keywords)] if keywords else plugins
    return {
        "ok": True,
        "meta": {**meta, "plugins": plugins, "faserf_plugins": faserf_plugins},
        "lines": lines[-max_lines:],
        "transport": res.get("transport", ""),
    }


def _probe_suite_logs(
    host: str, container: str, max_lines: int, timeout_s: int,
) -> dict[str, Any]:
    path_expr = "${XDG_CONFIG_HOME:-$HOME/.gemini/config}/faserf-agy-suite/logs.jsonl"
    if container:
        qc = shlex.quote(container)
        cmd = f"docker exec {qc} sh -c 'tail -n {int(max_lines)} {path_expr} 2>/dev/null' || true"
    else:
        cmd = f"tail -n {int(max_lines)} {path_expr} 2>/dev/null || true"
    res = ssh_exec(host, cmd, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or "ssh failed")[:240], "lines": [], "meta": {}}
    lines = [redact(ln) for ln in str(res.get("output") or "").splitlines() if ln.strip()]
    return {
        "ok": True,
        "meta": {"state": "running", "log_driver": "jsonl-suite", "log_config": {"path": "logs.jsonl"}},
        "lines": lines[-max_lines:],
        "transport": res.get("transport", ""),
    }


def _probe_command(host: str, command: str, max_lines: int, timeout_s: int) -> dict[str, Any]:
    if not command.strip():
        return {"ok": False, "error": "empty probe command", "lines": [], "meta": {}}
    res = ssh_exec(host, command, timeout_s=timeout_s)
    if not res.get("ok"):
        return {"ok": False, "error": str(res.get("error") or res.get("output") or "command failed")[:240], "lines": [], "meta": {}}
    lines = [redact(ln) for ln in str(res.get("output") or "").splitlines() if ln.strip()]
    return {"ok": True, "meta": {"state": "running", "log_driver": "command", "log_config": {}}, "lines": lines[-max_lines:], "transport": res.get("transport", "")}


def execute_source_probe(
    area_key: str,
    source: dict[str, Any],
    *,
    window_hours: int,
    max_lines: int,
    timeout_s: int,
    suite_logs_containers: dict[str, str] | None = None,
) -> dict[str, Any]:
    """Execute one configured log probe and return normalized result metadata + redacted lines."""
    stype = str(source.get("type") or "docker").strip().lower()
    host = str(source.get("host") or "").strip()
    sid = str(source.get("id") or f"{area_key}-{stype}-{host}")
    label = str(source.get("label") or sid)
    optional = bool(source.get("optional", False))

    if stype == "docker":
        out = _probe_docker(host, str(source.get("container") or ""), window_hours, max_lines, timeout_s)
    elif stype == "ha_core":
        out = _probe_ha_core(host, source, window_hours, max_lines, timeout_s)
    elif stype == "ha_supervisor":
        out = _probe_ha_supervisor(host, max_lines, timeout_s)
    elif stype == "ha_addons":
        out = _probe_ha_addons(host, source, window_hours, max_lines, timeout_s)
    elif stype == "jellyfin_logs":
        out = _probe_jellyfin(host, source, window_hours, max_lines, timeout_s)
    elif stype == "suite_logs":
        container = str(source.get("container") or (suite_logs_containers or {}).get(host) or "")
        out = _probe_suite_logs(host, container, max_lines, timeout_s)
    elif stype == "command":
        out = _probe_command(host, str(source.get("command") or ""), max_lines, timeout_s)
    else:
        out = {"ok": False, "error": f"unsupported probe type: {stype}", "lines": [], "meta": {}}

    return {"id": sid, "area": area_key, "type": stype, "host": host, "label": label, "optional": optional, **out}


def collect_probes_parallel(
    tasks: list[tuple[str, dict[str, Any]]],
    *,
    window_hours: int,
    max_lines: int,
    timeout_s: int,
    max_workers: int = 8,
    suite_logs_containers: dict[str, str] | None = None,
) -> list[dict[str, Any]]:
    """Run all source probes concurrently across hosts and preserve deterministic order."""
    if not tasks:
        return []
    results: dict[int, dict[str, Any]] = {}
    workers = max(1, min(int(max_workers or 8), len(tasks)))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futs = {
            pool.submit(
                execute_source_probe,
                area_key,
                src,
                window_hours=window_hours,
                max_lines=max_lines,
                timeout_s=timeout_s,
                suite_logs_containers=suite_logs_containers,
            ): idx
            for idx, (area_key, src) in enumerate(tasks)
        }
        for fut in as_completed(futs):
            idx = futs[fut]
            area_key, src = tasks[idx]
            try:
                results[idx] = fut.result()
            except Exception as exc:
                results[idx] = {
                    "id": str(src.get("id") or f"{area_key}-{idx}"),
                    "area": area_key,
                    "type": str(src.get("type") or "docker"),
                    "host": str(src.get("host") or ""),
                    "label": str(src.get("label") or ""),
                    "optional": bool(src.get("optional", False)),
                    "ok": False,
                    "error": f"probe crashed: {exc}",
                    "lines": [],
                    "meta": {},
                }
    return [results[i] for i in range(len(tasks))]
