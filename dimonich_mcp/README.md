# dimonich_mcp — мост Dimonich в оболочку Kai 9000

`dimonich_mcp` выставляет детерминированный оркестратор Dimonich как
**Streamable-HTTP MCP-сервер**, который умеет подключать Kai 9000
(`SimonSchubert/Kai`). LLM (Kai) остаётся оболочкой и операторским чатом;
`DimonichAgent._decide()` остаётся единственным источником решений.

## Контракт с Kai

Kai подключает только удалённые MCP-серверы (`composeApp/.../mcp/McpClient.kt`):

- `POST /mcp` с `Content-Type: application/json`,
  `Accept: application/json, text/event-stream`;
- JSON-RPC 2.0: `initialize`, `notifications/initialized`, `tools/list`,
  `tools/call`;
- `protocolVersion: 2024-11-05`, ответ обычным JSON (без SSE) — клиент Kai
  принимает и `application/json`, и `text/event-stream`.

### Сессии (`Mcp-Session-Id`)

Сервер поддерживает сессионный режим Streamable HTTP и остаётся совместимым
со stateless-клиентами:

- ответ на `initialize` содержит заголовок `Mcp-Session-Id`
  (`uuid4().hex`), сессия живёт 1 час по неактивности;
- если клиент присылает `Mcp-Session-Id`, сервер его проверяет и продлевает
  TTL; неизвестная/истёкшая сессия → `404` + JSON-RPC `-32600`
  `Unknown session: <id>`;
- `DELETE /mcp` с `Mcp-Session-Id` закрывает сессию (`200 {"ok":true}`),
  повторный запрос с тем же id → `404`;
- запрос **без** заголовка обслуживается как раньше (stateless), поэтому
  старые сборки Kai и `curl`-проверки не ломаются;
- batch (массив JSON-RPC сообщений в одном POST) поддерживается: ответ —
  массив в порядке запросов, уведомления отбрасываются, пустой batch → `202`.

Модуль `dimonich_mcp/server.py` использует только стандартную библиотеку
Python плюс уже существующие зависимости Dimonich (`pydantic-settings`,
`httpx`, при включённой очереди — `redis`). Новых пакетов в
`requirements.txt` не требуется.

## Запуск

Из корня репозитория (там, где лежит каталог `Dimonich/`):

```bash
python -m dimonich_mcp.server --host 127.0.0.1 --port 8765
```

В Termux / Linux-песочнице Kai 9000 удобнее через лаунчер (сам найдёт корень
репозитория, напишет лог в `~/.dimonich/mcp.log` и проверит `/health`):

```bash
bash termux/install.sh                   # окружение Dimonich
bash termux/tunnel.sh user@cluster-host  # Redis 6379 + Prometheus 9090
bash termux/mcp-server.sh                # старт в фоне
bash termux/mcp-server.sh status         # проверить
bash termux/mcp-server.sh stop           # остановить
# или bash termux/mcp-server.sh foreground — в текущем терминале / tmux
```

Боевой режим через лаунчер:

```bash
DIMONICH_MCP_ENABLE_ENQUEUE=1 \
DIMONICH_REDIS_URL=redis://127.0.0.1:6379/0 \
  bash termux/mcp-server.sh
```

Затем в Kai: **Настройки → Инструменты → MCP-серверы → Добавить сервер**:

- имя: `dimonich`
- URL: `http://127.0.0.1:8765/mcp`
- заголовки: пусто

Kai покажет инструменты с префиксом `mcp_<server>_<tool>`:
`mcp_dimonich_dimonich_status`, `..._metrics`, `..._decide`,
`..._run_cycle`, `..._enqueue_action`.

## Инструменты

| Инструмент | Что делает | Побочные эффекты |
|---|---|---|
| `dimonich_status` | текущая версия модели, число версий, последние действия, пороги | нет |
| `dimonich_metrics` | читает метрики (файл `~/.dimonich/metrics.json` или Prometheus :9090), считает `health_score` и `drift_severity` | нет |
| `dimonich_decide` | прогоняет `_decide` на текущих метриках, возвращает решение и причину | нет |
| `dimonich_run_cycle` | полный цикл: метрики → решение → выполнение; в Redis пишет только при включённой очереди | запись в `state.json`; enqueue только в боевом режиме |
| `dimonich_enqueue_action` | ручная постановка `retrain` / `rollback` / `arch_switch` / `scale_up` / `alert` в Redis Stream `dimonich:actions` | требуется `DIMONICH_MCP_ENABLE_ENQUEUE=1` и `DIMONICH_REDIS_URL` |

## Режимы

- **По умолчанию** (без флагов и переменных): `dry_run=True`, очередь
  отключена. Можно смотреть статус, метрики и решение, но кластеру ничего
  не отправляется.
- **Боевой режим**: `DIMONICH_MCP_ENABLE_ENQUEUE=1` и `DIMONICH_REDIS_URL`
  (через `termux/tunnel.sh`) — `dimonich_run_cycle` и
  `dimonich_enqueue_action` пишут в `dimonich:actions`.

Журнал действий ведётся в том же `~/.dimonich/state.json`, что и у
`Dimonich.termux_entry`, поэтому CLI-пульт и мост Kai видят одну историю.

## Безопасность

- Слушает `127.0.0.1` по умолчанию; запуск с `--host` вне loopback без токена
  запрещён, для доступа с другого хоста задайте `DIMONICH_MCP_TOKEN` (или
  `--token`) и явно `--host 0.0.0.0` поверх TLS/туннеля.
- `DIMONICH_MCP_TOKEN` включает bearer-авторизацию
  (`Authorization: Bearer …` — тот заголовок, что Kai отдаёт из поля Token);
  `GET /health` отвечает без токена для лаунчера.
- На loopback-бине Host не-loopback отклоняется (400), не-loopback `Origin`
  без токена — 403: DNS rebinding с веб-страницы не приводит к доступу
  к мосту. (Loopback на Android доступен и другим приложениям — держайте
  dry_run или задавайте токен.)
- В контуре принятия решений нет LLM: Kai не может «переписать» вердикт
  `_decide`, он лишь вызывает готовый инструмент.
- Ручные enqueue-команды требуют явного боевого флага и идут с
  `action_id` вида `manual-<kind>-<ts>-<rand>`, чтобы кластерный воркер
  (`SET NX EX` идемпотентность) не дедуплицировал их с автоматическими.

## Тест

```bash
python -m py_compile dimonich_mcp/server.py
python -c "import dimonich_mcp.server as s; print(len(s.TOOLS))"
python -m dimonich_mcp.smoke          # JSON-RPC на уровне handle_rpc
python -m dimonich_mcp.smoke_decide   # метрики → _decide → run_cycle
python -m dimonich_mcp.smoke_http     # реальный HTTP-путь Kai на эфемерном порту
```

`smoke_http` поднимает `ThreadingHTTPServer` на свободном порту и проходит
ровно тот путь, которым ходит `McpClient.kt`: `initialize` (с проверкой
выданного `Mcp-Session-Id`) → `notifications/initialized` (202) →
`tools/list` → `tools/call dimonich_status` → отказ
`dimonich_enqueue_action` в dry-run → `-32601` на неизвестный метод →
batch из двух сообщений → `404` на неизвестную сессию → `DELETE` сессии и
`404` после неё → stateless `ping` без заголовка. В CI он входит в шаг
`mcp smoke`.
