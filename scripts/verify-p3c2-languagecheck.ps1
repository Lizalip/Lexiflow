#Requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Sdk = $env:ANDROID_HOME
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
if (!$Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$artifacts = Join-Path $root 'artifacts/stage2-p3c2'
$packages = [ordered]@{
    'LexiFlow-P3C2-languagecheck.apk' = 'bf038ac9ea1e8c8b56e1fcbb75b5595de38b778e85d08ffe16b03a5bf8e2ad11'
    'LexiFlow-P3C2-languagecheck-test.apk' = '739624d308333ebbac55ab655ce23193412a3ab5e37b4d815c818aaa5e64d86b'
}
foreach ($name in $packages.Keys) {
    $path = Join-Path $artifacts $name
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $packages[$name]) {
        throw "Unexpected P3C2 artifact SHA-256: $name"
    }
}

$state = & $adb -s $Serial get-state
if ($LASTEXITCODE -or $state -ne 'device') { throw 'The specified Android device must be authorized.' }
foreach ($name in $packages.Keys) {
    & $adb -s $Serial install -r -t (Join-Path $artifacts $name)
    if ($LASTEXITCODE) { throw "Installation failed: $name" }
}

$classes = @(
    'app.lexiflow.data.LanguageDictionaryTest',
    'app.lexiflow.ui.LanguageSwitchTest',
    'app.lexiflow.ui.OfflinePronunciationTest',
    'app.lexiflow.data.DictionarySearchTest',
    'app.lexiflow.data.PersonalMigrationTest',
    'app.lexiflow.data.StudyPersistenceTest',
    'app.lexiflow.data.AdvancedManifestTest'
) -join ','
$directory = New-Item -ItemType Directory -Force -Path (Join-Path $root '.gradle/p3c3-android')
$report = Join-Path $directory.FullName ("instrumentation-" + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.txt')
$runner = 'app.lexiflow.languagecheck.test/androidx.test.runner.AndroidJUnitRunner'
$result = @(& $adb -s $Serial shell am instrument -w -r -e class $classes $runner)
$exitCode = $LASTEXITCODE
$result | Set-Content -LiteralPath $report -Encoding utf8
$result
"Local report: $report"
$passed = @($result | Where-Object { $_ -match '^INSTRUMENTATION_STATUS_CODE: 0\s*$' }).Count
$exceptions = @($result | Where-Object { $_ -match '^INSTRUMENTATION_STATUS_CODE: -[1234]\s*$' }).Count
if ($exitCode -or $passed -ne 22 -or $exceptions -or !($result -match '^OK \(22 tests\)\s*$')) {
    throw 'The full P3C2 regression did not pass. See the instrumentation report.'
}
