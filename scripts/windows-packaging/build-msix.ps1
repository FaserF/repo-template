#!/usr/bin/env pwsh
# Generic Windows MSIX bundle builder parameterized via app-identity.json.
# Usage:
#   build-msix.ps1 -IdentityPath app-identity.json [-X64AppDir <dir>] [-Arm64AppDir <dir>] [-AssetsDir <dir>] [-Version <X.Y.Z>] [-OutputDir <dir>] [-EmitManifestOnly]

param(
    [Parameter(Mandatory)][string]$IdentityPath,
    [string]$X64AppDir,
    [string]$Arm64AppDir,
    [string]$AssetsDir = "",
    [string]$Version = "",
    [string]$OutputDir = ".",
    [string]$SignCertThumbprint = "",
    [switch]$EmitManifestOnly
)

function ConvertTo-MsixVersion {
    param([Parameter(Mandatory)][string]$RawVersion)
    $Trimmed = $RawVersion.Trim() -replace '^[vV]', ''
    if ($Trimmed -notmatch '^(\d+\.\d+\.\d+)(?:[-+][0-9A-Za-z.-]+)?$') {
        throw "Version must be SemVer major.minor.patch (optional prerelease/build); got '$RawVersion'"
    }
    $Numeric = $Matches[1]
    if ($Numeric -match '^0+\.') {
        throw "Version $Numeric starts with 0, which Partner Center rejects"
    }
    return "$Numeric.0"
}

function New-AppxManifest {
    param(
        [Parameter(Mandatory)]$Identity,
        [Parameter(Mandatory)][string]$MsixVersion,
        [Parameter(Mandatory)][string]$Architecture
    )

    $AppName = $Identity.appName
    $ExeName = $Identity.exeName
    $BaseName = [System.IO.Path]::GetFileNameWithoutExtension($ExeName)
    $Publisher = $Identity.publisher
    $PublisherDn = if ($Identity.publisherDn) { $Identity.publisherDn } else { "CN=$Publisher" }
    $IdentityName = if ($Identity.appId) { $Identity.appId } else { "$Publisher.$BaseName" }
    $Description = if ($Identity.description) { $Identity.description } else { "$AppName Desktop Application" }
    $UrlScheme = $Identity.urlScheme

    return @"
<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
         xmlns:uap3="http://schemas.microsoft.com/appx/manifest/uap/windows10/3"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
         IgnorableNamespaces="uap uap3 rescap">

  <Identity Name="$IdentityName"
            Publisher="$PublisherDn"
            Version="$MsixVersion"
            ProcessorArchitecture="$Architecture" />

  <Properties>
    <DisplayName>$AppName</DisplayName>
    <PublisherDisplayName>$Publisher</PublisherDisplayName>
    <Logo>assets\StoreLogo.png</Logo>
  </Properties>

  <Resources>
    <Resource Language="en-us" />
    <Resource Language="de" />
  </Resources>

  <Dependencies>
    <TargetDeviceFamily Name="Windows.Desktop"
                        MinVersion="10.0.17763.0"
                        MaxVersionTested="10.0.26100.0" />
  </Dependencies>

  <Capabilities>
    <rescap:Capability Name="runFullTrust" />
    <Capability Name="internetClient" />
    <Capability Name="privateNetworkClientServer" />
  </Capabilities>

  <Applications>
    <Application Id="$BaseName" Executable="$ExeName" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements DisplayName="$AppName"
                          Description="$Description"
                          BackgroundColor="transparent"
                          Square150x150Logo="assets\Square150x150Logo.png"
                          Square44x44Logo="assets\Square44x44Logo.png">
        <uap:DefaultTile Wide310x150Logo="assets\Wide310x150Logo.png"
                         Square310x310Logo="assets\Square310x310Logo.png" />
        <uap:SplashScreen Image="assets\SplashScreen.png" />
      </uap:VisualElements>
      <Extensions>
        <uap3:Extension Category="windows.protocol">
          <uap3:Protocol Name="$UrlScheme" Parameters="&quot;%1&quot;" />
        </uap3:Extension>
      </Extensions>
    </Application>
  </Applications>
</Package>
"@
}

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
. (Join-Path $ScriptDir "app-image.ps1")

$Identity = Read-AppIdentity -IdentityPath $IdentityPath
$EffectiveVersion = if ($Version) { $Version } else { [string]$Identity.version }
$MsixVersion = ConvertTo-MsixVersion -RawVersion $EffectiveVersion

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ResolvedOutput = (Resolve-Path $OutputDir).Path
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)

if ($EmitManifestOnly) {
    foreach ($Arch in @("x64", "arm64")) {
        $OutFile = Join-Path $ResolvedOutput "AppxManifest.$Arch.xml"
        [System.IO.File]::WriteAllText($OutFile, (New-AppxManifest -Identity $Identity -MsixVersion $MsixVersion -Architecture $Arch), $Utf8NoBom)
        Write-Host "Created: $OutFile" -ForegroundColor Green
    }
    exit 0
}

$AppDirs = [ordered]@{}
if ($X64AppDir) { $AppDirs["x64"] = (Resolve-Path -LiteralPath $X64AppDir).Path }
if ($Arm64AppDir) { $AppDirs["arm64"] = (Resolve-Path -LiteralPath $Arm64AppDir).Path }
if ($AppDirs.Count -eq 0) { throw "Pass -X64AppDir and/or -Arm64AppDir" }

foreach ($Arch in $AppDirs.Keys) {
    Assert-AppImage -AppDir $AppDirs[$Arch] -Architecture $Arch -Identity $Identity
}

$SdkRoot = "C:\Program Files (x86)\Windows Kits\10\bin"
$SdkBin = if (Test-Path $SdkRoot) {
    Get-ChildItem $SdkRoot -Directory |
        Where-Object { $_.Name -as [version] } |
        Sort-Object { [version]$_.Name } -Descending |
        ForEach-Object { Join-Path $_.FullName "x64" } |
        Where-Object { (Test-Path (Join-Path $_ "makeappx.exe")) -and (Test-Path (Join-Path $_ "makepri.exe")) } |
        Select-Object -First 1
} else { $null }
if (-not $SdkBin) { throw "makeappx.exe and makepri.exe not found under $SdkRoot" }

$MakeAppx = Join-Path $SdkBin "makeappx.exe"
$MakePri = Join-Path $SdkBin "makepri.exe"
$BaseName = [System.IO.Path]::GetFileNameWithoutExtension($Identity.exeName)
$StagingRoot = Join-Path $ResolvedOutput "staging-msix"
$PackageDir = Join-Path $StagingRoot "packages"
if (Test-Path $StagingRoot) { Remove-Item $StagingRoot -Recurse -Force }
New-Item -ItemType Directory -Path $PackageDir -Force | Out-Null

$PriConfig = Join-Path $StagingRoot "priconfig.xml"
Invoke-Tool -Tool $MakePri -Arguments @("createconfig", "/cf", $PriConfig, "/dq", "en-US", "/o")

foreach ($Arch in $AppDirs.Keys) {
    $Staging = Join-Path $StagingRoot $Arch
    New-Item -ItemType Directory -Path $Staging -Force | Out-Null
    Copy-Item -Path (Join-Path $AppDirs[$Arch] "*") -Destination $Staging -Recurse
    if ($AssetsDir -and (Test-Path $AssetsDir)) {
        Copy-Item -Path $AssetsDir -Destination (Join-Path $Staging "assets") -Recurse
    }
    [System.IO.File]::WriteAllText((Join-Path $Staging "AppxManifest.xml"), (New-AppxManifest -Identity $Identity -MsixVersion $MsixVersion -Architecture $Arch), $Utf8NoBom)
    Invoke-Tool -Tool $MakePri -Arguments @("new", "/pr", $Staging, "/cf", $PriConfig, "/of", (Join-Path $Staging "resources.pri"), "/o")
    Invoke-Tool -Tool $MakeAppx -Arguments @("pack", "/d", $Staging, "/p", (Join-Path $PackageDir "$BaseName-$Arch.msix"), "/o")
}

$Bundle = Join-Path $ResolvedOutput "$BaseName-windows.msixbundle"
Invoke-Tool -Tool $MakeAppx -Arguments @("bundle", "/d", $PackageDir, "/p", $Bundle, "/bv", $MsixVersion, "/o")
if ($SignCertThumbprint) {
    $SignTool = Join-Path $SdkBin "signtool.exe"
    Invoke-Tool -Tool $SignTool -Arguments @("sign", "/fd", "SHA256", "/sha1", $SignCertThumbprint, "/s", "My", $Bundle)
}
Remove-Item $StagingRoot -Recurse -Force
Write-Host "Created: $Bundle" -ForegroundColor Green
