"""Client for FaserF Build Queue HTTP Daemon (Android / Gradle & Jellyfin / .NET).

Self-host aware: on the Dell worker node, passes the local workspace path
directly for in-place builds; on remote nodes, sends ``git_url``, ``git_ref``,
and any uncommitted ``git diff HEAD`` patch so builds run against the same code.
"""

from __future__ import annotations

import json
import os
import subprocess
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from auth_manager import get_service_token
from config_store import load_config
from host_topology import is_self_target


def _load_settings() -> dict[str, Any]:
    cfg = load_config(include_env=True)
    br = cfg.get("modules", {}).get("build_runners", {})
    url = str(os.environ.get("FASERF_BUILD_QUEUE_URL") or br.get("url") or "").strip().rstrip("/")
    token = str(os.environ.get("FASERF_BUILD_QUEUE_TOKEN") or get_service_token("build_runner") or "").strip()
    return {
        "enabled": bool(br.get("enabled", True)),
        "enforce_queue": bool(br.get("enforce_queue", True)),
        "url": url,
        "token": token,
        "timeout_s": int(br.get("timeout_s") or 1200),
        "poll_interval_s": float(br.get("poll_interval_s") or 2.0),
    }


def _http_json(
    method: str,
    url: str,
    *,
    token: str = "",
    payload: dict[str, Any] | None = None,
    timeout_s: float = 30.0,
) -> dict[str, Any]:
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return json.loads(raw) if raw.strip() else {}
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        try:
            err = json.loads(body)
        except ValueError:
            err = {"error": body or str(exc)}
        raise RuntimeError(f"Build queue HTTP {exc.code}: {err.get('error', err)}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"Build queue unreachable ({url}): {exc.reason}") from exc


def _http_text(url: str, *, token: str = "", timeout_s: float = 30.0) -> str:
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    req = urllib.request.Request(url, headers=headers, method="GET")
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:
        return resp.read().decode("utf-8", errors="replace")


def _collect_remote_git_context(cwd: Path) -> tuple[str, str, str]:
    url_res = subprocess.run(
        ["git", "-C", str(cwd), "remote", "get-url", "origin"],
        capture_output=True, text=True, check=False,
    )
    git_url = url_res.stdout.strip()
    if not git_url:
        raise RuntimeError(f"Cannot determine git origin URL for remote build in {cwd}")
    ref_res = subprocess.run(
        ["git", "-C", str(cwd), "rev-parse", "HEAD"],
        capture_output=True, text=True, check=False,
    )
    git_ref = ref_res.stdout.strip()
    diff_res = subprocess.run(
        ["git", "-C", str(cwd), "diff", "HEAD"],
        capture_output=True, text=True, check=False,
    )
    return git_url, git_ref, diff_res.stdout


def health_check() -> dict[str, Any]:
    s = _load_settings()
    if not s["url"]:
        return {"ok": False, "error": "modules.build_runners.url is not configured"}
    try:
        data = _http_json("GET", f"{s['url']}/health", timeout_s=10.0)
        return {"ok": data.get("status") == "ok", "url": s["url"], **data}
    except RuntimeError as exc:
        return {"ok": False, "url": s["url"], "error": str(exc)}


def list_jobs() -> dict[str, Any]:
    s = _load_settings()
    return _http_json("GET", f"{s['url']}/v1/jobs", token=s["token"])


def get_job_status(job_id: str) -> dict[str, Any]:
    s = _load_settings()
    return _http_json("GET", f"{s['url']}/v1/jobs/{job_id}", token=s["token"])


def get_job_logs(job_id: str) -> str:
    s = _load_settings()
    return _http_text(f"{s['url']}/v1/jobs/{job_id}/logs", token=s["token"])


def cancel_job(job_id: str) -> dict[str, Any]:
    s = _load_settings()
    return _http_json("POST", f"{s['url']}/v1/jobs/{job_id}/cancel", token=s["token"])


def download_artifact(job_id: str, filename: str, dest_dir: Path) -> Path:
    s = _load_settings()
    safe_name = Path(filename).name
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = dest_dir / safe_name
    req = urllib.request.Request(
        f"{s['url']}/v1/jobs/{job_id}/artifacts/{safe_name}",
        headers={"Authorization": f"Bearer {s['token']}"},
        method="GET",
    )
    with urllib.request.urlopen(req, timeout=120.0) as resp:
        dest.write_bytes(resp.read())
    return dest


def submit_build(
    runner_type: str,
    command: str,
    *,
    cwd: str = ".",
    env: dict[str, str] | None = None,
    timeout_s: int | None = None,
    force_remote: bool = False,
) -> dict[str, Any]:
    s = _load_settings()
    if not s["url"]:
        raise RuntimeError("modules.build_runners.url is not configured (use suite_cli.py config set modules.build_runners.url <url>)")
    if not s["token"]:
        raise RuntimeError("Build queue token missing (set FASERF_BUILD_QUEUE_TOKEN or suite_cli.py auth set-service build_runner <token>)")

    ws_path = Path(cwd).expanduser().resolve()
    payload: dict[str, Any] = {
        "runner_type": runner_type.strip().lower(),
        "command": command.strip(),
        "timeout_s": int(timeout_s or s["timeout_s"]),
    }
    if env:
        payload["env"] = env

    use_local = (not force_remote) and (
        is_self_target("dell")
        or str(ws_path).startswith("/root/GitHub")
        or str(ws_path).startswith("/root/workspaces")
    )
    if use_local and ws_path.is_dir():
        payload["workspace_path"] = str(ws_path)
    else:
        git_url, git_ref, patch = _collect_remote_git_context(ws_path)
        payload["git_url"] = git_url
        payload["git_ref"] = git_ref
        if patch:
            payload["patch"] = patch

    return _http_json("POST", f"{s['url']}/v1/jobs", token=s["token"], payload=payload, timeout_s=60.0)


def run_and_wait(
    runner_type: str,
    command: str,
    *,
    cwd: str = ".",
    env: dict[str, str] | None = None,
    timeout_s: int | None = None,
    download_dir: str = "",
) -> dict[str, Any]:
    s = _load_settings()
    eff_timeout = int(timeout_s or s["timeout_s"])
    poll_s = max(0.5, float(s["poll_interval_s"]))
    job = submit_build(runner_type, command, cwd=cwd, env=env, timeout_s=eff_timeout)
    job_id = str(job["job_id"])
    deadline = time.time() + eff_timeout + 120
    while time.time() < deadline:
        state = get_job_status(job_id)
        if state.get("status") in ("succeeded", "failed", "cancelled"):
            if download_dir and state.get("artifacts"):
                dest = Path(download_dir).expanduser().resolve()
                state["downloaded"] = [str(download_artifact(job_id, name, dest)) for name in state["artifacts"]]
            return state
        time.sleep(poll_s)
    cancel_job(job_id)
    raise TimeoutError(f"Timed out waiting for build job {job_id}")
