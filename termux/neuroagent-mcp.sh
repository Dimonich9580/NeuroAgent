#!/usr/bin/env bash
# termux/neuroagent-mcp.sh — запуск MCP-моста NeuroAgent для оболочки Kai 9000.
#
# Kai9000 — программа-хост, NeuroAgent — функционал внутри неё. Мост отдаёт
# инструменты NeuroAgent (status, memory, shell, run_task) по Streamable HTTP
# на 127.0.0.1:8766, не смешивая GPL-код приложения с лицензией Kai.
#
# Запуск (из корня проекта или откуда угодно — скрипт сам найдёт корень):
#   bash termux/neuroagent-mcp.sh              # старт в фоне + проверка /health
#   bash termux/neuroagent-mcp.sh foreground   # старт в текущем терминале (tmux)
#   bash termux/neuroagent-mcp.sh status       # жив ли мост
#   bash termux/neuroagent-mcp.sh stop         # остановить
#
# Переменные:
#   NEUROAGENT_MCP_HOST         (по умолчанию 127.0.0.1)
#   NEUROAGENT_MCP_PORT         (по умолчанию 8766; dimonich_mcp занимает 8765)
#   NEUROAGENT_MCP_ENABLE_EXEC  =1 включает выполнение shell/run_task
#   NEUROAGENT_MCP_STATE_DIR    каталог состояния (по умолчанию ~/.neuroagent)
#   NEUROAGENT_MCP_TOKEN        bearer-токен (Authorization: Bearer …); обязателен
#                               для небина loopback; в Kai вводится в поле Token
#
# Безопасность: по умолчанию только loopback и dry_run. Loopback на Android
# доступен и другим приложениям, поэтому при ENABLE_EXEC=1 задайте токен.
# Не выставляйте NEUROAGENT_MCP_HOST=0.0.0.0 без токена и TLS.
set -euo pipefail

HOST="${NEUROAGENT_MCP_HOST:-127.0.0.1}"
PORT="${NEUROAGENT_MCP_PORT:-8766}"
STATE_DIR="${NEUROAGENT_MCP_STATE_DIR:-$HOME/.neuroagent}"
LOG="${STATE_DIR}/mcp.log"
PIDFILE="${STATE_DIR}/mcp.pid"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

say() { printf '[neuroagent-mcp] %s\n' "$*"; }
die() { printf '[neuroagent-mcp][FAIL] %s\n' "$*" >&2; exit 1; }

# Проверка живости без внешних зависимостей (curl в Termux может отсутствовать).
health() {
    python3 - "$HOST" "$PORT" <<'PY' >/dev/null 2>&1
import sys, urllib.request
host, port = sys.argv[1], sys.argv[2]
try:
    with urllib.request.urlopen(f"http://{host}:{port}/health", timeout=2) as r:
        sys.exit(0 if r.status == 200 else 1)
except Exception:
    sys.exit(1)
PY
}

running_pid() {
    [ -f "$PIDFILE" ] || return 1
    local pid
    pid="$(cat "$PIDFILE" 2>/dev/null || true)"
    [ -n "$pid" ] || return 1
    kill -0 "$pid" 2>/dev/null || return 1
    printf '%s' "$pid"
}

cmd_stop() {
    local pid
    if pid="$(running_pid)"; then
        say "останавливаю pid=$pid"
        kill "$pid" 2>/dev/null || true
        for _ in $(seq 1 20); do
            kill -0 "$pid" 2>/dev/null || break
            sleep 0.25
        done
        rm -f "$PIDFILE"
    else
        say "не запущен"
    fi
}

cmd_status() {
    local pid
    if pid="$(running_pid)"; then
        say "работает pid=$pid (http://$HOST:$PORT/mcp)"
        health && say "/health: ok" || say "/health: нет ответа"
    else
        say "не запущен"
        return 1
    fi
}

cmd_start() {
    [ -d "$ROOT/neuroagent_mcp" ] || die "нет $ROOT/neuroagent_mcp — проверьте путь репозитория"
    local pid
    if pid="$(running_pid)"; then
        say "уже работает pid=$pid"
        return 0
    fi
    mkdir -p "$STATE_DIR"
    cd "$ROOT"
    nohup python3 -m neuroagent_mcp.server --host "$HOST" --port "$PORT" \
        >"$LOG" 2>&1 &
    pid=$!
    printf '%s' "$pid" >"$PIDFILE"
    for _ in $(seq 1 20); do
        if health; then
            say "стартовал pid=$pid → http://$HOST:$PORT/mcp"
            say "режим: ${NEUROAGENT_MCP_ENABLE_EXEC:-0} (dry_run по умолчанию)"
            say "Kai: Настройки → Инструменты → MCP-серверы → http://$HOST:$PORT/mcp"
            return 0
        fi
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.5
    done
    die "мост не поднялся; лог: $LOG"
    return 1
}

cmd_foreground() {
    [ -d "$ROOT/neuroagent_mcp" ] || die "нет $ROOT/neuroagent_mcp — проверьте путь репозитория"
    mkdir -p "$STATE_DIR"
    cd "$ROOT"
    exec python3 -m neuroagent_mcp.server --host "$HOST" --port "$PORT"
}

case "${1:-start}" in
    start)     cmd_start ;;
    foreground) cmd_foreground ;;
    status)    cmd_status ;;
    stop)      cmd_stop ;;
    *)         die "использование: bash termux/neuroagent-mcp.sh {start|foreground|status|stop}" ;;
esac
