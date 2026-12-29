# SPDX-License-Identifier: MIT
"""Deterministic offline AI packaging expert system (fallback when LLM routing is unavailable)."""

from __future__ import annotations

import re
from collections.abc import Sequence
from typing import Any

from faserf_packaging.analyzers.switch_explainer import explain_switches

_EXIT_CODE_DIAGNOSIS: dict[str, str] = {
    "0": "Success — installation completed cleanly.",
    "1603": "Fatal MSI error (often locked file, missing prerequisite, insufficient privileges, or existing version conflict). Re-run with /L*v install.log and search for 'Return value 3'.",
    "1618": "Another Windows Installer execution is already in progress. Retry with backoff or close lingering msiexec.exe.",
    "1619": "Package could not be opened — verify file path, permissions, and download integrity.",
    "1641": "Success, reboot initiated by installer.",
    "3010": "Success, reboot required to complete installation (soft reboot).",
    "0x87d00324": "Intune/SCCM: Application was not detected after installation completed. Check ProductCode GUID, Registry hive (64-bit vs WOW6432Node), or FileVersion.",
    "0x80070005": "Access Denied — run installer in System context instead of User context.",
    "0x80070002": "File Not Found — check SetupFile relative path inside the .intunewin package.",
}


def advise_packaging(
    messages: Sequence[dict[str, str]],
    analysis_context: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Generate actionable packaging guidance deterministically from chat messages & analysis."""
    ctx = analysis_context or {}
    last_user = ""
    for msg in reversed(messages):
        if str(msg.get("role") or "").lower() == "user":
            last_user = str(msg.get("content") or "").strip()
            break
    lowered = last_user.lower()

    installer_type = str(ctx.get("installer_type") or ctx.get("engine") or "Unknown")
    raw_switches = ctx.get("install_switches")
    if raw_switches is None:
        raw_switches = ctx.get("silent_install")
    if isinstance(raw_switches, str):
        switches = [s for s in raw_switches.split() if s]
    else:
        switches = list(raw_switches or [])
    file_name_val = str(ctx.get("file_name") or ctx.get("filename") or "").strip()
    product = str(ctx.get("product_name") or ctx.get("name") or file_name_val or "Application")
    product_code = str(ctx.get("product_code") or ctx.get("msi_product_code") or "").strip()

    for code, diagnosis in _EXIT_CODE_DIAGNOSIS.items():
        if re.search(rf"(?<![0-9a-z]){re.escape(code)}(?![0-9a-z])", lowered):
            return {
                "reply": f"**Exit code `{code}`:** {diagnosis}",
                "source": "offline_heuristic",
                "suggested_switches": switches,
            }

    if "detect" in lowered or "detection" in lowered:
        if product_code:
            reply = (
                f"Recommended Intune detection rule for **{product}** ({installer_type}):\n"
                f"- Type: **MSI**\n- ProductCode: `{product_code}`\n"
                "- Check product version: enabled if strict version matching is required."
            )
        else:
            reply = (
                f"Recommended Intune detection rule for **{product}** ({installer_type}):\n"
                "- Type: **Registry** (`HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*`)\n"
                "- Fallback: **File** (`%ProgramFiles%\\<Vendor>\\<App>.exe`, Version >= installed version)."
            )
        return {"reply": reply, "source": "offline_heuristic", "suggested_switches": switches}

    if "psadt" in lowered or "powershell" in lowered or "script" in lowered:
        cmd_args = " ".join(switches) if switches else "/quiet /norestart"
        file_name = file_name_val or "setup.exe"
        reply = (
            f"Suggested PSADT v4 snippet for **{product}**:\n"
            "```powershell\n"
            f'Start-ADTMsiProcess -Action Install -FilePath "$($adtSession.DirFiles)\\{file_name}" -ArgumentList "{cmd_args}"\n'
            "```"
        )
        return {"reply": reply, "source": "offline_heuristic", "suggested_switches": switches}

    explanations = explain_switches(switches, installer_type)
    bullet_lines = "\n".join(f"- `{item['switch']}` — {item['meaning']}" for item in explanations)
    switch_str = " ".join(switches) if switches else "(no silent switch detected — run Help Prober on Windows)"
    reply = (
        f"**Packaging Summary for {product}** (`{installer_type}`)\n\n"
        f"Recommended silent command: `{switch_str}`\n"
        + (f"\n{bullet_lines}\n" if bullet_lines else "")
        + "\nTip: Ask about an exit code (e.g. `1603`, `0x87D00324`), **detection rule**, or **PSADT script**."
    )
    return {
        "reply": reply,
        "source": "offline_heuristic",
        "suggested_switches": switches,
    }


__all__ = ["advise_packaging"]
