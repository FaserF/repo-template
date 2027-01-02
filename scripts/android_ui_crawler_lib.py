"""Helper models, XML parser, allowlist, deduplication, and ADB client for android_ui_crawler."""
from __future__ import annotations

import base64
import hashlib
import json
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

__version__ = "12.7.7"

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
PLAYING_STATE_RE = re.compile(r"\bPlaybackState\s*\{[^}]*\bstate=(?:PLAYING\(3\)|3)\b")
SESSION_PKG_RE = re.compile(r"^\s*(?:Media session:\s*([A-Za-z0-9._]+)/|package=([A-Za-z0-9._]+)\s*$)")
SESSION_DESC_RE = re.compile(r"\bdescription=([^\r\n]+)")
MUSIC_ACTIVE_RE = re.compile(r"\bisMusicActive\s*[:=]\s*(true|false)\b", re.IGNORECASE)


def extract_png_bytes(data: bytes) -> bytes:
    """Strip any vendor stdout preamble preceding the PNG magic signature."""
    idx = data.find(PNG_MAGIC)
    if idx < 0:
        raise ValueError("PNG magic header not found in screencap output")
    return data[idx:]


def probe_media_playback(adb: Any) -> dict[str, Any]:
    """Probe dumpsys media_session and dumpsys audio for active media playback."""
    media_out = adb.shell("dumpsys", "media_session", timeout=10.0)
    audio_out = adb.shell("dumpsys", "audio", timeout=10.0)
    music_match = MUSIC_ACTIVE_RE.search(audio_out)
    music_active = bool(music_match and music_match.group(1).lower() == "true")

    sessions: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None
    for line in media_out.splitlines():
        pkg_m = SESSION_PKG_RE.match(line)
        if pkg_m:
            is_header = pkg_m.group(1) is not None
            pkg = pkg_m.group(1) or pkg_m.group(2)
            if current is None or is_header or current["playing"] or current["title"] or (current["package"] and current["package"] != pkg):
                if current is not None and (current["package"] or current["playing"] or current["title"]):
                    sessions.append(current)
                current = {"package": pkg, "playing": False, "title": ""}
            elif not current["package"]:
                current["package"] = pkg
            continue
        if PLAYING_STATE_RE.search(line):
            if current is None:
                current = {"package": "", "playing": True, "title": ""}
            else:
                current["playing"] = True
        if current is None:
            continue
        desc_m = SESSION_DESC_RE.search(line)
        if desc_m:
            desc = desc_m.group(1).strip()
            if desc and desc.lower() != "null":
                current["title"] = desc
    if current is not None and (current["package"] or current["playing"] or current["title"]):
        sessions.append(current)

    active = next((s for s in sessions if s["playing"]), None)
    if active is None and sessions:
        active = next((s for s in sessions if s["title"]), sessions[0])
    session_playing = bool(active and active["playing"])
    return {
        "playing": session_playing or music_active,
        "session_playing": session_playing,
        "music_active": music_active,
        "package": active["package"] if active else "",
        "title": active["title"] if active else "",
    }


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
class Finding:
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
    findings: list[Finding] = field(default_factory=list)
    route_summaries: list[dict[str, Any]] = field(default_factory=list)


class AdbClient:
    def __init__(self, serial: str | None, package: str, activity: str, receiver: str = "app.flick.tv.FaserfConfigReceiver") -> None:
        self.serial = serial
        self.package = package
        self.activity = activity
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
        parts = ["am", "broadcast", "-n", f"{self.package}/{self.receiver}", "-a", f"{self.package}.CONFIG_CMD", "--es", "cmd", cmd]
        for k, v in (extras or {}).items():
            parts.extend(["--es", k, str(v)])
        out = str(self.run("shell", shlex.join(parts), timeout=timeout).stdout or "")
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
        self.shell("uiautomator", "dump", "/sdcard/cevlon_crawl_ui.xml", timeout=15.0)
        return self.shell("cat", "/sdcard/cevlon_crawl_ui.xml", timeout=10.0)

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

    def logcat_tail(self, lines: int = 80) -> str:
        return self.shell("logcat", "-d", "-t", str(lines), "-b", "main,system,crash", timeout=10.0)


def parse_ui_nodes(xml_text: str) -> list[UiNode]:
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
