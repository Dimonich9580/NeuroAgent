#!/usr/bin/env bash
# termux/mcp-server.sh — запуск MCP-моста Dimonich для оболочки Kai 9000.
#
# Запуск (из корня проекта или откуда угодно — скрипт сам найдёт корень):
#   bash termux/mcp-server.sh              # старт в фоне + проверка /health
#   bash termux/mcp-server.sh foreground   # старт в текущем терминале (tmux)
#   bash termux/mcp-server.sh status       # жив ли мост
#   bash termux/mcp-server.sh stop         # остановить
#
# Переменные:
#   DIMONICH_MCP_HOST            (по умолчанию 127.0.0.1)
#   DIMONICH_MCP_PORT            (по умолчанию 8765)
#   DIMONICH_MCP_ENABLE_ENQUEUE  =1 включает запись в Redis Stream
#   DIMONICH_REDIS_URL           нужен для enqueue (через termux/tunnel.sh)
#   DIMONICH_MCP_TOKEN           bearer-токен (Authorization: Bearer …); обязателен
#                                для небина loopback; в Kai вводится в поле Token
#
# Безопасность: по умолчанию только loopback и dry_run. Хост-гейт отклоняет
# не-loopback Host/Origin (анти-DNS-rebinding). Не выставляйте
# DIMONICH_MCP_HOST=0.0.0.0 без токена и TLS.
set -euo pipefail

HOST="${DIMONICH_MCP_HOST:-127.0.0.1}"
PORT="${DIMONICH_MCP_PORT:-8765}"
STATE_DIR="${HOME}/.dimonich"
LOG="${STATE_DIR}/mcp.log"
PIDFILE="${STATE_DIR}/mcp.pid"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

say() { printf '[mcp] %s\n' "$*"; }
die() { printf '[mcp][FAIL] %s\n' "$*" >&2; exit 1; }

# Проверка живости без внешних зависимостей (curl в Termux может отсутствовать).
health() {
    python - "$HOST" "$PORT" <<'PY' >/dev/null 2>&1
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
        kill -0 "$pid" 2>/dev/null && kill -9 "$pid" 2>/dev/null || true
    else
        say "процесс не найден по pidfile"
    fi
    rm -f "$PIDFILE"
    say "остановлено"
}

cmd_status() {
    if health; then
        say "жив: http://${HOST}:${PORT}/mcp"
        local pid
        if pid="$(running_pid)"; then
            say "pid=${pid}"
        else
            say "pidfile нет — процесс запущен не этим скриптом"
        fi
        return 0
    fi
    say "не отвечает на http://${HOST}:${PORT}/health"
    return 1
}

cmd_foreground() {
    cd "$ROOT"
    [ -d Dimonich ] || die "нет каталога Dimonich/ — запускайте из репозитория NeuroAgent"
    local args=(--host "$HOST" --port "$PORT")
    if [ "${DIMONICH_MCP_ENABLE_ENQUEUE:-0}" = "1" ]; then
        args+=(--enable-enqueue)
    fi
    say "foreground: http://${HOST}:${PORT}/mcp (Ctrl+C для остановки)"
    exec python -m dimonich_mcp.server "${args[@]}"
}

cmd_start() {
    cd "$ROOT"
    command -v python >/dev/null || die "python не установлен: pkg install python"
    [ -d Dimonich ] || die "нет каталога Dimonich/ — запускайте из репозитория NeuroAgent"

    if health; then
        say "мост уже слушает http://${HOST}:${PORT}/mcp"
        return 0
    fi

    mkdir -p "$STATE_DIR"

    local args=(--host "$HOST" --port "$PORT")
    if [ "${DIMONICH_MCP_ENABLE_ENQUEUE:-0}" = "1" ]; then
        args+=(--enable-enqueue)
        if [ -z "${DIMONICH_REDIS_URL:-}" ]; then
            say "внимание: DIMONICH_MCP_ENABLE_ENQUEUE=1, но DIMONICH_REDIS_URL пуст —"
            say "          enqueue будет недоступен. Поднимите termux/tunnel.sh."
        fi
    fi

    nohup python -m dimonich_mcp.server "${args[@]}" >>"$LOG" 2>&1 &
    local pid=$!
    printf '%s' "$pid" >"$PIDFILE"
    say "старт pid=$pid, лог: $LOG"

    for _ in $(seq 1 20); do
        if health; then
            say "готово: http://${HOST}:${PORT}/mcp"
            say "в Kai: Настройки → Инструменты → MCP-серверы → Добавить"
            say "  имя: dimonich   URL: http://${HOST}:${PORT}/mcp   заголовки: пусто"
            return 0
        fi
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.5
    done

    say "не поднялся за 10 с — последние строки лога:"
    tail -n 20 "$LOG" 2>/dev/null || true
    rm -f "$PIDFILE"
    return 1
}

case "${1:-start}" in
    start) cmd_start ;;
    foreground|fg) cmd_foreground ;;
    stop) cmd_stop ;;
    status) cmd_status ;;
    *) die "неизвестная команда: $1 (start|foreground|status|stop)" ;;
esac
