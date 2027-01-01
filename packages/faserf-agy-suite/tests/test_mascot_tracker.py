"""Unit tests for live mascot state, tool mapping, flicker-free swapper, hook & MCP tools."""

from __future__ import annotations

import json
import os
import subprocess
import sys
import time
from pathlib import Path

import pytest

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import mascot_state  # noqa: E402
import mascot_wallpaper  # noqa: E402
from mcp_mascot_handlers import handle_mascot_mcp_tool  # noqa: E402


@pytest.fixture
def mascot_env(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> dict[str, Path]:
    state_file = tmp_path / "state" / "mascot-state.json"
    svg_root = tmp_path / "installed-plugin"
    themes_dir = svg_root / "themes"
    themes_dir.mkdir(parents=True)
    for name in mascot_wallpaper.THEME_FILES:
        data = {
            "id": name.removesuffix(".json"),
            "label": name,
            "mode": "dark",
            "wallpapers": {
                "home": {"src": "assets/home.svg", "rendering": "auto", "opacity": 0.9},
                "chat": {"src": "assets/chat.svg", "rendering": "auto", "opacity": 0.7},
                "chatColumn": {"src": "assets/chat-column.svg", "rendering": "auto", "opacity": 0.85},
            },
        }
        (themes_dir / name).write_text(json.dumps(data), encoding="utf-8")

    monkeypatch.setenv("FASERF_MASCOT_STATE", str(state_file))
    monkeypatch.setenv("FASERF_MASCOT_SVG_ROOT", str(svg_root))
    monkeypatch.setenv("FASERF_MASCOT_NO_CLOCK", "1")
    monkeypatch.setenv("AGY_SUITE_CONFIG_PATH", str(tmp_path / "config.json"))
    return {"state_file": state_file, "svg_root": svg_root, "themes_dir": themes_dir}


@pytest.mark.parametrize(
    ("tool", "args", "expected"),
    [
        ("read_file", {}, "reading"),
        ("edit_file", {}, "coding"),
        ("write_file", {}, "writing"),
        ("search_web", {}, "browsing"),
        ("grep_search", {}, "searching"),
        ("invoke_subagent", {}, "swarm"),
        ("swarm", {}, "swarm"),
        ("run_command", {"CommandLine": "pytest tests/"}, "testing"),
        ("run_command", {"CommandLine": "git push origin main"}, "deploying"),
        ("run_command", {"CommandLine": "git status"}, "git"),
        ("run_command", {"CommandLine": "npm install lodash"}, "installing"),
        ("run_command", {"CommandLine": "ruff check ."}, "debugging"),
        ("run_command", {"CommandLine": "ls -la"}, "running"),
    ],
)
def test_map_tool_to_action(tool: str, args: dict, expected: str) -> None:
    assert mascot_state.map_tool_to_action(tool, args)["act"] == expected


def test_per_chat_isolation_and_cap(mascot_env: dict[str, Path], monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("FASERF_MASCOT_SKIP_SVG", "1")
    mascot_state.write_mascot_state({"act": "coding", "detail": "a"}, conversation_id="chat-a")
    mascot_state.write_mascot_state({"act": "testing", "detail": "b"}, conversation_id="chat-b")
    assert mascot_state.read_mascot_state("chat-a")["act"] == "coding"
    assert mascot_state.read_mascot_state("chat-b")["act"] == "testing"

    for i in range(25):
        mascot_state.write_mascot_state({"act": "reading"}, conversation_id=f"c-{i}")
    raw = json.loads(mascot_env["state_file"].read_text(encoding="utf-8"))
    assert len(raw["chats"]) == mascot_state.MAX_STORED_CHATS


def test_settle_hold_and_finish_transitions() -> None:
    now = 100_000
    held = {"act": "coding", "detail": "x", "updatedAt": now - 500, "thinkAfter": now + 1000}
    assert mascot_state.back_to_thinking(held, now)["act"] == "coding"
    assert mascot_state.back_to_thinking(held, now + 1200)["act"] == "thinking"

    done_fresh = {"act": "done", "updatedAt": now - 2000, "thinkAfter": 0}
    assert mascot_state.settle_state(done_fresh, now)["act"] == "done"
    done_old = {"act": "done", "updatedAt": now - mascot_state.FINISH_MS - 100, "thinkAfter": 0}
    assert mascot_state.settle_state(done_old, now)["act"] == "idle"


def test_resolve_live_svg_root_blocks_git_checkout(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    repo_dir = tmp_path / "fake-repo"
    (repo_dir / ".git").mkdir(parents=True)
    plugin_in_repo = repo_dir / "packages" / "faserf-agy-suite"
    (plugin_in_repo / "themes").mkdir(parents=True)
    link = tmp_path / "symlink-install"
    link.symlink_to(plugin_in_repo)

    monkeypatch.delenv("FASERF_MASCOT_SVG_ROOT", raising=False)
    assert mascot_wallpaper._inside_git_checkout(link) is True
    assert mascot_wallpaper._inside_git_checkout(plugin_in_repo) is True


def test_swapper_two_step_preload_and_cache_prune(mascot_env: dict[str, Path]) -> None:
    svg_root = mascot_env["svg_root"]
    swapper = mascot_wallpaper.Swapper(svg_root)
    rel = mascot_wallpaper.picture_for({"act": "coding", "hat": "wizard_hat", "perch": "auto"}, svg_root)
    assert rel is not None and (svg_root / rel).is_file()
    # Second lookup hits cache with identical path
    assert mascot_wallpaper.picture_for({"act": "coding", "hat": "wizard_hat", "perch": "auto"}, svg_root) == rel

    assert swapper.step(rel, now_ms=1000) == "load"
    dark = json.loads((svg_root / "themes" / "faserf-dark.json").read_text(encoding="utf-8"))
    assert dark["wallpapers"]["chat"]["src"] == rel
    assert dark["wallpapers"]["chat"]["opacity"] == 0.001
    assert dark["wallpapers"]["chatColumn"]["src"] == "assets/chat-column.svg"

    assert swapper.step(rel, now_ms=1200) is None
    assert swapper.step(rel, now_ms=1000 + mascot_wallpaper.PRELOAD_MS + 10) == "show"
    dark2 = json.loads((svg_root / "themes" / "faserf-dark.json").read_text(encoding="utf-8"))
    assert dark2["wallpapers"]["chatColumn"]["src"] == rel

    # Prune keeps KEEP_FILES most recent plus active
    live_dir = svg_root / "assets" / "live"
    for i in range(46):
        (live_dir / f"idle-old{i:02d}.svg").write_text("<svg/>", encoding="utf-8")
    mascot_wallpaper.show_picture(svg_root, rel, rel)
    assert len(list(live_dir.glob("*.svg"))) <= mascot_wallpaper.KEEP_FILES + 1


def test_owner_lease_detection(mascot_env: dict[str, Path]) -> None:
    sf = mascot_env["state_file"]
    sf.parent.mkdir(parents=True, exist_ok=True)
    owner_file = mascot_wallpaper._owner_file(sf)
    now = int(time.time() * 1000)
    owner_file.write_text(json.dumps({"pid": os.getpid(), "at": now}), encoding="utf-8")
    assert mascot_wallpaper.has_owner(sf, now) == os.getpid()
    assert mascot_wallpaper.has_owner(sf, now + mascot_wallpaper.OWNER_TTL_MS + 10) is None


def test_hook_mascot_tracker_fail_open_and_tracks(mascot_env: dict[str, Path]) -> None:
    hook = SCRIPTS_DIR / "hook_mascot_tracker.py"
    env = {**os.environ, "FASERF_MASCOT_SKIP_SVG": "1"}
    bad = subprocess.run([sys.executable, str(hook), "PreToolUse"], input="{not json", text=True, capture_output=True, env=env, check=False)
    assert bad.returncode == 0 and bad.stdout.strip() == "{}"

    payload = json.dumps({"conversationId": "c1", "toolCall": {"name": "run_command", "args": {"CommandLine": "pytest"}}})
    ok = subprocess.run([sys.executable, str(hook), "PreToolUse"], input=payload, text=True, capture_output=True, env=env, check=False)
    assert ok.returncode == 0 and ok.stdout.strip() == "{}"
    assert mascot_state.read_mascot_state("c1")["act"] == "testing"


def test_mcp_mascot_handlers(mascot_env: dict[str, Path], monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("FASERF_MASCOT_SKIP_SVG", "1")
    r_set = handle_mascot_mcp_tool("suite_mascot_set", {"hat": "wizard", "perch": "top-right", "glintEyes": False, "live_mascot": True})
    assert r_set is not None and r_set["structuredContent"]["hat"] == "wizard_hat"
    assert r_set["structuredContent"]["perch"] == "top-right"
    assert r_set["structuredContent"]["glintEyes"] is False

    r_act = handle_mascot_mcp_tool("suite_mascot_action", {"act": "swarm", "subagentCount": 3, "conversationId": "m1"})
    assert r_act is not None and r_act["structuredContent"]["act"] == "swarm"
    assert r_act["structuredContent"]["subagentCount"] == 3

    r_get = handle_mascot_mcp_tool("suite_mascot_state", {"conversationId": "m1"})
    assert r_get is not None and r_get["structuredContent"]["live_root_active"] is True
    assert handle_mascot_mcp_tool("unrelated_tool", {}) is None
