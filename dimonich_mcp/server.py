"""MCP-мост Dimonich для оболочки Kai 9000 (Streamable HTTP, JSON-RPC 2.0).

Kai подключает только удалённые MCP-серверы по Streamable HTTP
(composeApp/.../mcp/McpClient.kt): POST JSON-RPC на один URL,
Accept: application/json, text/event-stream, опционально Mcp-Session-Id.
Этот модуль реализует ровно этот контракт на стандартной библиотеке Python
и не тянет новых зависимостей сверх уже используемых Dimonich (httpx,
pydantic-settings, redis).

Запуск (в Termux / Linux-песочнице Kai / на хосте):
    python -m dimonich_mcp.server --host 127.0.0.1 --port 8765

Затем в Kai: Настройки → Инструменты → MCP-серверы → Добавить:
    http://127.0.0.1:8765/mcp

Безопасность: по умолчанию слушает только loopback и работает в dry_run
(решения и метрики доступны, запись в Redis Stream отключена). Для реальной
отправки действий задайте DIMONICH_MCP_ENABLE_ENQUEUE=1 и поднимите SSH-туннель
`bash termux/tunnel.sh user@cluster-host`.

Гейты (общие с neuroagent_mcp): DIMONICH_MCP_TOKEN / --token включает
bearer-авторизацию (Authorization: Bearer …); на loopback-бине Host не-loopback
отклоняется (400), не-loopback Origin без токена — 403 (анти-DNS-rebinding);
запуск с --host вне loopback без токена запрещён (на Android loopback доступен
и другим приложениям). GET /health отвечает без токена для скриптов/лаунчеров.

Важно: LLM в контуре _decide не участвует — решения остаются
детерминированными (см. Dimonich.md, раздел 7). Kai здесь только оболочка
и операторский интерфейс.
"""

from __future__ import annotations

import argparse
import asyncio
import hmac
import json
import logging
import os
import sys
import threading
import time
import uuid
from datetime import datetime, timezone
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Optional
from urllib.parse import urlparse

from Dimonich.config import DimonichConfig
from Dimonich.core import ActionType, DimonichAgent, ModelMetrics
from Dimonich.termux_entry import FileMetricsSource, HttpMetricsSource

log = logging.getLogger("dimonich.mcp")

PROTOCOL_VERSION = "2024-11-05"
SERVER_INFO = {"name": "dimonich-mcp", "version": "1.0.0"}
SESSION_TTL_SECONDS = 3600

ENV_TOKEN = "DIMONICH_MCP_TOKEN"
LOOPBACK_HOSTS = {"localhost", "127.0.0.1", "::1", "ip6-localhost", "ip6-loopback"}


class SessionStore:
    """Реестр сессий Streamable HTTP (Mcp-Session-Id) с TTL по неактивности."""

    def __init__(self, ttl: float = SESSION_TTL_SECONDS) -> None:
        self._ttl = ttl
        self._sessions: dict[str, float] = {}
        self._lock = threading.Lock()

    def create(self) -> str:
        sid = uuid.uuid4().hex
        now = time.monotonic()
        with self._lock:
            self._prune(now)
            self._sessions[sid] = now
        return sid

    def touch(self, sid: str) -> bool:
        now = time.monotonic()
        with self._lock:
            self._prune(now)
            if sid not in self._sessions:
                return False
            self._sessions[sid] = now
            return True

    def delete(self, sid: str) -> bool:
        with self._lock:
            return self._sessions.pop(sid, None) is not None

    def _prune(self, now: float) -> None:
        for sid in [k for k, ts in self._sessions.items() if now - ts > self._ttl]:
            del self._sessions[sid]

TOOLS: list[dict[str, Any]] = [
    {
        "name": "dimonich_status",
        "description": (
            "Read Dimonich orchestrator state: current model version, "
            "recent deterministic actions, config thresholds and metrics source. "
            "Read-only; never enqueues cluster actions."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "history_limit": {
                    "type": "integer",
                    "description": "Max number of recent action records (default 10)",
                    "minimum": 1,
                    "maximum": 100,
                }
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "dimonich_metrics",
        "description": (
            "Fetch current model metrics from ~/.dimonich/metrics.json or "
            "Prometheus over the SSH tunnel, and compute health score / drift severity."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "model_id": {
                    "type": "string",
                    "description": "Model id to query (default prod-model)",
                }
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "dimonich_decide",
        "description": (
            "Run one deterministic Dimonich decision cycle on current metrics "
            "without executing or enqueuing anything. Returns the action the "
            "orchestrator would take and its reason."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "model_id": {
                    "type": "string",
                    "description": "Model id to evaluate (default prod-model)",
                }
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "dimonich_run_cycle",
        "description": (
            "Execute one full Dimonich cycle: fetch metrics, decide, and "
            "(only when DIMONICH_MCP_ENABLE_ENQUEUE=1) enqueue the resulting "
            "action to Redis Stream dimonich:actions for the cluster worker. "
            "In default dry_run mode the decision is recorded locally only."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "model_id": {
                    "type": "string",
                    "description": "Model id to evaluate (default prod-model)",
                }
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "dimonich_enqueue_action",
        "description": (
            "Manually enqueue a specific Dimonich action to the cluster worker "
            "via Redis Stream. Requires DIMONICH_MCP_ENABLE_ENQUEUE=1 and an "
            "active SSH tunnel; refused otherwise."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "action_type": {
                    "type": "string",
                    "enum": ["retrain", "rollback", "arch_switch", "scale_up", "alert"],
                },
                "reason": {
                    "type": "string",
                    "description": "Operator-provided reason for the audit log",
                },
                "parameters": {
                    "type": "object",
                    "description": "Action parameters (e.g. strategy, target, factor)",
                },
            },
            "required": ["action_type"],
            "additionalProperties": False,
        },
    },
]


class DimonichBridge:
    """Stateful bridge between Kai's MCP JSON-RPC calls and DimonichAgent."""

    def __init__(self, enable_enqueue: bool = False, state_path: Optional[Path] = None):
        self.enable_enqueue = enable_enqueue
        self.state_path = state_path or Path.home() / ".dimonich" / "state.json"
        self.config = DimonichConfig(
            state_path=self.state_path,
            dry_run=not enable_enqueue,
        )
        self._source: Any = None
        self._agent: Optional[DimonichAgent] = None
        self._queue: Any = None
        # ThreadingHTTPServer обрабатывает запросы в разных потоках;
        # ленивая инициализация агента/источника и вызовы инструментов
        # сериализуются одним замком (state.json дополнительно защищён _LockedState).
        # Замок обязан быть asyncio-совместимым: все корутины моста идут в
        # одном выделенном loop-потоке, и если бы корутина брала threading.Lock
        # на время await (запрос метрик), второй конкурентный запрос заблокировал
        # бы сам loop-поток, а первый уже никогда не смог бы отпустить замок.
        self._lock = asyncio.Lock()
        # httpx.AsyncClient (HttpMetricsSource) и redis-клиент (StreamActionQueue)
        # привязаны к event loop, в котором открыли соединение: повторный запуск
        # корутины через новый asyncio.run() падает с "Event loop is closed".
        # Поэтому все корутины моста выполняются в одном выделенном loop-потоке,
        # а HTTP-обработчики забирают результат через run_coroutine_threadsafe.
        self._loop = asyncio.new_event_loop()
        self._loop_ready = threading.Event()
        self._loop_thread = threading.Thread(
            target=self._run_loop, name="dimonich-mcp-loop", daemon=True
        )
        self._loop_thread.start()
        self._loop_ready.wait(timeout=5.0)

    def _run_loop(self) -> None:
        asyncio.set_event_loop(self._loop)
        self._loop.call_soon(self._loop_ready.set)
        self._loop.run_forever()

    def call_sync(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        """Выполняет call() в выделенном loop-потоке моста (из handler-потока)."""
        if threading.current_thread() is self._loop_thread:
            raise RuntimeError("call_sync must not run inside the bridge loop")
        future = asyncio.run_coroutine_threadsafe(
            self.call(name, arguments), self._loop
        )
        return future.result()

    def close_sync(self, timeout: float = 10.0) -> None:
        """Закрывает сетевые клиенты и останавливает loop-поток моста."""
        if not self._loop_thread.is_alive():
            return
        try:
            asyncio.run_coroutine_threadsafe(self.aclose(), self._loop).result(
                timeout=timeout
            )
        finally:
            self._loop.call_soon_threadsafe(self._loop.stop)
            self._loop_thread.join(timeout=timeout)

    def _metrics_source(self) -> Any:
        if self._source is None:
            metrics_file = Path.home() / ".dimonich" / "metrics.json"
            if metrics_file.exists():
                self._source = FileMetricsSource(metrics_file)
            else:
                self._source = HttpMetricsSource("http://127.0.0.1:9090")
        return self._source

    def _get_agent(self) -> DimonichAgent:
        if self._agent is None:
            self._agent = DimonichAgent(
                self.config, self._metrics_source(), model_id="prod-model"
            )
            self._agent._load_state_locked()
            if self.enable_enqueue:
                redis_url = os.environ.get("DIMONICH_REDIS_URL")
                if redis_url:
                    from Dimonich.queue import StreamActionQueue

                    self._queue = StreamActionQueue(redis_url)
                    self._agent.attach_queue(self._queue)
        return self._agent

    async def aclose(self) -> None:
        async with self._lock:
            queue, source = self._queue, self._source
            self._queue = None
            self._source = None
            self._agent = None
        if queue is not None:
            await queue.aclose()
        if source is not None:
            await source.aclose()

    async def _metrics(self, model_id: str) -> ModelMetrics:
        return await self._metrics_source().fetch(model_id)

    async def status(self, args: dict[str, Any]) -> dict[str, Any]:
        agent = self._get_agent()
        limit = int(args.get("history_limit", 10))
        limit = max(1, min(100, limit))
        metrics_file = Path.home() / ".dimonich" / "metrics.json"
        return {
            "state_path": str(self.config.state_path),
            "state_exists": self.config.state_path.exists(),
            "metrics_source": "file" if metrics_file.exists() else "prometheus",
            "dry_run": self.config.dry_run,
            "enqueue_enabled": self.enable_enqueue,
            "redis_configured": bool(os.environ.get("DIMONICH_REDIS_URL")),
            "current_version": (
                agent.current_version.model_dump(mode="json")
                if agent.current_version
                else None
            ),
            "versions_count": len(agent.versions),
            "recent_actions": [
                a.model_dump(mode="json") for a in agent.action_history[-limit:]
            ],
            "thresholds": {
                "drift_threshold": self.config.drift_threshold,
                "health_threshold": self.config.health_threshold,
                "cost_limit_per_hour_usd": self.config.cost_limit_per_hour_usd,
                "min_action_interval_s": self.config.min_action_interval.total_seconds(),
            },
        }

    async def metrics(self, args: dict[str, Any]) -> dict[str, Any]:
        model_id = str(args.get("model_id", "prod-model"))
        m = await self._metrics(model_id)
        agent = self._get_agent()
        return {
            "model_id": m.model_id,
            "timestamp": m.timestamp.isoformat(),
            "accuracy": m.accuracy,
            "latency_p99_ms": m.latency_p99_ms,
            "cost_per_1k_usd": m.cost_per_1k_usd,
            "drift_score": m.drift_score,
            "health_score": round(m.health_score, 2),
            "is_critical": m.is_critical,
            "drift_severity": agent._assess_drift(m.drift_score).name,
        }

    async def decide(self, args: dict[str, Any]) -> dict[str, Any]:
        model_id = str(args.get("model_id", "prod-model"))
        agent = self._get_agent()
        m = await self._metrics(model_id)
        drift = agent._assess_drift(m.drift_score)
        action = agent._decide(m, drift)
        return {
            "model_id": model_id,
            "health_score": round(m.health_score, 2),
            "drift_severity": drift.name,
            "action": (
                {
                    "type": action["type"].value
                    if isinstance(action["type"], ActionType)
                    else str(action["type"]),
                    "reason": action["reason"],
                    "parameters": {
                        k: v for k, v in action.items() if k not in ("type", "reason")
                    },
                }
                if action
                else None
            ),
            "executed": False,
        }

    async def run_cycle(self, args: dict[str, Any]) -> dict[str, Any]:
        model_id = str(args.get("model_id", "prod-model"))
        agent = self._get_agent()
        m = await self._metrics(model_id)
        drift = agent._assess_drift(m.drift_score)
        action = agent._decide(m, drift)
        if action is None or not agent._can_take_action():
            return {
                "model_id": model_id,
                "health_score": round(m.health_score, 2),
                "action": None,
                "executed": False,
                "reason": "no_action" if action is None else "min_action_interval",
            }
        await agent._execute(action, m)
        rec = agent.action_history[-1] if agent.action_history else None
        return {
            "model_id": model_id,
            "health_score": round(m.health_score, 2),
            "action": (
                action["type"].value
                if isinstance(action["type"], ActionType)
                else str(action["type"])
            ),
            "reason": action["reason"],
            "success": rec.success if rec else False,
            "error": rec.error if rec else None,
            "enqueued": bool(
                self.enable_enqueue
                and self._queue is not None
                and rec
                and rec.success
            ),
            "dry_run": self.config.dry_run,
        }

    async def enqueue_action(self, args: dict[str, Any]) -> dict[str, Any]:
        if not self.enable_enqueue or self._queue is None:
            return {
                "ok": False,
                "error": (
                    "enqueue disabled: set DIMONICH_MCP_ENABLE_ENQUEUE=1 and "
                    "DIMONICH_REDIS_URL, then start termux/tunnel.sh"
                ),
            }
        kind = str(args["action_type"])
        if kind not in {a.value for a in ActionType}:
            return {"ok": False, "error": f"unknown action_type: {kind}"}
        reason = str(args.get("reason", "operator_request"))
        params = dict(args.get("parameters") or {})
        action_id = (
            f"manual-{kind}-{int(datetime.now(timezone.utc).timestamp())}-"
            f"{uuid.uuid4().hex[:8]}"
        )
        ok = await self._queue.enqueue(
            action_type=kind, payload=params, action_id=action_id
        )
        return {"ok": ok, "action_id": action_id, "action_type": kind, "reason": reason}

    async def call(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        handlers: dict[str, Callable[[dict[str, Any]], Any]] = {
            "dimonich_status": self.status,
            "dimonich_metrics": self.metrics,
            "dimonich_decide": self.decide,
            "dimonich_run_cycle": self.run_cycle,
            "dimonich_enqueue_action": self.enqueue_action,
        }
        handler = handlers.get(name)
        if handler is None:
            raise ValueError(f"Unknown tool: {name}")
        # Все корутины моста идут через один выделенный loop-поток
        # (см. call_sync), поэтому asyncio.Lock внутри агента не конфликтует
        # с разными event loop'ами. self._lock — asyncio.Lock: он уступает
        # управление другим запросам при ожидании и не блокирует loop-поток.
        async with self._lock:
            return await handler(arguments)


def _jsonrpc_result(req_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


def _jsonrpc_error(req_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": code, "message": message}}


def handle_rpc(
    bridge: DimonichBridge, payload: dict[str, Any]
) -> Optional[dict[str, Any]]:
    """Handle one JSON-RPC message. Returns None for notifications."""
    method = payload.get("method")
    req_id = payload.get("id")
    params = payload.get("params") or {}

    if method == "initialize":
        return _jsonrpc_result(
            req_id,
            {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": SERVER_INFO,
            },
        )
    if method in ("notifications/initialized", "notifications/cancelled"):
        return None
    if method == "ping":
        return _jsonrpc_result(req_id, {})
    if method == "tools/list":
        return _jsonrpc_result(req_id, {"tools": TOOLS})
    if method == "tools/call":
        name = params.get("name")
        arguments = params.get("arguments") or {}
        if not isinstance(arguments, dict):
            return _jsonrpc_error(req_id, -32602, "arguments must be an object")
        try:
            data = bridge.call_sync(str(name), arguments)
            return _jsonrpc_result(
                req_id,
                {
                    "content": [
                        {
                            "type": "text",
                            "text": json.dumps(data, ensure_ascii=False, indent=2),
                        }
                    ],
                    "isError": False,
                },
            )
        except Exception as exc:
            log.exception("tool_call_failed name=%s", name)
            return _jsonrpc_result(
                req_id,
                {
                    "content": [{"type": "text", "text": f"Dimonich error: {exc}"}],
                    "isError": True,
                },
            )
    return _jsonrpc_error(req_id, -32601, f"Method not found: {method}")


def make_handler(
    bridge: DimonichBridge, token: Optional[str] = None
) -> type[BaseHTTPRequestHandler]:
    sessions = SessionStore()

    class DimonichMcpHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: Any) -> None:
            log.info("%s - %s", self.address_string(), fmt % args)

        # -- request gates (общие с neuroagent_mcp) -------------------------

        def _bound_is_loopback(self) -> bool:
            bound = (self.server.server_address[0] or "").lower()
            return bound.startswith("127.") or bound in LOOPBACK_HOSTS

        def _host_name(self) -> Optional[str]:
            value = self.headers.get("Host", "").strip().lower()
            if not value:
                return None
            if value.startswith("["):  # bracketed IPv6: [::1]:8765
                return value[1:].split("]", 1)[0]
            if value.count(":") == 1:
                value = value.rsplit(":", 1)[0]
            return value

        def _pass_gates(self) -> bool:
            """Host/Origin anti-rebinding + bearer auth. Sends the rejection."""
            host_name = self._host_name()
            if host_name is None:
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"missing Host header"}')
                return False
            if self._bound_is_loopback() and host_name not in LOOPBACK_HOSTS:
                # DNS rebinding: чужой домен, резолвящийся на 127.0.0.1, всё равно
                # отправляет свой Host — на loopback-бине такой запрос невалиден.
                log.warning("rejected Host header: %s", host_name)
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"Host must be loopback"}')
                return False
            origin = (self.headers.get("Origin") or "").strip()
            if origin and token is None and self._bound_is_loopback():
                origin_host = urlparse(origin).hostname or ""
                if origin_host not in LOOPBACK_HOSTS:
                    log.warning("rejected Origin header: %s", origin)
                    self._send(HTTPStatus.FORBIDDEN, b'{"error":"origin not allowed"}')
                    return False
            if token:
                auth = self.headers.get("Authorization", "")
                supplied = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
                if not supplied or not hmac.compare_digest(supplied, token):
                    self._send(HTTPStatus.UNAUTHORIZED, b'{"error":"unauthorized"}')
                    return False
            return True

        def _send(
            self,
            status: HTTPStatus,
            body: bytes,
            content_type: str = "application/json",
            extra_headers: Optional[dict[str, str]] = None,
        ) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            for key, value in (extra_headers or {}).items():
                self.send_header(key, value)
            self.end_headers()
            self.wfile.write(body)

        def _session_header(self) -> Optional[str]:
            value = self.headers.get("Mcp-Session-Id")
            return value.strip() if value and value.strip() else None

        def _reject_unknown_session(self, sid: str) -> None:
            log.warning("unknown_session id=%s", sid)
            body = json.dumps(
                _jsonrpc_error(None, -32600, f"Unknown session: {sid}")
            ).encode("utf-8")
            self._send(HTTPStatus.NOT_FOUND, body)

        def do_POST(self) -> None:
            if self.path.split("?", 1)[0] not in ("/mcp", "/"):
                self._send(HTTPStatus.NOT_FOUND, b'{"error":"not found"}')
                return
            if not self._pass_gates():
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"invalid Content-Length"}')
                return
            if length <= 0 or length > 1_000_000:
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"invalid body length"}')
                return
            raw = self.rfile.read(length)
            try:
                payload = json.loads(raw.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"invalid json"}')
                return

            messages = payload if isinstance(payload, list) else [payload]
            if not all(isinstance(m, dict) for m in messages):
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"invalid json-rpc"}')
                return

            # Сессия: Kai присылает Mcp-Session-Id после initialize.
            # Клиент без сессии (stateless-режим) продолжает работать как раньше.
            sid = self._session_header()
            if sid is not None and not sessions.touch(sid):
                self._reject_unknown_session(sid)
                return

            is_initialize = any(m.get("method") == "initialize" for m in messages)
            extra: dict[str, str] = {}
            if is_initialize:
                sid = sessions.create()
                extra["Mcp-Session-Id"] = sid
                log.info("session_created id=%s", sid)

            results = [
                r for r in (handle_rpc(bridge, m) for m in messages) if r is not None
            ]
            if not results:
                self.send_response(HTTPStatus.ACCEPTED)
                self.send_header("Content-Length", "0")
                for key, value in extra.items():
                    self.send_header(key, value)
                self.end_headers()
                return
            body = json.dumps(
                results[0] if len(results) == 1 else results, ensure_ascii=False
            ).encode("utf-8")
            self._send(HTTPStatus.OK, body, extra_headers=extra)

        def do_DELETE(self) -> None:
            # Клиент может завершить сессию явно (MCP Streamable HTTP).
            if self.path.split("?", 1)[0] not in ("/mcp", "/"):
                self._send(HTTPStatus.NOT_FOUND, b'{"error":"not found"}')
                return
            if not self._pass_gates():
                return
            sid = self._session_header()
            if sid is None:
                self._send(HTTPStatus.BAD_REQUEST, b'{"error":"missing session id"}')
                return
            if not sessions.delete(sid):
                self._reject_unknown_session(sid)
                return
            log.info("session_closed id=%s", sid)
            self._send(HTTPStatus.OK, b'{"ok":true}')

        def do_GET(self) -> None:
            # Kai uses POST only; a minimal health endpoint helps debugging.
            # /health отвечает без токена (его не знает лаунчер), но Host-гейт
            # действует и здесь.
            if self.path.split("?", 1)[0] == "/health":
                if self._bound_is_loopback() and self._host_name() not in LOOPBACK_HOSTS:
                    self._send(HTTPStatus.BAD_REQUEST, b'{"error":"Host must be loopback"}')
                    return
                self._send(
                    HTTPStatus.OK,
                    json.dumps(
                        {"status": "ok", "server": SERVER_INFO["name"]}
                    ).encode(),
                )
            else:
                self._send(HTTPStatus.METHOD_NOT_ALLOWED, b'{"error":"use POST /mcp"}')

    return DimonichMcpHandler


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Dimonich MCP server for Kai 9000")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--enable-enqueue", action="store_true")
    parser.add_argument(
        "--token",
        default=None,
        help="bearer token (env DIMONICH_MCP_TOKEN); required for non-loopback binds",
    )
    args = parser.parse_args(argv)

    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
    )
    enable = args.enable_enqueue or os.environ.get("DIMONICH_MCP_ENABLE_ENQUEUE") == "1"
    token = (args.token or os.environ.get(ENV_TOKEN) or "").strip() or None
    bound_loopback = args.host.startswith("127.") or args.host in LOOPBACK_HOSTS
    if not bound_loopback and not token:
        parser.error(
            f"--host {args.host!r} exposes the bridge beyond loopback; other apps and "
            "anyone on the network could drive it. Set DIMONICH_MCP_TOKEN (or --token) "
            "first; loopback binds (127.0.0.1) do not need a token."
        )
    bridge = DimonichBridge(enable_enqueue=enable)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(bridge, token))
    log.info(
        "dimonich_mcp listening on http://%s:%d/mcp (enqueue=%s, auth=%s)",
        args.host,
        args.port,
        enable,
        "bearer" if token else "none",
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        bridge.close_sync()
    return 0


if __name__ == "__main__":
    sys.exit(main())
