"""MCPHub plugin release hook extracted from scripts/release_publish_pkgs.py."""

from __future__ import annotations

import os
import pathlib
import re
import subprocess
import sys

__version__ = "12.6.10"


def run_mcphub_plugins(write_output) -> int:
    """Validate, align version, and pack MCPHub custom plugins if present."""
    plugins_dir = pathlib.Path("plugins/mcphub")
    if not list(plugins_dir.glob("*/mcphub-plugin.json")):
        write_output("has_mcphub_plugins", "false")
        return 0
    tag_ver = os.environ.get("RELEASE_TAG", "").lstrip("v").strip()
    script = pathlib.Path(__file__).resolve().parent / "mcphub_plugins.py"
    valid_ver = bool(tag_ver and re.match(r"^\d+\.\d+\.\d+", tag_ver))
    if valid_ver:
        subprocess.run(
            [sys.executable, str(script), "align-version", str(plugins_dir), tag_ver],
            check=True,
        )
    subprocess.run(
        [sys.executable, str(script), "validate", str(plugins_dir)], check=True
    )
    out_dir = pathlib.Path("dist_mcphub")
    cmd = [sys.executable, str(script), "pack", str(plugins_dir), "--out", str(out_dir)]
    if valid_ver:
        cmd.extend(["--version", tag_ver])
    subprocess.run(cmd, check=True)
    write_output("has_mcphub_plugins", "true")
    write_output(
        "files",
        "\n".join(str(p) for p in sorted(out_dir.iterdir()) if p.is_file()),
        multiline=True,
    )
    return 0
