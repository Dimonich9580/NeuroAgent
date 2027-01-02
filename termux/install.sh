#!/data/data/com.termux/files/usr/bin/bash
# termux/install.sh — установка пульта Dimonich в Termux.
# Запуск: bash termux/install.sh   (из корня проекта)
set -euo pipefail

pkg update -y && pkg upgrade -y
pkg install -y python python-pip python-numpy git openssh tmux termux-api \
    clang make libffi openssl rust binutils

pip install --upgrade pip
pip install httpx pydantic pydantic-settings redis

mkdir -p "$HOME/.dimonich"
if [ ! -f "$HOME/.dimonich/metrics.json" ]; then
    cat > "$HOME/.dimonich/metrics.json" <<'EOF'
{"model_id":"prod-model","accuracy":0.91,"latency_p99_ms":48,
 "cost_per_1k_usd":0.07,"drift_score":0.12}
EOF
fi

termux-wake-lock

cat <<'MSG'
Установлено.

Дальше:
  1) туннель:   bash termux/tunnel.sh user@cluster-host
  2) агент:     tmux new -s dimonich -c ~/NeuroAgent 'python -m Dimonich.termux_entry'
  3) мост Kai:  bash termux/mcp-server.sh

Файл метрик ~/.dimonich/metrics.json читается, если существует.
Иначе источник — Prometheus на 127.0.0.1:9090 (через туннель).

MCP-мост для оболочки Kai 9000 (шаг 3) слушает http://127.0.0.1:8765/mcp
и по умолчанию работает в dry_run. Боевой режим:
  DIMONICH_MCP_ENABLE_ENQUEUE=1 DIMONICH_REDIS_URL=redis://127.0.0.1:6379/0 \
    bash termux/mcp-server.sh
Подробности: dimonich_mcp/README.md

Мост NeuroAgent внутри Kai 9000 (порт 8766, отдельный процесс):
  bash termux/neuroagent-mcp.sh
  # exec-режим: NEUROAGENT_MCP_ENABLE_EXEC=1 bash termux/neuroagent-mcp.sh
Подробности: neuroagent_mcp/README.md, skills/neuroagent/SKILL.md
MSG
