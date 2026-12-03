#Requires -Version 7.0
param(
    [Parameter(Mandatory)][ValidateSet('demo','guest')][string]$Edition,
    [string]$Serial,
    [ValidateSet('dictionary','collections','collections-en','collections-de','collections-es','collections-fr','collections-it','regression','ui','learning','catalog-ui','guide-ui','teacher-ui','teacher-study','locale-ui')][string[]]$Check = @(
        'dictionary','collections','regression'
    ),
    [string]$Sdk = $env:ANDROID_HOME,
    [ValidateSet('Demo','Guest','Guest-USB')][string]$PolishVariant,
    [ValidatePattern('^[0-9a-fA-F]{64}$')][string]$CandidateSha256,
    [ValidatePattern('^[0-9a-fA-F]{64}$')][string]$TestSha256,
    [switch]$FinalPolish,
    [switch]$Acceptance,
    [switch]$DefenceFinal,
    [switch]$OwnerAcceptance,
    [switch]$ReleaseFreeze
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$artifacts = Join-Path $root 'artifacts/stage2-marathon3'
$app = "app.lexiflow.stage2$Edition"
$apk = Join-Path $artifacts "LexiFlow-Stage2-MarathonIII-$Edition.apk"
$test = Join-Path $artifacts "LexiFlow-Stage2-MarathonIII-$Edition-test.apk"
$pins = @{
    demo = @('cb08661c3eba2a480397534b7e155cc662ebcd65f9a08289a662170cfa3f69ab',
        '54eae1bff0efc64f5bd0d55d213972d1da4be790bf04bf377afecedee2644025')
    guest = @('a4288231e06a3864bad1dea15943da47b1ca7fe0cddfea80552ea9b0bcfce9d6',
        '2c68fbc3ab3650abd5197dc4b766aed4f7e7fc1eb633201132244d267dd820fa')
}
$expected = $pins[$Edition]
if ($PolishVariant) {
    if (!$CandidateSha256 -or !$TestSha256 -or ($Edition -eq 'demo') -ne ($PolishVariant -eq 'Demo')) {
        throw 'Pass both published SHA-256 values and the matching Demo or Guest edition.'
    }
    $polish = Join-Path $root $(if ($ReleaseFreeze) { 'artifacts/stage2-release-freeze' } elseif ($OwnerAcceptance) { 'artifacts/stage2-owner-acceptance' } elseif ($DefenceFinal) { 'artifacts/stage2-defence-final' } elseif ($Acceptance) { 'artifacts/stage2-acceptance' } elseif ($FinalPolish) { 'artifacts/stage2-final-polish' } else { 'artifacts/stage2-uiux-polish' })
    $prefix = if ($ReleaseFreeze) { 'Release-Freeze' } elseif ($OwnerAcceptance) { 'Owner-Acceptance' } elseif ($DefenceFinal) { 'Defence-Final' } elseif ($Acceptance) { 'Acceptance' } elseif ($FinalPolish) { 'Final' } else { 'UIUX' }
    $apk = Join-Path $polish "LexiFlow-Stage2-$prefix-$PolishVariant.apk"
    $test = Join-Path $polish "LexiFlow-Stage2-$prefix-$PolishVariant-androidTest.apk"
    $expected = @($CandidateSha256,$TestSha256)
}
if ((Get-FileHash -LiteralPath $apk).Hash -ne $expected[0] -or
        (Get-FileHash -LiteralPath $test).Hash -ne $expected[1]) {
    throw "Candidate or test APK fingerprint mismatch for $Edition"
}
"Pinned APKs verified for $app"
if (!$Serial) { return }
if ((& $adb -s $Serial get-state) -ne 'device') { throw 'The specified Android device must be authorized.' }

$pilot = 'app.lexiflow.ui.MultilingualPilotTest'
$groups = @{
    dictionary = @{ Expected = 1; Selectors = "$pilot#searchesRealSensesAndStudiesInIsolatedLanguageQueues" }
    collections = @{ Expected = 1; Selectors = "$pilot#curatedCollectionsResolveAndPrepareInEachLanguage" }
    ui = @{ Expected = 1; Selectors = "$pilot#switchesThroughPilotPickerAndKeepsThemeAndArticleOnRecreation" }
    learning = @{ Expected = 4; Selectors = 'app.lexiflow.ui.PersonalSearchTest' }
    'catalog-ui' = @{ Expected = 1; Selectors = "$pilot#editorialTabsShowEveryTopicAfterLanguageSwitchAndRestart" }
    'guide-ui' = @{ Expected = 1; Selectors = "$pilot#articleFilterChangesCarouselAndLibraryRemainsReachable" }
    'teacher-ui' = @{ Expected = 1; Selectors = "$pilot#demoTeacherNavigationTracksRoleAndLeavesRestrictedScreen" }
    'teacher-study' = @{ Expected = 1; Selectors = "$pilot#teacherCopiesAndAssignsAnotherLanguageWhileStudyIsPaused" }
    'locale-ui' = @{ Expected = 1; Selectors = "$pilot#interfaceLocaleKeepsDictionaryScopeAndRendersAllRankVectors" }
    regression = @{ Expected = 21; Selectors = (@(
        'app.lexiflow.ui.OfflinePronunciationTest',
        'app.lexiflow.data.DictionarySearchTest',
        'app.lexiflow.data.PersonalMigrationTest',
        'app.lexiflow.data.StudyPersistenceTest',
        'app.lexiflow.data.AdvancedManifestTest',
        'app.lexiflow.ui.R07AssignmentTest'
    ) -join ',') }
}
if ($Acceptance -or $DefenceFinal -or $OwnerAcceptance -or $ReleaseFreeze) {
    $collectionMethods = [ordered]@{ en='englishCollections'; de='germanCollections'; es='spanishCollections'
        fr='frenchCollections'; it='italianCollections' }
    foreach ($language in $collectionMethods.Keys) {
        $groups["collections-$language"] = @{Expected=1; Selectors="$pilot#$($collectionMethods[$language])"}
    }
    $Check = @($Check | ForEach-Object {
        if ($_ -eq 'collections') { $collectionMethods.Keys | ForEach-Object { "collections-$_" } }
        else { $_ }
    })
} elseif (@($Check -match '^collections-').Count) {
    throw 'Language-specific collection tests require -Acceptance.'
}
$evidence = New-Item -ItemType Directory -Force -Path (Join-Path $root '.gradle/stage2-rc-android')
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$runner = "$app.test/androidx.test.runner.AndroidJUnitRunner"

function Invoke-Check([string]$Name) {
    $group = $groups[$Name]
    $report = Join-Path $evidence.FullName "$Edition-$stamp-$Name.txt"
    $start = [Diagnostics.ProcessStartInfo]::new($adb)
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    $start.StandardOutputEncoding = [Text.Encoding]::UTF8
    $start.StandardErrorEncoding = [Text.Encoding]::UTF8
    foreach ($arg in @('-s',$Serial,'shell','am','instrument','-w','-r','-e','class',$group.Selectors,$runner)) {
        $start.ArgumentList.Add($arg)
    }

    $process = [Diagnostics.Process]::Start($start)
    try {
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        $timedOut = !$process.WaitForExit(420000)
        if ($timedOut) {
            $process.Kill()
            $process.WaitForExit()
        }
        $lines = @($stdout.GetAwaiter().GetResult() -split '\r?\n')
        $lines + $stderr.GetAwaiter().GetResult() | Set-Content -LiteralPath $report -Encoding utf8
        "Local report: $report"
        if ($timedOut) { throw "Timed out waiting for $Name. Inspect the device before rerunning." }
        $expected = $group.Expected
        $passed = @($lines | Where-Object { $_ -match '^INSTRUMENTATION_STATUS_CODE: 0\s*$' }).Count
        if ($process.ExitCode -or $passed -ne $expected -or
                ($lines -match '^INSTRUMENTATION_STATUS_CODE: -[1234]\s*$') -or
                !($lines -match "^OK \($expected tests?\)\s*$")) {
            $lines | Select-Object -Last 60
            throw "$Name expected $expected passing tests without failures or skips, got $passed"
        }
        "$Name passed ($passed)"
    } finally {
        $process.Dispose()
    }
}

& $adb -s $Serial install -r -t $apk
& $adb -s $Serial install -r -t $test
foreach ($name in $Check) { Invoke-Check $name }
