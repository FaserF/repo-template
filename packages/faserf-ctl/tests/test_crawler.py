"""Unit tests for faserf_ctl.crawler."""

from __future__ import annotations

import json
from pathlib import Path

from faserf_ctl.crawler import (
    CrawlReport,
    deduplicate_controls,
    evaluate_interaction,
    parse_ui_nodes,
    run_crawl,
    ui_structural_hash,
    write_crawl_reports,
)

XML = """<hierarchy rotation="0">
  <node class="android.widget.LinearLayout" resource-id="root" bounds="[0,0][1080,1920]" clickable="false" enabled="true">
    <node class="android.widget.Button" text="Open" resource-id="pkg:id/b1" bounds="[10,10][200,80]" clickable="true" focusable="true" enabled="true" />
    <node class="android.widget.Button" text="Item 1" resource-id="pkg:id/item" bounds="[10,100][200,180]" clickable="true" enabled="true" />
    <node class="android.widget.Button" text="Item 2" resource-id="pkg:id/item" bounds="[210,100][400,180]" clickable="true" enabled="true" />
    <node class="android.widget.Button" text="Item 3" resource-id="pkg:id/item" bounds="[410,100][600,180]" clickable="true" enabled="true" />
  </node>
</hierarchy>"""


class _FakeAdb:
    package = "de.fabiseitz.launcher"

    def __init__(self) -> None:
        self.broadcasts: list[str] = []
        self.focused_pkg = self.package

    def shell(self, *args: str, timeout: float = 20.0) -> str:
        return ""

    def broadcast(self, cmd: str, extras: dict[str, str] | None = None, timeout: float = 20.0) -> tuple[bool, dict]:
        self.broadcasts.append(cmd)
        return True, {"ok": True, "eventSeq": 1, "overlay": "None", "tab": "ForYou", "deltaErrors": 0}

    def control(self, method: str, params: dict | None = None, timeout: float = 20.0) -> tuple[bool, dict]:
        return True, {"routes": [{"id": "home", "platform": "both"}]}

    def dump_ui_xml(self) -> str:
        return XML

    def screencap(self, dest: Path) -> str:
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(b"png")
        return str(dest)

    def pid(self) -> str:
        return "42"

    def focused_package(self) -> str:
        return self.focused_pkg

    def ensure_app_foreground(self) -> None:
        pass

    def logcat_tail(self, lines: int = 60) -> str:
        return ""


def test_parse_dedup_and_noop(tmp_path: Path) -> None:
    nodes = parse_ui_nodes(XML)
    deduped = deduplicate_controls(nodes, "phone", max_per_group=2)
    assert len([n for n in deduped if n.res_id == "pkg:id/item"]) == 2
    rep = CrawlReport(profile="phone", mode="exhaustive", package="de.fabiseitz.launcher", started_at=0.0)
    h = ui_structural_hash(nodes)
    evaluate_interaction(
        adb=_FakeAdb(), route_label="home", control_label="Dead",
        before_hash=h, after_hash=h, before_texts={"Open"}, after_texts={"Open"},
        before_ping={"eventSeq": 1}, after_ping={"eventSeq": 1},
        log_before="", log_after="", out_dir=tmp_path, report=rep,
    )
    assert any(f.category == "NO_OP" for f in rep.findings)


def test_run_crawl_backup_restore_and_reports(tmp_path: Path) -> None:
    adb = _FakeAdb()
    rep = run_crawl(
        adb=adb, profile="phone", mode="exhaustive", budget_sec=20, out_dir=tmp_path,
        allowlist={"exact_labels": [], "label_patterns": [], "resource_id_patterns": [], "ignore_classes": []},
        destructive_phase=True, settle_sec=0.0,
    )
    assert "export_full_config" in adb.broadcasts and "import_full_config" in adb.broadcasts
    assert rep.backup_restored is True
    jp, mp = write_crawl_reports(rep, tmp_path, tmp_path / "junit.xml")
    assert json.loads(jp.read_text(encoding="utf-8"))["routes_visited"] == 1
    assert mp.exists() and (tmp_path / "junit.xml").exists()
