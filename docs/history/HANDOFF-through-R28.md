# HANDOFF — OpenIDE Go & Remote SSH

Дата передачи: 2026-12-09.

## 0. Задача для нового чата

Разработать два самостоятельных расширения (плагина IntelliJ Platform) для **OpenIDE** — российской IDE на основе IntelliJ Platform, а не для Zed, Lathe, VS Code или Apache NetBeans:

1. **Go** — полноценная Go IDE на основе `gopls` и `go-codelens`, с нативным UX уровня GoLand.
2. **Remote SSH** — полноценное открытие и разработка удалённых проектов по SSH, с UX уровня JetBrains Gateway / Remote Development и удобством Zed/Lathe Remote SSH.

Имена продуктов, plugin ID, структура репозитория и конкретные версии зависимостей пока не утверждены. Это новый проект. Код для него ещё не написан. Не выдавать предложения в этом документе за уже реализованные функции.

Главная цель — получить нормальный повседневный JetBrains experience, а не редактор с подсветкой и набором shell-команд. Использовать нативные возможности IntelliJ Platform по максимуму. Оба плагина должны работать независимо: Go не требует Remote SSH для локальной разработки, Remote SSH не привязан к Go. Совместное использование должно давать полный цикл удалённой Go-разработки.

**Начать с исследования платформы и проверяемых прототипов, а не с написания огромного неподтверждённого проекта.** В этом чате ассистент берёт на себя разработку, исследование API, сборку, тесты, патчи и сопровождение. Пользователь принимает решения о продукте и проверяет реальные сценарии в IDE.

## 1. Контекст пользователя и рабочие ограничения

- Пользователь — разработчик Go с сильным бэкграундом в Java/JVM и архитектуре библиотек. Не нужно объяснять базовые вещи о программировании. Однако внутренности IDE и разработку плагинов он делегирует ассистенту.
- Рабочая среда: Windows amd64, без WSL на рабочих ПК. Целевые серверы — Linux amd64. Сначала поддержать именно этот сценарий, включая Windows → Linux по SSH. Другие архитектуры и ОС не объявлять поддержанными без проверки.
- Go в текущем рабочем контексте — 1.27; ранее на ноутбуке проверялся Go 1.27.5. Версии Go, gopls, Delve и SDK перепроверить на фактической целевой машине. Не фиксировать требования на основании одного номера из переписки.
- Корпоративный контур закрыт от интернета. Внешние запросы могут возвращать HTTP 401 или некорректный для ожидаемого API ответ. Изредка доступен временный прокси. Есть внутренние реестры и кэши, в частности Go Athens. Обычная работа не должна требовать GitHub, внешнего Marketplace, телеметрии или проверки latest release.
- Разработка/CI может происходить с доступом к интернету, но установка и использование в корпоративном контуре должны быть офлайн. Различать build-time и runtime зависимости.
- Пользователь часть времени работает с телефоном через Termux, путь к скачанным файлам — `~/home/Download`. Команды применения патчей давать одной цепочкой через `&&`.
- Патч отдавать отдельной простой Markdown-ссылкой с текстом **«Скачать PATCH»**, без карточек, превью и длинного имени в тексте ссылки. Дополнительно допустим ZIP всех исходников.
- Русский язык обсуждения; код, идентификаторы и стандартные названия UI — английские, с нормальной локализацией при необходимости.

## 2. Предыдущий успешный проект: чему научил Lathe Tools

Предыдущий проект: <https://github.com/LampaTorsherov/lathe-tools>.

Целевая IDE: Lathe 1.28.0 (форк Zed). Run Configurations 0.6.0 доведён до рабочего состояния, интегрированный Sidebar входит в него, локальная Windows-приёмка завершена, Windows → Linux SSH предварительно проверен пользователем. Пользователь распорядился слить экспериментальную ветку в main; фактическое состояние Git-репозитория отдельно не проверялось. TODO отложен и в новый проект не входит.

Полезные результаты:

- Нативные панели, конфигурации Build/Run/Debug, быстрый выбор, закреплённые действия, сохранение состояния.
- Полноценная отладка Go через Delve; публикация и ротация сценариев; импорт/экспорт с системными диалогами, ревью и дедупликацией.
- Одно хранилище и единый механизм исполнения вместо отдельных копий конфигураций для разных UI.
- Для ограниченного API Lathe потребовался нативный Rust host bridge. В новом проекте это **не готовое архитектурное решение**: IntelliJ Platform предоставляет другой API, и сначала надо искать штатные механизмы.
- В Lathe фиксированный hotkey и проверка окна были вынужденным обходом отсутствующего API. Не переносить эмуляцию клавиатуры, внешние PowerShell-скрипты, watcher-задержки и манипуляции глобальным debug.json в OpenIDE, если доступны прямые Run/Debug API.
- Публикация debug.json не означала, что IDE его уже перечитала. Сначала нашли гонку, затем изучили watcher и проверили обход экспериментально. В новом проекте предпочитать явные подтверждения, lifecycle callbacks и реальные контракты вместо Sleep.
- На чистой рабочей машине обнаружились зависимости, скрытые домашней установкой: keymap и кэш delve-shim-dap. Проверять установку на чистом профиле IDE и в закрытом контуре.
- Пользователь оценил короткие уведомления, понятные формы, ровные строки, нативные меню, компактные панели. Технический вывод и тайминги должны оставаться в специальных командах диагностики.
- До первого релиза не поддерживать промежуточные схемы и миграции ради самих себя. Первая публичная схема — 1. Стабильную совместимость обеспечить уже после выхода реального релиза.

Не переносить исходники Lathe как основу OpenIDE. Переносится подход к качеству, а не Rust/WASM-реализация.

## 3. Что известно о платформе на дату handoff

Проверено по публичным источникам 2026-12-09:

- OpenIDE основана на IntelliJ Platform. Открытая базовая редакция публикуется на GitFlic под AGPLv3; сторонние плагины разрабатываются через IntelliJ Platform SDK. Совместимый ZIP/JAR можно установить с диска [S1–S3].
- Документация Go описывает плагин 1.0.1 для OpenIDE Pro 2026.2.3. Базовые Go-возможности есть в бесплатной редакции, полные — в Pro [S4]. Целевая установка пользователя ещё не идентифицирована по build number.
- В Marketplace OpenIDE есть LSP4IJ. Это кандидат на переиспользование LSP/DAP клиента вместо самостоятельной реализации протоколов [S5–S7]. Совместимость конкретной версии и необходимые extension points предстоит проверить.
- Найден вероятный `go-codelens`, который пользователь имеет в виду: `Johnny0x38E/go-codelens-for-zed`. Репозиторий MIT, отдельный Go-сервер `go-codelens-ls`, работающий рядом с gopls. Он предоставляет информацию об использованиях и связях интерфейсов/реализаций [S8]. Точное соответствие намерению пользователя подтвердить, если выяснится, что нужен другой проект. Не копировать Zed WASM-адаптер.
- Документация OpenIDE о SSH неоднозначна: сравнительная таблица редакций называет SSH/WSL в Remote Targets (Pro), а страница миграции отдельно относит полноценный Gateway-подобный Remote Development к планам [S9–S10]. Это могут быть разные уровни удалённой разработки. Не делать из этого вывода, что бесплатная сборка имеет готовый split backend.
- IntelliJ SDK документирует Split Mode [S11], но это само по себе не доказывает, что в открытой сборке OpenIDE есть доступный для независимого плагина транспорт, сервер и frontend. Требуется аудит исходников и установленной дистрибуции.

Цель — самостоятельные плагины для открытой платформы. Не использовать закрытые GoLand/Ultimate/Pro-плагины как обязательную зависимость, не заимствовать закрытые реализации и не обходить лицензирование. Проверить лицензии всех компонентов, условия распространения и совместимость зависимостей. Если публичного API недостаточно, показать ограничение и обсудить архитектурный выбор с пользователем.

### 3.1. Что надо выяснить до первого реального коммита

Получить минимально необходимую информацию об установленной OpenIDE (Help → About / build number, редакция, JBR, ОС, список релевантных bundled plugins, путь к IDE). Не спрашивать заново то, что уже известно.

Затем зафиксировать:

- точный Git tag/commit исходников OpenIDE и соответствие IntelliJ Platform build;
- совместимые JDK/JBR, Gradle wrapper, IntelliJ Platform Gradle Plugin, Kotlin/Java toolchain;
- доступность публичных API, module/plugin IDs и optional dependencies;
- что в базовой редакции уже делает Go-файлы языком IDE (FileType, Language, parser, PSI, LSP integration); возможные конфликты с bundled Go;
- доступность LSP4IJ и DAP: запуск нескольких серверов на один язык, client commands, CodeLens, нативные редакторные интеграции, native debugger/test runner;
- наличие VFS/remote filesystem API, remote execution, терминала, VCS, remote environment/target API, frontend/backend transport; отличить open-source и закрытые реализации;
- проверяемый способ собирать плагин под точный OpenIDE SDK, включая вариант локальной IDE distribution, а не случайную последнюю IDEA Ultimate;
- лицензии, исходники и версии gopls, go-codelens-ls, Delve, LSP4IJ и других выбранных зависимостей.

Результат — небольшой `RESEARCH.md` / `API.md` с таблицей: возможность / конкретный класс или extension point / ссылка на исходник / доступность в целевом build / ограничение / как проверить. Не считать документацию доказательством runtime работоспособности.

## 4. Плагин №1 — Go

### 4.1. Цель продукта

Go-проект открывается в OpenIDE как обычный полноценный IDE-проект. Пользователь получает привычный GoLand UX без необходимости самостоятельно склеивать LSP, shell tasks и DAP-конфигурации.

Обязательная основа: `gopls` для семантики Go и `go-codelens` для дополнительных семантических связей. Не писать собственный Go type checker, индексатор всего мира или независимую реализацию компилятора, когда есть стандартные инструменты Go.

### 4.2. Предлагаемое разделение компонентов

```text
OpenIDE / IntelliJ Platform
  └── Go plugin
      ├── Language/editor integration (FileType, syntax, PSI при необходимости)
      ├── Project & Go SDK model
      ├── LSP client integration
      │   ├── gopls                 — основной сервер
      │   └── go-codelens-ls         — дополнительные линзы
      ├── Native editor UX           — navigation, hints, gutter, intentions
      ├── Native Run/Test/Debug      — go toolchain, Delve
      └── Execution environment     — локально или remote API
```

Это логическая схема, не утверждённые имена пакетов. Сначала проверить возможность LSP4IJ или другого доступного штатного клиента. Не встраивать два конфликтующих LSP4J одновременно. Если LSP4IJ достаточно — предпочесть интеграцию поверх его API; если нет — определить минимально необходимую реализацию. Решение об обязательной/optional зависимости принимается после probe.

### 4.3. Функциональный объём

**Язык и редактор**

- `.go`, `go.mod`, `go.sum`, `go.work`; корректное определение workspace и модулей, несколько main-пакетов, multi-module, internal/external test packages, vendor, build tags, cgo, зависимости из module cache.
- Синтаксическая и семантическая подсветка, completion, auto-import, parameter info, hover/documentation, диагностика и quick fixes, форматирование и organize imports, inlay hints.
- Нативная навигация: declaration, references/usages, implementations, type definition, workspace symbols, outline/structure. Поддержка Find Usages, Search Everywhere и Go to Symbol в пределах реально доступного API.
- Rename и прочие доступные gopls refactoring/code actions с корректным применением WorkspaceEdit: preview для рискованных изменений, undo/redo, корректная работа с несохранёнными буферами, отсутствие скрытой порчи файла.
- Документация и навигация к исходникам зависимостей/стандартной библиотеки. Визуальный референс — GoLand; не заменять нативные usages/search окна самодельной веб-страницей.

**CodeLens и интерфейсы**

- Количество usages/references у объявлений, методы и поля (где поддерживает сервер), число реализаций интерфейса и методы-реализации, обратные связи от конкретного типа/метода к интерфейсу.
- Клик по линзе открывает нативный список результатов или переходит к единственному результату. Gutter navigation для implements/implemented by, если доступно; избегать дублей одного и того же индикатора.
- Корректная Go-семантика: pointer/value method sets, embedded/promoted methods, aliases, generic types, implicit interfaces, workspace с go.work и тестовыми пакетами. Не заменять семантику текстовым совпадением.
- Изучить реальный протокол `go-codelens-ls` на зафиксированном commit: capabilities, initialize, didOpen/didChange/didSave, custom command IDs, формат аргументов навигации и поведение с dirty buffers.
- Не смешивать источники diagnostics, completion и rename: основным остаётся gopls. Отдельно проверить, что дополнительный сервер не конфликтует с обычными gopls CodeLens (`go generate`, tests, tidy и прочие).
- Отдельная настройка включения CodeLens, refresh/cancellation, кеширование по revision документа; никаких блокирующих запросов на EDT и бесконтрольного повторного сканирования всего проекта.

**Проект и toolchain**

- Автоопределение установленного Go с возможностью указать путь вручную. Явные Go SDK, gopls, go-codelens-ls, dlv; разные версии на разных проектах при необходимости.
- Корректные GOROOT, GOPATH, GOMODCACHE, GOCACHE, GOENV, GOWORK, GOPROXY, GOPRIVATE, GONOPROXY, GONOSUMDB, GOSUMDB, GOTOOLCHAIN, GOFLAGS; уважать проектное окружение, не перетирать системные настройки.
- Не менять пользовательские security settings и не отключать TLS/проверку сертификатов. Не запускать автоматический download/toolchain switching в обход офлайн-политики пользователя.
- Нормальная страница настроек, проверка версии и доступности инструментов, явный выбор локальных бинарников или офлайн bundle; отсутствие сетевых запросов для определения latest при каждом запуске.

**Run / Build / Test**

- Штатные RunConfiguration/ConfigurationType, Run Manager, редактор параметров и встроенные Run/Debug executors. Не создавать параллельный менеджер конфигураций без крайней необходимости.
- Gutter Run/Debug для `main`, тестов и benchmark; конфигурации package/file (где семантически корректно), `go build`, `go run`, `go test`, custom build args, program args, env, cwd, before-launch build.
- Передача argv без потери пробелов, пустых аргументов, кавычек, Unicode. Не превращать массив в неэкранированную shell-строку. При ошибке сборки не запускать старый бинарник.
- Нативный вывод, hyperlinks ошибок, stop/restart, остановка всего относящегося к задаче дерева процессов.
- `go test -json` → нативное дерево тестов, под-тесты, запуск отдельных Test/Benchmark, повтор failed tests. Отдельно обсудить coverage, pprof, fuzz tests; это следующий уровень полноценной IDE, не считать готовым по одному удачному запуску.

**Debug**

- Delve DAP через доступный DAP/XDebugger слой, включая launch/attach, breakpoint, conditional breakpoint, variables, stack, threads/goroutines (по возможностям Delve), step into/over/out, continue, stop, evaluate.
- Рабочий запуск по main-пакету и отладка тестов. При необходимости отдельный debug build с корректным `-gcflags=all=-N -l` как одним аргументом.
- Установленные пользователем инструменты должны работать без скачивания IDE-managed shim из интернета. Если адаптер необходим — явный офлайн пакет, pinned versions, диагностика его отсутствия.
- Удалённая отладка через общий контракт execution environment, не через копирование локального профиля в сторонний глобальный файл.

### 4.4. Первая приёмка Go (локально, Windows)

| Проверка | Критерий |
|---|---|
| Чистая установка | ZIP устанавливается в целевую OpenIDE без Pro и без ручной настройки LSP JSON |
| Toolchain | Используются указанные локальные инструменты, работает без интернета |
| Навигация | Definition/usages/implementation ведут в правильные места |
| CodeLens | Счётчики и обе стороны interface relation совпадают с fixture, клики работают |
| Редактирование | Изменение несохранённого файла отражается в analysis согласно фактическим возможностям сервера; отсутствие поддержки явно обозначено |
| Go workspace | Несколько модулей и main-пакетов не смешивают env/cwd и конфигурации |
| Build/Run | Успех, ошибка сборки, argv с пробелами и кавычками |
| Test | Один тест, package, subtest, failed test, stop |
| Debug | Остановка на реальном breakpoint, переменные и шаги, stop |
| Persistence | Конфигурации и настройки сохраняются после перезапуска |
| UX | Нативные окна и действия, тема/шрифты IDE, ясная обработка ошибок |
| Performance | Не блокируется EDT, нет утечки процессов и бесконечных запросов |

## 5. Плагин №2 — Remote SSH

### 5.1. Что означает «полноценный Remote SSH»

Не ограничиваться SFTP browser, SSH terminal, remote run или синхронизацией локальной копии репозитория. Пользователь должен открыть проект, физически расположенный на Linux, и редактировать его из Windows OpenIDE как обычный проект.

Удалённая сторона — authoritative source для файлов, инструментов, Git и исполнения. Клиент хранит только необходимые метаданные/кэш, не требует полного локального checkout. Языковые серверы и сборки работают в удалённом окружении. Работа не должна требовать интернет-доступа удалённого сервера.

В отличие от Go-плагина, здесь высок риск, что полнота цели ограничена доступностью API самой платформы. Не обещать эквивалент Gateway до подтверждения необходимых механизмов.

### 5.2. Архитектурное исследование (обязательный gate)

Сравнить три подхода, начиная с конкретных исходников OpenIDE и её bundled modules:

| Подход | Что проверить |
|---|---|
| A. Нативный split frontend/backend | Есть ли в открытой сборке рабочий headless backend, frontend transport, bootstrap, routing actions/VFS/editor/project model и право независимого плагина использовать их. SDK для split plugins не равнозначен наличию всего remote host. |
| B. Локальный IntelliJ UI + удалённый VFS + execution target/agent | Можно ли открыть remote project root как настоящее VirtualFile/Project, обеспечить file events, индексацию, PSI, Git, terminal, LSP и Run/Debug без закрытых API. |
| C. Локальный mirror + remote execution | Возможен как отдельный компромисс, но не удовлетворяет исходной цели полноценного remote project. Не выдавать за Gateway; не выбирать без согласования. |

Предпочитать A, если он действительно доступен без закрытых компонентов; иначе исследовать B. Не тратить месяцы на попытку имитировать отсутствующую платформенную функцию, не показав пользователю результаты probe. Если невозможны A и B в пределах плагина, честно представить выбор: расширить платформу upstream, согласовать ограниченный scope либо отказаться от неподходящего пути. Форк IDE не является исходной целью.

### 5.3. Целевой UX

- Welcome screen / Open Remote Project: выбор существующего SSH host или новый host, выбор удалённого каталога через штатный file chooser/browser, сохранение списка недавних удалённых проектов.
- Поддержка системного OpenSSH и `~/.ssh/config`, key/agent/password auth по возможностям выбранного транспорта, нестандартный порт, ProxyJump (после базового probe).
- Статусы Connect / Install / Open / Ready / Reconnect / Disconnect; короткие ошибки с конкретным действием для восстановления, подробные логи отдельно.
- Remote project в обычном Project View; создание, редактирование, удаление, rename/move, search, save, undo. Надёжная обработка внешних изменений, symlink, case sensitivity, Unicode, permission denied, различий CRLF/LF, конфликтов локального dirty buffer и удалённого файла.
- Terminal открывается на удалённом Linux в текущем проекте; Git status/diff/commit выполняются там же; работа не зависит от наличия локального Go SDK или локального Git для удалённых операций.
- Remote build/run/test/debug с нативными окнами. Прозрачная маршрутизация по проекту, возможность держать одновременно локальный проект и два разных remote проекта без смешения файлов, cwd и процессов.
- Reconnect после обрыва сети; несохранённые данные не исчезают молча. Не повторять неидемпотентную команду при неизвестном результате; различать reconnect к сессии и создание новой.

### 5.4. Transport и remote agent (если потребуются)

Выбор языка и реализации после probe. Go — естественный кандидат для отдельного небольшого агента, но не требование, если платформа уже предоставляет нужный backend. Не вводить собственный daemon ради нескольких вызовов, которые решает существующий API.

Если выбран подход B, агент должен быть независим от конкретного языка и иметь небольшой версионированный контракт, например:

```text
SSH connection / authenticated transport
  └── Remote session
      ├── filesystem: stat, list, read/write, move/delete, watch
      ├── process: spawn(argv, env, cwd), streams, cancel, exit
      ├── terminal: PTY, resize, input/output
      └── optional tunnels: LSP/DAP or service endpoints
```

Контракт уточняется после API research. Предпочитать потоковое двоичное/структурированное взаимодействие вместо shell-команд на каждое чтение файла. Не превращать каждую операцию VFS в отдельный SSH handshake.

Обязательные свойства:

- Штатная проверка host key / known_hosts; понятное подтверждение первого доверия и жёсткая остановка при несовпадении ключа. Не использовать `StrictHostKeyChecking=no`.
- Не хранить пароль/ключ в JSON, логах или открытых конфигурациях; использовать PasswordSafe/OS keychain либо агент SSH. Не отправлять секреты в публичные сервисы.
- Установка под текущим SSH-пользователем, без root, sudo и глобальных изменений сервера. Явное согласие на загрузку/запуск агента, pinned версия и checksum, version handshake, корректная замена и удаление. Офлайн доставка бинарника/архива через уже аутентифицированное SSH соединение.
- По умолчанию не открывать слушающий порт на внешнем интерфейсе. Если нужен отдельный канал — SSH tunnel/stdio или защищённый локальный endpoint, согласованный scope.
- Безопасная передача путей/argv, отсутствие shell injection, контроль времени жизни, cancellation и bounded buffers/backpressure, лимиты запросов и диагностика сетевых ошибок.
- Файловые операции не должны молча выходить за выбранный scope, затирать изменения другой стороны или ломать права. Продумать атомарную запись, проверку revision/mtime и symlink semantics.
- Без телеметрии и автоматических внешних загрузок. Логи по явному запросу, без содержимого секретов и избыточного вывода исходников.

### 5.5. Приёмка Remote SSH

| Проверка | Критерий |
|---|---|
| Clean/offline | Установка агента/сервера с локального архива, без GitHub/Marketplace/прокси |
| SSH auth | Key/agent и host key проверяются; неправильный ключ сервера отклоняется |
| Open project | Проект открыт из remote path без обязательного полного локального checkout |
| FS | CRUD, rename/move, внешний save, conflict, symlink, Unicode, permission denied |
| Terminal | Работает интерактивно на Linux, правильный cwd, stop/resize |
| Git | Status/diff/commit соответствуют удалённому working tree |
| Process | stdout/stderr/exit, cancellation, env/argv/cwd соответствуют удалённой машине |
| Reconnect | Обрыв и восстановление, отсутствие потери dirty buffers и дубликатов запуска |
| Isolation | Два remote host/project и local project не смешивают контексты |
| Go integration | gopls/code lens, build/test/run/debug и реальные breakpoint на Linux |
| Latency | Нет блокировок EDT, измерены открытие проекта, файловые операции, интерактивность |

## 6. Общий контракт Go ↔ Remote SSH

Плагины независимы, но Go не должен жёстко привязывать пути, toolchain и запуск к `java.io.File` / `ProcessBuilder` на Windows.

Предпочесть существующую абстракцию IntelliJ execution environment/target, если она доступна и покрывает требования. Если нужна своя — проектировать после исследования, минимальный возможный контракт:

- идентичность окружения и проекта, OS/arch, path semantics, отображение URI ↔ VirtualFile ↔ путь на хосте;
- filesystem и process/stream/terminal APIs с cancellation и lifecycle;
- tool resolution (поиск `go`, `gopls`, `go-codelens-ls`, `dlv` именно в нужном окружении);
- маршрутизация LSP/DAP и доступ к исходникам на правильной стороне;
- управление задачами при disconnect/dispose.

Не допускать жёсткую compile-time зависимость Go от Remote SSH, если возможно реализовать optional extension point/service. Remote SSH должен быть пригоден для других языков. Не проектировать универсальную мегаплатформу до первых работающих вертикальных срезов. Для Go local и remote одинаковые пользовательские RunConfiguration semantics; различается место исполнения.

## 7. UX и инженерные правила

- Нативный UI IntelliJ Platform: Actions, Tool Windows, Settings, Run Configurations, gutter, intentions, usages popup, XDebugger и стандартные тестовые окна. Не плодить вебвью, самодельные панели и дублирующие шорткаты, если есть штатное действие.
- Максимально приближаться к GoLand по ощущению и организации действий, а не копировать защищённые компоненты или ресурсы. Иконки платформы, текущая тема, масштабирование, клавиатурная доступность.
- Документация по Ctrl-hover / hover и навигации должна учитывать привычки JetBrains; по умолчанию не создавать яркое навязчивое выделение каждого символа под мышью. Проверить поведение с выбранной темой.
- Чёткая визуальная иерархия настроек: разделители и заголовки, понятные кнопки, достаточные hit areas, действия рядом с нужным элементом, стандартные диалоги выбора файлов.
- Никаких технических таймингов, внутренних ID и длинных объяснений реализации в штатных пользовательских сообщениях. Отдельные Diagnostics / Benchmark / Troubleshooting при необходимости.
- Никаких тяжёлых операций на EDT. Соблюдать read/write actions, coroutines/background execution, dispose и cancellation в соответствии с конкретным SDK. Долгие операции отменяемы.
- Не скрывать баги: понятный UI error, диагностический лог и возможность повторить. Не показывать успешный запуск, если действие не выполнено.
- Предпочитать простые композиционные контракты и независимые реализации. Внутренность может быть сложной, DX должен быть простым.
- Сборка воспроизводима, версии pinned, dependency lock/verification по возможностям toolchain, CI с реальными тестами. Локальная поставка с диска, без обязательной регистрации в Marketplace.

## 8. План разработки и gates

Порядок ниже — рекомендация, не принятый roadmap с дедлайнами. Go имеет более понятный путь реализации; Remote SSH рискованнее, поэтому его feasibility probe провести рано, до большой реализации Go, чтобы не выбрать несовместимый execution model.

| Этап | Результат | Критерий перехода |
|---|---|---|
| P0. Research | Платформа, build, лицензии, API, toolchain, архитектурные варианты | Есть проверяемые source refs и список неизвестных, нет обещаний на основе чужого SDK |
| P1. Skeleton | Два независимых plugin ZIP, минимальное нативное действие/окно | Оба устанавливаются на фактическую OpenIDE; CI green |
| P2. Go LSP probe | Открытый Go-файл, gopls, дополнительный CodeLens | Completion, diagnostics, definition, interface lens и click работают в реальной IDE |
| P3. Remote feasibility probe | Минимальный A или B с SSH и удалённым файлом | Редактирование remote file, сохранение, внешний change, native project integration и выполнение команды доказаны либо ограничение зафиксировано |
| P4. Go core | SDK/project model, editor UX, Run/Test | Приёмка основных локальных сценариев, без обходов через shell tasks |
| P5. Go debug | Native DAP/Delve | Реальные breakpoints, test debug, offline startup, stop |
| P6. Remote core | Project/FS/process/terminal/Git/lifecycle | Чистый Windows → Linux тест, reconnect и isolation |
| P7. Integration | Remote Go IDE | gopls и CodeLens на Linux, remote Build/Run/Test/Debug, correct paths |
| P8. Polish/release | Установка, документация, UX, регрессии | Пользовательская приёмка, pinned build и честная матрица поддерживаемых ОС |

Если probe Remote SSH показывает необходимость закрытой платформенной части, остановиться на исследовании вариантов, не объявлять успех по одному SSH terminal. Если Go CodeLens требует доработки сервера — проверить upstream возможности, оценить маленький адаптер или независимый форк допустимого open-source компонента с соблюдением лицензии.

## 9. Формат работы, артефакты и коммуникация

1. Пользователь предоставляет фактическую версию OpenIDE, исходники проекта/репозиторий по мере появления. Ассистент изучает реальный baseline перед изменениями. Не генерировать фиктивные патчи поверх вымышленного дерева.
2. Для каждого probe дать минимальный работающий артефакт, конкретную инструкцию установки и короткий checklist ожидаемого поведения. Пользователь запускает его на реальном ПК и возвращает PASS/FAIL, скриншоты или логи.
3. После получения результатов исправлять причины в архитектуре, а не заставлять пользователя обходить их. Сохранить результат в документации проекта. Если CI или локальный toolchain недоступен, честно сказать, что именно проверено и что нет.
4. Когда есть существующий baseline: предоставить `.patch` через `git diff --binary`, проверить `git apply --check` на чистой копии baseline, собрать ZIP исходников без `.git`, проверить соответствие архива применённому патчу. Для первого skeleton — полный ZIP, поскольку базы ещё нет.
5. Не утверждать, что код скомпилирован, если проведена только статическая проверка. Unit tests, compile, CI и фактический IDE smoke test — разные статусы. Не объявлять Linux/macOS поддержку по успешной Windows-сборке.
6. Разработка — в отдельной ветке. Не сливать в main и не публиковать release без решения пользователя. Версии и публичные schema вести с 1 там, где есть схемы; промежуточные дорелизные форматы не обременять долгосрочной совместимостью.
7. Документация репозитория по мере необходимости: `README.md` (установка/использование), `AGENTS.md` (правила для coding agents), `docs/REQUIREMENTS.md`, `docs/ARCHITECTURE.md`, `docs/API.md`, `docs/SMOKE_TEST.md`, `docs/STATUS.md`, `docs/HANDOFF.md`. Не плодить бюрократию: документы должны быть короткими и актуальными, описывать только существующие решения и открытые вопросы.

Шаблон команд применения патча из Termux (подставить реальные branch, patch и commit message):

```bash
git switch <branch> &&
git apply --check ~/home/Download/<patch>.patch &&
git apply ~/home/Download/<patch>.patch &&
git add -A &&
git commit -m "<message>" &&
git push
```

Ссылки на файлы — простые, без UI-превью. Передача пользователю только реально созданных и проверенных файлов.

## 10. Источники для начала исследования

Ссылки доступны публично; сведения выше проверены на дату handoff, не гарантируют совместимость конкретных сборок. При реализации использовать точный tag/commit, открывать код, а не опираться на общий README.

| ID | Источник |
|---|---|
| S1 | [Открытый репозиторий OpenIDE](https://gitflic.ru/project/openide/openide) |
| S2 | [OpenIDE: маркетплейс и разработка плагинов](https://docs.openide.ru/marketplace/) |
| S3 | [IntelliJ Platform SDK](https://plugins.jetbrains.com/docs/intellij/welcome.html), [extension points](https://plugins.jetbrains.com/docs/intellij/plugin-extensions.html) |
| S4 | [OpenIDE: Go](https://docs.openide.ru/languages/go/) |
| S5 | [LSP4IJ в OpenIDE Marketplace](https://marketplace.openide.ru/plugin/lsp4ij/336/) |
| S6 | [LSP4IJ — исходники](https://github.com/redhat-developer/lsp4ij) |
| S7 | [LSP4IJ Developer Guide](https://github.com/redhat-developer/lsp4ij/blob/main/docs/DeveloperGuide.md) |
| S8 | [Go CodeLens for Zed / go-codelens-ls](https://github.com/Johnny0x38E/go-codelens-for-zed) |
| S9 | [OpenIDE: сравнение редакций и Remote Targets](https://docs.openide.ru/editions/comparison/) |
| S10 | [OpenIDE: миграция с JetBrains / VS Code](https://docs.openide.ru/getting-started/migrate/) |
| S11 | [IntelliJ SDK: Split Mode / Remote Development](https://plugins.jetbrains.com/docs/intellij/split-mode-and-remote-development.html) |
| S12 | [gopls](https://go.dev/gopls/), [CodeLens](https://go.dev/gopls/codelenses) |
| S13 | [Delve](https://github.com/go-delve/delve) |
| S14 | [IntelliJ SDK: LSP](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html) — проверить доступность именно в целевой редакции |
| S15 | [GoLand: Remote Development](https://www.jetbrains.com/help/go/remote-development-overview.html) — UX-референс, не обязательная зависимость |
| S16 | [Lathe Tools](https://github.com/LampaTorsherov/lathe-tools) — опыт предыдущего проекта |

## 11. Первое действие нового чата

Прочитать этот документ как постановку задачи, а не как утверждённую техническую реализацию. Начать с аудита открытой OpenIDE, точного SDK, LSP4IJ и `go-codelens-ls`; параллельно определить, какой remote development API доступен без Pro/Ultimate. Запросить у пользователя только действительно недостающие данные о его целевой установке (в первую очередь build number). Предложить маленькие проверяемые probes и затем подготовить реальный skeleton/артефакты, а не ограничиваться общими рекомендациями.

Ключевой принцип: **нативный JetBrains UX, полноценная семантика Go, настоящий remote project, offline-first, без ненужного форка IDE и без зависимости от закрытых плагинов.**


## dev.33 handoff

Use dev.33 over dev.32. Import Quick Fix absence is reproduced outside IDE and in RPC. The new conservative server organize action is unaccepted. Inlay recovery is removed intentionally for clean native isolation; do not reintroduce renderer heuristics, synthetic events or timer retries. Compare native direct gopls with optional standalone diagnostic null-to-array probe; only successful empty responses to inlayHint are modified in the experiment. No production proxy, no new semantic backend. Exact SDK CI and Windows acceptance pending.

## dev.34 handoff

Apply over dev.33. User accepted auto imports (delay resolved) and confirmed null-normalizing probe eliminates native orphan hints. Comparable target upstream source identifies Failed pull on successful null. Go descriptor implements internal Lsp4jServerWrapperCreator, wraps only inlayHint future; no standalone EXE in production, no other behavior changes. Direct real gopls runtime and exact SDK CI pending. If SDK hook is absent/inaccessible, report and reconsider supported API; do not silently restore recovery. Remove adapter when upstream fix is verified.

## dev.35 handoff

User accepted the direct dev.34 inlay adapter and existing Undo semantics. Apply dev.35 over commit `58e81d069bf00cfe3b1aaab20aa592c330f6aa2c`. New plugin identity Go Tools (`io.github.lampatorsherov.go.tools`); uninstall old plugin before installation. No compatibility requirement until explicit user notice. See STATUS/SMOKE_TEST for consistency changes, unresolved diagnostic range evidence and runtime acceptance. Next planned block: workspace/vendor/local replace, followed by contextual Run/Test. No Remote/Debug changes.
