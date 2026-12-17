# R29 — финальная корректировка Go Tools

**Статус:** OPEN, план реализации после закрытия графической матрицы R28. База аудита — `52bc406b8df68635f312b8c6c803fdd0cfeea8a1`. Цель — закончить корректировки уже существующих подсистем и перейти к новым функциям. Не release gate и не новый проект разработки автоприёмки.

## 0. Основания и правила

- R28: 6/6 Linux-профилей, 588/588 Integration/UI, Build зелёный по сообщению владельца. Отдельный свежий Native-отчёт не предоставлен; нельзя объявлять 595/595 на этом SHA без него. Исходная карта R28 (92 требования) имеет 89 PARTIAL, 3 COMPLETE_DESIGN, 0 NOT_COVERED; это не 92 принятых требований. См. [STATUS](STATUS.md).
- Аудит: исходники H17.2, свежий Dark 100% (550 скриншотов, выборка визуально проверена), предыдущие 200% артефакты, сводка матрицы и официальная документация GoLand. Не проводилось сравнение с запущенным GoLand; отсутствие собственного кода не доказывает отсутствие платформенной функции. Наблюдаемые дефекты, статические кандидаты и гипотезы различаются ниже.
- Back compat **не учитывается**, пока владелец явно не скажет «да, учитывай бэк компат». Нет миграций старых настроек, XML/JSON, ключей, ID, API, alias или deprecated-обёрток исключительно ради совместимости. Не путать с поддержкой точного SDK, Windows/Linux, безопасностью и корректностью пользовательских сценариев. Сохранять текущие функциональные контракты, если не заменяем их лучшими осознанно.
- gopls — единственный источник Go-семантики; Go CLI — источник модели модулей, зависимостей и исполнения. Нативные интерфейсы платформы прежде собственных виджетов. Не добавлять второй LSP/индекс, фальшивую семантику, независимые сетевые сервисы, автоматическую установку инструментов, таймеры для маскировки гонок, блокирующий EDT I/O или ослабление trust/secret handling. Платформа IC-263.7307.200.5, Java 25.
- Два шага с внутренними блоками, не отдельные релизные циклы. P1 — обязательный дефект/пробел; P2 — исправить или аргументированно закрыть проверкой; P3 — не блокирует переход, если не подтверждён или несоразмерен. Для каждого ID фиксируем исход: FIXED (и evidence), ALREADY_SUPPORTED, NOT_REPRODUCED (с проверкой), BLOCKED (точный API/tool и причина), либо DEFERRED (согласованное ограничение). Не удалять пункты из плана для видимости прогресса. Строки ниже задают исходный объём; фактические результаты фиксируются в контрольных точках.

## Шаг 1 — R29.1: Production cleanup, platform hygiene и UI/UX

### A. Очистка поставки и технического долга (сначала)

| ID | Приоритет | Работа и критерий |
|---|---|---|
| G01–G05 | P1 | Удалить `GoBuildUiProbe`, `GoPlatformProbe`, `GoEngineeringProbe`, `GoRelationsProbe`, незарегистрированный `GoRunProbe` вместе с их исключительно инженерными потребителями. Не оставлять fixture-specific `probe.go`, `ProbeGreeter`, `ProbeSay` в production. |
| G06 | P1 | Убрать `LocalToolProbe` из production: если полезен будущей интеграции Delve, переместить в независимый инженерный/test source set либо сохранить в истории Git. Не поставлять экспериментальный DAP, временные Go fixtures и loopback-клиент. Реальные discovery/validation/configuration Delve оставить. |
| G07–G10, D08 | P1 | Удалить четыре action-регистрации, группу Tools → Go Tools Engineering Diagnostics, устаревшие probe-отчёты и пользовательские инструкции. Не удалять штатные действия/диагностику. |
| G11 | P1 | Удалить `GoBuildAction.toolbarContext`/`menuContext` и вычисление инженерных строк. Перенести проверки на реальную Action Presentation и исполнение; сохранять силу утверждений. |
| G12–G16 | P2 | Пересмотреть `GoLibraries`, `GoLspIntegration`, `GoAutoImports`, `GoTargets`, `GoLifecycleCoordinator`: временные замеры, diagnostic range/UTF-16 dumps, URI и трассировку стадий убрать, полезную диагностику оставить по уровню. Не журналировать секреты, исходники/окружение без необходимости. |
| G17–G23 | P2 | Проверить кандидатов `GoLibraryResolution<T>`, `selectGoDependencyRoots`, `goQueryFailureDetail`, `goDefinitionHtml`, `goNewModuleManifest`, `goReplacementConsent`, `goRootUrl`. Проверить вызовы, EP/ресурсы и отражённое использование; мёртвое удалить, test helpers перенести, тесты привязать к действующим реализациям. |
| G24–G27 | P1 | `ProbeSettings` → `GoSettings`, `GoProbeConfigurable` → `GoSettingsConfigurable`, файл `GoProbeSettings.kt` → `GoSettings.kt`, `probeConfiguration` → `serverConfiguration`; очистить префикс `openide.tools.go.probe.` и остальные исторические probe-идентификаторы. Без migration/alias. Проверить XML, поиск Settings, сериализацию нового состояния. |
| G28–G30 | P2 | Ревизия временных адаптеров, неиспользуемых ресурсов/иконок/EP и старых internal API/overloads. Удалять по фактическим ссылкам и необходимости для pinned SDK, не по названию. |
| G31 | P1 | Проверить реальный production plugin ZIP/JAR: нет companion/productChecks, probes, fixtures, экспериментального DAP, лишних registrations. Remote Tools — отдельная поставка, вне этого цикла. |

Не удалять `GoDiagnostics`, эффективное окружение, проверки toolchain, recovery, маскирование, необходимые API-адаптеры, действительные preview-ресурсы и полезные read-only контракты рабочих сервисов. Измерять реальное поведение, а не поддерживать тестовый API в production без необходимости. Не делать из удаления мусора переписывание архитектуры.

### B. Варнинги и lifecycle

Свежий Dark 100% `gradle.log`: 14 предупреждений Kotlin, 10 в companion, 4 известные production-границы. Runtime-счётчики относятся к одному профилю, не к полной матрице.

| ID | Приоритет | Работа и критерий |
|---|---|---|
| W01–W04 | P2 | В `GoAcceptanceStartup.kt`: 3 deprecated `Diagnostic.message`, 5 unnecessary safe calls, 1 deprecated `OpenProjectTask` constructor, 1 deprecated copy. Мигрировать на проверенный SDK API без изменения смысла проверок; не добавлять suppression. |
| W05–W06 | исключение | 3 `INVISIBLE_REFERENCE` (`GoLifecycleCoordinator` ×2, `GoNewProjectWizard` ×1) и 1 production `OpenProjectTask.copy` (`GoProjectModel`). Оставить видимыми, если точный SDK не предоставляет эквивалент. Не заменять на рефлексию ради тишины. |
| W07, T01 | P1 | **FIXED** на `a705054`: 8 → 0 `ContentDescriptorId was not assigned`, штатный execution lifecycle Before Launch; I09/I36/I57 PASS. Сохранить native console, failure/cancel/gating и ownership. |
| W08, T06 | P2 | **FIXED** для наблюдаемого warning на `a705054`: 4 → 0 `use project as a parent disposable` после привязки directory chooser к disposable редактора. Не считать исчезновение сообщения доказательством отсутствия любых утечек; сохранить корректное освобождение ресурсов. |
| W09, T05 | P2 | **OPEN, вероятна штатная деградация.** `no package metadata` и LSP highlight errors: сопоставить запросы с revision графа, readiness gopls, открытыми файлами и намеренно невалидными fixtures (например, `go 1.99.0` при Go 1.27.5). Проверить прекращение повторных запросов/восстановление подсветки после исправления манифеста. Исправить только подтверждённые лишние запросы, stale results или отсутствие recovery; если источник в платформе/gopls и поведение штатное, обоснованно закрыть без подавления ошибок. |
| W10, G12 | P2 | 167 `Go resolution timing`: убрать временные замеры или перенести полезный агрегат на DEBUG без расходов на горячем пути. INFO — значимые события; WARN — деградация; ERROR — реальные ошибки. |
| W11 | P3 | **OPEN, дефект не доказан.** `ConfigurableCardPanel - auto-dispose` для Go / Go Project Structure: проверить точный контракт платформы, ownership, create/reset/apply/disposeUIResources, повторные открытия/закрытия Settings, listeners, jobs и освобождение UI. Исправить только нарушение собственного lifecycle; при штатном disposal документировать причину и закрыть без suppression. Подтверждённая утечка или use-after-dispose повышает приоритет. |
| W12 | P2 | **OPEN, источник не установлен.** `NativeFileWatcherImpl - invalid root: &#124;` (в логе символ вертикальной черты): проверить передаваемые в watcher/VFS root paths и протокол нативного watcher точного SDK, отдельно от T11. Если Go Tools передаёт некорректный путь — исправить и проверить Linux/Windows host contracts; если это платформенное сообщение, подтвердить происхождение и зафиксировать в API_AUDIT. Не изменять корректные root paths и не подавлять лог ради тишины. |
| T11 | P1 | **FIXED в проверенных сценариях на `4844798`.** `PluginException: Invalid root` для `GoSyntheticLibrary`/`GoAdditionalLibraries` после удаления local replace и внешнего workspace module. Проверить `GoLibraryProjection.kt` (включая `getSourceRoots()`), публикацию snapshots, VFS invalidation и уведомление индексатора. Не возвращать invalid `VirtualFile` из опубликованных библиотек; корректно отзывать удалённые корни и восстанавливать заново созданные, без поломки identity/alias/dedup и без блокирующего EDT I/O. Проверить удаление/повторное создание local replace и workspace root, асинхронную резолюцию и отсутствие исключения в соответствующих I-сценариях и idea.log. Один фильтр на момент построения snapshot недостаточен, если корень инвалидируется позже. |
| T07 | P2 | Проверить совместное использование с другими языками: глобальный GotoDeclaration и TextMate delegate не перехватывают чужие файлы, не меняют глобальные настройки, корректно делегируют. |

Не подавлять platform/Vulkan/AppArmor/AT-SPI/Kotlin/WM warnings. Ожидаемые checksum SECURITY ERROR в негативном fixture — не дефект Go Tools. Зафиксировать исключения в API_AUDIT и не расширять warning allowlist без доказательств.

### C. UI/UX: компактный нативный интерфейс

Визуальный референс — GoLand/JetBrains, без копирования proprietary ресурсов. Ни инженерных панелей из 90-х, ни воздушных карточек, длинных описаний и лишних жестов. Основные действия доступны в один очевидный шаг, вторичные — рядом с объектом. Нормальная плотность, native toolbar/list/table/chooser/fragments, клавиатура и DPI. Не заменять согласованные рабочие модели настроек ради визуальной косметики.

| ID | Приоритет | Работа и критерий |
|---|---|---|
| U01, U03, U05, D01–D02 | P1 | Project Structure: убрать двойную/избыточную навигацию и взаимоисключающие Settings/Details там, где мешают сопоставлению. Сохранить семь функциональных разделов и транзакцию Apply/Cancel. Наблюдения рядом с относящимися настройками; таблицы используют свободную высоту, а не маленькие вложенные scroll panes. |
| U02, U04, U06–U08, D04–D05 | P2 | Различимые нативные иконки, не дублировать Refresh observations, скрыть пустой detail-блок, разумная ширина подписей, иерархия основных/вторичных действий, placeholder поиска, меньше дополнительных окон. |
| U09–U13, T03 | P2 | Global Go Settings: упростить сочетание tabs и дочерних страниц; убрать пустую Advanced-оболочку и инженерные формулировки; использовать штатные Editor/Inlay/formatting разделы там, где поддержаны. Имеющиеся typed gopls настройки и Advanced JSON доступны, корректно валидируются и не теряются при Apply/Cancel. Не разворачивать новый всеобъемлющий version-aware gopls UI в этом цикле. |
| U14 | P1 | Run Configurations: устранить семантическую путаницу `Store as project file` vs `Share portable run settings`. Использовать очевидную нативную модель sharing, сохранять границу local/portable и не раскрывать локальные env/пути/секреты. Старое хранилище совместимым делать не требуется. |
| U15–U18, D06, T02 | P2 | Компактный Effective Go SDK, доступные частые env/build options, эластичные поля и осмысленное сокращение путей с полным значением по требованию. SDK Preview использует правильный текущий draft и явно отличает наблюдаемое/сохранённое от чернового, не запускает лишние Go queries. |
| U19–U22, D03 | P1/P2 | `GoPackagePicker`: читаемое имя/import path, компактный относительный контекст, различие одинаковых import paths и workspace/module видно сразу; абсолютные пути в tooltip/деталях. Никакой обязательной горизонтальной прокрутки; разумный размер chooser при малом/большом числе результатов. U19–20 и D03 — P1. |
| U23–U27, T04 | P1/P2/P3 | Workspace/Environment/SDK Registry: убрать вложенные скроллы и крошечные таблицы (U24 P1), согласовать нативные toolbar actions, имя SDK не конкурирует с длинным путём, понятные списки при большом числе контекстов. Не ломать Inherit/Set/Unset, masking, native chooser, diff confirmation, SDK selection и workspace editing. Delve в логически отдельном блоке, если это улучшает UX (U27 P3). |
| D07 | P2 | Проверить `GoObservationTable` и другие read-only `JBTextArea` с `text`/`caretPosition` на фоновый scroll. H17.1/H17.2 исправления фокуса и каретки сохранить. Точечный фикс подтверждённой гонки, не общий rewrite. |

Источники UI: свежие `U02-project-structure-registered-*`, `U08-populated-project-*`, `U03-global-settings-registered-*`, `U04-run-build-native-*`, `I44-native-test-result-tree-*`; старые 200% U15/U36 для регрессий. Тестовые размеры окон сами по себе не доказательство визуального дефекта. Проверить реальный UI в native shells, 100/200%, Dark/Light, narrow/wide; читаемость без горизонтального скролла там, где это не таблица с естественно широкими данными; кнопки с естественной шириной; фокус, Tab/Shift+Tab и физический click не сдвигают цель; динамический layout не теряет controls.

### Контрольная точка шага 1

- Один или несколько логически разделённых коммитов/патчей по A+B и C, без обязательных отдельных этапов приёмки каждого косметического ID. Build/host на каждый кандидат. Native + затронутая Integration после A+B; UI на 100%/200% обе темы после C; для изменённых lifecycle/configuration контрактов — также Integration. При необходимости начать с одного проблемного профиля.
- Нет лишних Kotlin warnings, кроме доказанных W05–W06; runtime-источники разобраны. Реальный plugin ZIP чист. Нет инженерных меню/прототипов. Все ключевые UI-проблемы P1 исправлены; P2/P3 имеют конкретный результат/обоснование. Принятые H17.1/H17.2 не регрессировали.

### Контрольная точка R29.1a — cleanup / hygiene (PASS по сообщению владельца)

- G01–G10, D08: удалены шесть инженерных production-файлов, четыре действия и группа меню. DAP-эксперимент остаётся в истории Git. Штатные Delve discovery/validation и диагностика сохранены. G11: удалены поля отладочного состояния Build Action; U/I-проверка использует реальные кнопки и исполнение.
- G12–G16/W10: удалены замеры резолюции, временные LSP/UTF-16, URI и auto-import traces; полезная диагностика оставлена, дорогие lifecycle DEBUG-вычисления выполняются только при включённом уровне. G17–G23: удалены неиспользуемые абстракции; проверки перенесены на рабочие structured diagnostics, workspace resolver/projection, manifest generation и output approval. Test-only URL helper перенесён в companion. G24–G27: новые имена GoSettings/GoSettingsConfigurable/serverConfiguration, ключи `openide.tools.go.*`, без миграции.
- G28–G30: просмотр регистраций, ресурсов и ссылок из main/test; все 14 иконок имеют production-потребителей, темы/preview/templates оставлены. Не удалены необходимые адаптеры и контракты наблюдения. Дополнительная ревизия API — при последующих правках, не объявлена исчерпывающей. G31: действующий Build checker проверяет packaged Go classes и отсутствие инженерного меню; проверка реального дистрибутива ещё CI_PENDING.
- W01–W04: устранены десять исходных предупреждающих мест companion (localizedMessage, redundant safe calls, fresh OpenProjectTask builder); точная компиляция ожидается. W05–W06: четыре исходных pinned-исключения без изменений.
- W07/T01 OPEN: причина подтверждена `ExecutionManagerImpl` и `RunContentManagerImpl` ветки `idea/263.7307.200`: штатный manager регистрирует ID до showRunContent; ID/setter/coroutine scope помечены Internal. Не присваивать случайный ID и не заводить ещё один internal adapter ради тишины. Нужен штатный lifecycle с сохранением failure/cancel/console и без рекурсивных Before Launch. W08/T06, W09/T05, W11, T07 OPEN: runtime-проверка владельца disposable, временной metadata, lifecycle Settings и межъязыковой изоляции; исходный лог не доказывает конкретный безопасный fix. См. API_AUDIT.
- C (U01–U27, D01–D07, T02–T04) OPEN: отдельный UI/UX patch. R29.1 не закрыт; R29.2 не начат. Существующая матрица и R28 mapping неизменны. Локально проверены Build checker (10 тестов) и GoLibrarySyncChecks; полный Kotlin/product check блокирован отсутствием полноценного Gson/целевого SDK/Java 25. CI: Build/host, Native и один all-профиль Dark 100% на текущем SHA перед дальнейшими изменениями.

### Контрольная точка R29.1b — native execution lifecycle / UI polish (CI_PENDING)

- Владелец подтвердил успешную приёмку R29.1a; свежий SHA и самостоятельные raw reports для этого кандидата не предоставлены. Базовое дерево восстановлено по принятым патчам, не по предполагаемому новому SHA.
- W07/T01: Before Launch использует одноразовый несохраняемый RunProfile, штатные ExecutionEnvironmentBuilder/ProgramRunner/CommandLineState, события ExecutionManager и прежний GoNativeExecution. Нет ручного showRunContent, присваивания internal ID или рекурсивных Before Launch. Сохраняются наследование compile context, native console, отменяемый progress и gating. Проверки I36/I57 требуют реального child processStarted и совпадения handler; целевой ABI и отсутствие runtime warning ещё CI_PENDING. См. API_AUDIT.
- W08/T06: три directory chooser привязаны к disposable Run Editor при установке path completion, вместо повторной установки с null owner. Это устранение конкретной точки риска, не доказанное закрытие исходного runtime warning. W09/T05, W11, T07 остаются OPEN; без свежей трассировки не подавлять LSP/platform warnings и не менять глобальные adapters по предположению.
- U03–U08, D01–D02, D04–D05: Settings и observations больше не взаимоисключающие views; одна страница, общая refresh action, явный переход к observations/settings, таблицы используют больше высоты при доступном viewport, поиск имеет placeholder, детали не требуют отдельного раскрытия, подписи компактнее. U01/U02 остаются частичными: сохранены семь внутренних страниц и responsive navigation ради единой транзакции; нативная структура Settings/иконки ещё требуют оценки по фактическому UI.
- U11/U13/T03: глобальный Advanced JSON сразу доступен, краткая формулировка Go default; typed semantic controls сохранены. U09/U10/U12 — дальнейшая native integration и визуальная оценка, не объявлены закрытыми.
- U14–U18/D06/T02: различие Store as project file и Share portable run settings пояснено в самой форме; семантика разделения portable/local не изменена. Частые build/environment fragments включены по умолчанию. SDK Preview использует черновой effective configuration и PATH/GOROOT, различает draft и saved observation, не запускает Go. U14 остаётся PARTIAL (два независимых переключателя); U15/U16/U18 требуют проверки фактической геометрии, особенно при 200%.
- U19–U22/D03: Package Picker — компактный import path/context, стабильное различение совпадающих import paths, отдельное доступное поле полных путей и tooltip, без horizontal scroll. SDK registry отображает имя/версию, выбранный полный путь отдельно. U23/U25/U27 не завершены; U24/T04 улучшены в общей observation table, собственные Workspace/Environment editors не перепроектированы. D07: read-only observation details и новые path fields не прокручивают родителя при фоновом изменении без фокуса. H17 focus/caret guards сохранены.
- Локально с установленным Kotlin/JDK выполнены GoRunUiChecks и GoChoiceFieldChecks. Полный OpenIDE SDK/Java 25 runtime не доступен. R29.1b — кандидат, не закрытие R29.1; незавершённые позиции C/B остаются в текущем плане. Никаких новых case IDs, матриц или CI workflow. Сначала Build + Native + Dark 100% all; затем существующие UI профили Dark/Light 100/200% после успешной сборки и native lifecycle. Сравнить warnings и UI с исходным аудитом, не считать PASS исходных проверок доказательством полного визуального паритета.

### Контрольная точка R29.1b.1 — исправление UI-регрессий (113/114, 644e287)

- Фактический CI `a705054243dfded2d677a31afa4a21b25f24fe3b`: Build и оба host checks PASS; Native 7/7; Dark 100% 94/98 (60/60 Integration, 34/38 UI); Dark и Light 200% по 32/38 UI. Все три graphical reports без infrastructureErrors. I09/I36/I57 PASS; W07/T01 и W08/T06: прежние сообщения отсутствуют во всех трёх основных idea.log, штатный lifecycle сохраняем. Build log содержит ровно четыре известных compiler warnings. W09/T05 и W11 остаются открытыми; также наблюдаются два Invalid root в fixtures с удаляемыми локальными зависимостями (проверить lifecycle VFS/library projection, не подавлять).
- U02: при узком диалоге 200% панель высотой 22 px, внутренний viewport отрицательной высоты из-за фиксированных действий. Вернуть прокручиваемые действия внутрь единого документа и компактный заголовок; настройки и наблюдения не скрываются, одна Refresh на текущей странице. U20: read-only observation table/detail используют стандартные Tab/Shift+Tab для обхода формы; стрелки таблицы сохраняются. U16–U18: вернуть условную видимость Build options и Environment variables, чтобы удаление фрагмента с Apply сохранялось при reopen; не менять тесты. U04: native RunManager показывает заглушку indexing; дождаться smart mode до открытия модального окна, как в существующем withR28RunShell; не увеличивать таймаут ожидания формы.
- Следующий прогон: UI 100% Dark и UI 200% обе темы; затем обычный полный профиль перед закрытием R29.1. Остальные обязательства R29.1 не объявляются закрытыми. Локальная полная GUI/SDK-проверка недоступна.

### Дополнение к B — результаты разбора runtime-логов R29.1b

Источник: `r29-1b-a705054.zip`, основные `logs/idea.log` трёх профилей, и baseline R28 `go-integration-report-all-scale-1.0-dark.zip` на `52bc406`. Счётчики — вхождения текста, не число уникальных событий или сценариев; cold-start logs сюда не включены. UI-only профили не эквивалентны all-профилю по набору сценариев.

| Сообщение | R28 Dark 100% all | R29 Dark 100% all | R29 Dark 200% UI | R29 Light 200% UI |
|---|---:|---:|---:|---:|
| `PluginException: Invalid root` (T11) | 1 | 2 | 0 | 0 |
| `NativeFileWatcherImpl - invalid root: &#124;` (W12) | 31 | 31 | 12 | 13 |
| `no package metadata` (W09/T05) | 20 | 20 | 7 | 4 |
| `auto-dispose` (W11) | 18 | 18 | 17 | 17 |
| `ContentDescriptorId was not assigned` (W07/T01) | 8 | 0 | 0 | 0 |
| `use project as a parent disposable` (W08/T06) | 4 | 0 | 0 | 0 |

- T11: в R28 инвалидированный `r28-local-alias/dep`; в R29 — тот же local replace и `r28-run-context-outside` (workspace). Это ранее существовавший дефект, не новая R29-регрессия. Предполагаемая гонка между VFS invalidation и обновлением library projection требует проверки; механизм не объявлен доказанным только по логам.
- W12 — отдельный источник предупреждений, не объединять с T11 без доказательства связи. W09/T05 и W11 сохраняют исходные ID, дублирующих задач нет. T07 и остальные незакрытые UI-пункты также остаются в R29.1.
- Порядок: после текущего UI-прогона исправить T11 независимо от его результата; параллельно локализовать W12, W09/T05 и W11 по точному SDK и действующим fixtures. Проверить существующими Native/Integration/UI сценариями и первичными логами; добавить только необходимую регрессию актуального поведения, если существующие assertions не ловят дефект. Не расширять инфраструктуру приёмки. Не переходить к R29.2 с открытым T11; W12/W09/W11 закрывать по фактической причине, а не по исчезновению строки из лога. Результат R29.1b.1 приведён ниже.

### Контрольная точка R29.1b.2 — T11 и U28 (PASS для обоих, 4844798)

- `r29-1b-1-644e287.zip`: UI Dark 100% и Dark 200% по 38/38, Light 200% 37/38 (113/114). U02/U04/U16/U17/U18/U20 прошли во всех трёх профилях. Единственное новое падение — U28, timeout при первом reopen configured Git module с ожидаемым восстановлением редактора и нового gopls. Первый gopls завершился штатно при закрытии исходного проекта; после reopen проект открывается, индексация завершена, но нового запуска gopls для этого проекта не видно. Исходный failure screenshot получен после cleanup и не показывает состояние нового проекта. Отсутствие вкладки или нарушение LSP lifecycle пока не доказаны.
- U28: ожидать native project initialization/post-startup/smart mode до сохранения и закрытия; `ProjectManager.closeAndDispose` сам выполняет сохранение (pinned upstream 263.7307.200). Убрать дублирующий `Project.save()`. Перед закрытием проверить наличие исходной вкладки; при повторном отказе сохранить состояние reopened project и его screenshot до cleanup. Условия reopen (вкладка, native LSP, настройки, Before Launch, затем no-demand reopen) и существующий 180s timeout не ослаблены; никакого самостоятельного открытия файла после reopen. Это кандидат на устранение раннего закрытия, не доказанный диагноз.
- T11: stack trace `RootFileValidityChecker -> NonIncrementalContributors -> PsiVFSListener.filesDeleted` подтверждает чтение ранее опубликованной библиотеки прямо при VFS deletion. `GoSyntheticLibrary.getSourceRoots` проверяет live validity даже у сохранённого объекта; live view `GoLibraryProjection.libraries` исключает invalid roots. Полный published set хранится отдельно, чтобы следующий publish по-прежнему уведомлял платформу об удалении/добавлении, сохраняя физическую identity и aliases. Без новых событий, I/O и задержек. I46/I50 проверяют live provider и ранее полученные библиотеки непосредственно после VFS refresh. T11 остаётся CI_PENDING до Dark 100% all, успешного восстановления aliases и отсутствия `PluginException: Invalid root` в idea.log.
- W07/W08 по-прежнему отсутствуют в трёх UI logs `644e287`. W12: 12/13/13, W11: 18/18/18, W09: 4/4/4 (Dark 100% / Dark 200% / Light 200%). Это UI-only профили. W12/W09/W11/T07 остаются открытыми; остаточные задачи блока C также не объявлены закрытыми. Архив содержит только два integration workflow, новых Build/Native результатов на `644e287` нет.
- Следующий прогон после патча: Dark 100% all (T11) + Light 200% UI (U28), Build по push. Не увеличивать число сценариев или повторять всю матрицу на каждой итерации.

### Контрольная точка R29.1b.3 — U33 native prompt ownership (CI_PENDING)

- `r29-1b-2-4844798.zip`: Build и оба host checks PASS; Dark 100% all 98/98, Light 200% UI 37/38 (135/136). U28 PASS в обоих профилях. Native отдельным workflow на этом SHA не запускался. Четыре согласованных Kotlin warnings, W07/W08 отсутствуют в обоих основных idea.log.
- T11: I46/I50 PASS, проверены live/retained source roots при удалении, восстановления в fixtures проходят; `PluginException: Invalid root` отсутствует во всех idea.log архива. Исправление принято в пределах существующих проверок.
- U33: timeout первого prompt `cancel-module-0` на OK до создания манифеста. Trace: previewShowing=true, previewActive=true, aimed=false, 0 press/release/action. Desktop screenshot до recovery не показывает окно, но геометрия активного диалога в исходных артефактах отсутствует. Нельзя доказать off-screen, неправильный owner, блокировку hit-test или ошибку Robot по этим данным.
- Pinned upstream `idea/263.7307.200`: `DialogWrapperPeerImpl` project-only constructor может выбрать most recent focused window; `Messages.showInputDialog(Component, ...)` и `WindowManager.getFrame(Project)` доступны публично. `GoNewManifestAction` привязывает оба native prompts к showing action context component либо showing project frame, fallback на прежний Project overload при отсутствии окна. Гипотеза исправления ownership, не доказанная первопричина. Два prompt, cancel, validation, creation, trust и selection сохраняются.
- Приёмка сохраняет физический click contract и существующий 10s timeout. Failure evidence фиксирует причину отказа target, координаты target/pointer, bounds диалога/owner/button/screens и screenshot/geometry до cleanup. Никакого перемещения/активации диалога тестом или программного клика вместо физического. Успешные click traces сохраняют прежние поля и контракт.
- W12: 31/13; W11: 18/18; `no package metadata`: 19/4 (вхождения в основных idea.log Dark 100% all / Light 200% UI). W09/W11/W12/T07 и остаточные C остаются открытыми. Сравнение all и UI-only не является измерением регрессии числа предупреждений.
- Следующий прогон: Build по push, Light 200% UI. Полную матрицу не запускать на каждой итерации. Не переходить к R29.2, пока не разобраны оставшиеся обязательства первого шага.

### Контрольная точка R29.1c — ownership / UI consolidation (CI_PENDING)

- R29.1b.3 `ff74efa`: Build/host PASS, Light 200% UI 38/38; U33 прошёл, шесть физических кликов доставлены. W07/W08/W10/T11 отсутствуют, W09/W11/W12 = 4/18/13. Native и Integration на этом SHA не запускались. Исправлен новый unnecessary safe call в companion.
- W11: у native browse component есть Disposable lifecycle; ConfigurableCardPanel auto-dispose означает, что дочерний компонент не освобождён владельцем. Создаём новый draft/view на каждый UI lifetime, явно освобождаем executable pickers (в том числе Delve), completion принадлежит самому picker. U02 повторно открывает тот же Configurable; проверка W11 — свежие raw logs. Не подавляем warning.
- W09/T05: несовместимый manifest в I24 ожидаемо лишает gopls package metadata. I24 дополнен проверкой наличия установленной semantic markup до/после восстановления manifest и native session. Не отключаем native LSP запросы по предположению о состоянии Go graph. OPEN до фактической проверки восстановления; сообщения могут оставаться штатной деградацией.
- W12: pinned NativeFileWatcherImpl добавляет `|` сам как prefix flat root и логирует stderr fsnotifier; GoTools передаёт абсолютные Path, в том числе корректный `/` для поиска `/go.work`. Не передаём literal `|`. Точное место потери path пока не установлено, не выкидываем корректный root и не подавляем log. OPEN (платформенный protocol/normalization, нужна фактическая трасса для окончательного диагноза).
- T07: editor action/Enter/indent/highlighter ограничены local valid Go TextMate file, остальные делегируют native. Дополнительная проверка embedded foreign lexical scope. Это source/policy evidence, не полный mixed-language runtime test; T07 ещё требует подтверждения.
- U01/U09: Go Project Structure отдельный native Settings entry, не под Go; собственные семь разделов сохранены ради общей Apply/Cancel transaction. U06: пустой detail panel скрыт. U14: portable target/arguments ясно отделены от native XML location, граница local-only сохранена. U23/U26: компактные context labels с полными путями и различением совпадений; U27: optional Delve без дополнительного disclosure. U02/U10/U25 требуют визуальной оценки, U12 остаётся непроверенным platform integration gap — не добавляем второй inlay frontend. Не объявляем весь C закрытым по одному source diff.
- CI: Build/host, Native, Dark 100% all, Light 100% UI и оба 200% UI; текущая матрица/registry без новых case IDs. Проверить raw logs, I24, повторное открытие Settings, geometry и sharing/local secrecy. Остатки W12/T07/U12 фиксировать по реальному поведению, не выдавать гипотезы за PASS. R29.2 пока не начат.

## Шаг 2 — R29.2: Functional parity и завершение цикла

### D. Execution / Test DX

Использовать существующий engine, платформенные Run/SM Test contracts и gopls, не создавать второй runner/анализатор. Проверить реально доступные SDK hooks до реализации.

| ID | Приоритет | Работа и критерий |
|---|---|---|
| F01 | P1 | Нативные Run gutter actions для main/test/benchmark, только корректные Go contexts и поддерживаемые данные gopls. Не обещать Debug до реализации Delve/XDebugger. |
| F02 | P1 | Контекстный Run из editor/Project View, временная configuration выбирает правильный module/workspace/package/test; переиспользует штатный RunManager и existing execution engine. |
| F03 | P1 | Rerun Failed Tests через native test UI; только упавшие тесты с корректными package/subtest идентификаторами, контекстом, отменой, без повторного запуска всего проекта под видом failed rerun. |
| F04 | P1 | `GoTestEvents` → корректные location hints/`SMTestLocator` или эквивалент pinned SDK; переход из дерева к реальному исходнику, в том числе subtests где источник доступен. |
| F05 | P1 | Повторный запуск отдельного test/subtest из дерева; корректное экранирование regexp, slash-containing names и сохранение контекста. |
| F06 | P2 | Навигация из compiler errors/stack traces, нативные console filters, правильные cwd/paths; не превращать arbitrary output в ложные ссылки. |
| F07–F08 | P2 | Выбор тестовых функций вместо обязательного regexp (оставить ручной advanced ввод), распространённые `-race`, `-count`, `-timeout` без дублирующих/конфликтующих флагов; сохранить корректную передачу raw arguments. |

Проверить I44/I50 и действующие Build/Run/Test/Tool/Before Launch сценарии. Добавить только целевые проверки нового поведения: контекстный запуск, failed rerun, тестовая навигация, вложенные имена/контексты. GoLand references: [running tests](https://www.jetbrains.com/help/go/performing-tests.html), [run/debug configurations](https://www.jetbrains.com/help/go/run-debug-configuration.html).

### E. Editor / Module parity

| ID | Приоритет | Работа и критерий |
|---|---|---|
| F09–F10 | P1/P2 | Штатный Show Usages / Find Usages, Find Tool Window, поддерживаемая группировка/фильтрация/re-run на основе existing gopls references. Сохранить точные same-line offsets, native navigation, cancellation и Code Vision; не строить второй индекс. |
| F11–F12 | P2 | Quick Documentation и Parameter Info (signature/active argument). Сначала проверить уже работающий native LSP frontend; дополнить только реальные пробелы, без второго hover/signature engine и самописной семантики. |
| F13 | P2 | Проверить отмену stale navigation при смене вкладки/редактора/проекта и изменении документа; не применять устаревшие результаты. |
| F14 | P1 | Нативные контекстные действия Download/Tidy/Verify/Vendor/Workspace Sync с правильным target и понятными результатами; переиспользовать server command/Go Tool pipeline. Tidy/vendor/upgrade только по явному действию. |
| F15–F16 | P2 | Версии и обновление зависимости через configured Go toolchain; переход из dependency list к manifest/source. Действия respect effective env, trust, cancellation, local replace/vendor/workspace. |
| F17 | P3 | Граф уже наблюдаемых зависимостей только если есть пригодное платформенное представление и данные Go. Не писать отдельный graph UI/резолвер ради полного паритета; иначе явно отложить. |

Сверять GoLand по официальным feature docs, например [find usages](https://www.jetbrains.com/help/go/find-usages.html), [Go modules](https://www.jetbrains.com/help/go/go-modules.html). Сначала проверять native LSP/SDK поведение, затем фиксировать конкретный gap; невозможность API — документированный BLOCKED, а не суррогат функции. Сохранять общую архитектуру, сетевую политику и ограничения точного SDK.

### F. Завершение документации и приёмки

| ID | Приоритет | Работа |
|---|---|---|
| T08–T10 | P2/P3 | README — действующее состояние; STATUS — актуальный SHA, результаты и оставшиеся ограничения; старые checkpoints в history, API/API_AUDIT/ARCHITECTURE — только актуальные решения и чётко исторические сведения; CHANGELOG — изменения и результаты. Начальная уборка выполнена при создании плана; закрытие — после реализации и фактического CI. |

1. После D — Build/host, Native и необходимые Integration/UI; после E — targeted проверки и один финальный полный прогон на том же SHA. Запуски — [SMOKE_TEST](SMOKE_TEST.md). Сохранять manual acceptance, partial/matrix и существующий evidence gate. Не увеличивать таймауты/ослаблять физические UI assertions для сокрытия дефекта. Не требовать новой матрицы на каждое мелкое изменение.
2. Итог: все текущие уникальные сценарии плюс необходимые тесты реально добавленных функций; точные counts из registry (R28 baseline 105 unique / 595 executions). Все 6 профилей зелёные; Build/host и Native на том же SHA; итоговый валидатор — существующий, без нового мета-уровня. При добавлении случаев обновить registry/traceability согласованно, не переписывать исходный 92-case R28 план и не выдавать его partial coverage за полное.
3. Все P1 закрыты; P2 либо исправлены, либо есть проверяемая причина, почему не являются дефектом/реализуемым пробелом; P3 явно разрешены/отложены. Нет новых actionable warnings, production engineering junk, известных незакрытых геометрических P1 или regressions. Состояние/ограничения отражены в STATUS. Оценка UX по репрезентативным скриншотам, при необходимости короткая пользовательская проверка спорного UI — без ручного повторения 595 случаев.
4. Закрыть R29 и перейти к новым функциям. Не объявлять полную GoLand parity, завершение всех 92 исходных требований или release acceptance автоматически. Отдельное решение владельца для выпуска/merge. Не начинать R29.3/R30-acceptance ради совершенствования приёмки.

## Вне R29

Delve/XDebugger/xdbg (реализация отладки), golangci-lint, coverage/profiling/Go Trace, Remote Tools/SSH/WSL, комплексные templates/postfix/refactor и иные новые подсистемы. Сохраняем существующие Delve settings/discovery и graceful absence. Из архитектурных исключений: независимый анализ Go, mixed Go/JVM, автоматическая установка, публичные vulnerability services, forced network sandbox, unsupported semantic actions. Не считать согласованные исключения дефектами. После R29 владелец выбирает следующую новую функцию.
