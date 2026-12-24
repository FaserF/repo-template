"""Unified direct SSH and host discovery helper (works alongside MCPHub)."""

from __future__ import annotations

import logging
import re
import subprocess
from pathlib import Path
from typing import Any

from config_store import load_config

logger = logging.getLogger("faserf_agy_suite.ssh")

_HOST_RE = re.compile(r"^\s*Host\s+(.+)$", re.I)
_HOSTNAME_RE = re.compile(r"^\s*HostName\s+(\S+)", re.I)
_USER_RE = re.compile(r"^\s*User\s+(\S+)", re.I)


def discover_ssh_hosts(*, include_ssh_config: bool = True) -> list[dict[str, Any]]:
    """Return merged SSH host list from config.json and ~/.ssh/config."""
    cfg = load_config()
    by_alias: dict[str, dict[str, Any]] = {}
    for entry in cfg.get("ssh", {}).get("hosts") or []:
        if not isinstance(entry, dict) or not entry.get("alias"):
            continue
        alias = str(entry["alias"]).strip()
        by_alias[alias] = {
            "alias": alias,
            "ssh_host": str(entry.get("ssh_host") or alias).strip(),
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
                    by_alias[a] = {
                        "alias": a,
                        "ssh_host": a,
                        "hostname": hostname,
                        "user": user,
                        "mcphub_tool": "",
                        "role": "ssh-config",
                        "require_approval": any(w in a.lower() for w in ("gaming", "pc", "workstation")),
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

    return list(by_alias.values())


def ssh_exec(
    host: str,
    command: str,
    *,
    timeout_s: int = 45,
    approved: bool = False,
) -> dict[str, Any]:
    """Execute a command over native SSH with batch-mode safety."""
    hosts = {h["alias"]: h for h in discover_ssh_hosts()}
    meta = hosts.get(host, {"alias": host, "ssh_host": host, "require_approval": False})
    if meta.get("require_approval") and not approved:
        return {
            "ok": False,
            "host": host,
            "exit_code": 126,
            "error": f"Host '{host}' requires explicit user approval before remote execution.",
        }
    target = str(meta.get("ssh_host") or host)
    cmd = [
        "ssh",
        "-o",
        "BatchMode=yes",
        "-o",
        "ConnectTimeout=10",
        target,
        command,
    ]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s, check=False)
        out = (proc.stdout or "") + (f"\n[stderr]\n{proc.stderr}" if proc.stderr else "")
        return {
            "ok": proc.returncode == 0,
            "host": host,
            "target": target,
            "transport": "ssh",
            "exit_code": proc.returncode,
            "output": out.strip(),
        }
    except subprocess.TimeoutExpired:
        return {"ok": False, "host": host, "exit_code": 124, "error": f"SSH command timed out after {timeout_s}s"}
    except OSError as exc:
        return {"ok": False, "host": host, "exit_code": 127, "error": str(exc)}
