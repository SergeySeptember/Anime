param()
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $projectTemp = Join-Path $PSScriptRoot '.local/tmp'
    New-Item -ItemType Directory -Force $projectTemp | Out-Null
    $env:TEMP = $projectTemp
    $env:TMP = $projectTemp
    $tempForJava = $projectTemp.Replace('\', '/')
    $env:JAVA_TOOL_OPTIONS = '-Djdk.net.unixdomain.tmpdir="' + $tempForJava + '" -Djava.io.tmpdir="' + $tempForJava + '"'
    & ./gradlew.bat --console=plain :anime:assembleDebug :anime:testDebugUnitTest :anime:lintDebug
    if ($LASTEXITCODE -ne 0) { throw 'Build or checks failed.' }
} finally { Pop-Location }
