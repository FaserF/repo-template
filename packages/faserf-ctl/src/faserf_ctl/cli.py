"""CLI entrypoint for `faserf-ctl`."""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
from pathlib import Path
from typing import Any

from faserf_ctl.coverage import evaluate_coverage, render_markdown_report
from faserf_ctl.protocol import ControlClient, ControlTransport
from faserf_ctl.runner import run_flows
from faserf_ctl.transports import AdbTransport, DesktopTransport


def _parse_json_value(raw: str) -> Any:
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        return raw


def _parse_json_object(raw: str) -> dict[str, Any]:
    parsed = json.loads(raw)
    if not isinstance(parsed, dict):
        raise ValueError("Expected a JSON object")
    return parsed


def _build_transport(args: argparse.Namespace) -> ControlTransport:
    target = str(args.target)
    if target == "desktop":
        return DesktopTransport(
            url=args.url,
            token=args.token,
            control_file=Path(args.control_file) if args.control_file else None,
        )
    if target == "adb":
        return AdbTransport(
            serial=args.serial,
            package=args.package,
            receiver=args.receiver,
        )
    raise ValueError(f"Unsupported target: {target}")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="faserf-ctl",
        description="Unified FaserF app control CLI, E2E flow runner, and coverage reporter.",
    )
    parser.add_argument("--target", choices=("desktop", "adb"), default="desktop")
    parser.add_argument("--url", help="Desktop HTTP control endpoint URL")
    parser.add_argument("--token", help="Desktop Bearer token override")
    parser.add_argument("--control-file", help="Path to Desktop control.json")
    parser.add_argument("--serial", help="Android ADB device serial")
    parser.add_argument(
        "--package", default="app.flick.tv", help="Android package name"
    )
    parser.add_argument(
        "--receiver",
        default="app.flick.tv.FaserfConfigReceiver",
        help="Android BroadcastReceiver class",
    )

    sub = parser.add_subparsers(dest="command", required=True)
    for simple in ("ping", "version", "manifest", "routes", "back", "actions"):
        sub.add_parser(simple)

    p_nav = sub.add_parser("navigate")
    p_nav.add_argument("route")
    p_nav.add_argument("--sub", dest="sub_route", default=None)

    p_set = sub.add_parser("settings")
    set_sub = p_set.add_subparsers(dest="settings_cmd", required=True)
    set_sub.add_parser("list")
    p_sget = set_sub.add_parser("get")
    p_sget.add_argument("key")
    p_sset = set_sub.add_parser("set")
    p_sset.add_argument("key")
    p_sset.add_argument("value")
    p_srst = set_sub.add_parser("reset")
    p_srst.add_argument("key", nargs="?", default=None)

    p_act = sub.add_parser("action")
    p_act.add_argument("id")
    p_act.add_argument("--args", dest="action_args", default="{}")

    p_state = sub.add_parser("state")
    p_state.add_argument("scope", nargs="?", default="all")

    p_wait = sub.add_parser("wait")
    p_wait.add_argument("scope")
    p_wait.add_argument("path")
    p_wait.add_argument("equals")
    p_wait.add_argument("--timeout-ms", type=int, default=5000)

    p_snap = sub.add_parser("snapshot")
    p_snap.add_argument("--path", default=None)

    p_logs = sub.add_parser("logs")
    p_logs.add_argument("--tail", type=int, default=100)
    p_logs.add_argument("--level", default=None)

    p_raw = sub.add_parser("raw")
    p_raw.add_argument("cmd")
    p_raw.add_argument("--args", dest="raw_args", default="{}")

    p_run = sub.add_parser("run")
    p_run.add_argument("flows", nargs="+")
    p_run.add_argument(
        "--target", choices=("desktop", "adb"), default=argparse.SUPPRESS
    )
    p_run.add_argument("--out", default=".e2e-out")
    p_run.add_argument("--junit", default=None)

    p_cov = sub.add_parser("coverage")
    p_cov.add_argument("--manifest", required=True)
    p_cov.add_argument("--flows", nargs="+", required=True)
    p_cov.add_argument("--report", default=None)
    p_cov.add_argument("--min-coverage", type=float, default=0.0)

    return parser


async def _dispatch_cli(args: argparse.Namespace) -> int:
    if args.command == "coverage":
        report = evaluate_coverage(Path(args.manifest), [Path(p) for p in args.flows])
        if args.report:
            report_path = Path(args.report)
            report_path.parent.mkdir(parents=True, exist_ok=True)
            content = (
                json.dumps(report.to_dict(), indent=2) + "\n"
                if report_path.suffix.lower() == ".json"
                else render_markdown_report(report)
            )
            report_path.write_text(content, encoding="utf-8")
        print(json.dumps(report.to_dict(), indent=2))
        return 0 if report.overall_percent >= args.min_coverage else 1

    if args.command == "run":
        if getattr(args, "target", None) is None:
            args.target = "desktop"
        client = ControlClient(_build_transport(args))
        summary = await run_flows(
            client,
            [Path(p) for p in args.flows],
            out_dir=Path(args.out),
            junit_path=Path(args.junit) if args.junit else None,
        )
        print(json.dumps(summary.to_dict(), indent=2))
        return 0 if summary.ok else 1

    client = ControlClient(_build_transport(args))
    resp = await _dispatch_protocol_cmd(client, args)
    print(json.dumps(resp.to_dict(), indent=2))
    return 0 if resp.ok else 1


async def _dispatch_protocol_cmd(
    client: ControlClient, args: argparse.Namespace
) -> Any:
    cmd = args.command
    if cmd == "ping":
        return await client.ping()
    if cmd == "version":
        return await client.version()
    if cmd == "manifest":
        return await client.manifest()
    if cmd == "routes":
        return await client.routes_list()
    if cmd == "navigate":
        return await client.navigate(args.route, args.sub_route)
    if cmd == "back":
        return await client.back()
    if cmd == "settings":
        sc = args.settings_cmd
        if sc == "list":
            return await client.settings_list()
        if sc == "get":
            return await client.settings_get(args.key)
        if sc == "set":
            return await client.settings_set(args.key, _parse_json_value(args.value))
        return await client.settings_reset(args.key)
    if cmd == "actions":
        return await client.actions_list()
    if cmd == "action":
        return await client.action(args.id, _parse_json_object(args.action_args))
    if cmd == "state":
        return await client.state(args.scope)
    if cmd == "wait":
        return await client.wait(
            scope=args.scope,
            path=args.path,
            equals=_parse_json_value(args.equals),
            timeout_ms=args.timeout_ms,
        )
    if cmd == "snapshot":
        return await client.snapshot(args.path)
    if cmd == "logs":
        return await client.logs(tail=args.tail, level=args.level)
    if cmd == "raw":
        return await client.send(args.cmd, _parse_json_object(args.raw_args))
    raise ValueError(f"Unhandled command: {cmd}")


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return asyncio.run(_dispatch_cli(args))


if __name__ == "__main__":
    sys.exit(main())
