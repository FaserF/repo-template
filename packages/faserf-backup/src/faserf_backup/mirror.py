"""Upload-before-prune dual-replica backup mirror engine."""

from __future__ import annotations

import json
import shutil
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any, Protocol

from faserf_backup.config import BackupManifest, ProductSpec
from faserf_backup.selector import (
    RemoteEntry,
    SelectedArtifact,
    artifact_fingerprint,
    select_latest,
)


class RemoteOps(Protocol):
    """Protocol implemented by RcloneRunner and test fakes."""

    def lsjson(
        self,
        subpath: str = "",
        *,
        recursive: bool = False,
        dirs_only: bool = False,
        files_only: bool = False,
    ) -> list[RemoteEntry]: ...

    def copy_file_to_local(self, remote_subpath: str, local_dir: Path) -> None: ...
    def copy_dir_to_local(self, remote_subpath: str, local_dir: Path) -> None: ...
    def copy_local_file_to_remote(self, local_file: Path, remote_dir: str) -> None: ...
    def copy_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None: ...
    def sync_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None: ...
    def delete_file(self, remote_subpath: str) -> None: ...
    def purge_dir(self, remote_subpath: str) -> None: ...


@dataclass(frozen=True, slots=True)
class ProductStatus:
    """Comparison snapshot between primary and secondary for one product."""

    name: str
    mode: str
    primary_latest: str
    secondary_count: int
    secondary_items: tuple[str, ...]
    synced: bool


@dataclass(frozen=True, slots=True)
class MirrorResult:
    """Outcome of mirroring one product."""

    name: str
    status: str
    artifact: str
    bytes_transferred: int
    pruned_count: int
    detail: str = ""

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def _load_state(path: Path) -> dict[str, dict[str, Any]]:
    if not path.is_file():
        return {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return raw if isinstance(raw, dict) else {}


def _save_state(path: Path, state: dict[str, dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.tmp")
    tmp.write_text(json.dumps(state, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    tmp.replace(path)


def _dir_size_bytes(directory: Path) -> int:
    return sum(p.stat().st_size for p in directory.rglob("*") if p.is_file())


def _secondary_top_level(entries: list[RemoteEntry], spec: ProductSpec) -> list[RemoteEntry]:
    if spec.mode == "dated_dir":
        return [e for e in entries if e.is_dir]
    return [e for e in entries if not e.is_dir]


def _allowed_secondary_names(artifact: SelectedArtifact, spec: ProductSpec) -> set[str]:
    if spec.mode == "snapshot_dir":
        return set(artifact.entry_names)
    return {entry.name for entry in artifact.entries}


class MirrorEngine:
    """Mirrors strictly the newest N (default 1) backups per product to secondary."""

    def __init__(
        self,
        manifest: BackupManifest,
        primary: RemoteOps,
        secondary: RemoteOps,
    ) -> None:
        self.manifest = manifest
        self.primary = primary
        self.secondary = secondary

    def _check_free_space(self, required_bytes: int) -> None:
        probe = self.manifest.staging_dir
        while not probe.exists() and probe != probe.parent:
            probe = probe.parent
        free_bytes = shutil.disk_usage(probe).free
        needed = max(0, required_bytes) + self.manifest.min_free_bytes
        if free_bytes < needed:
            free_gb = free_bytes / (1024**3)
            need_gb = needed / (1024**3)
            raise OSError(f"Insufficient staging disk space: {free_gb:.2f} GiB free < {need_gb:.2f} GiB needed")

    def _list_primary(self, spec: ProductSpec) -> list[RemoteEntry]:
        if spec.mode == "snapshot_dir":
            return self.primary.lsjson(spec.source_subpath, recursive=True)
        return self.primary.lsjson(spec.source_subpath)

    def _list_secondary(self, spec: ProductSpec) -> list[RemoteEntry]:
        if spec.mode == "snapshot_dir":
            return self.secondary.lsjson(spec.target_subpath, recursive=True)
        return self.secondary.lsjson(spec.target_subpath)

    def _secondary_matches_count(self, sec_entries: list[RemoteEntry], spec: ProductSpec, artifact: SelectedArtifact) -> bool:
        if spec.mode == "snapshot_dir":
            sec_names = {e.path for e in sec_entries if not e.is_dir}
            prim_names = {e.path for e in artifact.entries if not e.is_dir}
            return sec_names == prim_names
        if spec.mode == "dated_dir":
            dirs = [e.name for e in sec_entries if e.is_dir]
            return dirs == [artifact.primary_name]
        expected = {e.name for e in artifact.entries}
        actual_files = {e.name for e in sec_entries if not e.is_dir}
        return actual_files == expected

    def _verify_secondary_upload(self, spec: ProductSpec, artifact: SelectedArtifact, staged_bytes: int) -> None:
        sec_entries = self._list_secondary(spec)
        if spec.mode == "dated_dir":
            sec_dirs = {e.name for e in sec_entries if e.is_dir}
            if artifact.primary_name not in sec_dirs:
                raise RuntimeError(f"Verification failed: directory {artifact.primary_name!r} missing on secondary")
            remote_files = self.secondary.lsjson(f"{spec.target_subpath}/{artifact.primary_name}", recursive=True)
            remote_bytes = sum(max(0, e.size) for e in remote_files if not e.is_dir)
            if not remote_files or (staged_bytes > 0 and remote_bytes != staged_bytes):
                raise RuntimeError(
                    f"Verification failed for {spec.name}/{artifact.primary_name}: "
                    f"remote_bytes={remote_bytes} != staged_bytes={staged_bytes}"
                )
            return

        if spec.mode == "snapshot_dir":
            remote_map = {e.path: e.size for e in sec_entries if not e.is_dir}
            for entry in artifact.entries:
                if entry.path not in remote_map:
                    raise RuntimeError(f"Verification failed: snapshot file {entry.path!r} missing on secondary")
            return

        remote_map = {e.name: e.size for e in sec_entries if not e.is_dir}
        for entry in artifact.entries:
            if entry.name not in remote_map:
                raise RuntimeError(f"Verification failed: file {entry.name!r} missing on secondary")
            if entry.size >= 0 and remote_map[entry.name] != entry.size:
                raise RuntimeError(
                    f"Verification failed for {entry.name}: remote={remote_map[entry.name]} != primary={entry.size}"
                )

    def _prune_secondary(self, spec: ProductSpec, artifact: SelectedArtifact) -> int:
        if spec.mode == "snapshot_dir":
            return 0
        sec_entries = self._list_secondary(spec)
        allowed = _allowed_secondary_names(artifact, spec)
        # Keep the newly verified artifact plus up to (keep_secondary - 1) newest older items.
        candidates = [e for e in _secondary_top_level(sec_entries, spec) if e.name not in allowed]
        if spec.mode == "file_pattern":
            primary_candidates = [e for e in candidates if not any(e.name.endswith(s) for s in spec.sidecar_suffixes)]
            sidecar_candidates = [e for e in candidates if any(e.name.endswith(s) for s in spec.sidecar_suffixes)]
            keep_extra = max(0, spec.keep_secondary - 1)
            primary_candidates.sort(key=lambda e: (e.mod_time, e.name), reverse=True)
            kept_primary_names = {e.name for e in primary_candidates[:keep_extra]}
            to_delete: list[RemoteEntry] = list(primary_candidates[keep_extra:])
            for sc in sidecar_candidates:
                if not any(sc.name == f"{pn}{sfx}" for pn in kept_primary_names for sfx in spec.sidecar_suffixes):
                    to_delete.append(sc)
        else:
            keep_extra = max(0, spec.keep_secondary - 1)
            candidates.sort(key=lambda e: (e.name, e.mod_time), reverse=True)
            to_delete = candidates[keep_extra:]

        pruned = 0
        for item in to_delete:
            target = f"{spec.target_subpath}/{item.name}"
            if item.is_dir:
                self.secondary.purge_dir(target)
            else:
                self.secondary.delete_file(target)
            pruned += 1
        return pruned

    def status(self) -> list[ProductStatus]:
        state = _load_state(self.manifest.state_path)
        statuses: list[ProductStatus] = []
        for spec in self.manifest.products:
            if not spec.enabled:
                continue
            artifact = select_latest(self._list_primary(spec), spec)
            sec_entries = self._list_secondary(spec)
            sec_items = _secondary_top_level(sec_entries, spec)
            if artifact is None:
                statuses.append(
                    ProductStatus(
                        name=spec.name,
                        mode=spec.mode,
                        primary_latest="",
                        secondary_count=len(sec_items),
                        secondary_items=tuple(sorted(e.name for e in sec_items)),
                        synced=False,
                    )
                )
                continue
            fp = artifact_fingerprint(artifact)
            rec = state.get(spec.name, {})
            synced = rec.get("fingerprint") == fp and self._secondary_matches_count(sec_entries, spec, artifact)
            statuses.append(
                ProductStatus(
                    name=spec.name,
                    mode=spec.mode,
                    primary_latest=artifact.primary_name,
                    secondary_count=len(sec_items),
                    secondary_items=tuple(sorted(e.name for e in sec_items)),
                    synced=synced,
                )
            )
        return statuses

    def _mirror_one(
        self,
        spec: ProductSpec,
        state: dict[str, dict[str, Any]],
        *,
        dry_run: bool,
        force: bool,
    ) -> MirrorResult:
        artifact = select_latest(self._list_primary(spec), spec)
        if artifact is None:
            return MirrorResult(spec.name, "missing_primary", "", 0, 0, "no matching primary artifact")

        fp = artifact_fingerprint(artifact)
        sec_entries = self._list_secondary(spec)
        already_current = (
            not force
            and state.get(spec.name, {}).get("fingerprint") == fp
            and self._secondary_matches_count(sec_entries, spec, artifact)
        )
        if already_current:
            return MirrorResult(spec.name, "skipped", artifact.primary_name, 0, 0, "already mirrored & verified")

        if dry_run:
            return MirrorResult(
                spec.name,
                "would_mirror",
                artifact.primary_name,
                artifact.total_bytes,
                0,
                f"entries={','.join(artifact.entry_names)}",
            )

        self._check_free_space(artifact.total_bytes)
        work_dir = self.manifest.staging_dir / spec.name
        if work_dir.exists():
            shutil.rmtree(work_dir)
        work_dir.mkdir(parents=True, exist_ok=True)
        try:
            if spec.mode == "dated_dir":
                local_dir = work_dir / artifact.primary_name
                self.primary.copy_dir_to_local(f"{spec.source_subpath}/{artifact.primary_name}", local_dir)
                staged_bytes = _dir_size_bytes(local_dir)
                self.secondary.copy_local_dir_to_remote(local_dir, f"{spec.target_subpath}/{artifact.primary_name}")
            elif spec.mode == "snapshot_dir":
                self.primary.copy_dir_to_local(spec.source_subpath, work_dir)
                staged_bytes = _dir_size_bytes(work_dir)
                self.secondary.sync_local_dir_to_remote(work_dir, spec.target_subpath)
            else:
                staged_bytes = 0
                for entry in artifact.entries:
                    self.primary.copy_file_to_local(f"{spec.source_subpath}/{entry.name}", work_dir)
                    local_file = work_dir / entry.name
                    staged_bytes += local_file.stat().st_size if local_file.is_file() else 0
                    self.secondary.copy_local_file_to_remote(local_file, spec.target_subpath)

            # Upload-before-prune invariant: verify before deleting anything old.
            self._verify_secondary_upload(spec, artifact, staged_bytes)
            pruned = self._prune_secondary(spec, artifact)
            state[spec.name] = {
                "fingerprint": fp,
                "artifact": artifact.primary_name,
                "updated_at": int(time.time()),
                "bytes": staged_bytes,
            }
            _save_state(self.manifest.state_path, state)
            return MirrorResult(spec.name, "mirrored", artifact.primary_name, staged_bytes, pruned)
        finally:
            if work_dir.exists():
                shutil.rmtree(work_dir, ignore_errors=True)

    def mirror(
        self,
        *,
        products: set[str] | None = None,
        dry_run: bool = False,
        force: bool = False,
    ) -> list[MirrorResult]:
        state = _load_state(self.manifest.state_path)
        results: list[MirrorResult] = []
        for spec in self.manifest.products:
            if not spec.enabled:
                continue
            if products and spec.name not in products:
                continue
            try:
                results.append(self._mirror_one(spec, state, dry_run=dry_run, force=force))
            except Exception as exc:
                results.append(MirrorResult(spec.name, "error", "", 0, 0, str(exc)))
        return results
