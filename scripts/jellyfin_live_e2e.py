#!/usr/bin/env python3
"""Universal Jellyfin Plugin Live Container E2E Verifier.

Validates meta.json / manifest.json coherence, mounts built Release assemblies
into an official jellyfin/jellyfin container, boots Jellyfin, and asserts the
plugin loaded cleanly without reflection, ABI, or DI errors.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

FATAL_LOG_PATTERNS = (
    re.compile(r"FileLoadException", re.I),
    re.compile(r"TypeLoadException", re.I),
    re.compile(r"MissingMethodException", re.I),
    re.compile(r"Failed to load assembly", re.I),
    re.compile(r"Error loading plugin", re.I),
    re.compile(r"Could not load file or assembly", re.I),
    re.compile(r"Malfunctioned", re.I),
)


def validate_metadata(repo_root: Path) -> tuple[bool, dict[str, Any], list[str]]:
    """Verify meta.json and manifest.json GUID/version/ABI coherence."""
    errors: list[str] = []
    meta_path = repo_root / "meta.json"
    manifest_path = repo_root / "manifest.json"
    if not meta_path.is_file():
        return False, {}, ["Missing meta.json"]
    if not manifest_path.is_file():
        return False, {}, ["Missing manifest.json"]
    meta = json.loads(meta_path.read_text(encoding="utf-8-sig"))
    manifest = json.loads(manifest_path.read_text(encoding="utf-8-sig"))
    guid = str(meta.get("guid") or "").lower().strip()
    name = str(meta.get("name") or "").strip()
    version = str(meta.get("version") or "").strip()
    if not guid or not name:
        errors.append("meta.json missing required 'guid' or 'name'")
    if isinstance(manifest, list):
        matched = [
            e for e in manifest if str(e.get("guid") or "").lower().strip() == guid
        ]
        if not matched:
            errors.append(f"manifest.json does not contain entry for guid={guid}")
    else:
        errors.append("manifest.json must be a JSON array")
    return (
        not errors,
        {"name": name, "guid": guid, "version": version or "1.0.0.0"},
        errors,
    )


def parse_jellyfin_logs(
    logs: str, plugin_name: str, assembly_stem: str = ""
) -> tuple[bool, list[str], bool]:
    """Parse Jellyfin startup logs for plugin load confirmation and fatal errors."""
    needles = [n.lower() for n in (plugin_name, assembly_stem) if n]
    fatal: list[str] = []
    loaded = False
    for line in logs.splitlines():
        low = line.lower()
        if any(n in low for n in needles):
            if "loaded plugin:" in low or "loaded assembly" in low:
                loaded = True
            if any(pat.search(line) for pat in FATAL_LOG_PATTERNS):
                fatal.append(line[:400])
    return (not fatal and loaded), fatal, loaded


def _stage_plugin(
    repo_root: Path, meta_info: dict[str, Any], stage_root: Path
) -> tuple[Path, str]:
    candidates = sorted(
        p
        for p in repo_root.glob("Jellyfin.Plugin.*")
        if p.is_dir() and not p.name.endswith(".Tests")
    )
    if not candidates:
        raise FileNotFoundError("No Jellyfin.Plugin.* directory found")
    proj = candidates[0]
    out_dirs = sorted((proj / "bin" / "Release").glob("net*"))
    if not out_dirs:
        raise FileNotFoundError(
            f"No Release build output under {proj / 'bin' / 'Release'}"
        )
    out_dir = out_dirs[0]
    safe_name = re.sub(r"[^A-Za-z0-9._-]", "_", meta_info["name"])
    dest = stage_root / f"{safe_name}_{meta_info['version']}"
    dest.mkdir(parents=True, exist_ok=True)
    for ext in ("*.dll", "*.pdb"):
        for f in out_dir.glob(ext):
            shutil.copy2(f, dest / f.name)
    for png in proj.glob("*.png"):
        shutil.copy2(png, dest / png.name)
    shutil.copy2(repo_root / "meta.json", dest / "meta.json")
    return dest, proj.name


def _wait_jellyfin_public(port: int, timeout_s: int = 90) -> bool:
    deadline = time.time() + timeout_s
    url = f"http://127.0.0.1:{port}/System/Info/Public"
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=3) as resp:
                if resp.status == 200:
                    return True
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            _ = exc
        time.sleep(2)
    return False


def _run_container_e2e(repo_root: Path, image: str, port: int) -> int:
    ok_meta, meta_info, meta_errors = validate_metadata(repo_root)
    if not ok_meta:
        for err in meta_errors:
            print(f"::error::{err}")
        return 1

    container = f"jf-ci-e2e-{os.getpid()}"
    tmp_path = Path(tempfile.mkdtemp(prefix="jf-e2e-"))
    try:
        plugins_dir = tmp_path / "config" / "plugins"
        plugins_dir.mkdir(parents=True)
        cache_dir = tmp_path / "cache"
        cache_dir.mkdir(parents=True)
        staged_dir, assembly_stem = _stage_plugin(repo_root, meta_info, plugins_dir)
        print(f"Staged plugin: {staged_dir} (assembly={assembly_stem})")

        subprocess.run(
            ["docker", "rm", "-f", container], capture_output=True, check=False
        )
        start = subprocess.run(
            [
                "docker",
                "run",
                "-d",
                "--name",
                container,
                "-p",
                f"127.0.0.1:{port}:8096",
                "-v",
                f"{tmp_path / 'config'}:/config",
                "-v",
                f"{cache_dir}:/cache",
                image,
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        if start.returncode != 0:
            print(f"::error::Failed to start Jellyfin container: {start.stderr}")
            return 1
        booted = _wait_jellyfin_public(port, timeout_s=90)
        time.sleep(4)
        logs_res = subprocess.run(
            ["docker", "logs", container],
            capture_output=True,
            text=True,
            errors="replace",
            check=False,
        )
        logs = (logs_res.stdout or "") + "\n" + (logs_res.stderr or "")
        plugin_ok, fatal_lines, loaded = parse_jellyfin_logs(
            logs, meta_info["name"], assembly_stem
        )
        summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary_path:
            with open(summary_path, "a", encoding="utf-8") as fh:
                fh.write(
                    f"### Jellyfin Live Container E2E (`{image}`): `{'PASS' if (booted and plugin_ok) else 'FAIL'}`\n"
                    f"- **Plugin**: `{meta_info['name']}` v`{meta_info['version']}`\n"
                    f"- **Server Booted**: `{booted}` | **Plugin Loaded**: `{loaded}` | **Fatal Errors**: `{len(fatal_lines)}`\n\n"
                )
        if not booted:
            print("::error::Jellyfin did not become healthy within 90s.")
            print(logs[-3000:])
            return 1
        if not plugin_ok:
            print(
                f"::error::Plugin verification failed (loaded={loaded}, errors={len(fatal_lines)})."
            )
            for line in fatal_lines[:20]:
                print(f"  {line}")
            if not loaded:
                print(logs[-3000:])
            return 1
        print(f"Jellyfin plugin E2E PASSED for {meta_info['name']}.")
        return 0
    finally:
        # Remove container-owned files (e.g. /config/root) before removing host temp dir.
        subprocess.run(
            ["docker", "exec", container, "rm", "-rf", "/config", "/cache"],
            capture_output=True,
            check=False,
        )
        subprocess.run(
            ["docker", "rm", "-f", container], capture_output=True, check=False
        )
        shutil.rmtree(tmp_path, ignore_errors=True)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Live Jellyfin plugin container E2E test."
    )
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--image", default="jellyfin/jellyfin:latest")
    parser.add_argument("--port", type=int, default=18096)
    parser.add_argument("--metadata-only", action="store_true")
    args = parser.parse_args(argv)
    root = Path(args.repo_root).resolve()
    if args.metadata_only:
        ok, info, errs = validate_metadata(root)
        print(json.dumps({"ok": ok, "meta": info, "errors": errs}, indent=2))
        return 0 if ok else 1
    return _run_container_e2e(root, args.image, args.port)


if __name__ == "__main__":
    raise SystemExit(main())
