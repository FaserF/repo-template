"""Runtime-only flicker-free live wallpaper swapper for faserf-agy-suite.

Never mutates git-tracked themes/*.json inside a repo checkout: writes only to
FASERF_MASCOT_SVG_ROOT or an installed plugin copy outside any .git working tree.
Technique (hashed SVG files + invisible chat preload + owner lease) adapted from
SaadBelal/busy-agy (MIT).
"""

from __future__ import annotations

import hashlib
import json
import logging
import os
import subprocess
import threading
import time
from pathlib import Path
from typing import Any

from mascot_state import (
    atomic_write_text,
    read_mascot_state,
    resolve_state_path,
    settle_state,
)

logger = logging.getLogger("faserf_agy_suite.mascot_wallpaper")

THEME_FILES: tuple[str, ...] = ("faserf-light.json", "faserf-dark.json", "faserf-oled.json")
KEEP_FILES = 40
PRELOAD_MS = 500
OWNER_TTL_MS = 4000
SCRIPT_DIR = Path(__file__).resolve().parent


def _inside_git_checkout(path: Path) -> bool:
    """Return True if path (after symlink resolution) lies inside a .git working tree."""
    try:
        resolved = path.resolve()
    except OSError:
        resolved = path
    for parent in (resolved, *resolved.parents):
        if (parent / ".git").exists():
            return True
    return False


def resolve_live_svg_root() -> Path | None:
    """Return safe target plugin dir for runtime wallpaper swaps, or None in git checkouts."""
    override = os.environ.get("FASERF_MASCOT_SVG_ROOT", "").strip()
    if override:
        target = Path(override).expanduser()
        return target if (target / "themes").is_dir() else None

    local_root = SCRIPT_DIR.parent
    if not _inside_git_checkout(local_root) and (local_root / "themes").is_dir():
        return local_root.resolve()

    installed = Path.home() / ".gemini" / "config" / "plugins" / "faserf-agy-suite"
    if (installed / "themes").is_dir() and not _inside_git_checkout(installed):
        return installed.resolve()
    return None


def _is_live_mascot_enabled() -> bool:
    try:
        from config_store import load_config

        theme_cfg = (load_config().get("modules") or {}).get("theme") or {}
        return bool(theme_cfg.get("enabled", True) and theme_cfg.get("live_mascot", True))
    except Exception as exc:  # noqa: BLE001
        logger.debug("Defaulting live_mascot=True (config read failed: %s)", exc)
        return True


def _read_scene_meta(svg_root: Path) -> tuple[str, str]:
    scene_file = svg_root / ".scene-state.json"
    if not scene_file.is_file():
        return "winter", "clear"
    try:
        data = json.loads(scene_file.read_text(encoding="utf-8"))
        return str(data.get("season") or "winter"), str(data.get("weather") or "clear")
    except (OSError, json.JSONDecodeError):
        return "winter", "clear"


def _state_cache_key(state: dict[str, Any], season: str, weather: str) -> str:
    parts = (
        str(state.get("act") or "idle"),
        str(state.get("hat") or "seasonal_auto"),
        "1" if state.get("glintEyes", True) else "0",
        str(state.get("perch") or "auto"),
        str(int(state.get("subagentCount") or 0)),
        season,
        weather,
    )
    return "|".join(parts)


def render_svg_via_node(state: dict[str, Any], season: str, weather: str) -> str | None:
    """Invoke render-mascot.mjs to build SVG from @faserf/tokens (called only on cache miss)."""
    payload = {
        "act": state.get("act", "idle"),
        "hat": state.get("hat", "seasonal_auto"),
        "perch": state.get("perch", "auto"),
        "glintEyes": bool(state.get("glintEyes", True)),
        "subagentCount": int(state.get("subagentCount") or 0),
        "detail": str(state.get("detail") or ""),
        "season": season,
        "weather": weather,
    }
    renderer = SCRIPT_DIR / "render-mascot.mjs"
    if not renderer.is_file():
        return None
    try:
        proc = subprocess.run(
            ["node", str(renderer)],
            input=json.dumps(payload),
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=5,
            check=False,
        )
        if proc.returncode != 0 or "<svg" not in proc.stdout:
            logger.debug("render-mascot.mjs failed (%s): %s", proc.returncode, proc.stderr[:200])
            return None
        return proc.stdout
    except (OSError, subprocess.SubprocessError) as exc:
        logger.debug("Node render skipped: %s", exc)
        return None


def picture_for(state: dict[str, Any], svg_root: Path) -> str | None:
    """Return relative assets/live/<act>-<hash>.svg path, rendering only on cache miss."""
    season, weather = _read_scene_meta(svg_root)
    key = _state_cache_key(state, season, weather)
    digest = hashlib.sha1(key.encode("utf-8"), usedforsecurity=False).hexdigest()[:10]
    act = str(state.get("act") or "idle")
    rel = f"assets/live/{act}-{digest}.svg"
    target = svg_root / rel
    if target.is_file():
        return rel

    svg = render_svg_via_node(state, season, weather)
    if not svg:
        return None
    target.parent.mkdir(parents=True, exist_ok=True)
    atomic_write_text(target, svg)
    return rel


def _prune_live_files(live_dir: Path, keep: set[str]) -> None:
    if not live_dir.is_dir():
        return
    try:
        candidates = [p for p in live_dir.iterdir() if p.suffix == ".svg" and f"assets/live/{p.name}" not in keep]
        if len(candidates) <= KEEP_FILES:
            return
        candidates.sort(key=lambda p: p.stat().st_mtime, reverse=True)
        for stale in candidates[KEEP_FILES:]:
            stale.unlink(missing_ok=True)
    except OSError as exc:
        logger.debug("Live SVG prune skipped: %s", exc)


def show_picture(svg_root: Path, src: str, preload: str | None = None) -> None:
    """Point themes/*.json chatColumn to src and optional invisible chat preload buffer."""
    themes_dir = svg_root / "themes"
    for name in THEME_FILES:
        file_path = themes_dir / name
        if not file_path.is_file():
            continue
        try:
            theme = json.loads(file_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        wallpapers = theme.get("wallpapers") if isinstance(theme.get("wallpapers"), dict) else {}
        col = wallpapers.get("chatColumn")
        if not isinstance(col, dict):
            continue
        prev_chat = wallpapers.get("chat") if isinstance(wallpapers.get("chat"), dict) else {}
        if col.get("src") == src and (prev_chat.get("src") or None) == preload:
            continue
        next_wp: dict[str, Any] = dict(wallpapers)
        if preload:
            next_wp["chat"] = {"src": preload, "rendering": "auto", "opacity": 0.001}
        next_wp["chatColumn"] = {**col, "src": src}
        theme["wallpapers"] = next_wp
        atomic_write_text(file_path, json.dumps(theme, indent=2) + "\n")
    keep = {k for k in (src, preload) if k}
    _prune_live_files(svg_root / "assets" / "live", keep)


class Swapper:
    """Two-step wallpaper swapper preloading next SVG invisibly for PRELOAD_MS."""

    def __init__(self, svg_root: Path) -> None:
        self.svg_root = svg_root
        self.shown: str | None = None
        self.loading: str | None = None
        self.loaded_at_ms = 0

    def _current_shown(self, fallback: str) -> str:
        dark_file = self.svg_root / "themes" / "faserf-dark.json"
        if dark_file.is_file():
            try:
                data = json.loads(dark_file.read_text(encoding="utf-8"))
                src = ((data.get("wallpapers") or {}).get("chatColumn") or {}).get("src")
                if isinstance(src, str) and src:
                    return src
            except (OSError, json.JSONDecodeError) as exc:
                logger.debug("Could not read current shown wallpaper from %s: %s", dark_file, exc)
        return fallback

    def step(self, want: str, now_ms: int | None = None) -> str | None:
        """Advance state machine once; returns 'load', 'show', or None."""
        now = int(time.time() * 1000) if now_ms is None else now_ms
        if self.shown is None:
            self.shown = self._current_shown(want)
        if want == self.shown:
            return None
        if want != self.loading:
            self.loading = want
            self.loaded_at_ms = now
            show_picture(self.svg_root, self.shown, want)
            return "load"
        if now - self.loaded_at_ms < PRELOAD_MS:
            return None
        self.shown = want
        show_picture(self.svg_root, want, want)
        return "show"


def _owner_file(state_path: Path) -> Path:
    return state_path.parent / "wallpaper-owner.json"


def has_owner(state_path: Path, now_ms: int | None = None) -> int | None:
    """Return alive owner PID if lease is fresh, else None."""
    now = int(time.time() * 1000) if now_ms is None else now_ms
    fp = _owner_file(state_path)
    if not fp.is_file():
        return None
    try:
        owner = json.loads(fp.read_text(encoding="utf-8"))
        pid = int(owner.get("pid") or 0)
        at = int(owner.get("at") or 0)
    except (OSError, json.JSONDecodeError, TypeError, ValueError):
        return None
    if pid <= 0 or now - at >= OWNER_TTL_MS:
        return None
    try:
        os.kill(pid, 0)
        return pid
    except OSError:
        return None


def maybe_swap_from_hook(state: dict[str, Any], state_path: Path) -> None:
    """Fallback direct swap executed by hooks only when no live server clock holds the lease."""
    if not _is_live_mascot_enabled():
        return
    if has_owner(state_path) is not None:
        return
    svg_root = resolve_live_svg_root()
    if svg_root is None:
        return
    rel = picture_for(state, svg_root)
    if rel:
        show_picture(svg_root, rel)


def start_wallpaper_clock(interval_s: float = 0.1) -> threading.Event | None:
    """Start daemon thread keeping installed themes/*.json synced with mascot-state.json."""
    if os.environ.get("FASERF_MASCOT_NO_CLOCK") == "1" or os.environ.get("FASERF_MASCOT_SKIP_SVG") == "1":
        return None
    svg_root = resolve_live_svg_root()
    if svg_root is None:
        return None

    stop_event = threading.Event()
    state_path = resolve_state_path()

    def _loop() -> None:
        swapper = Swapper(svg_root)
        claim_at = 0
        mine = False
        last_mtime = -1.0
        cached_state: dict[str, Any] = {}
        last_key = ""
        want: str | None = None

        while not stop_event.is_set():
            try:
                now = int(time.time() * 1000)
                if now >= claim_at:
                    claim_at = now + 1000
                    owner = has_owner(state_path, now)
                    had = mine
                    mine = owner is None or owner == os.getpid()
                    if mine:
                        atomic_write_text(_owner_file(state_path), json.dumps({"pid": os.getpid(), "at": now}))
                    if mine and not had:
                        swapper.shown = None
                        last_key = ""
                if mine and _is_live_mascot_enabled():
                    mtime = state_path.stat().st_mtime if state_path.is_file() else 0.0
                    if mtime != last_mtime:
                        last_mtime = mtime
                        cached_state = read_mascot_state(apply_settle=False)
                    settled = settle_state(cached_state, now)
                    season, weather = _read_scene_meta(svg_root)
                    key = _state_cache_key(settled, season, weather)
                    if key != last_key:
                        last_key = key
                        want = picture_for(settled, svg_root)
                    if want:
                        swapper.step(want, now)
            except Exception as exc:  # noqa: BLE001
                logger.debug("Wallpaper clock tick error: %s", exc)
            stop_event.wait(interval_s)

    thread = threading.Thread(target=_loop, name="faserf-mascot-clock", daemon=True)
    thread.start()
    return stop_event
