# NeuroAgent

Автономный AI-агент для Android, который по текстовому запросу управляет телефоном
(«включи Wi-Fi», «открой настройки и найди батарею»). Лицензия: **GPL-3.0-only**.
Распространение: F-Droid (метаданные в `fdroid/`).

Репозиторий: https://github.com/Dimonich9580/NeuroAgent  
Статус плана и этапов: см. [PLAN.md](PLAN.md).

## Возможности

- **AI-роутер:** OpenAI-совместимый API (OpenAI, OpenRouter, Ollama `/v1`, LM Studio, vLLM), 3 облачных слота 
- **Стриминг** ответов (SSE) и **Tool Calling** (JSON Schema).
- **Инструменты агента:**
  - `screen_reader`: дерево UI через AccessibilityService;
  - `action_executor`: клик по тексту, по resource-id, тап, свайп, ввод текста, глобальные действия;
  - `shell_executor`: `sh -c` с stdout/stderr, таймаут 30 с, журнал команд;
  - `shizuku_controller`: команды с ADB-правами через Shizuku;
  - `file_read` / `file_write` / `file_list`: только внутри разрешённых папок (SAF);
  - `memory_save` / `memory_search`: долговременная память, по умолчанию локальная;
  - `subagent_start` / `subagent_status` / `subagent_stop`: фоновые задачи с отдельным стопом;
  - `web_search` / `web_fetch`: поиск через DuckDuckGo и чтение страниц, под гейтом (выкл. по умолчанию);
  - `calendar_list` / `calendar_create`: системный календарь (`CalendarContract`) с runtime-правами;
  - `schedule_task` / `schedule_list` / `schedule_cancel`: отложенные задачи с уведомлением о результате;
  - инструменты MCP-серверов (`mcp_<server>_<tool>`): подключаются в Настройках, выключены по умолчанию.
- **UI (Jetpack Compose, Material 3):** чат с Markdown, подсветкой кода и Chain of Thought; терминал с ANSI-цветами и историей; настройки с ключами, выбором GGUF и переключателями разрешений.

Все возможности, дающие доступ к устройству, **выключены по умолчанию** и включаются в Настройках → Разрешения. Чтение дерева экрана (`screen_reader`) — отдельный переключатель от действий на экране: дамп UI показывает содержимое чужих приложений, поэтому включается независимо.

## Структура

```
app/src/main/java/com/neuroagent/
  ai/        домен, SSE-парсер, аккумулятор tool_calls, OpenAI-клиент
  agent/     Tool, ToolRegistry, AgentLoop (цикл tool calling)
  llm/       ProviderRouter, LocalLlmClient (JNI), разбор <tool_call> для локальных моделей
  tools/     четыре инструмента агента
  system/    AccessibilityService, ShizukuManager
  settings/  EncryptedSharedPreferences, миграции схемы
  data/      Room: сообщения, задачи, шаги, память; репозитории
  mcp/       Streamable-HTTP MCP-клиент, динамические инструменты
  net/       поиск и очистка HTML (web_search / web_fetch)
  schedule/  отложенные задачи: хранилище, будильники, приёмники
  agent/     Tool, ToolRegistry, AgentLoop, SubagentManager
  ui/        чат, данные, терминал, настройки, Markdown
app/src/main/cpp/   JNI-мост к llama.cpp + CMakeLists.txt
third_party/llama.cpp  исходники llama.cpp (тег b11514, см. scripts/fetch_llama.sh)
scripts/            аудит зависимостей, получение llama.cpp
fdroid/             метаданные для F-Droid
.github/workflows/  проверка воспроизводимости
```

## Тесты

```bash
./gradlew --no-daemon :app:testReleaseUnitTest   # 53 теста
```

Покрытие: `AgentLoop` (вызов инструмента, неизвестный инструмент, лимит шагов), `SseParser`, `ToolCallAccumulator`, `LocalToolCallParser`, `OpenAiClient` (параллельные индексы `tool_calls`), `ProcessUtils` (отмена убивает дочерний процесс, таймаут не висит), `ConversationStore`, `TaskState`, `JsonRpcCodec`, `HtmlText` (парсинг выдачи и очистка тегов), `ScheduleStore` (атомарность, монотонные id), `SubagentManager`.

## Сборка

Требования: JDK 17, Android SDK (platform 35, build-tools 35.0.0), NDK 27.2.12479018, CMake 3.22.1.

```bash
export SOURCE_DATE_EPOCH=1700000000 TZ=UTC LC_ALL=C.UTF-8
bash scripts/fetch_llama.sh          # или: git submodule update --init --recursive
./gradlew --no-daemon :app:testReleaseUnitTest
./gradlew --no-daemon :app:assembleRelease
bash scripts/check_no_proprietary.sh # аудит зависимостей
```

На Windows: `gradlew.bat` вместо `./gradlew`.

Release-APK не подписан: подпись добавляется отдельно (F-Droid подписывает сам).

## Воспроизводимость

CI (`.github/workflows/reproducible.yml`) собирает APK дважды в одном пути. Сравнивает SHA-256. Различие означает утечку пути, времени или окружения и блокирует релиз.

## Ограничения

- AccessibilityService на некоторых прошивках отключается системой. Включить его можно в «Спец. возможностях».
- Wi-Fi и Bluetooth на Android 10+ нельзя переключить обычным API приложения. Для этого нужен Shizuku (`svc wifi enable`).
- Локальные модели не имеют нативного tool calling. Вызовы идут через теги `<tool_call>` в тексте (см. `LocalToolCallParser`).
- `web_fetch` принимает только `http`/`https`, но не блокирует приватные и внутренние IP: агент может обратиться к localhost или LAN-адресам, если они указаны. Для недоверенных моделей это стоит учитывать.

## Безопасность

Агент может выполнять shell-команды и действия от имени пользователя. Ключи API хранятся в EncryptedSharedPreferences (AES256-GCM, Android Keystore). Сетевой трафик идёт только на endpoint, который указал пользователь.

## Dimonich — MLOps-оркестратор

Рядом с Android-приложением в репозитории лежит `Dimonich/` — детерминированный
MLOps-оркестратор (retrain / rollback / scale / canary) с кластерным воркером и
пультом для Termux/APK. Это отдельная подсистема, не связанная с кодом приложения.

- Документация и переменные окружения: [`Dimonich/README.md`](Dimonich/README.md)
- Локальная проверка без кластера: `python smoke.py` → `SMOKE OK`
- Деплой на кластер: `scripts/deploy.sh` (Linux-хост с docker + kubectl)
- Прогон на устройстве: `scripts/termux-smoke.sh` (внутри Termux)
- CI: `.github/workflows/dimonich.yml` — py_compile, smoke, `bash -n`, yaml,
  docker build, cluster-checks на эфемерном kind-кластере
- PR: [#3 `dimonich` → `main`](https://github.com/Dimonich9580/NeuroAgent/pull/3) — влит
- Статус: проверено в CI и на kind; шаги `cluster-checks.sh` 2 и 4
  (KFP, Redis, KServe) требуют реального кластера — см. `Dimonich/README.md`

### Интеграция с Kai 9000 (оболочка)

Kai 9000 (`SimonSchubert/Kai`, Apache-2.0) может быть оболочкой и операторским
чатом для Dimonich. Интеграция идёт через отдельный процесс — Streamable-HTTP
MCP-сервер `dimonich_mcp/`, который отдаёт детерминированные инструменты
оркестратора. GPL-код Dimonich не копируется в Kai, лицензии не смешиваются;
`DimonichAgent._decide()` остаётся единственным источником решений, LLM в нём
не участвует.

```bash
# из корня репозитория (в Termux / песочнице Kai / на хосте)
bash termux/mcp-server.sh                # старт в фоне + проверка /health
# или: python -m dimonich_mcp.server --host 127.0.0.1 --port 8765
```

Затем в Kai: **Настройки → Инструменты → MCP-серверы → Добавить**
(`http://127.0.0.1:8765/mcp`).

- Подробности и таблица инструментов: [`dimonich_mcp/README.md`](dimonich_mcp/README.md)
- Скилл для чата Kai: [`skills/dimonich/SKILL.md`](skills/dimonich/SKILL.md)
- Транспорт: Streamable HTTP с сессиями — `initialize` возвращает
  `Mcp-Session-Id`, неизвестная сессия даёт `404`, `DELETE /mcp` её
  закрывает; клиент без заголовка работает в stateless-режиме, batch
  (массив JSON-RPC) поддерживается.
- По умолчанию `dry_run`: статус, метрики и решение доступны, запись в Redis
  Stream отключена. Боевой режим: `DIMONICH_MCP_ENABLE_ENQUEUE=1`,
  `DIMONICH_REDIS_URL` и `bash termux/tunnel.sh user@cluster-host`.
- Проверка без кластера: `python -m dimonich_mcp.smoke`,
  `python -m dimonich_mcp.smoke_decide` и `python -m dimonich_mcp.smoke_http`

Рядом лежит ещё один мост — уже не для Dimonich-оркестратора, а для самого
NeuroAgent: **программа Kai9000 — хост, а NeuroAgent — функционал внутри неё**.
`neuroagent_mcp/` отдаёт чату Kai инструменты NeuroAgent (status, memory,
run_task, shell) по тому же Streamable-HTTP контракту, но отдельным процессом
на порту 8766 (stdlib, без зависимости от пакета Dimonich), плюс stdio-вариант
`python -m neuroagent_mcp.stdio` для терминального `kai9000-orchestrator`.

```bash
bash termux/neuroagent-mcp.sh                # старт в фоне + проверка /health
# или: python -m neuroagent_mcp.server --host 127.0.0.1 --port 8766
```

Затем в Kai добавляется сервер `neuroagent` (`http://127.0.0.1:8766/mcp`),
инструменты видны как `mcp_neuroagent_neuroagent_*`. Подробности:
[`neuroagent_mcp/README.md`](neuroagent_mcp/README.md) и скилл
[`skills/neuroagent/SKILL.md`](skills/neuroagent/SKILL.md). По умолчанию
`dry_run`; выполнение — `NEUROAGENT_MCP_ENABLE_EXEC=1`. Проверка:
`python -m neuroagent_mcp.smoke`, `python -m neuroagent_mcp.smoke_http`.
