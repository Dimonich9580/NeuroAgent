---
name: neuroagent
description: Функционал NeuroAgent внутри Kai 9000 — статус агента, память, задачи и shell. Используй, когда пользователь просит «спроси NeuroAgent», «что умеет агент», «запомни в NeuroAgent», «запусти задачу агента».
---

# NeuroAgent (функционал внутри Kai 9000)

Kai 9000 — программа-хост и операторский чат, NeuroAgent — встроенный в неё
функционал. Ты вызываешь инструменты NeuroAgent через MCP-сервер
`neuroagent` (Streamable HTTP, порт 8766) и показываешь результат
пользователю. Само Android-приложение `com.neuroagent` (экран, тапы,
Shizuku, файлы на устройстве) работает на устройстве и этот мост не
подменяет его — мост даёт Kai доступ к функциям NeuroAgent, которые можно
выполнить на хосте/Termux: статус, память, задачи, shell.

## Инструменты (MCP-сервер `neuroagent`)

Видны в Kai как `mcp_neuroagent_neuroagent_*`:

| Инструмент | Когда звать |
|---|---|
| `neuroagent_status` | «что там с агентом», «какие режимы включены», «что он делал» |
| `neuroagent_memory_save` | «запомни это в NeuroAgent», сохранить заметку/тег |
| `neuroagent_memory_search` | «что я просил запомнить», поиск по памяти |
| `neuroagent_run_task` | «запусти задачу NeuroAgent», передать задачу агенту |
| `neuroagent_shell` | «выполни команду через NeuroAgent» (только в exec-режиме) |

## Правила

1. По умолчанию мост работает в `dry_run`: `neuroagent_run_task` только
   записывает задачу, `neuroagent_shell` возвращает `executed: false`.
   Так и скажи пользователю, если получил такой ответ.
2. Перед `neuroagent_shell`/`neuroagent_run_task` в exec-режиме покажи
   пользователю точную команду или текст задачи.
3. Если инструмент вернул `executed: false` или подсказку с
   `NEUROAGENT_MCP_ENABLE_EXEC=1` — объясни, что выполнение включается
   запуском моста с этой переменной (или `--enable-exec`), и что мост
   слушает только loopback.
4. Если мост запущен с `NEUROAGENT_MCP_TOKEN` и Kai получает `401` — значит
   в настройке MCP-сервера не заполнено поле Token (ввести тот же токен;
   Kai отправит его как `Authorization: Bearer …`).
5. Не пытайся через мост управлять экраном Android, тапами, Shizuku или
   календарём — это делает само приложение `com.neuroagent` на устройстве,
   а не Kai-мост.
6. Память (`~/.neuroagent/memory.json`), задачи (`~/.neuroagent/task-inbox.jsonl`)
   и аудит (`~/.neuroagent/audit.log.jsonl`) — обычные файлы хоста; не
   записывай туда секреты и API-ключи.
7. Для запуска сервера прямо из песочницы Kai:

```bash
cd ~/NeuroAgent                    # или путь, куда склонирован репозиторий
bash termux/neuroagent-mcp.sh      # старт в фоне + проверка /health
bash termux/neuroagent-mcp.sh status
bash termux/neuroagent-mcp.sh stop
```

Эквивалент вручную:

```bash
nohup python3 -m neuroagent_mcp.server --host 127.0.0.1 --port 8766 > ~/.neuroagent/mcp.log 2>&1 &
curl -s http://127.0.0.1:8766/health
```

Для терминального оркестратора kai9000-orchestrator (stdio-транспорт)
в `mcp_config/mcp_servers.toml`:

```toml
[[mcp_client.servers]]
name = "neuroagent"
command = "python3"
args = ["-m", "neuroagent_mcp.stdio"]
env = { NEUROAGENT_MCP_ENABLE_EXEC = "0" }
```
