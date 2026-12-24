"""Tests for YAML flow runner, coverage analyzer, and CLI."""

from __future__ import annotations

import json
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

import pytest
from faserf_ctl.cli import build_parser
from faserf_ctl.coverage import evaluate_coverage, render_markdown_report
from faserf_ctl.protocol import ControlClient, ControlRequest, ControlResponse
from faserf_ctl.runner import interpolate_env, run_flows


class InMemoryTargetTransport:
    def __init__(self, *, inject_crash: bool = False) -> None:
        self.route = "home"
        self.settings: dict[str, Any] = {"theme.mode": "dark"}
        self.actions: list[tuple[str, dict[str, Any]]] = []
        self.inject_crash = inject_crash

    async def send(self, request: ControlRequest) -> ControlResponse:
        cmd = request.cmd
        args = request.args
        if cmd == "navigate":
            self.route = str(args["route"])
            return ControlResponse(request.id, True, {"route": self.route})
        if cmd == "back":
            self.route = "home"
            return ControlResponse(request.id, True, {"route": self.route})
        if cmd == "settings.set":
            self.settings[str(args["key"])] = args["value"]
            return ControlResponse(
                request.id, True, {"key": args["key"], "value": args["value"]}
            )
        if cmd == "settings.reset":
            self.settings["theme.mode"] = "dark"
            return ControlResponse(request.id, True, {"reset": True})
        if cmd == "action":
            self.actions.append((str(args["id"]), dict(args.get("args") or {})))
            return ControlResponse(request.id, True, {"invoked": args["id"]})
        if cmd == "wait":
            return ControlResponse(request.id, True, {"matched": True})
        if cmd == "state":
            return ControlResponse(
                request.id,
                True,
                {"route": self.route, "settings": dict(self.settings)},
            )
        if cmd == "snapshot":
            p = Path(str(args.get("path", "snap.png")))
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(b"FAKEPNG")
            return ControlResponse(request.id, True, {"path": str(p)})
        if cmd == "logs":
            lines = (
                ["FATAL EXCEPTION: main"] if self.inject_crash else ["INFO app ready"]
            )
            return ControlResponse(request.id, True, {"lines": lines})
        return ControlResponse(request.id, True, {})

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        return local_path


@pytest.mark.asyncio
async def test_run_flows_passes_skips_and_writes_junit(tmp_path: Path) -> None:
    flows_dir = tmp_path / "flows"
    flows_dir.mkdir()
    (flows_dir / "01_happy.yaml").write_text(
        """
name: happy-path
steps:
  - navigate: { route: settings, sub: theme }
  - set: { key: theme.mode, value: "${TEST_THEME:-oled}" }
  - action: { id: accounts.sync, args: { force: true } }
  - wait: { scope: all, path: settings.theme.mode, equals: oled, timeout_ms: 1000 }
  - assert_state: { scope: all, path: settings.theme.mode, equals: oled }
  - snapshot: { name: settings-oled }
  - expect_no_crash: { tail: 50 }
  - back: {}
""".strip()
        + "\n",
        encoding="utf-8",
    )
    (flows_dir / "02_env_gated.yaml").write_text(
        """
name: env-gated
skip_if_env_missing: [MISSING_REQUIRED_TOKEN]
steps:
  - navigate: cinema
""".strip()
        + "\n",
        encoding="utf-8",
    )

    transport = InMemoryTargetTransport()
    client = ControlClient(transport)
    out_dir = tmp_path / "out"
    junit_path = out_dir / "junit.xml"
    summary = await run_flows(
        client, [flows_dir], out_dir=out_dir, junit_path=junit_path, env={}
    )

    assert summary.ok
    assert summary.passed == 1
    assert summary.skipped == 1
    assert summary.failed == 0
    assert (out_dir / "summary.json").is_file()
    assert junit_path.is_file()
    root = ET.parse(junit_path).getroot()
    assert root.attrib["tests"] == "2"
    assert root.attrib["skipped"] == "1"


@pytest.mark.asyncio
async def test_expect_no_crash_fails_on_fatal_log(tmp_path: Path) -> None:
    flow = tmp_path / "crash.yaml"
    flow.write_text(
        "name: crash-check\nsteps:\n  - expect_no_crash: {}\n", encoding="utf-8"
    )
    summary = await run_flows(
        ControlClient(InMemoryTargetTransport(inject_crash=True)),
        [flow],
        out_dir=tmp_path / "out",
    )
    assert not summary.ok
    assert summary.failed == 1
    assert "FATAL EXCEPTION" in summary.flows[0].message


def test_coverage_report_and_env_interpolation(tmp_path: Path) -> None:
    assert interpolate_env("${FOO:-bar}", {}) == "bar"
    assert interpolate_env("${FOO:-bar}", {"FOO": "baz"}) == "baz"

    manifest = tmp_path / "manifest.json"
    manifest.write_text(
        json.dumps(
            {
                "appName": "SmartHomeLauncher",
                "platform": "desktop",
                "routes": [{"id": "cinema"}, {"id": "settings"}],
                "settings": [{"key": "theme.mode"}],
                "actions": [{"id": "music.play"}, {"id": "cast.start"}],
            }
        ),
        encoding="utf-8",
    )
    flow = tmp_path / "flow.yaml"
    flow.write_text(
        "name: cov\nsteps:\n  - navigate: cinema\n  - set: { key: theme.mode, value: oled }\n  - action: music.play\n",
        encoding="utf-8",
    )
    report = evaluate_coverage(manifest, [flow])
    assert report.routes.covered == ["cinema"]
    assert report.routes.uncovered == ["settings"]
    assert report.settings.percent == 100.0
    assert report.actions.uncovered == ["cast.start"]
    assert report.overall_percent == 60.0
    md = render_markdown_report(report)
    assert "Uncovered Routes" in md
    assert "`settings`" in md


def test_coverage_route_matching_is_case_insensitive(tmp_path: Path) -> None:
    manifest = tmp_path / "manifest.json"
    manifest.write_text(
        json.dumps(
            {
                "appName": "SmartHomeLauncher",
                "platform": "desktop",
                "routes": [{"id": "CINEMA"}, {"id": "SETTINGS"}],
                "settings": [],
                "actions": [],
            }
        ),
        encoding="utf-8",
    )
    flow = tmp_path / "flow.yaml"
    flow.write_text(
        "name: case-test\nsteps:\n  - navigate: cinema\n  - navigate: { route: Settings }\n",
        encoding="utf-8",
    )
    report = evaluate_coverage(manifest, [flow])
    assert report.routes.covered == ["CINEMA", "SETTINGS"]
    assert report.routes.uncovered == []
    assert report.overall_percent == 100.0


def test_cli_parser_accepts_run_and_direct_commands() -> None:
    parser = build_parser()
    ns1 = parser.parse_args(
        ["--target", "adb", "run", "e2e/flows/android", "--out", ".e2e"]
    )
    assert ns1.target == "adb"
    assert ns1.command == "run"
    ns2 = parser.parse_args(
        ["run", "e2e/flows/desktop", "--target", "desktop", "--junit", "j.xml"]
    )
    assert ns2.target == "desktop"
    assert ns2.junit == "j.xml"
