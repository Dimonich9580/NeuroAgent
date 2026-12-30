"""Smoke-тест MCP-моста Dimonich (без Redis и кластера)."""

from __future__ import annotations

import json
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from dimonich_mcp.server import DimonichBridge, handle_rpc


class _PromStub(BaseHTTPRequestHandler):
    """Минимальная заглушка PromQL API для HttpMetricsSource."""

    protocol_version = "HTTP/1.1"

    def log_message(self, *args) -> None:  # noqa: D401 - тихий лог
        return

    def do_GET(self) -> None:  # noqa: N802
        body = json.dumps(
            {"status": "success", "data": {"result": [{"value": [0, "0.5"]}]}}
        ).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def _check_loop_reuse(bridge: DimonichBridge) -> None:
    """Регрессия: все корутины моста идут через один event loop.

    http-клиент httpx (HttpMetricsSource) и redis-клиент привязаны к loop,
    поэтому второй вызов в новом asyncio.run() падает "Event loop is closed".
    """
    from Dimonich.termux_entry import HttpMetricsSource

    server = ThreadingHTTPServer(("127.0.0.1", 0), _PromStub)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        bridge._source = HttpMetricsSource(f"http://127.0.0.1:{port}")
        first = bridge.call_sync("dimonich_metrics", {})
        second = bridge.call_sync("dimonich_metrics", {})
        assert first["model_id"] == second["model_id"] == "prod-model", first
        assert "health_score" in first, first
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


def main() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        state = Path(tmp) / "state.json"
        bridge = DimonichBridge(enable_enqueue=False, state_path=state)

        init = handle_rpc(bridge, {"id": 1, "method": "initialize"})
        assert init["result"]["protocolVersion"] == "2024-11-05"

        listed = handle_rpc(bridge, {"id": 2, "method": "tools/list"})
        names = [t["name"] for t in listed["result"]["tools"]]
        assert names == [
            "dimonich_status",
            "dimonich_metrics",
            "dimonich_decide",
            "dimonich_run_cycle",
            "dimonich_enqueue_action",
        ], names

        note = handle_rpc(bridge, {"method": "notifications/initialized"})
        assert note is None

        status = handle_rpc(
            bridge,
            {"id": 3, "method": "tools/call", "params": {"name": "dimonich_status", "arguments": {}}},
        )
        assert status["result"]["isError"] is False
        payload = json.loads(status["result"]["content"][0]["text"])
        assert payload["dry_run"] is True
        assert payload["enqueue_enabled"] is False

        # В dry-run ручной enqueue должен отказать мягко, с подсказкой.
        enq = handle_rpc(
            bridge,
            {
                "id": 4,
                "method": "tools/call",
                "params": {
                    "name": "dimonich_enqueue_action",
                    "arguments": {"action_type": "retrain", "reason": "test"},
                },
            },
        )
        enq_payload = json.loads(enq["result"]["content"][0]["text"])
        assert enq_payload["ok"] is False
        assert "enqueue disabled" in enq_payload["error"]

        unknown = handle_rpc(
            bridge,
            {"id": 5, "method": "tools/call", "params": {"name": "nope", "arguments": {}}},
        )
        assert unknown["result"]["isError"] is True

        _check_loop_reuse(bridge)

    bridge.close_sync()
    print("DIMONICH MCP SMOKE OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
