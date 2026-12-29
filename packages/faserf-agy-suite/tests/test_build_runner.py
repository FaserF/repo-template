"""Unit tests for build runner client, PreToolUse build queue guard, and queue server."""

from __future__ import annotations

import json
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path
from unittest.mock import patch

import pytest

SUITE_SCRIPTS = Path(__file__).resolve().parent.parent / "scripts"
QUEUE_DIR = Path(__file__).resolve().parents[3] / "docker" / "build-runners"
sys.path.insert(0, str(SUITE_SCRIPTS))
sys.path.insert(0, str(QUEUE_DIR))

import build_runner_client as brc  # noqa: E402
import command_rules as cr  # noqa: E402
from build_queue_server import create_server  # noqa: E402
from build_queue_worker import BuildQueueManager  # noqa: E402


class TestCommandRulesBuildQueueGuard:
    def test_blocks_raw_gradlew_build_tasks(self) -> None:
        for cmd in (
            "./gradlew assembleDebug",
            "./gradlew :app:testDebugUnitTest --tests Foo",
            "gradle build",
            "./gradlew lintRelease",
        ):
            verdict = cr.evaluate_command(cmd, enforce_build_queue=True)
            assert verdict is not None and verdict["decision"] == "deny", cmd

    def test_blocks_raw_dotnet_build_commands(self) -> None:
        for cmd in ("dotnet build -c Release", "dotnet test", "dotnet publish", "dotnet restore"):
            verdict = cr.evaluate_command(cmd, enforce_build_queue=True)
            assert verdict is not None and verdict["decision"] == "deny", cmd

    def test_allows_local_build_override(self) -> None:
        assert cr.evaluate_command("LOCAL_BUILD_OK=1 ./gradlew assembleDebug", enforce_build_queue=True) is None
        assert cr.evaluate_command("LOCAL_BUILD_OK=1 dotnet build -c Release", enforce_build_queue=True) is None

    def test_allows_when_enforcement_disabled(self) -> None:
        assert cr.evaluate_command("./gradlew assembleDebug", enforce_build_queue=False) is None
        assert cr.evaluate_command("dotnet build -c Release", enforce_build_queue=False) is None

    def test_allows_non_build_commands(self) -> None:
        assert cr.evaluate_command("dotnet --info", enforce_build_queue=True) is None
        assert cr.evaluate_command("./gradlew --version", enforce_build_queue=True) is None

    def test_allows_suite_cli_build_run_with_chained_quoted_cmd(self) -> None:
        cmd = 'python3 scripts/suite_cli.py build run --type jellyfin --cmd "dotnet restore && dotnet build -c Release"'
        assert cr.evaluate_command(cmd, enforce_build_queue=True) is None


class TestBuildQueueServerAndWorker:
    def test_auth_and_per_type_concurrency_fifo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            mgr = BuildQueueManager(data_dir=Path(tmp))
            active_android = 0
            max_android = 0
            lock = threading.Lock()
            order: list[str] = []

            def fake_exec(job) -> None:  # type: ignore[no-untyped-def]
                nonlocal active_android, max_android
                with lock:
                    if job.runner_type == "android":
                        active_android += 1
                        max_android = max(max_android, active_android)
                    order.append(f"start:{job.runner_type}:{job.command}")
                time.sleep(0.08)
                with lock:
                    if job.runner_type == "android":
                        active_android -= 1
                    order.append(f"end:{job.runner_type}:{job.command}")
                job.exit_code = 0
                job.status = "succeeded"
                job.finished_at = time.time()

            mgr._execute_job = fake_exec  # type: ignore[method-assign]
            mgr.start()
            server = create_server("127.0.0.1", 0, mgr, "secret-tok")
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            base = f"http://127.0.0.1:{port}"
            try:
                # /health is unauthenticated
                with urllib.request.urlopen(f"{base}/health", timeout=5) as resp:
                    health = json.loads(resp.read().decode("utf-8"))
                assert health["status"] == "ok"
                assert health["concurrency"] == {"android": 1, "jellyfin": 1}

                # /v1/jobs requires Bearer token
                with pytest.raises(urllib.error.HTTPError) as exc:
                    urllib.request.urlopen(f"{base}/v1/jobs", timeout=5)
                assert exc.value.code == 401

                # Submit two android jobs + one jellyfin job
                headers = {"Authorization": "Bearer secret-tok", "Content-Type": "application/json"}
                jids = []
                for rtype, cmd in (("android", "a1"), ("android", "a2"), ("jellyfin", "j1")):
                    req = urllib.request.Request(
                        f"{base}/v1/jobs",
                        data=json.dumps({"runner_type": rtype, "command": cmd, "workspace_path": "/root/GitHub/demo"}).encode("utf-8"),
                        headers=headers,
                        method="POST",
                    )
                    with urllib.request.urlopen(req, timeout=5) as resp:
                        assert resp.status == 202
                        jids.append(json.loads(resp.read().decode("utf-8"))["job_id"])

                deadline = time.time() + 5
                while time.time() < deadline:
                    states = [mgr.get_job(jid, include_tail=False)["status"] for jid in jids]  # type: ignore[index]
                    if all(s == "succeeded" for s in states):
                        break
                    time.sleep(0.03)

                assert max_android == 1
                assert order.index("end:android:a1") < order.index("start:android:a2")
                assert any(x == "end:jellyfin:j1" for x in order)
            finally:
                server.shutdown()
                server.server_close()
                mgr.stop()


class TestBuildRunnerClient:
    def test_submit_local_vs_remote_payload(self, tmp_path: Path) -> None:
        captured: dict = {}

        def fake_http(method: str, url: str, *, token: str = "", payload=None, timeout_s: float = 30.0):  # type: ignore[no-untyped-def]
            captured["method"] = method
            captured["url"] = url
            captured["token"] = token
            captured["payload"] = payload
            return {"job_id": "abc123def456", "status": "queued"}

        fake_settings = {"enabled": True, "enforce_queue": True, "url": "http://127.0.0.1:8765", "token": "t", "timeout_s": 60, "poll_interval_s": 0.1}
        with (
            patch.object(brc, "_load_settings", return_value=fake_settings),
            patch.object(brc, "_http_json", side_effect=fake_http),
            patch.object(brc, "is_self_target", return_value=True),
        ):
            res = brc.submit_build("android", "./gradlew test", cwd=str(tmp_path))
            assert res["job_id"] == "abc123def456"
            assert captured["payload"]["workspace_path"] == str(tmp_path.resolve())

        with (
            patch.object(brc, "_load_settings", return_value=fake_settings),
            patch.object(brc, "_http_json", side_effect=fake_http),
            patch.object(brc, "is_self_target", return_value=False),
            patch.object(brc, "_collect_remote_git_context", return_value=("https://example.com/r.git", "deadbeef", "diff --git a/x b/x")),
        ):
            brc.submit_build("jellyfin", "dotnet build", cwd=str(tmp_path), force_remote=True)
            assert captured["payload"]["git_url"] == "https://example.com/r.git"
            assert captured["payload"]["git_ref"] == "deadbeef"
            assert "diff --git" in captured["payload"]["patch"]
