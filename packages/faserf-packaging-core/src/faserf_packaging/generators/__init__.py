"""Manifest and deployment script generators."""

from faserf_packaging.generators.scripts_generator import (
    generate_intune_detection_ps1,
    generate_intune_ps1,
    generate_macos_install_sh,
    generate_macos_mobileconfig,
    generate_psadt_v4_script,
    generate_windows_sandbox_wsb,
)
from faserf_packaging.generators.winget_manifest import generate_winget_manifests

__all__ = [
    "generate_intune_detection_ps1",
    "generate_intune_ps1",
    "generate_macos_install_sh",
    "generate_macos_mobileconfig",
    "generate_psadt_v4_script",
    "generate_windows_sandbox_wsb",
    "generate_winget_manifests",
]
