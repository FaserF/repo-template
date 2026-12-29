"""Deployment script generators: Intune PS1, PSADT v4, macOS, and Windows Sandbox."""

from __future__ import annotations

import plistlib
import shlex
import textwrap
import uuid
import xml.etree.ElementTree as ET
from typing import Any

from faserf_packaging.models import MacOsMetadata


def _ps_escape(value: str) -> str:
    return value.replace("`", "``").replace('"', '`"').replace("$", "`$")


def _ps_single_quote(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def generate_intune_ps1(
    *,
    app_name: str,
    installer_file: str,
    install_args: str,
    uninstall_args: str = "",
    publisher: str = "Unknown Publisher",
    version: str = "1.0.0",
    product_code: str | None = None,
) -> str:
    """Generate a clean, generic Intune PowerShell install/uninstall script with CMTrace logging."""
    app_esc = _ps_escape(app_name)
    inst_esc = _ps_escape(installer_file)
    args_esc = _ps_escape(install_args)
    uninst_esc = _ps_escape(uninstall_args or "/S")
    pub_esc = _ps_escape(publisher)
    ver_esc = _ps_escape(version)
    msi_code_line = (
        f'$ProductCode = "{_ps_escape(product_code)}"' if product_code else '$ProductCode = ""'
    )

    return textwrap.dedent(
        f"""\
        <#
        .SYNOPSIS
            Automated Intune installation and uninstallation script for {app_esc}.
        .NOTES
            Publisher : {pub_esc}
            Version   : {ver_esc}
            Generated : faserf-packaging-core
        #>

        [CmdletBinding()]
        param(
            [Parameter(Mandatory = $true)]
            [ValidateSet("Install", "Uninstall")]
            [string]$Mode,

            [Parameter(Mandatory = $false)]
            [string]$LogDir = "$env:ProgramData\\Microsoft\\IntuneManagementExtension\\Logs"
        )

        $ErrorActionPreference = "Stop"
        $AppName = "{app_esc}"
        $InstallerFile = "{inst_esc}"
        $InstallArgs = "{args_esc}"
        $UninstallArgs = "{uninst_esc}"
        {msi_code_line}

        if (-not (Test-Path -LiteralPath $LogDir)) {{
            New-Item -ItemType Directory -Force -Path $LogDir | Out-Null
        }}
        $SafeName = ($AppName -replace '[^a-zA-Z0-9._-]', '_')
        $LogFile = Join-Path -Path $LogDir -ChildPath "$SafeName.log"

        function Write-CMTraceLog {{
            param(
                [ValidateSet("Info", "Warning", "Error")]
                [string]$Level = "Info",
                [Parameter(Mandatory = $true)]
                [string]$Message
            )
            $severity = switch ($Level) {{ "Info" {{ 1 }} "Warning" {{ 2 }} "Error" {{ 3 }} }}
            $time = Get-Date -Format "HH:mm:ss.fff"
            $date = Get-Date -Format "MM-dd-yyyy"
            $entry = "<![LOG[$Message]LOG]!><time=`"$time+000`" date=`"$date`" component=`"$AppName`" context=`"$env:USERNAME`" type=`"$severity`" thread=`"$PID`" file=`"install.ps1`">"
            Add-Content -LiteralPath $LogFile -Value $entry -Encoding UTF8
        }}

        Write-CMTraceLog -Message "Starting $Mode for $AppName ({ver_esc})"
        $exitCode = 0

        try {{
            if ($Mode -eq "Install") {{
                $installerPath = Join-Path -Path $PSScriptRoot -ChildPath $InstallerFile
                if (-not (Test-Path -LiteralPath $installerPath)) {{
                    throw "Installer not found: $installerPath"
                }}
                if ($InstallerFile -match '\\.msi$') {{
                    $msiArgs = "/i `"$installerPath`" $InstallArgs /l*v `"$LogDir\\$SafeName-msi.log`""
                    $proc = Start-Process -FilePath "msiexec.exe" -ArgumentList $msiArgs -PassThru -Wait -WindowStyle Hidden
                }} else {{
                    $proc = Start-Process -FilePath $installerPath -ArgumentList $InstallArgs -PassThru -Wait -WindowStyle Hidden
                }}
                $exitCode = $proc.ExitCode
            }} else {{
                if ($ProductCode) {{
                    $msiArgs = "/x $ProductCode /qn /norestart /l*v `"$LogDir\\$SafeName-uninstall.log`""
                    $proc = Start-Process -FilePath "msiexec.exe" -ArgumentList $msiArgs -PassThru -Wait -WindowStyle Hidden
                    $exitCode = $proc.ExitCode
                }} else {{
                    $uninstallPaths = @(
                        "HKLM:\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*",
                        "HKLM:\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*"
                    )
                    $entry = Get-ItemProperty -Path $uninstallPaths -ErrorAction SilentlyContinue |
                        Where-Object {{ $_.DisplayName -like "*$AppName*" }} |
                        Select-Object -First 1
                    if (-not $entry -or -not $entry.UninstallString) {{
                        Write-CMTraceLog -Level Warning -Message "No matching uninstall entry found for $AppName"
                        $exitCode = 0
                    }} else {{
                        $cmd = $entry.UninstallString.Trim('"')
                        $proc = Start-Process -FilePath $cmd -ArgumentList $UninstallArgs -PassThru -Wait -WindowStyle Hidden
                        $exitCode = $proc.ExitCode
                    }}
                }}
            }}
        }} catch {{
            Write-CMTraceLog -Level Error -Message $_.Exception.Message
            $exitCode = 1603
        }}

        Write-CMTraceLog -Message "Completed $Mode with exit code $exitCode"
        exit $exitCode
        """
    )


def generate_intune_detection_ps1(
    *,
    app_name: str,
    min_version: str | None = None,
    product_code: str | None = None,
    file_path: str | None = None,
) -> str:
    """Generate an Intune Win32 detection script (exit 0 = detected, exit 1 = missing)."""
    if product_code:
        code_q = _ps_single_quote(product_code)
        return textwrap.dedent(
            f"""\
            $ProductCode = {code_q}
            $paths = @(
                "HKLM:\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$ProductCode",
                "HKLM:\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$ProductCode"
            )
            foreach ($p in $paths) {{
                if (Test-Path -LiteralPath $p) {{
                    Write-Output "Detected: $ProductCode"
                    exit 0
                }}
            }}
            exit 1
            """
        )

    if file_path:
        path_q = _ps_single_quote(file_path)
        return textwrap.dedent(
            f"""\
            $Target = {path_q}
            if (Test-Path -LiteralPath $Target) {{
                Write-Output "Detected: $Target"
                exit 0
            }}
            exit 1
            """
        )

    name_q = _ps_single_quote(f"*{app_name}*")
    ver_check = ""
    if min_version:
        ver_q = _ps_single_quote(min_version)
        ver_check = f" -and ([version]$_.DisplayVersion -ge [version]{ver_q})"
    return textwrap.dedent(
        f"""\
        $paths = @(
            "HKLM:\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*",
            "HKLM:\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*"
        )
        $match = Get-ItemProperty -Path $paths -ErrorAction SilentlyContinue |
            Where-Object {{ $_.DisplayName -like {name_q}{ver_check} }} |
            Select-Object -First 1
        if ($match) {{
            Write-Output "Detected: $($match.DisplayName) $($match.DisplayVersion)"
            exit 0
        }}
        exit 1
        """
    )


def generate_psadt_v4_script(
    *,
    app_vendor: str,
    app_name: str,
    app_version: str,
    installer_file: str,
    install_args: str,
    uninstall_args: str = "",
    app_arch: str = "x64",
    app_lang: str = "EN",
) -> str:
    """Generate a PSAppDeployToolkit v4 ``Invoke-AppDeployToolkit.ps1`` script."""
    is_msi = installer_file.lower().endswith(".msi")
    install_cmd = (
        f"Start-ADTMsiProcess -Action Install -FilePath '{installer_file}' -ArgumentList '{install_args}'"
        if is_msi
        else f"Start-ADTProcess -FilePath '{installer_file}' -ArgumentList '{install_args}'"
    )
    uninstall_cmd = (
        f"Start-ADTMsiProcess -Action Uninstall -FilePath '{installer_file}'"
        if is_msi
        else (
            f"Uninstall-ADTApplication -Name {_ps_single_quote(app_name)} -UninstallArgs {_ps_single_quote(uninstall_args)}"
            if uninstall_args
            else f"Uninstall-ADTApplication -Name {_ps_single_quote(app_name)}"
        )
    )

    return textwrap.dedent(
        f"""\
        [CmdletBinding()]
        param(
            [Parameter(Mandatory = $false)]
            [ValidateSet('Install', 'Uninstall', 'Repair')]
            [string]$DeploymentType = 'Install',

            [Parameter(Mandatory = $false)]
            [ValidateSet('Interactive', 'Silent', 'NonInteractive')]
            [string]$DeployMode = 'Silent',

            [Parameter(Mandatory = $false)]
            [switch]$AllowRebootPassThru = $false
        )

        $ErrorActionPreference = 'Stop'

        $adtSession = @{{
            AppVendor = {_ps_single_quote(app_vendor)}
            AppName = {_ps_single_quote(app_name)}
            AppVersion = {_ps_single_quote(app_version)}
            AppArch = {_ps_single_quote(app_arch)}
            AppLang = {_ps_single_quote(app_lang)}
            AppRevision = '01'
            AppSuccessExitCodes = @(0)
            AppRebootExitCodes = @(1641, 3010)
            AppScriptVersion = '1.0.0'
            DeployAppScriptFriendlyName = $MyInvocation.MyCommand.Name
            DeployAppScriptParameters = $PSBoundParameters
            InstallName = {_ps_single_quote(f"{app_vendor} {app_name} {app_version}")}
            InstallTitle = {_ps_single_quote(f"{app_name} {app_version}")}
        }}

        function Install-ADTDeployment {{
            $adtSession.InstallPhase = 'Installation'
            {install_cmd}
        }}

        function Uninstall-ADTDeployment {{
            $adtSession.InstallPhase = 'Uninstallation'
            {uninstall_cmd}
        }}

        function Repair-ADTDeployment {{
            $adtSession.InstallPhase = 'Repair'
            {install_cmd}
        }}

        try {{
            Import-Module -FullyQualifiedName "$PSScriptRoot\\PSAppDeployToolkit\\PSAppDeployToolkit.psd1" -Force
            $adtSession = Open-ADTSession @adtSession -PassThru
            & "$DeploymentType-ADTDeployment"
            Close-ADTSession
        }} catch {{
            $mainErrorMessage = Resolve-ADTErrorRecord -ErrorRecord $_
            Write-ADTLogEntry -Message $mainErrorMessage -Severity 3
            Close-ADTSession -ExitCode 60001
        }}
        """
    )


def generate_macos_install_sh(
    metadata: MacOsMetadata,
    *,
    install_cmd: str | None = None,
    pre_install: str = "",
    post_install: str = "",
    log_file_path: str = "/Library/Logs/Microsoft/IntuneScripts/install.log",
) -> str:
    """Generate a strict-mode Intune bash installer script for macOS .pkg/.dmg artifacts."""
    app_name = metadata.product_name or "Unknown App"
    version = metadata.product_version or "1.0.0"
    bundle_id = metadata.bundle_id or "com.example.app"
    filename = metadata.file_path.replace("\\", "/").rsplit("/", 1)[-1]
    safe_filename = shlex.quote(filename)
    safe_log = shlex.quote(log_file_path)
    safe_start_msg = shlex.quote(f"Starting installation of {app_name} ({version})")
    safe_done_msg = shlex.quote(f"Finished installation of {app_name}")

    def _safe_comment(val: str) -> str:
        return val.replace("\r", " ").replace("\n", " ")

    if not install_cmd:
        if metadata.package_kind == "pkg":
            install_cmd = f"installer -pkg {safe_filename} -target /"
        elif metadata.package_kind == "dmg":
            install_cmd = textwrap.dedent(
                f"""\
                hdiutil attach {safe_filename} -nobrowse -mountpoint /Volumes/tmp_mount
                cp -R "/Volumes/tmp_mount/"*.app /Applications/
                hdiutil detach /Volumes/tmp_mount"""
            )
        else:
            install_cmd = f"# Configure installation command for {safe_filename}"

    pkg_comments = "".join(f"# - {_safe_comment(pid)}\n" for pid in metadata.package_ids)
    return textwrap.dedent(
        f"""\
        #!/bin/bash
        # AppName  : {_safe_comment(app_name)}
        # Version  : {_safe_comment(version)}
        # BundleID : {_safe_comment(bundle_id)}
        # Generated by faserf-packaging-core

        set -euo pipefail

        LOG_FILE={safe_log}
        mkdir -p "$(dirname "$LOG_FILE")"

        log() {{
            echo "[$(date '+%Y-%m-%d %H:%M:%S')] [INFO] $1" | tee -a "$LOG_FILE"
        }}

        cleanup() {{
            rc=$?
            if [ "$rc" -ne 0 ]; then
                echo "[$(date '+%Y-%m-%d %H:%M:%S')] [ERROR] Exit code $rc" | tee -a "$LOG_FILE" >&2
            fi
        }}
        trap cleanup EXIT

        {pkg_comments}log {safe_start_msg}
        {pre_install}
        {install_cmd}
        {post_install}
        log {safe_done_msg}
        """
    )


def generate_macos_mobileconfig(
    *,
    identifier: str,
    display_name: str,
    payload_type: str = "com.apple.security.firewall",
    payload_content: dict[str, Any] | None = None,
    organization: str = "Organization",
    description: str = "Managed configuration profile",
) -> str:
    """Generate a valid Apple ``.mobileconfig`` XML configuration profile via plistlib."""
    payload: dict[str, Any] = {
        "PayloadDescription": description,
        "PayloadDisplayName": display_name,
        "PayloadIdentifier": f"{identifier}.payload",
        "PayloadType": payload_type,
        "PayloadUUID": str(uuid.uuid4()).upper(),
        "PayloadVersion": 1,
    }
    if payload_content:
        payload.update(payload_content)

    profile: dict[str, Any] = {
        "PayloadContent": [payload],
        "PayloadDisplayName": display_name,
        "PayloadIdentifier": identifier,
        "PayloadOrganization": organization,
        "PayloadType": "Configuration",
        "PayloadUUID": str(uuid.uuid4()).upper(),
        "PayloadVersion": 1,
    }
    return plistlib.dumps(profile, fmt=plistlib.FMT_XML, sort_keys=False).decode("utf-8")


def generate_windows_sandbox_wsb(
    *,
    mapped_folders: list[dict[str, Any]],
    logon_command: str | None = None,
    networking: bool = False,
    vgpu: bool = True,
    memory_in_mb: int | None = None,
    default_read_only: bool = True,
) -> str:
    """Generate a Windows Sandbox (``.wsb``) XML configuration file."""
    root = ET.Element("Configuration")
    ET.SubElement(root, "VGpu").text = "Enable" if vgpu else "Disable"
    ET.SubElement(root, "Networking").text = "Enable" if networking else "Disable"
    if memory_in_mb is not None:
        ET.SubElement(root, "MemoryInMB").text = str(int(memory_in_mb))

    folders_el = ET.SubElement(root, "MappedFolders")
    for folder in mapped_folders:
        host_folder = str(folder["host_folder"])
        sandbox_folder = folder.get("sandbox_folder")
        read_only = bool(folder.get("read_only", default_read_only))
        entry = ET.SubElement(folders_el, "MappedFolder")
        ET.SubElement(entry, "HostFolder").text = host_folder
        if sandbox_folder:
            ET.SubElement(entry, "SandboxFolder").text = str(sandbox_folder)
        ET.SubElement(entry, "ReadOnly").text = "true" if read_only else "false"

    if logon_command:
        logon_el = ET.SubElement(root, "LogonCommand")
        ET.SubElement(logon_el, "Command").text = logon_command

    ET.indent(root, space="  ")
    return ET.tostring(root, encoding="unicode", xml_declaration=False)
