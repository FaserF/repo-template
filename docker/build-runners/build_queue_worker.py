"""Worker pool and Docker runner execution for FaserF Build Queue Daemon.

Runs one FIFO worker thread per runner type (`android`, `jellyfin`) so at most
one Android build and one Jellyfin build execute concurrently.
"""

from __future__ import annotations

import os
import queue
import re
import shutil
import subprocess
import threading
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

RUNNER_SPECS: dict[str, dict[str, Any]] = {
    "android": {
        "image": os.environ.get("ANDROID_BUILDER_IMAGE", "faserf/builder-android:latest"),
        "cpus": os.environ.get("ANDROID_BUILDER_CPUS", "2.5"),
        "memory": os.environ.get("ANDROID_BUILDER_MEMORY", "4g"),
        "artifact_globs": ("*.apk", "*.aab"),
    },
    "jellyfin": {
        "image": os.environ.get("JELLYFIN_BUILDER_IMAGE", "faserf/builder-jellyfin:latest"),
        "cpus": os.environ.get("JELLYFIN_BUILDER_CPUS", "2.0"),
        "memory": os.environ.get("JELLYFIN_BUILDER_MEMORY", "2g"),
        "artifact_globs": ("*.zip", "*.dll"),
    },
}

DEFAULT_TIMEOUT_S = int(os.environ.get("BUILD_DEFAULT_TIMEOUT_S", "1200"))
MAX_TIMEOUT_S = int(os.environ.get("BUILD_MAX_TIMEOUT_S", "3600"))
ARTIFACT_TTL_HOURS = float(os.environ.get("ARTIFACT_TTL_HOURS", "24"))
DATA_DIR = Path(os.environ.get("QUEUE_DATA_DIR", "/data"))
HOST_DATA_DIR = os.environ.get("HOST_DATA_DIR", "/opt/docker/data/build-runners").rstrip("/")
HOST_GITHUB_DIR = os.environ.get("HOST_GITHUB_DIR", "/opt/docker/data/antigravity/dell/workspaces").rstrip("/")
CONTAINER_GITHUB_PREFIX = os.environ.get("CONTAINER_GITHUB_PREFIX", "/root/GitHub").rstrip("/")
HOST_ANDROID_SDK = os.environ.get("HOST_ANDROID_SDK", "/opt/docker/data/github-runners/android-sdk")
HOST_GRADLE_CACHE = os.environ.get("HOST_GRADLE_CACHE", "/opt/docker/data/github-runners/gradle-cache")
HOST_NUGET_CACHE = os.environ.get("HOST_NUGET_CACHE", "/opt/docker/data/github-runners/nuget-cache")

_SAFE_ENV_KEY_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
_SKIP_ARTIFACT_PARTS = frozenset({".git", ".gradle", "obj", "node_modules", "intermediates", "tmp"})


@dataclass
class BuildJob:
    job_id: str
    runner_type: str
    command: str
    workspace_path: str = ""
    git_url: str = ""
    git_ref: str = ""
    patch: str = ""
    env: dict[str, str] = field(default_factory=dict)
    timeout_s: int = DEFAULT_TIMEOUT_S
    status: str = "queued"
    exit_code: int | None = None
    error: str = ""
    created_at: float = field(default_factory=time.time)
    started_at: float | None = None
    finished_at: float | None = None
    artifacts: list[str] = field(default_factory=list)
    cancelled: bool = False

    def to_dict(self, *, queue_position: int = 0, log_tail: list[str] | None = None) -> dict[str, Any]:
        dur = None
        if self.started_at is not None:
            end = self.finished_at if self.finished_at is not None else time.time()
            dur = round(max(0.0, end - self.started_at), 2)
        payload: dict[str, Any] = {
            "job_id": self.job_id,
            "runner_type": self.runner_type,
            "command": self.command,
            "status": self.status,
            "queue_position": queue_position,
            "exit_code": self.exit_code,
            "error": self.error,
            "created_at": self.created_at,
            "started_at": self.started_at,
            "finished_at": self.finished_at,
            "duration_s": dur,
            "artifacts": list(self.artifacts),
        }
        if log_tail is not None:
            payload["log_tail"] = log_tail
        return payload


class BuildQueueManager:
    """Thread-safe FIFO build queue with per-type concurrency = 1."""

    def __init__(self, data_dir: Path = DATA_DIR) -> None:
        self.data_dir = Path(data_dir)
        self.logs_dir = self.data_dir / "logs"
        self.artifacts_dir = self.data_dir / "artifacts"
        self.workspaces_dir = self.data_dir / "workspaces"
        for d in (self.logs_dir, self.artifacts_dir, self.workspaces_dir):
            d.mkdir(parents=True, exist_ok=True)

        self._lock = threading.Lock()
        self._jobs: dict[str, BuildJob] = {}
        self._queues: dict[str, queue.Queue[str]] = {rt: queue.Queue() for rt in RUNNER_SPECS}
        self._pending_order: dict[str, list[str]] = {rt: [] for rt in RUNNER_SPECS}
        self._active: dict[str, str | None] = {rt: None for rt in RUNNER_SPECS}
        self._procs: dict[str, subprocess.Popen[bytes]] = {}
        self._stop_event = threading.Event()
        self._workers: list[threading.Thread] = []

    def start(self) -> None:
        for rt in RUNNER_SPECS:
            t = threading.Thread(target=self._worker_loop, args=(rt,), name=f"worker-{rt}", daemon=True)
            t.start()
            self._workers.append(t)
        janitor = threading.Thread(target=self._janitor_loop, name="build-janitor", daemon=True)
        janitor.start()
        self._workers.append(janitor)

    def stop(self) -> None:
        self._stop_event.set()
        for rt in RUNNER_SPECS:
            self._queues[rt].put("")

    def health_snapshot(self) -> dict[str, Any]:
        with self._lock:
            active = {rt: jid for rt, jid in self._active.items() if jid is not None}
            queued = {rt: len(order) for rt, order in self._pending_order.items()}
        disk = shutil.disk_usage(self.data_dir)
        return {
            "status": "ok",
            "runners": list(RUNNER_SPECS.keys()),
            "concurrency": {rt: 1 for rt in RUNNER_SPECS},
            "active": active,
            "queued": queued,
            "disk_free_mb": int(disk.free // (1024 * 1024)),
        }

    def submit(self, payload: dict[str, Any]) -> BuildJob:
        runner_type = str(payload.get("runner_type") or "").strip().lower()
        if runner_type not in RUNNER_SPECS:
            raise ValueError(f"Unsupported runner_type '{runner_type}'. Expected one of {sorted(RUNNER_SPECS)}")
        command = str(payload.get("command") or "").strip()
        if not command:
            raise ValueError("'command' is required")
        workspace_path = str(payload.get("workspace_path") or "").strip()
        git_url = str(payload.get("git_url") or "").strip()
        if not workspace_path and not git_url:
            raise ValueError("Either 'workspace_path' or 'git_url' is required")
        if git_url and not (git_url.startswith("https://") or git_url.startswith("http://") or git_url.startswith("git@")):
            raise ValueError("'git_url' must use https://, http://, or git@")

        raw_timeout = int(payload.get("timeout_s") or DEFAULT_TIMEOUT_S)
        timeout_s = max(30, min(MAX_TIMEOUT_S, raw_timeout))
        raw_env = payload.get("env") if isinstance(payload.get("env"), dict) else {}
        clean_env = {str(k): str(v) for k, v in raw_env.items() if _SAFE_ENV_KEY_RE.match(str(k))}

        job = BuildJob(
            job_id=uuid.uuid4().hex[:12],
            runner_type=runner_type,
            command=command,
            workspace_path=workspace_path,
            git_url=git_url,
            git_ref=str(payload.get("git_ref") or "").strip(),
            patch=str(payload.get("patch") or ""),
            env=clean_env,
            timeout_s=timeout_s,
        )
        with self._lock:
            self._jobs[job.job_id] = job
            self._pending_order[runner_type].append(job.job_id)
        self._queues[runner_type].put(job.job_id)
        return job

    def get_job(self, job_id: str, *, include_tail: bool = True) -> dict[str, Any] | None:
        with self._lock:
            job = self._jobs.get(job_id)
            if job is None:
                return None
            qpos = 0
            order = self._pending_order.get(job.runner_type, [])
            if job.job_id in order:
                qpos = order.index(job.job_id) + 1
        tail = self._read_log_tail(job_id, 80) if include_tail else None
        return job.to_dict(queue_position=qpos, log_tail=tail)

    def list_jobs(self, limit: int = 50) -> list[dict[str, Any]]:
        with self._lock:
            jobs = sorted(self._jobs.values(), key=lambda j: j.created_at, reverse=True)[: max(1, limit)]
            result = []
            for j in jobs:
                order = self._pending_order.get(j.runner_type, [])
                qpos = order.index(j.job_id) + 1 if j.job_id in order else 0
                result.append(j.to_dict(queue_position=qpos))
            return result

    def read_logs(self, job_id: str) -> str | None:
        log_path = self.logs_dir / f"{job_id}.log"
        if not log_path.is_file():
            with self._lock:
                return "" if job_id in self._jobs else None
        return log_path.read_text(encoding="utf-8", errors="replace")

    def resolve_artifact_path(self, job_id: str, filename: str) -> Path | None:
        safe_name = Path(filename).name
        if not safe_name or safe_name != filename or ".." in filename:
            return None
        art_path = (self.artifacts_dir / job_id / safe_name).resolve()
        expected_root = (self.artifacts_dir / job_id).resolve()
        if art_path.parent != expected_root or not art_path.is_file():
            return None
        return art_path

    def cancel(self, job_id: str) -> dict[str, Any] | None:
        with self._lock:
            job = self._jobs.get(job_id)
            if job is None:
                return None
            job.cancelled = True
            if job.status == "queued":
                job.status = "cancelled"
                job.finished_at = time.time()
                if job_id in self._pending_order[job.runner_type]:
                    self._pending_order[job.runner_type].remove(job_id)
                return job.to_dict()
            proc = self._procs.get(job_id)
        if proc is not None and proc.poll() is None:
            subprocess.run(["docker", "rm", "-f", f"faserf-build-{job_id}"], check=False, capture_output=True)
            try:
                proc.terminate()
            except OSError as exc:
                self._append_log(job_id, f"[queue] terminate warning: {exc}\n")
        return self.get_job(job_id)

    def _read_log_tail(self, job_id: str, max_lines: int) -> list[str]:
        log_path = self.logs_dir / f"{job_id}.log"
        if not log_path.is_file():
            return []
        lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
        return lines[-max_lines:]

    def _append_log(self, job_id: str, text: str) -> None:
        log_path = self.logs_dir / f"{job_id}.log"
        with log_path.open("a", encoding="utf-8") as fh:
            fh.write(text)

    def _map_host_workspace(self, workspace_path: str) -> tuple[str, Path | None]:
        cleaned = workspace_path.rstrip("/")
        if cleaned == CONTAINER_GITHUB_PREFIX or cleaned.startswith(CONTAINER_GITHUB_PREFIX + "/"):
            rel = cleaned[len(CONTAINER_GITHUB_PREFIX):]
            return f"{HOST_GITHUB_DIR}{rel}", Path(cleaned)
        if cleaned.startswith("/root/workspaces/"):
            rel = cleaned[len("/root/workspaces"):]
            return f"{HOST_GITHUB_DIR}{rel}", Path(cleaned)
        if cleaned.startswith("/opt/"):
            return cleaned, None
        raise ValueError(
            f"workspace_path '{workspace_path}' is outside allowed mount prefixes "
            f"({CONTAINER_GITHUB_PREFIX}, /root/workspaces, /opt/)"
        )

    def _prepare_remote_workspace(self, job: BuildJob) -> tuple[str, Path]:
        ws_dir = self.workspaces_dir / job.job_id
        ws_dir.mkdir(parents=True, exist_ok=True)
        host_ws = f"{HOST_DATA_DIR}/workspaces/{job.job_id}"
        self._append_log(job.job_id, f"[queue] Cloning {job.git_url} (ref={job.git_ref or 'default'})\n")
        clone_cmd = ["git", "clone", "--depth", "1"]
        if job.git_ref and not re.match(r"^[0-9a-f]{40}$", job.git_ref):
            clone_cmd.extend(["--branch", job.git_ref])
        clone_cmd.extend([job.git_url, str(ws_dir)])
        res = subprocess.run(clone_cmd, capture_output=True, text=True, timeout=300, check=False)
        self._append_log(job.job_id, res.stdout + res.stderr)
        if res.returncode != 0:
            raise RuntimeError(f"git clone failed (exit {res.returncode})")
        if job.git_ref and re.match(r"^[0-9a-f]{40}$", job.git_ref):
            co = subprocess.run(["git", "-C", str(ws_dir), "fetch", "--depth", "1", "origin", job.git_ref], capture_output=True, text=True, timeout=180, check=False)
            self._append_log(job.job_id, co.stdout + co.stderr)
            subprocess.run(["git", "-C", str(ws_dir), "checkout", job.git_ref], check=True, capture_output=True)
        if job.patch.strip():
            self._append_log(job.job_id, "[queue] Applying submitted git patch\n")
            patch_res = subprocess.run(["git", "-C", str(ws_dir), "apply", "--whitespace=nowarn", "-"], input=job.patch.encode("utf-8"), capture_output=True, check=False)
            self._append_log(job.job_id, patch_res.stdout.decode("utf-8", "replace") + patch_res.stderr.decode("utf-8", "replace"))
            if patch_res.returncode != 0:
                raise RuntimeError(f"git apply failed (exit {patch_res.returncode})")
        return host_ws, ws_dir

    def _build_docker_cmd(self, job: BuildJob, host_ws: str) -> list[str]:
        spec = RUNNER_SPECS[job.runner_type]
        cmd = [
            "docker", "run", "--rm",
            "--name", f"faserf-build-{job.job_id}",
            "--cpus", str(spec["cpus"]),
            "--memory", str(spec["memory"]),
            "-v", f"{host_ws}:/workspace",
            "-w", "/workspace",
        ]
        if job.runner_type == "android":
            cmd.extend([
                "-v", f"{HOST_ANDROID_SDK}:/opt/android-sdk",
                "-v", f"{HOST_GRADLE_CACHE}:/opt/gradle-cache",
            ])
            sibling_rt = Path(CONTAINER_GITHUB_PREFIX) / "repo-template"
            if (
                job.env.get("SKIP_LOCAL_REPO_TEMPLATE") != "1"
                and (sibling_rt / "android-packages" / "settings.gradle.kts").is_file()
            ):
                host_rt = f"{HOST_GITHUB_DIR}/repo-template"
                cmd.extend([
                    "-v", f"{host_rt}:/repo-template:ro",
                    "-e", "REPO_TEMPLATE_PACKAGES_DIR=/repo-template/android-packages",
                    "-e", "REPO_TEMPLATE_DESKTOP_PACKAGES_DIR=/repo-template/desktop-packages",
                ])
        elif job.runner_type == "jellyfin":
            cmd.extend(["-v", f"{HOST_NUGET_CACHE}:/opt/nuget-cache"])
        for auth_key in ("GITHUB_ACTOR", "GITHUB_TOKEN", "PACKAGES_READ_TOKEN"):
            if auth_key not in job.env:
                auth_val = os.environ.get(auth_key, "").strip()
                if auth_val:
                    cmd.extend(["-e", f"{auth_key}={auth_val}"])
        for k, v in job.env.items():
            cmd.extend(["-e", f"{k}={v}"])
        cmd.extend([spec["image"], "bash", "-lc", job.command])
        return cmd

    def _collect_artifacts(self, job: BuildJob, scan_dir: Path | None) -> list[str]:
        if scan_dir is None or not scan_dir.is_dir():
            return []
        out_dir = self.artifacts_dir / job.job_id
        globs = RUNNER_SPECS[job.runner_type]["artifact_globs"]
        collected: list[str] = []
        seen_names: set[str] = set()
        for pattern in globs:
            for path in scan_dir.rglob(pattern):
                if not path.is_file():
                    continue
                if any(part in _SKIP_ARTIFACT_PARTS for part in path.parts):
                    continue
                if job.runner_type == "jellyfin" and path.suffix == ".dll":
                    if "Release" not in path.parts or "bin" not in path.parts:
                        continue
                out_dir.mkdir(parents=True, exist_ok=True)
                dest_name = path.name
                if dest_name in seen_names:
                    dest_name = f"{path.parent.name}-{path.name}"
                seen_names.add(dest_name)
                shutil.copy2(path, out_dir / dest_name)
                collected.append(dest_name)
        return sorted(collected)

    def _execute_job(self, job: BuildJob) -> None:
        is_remote = bool(job.git_url)
        cleanup_ws: Path | None = None
        local_scan: Path | None = None
        try:
            if is_remote:
                host_ws, cleanup_ws = self._prepare_remote_workspace(job)
                local_scan = cleanup_ws
            else:
                host_ws, local_scan = self._map_host_workspace(job.workspace_path)
            docker_cmd = self._build_docker_cmd(job, host_ws)
            self._append_log(job.job_id, f"[queue] Starting {job.runner_type} build: {job.command}\n")
            log_path = self.logs_dir / f"{job.job_id}.log"
            with log_path.open("ab") as fh:
                proc = subprocess.Popen(docker_cmd, stdout=fh, stderr=subprocess.STDOUT)
                with self._lock:
                    self._procs[job.job_id] = proc
                try:
                    rc = proc.wait(timeout=job.timeout_s)
                except subprocess.TimeoutExpired:
                    subprocess.run(["docker", "rm", "-f", f"faserf-build-{job.job_id}"], check=False, capture_output=True)
                    proc.kill()
                    proc.wait(timeout=15)
                    raise TimeoutError(f"Build exceeded timeout of {job.timeout_s}s") from None
            job.exit_code = rc
            if job.cancelled:
                job.status = "cancelled"
            elif rc == 0:
                job.status = "succeeded"
                job.artifacts = self._collect_artifacts(job, local_scan)
            else:
                job.status = "failed"
        except Exception as exc:
            job.error = str(exc)
            job.status = "cancelled" if job.cancelled else "failed"
            self._append_log(job.job_id, f"[queue] ERROR: {exc}\n")
        finally:
            with self._lock:
                self._procs.pop(job.job_id, None)
            job.finished_at = time.time()
            if cleanup_ws is not None and cleanup_ws.exists():
                shutil.rmtree(cleanup_ws, ignore_errors=True)

    def _worker_loop(self, runner_type: str) -> None:
        q = self._queues[runner_type]
        while not self._stop_event.is_set():
            job_id = q.get()
            if not job_id or self._stop_event.is_set():
                continue
            with self._lock:
                job = self._jobs.get(job_id)
                if job_id in self._pending_order[runner_type]:
                    self._pending_order[runner_type].remove(job_id)
                if job is None or job.cancelled:
                    continue
                job.status = "running"
                job.started_at = time.time()
                self._active[runner_type] = job_id
            try:
                self._execute_job(job)
            finally:
                with self._lock:
                    self._active[runner_type] = None

    def _janitor_loop(self) -> None:
        while not self._stop_event.wait(1800):
            self.prune_expired()

    def prune_expired(self, ttl_hours: float = ARTIFACT_TTL_HOURS) -> int:
        cutoff = time.time() - max(0.01, ttl_hours) * 3600
        removed = 0
        with self._lock:
            stale_ids = [
                jid for jid, job in self._jobs.items()
                if job.finished_at is not None and job.finished_at < cutoff
            ]
            for jid in stale_ids:
                self._jobs.pop(jid, None)
        for jid in stale_ids:
            (self.logs_dir / f"{jid}.log").unlink(missing_ok=True)
            art_dir = self.artifacts_dir / jid
            if art_dir.exists():
                shutil.rmtree(art_dir, ignore_errors=True)
            removed += 1
        return removed
