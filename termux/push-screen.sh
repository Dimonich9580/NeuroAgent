#!/data/data/com.termux/files/usr/bin/bash
# termux/push-screen.sh — пульт Dimonich: собрать экран состояния в tmux-сессию.
# Запуск: bash termux/push-screen.sh [--attach]
#
# Экран = шапка (health/drift из ~/.dimonich/metrics.json) + последние строки
# ~/.dimonich/agent.log. Скрипт не запускает агента — только рисует состояние,
# поэтому безопасно вызывать из RUN_COMMAND по кнопке «обновить».
set -euo pipefail

STATE_DIR="$HOME/.dimonich"
LOG_FILE="$STATE_DIR/agent.log"
METRICS_FILE="$STATE_DIR/metrics.json"
SESSION="${DIMONICH_TMUX_SESSION:-dimonich}"
PANES=5

health() {
    if [ -f "$METRICS_FILE" ]; then
        python - "$METRICS_FILE" <<'PY'
import json, sys
raw = json.load(open(sys.argv[1]))
acc = float(raw["accuracy"]); lat = float(raw["latency_p99_ms"])
drift = float(raw["drift_score"]); cost = float(raw["cost_per_1k_usd"])
score = min(max(acc, 0.0), 1.0) * 40 + max(0.0, (1000.0 - lat) / 1000.0) * 30 + (1.0 - min(max(drift, 0.0), 1.0)) * 30
print(f"health={score:.1f} drift={drift:.3f} acc={acc:.3f} lat={lat:.0f}ms cost=${cost:.3f}/1k")
PY
    else
        echo "metrics: нет $METRICS_FILE (туннель к Prometheus на 127.0.0.1:9090?)"
    fi
}

render() {
    printf '\033[2J\033[H'
    printf '\033[1;36m──── Dimonich — пульт ────\033[0m\n'
    printf '%s\n' "$(health)"
    printf 'сессия tmux: %s   лог: %s\n' "$SESSION" "$LOG_FILE"
    printf '\033[90m──── последние строки ────\033[0m\n'
    if [ -f "$LOG_FILE" ]; then
        tail -n 40 "$LOG_FILE"
    else
        echo "лог пуст: запустите агента (python -m Dimonich.termux_entry)"
    fi
}

if tmux has-session -t "$SESSION" 2>/dev/null; then
    # сессия жива: перерисовываем первый pane целиком, не трогая процесс агента
    tmux send-keys -t "$SESSION:0.0" "clear; bash '$0'" C-m
else
    tmux new -d -s "$SESSION" "$0" >/dev/null
fi

if [ "${1:-}" = "--attach" ]; then
    exec tmux attach -t "$SESSION"
fi

render
