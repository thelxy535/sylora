[CmdletBinding()]
param(
    [string]$Serial = $env:ANDROID_SERIAL,
    [switch]$Release,
    [switch]$Restart
)

$ErrorActionPreference = 'Stop'
$adb = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $adb) {
    throw 'ADB was not found. Install Android platform-tools and add adb to PATH.'
}

function Invoke-Adb {
    & $adb.Source @args
    if ($LASTEXITCODE -ne 0) { throw "ADB failed (exit $LASTEXITCODE)." }
}

$ready = @(Invoke-Adb devices | ForEach-Object {
    if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] }
})
if ($Serial) {
    if ($ready -cnotcontains $Serial) { throw 'Selected device is not connected and authorized.' }
} elseif ($ready.Count -eq 1) {
    $Serial = $ready[0]
} elseif ($ready.Count -eq 0) {
    throw 'No authorized device. Unlock the device and accept the USB debugging prompt.'
} else {
    throw 'Multiple devices are ready. Choose one with -Serial <serial> from adb devices.'
}

$packageName = if ($Release) { 'com.companion.cc' } else { 'com.companion.cc.debug' }
$user = Invoke-Adb -s $Serial shell am get-current-user
if ($user -notmatch '^\d+$') { throw 'Cannot determine the active Android user.' }
$packages = Invoke-Adb -s $Serial shell pm list packages -U --user $user $packageName
$uid = @($packages | ForEach-Object {
    if ($_ -match "^package:$([regex]::Escape($packageName))\s+uid:(\d+)\s*$") { $Matches[1] }
})
if ($uid.Count -ne 1) { throw "Cannot identify $packageName for the active Android user." }

# Use the device clock. Do not clear shared log buffers or collect other apps' logs.
$since = Invoke-Adb -s $Serial shell date '+%s.%N'
if ($since -notmatch '^\d+\.\d{9}$') { throw 'Cannot read device time.' }
if ($Restart) {
    Invoke-Adb -s $Serial shell am start -S -W -n "$packageName/com.companion.cc.MainActivity" | Out-Null
}
[void](Read-Host "Reproduce the crash in $packageName, then press Enter")
$lines = @(Invoke-Adb -s $Serial logcat -b crash -d -v threadtime -T $since "--uid=$($uid[0])" |
    Where-Object { $_ -and $_ -notmatch '^--------- beginning of ' })
if (-not $lines.Count) { throw 'No crash entries for this app during capture. No file written.' }

$outputDir = Join-Path (Split-Path -Parent $PSScriptRoot) 'build'
New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
$outputFile = Join-Path $outputDir "device-crash-$(Get-Date -Format yyyyMMdd-HHmmss-fff).log"
$lines | Set-Content -Encoding UTF8 -LiteralPath $outputFile
Write-Host "Saved $outputFile. Review and redact private data before sharing."
