#Requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$Serial,
    [Parameter(Mandatory)][ValidateSet('demo','guest')][string]$Edition,
    [ValidateSet('upgrade','verify')][string]$Mode = 'upgrade',
    [string]$Sdk = $env:ANDROID_HOME
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$package = "app.lexiflow.stage2$Edition"
$runner = "$package.test/androidx.test.runner.AndroidJUnitRunner"
$pilot = 'app.lexiflow.ui.MultilingualPilotTest'
$upgrade = "$pilot#retainsEnglishLibraryAcrossInPlaceApkUpgrade"
$tests = Join-Path $root ".gradle/stage2-$Edition-multilingual-build/app/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
$artifact = Join-Path $root "artifacts/stage2-p3d1/LexiFlow-Stage2-P3D1-$Edition.apk"
$archive = Join-Path $root "artifacts/stage2-marathon/final/LexiFlow-Stage2-final-$Edition.apk"
$evidence = New-Item -ItemType Directory -Force -Path (Join-Path $root '.gradle/p3d1-android')
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'

function Invoke-PilotTests($Phase,$Check,$Classes,$Expected) {
    $report = Join-Path $evidence.FullName "$Edition-$stamp-$Check.txt"
    $lines = @(& $adb -s $Serial shell am instrument -w -r -e class $Classes -e pilotUpgrade $Phase $runner |
        Tee-Object -LiteralPath $report)
    "Local report: $report"
    $passed = @($lines | Where-Object { $_ -match '^INSTRUMENTATION_STATUS_CODE: 0\s*$' }).Count
    if ($passed -ne $Expected -or ($lines -match '^INSTRUMENTATION_STATUS_CODE: -[1234]\s*$') -or
            !($lines -match "^OK \($Expected tests?\)\s*$")) {
        $lines | Select-Object -Last 80
        throw "Expected $Expected tests without failures or skips, passed $passed"
    }
    $lines | Select-String '^OK \('
}

if ((& $adb -s $Serial get-state) -ne 'device') { throw 'The specified Android device must be authorized.' }
if (!(Test-Path -LiteralPath $tests) -or !(Test-Path -LiteralPath $artifact)) { throw 'Build the pilot and tests first.' }
if ($Mode -eq 'upgrade' -and !((& $adb -s $Serial shell pm list packages $package) -contains "package:$package")) {
    & $adb -s $Serial install -t $archive
}
& $adb -s $Serial install -r -t $tests
if ($Mode -eq 'upgrade') {
    Invoke-PilotTests seed seed $upgrade 1
    & $adb -s $Serial install -r -t $artifact
}
Invoke-PilotTests verify upgrade $upgrade 1
Invoke-PilotTests verify ui "$pilot#switchesThroughPilotPickerAndKeepsThemeAndArticleOnRecreation" 1
Invoke-PilotTests verify dictionary "$pilot#searchesRealSensesAndStudiesInIsolatedLanguageQueues" 1
$classes = @(
    'app.lexiflow.ui.OfflinePronunciationTest',
    'app.lexiflow.data.DictionarySearchTest',
    'app.lexiflow.data.PersonalMigrationTest',
    'app.lexiflow.data.StudyPersistenceTest',
    'app.lexiflow.data.AdvancedManifestTest'
) -join ','
Invoke-PilotTests verify regression $classes 20
