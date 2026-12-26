"""Unit tests for ui-multiplatform sharding, per-surface motion parity, Compose a11y checks & vendor sync."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
REPO_ROOT = SUITE_ROOT.parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import mcp_tools  # noqa: E402
import swarm_review  # noqa: E402
import swarm_review_deep_checks as deep  # noqa: E402
import swarm_review_profiles as srp  # noqa: E402
import swarm_review_scan  # noqa: E402


def test_execution_modes_vendor_sync_and_schema_enum() -> None:
    src = REPO_ROOT / "shared" / "agy" / "execution-modes.json"
    vendored = SUITE_ROOT / "scripts" / "vendor_shared" / "execution-modes.json"
    assert vendored.is_file()
    assert vendored.read_text(encoding="utf-8") == src.read_text(encoding="utf-8")
    data = json.loads(vendored.read_text(encoding="utf-8"))
    assert "ui-multiplatform" in data["swarm_review_modes"]

    schema = json.loads((SUITE_ROOT / "config.schema.json").read_text(encoding="utf-8"))
    sr_enum = schema["properties"]["modules"]["properties"]["swarm_review"]["properties"]["default_mode"]["enum"]
    assert set(["autopilot", "deep-sharded", "ui-multiplatform", "audit-only", "confirm-plan"]).issubset(set(sr_enum))

    tools = {t["name"]: t for t in mcp_tools.get_tool_defs()}
    for tname in ("suite_swarm_review_plan", "suite_swarm_review_run"):
        assert "ui-multiplatform" in tools[tname]["inputSchema"]["properties"]["mode"]["enum"]


def test_ui_multiplatform_sharding_and_checklist(tmp_path: Path) -> None:
    (tmp_path / "settings.gradle.kts").write_text('include(":app", ":app-desktop")\n', encoding="utf-8")
    (tmp_path / "app" / "src" / "main").mkdir(parents=True)
    (tmp_path / "feature" / "home").mkdir(parents=True)
    (tmp_path / "app-desktop" / "src" / "main").mkdir(parents=True)
    (tmp_path / "core" / "designsystem").mkdir(parents=True)
    (tmp_path / "web").mkdir(parents=True)
    (tmp_path / "web" / "package.json").write_text('{"name":"w"}\n', encoding="utf-8")

    checklist = srp.PILLAR_SPECS["ui-ux-motion"]["checklist"].lower()
    assert "xvfb" in checklist
    assert "d-pad" in checklist

    plan = swarm_review.plan_swarm_review(tmp_path, pillars="ui", mode="ui-multiplatform", cfg=config_store.default_config())
    assert plan["mode"] == "ui-multiplatform"
    surfaces = [s["surface"] for s in plan["surface_shards"]]
    assert surfaces == ["web-pwa", "android-tv-phone", "desktop-compose", "shared-designsystem"]
    ui_audit = plan["phase1_audits"][0]
    assert ui_audit["n"] == 4
    assert ui_audit["tasks"] == surfaces
    assert len(ui_audit["surface_shards"]) == 4


def test_per_surface_reduced_motion_parity(tmp_path: Path) -> None:
    (tmp_path / "web").mkdir(parents=True)
    (tmp_path / "app" / "src" / "main").mkdir(parents=True)
    (tmp_path / "app-desktop" / "src" / "main").mkdir(parents=True)
    (tmp_path / "web" / "app.css").write_text(
        ".a{transition:opacity .2s}\n@media(prefers-reduced-motion:reduce){.a{transition:none}}\n",
        encoding="utf-8",
    )
    (tmp_path / "app" / "src" / "main" / "HomeScreen.kt").write_text(
        "@Composable fun HomeScreen() { val x by animateFloatAsState(1f) }\n",
        encoding="utf-8",
    )
    (tmp_path / "app-desktop" / "src" / "main" / "DesktopShell.kt").write_text(
        "@Composable fun DesktopShell() { AnimatedVisibility(true) {} }\n",
        encoding="utf-8",
    )

    sigs = swarm_review_scan.scan_repo_signals(tmp_path)
    motion = sigs["ui-ux-motion"]["motion_by_surface"]
    assert motion["web"] == {"has_motion": True, "has_reduced_motion": True}
    assert motion["android-compose"] == {"has_motion": True, "has_reduced_motion": False}
    assert motion["desktop-compose"] == {"has_motion": True, "has_reduced_motion": False}

    hits = sigs["ui-ux-motion"]["hits"]
    assert not any("[web]" in h for h in hits)
    assert any("[android-compose]" in h for h in hits)
    assert any("[desktop-compose]" in h for h in hits)


def test_compose_deep_a11y_detectors(tmp_path: Path) -> None:
    src = tmp_path / "app" / "src" / "main"
    src.mkdir(parents=True)
    colors = "\n".join(f"val c{i} = Color(0xFF00000{i})" for i in range(6))
    (src / "BadScreen.kt").write_text(
        f"@Composable fun BadScreen(isTv: Boolean) {{\n{colors}\n"
        "  IconButton(onClick = {}) {\n"
        "    Icon(Icons.Default.Home, contentDescription = null)\n"
        "  }\n"
        "}\n",
        encoding="utf-8",
    )
    (src / "ThemeTokens.kt").write_text(f"@Composable fun Theme() {{\n{colors}\n}}\n", encoding="utf-8")
    (src / "GoodTvScreen.kt").write_text(
        "@Composable fun GoodTvScreen(isTv: Boolean) {\n"
        "  val fr = remember { FocusRequester() }\n"
        "  IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = \"Home\" }) {\n"
        "    Icon(Icons.Default.Home, contentDescription = null)\n"
        "  }\n"
        "}\n",
        encoding="utf-8",
    )

    sigs: dict[str, list[str]] = {"ui-ux-motion": []}
    deep.run_deep_checks(tmp_path, sigs)
    ui_hits = sigs["ui-ux-motion"]
    assert any("BadScreen.kt" in h and "raw Color(0x...)" in h for h in ui_hits)
    assert not any("ThemeTokens.kt" in h for h in ui_hits)
    assert any("BadScreen.kt" in h and "faserfFocus/FocusRequester" in h for h in ui_hits)
    assert not any("GoodTvScreen.kt" in h for h in ui_hits)
    assert any("BadScreen.kt" in h and "IconButton" in h and "contentDescription = null" in h for h in ui_hits)
