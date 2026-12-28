"""Tests for MirrorEngine upload-before-prune, keep-1 retention, and dedup."""

from __future__ import annotations

from pathlib import Path

from faserf_backup.config import BackupManifest, ProductSpec, RemoteConfig
from faserf_backup.mirror import MirrorEngine
from faserf_backup.selector import RemoteEntry


class FakeRemote:
    """In-memory RemoteOps fake backed by simple dict trees."""

    def __init__(self, *, fail_upload: bool = False) -> None:
        self.files: dict[str, bytes] = {}
        self.fail_upload = fail_upload
        self.deleted: list[str] = []

    def lsjson(
        self,
        subpath: str = "",
        *,
        recursive: bool = False,
        dirs_only: bool = False,
        files_only: bool = False,
    ) -> list[RemoteEntry]:
        prefix = subpath.strip("/")
        prefix_slash = f"{prefix}/" if prefix else ""
        seen_dirs: set[str] = set()
        entries: list[RemoteEntry] = []
        for full_path, data in sorted(self.files.items()):
            if prefix and not full_path.startswith(prefix_slash):
                continue
            rel = full_path[len(prefix_slash) :] if prefix else full_path
            if recursive:
                if not dirs_only:
                    entries.append(RemoteEntry(rel, rel.split("/")[-1], len(data), "2026-12-28T05:00:00Z", False))
            else:
                parts = rel.split("/")
                if len(parts) == 1:
                    if not dirs_only:
                        entries.append(RemoteEntry(parts[0], parts[0], len(data), "2026-12-28T05:00:00Z", False))
                elif parts[0] not in seen_dirs:
                    seen_dirs.add(parts[0])
                    if not files_only:
                        entries.append(RemoteEntry(parts[0], parts[0], 0, "2026-12-28T05:00:00Z", True))
        return entries

    def copy_file_to_local(self, remote_subpath: str, local_dir: Path) -> None:
        local_dir.mkdir(parents=True, exist_ok=True)
        name = remote_subpath.split("/")[-1]
        (local_dir / name).write_bytes(self.files[remote_subpath])

    def copy_dir_to_local(self, remote_subpath: str, local_dir: Path) -> None:
        prefix = remote_subpath.strip("/") + "/"
        for path, data in self.files.items():
            if path.startswith(prefix):
                rel = path[len(prefix) :]
                dst = local_dir / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                dst.write_bytes(data)

    def copy_local_file_to_remote(self, local_file: Path, remote_dir: str) -> None:
        if self.fail_upload:
            raise RuntimeError("simulated upload failure")
        key = f"{remote_dir.strip('/')}/{local_file.name}"
        self.files[key] = local_file.read_bytes()

    def copy_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None:
        if self.fail_upload:
            raise RuntimeError("simulated upload failure")
        for p in local_dir.rglob("*"):
            if p.is_file():
                rel = p.relative_to(local_dir).as_posix()
                self.files[f"{remote_dir.strip('/')}/{rel}"] = p.read_bytes()

    def sync_local_dir_to_remote(self, local_dir: Path, remote_dir: str) -> None:
        prefix = remote_dir.strip("/") + "/"
        for k in [k for k in self.files if k.startswith(prefix)]:
            del self.files[k]
        self.copy_local_dir_to_remote(local_dir, remote_dir)

    def delete_file(self, remote_subpath: str) -> None:
        self.deleted.append(remote_subpath)
        self.files.pop(remote_subpath, None)

    def purge_dir(self, remote_subpath: str) -> None:
        prefix = remote_subpath.strip("/") + "/"
        self.deleted.append(remote_subpath)
        for k in [k for k in self.files if k.startswith(prefix)]:
            del self.files[k]


def _manifest(tmp_path: Path, products: tuple[ProductSpec, ...]) -> BackupManifest:
    rc = RemoteConfig("r", "rclone", "/tmp/none", "r:backups")
    return BackupManifest(
        state_path=tmp_path / "state.json",
        staging_dir=tmp_path / "staging",
        primary=rc,
        secondary=rc,
        products=products,
        min_free_bytes=0,
    )


def test_keep_one_prunes_old_files_and_skips_unchanged(tmp_path: Path) -> None:
    prim = FakeRemote()
    sec = FakeRemote()
    prim.files["ha/Automatic_backup_2026-12-28.tar"] = b"new-ha-archive"
    prim.files["ha/Automatic_backup_2026-12-28.tar.metadata.json"] = b"{}"
    sec.files["ha/Automatic_backup_2026-12-01.tar"] = b"old1"
    sec.files["ha/Automatic_backup_2026-12-01.tar.metadata.json"] = b"{}"
    sec.files["ha/Automatic_backup_2026-12-10.tar"] = b"old2"

    prod = ProductSpec("ha", "ha", "ha", "file_pattern", "Automatic_backup_*.tar", (".metadata.json",), 1)
    engine = MirrorEngine(_manifest(tmp_path, (prod,)), prim, sec)

    res1 = engine.mirror()
    assert res1[0].status == "mirrored"
    assert res1[0].pruned_count == 3
    assert sorted(sec.files.keys()) == [
        "ha/Automatic_backup_2026-12-28.tar",
        "ha/Automatic_backup_2026-12-28.tar.metadata.json",
    ]

    # Idempotent second run must skip upload.
    res2 = engine.mirror()
    assert res2[0].status == "skipped"


def test_upload_failure_never_prunes_existing_secondary(tmp_path: Path) -> None:
    prim = FakeRemote()
    sec = FakeRemote(fail_upload=True)
    prim.files["system/sys_2026-12-28.tar.gz"] = b"new-sys"
    sec.files["system/sys_2026-12-21.tar.gz"] = b"old-sys-must-survive"

    prod = ProductSpec("sys", "system", "system", "file_pattern", "sys_*.tar.gz", (), 1)
    engine = MirrorEngine(_manifest(tmp_path, (prod,)), prim, sec)

    res = engine.mirror()
    assert res[0].status == "error"
    assert "system/sys_2026-12-21.tar.gz" in sec.files
    assert sec.deleted == []


def test_dated_dir_mirror_and_prune(tmp_path: Path) -> None:
    prim = FakeRemote()
    sec = FakeRemote()
    prim.files["databases/2026-12-28/pg.sql.gz"] = b"dump-new"
    sec.files["databases/2026-12-20/pg.sql.gz"] = b"dump-old"
    sec.files["databases/2026-12-21/pg.sql.gz"] = b"dump-older"

    prod = ProductSpec("dbs", "databases", "databases", "dated_dir", "20??-??-??", (), 1)
    engine = MirrorEngine(_manifest(tmp_path, (prod,)), prim, sec)

    res = engine.mirror()
    assert res[0].status == "mirrored"
    assert res[0].pruned_count == 2
    assert list(sec.files.keys()) == ["databases/2026-12-28/pg.sql.gz"]


def test_dry_run_does_not_mutate_secondary(tmp_path: Path) -> None:
    prim = FakeRemote()
    sec = FakeRemote()
    prim.files["system/sys_2026-12-28.tar.gz"] = b"new-sys"

    prod = ProductSpec("sys", "system", "system", "file_pattern", "sys_*.tar.gz", (), 1)
    engine = MirrorEngine(_manifest(tmp_path, (prod,)), prim, sec)

    res = engine.mirror(dry_run=True)
    assert res[0].status == "would_mirror"
    assert sec.files == {}
