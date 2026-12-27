"""Pluggable private artifact publishers with strict GitHub visibility guards."""

from __future__ import annotations

import hashlib
import os
import re
import shutil
import tempfile
import time
from collections.abc import Iterable, Mapping
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any, Protocol, runtime_checkable

from faserf_morphe.engine.update_checker import (
    load_manifest,
    make_entry_key,
    save_manifest,
)
from faserf_morphe.models import (
    BuildManifestEntry,
    PublicRepoRefusedError,
    ReleaseArtifact,
)

DEFAULT_FORBIDDEN_REPOS: frozenset[str] = frozenset({"faserf/smarthome-launcher", "faserf/cevlon"})
_REPO_SLUG_RE = re.compile(r"^[A-Za-z0-9_.\-]+/[A-Za-z0-9_.\-]+$")
_UPLOAD_URL_TEMPLATE_RE = re.compile(r"\{[^}]*\}$")


def compute_sha256(path: Path, *, chunk_size: int = 1024 * 1024) -> str:
    """Compute hex SHA-256 digest of a file using streaming reads."""
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while chunk := handle.read(chunk_size):
            digest.update(chunk)
    return digest.hexdigest()


@runtime_checkable
class ArtifactPublisher(Protocol):
    """Protocol implemented by all private artifact storage backends."""

    def publish(self, artifact: ReleaseArtifact, *, release_tag: str = "latest") -> ReleaseArtifact:
        """Persist ``artifact`` to private storage and return updated metadata."""


class LocalVolumePublisher:
    """Store built APKs atomically on a local or mounted private volume."""

    def __init__(
        self,
        storage_dir: Path,
        *,
        base_url: str = "",
        manifest_name: str = "manifest.json",
    ) -> None:
        self.storage_dir = Path(storage_dir)
        self.base_url = base_url.rstrip("/")
        self.manifest_name = manifest_name

    def publish(self, artifact: ReleaseArtifact, *, release_tag: str = "latest") -> ReleaseArtifact:
        target_dir = self.storage_dir / release_tag if release_tag else self.storage_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        dest_path = target_dir / artifact.name

        fd, tmp_name = tempfile.mkstemp(dir=target_dir, prefix=".apk-", suffix=".tmp")
        os.close(fd)
        tmp_path = Path(tmp_name)
        try:
            shutil.copy2(artifact.path, tmp_path)
            os.replace(tmp_path, dest_path)
        except Exception:
            tmp_path.unlink(missing_ok=True)
            raise

        sha256 = compute_sha256(dest_path)
        size = dest_path.stat().st_size
        rel_path = f"{release_tag}/{artifact.name}" if release_tag else artifact.name
        url = f"{self.base_url}/{rel_path}" if self.base_url else dest_path.as_uri()

        manifest_path = self.storage_dir / self.manifest_name
        entries = load_manifest(manifest_path)
        if artifact.app_name and artifact.source:
            key = make_entry_key(artifact.app_name, artifact.source, artifact.arch)
            entries[key] = BuildManifestEntry(
                key=key,
                app_name=artifact.app_name,
                source=artifact.source,
                arch=artifact.arch,
                apk=artifact.name,
                built_version=artifact.version,
                package_name=artifact.package_name,
                version_code=artifact.version_code,
                sha256=sha256,
                size=size,
                download_url=url,
                added_ms=int(time.time() * 1000),
            )
            save_manifest(manifest_path, entries)

        return ReleaseArtifact(
            path=dest_path,
            name=artifact.name,
            sha256=sha256,
            size=size,
            content_type=artifact.content_type,
            url=url,
            app_name=artifact.app_name,
            source=artifact.source,
            arch=artifact.arch,
            version=artifact.version,
            package_name=artifact.package_name,
            version_code=artifact.version_code,
        )


class CloudflareR2Publisher:
    """S3-compatible private Cloudflare R2 publisher with lazy boto3 import."""

    def __init__(
        self,
        endpoint_url: str,
        bucket: str,
        access_key: str,
        secret_key: str,
        *,
        prefix: str = "",
        public_base_url: str = "",
        client: Any | None = None,
        retention_minutes: int | None = None,
    ) -> None:
        self.endpoint_url = endpoint_url
        self.bucket = bucket
        self.access_key = access_key
        self.secret_key = secret_key
        self.prefix = prefix.strip("/")
        self.public_base_url = public_base_url.rstrip("/")
        self._client = client
        self.retention_minutes = retention_minutes

    def _get_client(self) -> Any:
        if self._client is not None:
            return self._client
        import boto3  # type: ignore[import-not-found]
        from botocore.client import Config  # type: ignore[import-not-found]

        self._client = boto3.client(
            "s3",
            endpoint_url=self.endpoint_url,
            aws_access_key_id=self.access_key,
            aws_secret_access_key=self.secret_key,
            config=Config(signature_version="s3v4"),
        )
        return self._client

    def _cleanup_stale(self, s3: Any, folder_prefix: str) -> None:
        if self.retention_minutes is None:
            return
        response = s3.list_objects_v2(Bucket=self.bucket, Prefix=folder_prefix)
        cutoff = datetime.now(UTC) - timedelta(minutes=self.retention_minutes)
        for obj in response.get("Contents", []):
            last_mod = obj.get("LastModified")
            if isinstance(last_mod, datetime) and last_mod < cutoff:
                s3.delete_object(Bucket=self.bucket, Key=obj["Key"])

    def publish(self, artifact: ReleaseArtifact, *, release_tag: str = "latest") -> ReleaseArtifact:
        s3 = self._get_client()
        parts = [p for p in (self.prefix, release_tag.strip("/")) if p]
        folder_prefix = "/".join(parts)
        object_key = f"{folder_prefix}/{artifact.name}" if folder_prefix else artifact.name

        if folder_prefix:
            self._cleanup_stale(s3, folder_prefix)

        sha256 = artifact.sha256 or compute_sha256(artifact.path)
        size = artifact.size or artifact.path.stat().st_size

        with artifact.path.open("rb") as handle:
            s3.upload_fileobj(
                handle,
                self.bucket,
                object_key,
                ExtraArgs={
                    "ContentType": artifact.content_type,
                    "Metadata": {"sha256": sha256},
                },
            )

        url = f"{self.public_base_url}/{object_key}" if self.public_base_url else f"r2://{self.bucket}/{object_key}"
        return ReleaseArtifact(
            path=artifact.path,
            name=artifact.name,
            sha256=sha256,
            size=size,
            content_type=artifact.content_type,
            url=url,
            app_name=artifact.app_name,
            source=artifact.source,
            arch=artifact.arch,
            version=artifact.version,
            package_name=artifact.package_name,
            version_code=artifact.version_code,
        )


class PrivateGitHubReleasePublisher:
    """GitHub Releases publisher that refuses non-private, unverified, or forbidden repos."""

    def __init__(
        self,
        repo: str,
        token: str,
        *,
        api_base: str = "https://api.github.com",
        upload_base: str = "https://uploads.github.com",
        http_session: Any | None = None,
        forbidden_repos: Iterable[str] | None = None,
        timeout: int = 30,
    ) -> None:
        self.repo = repo.strip()
        self.token = token
        self.api_base = api_base.rstrip("/")
        self.upload_base = upload_base.rstrip("/")
        self._session = http_session
        self.timeout = timeout
        extra_forbidden = {r.strip().lower() for r in (forbidden_repos or ()) if r.strip()}
        self.forbidden_repos: frozenset[str] = DEFAULT_FORBIDDEN_REPOS | extra_forbidden

    def _get_session(self) -> Any:
        if self._session is not None:
            return self._session
        import requests

        self._session = requests.Session()
        return self._session

    def _headers(self, *, content_type: str | None = None) -> dict[str, str]:
        hdrs = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        }
        if self.token:
            hdrs["Authorization"] = f"Bearer {self.token}"
        if content_type:
            hdrs["Content-Type"] = content_type
        return hdrs

    def verify_repo_is_private(self) -> dict[str, Any]:
        """Confirm via GitHub API that target repo exists and has ``private == True``.

        Raises ``PublicRepoRefusedError`` on forbidden repos, API errors, missing
        visibility fields, or public repositories.
        """
        if not _REPO_SLUG_RE.match(self.repo):
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: invalid repo slug {self.repo!r}"
            )
        normalized = self.repo.lower()
        if normalized in self.forbidden_repos:
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: repository {self.repo!r} is explicitly forbidden"
            )

        session = self._get_session()
        url = f"{self.api_base}/repos/{self.repo}"
        try:
            resp = session.get(url, headers=self._headers(), timeout=self.timeout)
        except Exception as exc:
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: could not verify privacy of {self.repo!r}: {exc}"
            ) from exc

        status_code = getattr(resp, "status_code", 0)
        if status_code != 200:
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: visibility check for {self.repo!r} returned HTTP {status_code}"
            )

        try:
            payload = resp.json()
        except Exception as exc:
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: invalid JSON from visibility check for {self.repo!r}"
            ) from exc

        if not isinstance(payload, dict) or payload.get("private") is not True:
            raise PublicRepoRefusedError(
                f"Refusing GitHub release upload: repository {self.repo!r} is not confirmed private"
            )
        return payload

    def _get_or_create_release(self, session: Any, release_tag: str) -> dict[str, Any]:
        tag_url = f"{self.api_base}/repos/{self.repo}/releases/tags/{release_tag}"
        resp = session.get(tag_url, headers=self._headers(), timeout=self.timeout)
        if getattr(resp, "status_code", 0) == 200:
            return dict(resp.json())

        create_url = f"{self.api_base}/repos/{self.repo}/releases"
        create_resp = session.post(
            create_url,
            headers=self._headers(content_type="application/json"),
            json={"tag_name": release_tag, "name": release_tag, "draft": False, "prerelease": False},
            timeout=self.timeout,
        )
        status = getattr(create_resp, "status_code", 0)
        if status not in (200, 201):
            raise RuntimeError(f"Failed to create GitHub release {release_tag!r}: HTTP {status}")
        return dict(create_resp.json())

    def publish(self, artifact: ReleaseArtifact, *, release_tag: str = "latest") -> ReleaseArtifact:
        # Mandatory fail-closed visibility verification before any release mutation/upload.
        self.verify_repo_is_private()

        session = self._get_session()
        release = self._get_or_create_release(session, release_tag)
        raw_upload_url = str(release.get("upload_url") or "")
        if raw_upload_url:
            upload_endpoint = _UPLOAD_URL_TEMPLATE_RE.sub("", raw_upload_url)
        else:
            release_id = release.get("id")
            upload_endpoint = f"{self.upload_base}/repos/{self.repo}/releases/{release_id}/assets"

        data = artifact.path.read_bytes()
        sha256 = artifact.sha256 or compute_sha256(artifact.path)
        size = artifact.size or len(data)

        upload_resp = session.post(
            upload_endpoint,
            headers=self._headers(content_type=artifact.content_type),
            params={"name": artifact.name},
            data=data,
            timeout=self.timeout,
        )
        status = getattr(upload_resp, "status_code", 0)
        if status not in (200, 201):
            raise RuntimeError(f"Failed to upload asset {artifact.name!r}: HTTP {status}")

        asset_json = upload_resp.json()
        download_url = str(asset_json.get("browser_download_url") or "")
        return ReleaseArtifact(
            path=artifact.path,
            name=artifact.name,
            sha256=sha256,
            size=size,
            content_type=artifact.content_type,
            url=download_url,
            app_name=artifact.app_name,
            source=artifact.source,
            arch=artifact.arch,
            version=artifact.version,
            package_name=artifact.package_name,
            version_code=artifact.version_code,
        )


def _require_env(env: Mapping[str, str], name: str) -> str:
    value = env.get(name, "").strip()
    if not value:
        raise ValueError(f"Missing required environment variable: {name}")
    return value


def build_publisher_from_env(
    env: Mapping[str, str] | None = None,
    *,
    http_session: Any | None = None,
    r2_client: Any | None = None,
) -> ArtifactPublisher:
    """Instantiate a private ArtifactPublisher from environment configuration."""
    cfg = os.environ if env is None else env
    mode = cfg.get("MORPHE_STORAGE_MODE", "local").strip().lower()

    if mode == "local":
        local_dir = Path(_require_env(cfg, "MORPHE_LOCAL_DIR"))
        return LocalVolumePublisher(
            storage_dir=local_dir,
            base_url=cfg.get("MORPHE_BASE_URL", ""),
        )

    if mode == "r2":
        return CloudflareR2Publisher(
            endpoint_url=_require_env(cfg, "MORPHE_R2_ENDPOINT"),
            bucket=_require_env(cfg, "MORPHE_R2_BUCKET"),
            access_key=_require_env(cfg, "MORPHE_R2_ACCESS_KEY"),
            secret_key=_require_env(cfg, "MORPHE_R2_SECRET_KEY"),
            prefix=cfg.get("MORPHE_R2_PREFIX", ""),
            public_base_url=cfg.get("MORPHE_R2_PUBLIC_URL", ""),
            client=r2_client,
        )

    if mode == "private_github":
        repo = _require_env(cfg, "MORPHE_RELEASE_REPO")
        token = cfg.get("MORPHE_GITHUB_TOKEN", "").strip() or cfg.get("GITHUB_TOKEN", "").strip()
        extra_raw = cfg.get("MORPHE_FORBIDDEN_REPOS", "")
        extra_forbidden = [item.strip() for item in extra_raw.split(",") if item.strip()]
        return PrivateGitHubReleasePublisher(
            repo=repo,
            token=token,
            api_base=cfg.get("MORPHE_GITHUB_API_BASE", "https://api.github.com"),
            upload_base=cfg.get("MORPHE_GITHUB_UPLOAD_BASE", "https://uploads.github.com"),
            http_session=http_session,
            forbidden_repos=extra_forbidden,
        )

    raise ValueError(
        f"Unsupported MORPHE_STORAGE_MODE={mode!r}; expected 'local', 'r2', or 'private_github'"
    )
