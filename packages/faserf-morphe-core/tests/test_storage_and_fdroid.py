"""Tests for storage publishers, repo-privacy guardrails, F-Droid/AutoMorph, and deploy."""

from __future__ import annotations

import hashlib
from pathlib import Path
from typing import Any

import pytest

from faserf_morphe.deploy.adb_deployer import (
    deploy_to_mcphub_adb,
    deploy_to_targets,
    publish_mqtt_trigger,
    resolve_package_name,
)
from faserf_morphe.engine.update_checker import load_manifest
from faserf_morphe.models import (
    BuildManifestEntry,
    DeployTarget,
    PublicRepoRefusedError,
    ReleaseArtifact,
    SecurityError,
)
from faserf_morphe.publishers.fdroid import (
    FDroidRepoConfig,
    generate_automorph_catalog,
    generate_fdroid_index_v2,
)
from faserf_morphe.publishers.storage import (
    CloudflareR2Publisher,
    LocalVolumePublisher,
    PrivateGitHubReleasePublisher,
    build_publisher_from_env,
)


class _FakeResponse:
    def __init__(self, status_code: int, payload: Any = None, *, raise_json: bool = False) -> None:
        self.status_code = status_code
        self._payload = payload
        self._raise_json = raise_json

    def json(self) -> Any:
        if self._raise_json:
            raise ValueError("invalid json")
        return self._payload


class _FakeSession:
    def __init__(self, get_responses: list[Any], post_responses: list[Any] | None = None) -> None:
        self.get_responses = list(get_responses)
        self.post_responses = list(post_responses or [])
        self.calls: list[tuple[str, str, dict[str, Any]]] = []

    def get(self, url: str, **kwargs: Any) -> Any:
        self.calls.append(("GET", url, kwargs))
        item = self.get_responses.pop(0)
        if isinstance(item, Exception):
            raise item
        return item

    def post(self, url: str, **kwargs: Any) -> Any:
        self.calls.append(("POST", url, kwargs))
        item = self.post_responses.pop(0)
        if isinstance(item, Exception):
            raise item
        return item


def _make_artifact(tmp_path: Path, name: str = "demo-arm64-v8a-morphe-v1.0.0.apk") -> ReleaseArtifact:
    apk = tmp_path / name
    apk.write_bytes(b"APKDATA-123456")
    return ReleaseArtifact(
        path=apk,
        name=name,
        app_name="demo",
        source="morphe",
        arch="arm64-v8a",
        version="1.0.0",
        package_name="com.example.demo",
        version_code=100,
    )


def test_local_volume_publisher_atomic_copy_and_manifest(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    expected_sha = hashlib.sha256(b"APKDATA-123456").hexdigest()
    storage_dir = tmp_path / "store"
    pub = LocalVolumePublisher(storage_dir, base_url="https://artifacts.example.invalid")

    published = pub.publish(artifact, release_tag="v1")
    assert published.path == storage_dir / "v1" / artifact.name
    assert published.path.read_bytes() == b"APKDATA-123456"
    assert published.sha256 == expected_sha
    assert published.size == 14
    assert published.url == f"https://artifacts.example.invalid/v1/{artifact.name}"

    manifest = load_manifest(storage_dir / "manifest.json")
    assert "demo|morphe|arm64-v8a" in manifest
    assert manifest["demo|morphe|arm64-v8a"].sha256 == expected_sha


def test_r2_publisher_with_injected_client(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    uploaded: list[dict[str, Any]] = []

    class _FakeS3:
        def list_objects_v2(self, **kwargs: Any) -> dict[str, Any]:
            return {"Contents": []}

        def upload_fileobj(self, fileobj: Any, bucket: str, key: str, ExtraArgs: dict[str, Any]) -> None:
            uploaded.append({"data": fileobj.read(), "bucket": bucket, "key": key, "extra": ExtraArgs})

    pub = CloudflareR2Publisher(
        endpoint_url="https://r2.example.invalid",
        bucket="private-apks",
        access_key="ak",
        secret_key="sk",
        prefix="builds",
        public_base_url="https://dl.example.invalid",
        client=_FakeS3(),
    )
    out = pub.publish(artifact, release_tag="latest")
    assert len(uploaded) == 1
    assert uploaded[0]["bucket"] == "private-apks"
    assert uploaded[0]["key"] == f"builds/latest/{artifact.name}"
    assert out.url == f"https://dl.example.invalid/builds/latest/{artifact.name}"


def test_private_github_publisher_refuses_forbidden_repo(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    session = _FakeSession([])
    pub = PrivateGitHubReleasePublisher(
        repo="FaserF/smarthome-launcher",
        token="tok",
        http_session=session,
    )
    with pytest.raises(PublicRepoRefusedError) as exc_info:
        pub.publish(artifact)
    assert isinstance(exc_info.value, SecurityError)
    assert session.calls == []


def test_private_github_publisher_refuses_public_repo(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    session = _FakeSession(get_responses=[_FakeResponse(200, {"private": False})])
    pub = PrivateGitHubReleasePublisher(
        repo="org/public-repo",
        token="tok",
        http_session=session,
    )
    with pytest.raises(PublicRepoRefusedError):
        pub.publish(artifact)
    assert len(session.calls) == 1
    assert session.calls[0][0] == "GET"


def test_private_github_publisher_refuses_unverified_or_api_failure(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)

    for bad_response in (
        _FakeResponse(404, {"message": "Not Found"}),
        _FakeResponse(500, {}),
        _FakeResponse(200, {}),
        _FakeResponse(200, {"private": "true"}),
        _FakeResponse(200, raise_json=True),
        RuntimeError("connection reset"),
    ):
        session = _FakeSession(get_responses=[bad_response])
        pub = PrivateGitHubReleasePublisher(
            repo="org/unknown-repo",
            token="tok",
            http_session=session,
        )
        with pytest.raises(PublicRepoRefusedError):
            pub.publish(artifact)
        assert not any(call[0] == "POST" for call in session.calls)


def test_private_github_publisher_allows_confirmed_private_repo(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    session = _FakeSession(
        get_responses=[
            _FakeResponse(200, {"private": True}),
            _FakeResponse(
                200,
                {
                    "id": 7,
                    "upload_url": "https://uploads.github.com/repos/org/priv/releases/7/assets{?name,label}",
                },
            ),
        ],
        post_responses=[
            _FakeResponse(
                201,
                {"browser_download_url": "https://github.com/org/priv/releases/download/latest/demo.apk"},
            )
        ],
    )
    pub = PrivateGitHubReleasePublisher(
        repo="org/priv",
        token="tok",
        http_session=session,
    )
    result = pub.publish(artifact, release_tag="latest")
    assert result.url.endswith("/demo.apk")
    assert session.calls[0][0] == "GET"
    assert session.calls[0][1].endswith("/repos/org/priv")
    assert session.calls[2][0] == "POST"
    assert session.calls[2][1] == "https://uploads.github.com/repos/org/priv/releases/7/assets"
    assert session.calls[2][2]["params"] == {"name": artifact.name}


def test_build_publisher_from_env(tmp_path: Path) -> None:
    local_pub = build_publisher_from_env(
        {"MORPHE_STORAGE_MODE": "local", "MORPHE_LOCAL_DIR": str(tmp_path / "l")}
    )
    assert isinstance(local_pub, LocalVolumePublisher)

    r2_pub = build_publisher_from_env(
        {
            "MORPHE_STORAGE_MODE": "r2",
            "MORPHE_R2_ENDPOINT": "https://r2.example.invalid",
            "MORPHE_R2_BUCKET": "b",
            "MORPHE_R2_ACCESS_KEY": "a",
            "MORPHE_R2_SECRET_KEY": "s",
        }
    )
    assert isinstance(r2_pub, CloudflareR2Publisher)

    gh_pub = build_publisher_from_env(
        {
            "MORPHE_STORAGE_MODE": "private_github",
            "MORPHE_RELEASE_REPO": "org/priv-apks",
            "MORPHE_GITHUB_TOKEN": "tok",
        }
    )
    assert isinstance(gh_pub, PrivateGitHubReleasePublisher)

    with pytest.raises(ValueError, match="Unsupported MORPHE_STORAGE_MODE"):
        build_publisher_from_env({"MORPHE_STORAGE_MODE": "invalid"})


def test_automorph_catalog_and_fdroid_index_v2_schemas() -> None:
    entries = {
        "demo|morphe|arm64-v8a": BuildManifestEntry(
            key="demo|morphe|arm64-v8a",
            app_name="demo",
            source="morphe",
            arch="arm64-v8a",
            apk="demo-arm64-v8a-morphe-v2.3.4.apk",
            built_version="2.3.4",
            package_name="com.example.demo",
            version_code=234,
            sha256="deadbeef" * 8,
            size=4096,
            icon_url="https://cdn.example.invalid/demo.png",
            added_ms=1700000000000,
        )
    }
    catalog = generate_automorph_catalog(
        entries,
        base_url="https://repo.example.invalid/apks",
        repo_name="Test Catalog",
        updated_at_ms=1700000000000,
    )
    assert catalog["schema_version"] == 1
    assert catalog["name"] == "Test Catalog"
    assert len(catalog["apps"]) == 1
    app = catalog["apps"][0]
    expected_url = "https://repo.example.invalid/apks/demo-arm64-v8a-morphe-v2.3.4.apk"
    assert app["id"] == "demo|morphe|arm64-v8a"
    assert app["app_id"] == "demo"
    assert app["app_name"] == "demo"
    assert app["name"] == "demo"
    assert app["package_name"] == "com.example.demo"
    assert app["sha256"] == "deadbeef" * 8
    assert app["url"] == expected_url
    assert app["download_url"] == expected_url

    index = generate_fdroid_index_v2(
        entries,
        FDroidRepoConfig(
            name="Private Repo",
            address="https://repo.example.invalid/fdroid",
            mirrors=("https://mirror.example.invalid/fdroid",),
            timestamp_ms=1700000000000,
        ),
        base_url="https://repo.example.invalid/apks",
    )
    assert index["repo"]["name"]["en-US"] == "Private Repo"
    assert index["repo"]["address"] == "https://repo.example.invalid/fdroid"
    assert index["repo"]["mirrors"] == [{"url": "https://mirror.example.invalid/fdroid"}]
    pkg = index["packages"]["com.example.demo"]
    assert pkg["metadata"]["icon"]["en-US"]["name"] == "https://cdn.example.invalid/demo.png"
    ver = pkg["versions"]["deadbeef" * 8]
    assert ver["file"]["size"] == 4096
    assert ver["file"]["sha256"] == "deadbeef" * 8
    assert ver["manifest"]["versionName"] == "2.3.4"
    assert ver["manifest"]["versionCode"] == 234
    assert ver["manifest"]["nativecode"] == ["arm64-v8a"]


def test_adb_and_mqtt_deployer_mocked(tmp_path: Path) -> None:
    artifact = _make_artifact(tmp_path)
    requests_seen: list[tuple[str, dict[str, Any], dict[str, str]]] = []

    def fake_post(
        url: str,
        payload: dict[str, Any],
        *,
        headers: dict[str, str],
        timeout: int,
    ) -> tuple[int, str, dict[str, str]]:
        requests_seen.append((url, payload, headers))
        if payload.get("method") == "initialize":
            return 200, "{}", {"mcp-session-id": "sess-42"}
        return 200, '{"ok": true}', {}

    assert resolve_package_name("demo-v1.apk", {"demo": "com.example.demo"}) == "com.example.demo"

    adb_target = DeployTarget(
        name="test-adb",
        transport="mcphub_adb",
        endpoint="https://hub.example.invalid/mcp",
        token="tok-1",
        device_id="emulator-01",
    )
    mqtt_target = DeployTarget(
        name="test-mqtt",
        transport="mqtt",
        endpoint="https://bridge.example.invalid/publish",
        topic="fleet/apks/updated",
        device_id="device-01",
    )
    disabled_target = DeployTarget(
        name="off",
        transport="mqtt",
        endpoint="https://unused.example.invalid",
        enabled=False,
    )

    assert deploy_to_mcphub_adb(adb_target, [artifact], http_post=fake_post).success is True
    assert requests_seen[0][1]["method"] == "initialize"
    assert requests_seen[1][2]["mcp-session-id"] == "sess-42"
    assert requests_seen[1][1]["params"]["arguments"]["device"] == "emulator-01"

    mqtt_res = publish_mqtt_trigger(mqtt_target, [artifact], http_post=fake_post)
    assert mqtt_res.success is True
    assert requests_seen[2][1]["topic"] == "fleet/apks/updated"

    results = deploy_to_targets([adb_target, mqtt_target, disabled_target], [artifact], http_post=fake_post)
    assert [r.success for r in results] == [True, True, True]
    assert results[2].skipped is True
