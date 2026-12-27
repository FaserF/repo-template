#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Strictly allow-listed privilege helper for Cevlon Linux TV OS.

Invoked via scoped sudoers rule so the unprivileged TV kiosk user can run
OTA updates, APT/Flatpak app installs, power actions, and macOS OpenCore BootNext
without ever granting arbitrary root shell access.
"""
from __future__ import annotations

import re
import subprocess
import sys

APT_PKG_RE = re.compile(r"^[a-z0-9][a-z0-9+.\-]{1,80}$")
FLATPAK_ID_RE = re.compile(r"^[A-Za-z0-9_]+(\.[A-Za-z0-9_\-]+){2,}$")
EFIBOOT_RE = re.compile(r"^Boot([0-9A-Fa-f]{4})\*?\s+(.+)$")


def _run(cmd: list[str]) -> int:
    completed = subprocess.run(cmd, check=False)
    return completed.returncode


def _validate_apt_pkg(pkg: str) -> bool:
    return bool(APT_PKG_RE.match(pkg))


def _validate_flatpak_id(app_id: str) -> bool:
    return bool(FLATPAK_ID_RE.match(app_id))


def _find_macos_boot_num(efiboot_stdout: str) -> str | None:
    for line in efiboot_stdout.splitlines():
        m = EFIBOOT_RE.match(line.strip())
        if not m:
            continue
        label = m.group(2)
        if "opencore" in label.lower() or "mac os" in label.lower() or "macos" in label.lower():
            return m.group(1)
    return None


def dispatch(argv: list[str]) -> int:
    if not argv:
        sys.stderr.write("Usage: cevlon-os-helper <action> [arg]\n")
        return 2

    action = argv[0].strip().lower()
    arg = argv[1].strip() if len(argv) > 1 else ""

    if action == "ota-check":
        _run(["apt-get", "update", "-qq"])
        return _run(["apt", "list", "--upgradable"])
    if action == "ota-upgrade":
        rc = _run(["apt-get", "update", "-qq"])
        if rc != 0:
            return rc
        return _run(["env", "DEBIAN_FRONTEND=noninteractive", "apt-get", "upgrade", "-y"])
    if action == "apt-install":
        if not _validate_apt_pkg(arg):
            sys.stderr.write(f"Rejected invalid APT package name: {arg!r}\n")
            return 2
        return _run(["env", "DEBIAN_FRONTEND=noninteractive", "apt-get", "install", "-y", arg])
    if action == "apt-remove":
        if not _validate_apt_pkg(arg):
            sys.stderr.write(f"Rejected invalid APT package name: {arg!r}\n")
            return 2
        return _run(["env", "DEBIAN_FRONTEND=noninteractive", "apt-get", "remove", "-y", arg])
    if action == "flatpak-install":
        if not _validate_flatpak_id(arg):
            sys.stderr.write(f"Rejected invalid Flatpak app ID: {arg!r}\n")
            return 2
        return _run(["flatpak", "install", "-y", "--noninteractive", "flathub", arg])
    if action == "flatpak-remove":
        if not _validate_flatpak_id(arg):
            sys.stderr.write(f"Rejected invalid Flatpak app ID: {arg!r}\n")
            return 2
        return _run(["flatpak", "uninstall", "-y", "--noninteractive", arg])
    if action == "power-sleep":
        return _run(["systemctl", "suspend"])
    if action == "power-reboot":
        return _run(["systemctl", "reboot"])
    if action == "power-off":
        return _run(["systemctl", "poweroff"])
    if action == "reboot-macos":
        proc = subprocess.run(["efibootmgr"], capture_output=True, text=True, check=False)
        if proc.returncode != 0:
            sys.stderr.write("efibootmgr unavailable\n")
            return 1
        boot_num = _find_macos_boot_num(proc.stdout)
        if not boot_num:
            sys.stderr.write("No OpenCore or macOS EFI boot entry found\n")
            return 3
        rc = _run(["efibootmgr", "--bootnext", boot_num])
        if rc != 0:
            return rc
        return _run(["systemctl", "reboot"])

    sys.stderr.write(f"Rejected disallowed action: {action!r}\n")
    return 2


if __name__ == "__main__":
    raise SystemExit(dispatch(sys.argv[1:]))
