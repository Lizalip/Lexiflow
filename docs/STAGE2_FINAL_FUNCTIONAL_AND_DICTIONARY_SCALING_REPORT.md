# LexiFlow Stage 2 · завершение функциональной приёмки и расширение словарей

13 декабря 2026 года, feature/stage2. После ожидаемого 232955be опубликована проверка произношения 7ec8f7bf. На старте отслеживаемые файлы и индекс чистые. Локальные материалы владельца сохранены.

## Физическая приёмка

**Оставшиеся функциональные проверки пройдены.** На Samsung SM-X516B владелец выбрал движок Google и перезапустил LexiFlow. Владелец услышал английское слово. Для других языков такой вывод не сделан. [Предшествующие проверки и диагностика](STAGE2_FUNCTIONAL_ACCEPTANCE_CLOSURE_REPORT.md) включают длинную подсказку и проверку немецкого задания. [История испытаний](STAGE2_RECOVERY_AND_EXPANSION_REPORT_2026-12-13.md) содержит предыдущие результаты по профилям и словарю.

После явного согласия владельца на отзыв проверены оба Guest USB, HTTPS 200 с доверенным CA и два USB-реверса. Единственное доступное назначение EN имело 9 из 9 точных пар в принятой базе, 2 усвоенных значения и ревизию 1. SHA-256 идентификатора назначения `52484b5b9a55a791e82d47d8cb0bd3bf66eaa4e9ff5fdbb51813bb8aba7b5140`. Оба экрана до отзыва показали 2 из 9.

1. На Xiaomi в кабинете преподавателя выбрано «Отозвать связь» и подтверждено предупреждение о закрытии доступа. После «Обновить аккаунт» нет учеников и назначенных заданий.
2. На Samsung выполнено нажатие отправки числа усвоенных значений на прежней карточке. Отдельный текст отказа в интерфейсе не зафиксирован. После перезапуска Guest USB и обновления аккаунта в «Мои задания» отображается «Пока нет назначенных заданий».
3. На живой БД в режиме только чтения проверены методы сервиса R07. Списки обоих участников пусты, доступ по исходному ID у обоих и отправка ревизии 2 учеником вернули 404 not_found. Это проверка серверной логики отдельно от нажатия на планшете. Активных связей нет. У назначения сохранился собственный флаг active=1, доступ закрыт через links.active=0. Девять ссылок, 2 из 9, ревизия 1 и две архивные записи с единицей сохранены. Повторное подключение потребует нового согласия и нового назначения.

Premium был действующим при сверке кабинета, прежний срок до 20:48 МСК. Продления, отзыва Premium, выхода из аккаунтов, очистки данных и установки приложений не было.

## Повторяемая проверка на Windows

Gradle 9.6.0, JBR 25.0.3. Последний успешный прогон дал 67 JVM, Lint 0 ошибок и 102 предупреждения, отдельно 6 Python и 3 физических инструментальных запуска. В этом проходе Android не менялся. Для следующего прогона из корня проекта в PowerShell использовать новый каталог ASCII. Кириллица в пути к GradleWorkerMain через файл аргументов JVM и PropertyEscape в исходном local.properties ранее препятствовали проверкам. Конфигурация владельца остаётся на месте.

```powershell
$ErrorActionPreference='Stop'
$rootDir=(Get-Location).Path
$scratch=Join-Path $rootDir '.gradle/closure-next-01'
if(Test-Path $scratch){throw 'Isolated build path already exists'}
$repo=Join-Path $scratch 'src'
$toolHome=Join-Path $scratch 'worker-home'
$global=Join-Path $env:USERPROFILE '.gradle'
$runtimePython=(Resolve-Path .\telegram_bot\.venv\Scripts\python.exe).Path
New-Item -ItemType Directory -Path $repo,(Join-Path $toolHome 'wrapper'),(Join-Path $toolHome 'caches') -Force | Out-Null
$zip=Join-Path $scratch 'tracked.zip'
git archive --format=zip --output=$zip HEAD
if($LASTEXITCODE){exit $LASTEXITCODE}
Expand-Archive -LiteralPath $zip -DestinationPath $repo
New-Item -ItemType Junction -Path (Join-Path $toolHome 'wrapper/dists') -Target (Join-Path $global 'wrapper/dists') | Out-Null
New-Item -ItemType Junction -Path (Join-Path $toolHome 'caches/modules-2') -Target (Join-Path $global 'caches/modules-2') | Out-Null
New-Item -ItemType Junction -Path (Join-Path $repo 'research/data') -Target (Join-Path $rootDir 'research/data') | Out-Null
New-Item -ItemType Directory -Path (Join-Path $repo '.gradle/rc-live') -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $rootDir '.gradle/rc-live/res') -Destination (Join-Path $repo '.gradle/rc-live') -Recurse
if(Test-Path (Join-Path $repo 'local.properties')){throw 'Unexpected local SDK configuration in clean source copy'}
$env:GRADLE_USER_HOME=$toolHome
Push-Location $repo
try {
$ErrorActionPreference='Stop'
$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android/Sdk'
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$root='research/data/review/stage2-reviewed-expansion-proposal-verified'
$python=$runtimePython
& .\gradlew.bat --offline --continue --console=plain --max-workers=2 "-Plexiflow.python=$python" '-Plexiflow.research=true' '-Plexiflow.stage2Edition=guest' '-Plexiflow.guestApiOrigin=https://localhost:8443' '-Plexiflow.guestBotUsername=Lexiflowapp_bot' '-Plexiflow.guestUsbTrust=true' '-Plexiflow.researchDictionary=research/data/processed/stage2-first-additive-expansion' '-Plexiflow.multilingualManifestSha256=a461bdc70f9cc3e106e631a3ceb561827cae5ca5621b41f3db487c201186021a' '-Plexiflow.expansion.baseline=research/data/processed/stage2-enriched-final' "-Plexiflow.expansion.proposal=$root/proposal.json" "-Plexiflow.expansion.approval=$root/owner-approval.json" '-Plexiflow.expansion.staging=research/data/review/stage2-tei-staging-20261202-final' '-Plexiflow.expansion.archives=research/data/interim/stage2-r01-freedict' '-Plexiflow.expansion.proposalSha256=38bba353bc7edb416d7dd041fc891c2ace1a2a1c34bf582a16e09894cead5312' '-Plexiflow.expansion.approvalSha256=c827c0c1671e6315cfdf97b92fac67785ca9959bb1dc0aafcf8c359e84a56233' :app:testDebugUnitTest :app:lintDebug
$gradleExit=$LASTEXITCODE
} finally {Pop-Location}
if ($gradleExit) { throw "Gradle failed" }
```

Команда рассчитана на текущий одобренный пакет и локальный комплект USB. Для будущего пакета заменить все связанные входы допуска одновременно. Копия содержит только отслеживаемую ревизию, кэш модулей и дистрибутив доступны через junction. Тестовые устройства эта команда не затрагивает.
