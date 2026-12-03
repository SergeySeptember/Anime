param([Parameter(ValueFromRemainingArguments = $true)][string[]]$WranglerArgs)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$localConfig = Join-Path $projectRoot 'sync/local-config.ps1'
if (Test-Path -LiteralPath $localConfig) { . $localConfig }
if (-not $env:XDG_CONFIG_HOME) { $env:XDG_CONFIG_HOME = Join-Path $projectRoot '.local/cloudflare' }
$env:WRANGLER_SEND_METRICS = 'false'
New-Item -ItemType Directory -Force $env:XDG_CONFIG_HOME | Out-Null
& node (Join-Path $PSScriptRoot 'node_modules/wrangler/wrangler-dist/cli.js') @WranglerArgs
exit $LASTEXITCODE
