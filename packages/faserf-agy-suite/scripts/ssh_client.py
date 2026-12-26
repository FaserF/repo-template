"""Unified direct SSH, fallback transport, and atomic tar-sync helper (works alongside MCPHub)."""

from __future__ import annotations

import io
import json
import logging
import re
import shlex
import subprocess
import tarfile
import time
from pathlib import Path
from typing import Any

from config_store import load_config
from host_topology import is_self_target
from mcphub_proxy import call_mcphub_tool
from suite_logger import log_event

logger = logging.getLogger("faserf_agy_suite.ssh")

_HOST_RE = re.compile(r"^\s*Host\s+(.+)$", re.I)
_HOSTNAME_RE = re.compile(r"^\s*HostName\s+(\S+)", re.I)
_USER_RE = re.compile(r"^\s*User\s+(\S+)", re.I)


def _clamp_int(val: Any, default: int, lo: int, hi: int) -> int:
    try:
        parsed = int(val)
    except (TypeError, ValueError):
        return default
    return max(lo, min(hi, parsed))


def _clamp_float(val: Any, default: float, lo: float, hi: float) -> float:
    try:
        parsed = float(val)
    except (TypeError, ValueError):
        return default
    return max(lo, min(hi, parsed))


def get_ssh_settings(cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Return clamped SSH timeout/retry/keepalive settings from config.json."""
    loaded = cfg if cfg is not None else load_config()
    raw = loaded.get("ssh") or {}
    return {
        "connect_timeout_s": _clamp_int(raw.get("connect_timeout_s"), 8, 2, 30),
        "default_timeout_s": _clamp_int(raw.get("default_timeout_s"), 45, 5, 600),
        "retries": _clamp_int(raw.get("retries"), 2, 1, 5),
        "retry_backoff_s": _clamp_float(raw.get("retry_backoff_s"), 0.8, 0.0, 10.0),
        "alive_interval_s": _clamp_int(raw.get("alive_interval_s"), 5, 2, 60),
        "alive_count_max": _clamp_int(raw.get("alive_count_max"), 2, 1, 10),
    }


def _clean_str_list(raw: Any) -> list[str]:
    if not isinstance(raw, list):
        return []
    out: list[str] = []
    for item in raw:
        s = str(item).strip()
        if s and s not in out:
            out.append(s)
    return out


def discover_ssh_hosts(*, include_ssh_config: bool = True) -> list[dict[str, Any]]:
    """Return merged SSH host list from config.json and ~/.ssh/config."""
    cfg = load_config()
    raw_kw = cfg.get("modules", {}).get("fswarm", {}).get("approval_keywords")
    approval_kw = tuple(
        str(w).strip().lower()
        for w in (raw_kw if isinstance(raw_kw, list) and raw_kw else ("workstation", "desktop", "gpu"))
        if str(w).strip()
    )
    by_alias: dict[str, dict[str, Any]] = {}
    for entry in cfg.get("ssh", {}).get("hosts") or []:
        if not isinstance(entry, dict) or not entry.get("alias"):
            continue
        alias = str(entry["alias"]).strip()
        by_alias[alias] = {
            "alias": alias,
            "ssh_host": str(entry.get("ssh_host") or alias).strip(),
            "fallback_hosts": _clean_str_list(entry.get("fallback_hosts")),
            "mcphub_tool": str(entry.get("mcphub_tool") or "").strip(),
            "role": str(entry.get("role") or "node").strip(),
            "require_approval": bool(entry.get("require_approval", False)),
            "source": "config",
        }

    ssh_cfg = Path.home() / ".ssh" / "config"
    if include_ssh_config and ssh_cfg.is_file():
        current: list[str] = []
        hostname = ""
        user = ""

        def _flush() -> None:
            for a in current:
                if "*" in a or "?" in a:
                    continue
                if a not in by_alias:
                    low = a.lower()
                    by_alias[a] = {
                        "alias": a,
                        "ssh_host": a,
                        "fallback_hosts": [],
                        "hostname": hostname,
                        "user": user,
                        "mcphub_tool": "",
                        "role": "ssh-config",
                        "require_approval": any(w in low for w in approval_kw),
                        "source": "ssh_config",
                    }

        try:
            for line in ssh_cfg.read_text(encoding="utf-8", errors="replace").splitlines():
                hm = _HOST_RE.match(line)
                if hm:
                    _flush()
                    current = [tok.strip() for tok in hm.group(1).split() if tok.strip()]
                    hostname = ""
                    user = ""
                    continue
                if current:
                    nm = _HOSTNAME_RE.match(line)
                    um = _USER_RE.match(line)
                    if nm:
                        hostname = nm.group(1)
                    if um:
                        user = um.group(1)
            _flush()
        except OSError as exc:
            logger.debug("Could not parse ~/.ssh/config: %s", exc)

    # Auto-link config aliases (e.g. 'oracle' -> 'oracle-vm') only when exact alias is absent in ~/.ssh/config
    ssh_cfg_aliases = [k for k, v in by_alias.items() if v.get("source") == "ssh_config"]
    explicit_ssh_aliases = set(ssh_cfg_aliases)
    if include_ssh_config and ssh_cfg.is_file():
        try:
            for line in ssh_cfg.read_text(encoding="utf-8", errors="replace").splitlines():
                hm = _HOST_RE.match(line)
                if hm:
                    explicit_ssh_aliases.update(t.strip() for t in hm.group(1).split() if t.strip() and "*" not in t and "?" not in t)
        except OSError as exc:
            logger.debug("Could not re-read ~/.ssh/config aliases: %s", exc)
    for alias, entry in by_alias.items():
        if entry.get("source") != "config" or entry.get("ssh_host") in explicit_ssh_aliases:
            continue
        pref = f"{alias.lower()}-"
        matches = [a for a in ssh_cfg_aliases if a.lower().startswith(pref)]
        if matches:
            entry["ssh_host"] = matches[0]
            fb = list(entry.get("fallback_hosts") or [])
            for extra in (*matches[1:], alias):
                if extra != entry["ssh_host"] and extra not in fb:
                    fb.append(extra)
            entry["fallback_hosts"] = fb

    for alias, entry in by_alias.items():
        extras = (entry.get("ssh_host", ""), entry.get("hostname", ""), *(entry.get("fallback_hosts") or ()))
        entry["is_self"] = is_self_target(alias, cfg, extra_targets=extras)

    return list(by_alias.values())


def _base_ssh_args(settings: dict[str, Any], *, connect_timeout_s: int, no_stdin: bool) -> list[str]:
    args = ["ssh"]
    if no_stdin:
        args.append("-n")
    args.extend(
        [
            "-o", "BatchMode=yes",
            "-o", f"ConnectTimeout={connect_timeout_s}",
            "-o", f"ServerAliveInterval={settings['alive_interval_s']}",
            "-o", f"ServerAliveCountMax={settings['alive_count_max']}",
            "-o", "ConnectionAttempts=1",
        ]
    )
    return args


def _drain_killed(proc: subprocess.Popen[Any]) -> None:
    try:
        proc.kill()
    except OSError:
        return
    try:
        proc.communicate(timeout=2)
    except (OSError, subprocess.TimeoutExpired):
        return


def _run_native_ssh(
    target: str,
    command: str,
    *,
    timeout_s: int,
    connect_timeout_s: int,
    settings: dict[str, Any],
) -> dict[str, Any]:
    cmd = [*_base_ssh_args(settings, connect_timeout_s=connect_timeout_s, no_stdin=True), target, command]
    try:
        proc = subprocess.Popen(
            cmd,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
    except OSError as exc:
        return {
            "ok": False,
            "target": target,
            "transport": "ssh",
            "exit_code": 127,
            "transport_error": True,
            "error": str(exc),
        }
    try:
        stdout, stderr = proc.communicate(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        _drain_killed(proc)
        return {
            "ok": False,
            "target": target,
            "transport": "ssh",
            "exit_code": 124,
            "transport_error": True,
            "error": f"SSH command timed out after {timeout_s}s",
        }
    out = (stdout or "") + (f"\n[stderr]\n{stderr}" if stderr else "")
    code = int(proc.returncode)
    res: dict[str, Any] = {
        "ok": code == 0,
        "target": target,
        "transport": "ssh",
        "exit_code": code,
        "transport_error": code == 255,
        "output": out.strip(),
    }
    if code == 255:
        res["error"] = out.strip() or f"SSH connection failed to '{target}'"
    return res


def _run_mcphub_exec(mcphub_tool: str, command: str, *, timeout_s: int) -> dict[str, Any]:
    res = call_mcphub_tool(
        mcphub_tool,
        {"command": command, "timeout_seconds": timeout_s},
        timeout_s=timeout_s + 5,
    )
    if not res.get("ok"):
        return {
            "ok": False,
            "target": mcphub_tool,
            "transport": f"mcphub:{mcphub_tool}",
            "exit_code": 125,
            "transport_error": True,
            "error": str(res.get("error") or "MCPHub exec failed"),
        }
    payload = res.get("result")
    parsed: Any = payload
    if isinstance(payload, dict):
        if isinstance(payload.get("structuredContent"), dict):
            parsed = payload["structuredContent"]
        elif isinstance(payload.get("content"), list) and payload["content"]:
            first = payload["content"][0]
            if isinstance(first, dict) and isinstance(first.get("text"), str):
                txt = first["text"].strip()
                try:
                    parsed = json.loads(txt)
                except json.JSONDecodeError:
                    parsed = {"output": txt}
    if isinstance(parsed, dict):
        exit_code = int(parsed.get("exit_code", parsed.get("returncode", 0 if parsed.get("ok", True) else 1)))
        stdout = str(parsed.get("stdout") or "")
        stderr = str(parsed.get("stderr") or "")
        out = str(parsed.get("output") or (stdout + (f"\n[stderr]\n{stderr}" if stderr else ""))).strip()
        return {
            "ok": exit_code == 0,
            "target": mcphub_tool,
            "transport": f"mcphub:{mcphub_tool}",
            "exit_code": exit_code,
            "transport_error": False,
            "output": out,
        }
    return {
        "ok": True,
        "target": mcphub_tool,
        "transport": f"mcphub:{mcphub_tool}",
        "exit_code": 0,
        "transport_error": False,
        "output": str(parsed).strip(),
    }


def _target_chain(meta: dict[str, Any], host: str) -> list[str]:
    chain: list[str] = []
    for cand in [str(meta.get("ssh_host") or host).strip(), *_clean_str_list(meta.get("fallback_hosts"))]:
        if cand and cand not in chain:
            chain.append(cand)
    return chain or [host]


def _public_result(host: str, raw: dict[str, Any], attempts: int) -> dict[str, Any]:
    out = {k: v for k, v in raw.items() if k != "transport_error"}
    out["host"] = host
    out["attempts"] = attempts
    return out


def ssh_exec(
    host: str,
    command: str,
    *,
    timeout_s: int | None = None,
    connect_timeout_s: int | None = None,
    retries: int | None = None,
    approved: bool = False,
) -> dict[str, Any]:
    """Execute a command with anti-hang SSH timeouts, retries, fallback hosts, and MCPHub failover."""
    cfg = load_config()
    settings = get_ssh_settings(cfg)
    eff_timeout = _clamp_int(timeout_s, settings["default_timeout_s"], 5, 600) if timeout_s is not None else settings["default_timeout_s"]
    eff_connect = _clamp_int(connect_timeout_s, settings["connect_timeout_s"], 2, 30) if connect_timeout_s is not None else settings["connect_timeout_s"]
    eff_retries = _clamp_int(retries, settings["retries"], 1, 5) if retries is not None else settings["retries"]

    hosts = {h["alias"]: h for h in discover_ssh_hosts()}
    meta = hosts.get(host, {"alias": host, "ssh_host": host, "fallback_hosts": [], "mcphub_tool": "", "require_approval": False})
    if meta.get("require_approval") and not approved:
        return {
            "ok": False,
            "host": host,
            "exit_code": 126,
            "attempts": 0,
            "error": f"Host '{host}' requires explicit user approval before remote execution.",
        }

    if meta.get("is_self") or is_self_target(host, cfg):
        try:
            proc = subprocess.run(
                ["bash", "-lc", command],
                capture_output=True,
                text=True,
                timeout=eff_timeout,
                check=False,
            )
            out = (proc.stdout or "") + (f"\n[stderr]\n{proc.stderr}" if proc.stderr else "")
            return {
                "ok": int(proc.returncode) == 0,
                "host": host,
                "target": "local",
                "transport": "local-self",
                "exit_code": int(proc.returncode),
                "attempts": 1,
                "output": out.strip(),
            }
        except subprocess.TimeoutExpired:
            return {
                "ok": False,
                "host": host,
                "target": "local",
                "transport": "local-self",
                "exit_code": 124,
                "attempts": 1,
                "error": f"Local self-exec timed out after {eff_timeout}s",
            }

    mcphub_tool = str(meta.get("mcphub_tool") or "").strip()
    prefer = str(cfg.get("modules", {}).get("fleet", {}).get("prefer_transport") or "mcphub-first").strip().lower()
    targets = _target_chain(meta, host)
    attempts = 0
    last_res: dict[str, Any] = {"ok": False, "exit_code": 255, "transport": "ssh", "error": "No transport attempted"}

    if prefer == "mcphub-first" and mcphub_tool:
        attempts += 1
        last_res = _run_mcphub_exec(mcphub_tool, command, timeout_s=eff_timeout)
        if not last_res.get("transport_error"):
            return _public_result(host, last_res, attempts)
        log_event("warning", "ssh", f"MCPHub exec failed for '{host}', falling back to SSH: {last_res.get('error', '')[:160]}")

    for target in targets:
        for attempt in range(1, eff_retries + 1):
            attempts += 1
            last_res = _run_native_ssh(target, command, timeout_s=eff_timeout, connect_timeout_s=eff_connect, settings=settings)
            if not last_res.get("transport_error"):
                return _public_result(host, last_res, attempts)
            if attempt < eff_retries and settings["retry_backoff_s"] > 0:
                time.sleep(settings["retry_backoff_s"] * attempt)
        if target != targets[-1]:
            log_event("warning", "ssh", f"SSH target '{target}' failed for '{host}', trying fallback host.")

    if prefer != "mcphub-first" and mcphub_tool:
        log_event("warning", "ssh", f"Direct SSH exhausted for '{host}', falling back to MCPHub tool '{mcphub_tool}'.")
        attempts += 1
        last_res = _run_mcphub_exec(mcphub_tool, command, timeout_s=eff_timeout)

    return _public_result(host, last_res, attempts)


def _should_exclude(rel_parts: tuple[str, ...], exclude: tuple[str, ...]) -> bool:
    return any(part in exclude for part in rel_parts)


def ssh_push_dir(
    host: str,
    local_dir: Path,
    remote_dir: str,
    *,
    exclude: tuple[str, ...] = ("__pycache__", ".pytest_cache", ".git"),
    timeout_s: int = 60,
    approved: bool = False,
) -> dict[str, Any]:
    """Stream a local directory atomically as .tar.gz over SSH with anti-hang timeouts."""
    src = Path(local_dir)
    if not src.is_dir():
        return {"ok": False, "host": host, "exit_code": 2, "error": f"Local directory does not exist: {src}"}
    cfg = load_config()
    settings = get_ssh_settings(cfg)
    eff_timeout = _clamp_int(timeout_s, 60, 5, 600)
    hosts = {h["alias"]: h for h in discover_ssh_hosts()}
    meta = hosts.get(host, {"alias": host, "ssh_host": host, "fallback_hosts": [], "require_approval": False})
    if meta.get("require_approval") and not approved:
        return {
            "ok": False,
            "host": host,
            "exit_code": 126,
            "error": f"Host '{host}' requires explicit user approval before remote sync.",
        }

    buf = io.BytesIO()
    file_count = 0
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        for item in sorted(src.rglob("*")):
            rel = item.relative_to(src)
            if _should_exclude(rel.parts, exclude):
                continue
            tf.add(item, arcname=rel.as_posix(), recursive=False)
            if item.is_file():
                file_count += 1
    payload = buf.getvalue()
    remote_cmd = f"mkdir -p {shlex.quote(remote_dir)} && tar -xzf - -C {shlex.quote(remote_dir)}"
    targets = _target_chain(meta, host)
    attempts = 0
    last_err = "No SSH target attempted"

    for target in targets:
        attempts += 1
        cmd = [*_base_ssh_args(settings, connect_timeout_s=settings["connect_timeout_s"], no_stdin=False), target, remote_cmd]
        try:
            proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            _out_b, err_b = proc.communicate(input=payload, timeout=eff_timeout)
        except subprocess.TimeoutExpired:
            _drain_killed(proc)
            last_err = f"SSH tar sync timed out after {eff_timeout}s"
            continue
        except OSError as exc:
            last_err = str(exc)
            continue
        if proc.returncode == 0:
            return {
                "ok": True,
                "host": host,
                "target": target,
                "transport": "ssh-tar",
                "exit_code": 0,
                "attempts": attempts,
                "files": file_count,
                "bytes": len(payload),
                "remote_dir": remote_dir,
            }
        err_txt = (err_b or b"").decode("utf-8", errors="replace").strip()
        last_err = err_txt or f"tar sync failed with exit code {proc.returncode}"
        if proc.returncode != 255:
            return {
                "ok": False,
                "host": host,
                "target": target,
                "transport": "ssh-tar",
                "exit_code": int(proc.returncode),
                "attempts": attempts,
                "error": last_err,
            }

    return {"ok": False, "host": host, "transport": "ssh-tar", "exit_code": 255, "attempts": attempts, "error": last_err}
