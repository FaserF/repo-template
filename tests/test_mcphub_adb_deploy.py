"""Unit tests for universal scripts/mcphub_adb_deploy.py."""

from __future__ import annotations

import json
import urllib.error
from pathlib import Path
from unittest.mock import patch

import pytest

from scripts.mcphub_adb_deploy import (
    _guess_package,
    _is_enabled,
    _parse_mcp_body,
    _resolve_signed_asset_url,
    main,
)


def test_parse_mcp_body_json_and_sse() -> None:
    assert _parse_mcp_body('{"jsonrpc":"2.0","result":{"ok":true}}') == {
        "jsonrpc": "2.0",
        "result": {"ok": True},
    }
    sse = (
        'event: message\ndata: {"jsonrpc":"2.0","id":1,"result":{"content":"done"}}\n\n'
    )
    assert _parse_mcp_body(sse)["result"]["content"] == "done"
    assert _parse_mcp_body("") == {}


@pytest.mark.parametrize(
    ("apk", "expected"),
    [
        ("youtube-arm64-v8a-morphe-v21.35.448.apk", "app.morphe.android.youtube"),
        (
            "youtube-music-arm64-v8a-morphe-v9.35.54.apk",
            "app.morphe.android.apps.youtube.music",
        ),
        ("reddit-arm64-v8a-morphe-v2026.40.0.apk", "com.reddit.frontpage"),
        (
            "soundcloud-arm64-v8a-longthree1-v2026.12.03-release.apk",
            "com.soundcloud.android",
        ),
        (
            "google-photos-arm64-v8a-akash-photos-v8.3.0.apk",
            "app.morphe.android.apps.photos",
        ),
        ("unknown-app-v1.0.apk", ""),
    ],
)
def test_guess_package(apk: str, expected: str) -> None:
    assert _guess_package(apk) == expected


def test_is_enabled(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("TEST_FLAG", raising=False)
    assert _is_enabled("TEST_FLAG", default=True) is True
    assert _is_enabled("TEST_FLAG", default=False) is False
    monkeypatch.setenv("TEST_FLAG", "false")
    assert _is_enabled("TEST_FLAG", default=True) is False
    monkeypatch.setenv("TEST_FLAG", "true")
    assert _is_enabled("TEST_FLAG", default=False) is True


def test_resolve_signed_asset_url_redirect() -> None:
    err = urllib.error.HTTPError(
        url="https://api.github.com/repos/a/b/releases/assets/1",
        code=302,
        msg="Found",
        hdrs={"Location": "https://objects.githubusercontent.com/signed-apk"},  # type: ignore[arg-type]
        fp=None,
    )

    class _FakeOpener:
        def open(self, _req: object, timeout: int = 30) -> None:
            raise err

    with patch("urllib.request.build_opener", return_value=_FakeOpener()):
        resolved = _resolve_signed_asset_url(
            "https://api.github.com/repos/a/b/releases/assets/1", "tok"
        )
    assert resolved == "https://objects.githubusercontent.com/signed-apk"


def test_main_disabled_still_notifies_ha(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    (tmp_path / "youtube-arm64-v8a-morphe-v21.apk").write_bytes(b"apk")
    monkeypatch.setenv("APKS_DIR", str(tmp_path))
    monkeypatch.setenv("ADB_DEPLOY_ENABLED", "false")
    monkeypatch.setenv("TELEGRAM_NOTIFY_ENABLED", "true")
    monkeypatch.setenv("HA_WEBHOOK_URL", "https://example.invalid/api/webhook/test")

    captured: list[dict[str, object]] = []

    def fake_http(
        url: str, payload: dict[str, object], **_kwargs: object
    ) -> tuple[int, str, dict[str, str]]:
        captured.append({"url": url, "payload": payload})
        return 200, json.dumps({"ok": True}), {}

    with patch("scripts.mcphub_adb_deploy._http_json", side_effect=fake_http):
        rc = main()

    assert rc == 0
    assert len(captured) == 1
    assert "ADB_DEPLOY_ENABLED=false" in str(captured[0]["payload"])


def test_main_uses_smarthome_launcher_mcp_tools(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    (tmp_path / "youtube-arm64-v8a-morphe-v21.apk").write_bytes(b"apk")
    monkeypatch.setenv("APKS_DIR", str(tmp_path))
    monkeypatch.setenv("ADB_DEPLOY_ENABLED", "true")
    monkeypatch.setenv("TELEGRAM_NOTIFY_ENABLED", "false")
    monkeypatch.setenv("MCPHUB_URL", "https://example.invalid/mcp/$smart")
    monkeypatch.setenv("MCPHUB_TOKEN", "tok")
    monkeypatch.setenv("ADB_DEVICE", "Virtual Android")
    monkeypatch.setenv("ADB_TELEGRAM_APPROVED", "true")

    called_tools: list[tuple[str, dict[str, object]]] = []

    def fake_http(
        url: str, payload: dict[str, object], **_kwargs: object
    ) -> tuple[int, str, dict[str, str]]:
        if payload.get("method") == "initialize":
            return 200, json.dumps({"jsonrpc": "2.0", "id": 0, "result": {}}), {"mcp-session-id": "s1"}
        params = payload.get("params") or {}
        if isinstance(params, dict) and params.get("name") == "mcphub_call_tool":
            args = params.get("arguments") or {}
            if isinstance(args, dict):
                called_tools.append((str(args["tool_name"]), dict(args.get("arguments") or {})))
        return 200, json.dumps({"jsonrpc": "2.0", "result": {"content": [{"type": "text", "text": "versionName=21.0"}]}}), {}

    with (
        patch("scripts.mcphub_adb_deploy._http_json", side_effect=fake_http),
        patch(
            "scripts.mcphub_adb_deploy._get_release_assets",
            return_value={"youtube-arm64-v8a-morphe-v21.apk": "https://example.invalid/yt.apk"},
        ),
    ):
        rc = main()

    assert rc == 0
    names = [name for name, _ in called_tools]
    assert names == [
        "smarthome-launcher-launcher_list_devices",
        "smarthome-launcher-launcher_install_apk",
        "smarthome-launcher-launcher_adb_command",
    ]
    assert all("android-adb" not in n for n in names)
    assert called_tools[1][1]["url"] == "https://example.invalid/yt.apk"
    assert called_tools[1][1]["telegram_approved"] is True
