# SPDX-License-Identifier: MIT
"""Deterministic CLI silent-switch flag explainer for installer engines."""

from __future__ import annotations

from collections.abc import Sequence

_FLAG_EXPLANATIONS: dict[str, str] = {
    "/qn": "Quiet mode with no user interface (Windows Installer / MSI).",
    "/qb": "Basic UI (progress bar only, no prompts).",
    "/qb!": "Basic UI with the Cancel button hidden.",
    "/qr": "Reduced UI without modal wizard dialogs.",
    "/quiet": "Quiet unattended execution without UI.",
    "/passive": "Unattended progress bar only; no user input required.",
    "/norestart": "Suppresses automatic reboot after installation completes.",
    "/forcerestart": "Forces a system reboot after installation completes.",
    "/x": "Uninstalls the product (by MSI path or ProductCode GUID).",
    "/i": "Installs or configures the specified MSI package.",
    "/l*v": "Writes a verbose Windows Installer log file.",
    "/verysilent": "Hides both wizard and progress window (Inno Setup).",
    "/silent": "Runs installer silently with minimal or progress-only UI.",
    "/suppressmsgboxes": "Automatically answers message boxes with default values (Inno Setup).",
    "/sp-": "Skips the 'This will install...' startup confirmation prompt (Inno Setup).",
    "/allusers": "Installs for all users on the machine (per-machine scope).",
    "/currentuser": "Installs only for the current user profile.",
    "/s": "Silent installation mode (NSIS, InstallShield, Wise, or 7-Zip SFX).",
    "/d=": "Sets target installation directory (NSIS; must be the last argument).",
    "/v": "Passes quoted arguments directly through to embedded msiexec.exe (InstallShield).",
    "/exenoui": "Suppresses the EXE bootstrapper UI (Advanced Installer).",
    "/uninstall": "Runs the bundle uninstaller (WiX Burn / Squirrel).",
    "--silent": "Suppresses UI prompts during Squirrel / Electron installation.",
    "--quiet": "Runs installation without interactive output.",
    "-s": "Vendor silent flag (HP SoftPaq, Intel, NVIDIA).",
    "-e": "Extracts archive payload without running setup (HP SoftPaq).",
    "-a": "Passes installer arguments through wrapper (Intel).",
    "-s2": "Suppresses self-extractor progress dialog (Intel).",
    "-norestart": "Prevents automatic reboot (NVIDIA / Intel).",
    "-noreboot": "Prevents automatic reboot after driver/package setup.",
    "-clean": "Performs a clean reinstall removing previous settings (NVIDIA).",
    "-q": "Quiet mode with suppressed output.",
    "-silent": "Runs installer silently without prompts.",
    "/create_sfu": "Creates a SAP Single-File Installer archive.",
    "/updateserver": "Merges SAP patch updates into an installation server.",
    "/install_silent=1": "Enables unattended Java/Oracle runtime installation.",
    "install_silent=1": "Enables unattended Java/Oracle runtime installation.",
    "/log": "Specifies output log file path.",
    "/l=": "Specifies output log file path (Dell Update Package).",
}


def explain_switches(
    switches: Sequence[str],
    installer_type: str = "",
) -> list[dict[str, str]]:
    """Return human-readable explanations for installer CLI switches."""
    explained: list[dict[str, str]] = []
    seen: set[str] = set()
    engine_hint = installer_type.strip()
    for raw in switches:
        flag = str(raw).strip()
        if not flag or flag.lower() in seen:
            continue
        seen.add(flag.lower())
        key = flag.lower()
        meaning = _FLAG_EXPLANATIONS.get(key)
        if meaning is None:
            if key.startswith("/v"):
                meaning = "Forwards nested parameters to msiexec.exe (InstallShield)."
            elif key.startswith("/d="):
                meaning = "Overrides target installation directory (must be last flag)."
            elif key.startswith("/l"):
                meaning = "Writes installation diagnostic log to the given path."
            elif key.startswith("{") and key.endswith("}"):
                meaning = "Windows Installer ProductCode GUID."
            elif key.endswith(".exe") or key.endswith(".msi"):
                meaning = "Executable or package target referenced by the command line."
            elif engine_hint:
                meaning = f"Custom parameter for {engine_hint}."
            else:
                meaning = "Custom installer CLI parameter."
        explained.append({"switch": flag, "meaning": meaning})
    return explained


__all__ = ["explain_switches"]
