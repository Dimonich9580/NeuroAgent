# neuroagent_mcp — NeuroAgent внутри Kai 9000 (мост Streamable HTTP MCP)

**Kai 9000 — программа-хост.** NeuroAgent в ней — функционал: оболочка Kai
(`SimonSchubert/Kai`, Apache-2.0) общается с ним по MCP. Этот пакет —
серверная часть моста: отдельный stdlib-процесс, который отдаёт инструменты
NeuroAgent чату Kai. Код приложения `com.neuroagent` (GPL-3.0) и Kai
(Apache-2.0) не смешиваются — они связаны только по HTTP, как и
`dimonich_mcp`.

```
Kai 9000 (Android-оболочка, чат)
   │  Streamable HTTP MCP  (initialize → tools/list → tools/call)
   ▼
neuroagent_mcp.server  (python -m neuroagent_mcp.server, 127.0.0.1:8766)
   │  status · memory · run_task · shell
   ▼
~/.neuroagent/{memory.json, task-inbox.jsonl, audit.log.jsonl}  + локальный shell (в exec-режиме)
```

Для терминального варианта `kai9000-orchestrator` (romanyukzhenya82-sketch,
stdlib-TOML `mcp_config/mcp_servers.toml`) тот же мост доступен по stdio:
`python -m neuroagent_mcp.stdio`.

## Контракт

- Streamable HTTP, JSON-RPC 2.0, `protocolVersion = "2024-11-05"`.
- Эндпоинты: `POST /mcp` и `POST /` (сообщения), `DELETE /mcp` (закрыть
  сессию), `GET /health` → `{"status": "ok", "server": "neuroagent-mcp"}`.
- `initialize` возвращает заголовок `Mcp-Session-Id`; сессия живёт по TTL
  простоя (3600 с). Неизвестный `Mcp-Session-Id` → `404` с JSON-RPC
  ошибкой `-32600`. Клиент без заголовка работает в stateless-режиме.
- Поддерживаются batch-массивы JSON-RPC; уведомления без `id` → `202`.
- Неизвестный метод → `-32601`; ошибка инструмента → `isError: true` с
  текстом `NeuroAgent error: …`.

## Запуск

```bash
# из корня репозитория (Termux / песочница Kai / Linux-хост)
bash termux/neuroagent-mcp.sh              # фон + проверка /health
bash termux/neuroagent-mcp.sh status
bash termux/neuroagent-mcp.sh stop
# или напрямую:
python -m neuroagent_mcp.server --host 127.0.0.1 --port 8766
```

Затем в Kai: **Настройки → Инструменты → MCP-серверы → Добавить**,
URL `http://127.0.0.1:8766/mcp`. Имя сервера — `neuroagent`, инструменты
появятся как `mcp_neuroagent_neuroagent_*`.

Для `kai9000-orchestrator` — в `mcp_config/mcp_servers.toml`:

```toml
[[mcp_client.servers]]
name = "neuroagent"
command = "python3"
args = ["-m", "neuroagent_mcp.stdio"]
env = { NEUROAGENT_MCP_ENABLE_EXEC = "0" }
```

## Инструменты

| Инструмент | Аргументы | Что делает |
|---|---|---|
| `neuroagent_status` | `history_limit` (1..100, по умолчанию 10) | версия моста, режим (`dry_run`/`exec`), гейты, счётчик памяти, последние записи аудита. Секреты не читает и не возвращает |
| `neuroagent_memory_save` | `content` (до 4000), `tags` (массив строк) | сохранить заметку в `~/.neuroagent/memory.json` (атомарная запись) |
| `neuroagent_memory_search` | `query` (подстрока), `limit` (1..100) | поиск по содержимому и тегам; пустой запрос — последние записи |
| `neuroagent_run_task` | `task` (до 2000), `timeout_seconds` (1..300) | передать задачу агенту: в `dry_run` — запись в `task-inbox.jsonl`, в `exec` — выполнить через локальный shell |
| `neuroagent_shell` | `command` (до 2000), `timeout_seconds` (1..300) | выполнить shell-команду; в `dry_run` — отказ с подсказкой, в `exec` — вывод до 12000 символов |

## Режимы и безопасность

- **По умолчанию `dry_run`**: `neuroagent_shell` и `neuroagent_run_task`
  возвращают `{"executed": false, "mode": "dry_run", "hint": "…NEUROAGENT_MCP_ENABLE_EXEC=1…"}`;
  `run_task` дополнительно кладёт запрос в `~/.neuroagent/task-inbox.jsonl`.
  Потребителя у inbox пока нет — файл подготовлен под будущий воркер/приложение,
  который будет забирать задачи; сейчас это журнал намерений.
- **`exec`**: `NEUROAGENT_MCP_ENABLE_EXEC=1` (или `--enable-exec`) —
  `shell`/`run_task` выполняются локально от имени пользователя моста.
- **Токен**: `NEUROAGENT_MCP_TOKEN` (или `--token`) включает bearer-авторизацию
  (`Authorization: Bearer …` — тот заголовок, что приложение NeuroAgent и Kai
  уже умеют слать из поля Token). Запуск с `--host` вне loopback без токена
  запрещён. `GET /health` отвечает без токена (для лаунчера).
- **Почему токен нужен и на loopback**: на Android другие приложения (и браузер)
  тоже достучатся до `127.0.0.1`; при `ENABLE_EXEC=1` это удалённое выполнение
  команд для любого процесса на устройстве. Рекомендуется задавать токен вместе
  с exec: `NEUROAGENT_MCP_ENABLE_EXEC=1 NEUROAGENT_MCP_TOKEN=$(openssl rand -hex 16) bash termux/neuroagent-mcp.sh`.
- **Anti-rebinding**: на loopback-бине проверяются `Host` (не loopback → `400`)
  и `Origin` (не-loopback при отсутствии токена → `403`) — DNS rebinding с
  веб-страницы не приводит к доступу к мосту.
- Память и чтение памяти доступны всегда — это не исполняющие гейты.
- Каталог состояния: `NEUROAGENT_MCP_STATE_DIR` или `~/.neuroagent`.
- Аудит: `audit.log.jsonl` (JSONL, обрезается по размеру) — пишутся и
  успешные, и неуспешные вызовы (`{"tool": …, "ok": false}`), но никогда
  аргументы/вывод. Доступен через `neuroagent_status.recent_audit`.
- Память `memory.json` пишется под advisory flock с перезагрузкой перед
  записью — HTTP-сервер и stdio-шим могут работать параллельно.
- Мост **не** читает Android Keystore и не возвращает API-ключи.
  Управление экраном/тапами/Shizuku/календарём/файлами устройства делает
  само приложение `com.neuroagent` на устройстве; мост на хосте его не
  подменяет (честный отказ, а не имитация).

## Проверка

```bash
python -m py_compile neuroagent_mcp/server.py neuroagent_mcp/stdio.py \
  neuroagent_mcp/smoke.py neuroagent_mcp/smoke_http.py neuroagent_mcp/smoke_stdio.py \
  neuroagent_mcp/__init__.py
python -m neuroagent_mcp.smoke        # in-process: initialize, tools/list, dry-run, memory, exec, таймаут
python -m neuroagent_mcp.smoke_http   # HTTP: health, сессия, batch, 404, DELETE, stateless, токен/Host/Origin
python -m neuroagent_mcp.smoke_stdio  # stdio: реальный подпроцесс, 3 чистых JSON-RPC ответа
```

> Примечание: в песочнице Windows `smoke_http` требует разрешённого
> loopback (sandbox может блокировать `connect()` на 127.0.0.1 → WinError
> 10013); в CI и Termux он проходит. `smoke.py` и `stdio` работают всегда.

## Файлы

- `server.py` — Streamable HTTP MCP-сервер + `NeuroAgentBridge`.
- `stdio.py` — stdio-обёртка для `kai9000-orchestrator`.
- `smoke.py`, `smoke_http.py`, `smoke_stdio.py` — проверки без Termux/устройства.
- `../termux/neuroagent-mcp.sh` — лаунчер с pid-файлом и `/health`.
- `../skills/neuroagent/SKILL.md` — скилл Kai.
