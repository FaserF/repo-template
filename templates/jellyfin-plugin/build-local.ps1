# Standardized local build & test script for FaserF Jellyfin plugins.
$ErrorActionPreference = "Stop"

if (Test-Path "$env:USERPROFILE\.dotnet\dotnet.exe") {
    $env:PATH = "$env:USERPROFILE\.dotnet;" + $env:PATH
}

$sln = Get-ChildItem -Filter "*.sln" | Select-Object -First 1
$testProj = Get-ChildItem -Directory -Filter "*.Tests" | Select-Object -First 1
$nugetToken = if ($env:GITHUB_TOKEN) { $env:GITHUB_TOKEN } elseif (Get-Command gh -ErrorAction SilentlyContinue) { (gh auth token 2>$null) } else { "" }

$configureFeed = ""
if ($nugetToken) {
    $configureFeed = "dotnet nuget update source github-faserf --username x-access-token --password '$nugetToken' --store-password-in-clear-text >/dev/null 2>&1 || dotnet nuget add source https://nuget.pkg.github.com/FaserF/index.json --name github-faserf --username x-access-token --password '$nugetToken' --store-password-in-clear-text >/dev/null 2>&1 || true;"
}

if (Get-Command dotnet -ErrorAction SilentlyContinue) {
    $sdks = dotnet --list-sdks 2>$null
    if ($sdks) {
        Write-Host "Running local build via installed .NET SDK..." -ForegroundColor Cyan
        if ($nugetToken) {
            dotnet nuget update source github-faserf --username x-access-token --password $nugetToken --store-password-in-clear-text 2>$null | Out-Null
        }
        dotnet restore
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        dotnet build -c Release --no-restore
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        if ($testProj) {
            dotnet test "$($testProj.Name)" -c Release --no-build
        }
        exit $LASTEXITCODE
    }
}

Write-Host "Running local build via mcr.microsoft.com/dotnet/sdk:10.0..." -ForegroundColor Cyan
$srcDir = $PWD.Path.Replace("\", "/")
$testCmd = if ($testProj) { "dotnet test '$($testProj.Name)' -c Release --no-build" } else { "true" }
docker run --rm -v "${srcDir}:/src" -v "faserf-nuget-cache:/root/.nuget/packages" -w /src mcr.microsoft.com/dotnet/sdk:10.0 bash -c "set -e; $configureFeed dotnet restore; dotnet build -c Release --no-restore; $testCmd"

if ($LASTEXITCODE -eq 0) {
    Write-Host "Local build & tests completed successfully!" -ForegroundColor Green
} else {
    Write-Host "Build or tests failed with exit code $LASTEXITCODE" -ForegroundColor Red
    exit $LASTEXITCODE
}
