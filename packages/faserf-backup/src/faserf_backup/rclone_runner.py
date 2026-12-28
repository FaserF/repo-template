"""Subprocess wrapper supporting distinct rclone binaries per remote."""

from __future__ import annotations

import json
import subprocess
import time
from pathlib import Path

from faserf_backup.config import RemoteConfig
from faserf_backup.selector import RemoteEntry

_TRANSIENT_MARKERS = ("flood_wait", "429", "too many requests", "rate limit", "temporarily unavailable")


class RcloneError(RuntimeError):
    """Raised when an rclone command fails after retries."""


class RcloneRunner:
    """Executes rclone operations against a single configured remote."""

    def __init__(self, remote: RemoteConfig) -> None:
        self.remote = remote

    def _base_flags(self, *, include_transfers: bool = False) -> list[str]:
        flags = ["--config", self.remote.config_path]
        if include_transfers:
            flags.extend(["--transfers", str(self.remote.transfers), "--checkers", str(self.remote.checkers)])
        if self.remote.tpslimit > 0:
            flags.extend(["--tpslimit", str(self.remote.tpslimit)])
        if self.remote.tpslimit_burst > 0:
            flags.extend(["--tpslimit-burst", str(self.remote.tpslimit_burst)])
        if self.remote.bwlimit:
            flags.extend(["--bwlimit", self.remote.bwlimit])
        flags.extend(self.remote.extra_flags)
        return flags

    def _run(
        self,
        args: list[str],
        *,
        include_transfers: bool = False,
        allow_not_found: bool = False,
        timeout_s: int = 3600,
    ) -> subprocess.CompletedProcess[str]:
        cmd = [self.remote.binary, *args, *self._base_flags(include_transfers=include_transfers)]
        last_err = ""
        for attempt in range(1, self.remote.retries + 1):
            proc = subprocess.run(
                cmd,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=timeout_s,
                check=False,
            )
            if proc.returncode == 0:
                return proc
            stderr_lower = proc.stderr.lower()
            if allow_not_found and (
                proc.returncode == 3
                or "directory not found" in stderr_lower
                or "object not found" in stderr_lower
                or "doesn't exist" in stderr_lower
            ):
                return proc
            last_err = (proc.stderr or proc.stdout).strip()
            transient = any(marker in stderr_lower for marker in _TRANSIENT_MARKERS)
            if attempt < self.remote.retries and (transient or proc.returncode != 0):
                delay = min(60, 2**attempt)
                time.sleep(delay)
                continue
            break
        raise RcloneError(f"rclone ({self.remote.name}) failed: {' '.join(args)} :: {last_err[:600]}")

    def lsjson(
        self,
        subpath: str = "",
        *,
        recursive: bool = False,
        dirs_only: bool = False,
        files_only: bool = False,
    ) -> list[RemoteEntry]:
        args = ["lsjson", self.remote.target(subpath)]
        if recursive:
            args.append("--recursive")
        if dirs_only:
            args.append("--dirs-only")
        if files_only:
            args.append("--files-only")
        proc = self._run(args, allow_not_found=True, timeout_s=300)
        if proc.returncode != 0:
            return []
        payload = proc.stdout.strip()
        if not payload:
            return []
        raw_items = json.loads(payload)
        if not isinstance(raw_items, list):
            return []
        entries: list[RemoteEntry] = []
        for item in raw_items:
            if not isinstance(item, dict):
                continue
            entries.append(
                RemoteEntry(
                    path=str(item.get("Path", "")),
                    name=str(item.get("Name", "")),
                    size=int(item.get("Size", 0) or 0),
                    mod_time=str(item.get("ModTime", "")),
                    is_dir=bool(item.get("IsDir", False)),
                )
            )
        return entries

    def copy_file_to_local(self, remote_subpath: str, local_dir: Path) -> None:
        local_dir.mkdir(parents=True, exist_ok=True)
        self._run(["copy", self.remote.target(remote_subpath), str(local_dir)], include_transfers=True)

    def copy_dir_to_local(self, remote_subpath: str, local_dir: Path) -> None:
        local_dir.mkdir(parents=True, exist_ok=True)
        self._run(["copy", self.remote.target(remote_subpath), str(local_dir)], include_transfers=True)

    def copy_local_file_to_remote(self, local_file: Path, remote_dir: str) -> None:
        self._run(
            ["copyto", str(local_file), self.remote.target(f"{remote_dir}/{local_file.name}")],
            include_transfers=True,
        )

    def copy_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None:
        self._run(["copy", str(local_dir), self.remote.target(remote_dir)], include_transfers=True)

    def sync_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None:
        self._run(["sync", str(local_dir), self.remote.target(remote_dir)], include_transfers=True)

    def delete_file(self, remote_subpath: str) -> None:
        self._run(["deletefile", self.remote.target(remote_subpath)], timeout_s=300)

    def purge_dir(self, remote_subpath: str) -> None:
        self._run(["purge", self.remote.target(remote_subpath)], timeout_s=300)

    def mkdir(self, remote_subpath: str) -> None:
        self._run(["mkdir", self.remote.target(remote_subpath)], timeout_s=120)
