"""Disaster-recovery bundle creator for metadata-backed cloud bridges."""

from __future__ import annotations

import hashlib
import shutil
import subprocess
import tarfile
import urllib.error
import urllib.request
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

from faserf_backup.config import BackupManifest, DrGuardConfig
from faserf_backup.mirror import RemoteOps


@dataclass(frozen=True, slots=True)
class DrBackupResult:
    """Outcome of running the DR guard archive."""

    status: str
    archive_name: str
    size_bytes: int
    primary_uploaded: bool
    r2_uploaded: bool
    pruned_count: int
    detail: str = ""


def _sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _upload_r2_object(cfg: DrGuardConfig, object_key: str, file_path: Path) -> None:
    url = (
        f"https://api.cloudflare.com/client/v4/accounts/{cfg.r2_account_id}"
        f"/r2/buckets/{cfg.r2_bucket}/objects/{object_key.lstrip('/')}"
    )
    data = file_path.read_bytes()
    req = urllib.request.Request(
        url,
        data=data,
        method="PUT",
        headers={
            "Authorization": f"Bearer {cfg.r2_api_token}",
            "Content-Type": "application/gzip" if file_path.name.endswith(".gz") else "text/plain",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:
            if resp.status >= 300:
                raise RuntimeError(f"R2 upload returned HTTP {resp.status}")
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")[:300]
        raise RuntimeError(f"R2 upload failed (HTTP {exc.code}): {body}") from exc


def run_dr_backup(
    manifest: BackupManifest,
    primary: RemoteOps,
    *,
    dry_run: bool = False,
) -> DrBackupResult:
    """Dump metadata DB, bundle keys/configs + SHA-256 manifest, and replicate."""
    cfg = manifest.dr_guard
    if not cfg.enabled:
        return DrBackupResult("disabled", "", 0, False, False, 0, "dr_guard disabled in manifest")

    timestamp = datetime.now(UTC).strftime("%Y%m%d_%H%M%S")
    archive_name = f"{cfg.archive_prefix}_{timestamp}.tar.gz"
    if dry_run:
        return DrBackupResult(
            "would_backup",
            archive_name,
            0,
            False,
            False,
            0,
            f"target={cfg.primary_subpath} r2={'yes' if (cfg.r2_account_id and cfg.r2_api_token and cfg.r2_bucket) else 'no'}",
        )

    work_dir = manifest.staging_dir / "_dr_guard"
    if work_dir.exists():
        shutil.rmtree(work_dir)
    bundle_dir = work_dir / "bundle"
    bundle_dir.mkdir(parents=True, exist_ok=True)
    try:
        checksum_lines: list[str] = []
        if cfg.pg_dump_cmd:
            dump_path = bundle_dir / cfg.pg_dump_filename
            cmd = f"set -o pipefail; {cfg.pg_dump_cmd} > '{dump_path}'"
            proc = subprocess.run(
                ["/bin/bash", "-c", cmd],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=600,
                check=False,
            )
            if proc.returncode != 0 or not dump_path.is_file() or dump_path.stat().st_size == 0:
                err = (proc.stderr or proc.stdout).strip()[:400]
                raise RuntimeError(f"DR pg_dump failed (rc={proc.returncode}): {err}")
            checksum_lines.append(f"{_sha256_file(dump_path)}  {dump_path.name}")

        for raw_path in cfg.include_paths:
            src = Path(raw_path)
            if not src.is_file():
                continue
            dst_name = src.name
            dst = bundle_dir / dst_name
            counter = 1
            while dst.exists():
                dst = bundle_dir / f"{counter}_{dst_name}"
                counter += 1
            shutil.copy2(src, dst)
            checksum_lines.append(f"{_sha256_file(dst)}  {dst.name}")

        sums_path = bundle_dir / "SHA256SUMS.txt"
        sums_path.write_text("\n".join(checksum_lines) + "\n", encoding="utf-8")

        archive_path = work_dir / archive_name
        with tarfile.open(archive_path, "w:gz") as tar:
            for item in sorted(bundle_dir.iterdir()):
                tar.add(item, arcname=item.name)

        size_bytes = archive_path.stat().st_size
        primary.copy_local_file_to_remote(archive_path, cfg.primary_subpath)

        pruned = 0
        existing = [
            e
            for e in primary.lsjson(cfg.primary_subpath)
            if not e.is_dir and e.name.startswith(f"{cfg.archive_prefix}_") and e.name.endswith(".tar.gz")
        ]
        existing.sort(key=lambda e: (e.mod_time, e.name), reverse=True)
        for stale in existing[cfg.keep_primary :]:
            primary.delete_file(f"{cfg.primary_subpath}/{stale.name}")
            pruned += 1

        r2_uploaded = False
        if cfg.r2_account_id and cfg.r2_api_token and cfg.r2_bucket:
            sha_file = work_dir / f"{cfg.archive_prefix}_latest.sha256"
            sha_file.write_text(f"{_sha256_file(archive_path)}  {archive_name}\n", encoding="utf-8")
            prefix = cfg.r2_object_prefix.strip("/")
            _upload_r2_object(cfg, f"{prefix}/{cfg.archive_prefix}_latest.tar.gz", archive_path)
            _upload_r2_object(cfg, f"{prefix}/{cfg.archive_prefix}_latest.sha256", sha_file)
            r2_uploaded = True

        return DrBackupResult("ok", archive_name, size_bytes, True, r2_uploaded, pruned)
    finally:
        if work_dir.exists():
            shutil.rmtree(work_dir, ignore_errors=True)
