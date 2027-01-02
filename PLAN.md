# План работ — NeuroAgent (Android AI-агент)

Документ фиксирует план реализации ТЗ, принятые решения и текущий статус.
Статусы: ✅ сделано · 🟡 частично · ⬜ не начато

## 0. Принятые решения (допущения)

| Вопрос | Решение | Обоснование |
|---|---|---|
| Лицензия | **GPLv3** (проект), все зависимости — Apache 2.0 / MIT / BSD | Совместимо с F-Droid; GPLv3 защищает от закрытых форков |
| Пакет | `com.neuroagent` | — |
| Min / Target / Compile SDK | 26 / 35 / 35 | По ТЗ |
| Язык / UI | Kotlin 100%, Jetpack Compose + Material 3 | По ТЗ |
| Сеть | OkHttp3 (стриминг SSE), Retrofit2 — для не-стриминговых вызовов, kotlinx.serialization | По ТЗ |
| Хранение ключей | `androidx.security:security-crypto` (EncryptedSharedPreferences) | Apache 2.0, FOSS, без GMS |
| Shizuku | `dev.rikka.shizuku:api` + `provider` (Apache 2.0, Maven Central) | FOSS, без GMS |
| Локальная модель | llama.cpp (MIT) как git-submodule, закреплённый тег, сборка через NDK/CMake из исходников | Требование F-Droid: все `.so` из исходников |
| Markdown в чате | Собственный минимальный рендер (заголовки, списки, `**bold**`, `` `code` ``, блоки кода) | Не тянуть лишние библиотеки; меньше аудита |
| Подсветка кода | Простая токенизация (ключевые слова, строки, комментарии, числа) | Без тяжёлых зависимостей |
| Эмулятор терминала | Вывод ANSI-цветов (SGR), история команд, поле ввода | Без PTY — shell через `sh -c` |
| Reproducible builds | Фиксированные версии, `SOURCE_DATE_EPOCH`, отсутствие timestamp в ресурсах, gradle verification-metadata, сверка SHA-256 двух сборок в CI | ТЗ, раздел 4 |
| Безопасность агента | Опасные действия (shell, Shizuku) — только при включённом разрешении в Настройках и с журналом выполнения | Управление разрешениями — требование ТЗ 3.3 |

## 1. Этапы разработки

### Этап 1 — Инициализация проекта, базовый UI, OpenAI-клиент
- ✅ Структура Gradle (Kotlin DSL, version catalog), Min SDK 26 / Target 35
- ✅ Модели запросов/ответов OpenAI Chat Completions (включая `tools`, `tool_calls`)
- ✅ Чистый SSE-парсер и аккумулятор потоковых `tool_calls` (без зависимостей, покрыт тестами)
- ✅ OpenAI-совместимый клиент на OkHttp со стримингом
- ✅ Router: 3 облачных слота (endpoint, API key, model name) + 1 локальный слот
- ✅ Compose UI: навигация Чат / Терминал / Настройки, Material 3
- 🟡 Markdown-рендер и подсветка кода (базовая версия)

### Этап 2 — Интеграция AccessibilityService и Shizuku
- ✅ `NeuroAccessibilityService` с `screen_reader` (дерево UI) и `action_executor` (клик, свайп, ввод текста, глобальные действия: назад/home/Wi-Fi-панель)
- ✅ Конфиг сервиса `accessibility_service_config.xml`
- ✅ `ShizukuManager`: проверка статуса, запрос разрешения, выполнение команд через `ShizukuRemoteProcess`-обёртку
- ✅ Инструмент `shizuku_controller` (например, `svc wifi enable/disable`)
- 🟡 Проверка на реальном устройстве (требуется ручное тестирование)

### Этап 3 — Tool Calling цикл
- ✅ `Tool` / `ToolRegistry` с JSON Schema для каждого инструмента
- ✅ `AgentLoop`: запрос → стрим → `tool_calls` → выполнение → `role: tool` → повтор до `finish_reason=stop` или лимита шагов
- ✅ Событийная модель (события для UI: токен, Chain of Thought, вызов инструмента, результат, ошибка)
- ✅ Инструмент `shell_executor` (stdout/stderr, таймаут, лимит вывода)
- ✅ Юнит-тесты цикла на фейковом клиенте
- ⬜ Подтверждение пользователем для опасных команд (запланировано в v1.1)

### Этап 4 — Сборка llama.cpp через NDK, локальная модель
- ✅ `CMakeLists.txt` для JNI-обёртки, подключение llama.cpp как submodule
- ✅ JNI-мост `neuro_llama_jni.cpp`: загрузка GGUF, токенизация, генерация с колбэком-токеном
- ✅ `LocalLlmProvider` (реализует общий `LlmProvider`, стриминг токенов)
- 🟡 Выбор GGUF-файла через SAF (Storage Access Framework) в Настройках
- ⬜ Проверка производительности на устройстве 8 GB+ RAM (квантизация Q4_K_M, рекомендуемая модель ~1–3B)
- 🟡 JNI-мост проверен против llama.h (синтаксис); сборка `.so` через NDK не завершена (см. раздел 5)

### Этап 5 — Аудит F-Droid и reproducible builds
- ✅ Скрипт `scripts/check_no_proprietary.sh` (поиск GMS/Firebase/трекеров в зависимостях и исходниках)
- ✅ `gradle/verification-metadata.xml` — контроль хэшей зависимостей (шаблон, заполняется `--write-verification-metadata`)
- ✅ Фиксированные параметры сборки, `SOURCE_DATE_EPOCH`, отключённые VCS-метаданные (`includeVcsInfo=false`)
- 🟡 CI (`.github/workflows/reproducible.yml`): написан; две независимые сборки и сравнение SHA-256 не запускались (см. раздел 5)
- ✅ Метаданные F-Droid `fdroid/com.neuroagent.yml` (Builds, AntiFeatures, Categories)
- ⬜ Подача в репозиторий F-Droid и прохождение ревью инспекторов

## 2. Критерии приёмки (ТЗ, раздел 6) и статус

| Критерий | Статус |
|---|---|
| Агент выполняет задачу по текстовому запросу («включи Wi-Fi») | Реализовано в коде (цикл + `shizuku_controller` / `action_executor`); требует проверки на устройстве |
| Локальная модель работает на устройстве с 8 GB+ RAM | Интеграция готова; требует замера на устройстве |
| Код без проприетарных зависимостей | Скрипт аудита написан; запускается в CI |
| Сборка воспроизводима | CI-проверка написана; требует прогона на двух машинах |

## 3. Риски

- **llama.cpp API быстро меняется.** Закреплён конкретный тег; JNI-слой изолирован в одном файле.
- **Ограничения Android на AccessibilityService** (OEM-прошивки могут отключать сервис). Документируется в README.
- **EncryptedSharedPreferences помечен deprecated** в security-crypto. Миграция на Tink/DataStore — в backlog.
- **Reproducible builds** ломаются от версии JDK/AGP и от путей сборки. Фиксируются версии JDK 17 и AGP, используется `--no-daemon`.
- **Shell-команды, выполняемые LLM,** — основной риск безопасности. Смягчается: отдельное включаемое разрешение, таймауты, журнал.

## 4. Что ещё нужно от владельца проекта

1. Подтвердить лицензию (GPLv3 или Apache 2.0 / MIT).
2. Выбрать рекомендуемую GGUF-модель по умолчанию.
3. Решить, нужно ли подтверждение пользователя перед опасными shell-командами уже в v1.0.

## 5. Результаты проверки (фактические)

Среда: песочница, 2 vCPU, 2 ГБ RAM, JDK 17, Gradle 8.10.2, Android SDK 35 / NDK 27.2.12479018 / CMake 3.22.1, Kotlin 2.0.21, llama.cpp `b11514` (`de7fa0a`).

| Проверка | Результат |
|---|---|
| Ядро (SSE-парсер, аккумулятор tool_calls, AgentLoop) — компиляция и тесты через kotlinc | ✅ 7/7 тестов |
| Kotlin-компиляция всего модуля `:app` (Compose UI, сервисы, инструменты, JNI-обёртка) | ✅ `compileReleaseKotlin` успешна |
| Юнит-тесты модуля `:app` (`testReleaseUnitTest`) | ✅ 12/12 (AgentLoop 3, SSE 2, аккумулятор 2, LocalToolCallParser 2, OpenAiClient с MockWebServer 3) |
| JNI-мост `neuro_llama_jni.cpp` против реальных заголовков `llama.h` (`g++ -fsyntax-only -Wall -Wextra`) | ✅ без ошибок и предупреждений |
| Аудит зависимостей `scripts/check_no_proprietary.sh` | ✅ AUDIT PASSED |
| Нативная сборка llama.cpp через NDK/CMake и линковка `libneuro_llama.so` | ✅ собрана (arm64-v8a 12.46 МБ, x86_64 12.66 МБ), оба ABI в APK |
| Сборка release APK и сравнение двух сборок (reproducible) | ✅ **подтверждено в CI**: `REPRODUCIBLE: identical APK hashes`, SHA-256 `eadcab1f…b4859ee` |
| Запуск на устройстве: Wi-Fi через агента, AccessibilityService, Shizuku, локальная модель | ⬜ не выполнено (нужно устройство) |

Найдено и исправлено при проверке: неверный путь к llama.cpp в CMake; отсутствующая иконка launcher; неверный импорт `padding`; неверное имя API `rememberLauncherForActivityResult`; импорт `LlmHttpException` в тесте; дедлок чтения stdout/stderr в `ShizukuManager.exec`; `awaitClose` в потоке локальной модели (поток не завершался бы).

Ограничение CI: `.github/workflows/reproducible.yml` ожидает обычный раннер GitHub (4 vCPU / 16 ГБ), на котором нативная сборка проходит. Пункт «нативная сборка» надо закрыть на таком раннере или на машине разработчика.

## 6. Следующие шаги

1. Ручное тестирование на устройстве: сценарий «включи Wi-Fi» через Shizuku, клики через AccessibilityService.
2. Замер скорости локальной модели на устройстве 8 ГБ+ (Q4_K_M, 1–3B).
3. Создать тег `v0.1.0` и черновик release notes.

## 7. Сверка с ROADMAP.md

Полный roadmap со статусами по каждому пункту: `ROADMAP.md`. Лимит шагов агента — 12 (поднят с 5 в фазе 1 плана). Во все `.kt` и `.cpp` добавлены лицензионные заголовки GPLv3.

## 7a. Фаза 1 плана: принятые исправления (проверено)

Изменения в коде, применённые и проверенные в этой сессии:

| Файл | Изменение | Зачем |
|---|---|---|
| `system/ProcessUtils.kt` (новый) | `Process.awaitExit(ms)` через `suspendCancellableCoroutine` с `invokeOnCancellation { destroyForcibly() }` | Отмена корутины убивает дочерний процесс; блокирующий `waitFor` этого не делал, поэтому «Стоп» оставлял `sh` живым до таймаута |
| `tools/Tools.kt` | `ShellExecutorTool` на `awaitExit`; `TIMEOUT_MS` в константах; потоки-читатели помечены daemon; `ScreenReaderTool(settings)` | Отмена + гейт чтения экрана |
| `system/ShizukuManager.kt` | Оба потока читаются параллельно через `async`; `awaitExit` вместо `waitFor`; на таймауте отменяются обе корутины | Устранён риск дедлока при полном stdout и обеспечена отмена |
| `agent/Tool.kt` | `enabledSpecs()` → `suspend` | Сетевой `isEnabled()` у MCP-инструментов не потребует переделки реестра |
| `agent/AgentLoop.kt` | `maxSteps` 5 → 12 | Сценарий из README не влезал в 5 шагов |
| `settings/SettingsStore.kt` | `allowAccessibilityRead` (по умолчанию off); журнал в `filesDir/audit/audit.log` с ротацией при 64 КБ | Раздельные гейты чтения и действий; журнал не ограничен 40 строками в SharedPreferences |
| `ui/SettingsScreen.kt` | `PermissionSwitch` без локального `remember`; новый переключатель чтения экрана | Устаревшее состояние после внешнего изменения |
| `app/build.gradle.kts` | `signingConfigs.create("release")` из `NEUROAGENT_KEYSTORE*` | `findByName("release")` возвращал `null` — release всегда был unsigned |
| `tools/ProcessUtilsTest.kt` (новый) | Тест отмены (ребёнок умирает за < 5 с) и тест таймаута; кроссплатформенный спавн (`cmd.exe`/`ping` на Windows, `sh`/`sleep` иначе) | Регрессия C3 не пройдёт незамеченной |

Итог: **14/14 юнит-тестов**, `compileReleaseKotlin` и `assembleRelease` проходят.

## 7b. Фаза 2 плана: интерфейс и постоянный чат

Работы по фазе 2 (тёмное оформление по умолчанию, единая навигация, выбор языка/шрифта/размера с импортом TTF/OTF, вложения и изображения, ход выполнения шагов, повтор и отмена, восстановление чата после перезапуска, первый срез C2 — только история сообщений):

| Файл | Изменение | Зачем |
|---|---|---|
| `chat/ConversationStore.kt` (новый) | Версионированный JSON-транскрипт (`version`, `messages`, `items`) с атомарной записью (tmp + rename) и устойчивостью к битому файлу | Чат переживает перезапуск процесса; фаза 3 мигрирует эти строки в Room, а класс останется читателем совместимости |
| `ui/ChatViewModel.kt` | `restore()` в `init`; `scheduleSave()` с debounce 500 мс; `retry()`, `newChat()`; `UiItem.User` теперь несёт `imagePaths`; состояние `busy/step/totalSteps` | Восстановление, повтор, отмена и прогресс шагов агента |
| `agent/AgentLoop.kt` | `AgentEvent.Step(index, total)` в начале каждого шага | UI показывает «Шаг n из m» |
| `ai/Domain.kt` + `ai/OpenAiClient.kt` | `ChatMessage.imagePaths`; сообщение пользователя с изображениями кодируется как массив content-parts (text + image_url) | Вложения доходят до vision-провайдера; локальный GGUF их игнорирует |
| `system/AttachmentStore.kt` (новый) | Импорт изображения через `ImageDecoder` (API 28+, с EXIF-поворотом) или `BitmapFactory` (26–27), масштабирование до 1024 px, JPEG 85 | Оригинальный `content://` URI волатилен; агенту нужен абсолютный путь |
| `ui/Theme.kt` (новый) | `NeuroAgentTheme(mode, scale, fontPath)`: тёмная по умолчанию, `Density.fontScale` масштабирует весь текст, импортированный шрифт через `FontFamily(Font(file))` | Единая точка оформления; `appearanceRevision` триггерит рекомпозицию |
| `settings/SettingsStore.kt` | `themeMode` (DARK по умолчанию), `fontScalePercent` (75–200), `fontPath`, `languageTag`, `appearanceRevision: MutableStateFlow`, `importFont()` с проверкой magic bytes | Настройки оформления и языка; язык в plain-пrefs, чтобы читаться до инициализации Keystore |
| `settings/LocaleHelper.kt` (новый) | `wrap(Context)` оборачивает конфигурацию по языку | `attachBaseContext` применяет язык до создания Activity |
| `MainActivity.kt` | `attachBaseContext(LocaleHelper.wrap(...))`; `NeuroAgentTheme(...)` с подпиской на `appearanceRevision`; вкладки через `stringResource` | Тема/язык/шрифт применяются к Activity |
| `ui/ChatScreen.kt` | Заголовок «Новый чат» с подтверждением, прогресс шагов, лента вложений, кнопка «📎», «Повторить» на ошибке, все строки через `stringResource` | Полный интерфейс чата по фазе 2 |
| `ui/SettingsScreen.kt` | Раздел «Оформление» (тема/размер/шрифт/язык), импорт шрифта, раздел «О приложении и лицензии», все строки через `stringResource` | Настройки оформления и локализация |
| `ui/TerminalScreen.kt` | Строка-заглушка через `stringResource` | Локализация |
| `res/values/strings.xml` + `res/values-en/strings.xml` | Полный набор строк RU + EN | Двуязычный интерфейс |
| `res/xml/locales_config.xml` + `AndroidManifest.xml` | `android:localeConfig` | Системная интеграция per-app языка (Android 13+) |
| `test/.../ConversationStoreTest.kt` (новый) | 7 тестов: round-trip сообщений с tool_calls и imagePaths, отсутствие файла, битый файл, версия из будущего, перезапись, очистка | Регрессия C2-среза и устойчивость к крашам |

Итог фазы 2: **21/21 юнит-тест** (14 фазы 1 + 7 новых), `compileReleaseKotlin`, `compileReleaseUnitTestKotlin` и `packageRelease` проходят. Нативная сборка `libneuro_llama.so` упирается в кириллицу пути (§9a) — ограничение среды, не кода.

## 7c. Фаза 3 плана: данные, задачи, память, файлы

Слой данных добавлен на Room (KSP), а не на «сыром» SQLite: миграции и запросы
декларативные, схема версионируется. Каталог `data/`:

| Файл | Изменение | Зачем |
|---|---|---|
| `data/Entities.kt` | Таблицы `messages`, `tasks`, `task_steps`, `memories` | История, журнал задач и память переживают перезапуск |
| `data/Daos.kt` | DAO с `suspend`-запросами и `Flow` для списков | Слой не блокирует UI-поток |
| `data/NeuroDatabase.kt` | `RoomDatabase`, версия 1, массив миграций | Схема меняется только через явную миграцию |
| `data/TaskState.kt` | `PENDING → RUNNING → DONE/FAILED/CANCELLED`, `canMoveTo()` | Поздняя отмена не перезаписывает завершённую задачу |
| `data/TaskRepository.kt` | Создание задачи, шаги, финализация, `recoverInterrupted()` | На старте процесса «зависшие» RUNNING переводятся в FAILED |
| `data/MemoryRepository.kt` | CRUD + поиск, явные `kind` и `scope` (local/sync) | Память не покидает устройство без явного выбора sync |
| `data/ConversationRepository.kt` | Room-история сообщений + одноразовый импорт из `transcript.json` | Фаза 2 остаётся совместимым читателем |
| `system/SecretStore.kt` | AES-256-GCM в Android Keystore, отдельный файл секретов | API-ключи больше не лежат в preferences |
| `tools/FileTools.kt` | `file_read`, `file_write`, `file_list` только внутри разрешённых корней (filesDir, кэш, SAF-дерево) | Промпт-инъекция не может читать `/sdcard` или `/data` |
| `tools/MemoryTools.kt` | `memory_save`, `memory_search` под гейтом `allowMemory` | Агент явно запоминает только по просьбе |
| `ui/DataScreen.kt` | Экран «Данные»: память (добавить/искать/удалить) и журнал задач | Просмотр и правка без консоли |
| `settings/SettingsStore.kt` | `schemaVersion` + миграции 0→1→2, `allowFileAccess`, `allowMemory`, SAF-корни | C9: переименование ключей не теряет данные |
| `ui/ChatViewModel.kt` | Задача создаётся на запрос, шаги и финал пишутся в Room | Состояние задачи восстанавливается после падения процесса |
| `llm/LocalToolCallParser.kt` | Поиск закрывающего тега по глубине, флеш незакрытого блока | C10: вложенные `<tool_call>` и обрыв генерации |

**Отступление от плана:** DataStore не добавлен — настройки остались в
`SharedPreferences`/`EncryptedSharedPreferences`, но с `schemaVersion` и миграциями.
Причина: второй источник истины ради миграции IPC-стора не оправдан, а C9 закрыт
версией схемы. Если понадобится настоящий DataStore, миграция выполняется из уже
версионированных ключей.

Итог фазы 3: **28/28 юнит-тестов** (21 фазы 1–2 + 4 `TaskStateTest` + 3 новых парсера),
`compileReleaseKotlin`, `compileReleaseUnitTestKotlin` и `packageRelease` проходят.
APK собран в ASCII-пути (`C:\na\verify`, обход ограничения §4): `app-release-unsigned.apk`
13.1 МБ, SHA-256 `439e13c7…21373b`, оба ABI, `versionCode=2`/`0.1.1`. Проверка на
устройстве (перезапуск в середине задачи, SAF-папки, импорт шрифта) не выполнялась:
устройства нет.

## 7d. Фаза 4 плана: MCP-клиент и подагенты

MCP-клиент реализован поверх протокола Streamable HTTP (JSON-RPC 2.0). git/GitLab
покрываются готовым клиентом (это MCP-серверы), оркестратор Dimonich и удалённый
компьютер требуют связки на устройстве.

| Файл | Изменение | Зачем |
|---|---|---|
| `mcp/JsonRpcCodec.kt` | Запросы `initialize` / `tools/list` / `tools/call`, разбор ответов и SSE-кадров, серверов | Протокол отделён от транспорта — тестируется без сети |
| `mcp/McpClient.kt` | OkHttp-транспорт: `Mcp-Session-Id` после handshake, Bearer-токен, таймаут 30 с, автоопределение SSE/JSON | Один сеанс на сервер |
| `mcp/McpManager.kt` | Подключение с ретраем, реестр инструментов, один повторный handshake при истёкшем сеансе | Инструменты видны только после успешного подключения (§3 плана) |
| `mcp/McpTool` | Имена `mcp_<server>_<tool>`, пространство имён предотвращает коллизии | Стабильные имена в JSON Schema |
| `agent/Tool.kt` | `ToolRegistry(dynamic: () -> List<Tool>)` | Обновлённый список MCP-инструментов виден без пересоздания реестра (C1 окупился) |
| `settings/SettingsStore.kt` | `allowMcp` (off по умолчанию), список серверов | Настроенный URL сам по себе не даёт вызовы |
| `ui/SettingsScreen.kt` | Раздел MCP: добавление (имя/URL/токен), статус, переподключение | Управление без консоли |
| `agent/SubagentManager.kt` | Подагенты: `start` в фоне, `stop` по id, статус, лимит 4 одновременных | Назначение/статус/результат/остановка из плана |
| `tools/SubagentTools.kt` | `subagent_start` / `subagent_status` / `subagent_stop` под гейтом `allowSubagents` | Модель управляет подагентами явно |
| `data/NeuroDatabase.kt` | Миграция v1 → v2: `ALTER TABLE tasks ADD COLUMN parentTaskId` | Подагент знает родителя; существующие задачи не теряются |

**Ограничение окружения:** реальный вызов MCP-сервера требует работающего endpoint —
как и в плане §3, «конфигурация без успешного вызова интеграцией не считается».
Локально проверен протокол (10 тестов на кодеке), транспорт скрыт за OkHttp и будет
проверен на живом сервере при наличии endpoint'а.

Итог фазы 4: **42/42 юнит-теста** (39 + 3 на `SubagentManager`). Git-операции,
оркестратор Dimonich и удалённый компьютер — pending (нужны endpoint'ы или
терминальная связка на устройстве).

## 7e. Фаза 5 плана: веб, календарь и расписание

Фаза 5 даёт агенту доступ к внешней информации и отложенным задачам. Все три
новые возможности **выключены по умолчанию** и включаются отдельными гейтами
в Настройках → Разрешения (`allowWeb`, `allowCalendar`, `allowSchedules`).

| Файл | Изменение | Зачем |
|---|---|---|
| `net/HtmlText.kt` | Разбор выдачи DuckDuckGo HTML, очистка HTML-тегов, проверка схемы URL | Чистый парсер тестируется без сети |
| `tools/WebTools.kt` | `web_search` (DuckDuckGo HTML) и `web_fetch` (HTTP + вырезание тегов), лимит 512 КБ body / 40 000 символов текста | Поиск и чтение страниц по запросу модели, под гейтом `allowWeb` |
| `tools/CalendarTools.kt` | `calendar_list` / `calendar_create` через `CalendarContract`, отдельные права на чтение и запись | Календарь доступен только при гейте и runtime-разрешении |
| `schedule/ScheduleStore.kt` | Версионированный `schedules.json`, атомарная запись через `.tmp`, монотонные id, устойчивость к повреждению | Отложенные задачи не теряются и не роняют приёмник |
| `schedule/AlarmScheduler.kt` | `setAndAllowWhileIdle`, отмена, пересборка будильников; `ScheduleReceiver` с уведомлением о результате; `BootReceiver` после перезагрузки | Неточные будильники не требуют `SCHEDULE_EXACT_ALARM` и работают в Doze |
| `tools/ScheduleTools.kt` | `schedule_task` / `schedule_list` / `schedule_cancel`, гейт `allowSchedules` | Модель сама планирует и отменяет задачи |
| `agent/SubagentManager.kt` | Необязательный `onFinished` в `start()` | Завершение отложенной задачи публикуется в уведомление |
| `AndroidManifest.xml` | Права календаря, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, два приёмника | Системные хуки для календаря и расписания |
| `ui/SettingsScreen.kt`, `values*/strings.xml` | Три новых переключателя и кнопки запроса прав календаря/уведомлений | Включение без консоли, RU/EN |

**Ограничения:** `web_fetch` проверяет только схемы `http`/`https`; чёрный список
внутренних IP (SSRF) не реализован. Нативная работа календаря, уведомлений и
будильников не проверялась на устройстве — устройства нет. Протокол и парсеры
покрыты юнит-тестами; сетевой вызов к живому поисковику не выполнялся.

Итог фазы 5: **53/53 юнит-теста** (42 + 11 новых: 8 на `HtmlText`, 3 на `ScheduleStore`),
`compileReleaseKotlin` и `compileReleaseUnitTestKotlin` проходят. Полная сборка APK
для этой фазы не повторялась (пересобран только Kotlin; нативная часть описана в §9).

## 7f. Интеграция с оболочкой Kai 9000: MCP-мост Dimonich

Kai 9000 подключает только удалённые MCP-серверы по Streamable HTTP
(`composeApp/.../mcp/McpClient.kt`): POST JSON-RPC на один URL,
`Accept: application/json, text/event-stream`, опциональный `Mcp-Session-Id`,
ответ — обычный JSON или SSE. `dimonich_mcp/` реализует ровно этот контракт
на стандартной библиотеке Python, без новых зависимостей поверх уже
используемых Dimonich (`httpx`, `pydantic-settings`, `redis`).

| Файл | Изменение | Зачем |
|---|---|---|
| `dimonich_mcp/server.py` | `ThreadingHTTPServer`, JSON-RPC 2.0: `initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`; batch, `DELETE` сессии, `GET /health`; `SessionStore` с TTL 3600 с | Сервер, который видит Kai; 404 на неизвестную сессию, `-32601` на неизвестный метод |
| `dimonich_mcp/server.py` | `DimonichBridge` с выделенным event loop-потоком (`call_sync`/`close_sync`); сериализация вызовов `asyncio.Lock` | `httpx.AsyncClient` и redis-клиент привязаны к loop: `asyncio.run()` на каждый запрос падал с `Event loop is closed` на втором вызове. `threading.Lock`, взятый внутри корутины на время `await`, блокировал сам loop-поток при втором конкурентном запросе — дедлок |
| `dimonich_mcp/smoke.py` | In-process смоук + регрессии на переиспользование loop с настоящим `HttpMetricsSource` и заглушкой PromQL, а также на два параллельных `tools/call` при медленном источнике | Ловит баги, которые не видят смоуки на `FileMetricsSource`: `Event loop is closed` и дедлок на замке |
| `dimonich_mcp/smoke_decide.py` | `metrics`/`decide`/`run_cycle` на файле метрик | Детерминированное решение проверяется без сети и Redis |
| `dimonich_mcp/smoke_http.py` | Полный путь Kai по HTTP на эфемерном порту: initialize → tools/list → tools/call, batch, 404, DELETE, stateless | Контракт держится на транспортном уровне, а не только в `handle_rpc()` |
| `termux/mcp-server.sh` | `start\|foreground\|status\|stop`, pid-файл `~/.dimonich/mcp.pid`, лог `~/.dimonich/mcp.log`, health-check | Запуск и остановка моста на Termux без ручного nohup |
| `skills/dimonich/SKILL.md` | Навык Kai с описанием инструментов и командой запуска | Оболочка знает, зачем ей мост |

**Режимы.** По умолчанию мост слушает только loopback (`127.0.0.1:8765`) и работает
в `dry_run`: решения и метрики считаются, запись в Redis Stream отключена.
Реальная отправка действий включается `DIMONICH_MCP_ENABLE_ENQUEUE=1` вместе с
`DIMONICH_REDIS_URL` и поднятым SSH-туннелем (`bash termux/tunnel.sh`).
LLM в контуре `_decide` не участвует — решения остаются детерминированными.

**Инструменты:** `dimonich_status`, `dimonich_metrics`, `dimonich_decide`,
`dimonich_run_cycle`, `dimonich_enqueue_action`.

Итог: `python -m dimonich_mcp.smoke`, `smoke_decide`, `smoke_http` проходят;
`py_compile` всех модулей и `bash -n` всех shell-скриптов — чисто. CI-job
`dimonich` расширен этими шагами и триггерами на `dimonich_mcp/**`.

**Публикация.** Ветка `feat/kai-mcp-bridge`, PR #7
(https://github.com/Dimonich9580/NeuroAgent/pull/7). В ходе ревью найдены и
исправлены два скрытых дефекта рантайма: `Event loop is closed` (выделенный
loop-поток) и дедлок `threading.Lock` внутри корутины (заменён на `asyncio.Lock`);
на оба добавлены регрессии в `smoke.py`.

**Живой запуск (отдельный процесс, `--port 8799`, Windows).** `GET /health` → 200
`{"status":"ok","server":"dimonich-mcp"}`; `initialize` → 200 с `Mcp-Session-Id`;
три подряд `tools/call` `dimonich_metrics` с этим sid → 200 (ошибка `Event loop
is closed` не воспроизводится). В среде без `~/.dimonich/metrics.json` и без
Prometheus на `127.0.0.1:9090` инструмент честно возвращает `isError: true`
с текстом `Dimonich error: All connection attempts failed` — это ожидаемое
поведение, а не отказ сервера. Клиент Kai на устройстве не проверялся — устройства нет.

## 7g. NeuroAgent внутри Kai 9000: мост `neuroagent_mcp` и фикс запуска v2

Основной сценарий теперь такой: **программа Kai9000 — оболочка/хост, а
NeuroAgent — функционал внутри неё**. `dimonich_mcp` (см. §7f) отдаёт в Kai
только инструменты MLOps-оркестратора; раньше не было пути, по которому чат
Kai мог бы пользоваться функционалом самого NeuroAgent (статус агента,
память, задачи, shell). `neuroagent_mcp/` закрывает этот пробел отдельным
stdlib-процессом, повторяющим контракт §7f (Streamable HTTP, сессии,
batch, `DELETE`, `/health`), но **без импорта пакета Dimonich** — лицензии
GPL-приложения и Apache-оболочки не смешиваются, мосты сосуществуют на
разных портах (`dimonich_mcp` — 8765, `neuroagent_mcp` — 8766). Для
терминального оркестратора `kai9000-orchestrator` (его транспорт — stdio,
конфиг `[[mcp_client.servers]]`) добавлен тот же мост по stdio —
`python -m neuroagent_mcp.stdio`.

| Файл | Изменение | Зачем |
|---|---|---|
| `neuroagent_mcp/server.py` | `NeuroAgentBridge` (`call_sync`): `neuroagent_status`, `neuroagent_memory_save`, `neuroagent_memory_search`, `neuroagent_run_task`, `neuroagent_shell`; `MemoryStore` (JSON, атомарная запись), `AuditLog` (JSONL) | Функционал NeuroAgent, доступный чату Kai; секреты не читаются и не возвращаются |
| `neuroagent_mcp/stdio.py` | Чтение JSON-RPC по строкам stdin → тот же `handle_rpc` → stdout | Совместимость с `kai9000-orchestrator` (stdio-TOML) |
| `neuroagent_mcp/smoke.py` | In-process: initialize, точный список инструментов, dry-run отказы, память, exec-режим | Регрессии гейтов без сети |
| `neuroagent_mcp/smoke_http.py` | Полный путь Kai по HTTP на эфемерном порту (как в §7f) | Транспортный контракт |
| `termux/neuroagent-mcp.sh` | `start\|foreground\|status\|stop`, pid `~/.neuroagent/mcp.pid`, health-check | Запуск моста на Termux |
| `skills/neuroagent/SKILL.md` | Навык Kai (`mcp_neuroagent_neuroagent_*`), правила dry-run | Оболочка знает про функционал NeuroAgent |

**Режимы.** По умолчанию `dry_run`: `neuroagent_run_task` только записывает
задачу в `~/.neuroagent/task-inbox.jsonl`, `neuroagent_shell` возвращает
`{"executed": false, "mode": "dry_run", "hint": "…NEUROAGENT_MCP_ENABLE_EXEC=1…"}`.
Выполнение включается `NEUROAGENT_MCP_ENABLE_EXEC=1` (или `--enable-exec`);
вывод ограничен (12000 символов), таймаут — 60 с по умолчанию (макс. 300).
Память (`memory.json`, атомарная замена, потокобезопасно) и аудит
(`audit.log.jsonl`) живут в `NEUROAGENT_MCP_STATE_DIR` или `~/.neuroagent`.
Мост честно **не** имитирует on-device действия Android-приложения (экран,
тапы, Shizuku): их по-прежнему делает `com.neuroagent` на устройстве.

**Фикс запуска (v2 не стартовала на устройстве).** Источников несколько, на
устройстве v2 падала молча — логов с устройства нет, поэтому исправлены все
точки, где холодный старт мог умереть до первого кадра:

- `SettingsStore`: создание `MasterKey`/`EncryptedSharedPreferences` обёрнуто
  в `try/catch` — при сбое Keystore приложение стартует на обычном файле
  `neuroagent_prefs_fallback` с видимым флагом `securePrefsAvailable=false`
  (API-ключи при этом не страдают: они лежат в `SecretStore`, а не в `prefs`);
  `migrate()` вызывается через `runCatching` — сбой миграции не прерывает
  конструктор и не помечает схему обновлённой.
- `SecretStore.persist()`: если шифрование недоступно, существующий файл
  больше не перезаписывается строками с пустым шифртекстом (раньше секреты
  молча стирались).
- `NeuroAgentApp.onCreate`: шаги загрузки (`recoverInterrupted`,
  `importLegacyIfEmpty`, MCP `refresh`) изолированы `runCatching` — падение
  одного не валит процесс.
- `ChatViewModel.dispatch`: добавлен `catch (Throwable)` — `Error` вида
  `UnsatisfiedLinkError` (нет нативной `.so` под ABI устройства) больше не
  уходит из корутины необработанным и не оставляет задачу в `RUNNING`.
- `MainActivity`: чтение темы/шрифта при первой композиции обёрнуто в
  `runCatching` с дефолтами — Keystore-сбой не убивает активность до кадра.
- Версия поднята `versionCode 2 → 3`, `versionName "0.1.1" → "0.2.0"`
  (у v2 versionName совпадал с v1.1 — обновление поверх v1 могло вести себя
  как «та же версия»).

**Проверка.** `python -m neuroagent_mcp.smoke` — зелёный (dry-run отказ,
память, exec `42`). `smoke_http` в Windows-песочнице не запускается
(sandbox блокирует `connect()` на loopback, WinError 10013) — проходит в
CI. В CI PR #9 зелёные: `py_compile + smoke` (оба смоука `neuroagent_mcp`),
`bash -n + yaml` (включая `termux/neuroagent-mcp.sh`), `unit-tests`,
`build-twice` (release APK собирается дважды и совпадает — Kotlin-правки
компилируются и линкуются), `reproducible`, CodeQL. На устройстве v2 не
проверялась — устройства нет; точное совпадение с локальным ТЗ требует
путей из заметок вне репозитория (sandbox их не пускает).
Примечание: в PowerShell `$r.Headers['Mcp-Session-Id']` — массив строк, его надо
раскрывать (`@(...)[0]`), иначе сервер получит мусорный sid и ответит 404.

**Follow-up по кодовому ревью (5 коммитов поверх PR #9).** Ужесточение без
смены контракта; клиент Kai не требует правок:

- `neuroagent_mcp` + `dimonich_mcp` приведены к одному security-контуру:
  bearer-токен (`NEUROAGENT_MCP_TOKEN`/`DIMONICH_MCP_TOKEN`, constant-time
  сверка; поле Token в Kai уже отправляет нужный заголовок), Host не-loopback
  → 400 и не-loopback `Origin` без токена → 403 (анти-DNS-rebinding), запуск
  с `--host` вне loopback без токена запрещён (loopback на Android доступен
  другим приложениям — с `ENABLE_EXEC=1` это было бы RCE для любого процесса
  на устройстве); `GET /health` остался без токена для лаунчеров.
- `neuroagent_mcp`: `TimeoutExpired.stdout` на Windows — str, не bytes
  (`.decode` кидал AttributeError вместо `timed_out`); stderr при таймауте;
  аудит пишет и неудачные вызовы (без аргументов/вывода); `memory.json` под
  flock с перезагрузкой перед записью (HTTP-сервер и stdio-шим больше не
  затирают друг друга); `initialize` согласует `2024-11-05`/`2025-03-26`;
  мусорный `Content-Length` → чистый 400 (оба моста); лаунчер на `python3`.
- `app`: токены MCP-серверов переезжают из JSON в `prefs` в `SecretStore`
  (plaintext-fallback `neuroagent_prefs_fallback` токена не получает; схема
  `prefs` v3), миграция ключей слотов удаляет значение из prefs только после
  успешной записи в SecretStore (при недоступном Keystore версия не
  поднимается и шаг повторяется — раньше ключ мог остаться только в памяти),
  `SecretStore.put/remove/persist` возвращают успех; `ChatViewModel` ловит
  `LinkageError` вместо `Throwable` (OOM не рядится в неудачный ход чата);
  `securePrefsAvailable` показан предупреждением в настройках (RU/EN строки).
- Тесты: `neuroagent_mcp.smoke_http` и `dimonich_mcp.smoke_http` проверяют
  живые гейты (401/401/200, Host 400, Origin 403), `smoke.py` — аудит неудач
  и таймаут с частичным выводом; новый `neuroagent_mcp.smoke_stdio` (реальный
  подпроцесс) добавлен в CI. Проверено локально: py_compile, все смоуки,
  bash -n, eol-guard; Kotlin-компиляция и unit-tests — за CI после пуша.
  Известное изменение поведения: при недоступном Keystore `schema.version`
  может не подняться до восстановления — это осознанный ретрай вместо потери
  ключей, шаги миграции идемпотентны.

## 8. Проверки на сборку (последний проход)

| Что | Результат |
|---|---|
| `./gradlew assembleDebug` (полная сборка с CMake) | ✅ собрана: `app-debug.apk` 35.4 МБ, оба ABI (`arm64-v8a` 12.46 МБ, `x86_64` 12.66 МБ) |
| Kotlin-компиляция (`compileReleaseKotlin`) | ✅ проходит |
| `libneuro_llama.so` для arm64 через NDK 27 + CMake 3.22.1 | ✅ собрана, экспортирует `Java_com_neuroagent_llm_NativeLlama_{load,generate,free}` |
| Воспроизводимость `.so` | ✅ побайтно одинакова между пересборками: SHA-256 `3b0f040a…06ba9f1` |
| `:app:assembleRelease` (R8, minify, shrink) | ✅ `app-release-unsigned.apk` 13.0 МБ |
| ProGuard keep `NativeLlama` | ✅ полное имя сохранено в `mapping.txt` |
| APK | ✅ собран (debug 35.4 МБ, release 13.0 МБ) |
| Юнит-тесты | ✅ **12/12** на тот момент; актуально **14/14** (см. §9a), 0 failures, 0 errors |
| Устройство: AccessibilityService, Shizuku, локальная модель | ⬜ не проверялось |

Вывод: Kotlin-логика покрыта тестами (12/12), нативная библиотека собирается для обоих ABI и воспроизводима, debug и release APK собираются, JNI не вырезается R8. Осталось только тестирование на устройстве.

## 9a. Актуальный статус проверок (последняя сессия)

Среда: Windows 11, JDK 17.0.21+9 (Temurin), Android SDK 35 в `C:\na\android-sdk`, NDK 27.2.12479018, CMake 3.22.1, Gradle 8.10.2 offline.

| Проверка | Результат |
|---|---|
| `:app:compileReleaseKotlin` | ✅ BUILD SUCCESSFUL |
| `:app:compileReleaseUnitTestKotlin` | ✅ BUILD SUCCESSFUL |
| Юнит-тесты (прямой запуск JUnit на скомпилированных классах) | ✅ **14/14**, 0 failures |
| `:app:assembleRelease` (Kotlin-часть) | ✅ проходит при `-x lint -x lintVitalAnalyzeRelease -x lintVitalRelease` |
| Нативная сборка `libneuro_llama.so` | ⛔ `clang: fatal error: cannot open file 'C:/Users/<C4><EC><E8><F2><F0><E8><E9>/...'` — NDK не открывает пути с кириллицей |
| `:app:testReleaseUnitTest` через Gradle | ⛔ `ClassNotFoundException: worker.org.gradle.process.internal.worker.GradleWorkerMain` — тестовый воркер ломается на не-ASCII пути; обход — прямой JUnit |
| `:app:lintVitalAnalyzeRelease` | ⛔ `No cached version of com.android.tools.lint:lint-gradle:31.7.3` в offline-режиме |
| Устройство | ⬜ не проверялось |

Практический вывод: **весь Kotlin-код проверяется и тестируется на этой машине; нативная сборка требует пути без кириллицы или CI-раннера.**

## 9. Результаты последнего прохода (воспроизводимость и APK)

Изменения: в `app/src/main/cpp/CMakeLists.txt` добавлены `-ffile-prefix-map` и `-fdebug-prefix-map` для `CMAKE_SOURCE_DIR` и `CMAKE_BINARY_DIR` (не `CMAKE_CURRENT_BINARY_DIR`, чтобы покрыть подпроект llama.cpp), отключён RPATH. В `.gitignore` добавлен `third_party/` (исходники llama.cpp качаются скриптом). В `gradle.properties` добавлен `android.overridePathCheck=true` — AGP отвергает проект в каталоге с не-ASCII символами, что блокирует все задачи, включая юнит-тесты.

Среда проверки: Windows 11, 16 ГБ RAM, JDK 17.0.21+9 (Temurin), Android SDK 35, build-tools 35.0.0, NDK 27.2.12479018 (r27c), CMake 3.22.1, llama.cpp `b11514` (`de7fa0a3`).

| Проверка | Результат |
|---|---|
| `libneuro_llama.so` (arm64), сборка #1 и пересборка | ✅ **побайтно одинаковы**, SHA-256 `3b0f040a…06ba9f1` |
| `:app:assembleDebug` с CMake для обоих ABI | ✅ `app-debug.apk` 35.4 МБ, содержит `arm64-v8a` и `x86_64` `.so` |
| `:app:assembleRelease` (R8, minify, shrink) | ✅ `app-release-unsigned.apk` 13.0 МБ |
| ProGuard keep `NativeLlama` | ✅ полное имя сохранено в `mapping.txt` |
| Воспроизводимость APK (CI, две сборки после `clean` в одном пути) | ✅ **REPRODUCIBLE: identical APK hashes**, SHA-256 `eadcab1f…b4859ee` |
| Артефакт CI `apk-release-unsigned` | ✅ 5 921 584 байт |
| Юнит-тесты | ✅ 12/12 |
| Устройство | ⬜ не проверялось |

Вывод: нативная библиотека, debug и release APK собираются; воспроизводимость подтверждена и локально (`.so`), и в CI (APK). Осталось тестирование на реальном устройстве.

### Особенности сборки на Windows

Три условия обязательны, иначе сборка не проходит:

1. Android SDK, NDK, CMake и JDK должны лежать в путях без не-ASCII символов. Кириллица в `JAVA_HOME`/`ANDROID_HOME` приводит к `ClassNotFoundException: GradleWorkerMain` в тестовом воркере и `clang: error: unable to execute command: unspecified system_category error` на этапе линковки.
2. `android.overridePathCheck=true` в `gradle.properties`, если путь самого проекта содержит не-ASCII символы.
3. Скрипты `scripts/*.sh` запускать через Git Bash, а не через `bash` из `System32` (WSL): последний не поддерживает `set -euo pipefail`.
