"""Generic multi-signal Android Phone (touch) & TV (D-pad) ADB UI crawler."""

from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

STUB_RE = re.compile(
    r"\b(coming soon|not implemented|not supported|todo|placeholder|stub|"
    r"demn[aä]chst|nicht implementiert|nicht unterst[uü]tzt|unimplemented)\b",
    re.IGNORECASE,
)
DESTRUCTIVE_RE = re.compile(
    r"(logout|sign.?out|abmelden|factory|reset.?all|zur[uü]cksetzen|"
    r"delete|l[oö]schen|wipe|clear.?data|uninstall|deinstallieren|reboot|shutdown)",
    re.IGNORECASE,
)
CRASH_RE = re.compile(r"(FATAL EXCEPTION|ANR in |Process .* has died)", re.IGNORECASE)
ERROR_LOG_RE = re.compile(r"(\bE/|\bERROR\b|Exception:|SETTING_ERROR)", re.IGNORECASE)
BOUNDS_RE = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")
DATA_RE = re.compile(r'data="(.*)"\s*$', re.DOTALL)
FOCUSED_PKG_RE = re.compile(r"(?:mCurrentFocus|mFocusedApp)=.*?\s+([A-Za-z0-9._]+)/")
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


def extract_png_bytes(data: bytes) -> bytes:
    """Strip any vendor stdout preamble preceding the PNG magic signature."""
    idx = data.find(PNG_MAGIC)
    if idx < 0:
        raise ValueError("PNG magic header not found in screencap output")
    return data[idx:]


@dataclass
class UiNode:
    text: str
    desc: str
    res_id: str
    cls: str
    bounds: tuple[int, int, int, int]
    clickable: bool
    checkable: bool
    focusable: bool
    focused: bool
    enabled: bool
    checked: bool
    selected: bool
    parent_sig: str

    @property
    def label(self) -> str:
        return (self.text or self.desc or self.res_id.split("/")[-1] or self.cls.split(".")[-1]).strip()

    @property
    def center(self) -> tuple[int, int]:
        return ((self.bounds[0] + self.bounds[2]) // 2, (self.bounds[1] + self.bounds[3]) // 2)

    @property
    def group_key(self) -> str:
        return f"{self.cls}|{self.res_id}|{self.parent_sig}"

    @property
    def signature(self) -> str:
        return f"{self.cls}|{self.res_id}|{self.label}|{self.bounds}"


@dataclass
class CrawlFinding:
    category: str
    route: str
    control: str
    detail: str
    screenshot: str = ""


@dataclass
class CrawlReport:
    profile: str
    mode: str
    package: str
    started_at: float
    duration_sec: float = 0.0
    routes_visited: int = 0
    controls_tested: int = 0
    controls_skipped_allowlist: int = 0
    controls_deferred_destructive: int = 0
    external_intents: int = 0
    destructive_tested: int = 0
    backup_restored: bool = False
    findings: list[CrawlFinding] = field(default_factory=list)
    route_summaries: list[dict[str, Any]] = field(default_factory=list)


class CrawlAdbClient:
    """Thin synchronous ADB client for UI crawling."""

    def __init__(
        self,
        *,
        serial: str | None,
        package: str,
        activity: str | None = None,
        receiver: str = "app.flick.tv.FaserfConfigReceiver",
    ) -> None:
        self.serial = serial
        self.package = package
        self.activity = activity or f"{package}/app.flick.tv.MainActivity"
        self.receiver = receiver

    def _base(self) -> list[str]:
        return ["adb", "-s", self.serial] if self.serial else ["adb"]

    def run(self, *args: str, timeout: float = 20.0, text: bool = True) -> subprocess.CompletedProcess[Any]:
        return subprocess.run(
            [*self._base(), *args],
            capture_output=True,
            text=text,
            encoding="utf-8" if text else None,
            errors="replace" if text else None,
            timeout=timeout,
            check=False,
        )

    def shell(self, *args: str, timeout: float = 20.0) -> str:
        return str(self.run("shell", *args, timeout=timeout).stdout or "")

    def broadcast(self, cmd: str, extras: dict[str, str] | None = None, timeout: float = 20.0) -> tuple[bool, dict[str, Any]]:
        argv = ["shell", "am", "broadcast", "-n", f"{self.package}/{self.receiver}", "-a", f"{self.package}.CONFIG_CMD", "--es", "cmd", cmd]
        for k, v in (extras or {}).items():
            argv.extend(["--es", k, v])
        out = str(self.run(*argv, timeout=timeout).stdout or "")
        match = DATA_RE.search(out.strip())
        if not match:
            return False, {"ok": False, "raw": out[:300]}
        try:
            data = json.loads(match.group(1).strip())
            return bool(data.get("ok", False)), data
        except json.JSONDecodeError:
            return False, {"ok": False, "raw": match.group(1)[:300]}

    def control(self, method: str, params: dict[str, Any] | None = None, timeout: float = 20.0) -> tuple[bool, Any]:
        req = {"id": f"crawl_{int(time.time() * 1000)}", "method": method, "params": params or {}}
        b64 = base64.b64encode(json.dumps(req, separators=(",", ":")).encode("utf-8")).decode("ascii")
        ok, payload = self.broadcast("control", {"json": b64}, timeout=timeout)
        return (bool(payload.get("ok", False)), payload.get("data", payload)) if ok else (False, payload)

    def dump_ui_xml(self) -> str:
        self.shell("uiautomator", "dump", "/sdcard/faserf_crawl_ui.xml", timeout=15.0)
        return self.shell("cat", "/sdcard/faserf_crawl_ui.xml", timeout=10.0)

    def screencap(self, dest: Path) -> str:
        dest.parent.mkdir(parents=True, exist_ok=True)
        res = self.run("exec-out", "screencap", "-p", timeout=15.0, text=False)
        if res.returncode == 0 and res.stdout:
            try:
                png = extract_png_bytes(res.stdout)
            except ValueError:
                return ""
            dest.write_bytes(png)
            return str(dest)
        return ""

    def pid(self) -> str:
        return self.shell("pidof", self.package).strip()

    def focused_package(self) -> str:
        for line in self.shell("dumpsys", "window").splitlines():
            if "mCurrentFocus=" in line or "mFocusedApp=" in line:
                m = FOCUSED_PKG_RE.search(line)
                if m:
                    return m.group(1)
        return ""

    def ensure_app_foreground(self) -> None:
        self.shell("am", "start", "-W", "-n", self.activity, timeout=20.0)

    def logcat_tail(self, lines: int = 60) -> str:
        return self.shell("logcat", "-d", "-t", str(lines), "-b", "main,system,crash", timeout=10.0)


def parse_ui_nodes(xml_text: str) -> list[UiNode]:
    """Parse uiautomator XML into filtered UiNode records."""
    if not xml_text or "<node" not in xml_text:
        return []
    start = xml_text.find("<hierarchy")
    if start < 0:
        start = xml_text.find("<node")
    try:
        root = ET.fromstring(xml_text[start:])
    except ET.ParseError:
        return []
    nodes: list[UiNode] = []

    def walk(elem: ET.Element, parent_sig: str) -> None:
        attrib = elem.attrib
        cls, res_id = attrib.get("class", ""), attrib.get("resource-id", "")
        next_parent = parent_sig
        if elem.tag == "node":
            bm = BOUNDS_RE.match(attrib.get("bounds", ""))
            bounds = (int(bm.group(1)), int(bm.group(2)), int(bm.group(3)), int(bm.group(4))) if bm else (0, 0, 0, 0)
            if bounds[2] - bounds[0] > 4 and bounds[3] - bounds[1] > 4:
                nodes.append(UiNode(
                    text=attrib.get("text", ""),
                    desc=attrib.get("content-desc", ""),
                    res_id=res_id,
                    cls=cls,
                    bounds=bounds,
                    clickable=attrib.get("clickable") == "true",
                    checkable=attrib.get("checkable") == "true",
                    focusable=attrib.get("focusable") == "true",
                    focused=attrib.get("focused") == "true",
                    enabled=attrib.get("enabled", "true") == "true",
                    checked=attrib.get("checked") == "true",
                    selected=attrib.get("selected") == "true",
                    parent_sig=parent_sig,
                ))
            next_parent = f"{cls.split('.')[-1]}:{res_id.split('/')[-1]}"
        for child in elem:
            walk(child, next_parent)

    walk(root, "root")
    return nodes


def ui_structural_hash(nodes: list[UiNode]) -> str:
    payload = "|".join(f"{n.cls}:{n.text}:{n.desc}:{int(n.checked)}:{int(n.selected)}:{n.bounds}" for n in nodes)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:16]


def load_allowlist(path: Path | None) -> dict[str, Any]:
    if path and path.is_file():
        return json.loads(path.read_text(encoding="utf-8"))
    return {"exact_labels": [], "label_patterns": [], "resource_id_patterns": [], "ignore_classes": []}


def is_allowlisted(node: UiNode, allowlist: dict[str, Any]) -> bool:
    if not node.enabled or node.cls in set(allowlist.get("ignore_classes", [])):
        return True
    label = node.label
    if label in set(allowlist.get("exact_labels", [])):
        return True
    if any(re.search(pat, label, re.IGNORECASE) for pat in allowlist.get("label_patterns", [])):
        return True
    return bool(node.res_id and any(re.search(pat, node.res_id, re.IGNORECASE) for pat in allowlist.get("resource_id_patterns", [])))


def deduplicate_controls(nodes: list[UiNode], profile: str, max_per_group: int = 2) -> list[UiNode]:
    candidates = [n for n in nodes if (n.clickable or n.checkable or (profile == "tv" and n.focusable))]
    counts: dict[str, int] = {}
    out: list[UiNode] = []
    seen: set[str] = set()
    for n in candidates:
        if n.signature in seen or counts.get(n.group_key, 0) >= max_per_group:
            continue
        seen.add(n.signature)
        counts[n.group_key] = counts.get(n.group_key, 0) + 1
        out.append(n)
    return out


def detect_profile(adb: Any, requested: str) -> str:
    if requested in ("phone", "tv"):
        return requested
    features = adb.shell("pm", "list", "features")
    return "tv" if ("android.hardware.type.television" in features or "android.software.leanback" in features) else "phone"


def evaluate_interaction(
    *,
    adb: Any,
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
    """Evaluate click deltas and return True if a crash or ANR occurred."""
    new_log = log_after[len(log_before):] if log_after.startswith(log_before) else log_after
    if not adb.pid() or CRASH_RE.search(new_log):
        shot = adb.screencap(out_dir / f"crash_{len(report.findings)}.png")
        cat = "CRASH" if "FATAL" in new_log or not adb.pid() else "ANR"
        report.findings.append(CrawlFinding(cat, route_label, control_label, new_log.strip()[:240] or "process exited", shot))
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
        report.findings.append(CrawlFinding("STUB", route_label, control_label, (stub_hits[0] if stub_hits else "stub log")[:200], shot))
    if ERROR_LOG_RE.search(new_log) or int(after_ping.get("deltaErrors", 0)) > int(before_ping.get("deltaErrors", 0)):
        shot = adb.screencap(out_dir / f"err_{len(report.findings)}.png")
        err_line = next((ln for ln in new_log.splitlines() if ERROR_LOG_RE.search(ln)), "deltaErrors incremented")
        report.findings.append(CrawlFinding("ERROR_LOG", route_label, control_label, err_line[:220], shot))
    seq_changed = after_ping.get("eventSeq") != before_ping.get("eventSeq")
    nav_changed = after_ping.get("overlay") != before_ping.get("overlay") or after_ping.get("tab") != before_ping.get("tab")
    if not (seq_changed or nav_changed or after_hash != before_hash or stub_hits or new_log.strip()):
        shot = adb.screencap(out_dir / f"noop_{len(report.findings)}.png")
        report.findings.append(CrawlFinding("NO_OP", route_label, control_label, "No UI, state, telemetry, or log delta after click", shot))
    return False


def run_crawl(
    *,
    adb: Any,
    profile: str,
    mode: str,
    budget_sec: int,
    out_dir: Path,
    allowlist: dict[str, Any],
    destructive_phase: bool = False,
    settle_sec: float = 0.4,
) -> CrawlReport:
    """Run multi-signal ADB UI crawl and return structured CrawlReport."""
    out_dir.mkdir(parents=True, exist_ok=True)
    report = CrawlReport(profile=profile, mode=mode, package=adb.package, started_at=time.time())
    backup_path = f"/sdcard/faserf_crawl_backup_{int(time.time())}.json"
    backup_ok = False
    deferred: list[tuple[str, str | None, UiNode]] = []
    deadline = time.time() + max(15, budget_sec)
    try:
        adb.ensure_app_foreground()
        time.sleep(1.0)
        adb.broadcast("setup_skip", {"permanent": "false"})
        adb.broadcast("telemetry_reset")
        if destructive_phase:
            backup_ok, _ = adb.broadcast("export_full_config", {"path": backup_path}, timeout=30.0)
        ok, manifest = adb.control("manifest")
        routes: list[tuple[str, str | None]] = [("home", None)]
        if ok and isinstance(manifest, dict) and mode == "exhaustive":
            routes = []
            for entry in manifest.get("routes", []):
                if not isinstance(entry, dict):
                    continue
                rid = str(entry.get("id", "")).strip()
                rprof = str(entry.get("platform", entry.get("profile", "both"))).lower()
                if rid and rprof in ("both", "all", "", profile):
                    routes.append((rid, None))
                    routes.extend((rid, str(sub)) for sub in (entry.get("subRoutes") or []) if sub)
        for route, sub in (routes or [("home", None)]):
            if time.time() >= deadline:
                break
            route_label = f"{route}:{sub}" if sub else route
            adb.control("navigate", {"route": route, "sub": sub or ""})
            time.sleep(0.4)
            report.routes_visited += 1
            nodes = parse_ui_nodes(adb.dump_ui_xml())
            controls = deduplicate_controls(nodes, profile, max_per_group=1 if mode == "smoke" else 2)
            tested_here = 0
            for node in controls:
                if time.time() >= deadline:
                    break
                if is_allowlisted(node, allowlist):
                    report.controls_skipped_allowlist += 1
                    continue
                if DESTRUCTIVE_RE.search(node.label):
                    report.controls_deferred_destructive += 1
                    deferred.append((route, sub, node))
                    continue
                ok_p, bp = adb.broadcast("telemetry_ping")
                log_before = adb.logcat_tail(60)
                if profile == "tv":
                    adb.shell("input", "keyevent", "KEYCODE_DPAD_CENTER")
                else:
                    cx, cy = node.center
                    adb.shell("input", "tap", str(cx), str(cy))
                time.sleep(settle_sec)
                after_nodes = parse_ui_nodes(adb.dump_ui_xml())
                ok_ap, ap = adb.broadcast("telemetry_ping")
                evaluate_interaction(
                    adb=adb, route_label=route_label, control_label=node.label,
                    before_hash=ui_structural_hash(nodes), after_hash=ui_structural_hash(after_nodes),
                    before_texts={n.label for n in nodes if n.label}, after_texts={n.label for n in after_nodes if n.label},
                    before_ping=bp if ok_p else {}, after_ping=ap if ok_ap else {},
                    log_before=log_before, log_after=adb.logcat_tail(60), out_dir=out_dir, report=report,
                )
                report.controls_tested += 1
                tested_here += 1
                adb.shell("input", "keyevent", "KEYCODE_BACK")
                adb.control("navigate", {"route": route, "sub": sub or ""})
            report.route_summaries.append({"route": route_label, "controls_tested": tested_here})
    finally:
        if destructive_phase and backup_ok:
            report.backup_restored, _ = adb.broadcast("import_full_config", {"path": backup_path, "mode": "replace"}, timeout=30.0)
        report.duration_sec = round(time.time() - report.started_at, 2)
    return report


def write_crawl_reports(report: CrawlReport, out_dir: Path, junit_path: Path | None = None) -> tuple[Path, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = {}
    for f in report.findings:
        counts[f.category] = counts.get(f.category, 0) + 1
    jp = out_dir / "crawl-report.json"
    jp.write_text(json.dumps({**asdict(report), "finding_counts": counts}, indent=2), encoding="utf-8")
    md = [
        f"### faserf-ctl Crawl Report (`{report.profile}` / `{report.mode}`)",
        f"- Duration: `{report.duration_sec}s` | Routes: `{report.routes_visited}` | Controls: `{report.controls_tested}` | Findings: `{counts or {'NONE': 0}}`",
    ]
    mp = out_dir / "crawl-report.md"
    mp.write_text("\n".join(md) + "\n", encoding="utf-8")
    summary_env = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_env:
        with open(summary_env, "a", encoding="utf-8") as fh:
            fh.write("\n".join(md) + "\n")
    if junit_path:
        junit_path.parent.mkdir(parents=True, exist_ok=True)
        failures = "".join(
            f'<testcase classname="crawl.{f.category}" name="{f.route}:{f.control}"><failure message="{f.category}">'
            f'{f.detail.replace("&", "&amp;").replace("<", "&lt;")}</failure></testcase>'
            for f in report.findings
        )
        junit_path.write_text(f'<testsuite name="faserf-ctl-crawl" tests="{max(1, report.controls_tested + len(report.findings))}" failures="{len(report.findings)}">{failures}</testsuite>', encoding="utf-8")
    return jp, mp
