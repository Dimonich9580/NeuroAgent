"""Прямой smoke без запуска HTTP-сервера: проверяем decide/metrics на файле."""

from __future__ import annotations

import asyncio
import tempfile
from pathlib import Path

from Dimonich.core import DimonichConfig, DimonichAgent
from Dimonich.termux_entry import FileMetricsSource
from dimonich_mcp.server import DimonichBridge


async def run() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        base = Path(tmp)
        # FileMetricsSource читает ~/.dimonich/metrics.json; подменяем HOME-подобный путь
        metrics = base / ".dimonich" / "metrics.json"
        metrics.parent.mkdir(parents=True, exist_ok=True)
        metrics.write_text(
            '{"model_id":"prod-model","accuracy":0.91,"latency_p99_ms":48,'
            '"cost_per_1k_usd":0.07,"drift_score":0.12}'
        )
        bridge = DimonichBridge(enable_enqueue=False, state_path=base / "state.json")
        source = FileMetricsSource(metrics)
        agent = DimonichAgent(
            DimonichConfig(state_path=base / "state.json"),
            source,
            model_id="prod-model",
        )
        bridge._source = source
        bridge._agent = agent

        metrics_out = await bridge.metrics({})
        assert metrics_out["health_score"] > 0
        assert metrics_out["drift_severity"] in ("MEDIUM", "LOW", "NONE", "HIGH", "CRITICAL")

        decision = await bridge.decide({})
        assert decision["executed"] is False
        assert decision["action"] is not None
        assert decision["action"]["type"] == "retrain"

        # dry-run цикл не должен требовать Redis
        cycle = await bridge.run_cycle({})
        assert cycle["dry_run"] is True

    print("DIMONICH MCP DECIDE OK")


if __name__ == "__main__":
    asyncio.run(run())
