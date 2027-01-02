#!/usr/bin/env python3
"""Multi-signal exhaustive Android Phone (touch) & Android TV (D-pad) UI crawler."""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
from dataclasses import asdict
from pathlib import Path
from typing import Any

__version__ = "12.7.7"

try:
    from android_ui_crawler_lib import (
        CRASH_RE,
        DESTRUCTIVE_RE,
        ERROR_LOG_RE,
        STUB_RE,
        AdbClient,
        CrawlReport,
        Finding,
        UiNode,
        deduplicate_controls,
        is_allowlisted,
        load_allowlist,
        parse_ui_nodes,
        ui_structural_hash,
    )
except ImportError:
    from scripts.android_ui_crawler_lib import (
        CRASH_RE,
        DESTRUCTIVE_RE,
        ERROR_LOG_RE,
        STUB_RE,
        AdbClient,
        CrawlReport,
        Finding,
        UiNode,
        deduplicate_controls,
        is_allowlisted,
        load_allowlist,
        parse_ui_nodes,
        ui_structural_hash,
    )

DEFAULT_SMOKE_ROUTES = [
    ("home", None),
    ("settings", "section_pixel_os"),
    ("music", None),
    ("cinema", None),
    ("store", "plugins"),
]


def detect_profile(adb: AdbClient, requested: str) -> str:
    if requested in ("phone", "tv"):
        return requested
    features = adb.shell("pm", "list", "features")
    return "tv" if ("android.hardware.type.television" in features or "android.software.leanback" in features) else "phone"


def discover_routes(adb: AdbClient, profile: str, mode: str) -> list[tuple[str, str | None]]:
    if mode == "smoke":
        return list(DEFAULT_SMOKE_ROUTES)
    ok, data = adb.control("manifest")
    if not ok or not isinstance(data, dict):
        return list(DEFAULT_SMOKE_ROUTES)
    routes: list[tuple[str, str | None]] = []
    for entry in data.get("routes", []):
        if not isinstance(entry, dict):
            continue
        rid = str(entry.get("id", "")).strip()
        rprof = str(entry.get("platform", entry.get("profile", "both"))).lower()
        if not rid or rprof not in ("both", "all", "", profile):
            continue
        routes.append((rid, None))
        routes.extend((rid, str(sub)) for sub in (entry.get("subRoutes") or []) if sub)
    return routes or list(DEFAULT_SMOKE_ROUTES)


def ping_telemetry(adb: AdbClient) -> dict[str, Any]:
    ok, data = adb.broadcast("telemetry_ping")
    return data if ok and isinstance(data, dict) else {}


def _is_meaningful_log_line(line: str) -> bool:
    s = line.strip()
    return len(s) >= 8 and not s.startswith("--------- beginning of")


def _diff_log_tail(before: str, after: str) -> str:
    if after.startswith(before):
        return after[len(before):]
    b_lines = before.splitlines()
    a_lines = after.splitlines()
    if not b_lines:
        return after
    max_ov = min(len(b_lines), len(a_lines))
    for ov in range(max_ov, 0, -1):
        if b_lines[-ov:] == a_lines[:ov]:
            if ov == 1 and not _is_meaningful_log_line(b_lines[-1]):
                continue
            return "\n".join(a_lines[ov:])
    # Rolling buffer wrapped completely; anchor from last meaningful line if present
    anchor = next((ln for ln in reversed(b_lines) if _is_meaningful_log_line(ln)), "")
    if anchor:
        for idx in range(len(a_lines) - 1, -1, -1):
            if a_lines[idx] == anchor:
                return "\n".join(a_lines[idx + 1:])
    return after


def evaluate_interaction(
    *,
    adb: AdbClient,
    route_label: str,
    control_label: str,
    before_hash: str,
    after_hash: str,
    before_texts: set[str],
    after_texts: set[str],
    before_ping: dict[str, Any],
    after_ping: dict[str, Any],
    log_before: str,
    log_after: str,
    out_dir: Path,
    report: CrawlReport,
) -> bool:
    """Evaluate click deltas and return True on hard crash/ANR."""
    new_log = _diff_log_tail(log_before, log_after)
    if not adb.pid() or CRASH_RE.search(new_log):
        shot = adb.screencap(out_dir / f"crash_{len(report.findings)}.png")
        cat = "CRASH" if "FATAL" in new_log or not adb.pid() else "ANR"
        report.findings.append(Finding(cat, route_label, control_label, new_log.strip()[:240] or "process exited", shot))
        adb.ensure_app_foreground()
        return True
    focused_pkg = adb.focused_package()
    if focused_pkg and focused_pkg != adb.package:
        report.external_intents += 1
        adb.ensure_app_foreground()
        return False
    stub_hits = [t for t in (after_texts - before_texts) if STUB_RE.search(t)]
    if stub_hits or STUB_RE.search(new_log):
        shot = adb.screencap(out_dir / f"stub_{len(report.findings)}.png")
        report.findings.append(Finding("STUB", route_label, control_label, (stub_hits[0] if stub_hits else "stub log")[:200], shot))
    if ERROR_LOG_RE.search(new_log) or int(after_ping.get("deltaErrors", 0)) > int(before_ping.get("deltaErrors", 0)):
        shot = adb.screencap(out_dir / f"err_{len(report.findings)}.png")
        err_line = next((ln for ln in new_log.splitlines() if ERROR_LOG_RE.search(ln)), "deltaErrors incremented")
        report.findings.append(Finding("ERROR_LOG", route_label, control_label, err_line[:220], shot))
    seq_changed = after_ping.get("eventSeq") != before_ping.get("eventSeq")
    nav_changed = after_ping.get("overlay") != before_ping.get("overlay") or after_ping.get("tab") != before_ping.get("tab")
    if not (seq_changed or nav_changed or after_hash != before_hash or stub_hits or new_log.strip()):
        shot = adb.screencap(out_dir / f"noop_{len(report.findings)}.png")
        report.findings.append(Finding("NO_OP", route_label, control_label, "No UI, state, telemetry, or log delta after click", shot))
    return False


def _trigger(adb: AdbClient, node: UiNode, profile: str, *, touch_jitter: bool = True) -> None:
    if profile == "tv":
        adb.shell("input", "keyevent", "KEYCODE_DPAD_CENTER")
    else:
        cx, cy = node.center
        if touch_jitter:
            # Realistic 3px finger jitter catches Compose PointerEventPass.Main consumption bugs.
            adb.shell("input", "swipe", str(cx), str(cy), str(cx + 3), str(cy + 2), "40")
        else:
            adb.shell("input", "tap", str(cx), str(cy))


def _crawl_phone_home_long_press_menu(
    *,
    adb: AdbClient,
    allowlist: dict[str, Any],
    out_dir: Path,
    report: CrawlReport,
    touch_jitter: bool,
    settle_sec: float,
) -> int:
    """Long-press empty home space to open PhoneHomeLongPressMenu and verify every row."""
    adb.control("navigate", {"route": "home", "sub": ""})
    time.sleep(0.5)
    size_out = adb.shell("wm", "size")
    m = re.search(r"(\d+)x(\d+)", size_out)
    w, h = (int(m.group(1)), int(m.group(2))) if m else (1080, 1920)
    lx, ly = str(w // 2), str(int(h * 0.36))
    adb.shell("input", "swipe", lx, ly, lx, ly, "650")
    time.sleep(0.6)
    menu_nodes = parse_ui_nodes(adb.dump_ui_xml())
    menu_controls = [
        n for n in deduplicate_controls(menu_nodes, "phone", max_per_group=1)
        if not is_allowlisted(n, allowlist) and not DESTRUCTIVE_RE.search(n.label)
    ]
    tested = 0
    for node in menu_controls:
        before_ping, log_before = ping_telemetry(adb), adb.logcat_tail(60)
        _trigger(adb, node, "phone", touch_jitter=touch_jitter)
        time.sleep(settle_sec)
        after_nodes = parse_ui_nodes(adb.dump_ui_xml())
        evaluate_interaction(
            adb=adb, route_label="home#longpress_menu", control_label=node.label,
            before_hash=ui_structural_hash(menu_nodes), after_hash=ui_structural_hash(after_nodes),
            before_texts={n.label for n in menu_nodes if n.label}, after_texts={n.label for n in after_nodes if n.label},
            before_ping=before_ping, after_ping=ping_telemetry(adb),
            log_before=log_before, log_after=adb.logcat_tail(60), out_dir=out_dir, report=report,
        )
        report.controls_tested += 1
        tested += 1
        adb.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.3)
        adb.control("navigate", {"route": "home", "sub": ""})
        time.sleep(0.4)
        adb.shell("input", "swipe", lx, ly, lx, ly, "650")
        time.sleep(0.5)
        menu_nodes = parse_ui_nodes(adb.dump_ui_xml())
    adb.shell("input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.25)
    return tested


def _check_tv_focus_trap(adb: AdbClient, route_label: str, out_dir: Path, report: CrawlReport) -> None:
    f0 = next((n.signature for n in parse_ui_nodes(adb.dump_ui_xml()) if n.focused), "")
    if not f0:
        return
    for key in ("KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_LEFT", "KEYCODE_DPAD_UP"):
        adb.shell("input", "keyevent", key)
        time.sleep(0.25)
        fn = next((n.signature for n in parse_ui_nodes(adb.dump_ui_xml()) if n.focused), "")
        if fn and fn != f0:
            return
    shot = adb.screencap(out_dir / f"focustrap_{len(report.findings)}.png")
    report.findings.append(Finding("FOCUS_TRAP", route_label, f0[:80], "D-pad focus unchanged across all 4 directions", shot))


def run_crawl(
    *,
    adb: AdbClient,
    profile: str,
    mode: str,
    budget_sec: int,
    out_dir: Path,
    allowlist: dict[str, Any],
    destructive_phase: bool,
    settle_sec: float = 0.4,
    touch_jitter: bool = True,
) -> CrawlReport:
    out_dir.mkdir(parents=True, exist_ok=True)
    report = CrawlReport(profile=profile, mode=mode, package=adb.package, started_at=time.time())
    backup_path = f"/sdcard/cevlon_crawl_backup_{int(time.time())}.json"
    backup_ok = False
    consecutive_crashes = 0
    deferred: list[tuple[str, str | None, UiNode]] = []
    deadline = time.time() + max(15, budget_sec)
    try:
        adb.ensure_app_foreground()
        time.sleep(1.5)
        adb.broadcast("setup_skip", {"permanent": "false"})
        adb.broadcast("telemetry_reset")
        if destructive_phase:
            backup_ok, _ = adb.broadcast("export_full_config", {"path": backup_path}, timeout=30.0)
        for route, sub in discover_routes(adb, profile, mode):
            if time.time() >= deadline:
                break
            route_label = f"{route}:{sub}" if sub else route
            adb.control("navigate", {"route": route, "sub": sub or ""})
            time.sleep(0.5)
            report.routes_visited += 1
            adb.screencap(out_dir / f"route_{route_label.replace(':', '_').replace('.', '_')}.png")
            if profile == "tv":
                _check_tv_focus_trap(adb, route_label, out_dir, report)
            nodes = parse_ui_nodes(adb.dump_ui_xml())
            controls = deduplicate_controls(nodes, profile, max_per_group=1 if mode == "smoke" else 2)
            tested_here = 0
            for idx, node in enumerate(controls):
                if time.time() >= deadline:
                    break
                if is_allowlisted(node, allowlist):
                    report.controls_skipped_allowlist += 1
                    continue
                if DESTRUCTIVE_RE.search(node.label):
                    report.controls_deferred_destructive += 1
                    deferred.append((route, sub, node))
                    continue
                before_ping, log_before = ping_telemetry(adb), adb.logcat_tail(60)
                _trigger(adb, node, profile, touch_jitter=touch_jitter)
                time.sleep(settle_sec)
                after_nodes = parse_ui_nodes(adb.dump_ui_xml())
                crashed = evaluate_interaction(
                    adb=adb, route_label=route_label, control_label=node.label,
                    before_hash=ui_structural_hash(nodes), after_hash=ui_structural_hash(after_nodes),
                    before_texts={n.label for n in nodes if n.label}, after_texts={n.label for n in after_nodes if n.label},
                    before_ping=before_ping, after_ping=ping_telemetry(adb),
                    log_before=log_before, log_after=adb.logcat_tail(60), out_dir=out_dir, report=report,
                )
                report.controls_tested += 1
                tested_here += 1
                if crashed:
                    consecutive_crashes += 1
                    break
                consecutive_crashes = 0
                if idx + 1 >= len(controls) or time.time() >= deadline:
                    continue
                adb.shell("input", "keyevent", "KEYCODE_BACK")
                adb.control("navigate", {"route": route, "sub": sub or ""})
                time.sleep(0.25)
                if profile == "tv":
                    for _ in range(min(idx + 1, 12)):
                        if time.time() >= deadline:
                            break
                        adb.shell("input", "keyevent", "KEYCODE_DPAD_RIGHT")
            report.route_summaries.append({"route": route_label, "controls_tested": tested_here})
            if consecutive_crashes >= 3:
                break
        if profile == "phone" and time.time() < deadline:
            lp_tested = _crawl_phone_home_long_press_menu(
                adb=adb, allowlist=allowlist, out_dir=out_dir, report=report,
                touch_jitter=touch_jitter, settle_sec=settle_sec,
            )
            report.route_summaries.append({"route": "home#longpress_menu", "controls_tested": lp_tested})
        if destructive_phase and deferred and time.time() < deadline + 45:
            for route, sub, node in deferred[:10]:
                if time.time() >= deadline + 45:
                    break
                route_label = f"{route}:{sub}" if sub else route
                adb.control("navigate", {"route": route, "sub": sub or ""})
                time.sleep(0.4)
                before_nodes = parse_ui_nodes(adb.dump_ui_xml())
                before_ping, log_before = ping_telemetry(adb), adb.logcat_tail(60)
                _trigger(adb, node, profile, touch_jitter=touch_jitter)
                time.sleep(settle_sec)
                after_nodes = parse_ui_nodes(adb.dump_ui_xml())
                evaluate_interaction(
                    adb=adb, route_label=f"{route_label}#destructive", control_label=node.label,
                    before_hash=ui_structural_hash(before_nodes), after_hash=ui_structural_hash(after_nodes),
                    before_texts={n.label for n in before_nodes if n.label}, after_texts={n.label for n in after_nodes if n.label},
                    before_ping=before_ping, after_ping=ping_telemetry(adb),
                    log_before=log_before, log_after=adb.logcat_tail(60), out_dir=out_dir, report=report,
                )
                report.destructive_tested += 1
    finally:
        if destructive_phase and backup_ok:
            report.backup_restored, _ = adb.broadcast("import_full_config", {"path": backup_path, "mode": "replace"}, timeout=30.0)
        if destructive_phase:
            if not backup_ok or report.backup_restored:
                adb.shell("rm", "-f", backup_path)
            else:
                print(f"WARNING: backup restore failed; preserving {backup_path} on device", file=sys.stderr)
        report.duration_sec = round(time.time() - report.started_at, 2)
    return report


def write_reports(report: CrawlReport, out_dir: Path, junit_path: Path | None = None) -> tuple[Path, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = {}
    for f in report.findings:
        counts[f.category] = counts.get(f.category, 0) + 1
    json_path = out_dir / "crawl-report.json"
    payload = asdict(report)
    payload["finding_counts"] = counts
    json_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    md_lines = [
        f"### Android UI Crawl Report (`{report.profile}` / `{report.mode}`)",
        f"- Duration: `{report.duration_sec}s` | Routes: `{report.routes_visited}` | Controls tested: `{report.controls_tested}` | Destructive: `{report.destructive_tested}` | External intents: `{report.external_intents}` | Backup restored: `{report.backup_restored}`",
        f"- Finding counts: `{counts or {'NONE': 0}}`",
    ]
    if report.findings:
        md_lines.extend(["", "| Category | Route | Control | Detail |", "|---|---|---|---|"])
        for f in report.findings[:60]:
            md_lines.append(f"| `{f.category}` | `{f.route}` | `{f.control}` | {f.detail.replace('|', '/')} |")
    md_path = out_dir / "crawl-report.md"
    md_path.write_text("\n".join(md_lines) + "\n", encoding="utf-8")
    summary_env = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_env:
        with open(summary_env, "a", encoding="utf-8") as fh:
            fh.write("\n".join(md_lines) + "\n")
    if junit_path:
        junit_path.parent.mkdir(parents=True, exist_ok=True)
        failures = "".join(
            f'<testcase classname="crawl.{f.category}" name="{f.route}:{f.control}"><failure message="{f.category}">'
            f'{f.detail.replace("&", "&amp;").replace("<", "&lt;")}</failure></testcase>'
            for f in report.findings
        )
        junit_path.write_text(f'<testsuite name="android-ui-crawl" tests="{max(1, report.controls_tested + len(report.findings))}" failures="{len(report.findings)}">{failures}</testsuite>', encoding="utf-8")
    return json_path, md_path


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Multi-signal Android Phone & TV UI crawler")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--package", default="de.fabiseitz.launcher")
    parser.add_argument("--activity", default="de.fabiseitz.launcher/app.flick.tv.MainActivity")
    parser.add_argument("--profile", choices=("auto", "phone", "tv"), default="auto")
    parser.add_argument("--mode", choices=("smoke", "exhaustive"), default="smoke")
    parser.add_argument("--budget-sec", type=int, default=0)
    parser.add_argument("--out", default=".e2e-out-crawl")
    parser.add_argument("--junit", default=None)
    parser.add_argument("--allowlist", default="e2e/crawl_allowlist.json")
    parser.add_argument("--destructive-phase", action="store_true")
    parser.add_argument("--touch-jitter", dest="touch_jitter", action="store_true", default=True)
    parser.add_argument("--no-touch-jitter", dest="touch_jitter", action="store_false")
    parser.add_argument("--fail-on", default=None)
    args = parser.parse_args(argv)
    budget = args.budget_sec or (90 if args.mode == "smoke" else 270)
    fail_on_str = args.fail_on if args.fail_on is not None else ("crash,anr,stub,no_op" if args.mode == "exhaustive" else "crash,anr")
    fail_cats = {c.strip().upper() for c in fail_on_str.split(",") if c.strip()}
    adb = AdbClient(args.serial, args.package, args.activity)
    profile = detect_profile(adb, args.profile)
    allowlist = load_allowlist(Path(args.allowlist) if args.allowlist else None)
    out_dir = Path(args.out)
    report = run_crawl(adb=adb, profile=profile, mode=args.mode, budget_sec=budget, out_dir=out_dir, allowlist=allowlist, destructive_phase=args.destructive_phase, touch_jitter=args.touch_jitter)
    write_reports(report, out_dir, Path(args.junit) if args.junit else None)
    hit = [f for f in report.findings if f.category.upper() in fail_cats]
    print(f"[crawl] profile={profile} mode={args.mode} routes={report.routes_visited} controls={report.controls_tested} findings={len(report.findings)} gating_hits={len(hit)}")
    return 1 if hit else 0


if __name__ == "__main__":
    sys.exit(main())
