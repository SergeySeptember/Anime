param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$OutDirectory,
    [string]$AdbPath = 'adb'
)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$adbExe = $AdbPath
if (-not $OutDirectory) {
    $safeSerial = $Serial -replace '[^a-zA-Z0-9_.-]', '_'
    $OutDirectory = Join-Path $projectRoot ('.local/diagnostics/' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + $safeSerial)
}
New-Item -ItemType Directory -Force $OutDirectory | Out-Null
$OutDirectory = (Resolve-Path $OutDirectory).Path
# Only the app's sanitized tag and its own bounded files, never a full device bugreport.
& $adbExe -s $Serial logcat -d -s AnimeDiag:V '*:S' > (Join-Path $OutDirectory 'logcat.txt')
if ($LASTEXITCODE -ne 0) { throw 'Unable to read device diagnostics.' }
& $adbExe -s $Serial shell run-as local.animesources /system/bin/sh -c "'exit 0'" 2>$null
if ($LASTEXITCODE -ne 0) { throw 'Saved diagnostics require the debug APK and authorized ADB access.' }
foreach ($name in @('current.log', 'previous-1.log', 'previous-2.log')) {
    & $adbExe -s $Serial shell run-as local.animesources /system/bin/sh -c "'test -f no_backup/diagnostics/$name'" 2>$null
    if ($LASTEXITCODE -gt 1) { throw 'Unable to inspect diagnostic files.' }
    if ($LASTEXITCODE -eq 0) {
        & $adbExe -s $Serial exec-out run-as local.animesources cat "no_backup/diagnostics/$name" > (Join-Path $OutDirectory $name)
        if ($LASTEXITCODE -ne 0) { throw 'Unable to read a diagnostic file.' }
    }
}
$model = (& $adbExe -s $Serial shell getprop ro.product.model) -join ''
$android = (& $adbExe -s $Serial shell getprop ro.build.version.release) -join ''
$version = (& $adbExe -s $Serial shell dumpsys package local.animesources | Select-String 'versionName=|versionCode=') -join "`n"
@{collectedAtUtc=[DateTime]::UtcNow.ToString('o'); model=$model.Trim(); android=$android.Trim(); app=$version.Trim()} |
    ConvertTo-Json | Set-Content (Join-Path $OutDirectory 'device.json')
Write-Host "Diagnostics saved: $OutDirectory"
