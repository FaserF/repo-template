#!/usr/bin/env pwsh
# Generic Inno Setup 6 + portable ZIP builder parameterized via app-identity.json.
# Usage:
#   build-installer.ps1 -IdentityPath app-identity.json -X64AppDir <dir> [-Arm64AppDir <dir>] [-Version <X.Y.Z>] [-IconPath <.ico>] [-OutputDir <dir>] [-EmitScriptOnly]

param(
    [Parameter(Mandatory)][string]$IdentityPath,
    [string]$X64AppDir,
    [string]$Arm64AppDir,
    [string]$Version = "",
    [string]$IconPath = "",
    [string]$OutputDir = ".",
    [switch]$EmitScriptOnly
)

function ConvertTo-NumericVersion {
    param([Parameter(Mandatory)][string]$RawVersion)
    $Trimmed = $RawVersion.Trim() -replace '^[vV]', ''
    if ($Trimmed -notmatch '^(\d+\.\d+\.\d+)(?:[-+][0-9A-Za-z.-]+)?$') {
        throw "Version must be SemVer major.minor.patch (optional prerelease/build); got '$RawVersion'"
    }
    return $Matches[1]
}

function New-InnoSetupScript {
    param(
        [Parameter(Mandatory)]$Identity,
        [Parameter(Mandatory)][string]$ResolvedVersion,
        [string]$NumericVersion = "",
        [Parameter(Mandatory)][System.Collections.Specialized.OrderedDictionary]$AppDirs,
        [string]$ResolvedIconPath = ""
    )
    if (-not $NumericVersion) { $NumericVersion = ConvertTo-NumericVersion -RawVersion $ResolvedVersion }

    $AppName = $Identity.appName
    $Publisher = $Identity.publisher
    $ExeName = $Identity.exeName
    $BaseName = [System.IO.Path]::GetFileNameWithoutExtension($ExeName)
    $UrlScheme = $Identity.urlScheme
    $AppId = if ($Identity.appId) { $Identity.appId } else { "$Publisher.$BaseName" }
    $AppGuid = if ($Identity.installerGuid) { $Identity.installerGuid } else { [guid]::NewGuid().ToString() }

    if ($AppDirs.Count -eq 2) {
        $ArchAllowed = 'x64compatible arm64'
        $OutputBase = "$BaseName-windows-installer"
        $FilesSection = @"
Source: "$($AppDirs['x64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs; Check: IsX64
Source: "$($AppDirs['arm64'])\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs solidbreak; Check: IsArm64
"@
    } elseif ($AppDirs.Contains('x64')) {
        $ArchAllowed = 'x64compatible'
        $OutputBase = "$BaseName-windows-x64"
        $FilesSection = "Source: ""$($AppDirs['x64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    } else {
        $ArchAllowed = 'arm64'
        $OutputBase = "$BaseName-windows-arm64"
        $FilesSection = "Source: ""$($AppDirs['arm64'])\*""; DestDir: ""{app}""; Flags: ignoreversion recursesubdirs createallsubdirs"
    }

    $IconLine = if ($ResolvedIconPath) { "SetupIconFile=$ResolvedIconPath" } else { "" }
    $LegacyUninstallCode = ""
    if ($Identity.replacesInstallerGuids -and @($Identity.replacesInstallerGuids).Count -gt 0) {
        $Calls = (@($Identity.replacesInstallerGuids) | ForEach-Object {
            $g = ([string]$_).Trim()
            if (-not $g.EndsWith("_is1")) { $g = "${g}_is1" }
            "  UninstallLegacyApp('$g');"
        }) -join "`n"
        $LegacyUninstallCode = @"

procedure UninstallLegacyApp(const AppKey: String);
var
  UninstallPath: String;
  ResultCode: Integer;
  SubKey: String;
begin
  SubKey := 'Software\Microsoft\Windows\CurrentVersion\Uninstall\' + AppKey;
  if not RegQueryStringValue(HKCU, SubKey, 'QuietUninstallString', UninstallPath) then
    if not RegQueryStringValue(HKCU, SubKey, 'UninstallString', UninstallPath) then
      if not RegQueryStringValue(HKLM, SubKey, 'QuietUninstallString', UninstallPath) then
        if not RegQueryStringValue(HKLM, SubKey, 'UninstallString', UninstallPath) then
          Exit;
  UninstallPath := RemoveQuotes(UninstallPath);
  if FileExists(UninstallPath) then
    Exec(UninstallPath, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
  begin
$Calls
  end;
end;
"@
    }

    return @"
#define Name "$AppName"
#define Version "$ResolvedVersion"
#define NumericVersion "$NumericVersion"
#define Publisher "$Publisher"
#define ExeName "$ExeName"

[Setup]
AppId={{$AppGuid}
AppName={#Name}
AppVersion={#Version}
VersionInfoVersion={#NumericVersion}
AppPublisher={#Publisher}
DefaultDirName={autopf}\{#Name}
DefaultGroupName={#Name}
AllowNoIcons=yes
OutputBaseFilename=$OutputBase
$IconLine
Compression=lzma
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=commandline
CloseApplications=yes
RestartApplications=no
ArchitecturesAllowed=$ArchAllowed
ArchitecturesInstallIn64BitMode=$ArchAllowed

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "autostart"; Description: "Start {#Name} minimized with Windows"; GroupDescription: "Windows Integration:"; Flags: unchecked

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
$FilesSection

[Registry]
Root: HKA; Subkey: "Software\Classes\$UrlScheme"; ValueType: string; ValueName: ""; ValueData: "URL:{#Name}"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\$UrlScheme"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\$UrlScheme\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"",0"
Root: HKA; Subkey: "Software\Classes\$UrlScheme\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#ExeName}"" ""%1"""
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "$BaseName"; ValueData: """{app}\{#ExeName}"" --minimized"; Flags: uninsdeletevalue; Tasks: autostart

[Icons]
Name: "{group}\{#Name}"; Filename: "{app}\{#ExeName}"; AppUserModelID: "$AppId"
Name: "{group}\{cm:UninstallProgram,{#Name}}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#Name}"; Filename: "{app}\{#ExeName}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#ExeName}"; Description: "{cm:LaunchProgram,{#Name}}"; Flags: nowait postinstall; Check: not IsNoRun

[Code]
function IsNoRun: Boolean;
begin
  Result := ExpandConstant('{param:NORUN|0}') = '1';
end;

function IsX64: Boolean;
begin
  Result := not IsArm64;
end;$LegacyUninstallCode
"@
}

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
. (Join-Path $ScriptDir "app-image.ps1")

$Identity = Read-AppIdentity -IdentityPath $IdentityPath
$EffectiveVersion = (if ($Version) { $Version } else { [string]$Identity.version }).Trim() -replace '^[vV]', ''
$NumericVersion = ConvertTo-NumericVersion -RawVersion $EffectiveVersion

$AppDirs = [ordered]@{}
if ($X64AppDir) { $AppDirs["x64"] = (Resolve-Path -LiteralPath $X64AppDir).Path }
if ($Arm64AppDir) { $AppDirs["arm64"] = (Resolve-Path -LiteralPath $Arm64AppDir).Path }
if ($AppDirs.Count -eq 0 -and -not $EmitScriptOnly) {
    throw "Pass -X64AppDir and/or -Arm64AppDir"
}
if ($AppDirs.Count -eq 0 -and $EmitScriptOnly) {
    $AppDirs["x64"] = "dist\x64"
}

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ResolvedOutput = (Resolve-Path $OutputDir).Path
$SetupScript = Join-Path $ResolvedOutput "setup.iss"
$ResolvedIcon = if ($IconPath) { (Resolve-Path -LiteralPath $IconPath).Path } else { "" }
$Utf8Bom = New-Object System.Text.UTF8Encoding($true)

[System.IO.File]::WriteAllText(
    $SetupScript,
    (New-InnoSetupScript -Identity $Identity -ResolvedVersion $EffectiveVersion -NumericVersion $NumericVersion -AppDirs $AppDirs -ResolvedIconPath $ResolvedIcon),
    $Utf8Bom
)
if ($EmitScriptOnly) {
    Write-Host "Created: $SetupScript" -ForegroundColor Green
    exit 0
}

foreach ($Arch in $AppDirs.Keys) {
    Assert-AppImage -AppDir $AppDirs[$Arch] -Architecture $Arch -Identity $Identity
}

$Iscc = (Get-Command ISCC -ErrorAction SilentlyContinue).Source
if (-not $Iscc) {
    foreach ($Candidate in @("C:\Program Files (x86)\Inno Setup 6\ISCC.exe", (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe"))) {
        if (Test-Path -LiteralPath $Candidate -PathType Leaf) { $Iscc = $Candidate; break }
    }
}
if (-not $Iscc) { throw "ISCC.exe (Inno Setup 6) not found" }

$BaseName = [System.IO.Path]::GetFileNameWithoutExtension($Identity.exeName)
foreach ($Arch in $AppDirs.Keys) {
    $Zip = Join-Path $ResolvedOutput "$BaseName-windows-$Arch-portable.zip"
    if (Test-Path -LiteralPath $Zip) { Remove-Item -LiteralPath $Zip -Force }
    Compress-Archive -Path (Join-Path $AppDirs[$Arch] "*") -DestinationPath $Zip -CompressionLevel Optimal
    Write-Host "Created: $Zip" -ForegroundColor Green
}

Invoke-Tool -Tool $Iscc -Arguments @("/Q", "/O$ResolvedOutput", $SetupScript)
Remove-Item -LiteralPath $SetupScript -Force
Write-Host "Created installer in $ResolvedOutput" -ForegroundColor Green
