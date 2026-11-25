<#
.SYNOPSIS
    Builds Drift and puts the APK in Google Drive, so it can be installed on the Walkman over
    WiFi instead of over a cable.

.DESCRIPTION
    The local build and the git history are the record; this is only a way of carrying one build
    to a device that is not plugged in. Nothing here commits, pushes or deletes anything.

    Each build lands twice: once under its commit, so two builds are never confused for each
    other, and once as drift-latest.apk, so the link you keep on the Walkman never changes.

    On the device: drive.google.com in the browser (or the Drive app) -> Drift -> download ->
    open it. Android asks once to allow installs from whatever did the downloading.

.EXAMPLE
    pwsh tools/ship-apk.ps1
    pwsh tools/ship-apk.ps1 -NoBuild          # ship the APK that is already built
    pwsh tools/ship-apk.ps1 -Dest 'G:\My Drive\Builds'
#>
[CmdletBinding()]
param(
    [switch]$NoBuild,
    [string]$Dest = 'G:\My Drive\Drift'
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $repo 'app\build\outputs\apk\release\app-release.apk'

if (-not $NoBuild) {
    Write-Host 'Building release…' -ForegroundColor Cyan
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
    Push-Location $repo
    try {
        & .\gradlew.bat -q assembleRelease
        if ($LASTEXITCODE -ne 0) { throw "gradle failed ($LASTEXITCODE)" }
    } finally { Pop-Location }
}

if (-not (Test-Path $apk)) { throw "No APK at $apk - build first, or drop -NoBuild." }

# Google Drive for desktop is a virtual filesystem, so it is absent until it has mounted and
# signed in. Saying so plainly beats a copy that fails with a path error.
if (-not (Test-Path 'G:\My Drive')) {
    throw 'G:\My Drive is not there. Google Drive for desktop is not running, or not signed in yet.'
}
if (-not (Test-Path $Dest)) { New-Item -ItemType Directory -Path $Dest -Force | Out-Null }

Push-Location $repo
try {
    $hash = (& git rev-parse --short HEAD).Trim()
    $dirty = if ((& git status --porcelain)) { '-dirty' } else { '' }
} finally { Pop-Location }

$named = Join-Path $Dest "drift-$hash$dirty.apk"
$latest = Join-Path $Dest 'drift-latest.apk'
Copy-Item $apk $named -Force
Copy-Item $apk $latest -Force

$mb = '{0:N1} MB' -f ((Get-Item $apk).Length / 1MB)
Write-Host ''
Write-Host "$mb  ->  $named" -ForegroundColor Green
Write-Host "        ->  $latest" -ForegroundColor Green
if ($dirty) { Write-Host 'Working tree is dirty: this build is not any commit.' -ForegroundColor Yellow }
Write-Host 'Drive syncs in the background - give it a moment before downloading on the device.'
