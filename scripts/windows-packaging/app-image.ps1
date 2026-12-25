# Dot-sourced by build-installer.ps1 and build-msix.ps1: loads app-identity.json
# and validates packaged Windows app images before wrapping into installer / portable / MSIX.

$PeMachines = @{ "x64" = 0x8664; "arm64" = 0xAA64 }

function Read-AppIdentity {
    param([Parameter(Mandatory)][string]$IdentityPath)

    if (-not (Test-Path -LiteralPath $IdentityPath -PathType Leaf)) {
        throw "app-identity.json not found at $IdentityPath"
    }
    $Identity = Get-Content -Raw -LiteralPath $IdentityPath -Encoding UTF8 | ConvertFrom-Json
    foreach ($Field in @("appName", "exeName", "publisher", "urlScheme", "version")) {
        if (-not $Identity.$Field) {
            throw "app-identity.json missing required field '$Field'"
        }
    }
    return $Identity
}

function Get-PeMachine {
    param([Parameter(Mandatory)][string]$Path)

    $Bytes = [System.IO.File]::ReadAllBytes($Path)
    $Header = [BitConverter]::ToInt32($Bytes, 0x3C)
    if ($Bytes[0] -ne 0x4D -or $Bytes[1] -ne 0x5A -or [BitConverter]::ToUInt32($Bytes, $Header) -ne 0x4550) {
        throw "$Path is not a PE image"
    }
    return [BitConverter]::ToUInt16($Bytes, $Header + 4)
}

function Assert-AppImage {
    param(
        [Parameter(Mandatory)][string]$AppDir,
        [Parameter(Mandatory)][ValidateSet("x64", "arm64")][string]$Architecture,
        [Parameter(Mandatory)]$Identity
    )

    $ExeName = $Identity.exeName
    $BaseName = [System.IO.Path]::GetFileNameWithoutExtension($ExeName)
    foreach ($Required in @($ExeName, "app\$BaseName.cfg", "runtime\bin\server\jvm.dll")) {
        if (-not (Test-Path -LiteralPath (Join-Path $AppDir $Required) -PathType Leaf)) {
            throw "Incomplete $Architecture app image: $AppDir has no $Required"
        }
    }

    $JdkImportLibraries = @("runtime\lib\jvm.lib", "runtime\lib\jawt.lib")
    $Root = (Resolve-Path -LiteralPath $AppDir).Path.TrimEnd("\")
    $Forbidden = @(Get-ChildItem -LiteralPath $Root -Recurse -File |
        Where-Object { $_.Extension -in @(".pdb", ".lib", ".exp") } |
        ForEach-Object { $_.FullName.Substring($Root.Length + 1) } |
        Where-Object { $JdkImportLibraries -notcontains $_ })
    if ($Forbidden.Count -gt 0) {
        throw "The $Architecture app image carries debug/link files: $($Forbidden -join ', ')"
    }

    foreach ($Binary in @((Join-Path $AppDir $ExeName), (Join-Path $AppDir "runtime\bin\server\jvm.dll"))) {
        $Machine = Get-PeMachine -Path $Binary
        if ($Machine -ne $PeMachines[$Architecture]) {
            throw ("$Binary is PE machine 0x{0:X4}, expected {1} (0x{2:X4})" -f $Machine, $Architecture, $PeMachines[$Architecture])
        }
    }
    Write-Host "$Architecture app image verified for $($Identity.appName) $($Identity.version)" -ForegroundColor Green
}

function Invoke-Tool {
    param(
        [Parameter(Mandatory)][string]$Tool,
        [Parameter(Mandatory)][string[]]$Arguments
    )

    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$(Split-Path -Leaf $Tool) failed with exit code $LASTEXITCODE"
    }
}
