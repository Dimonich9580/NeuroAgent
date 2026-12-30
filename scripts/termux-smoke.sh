#!/usr/bin/env bash
# scripts/termux-smoke.sh — прогон smoke на Termux-устройстве.
# Запуск внутри Termux:
#   bash scripts/termux-smoke.sh
# Не требует кластера. Проверяет fcntl-путь блокировки состояния
# и публичный run() с фейковыми источниками.
set -euo pipefail

step() { printf '\n[termux] %s\n' "$*"; }

step "0. Проверка окружения"
command -v python >/dev/null || { echo "python не установлен: pkg install python"; exit 1; }
python -c "import fcntl; print('[termux] fcntl доступен')" || {
    echo "[termux][FAIL] fcntl недоступен — это не Termux/POSIX"
    exit 1
}

step "1. py_compile всех модулей"
python -m py_compile \
    Dimonich/config.py Dimonich/core.py Dimonich/queue.py \
    Dimonich/termux_entry.py Dimonich/__init__.py \
    cluster/handler.py cluster/worker_entry.py cluster/__init__.py \
    dimonich_mcp/server.py dimonich_mcp/__init__.py \
    dimonich_mcp/smoke.py dimonich_mcp/smoke_decide.py \
    dimonich_mcp/smoke_http.py \
    smoke.py
echo "[termux] compile ok"

step "2. smoke.py"
python smoke.py

step "2b. dimonich_mcp smoke (dry-run)"
python -m dimonich_mcp.smoke
python -m dimonich_mcp.smoke_decide
python -m dimonich_mcp.smoke_http

step "3. termux_entry: реальный вход, 6 секунд, стоп"
python - <<'PY'
import asyncio, json, os, pathlib
home = pathlib.Path.home() / ".dimonich"
created = not home.exists()
home.mkdir(exist_ok=True)
(home / "metrics.json").write_text(json.dumps({
    "model_id": "prod-model", "accuracy": 0.91, "latency_p99_ms": 48,
    "cost_per_1k_usd": 0.07, "drift_score": 0.12,
}))
os.environ["DIMONICH_DRY_RUN"] = "1"
os.environ.pop("DIMONICH_REDIS_URL", None)

from Dimonich import termux_entry

async def run():
    t = asyncio.create_task(termux_entry.main())
    await asyncio.sleep(6)
    t.cancel()
    try:
        await t
    except asyncio.CancelledError:
        pass

asyncio.run(run())
state = json.loads((home / "state.json").read_text())
history = [a["action_type"] for a in state.get("action_history", [])]
print("[termux] state history:", history)
assert history, "action_history пуст — цикл не отработал"
if created:
    import shutil; shutil.rmtree(home)
PY

echo
echo "[termux] готово: fcntl-путь, smoke, MCP-мост, реальный вход — всё зелёное."
echo "[termux] следующий шаг на устройстве:"
echo "  bash termux/tunnel.sh user@cluster-host &"
echo "  export DIMONICH_REDIS_URL=redis://127.0.0.1:6379/0"
echo "  tmux new -s dimonich -c ~/NeuroAgent 'python -m Dimonich.termux_entry'"
echo "  bash termux/mcp-server.sh   # MCP для Kai: http://127.0.0.1:8765/mcp"
