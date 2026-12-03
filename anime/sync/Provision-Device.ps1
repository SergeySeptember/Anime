param(
    [Parameter(Mandatory)][string]$Serial,
    [Parameter(Mandatory)][uri]$ServiceUrl,
    [string]$AdbPath = 'adb'
)

$ErrorActionPreference = 'Stop'
$token = $env:ANIME_SYNC_TOKEN
if ($token -notmatch '^[A-Za-z0-9_-]{32,128}$') {
    throw 'Set ANIME_SYNC_TOKEN to the key for this device.'
}
if (-not $ServiceUrl.IsAbsoluteUri -or $ServiceUrl.Scheme -ne 'https' -or
    $ServiceUrl.UserInfo -or $ServiceUrl.Query -or $ServiceUrl.Fragment) {
    throw 'ServiceUrl must be an HTTPS origin.'
}

$adb = $AdbPath
$content = @{ url = $ServiceUrl.GetLeftPart([UriPartial]::Authority); token = $token } | ConvertTo-Json -Compress
$save = 'run-as local.animesources sh -c "umask 077; mkdir -p no_backup && cat > no_backup/anime-sync.json.tmp && mv no_backup/anime-sync.json.tmp no_backup/anime-sync.json"'
$content | & $adb -s $Serial shell -T $save
if ($LASTEXITCODE -ne 0) { throw 'The device must have the debug APK installed and ADB authorized.' }
Write-Host 'Sync configured. Open the anime app to synchronize.'
