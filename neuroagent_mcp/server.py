"""Streamable-HTTP MCP bridge for NeuroAgent inside Kai 9000 (Kai is the host).

This process exposes NeuroAgent's own on-device-style functionality —
status, shell, memory, tasks — to the Kai 9000 chat shell
(SimonSchubert/Kai, Apache-2.0) over the same Streamable-HTTP contract
used by ``dimonich_mcp``:

* ``initialize`` / ``notifications/initialized`` / ``ping`` / ``tools/list``
  / ``tools/call`` (JSON-RPC 2.0, protocol ``2024-11-05``);
* session via ``Mcp-Session-Id`` header (TTL on inactivity);
* batch arrays, stateless mode when no header is sent;
* ``GET /health`` for debuggers and the Termux launcher;
* ``DELETE /mcp`` closes a session.

Stdlib-only on purpose: the bridge must start in Termux/Kai sandbox with
nothing installed beyond Python. It does NOT import the GPLv3 Dimonich
package, so Kai (Apache-2.0) and NeuroAgent (GPL-3.0) stay separate
processes linked over HTTP, exactly like ``dimonich_mcp`` links Dimonich.

Safety model (mirrors the Android app's permission gates):

* loopback (``127.0.0.1``) by default; while unauthenticated the
  ``Host``/``Origin`` headers are validated so a browser cannot reach
  the bridge through DNS rebinding;
* ``NEUROAGENT_MCP_TOKEN`` (or ``--token``) enables bearer auth
  (``Authorization: Bearer …`` — the header the Kai MCP client already
  sends); binding to a non-loopback address is refused until a token
  is set, because other apps on the device can reach loopback too;
* execution (``neuroagent_run_task`` / ``neuroagent_shell``) is disabled
  unless ``NEUROAGENT_MCP_ENABLE_EXEC=1`` (or ``--enable-exec``) — the
  refused payload is the honest dry-run shape, not an error;
* memory writes go to ``~/.neuroagent/memory.json`` (override with
  ``NEUROAGENT_MCP_STATE_DIR``), atomic replace under a thread lock plus
  an advisory cross-process file lock (fcntl where available);
* every successful and failed tool call is appended to
  ``~/.neuroagent/audit.log.jsonl`` (bounded; never arguments or output);
* secrets (API keys) are never read here and never echoed back.

The Android app itself (``com.neuroagent``) keeps its own gates
(``perm.allowShell`` etc. in ``SettingsStore``) and its own MCP *client*
(``McpManager``) for connecting to other servers; this bridge is the
server side so Kai can drive NeuroAgent functionality from its chat.
"""

from __future__ import annotations

import argparse
import hmac
import json
import logging
import os
import subprocess
import sys
import threading
import time
import uuid
from contextlib import contextmanager
from datetime import datetime, timezone
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Optional
from urllib.parse import urlparse

try:  # POSIX (Termux/Linux); absent on Windows, where the lock is a no-op
    import fcntl
except ImportError:  # pragma: no cover - Windows dev boxes
    fcntl = None

log = logging.getLogger("neuroagent.mcp")

PROTOCOL_VERSION = "2024-11-05"
# The bridge implements the shared core of both versions; respond with the
# version the client asked for when it is one of these.
SUPPORTED_PROTOCOL_VERSIONS = ("2024-11-05", "2025-03-26")
SERVER_INFO = {"name": "neuroagent-mcp", "version": "1.1.0"}
SESSION_TTL_SECONDS = 3600

ENV_EXEC = "NEUROAGENT_MCP_ENABLE_EXEC"
ENV_STATE_DIR = "NEUROAGENT_MCP_STATE_DIR"
ENV_TOKEN = "NEUROAGENT_MCP_TOKEN"
DEFAULT_PORT = 8766  # dimonich_mcp owns 8765; keep both bridges coexisting

LOOPBACK_HOSTS = {"localhost", "127.0.0.1", "::1", "ip6-localhost", "ip6-loopback"}

MEMORY_SAVE_MAX_CHARS = 4000
MEMORY_SEARCH_MAX_KEY_CHARS = 200
SHELL_COMMAND_MAX_CHARS = 2000
SHELL_OUTPUT_MAX_CHARS = 12000
SHELL_TIMEOUT_SECONDS = 60
AUDIT_LOG_MAX_BYTES = 256 * 1024


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def state_dir() -> Path:
    """State directory: ``NEUROAGENT_MCP_STATE_DIR`` or ``~/.neuroagent``."""
    override = os.environ.get(ENV_STATE_DIR)
    if override:
        return Path(override).expanduser()
    return Path.home() / ".neuroagent"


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
        "name": "neuroagent_status",
        "description": (
            "Report NeuroAgent bridge state: bridge version, gates "
            "(exec enabled?), state files, memory count, recent audit calls. "
            "Read-only; never runs commands and never returns secrets."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "history_limit": {
                    "type": "integer",
                    "description": "Max recent audit records to include (default 10)",
                    "minimum": 1,
                    "maximum": 100,
                }
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "neuroagent_memory_save",
        "description": (
            "Save a note/tag to NeuroAgent memory (~/.neuroagent/memory.json). "
            "Memory writes are always allowed (no exec gate); content is bounded."
        ),
        "inputSchema": {
            "type": "object",
            "required": ["content"],
            "properties": {
                "content": {
                    "type": "string",
                    "description": "Text to remember (max 4000 chars)",
                },
                "tags": {
                    "type": "array",
                    "items": {"type": "string"},
                    "description": "Optional tags for later search",
                },
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "neuroagent_memory_search",
        "description": (
            "Search NeuroAgent memory by substring over content/tags. "
            "Empty query lists the most recent entries."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string", "description": "Substring to find (default: recent)"},
                "limit": {
                    "type": "integer",
                    "description": "Max results (default 10)",
                    "minimum": 1,
                    "maximum": 100,
                },
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "neuroagent_run_task",
        "description": (
            "Request a task for the NeuroAgent agent. In dry-run (default) "
            "the request is only recorded (audit + task inbox file); with "
            "NEUROAGENT_MCP_ENABLE_EXEC=1 the command is executed via the "
            "local shell and its bounded output is returned. On-device "
            "Android actions (screen read, taps, Shizuku) stay inside the "
            "com.neuroagent app — this bridge never fakes them."
        ),
        "inputSchema": {
            "type": "object",
            "required": ["task"],
            "properties": {
                "task": {"type": "string", "description": "Task text / command to run"},
                "timeout_seconds": {
                    "type": "integer",
                    "description": "Timeout for exec mode (default 60, max 300)",
                    "minimum": 1,
                    "maximum": 300,
                },
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "neuroagent_shell",
        "description": (
            "Run a shell command. Refused in dry-run (default): enable with "
            "NEUROAGENT_MCP_ENABLE_EXEC=1. Output is bounded and audited."
        ),
        "inputSchema": {
            "type": "object",
            "required": ["command"],
            "properties": {
                "command": {"type": "string", "description": "Command line (max 2000 chars)"},
                "timeout_seconds": {
                    "type": "integer",
                    "description": "Timeout in seconds (default 60, max 300)",
                    "minimum": 1,
                    "maximum": 300,
                },
            },
            "additionalProperties": False,
        },
    },
]


class MemoryStore:
    """Simple JSON memory file with atomic replace + thread lock.

    The HTTP server and the stdio shim are separate processes sharing the same
    file, so a save reloads under an advisory ``flock`` first: without it the
    last writer would replace the whole list and silently drop the other
    process's entries.
    """

    def __init__(self, path: Path) -> None:
        self._path = path
        self._lock = threading.Lock()
        self._items: list[dict[str, Any]] = self._load()

    @contextmanager
    def _file_lock(self):
        if fcntl is None:  # pragma: no cover - Windows: best effort
            yield
            return
        try:
            fh = self._path.with_name(self._path.name + ".lock").open("a+")
        except OSError:
            yield
            return
        try:
            fcntl.flock(fh, fcntl.LOCK_EX)
            yield
        finally:
            try:
                fcntl.flock(fh, fcntl.LOCK_UN)
            finally:
                fh.close()

    def _load(self) -> list[dict[str, Any]]:
        try:
            raw = json.loads(self._path.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                return [i for i in raw if isinstance(i, dict) and "content" in i]
        except (OSError, ValueError):
            pass
        return []

    def _persist(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._path.with_name(self._path.name + ".tmp")
        tmp.write_text(
            json.dumps(self._items, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        tmp.replace(self._path)

    def save(self, content: str, tags: list[str]) -> dict[str, Any]:
        item = {
            "id": uuid.uuid4().hex[:12],
            "content": content,
            "tags": tags,
            "created_at": _now_iso(),
        }
        with self._lock, self._file_lock():
            # Merge with whatever another bridge process saved meanwhile.
            self._items = self._load() + [item]
            self._persist()
        return item

    def search(self, query: str, limit: int) -> list[dict[str, Any]]:
        needle = query.strip().lower()
        with self._lock:
            items = list(self._items)
        if not needle:
            return items[-limit:]
        out = []
        for item in items:
            hay = f"{item.get('content','')} {' '.join(item.get('tags') or [])}".lower()
            if needle in hay:
                out.append(item)
        return out[-limit:]

    def __len__(self) -> int:
        with self._lock:
            return len(self._items)


class AuditLog:
    """Append-only JSONL audit (bounded by truncation to the tail)."""

    def __init__(self, path: Path) -> None:
        self._path = path
        self._lock = threading.Lock()
        self._recent: list[dict[str, Any]] = []
        self._load_recent()

    def _load_recent(self, keep: int = 100) -> None:
        try:
            lines = self._path.read_text(encoding="utf-8").splitlines()[-keep:]
            self._recent = [json.loads(l) for l in lines if l.strip()]
        except (OSError, ValueError):
            self._recent = []

    def record(self, entry: dict[str, Any]) -> None:
        entry = {"ts": _now_iso(), **entry}
        with self._lock:
            self._recent.append(entry)
            self._recent = self._recent[-100:]
            try:
                self._path.parent.mkdir(parents=True, exist_ok=True)
                if self._path.exists() and self._path.stat().st_size > AUDIT_LOG_MAX_BYTES:
                    tail = self._path.read_text(encoding="utf-8").splitlines()[
                        -500:
                    ]
                    self._path.write_text("\n".join(tail) + "\n", encoding="utf-8")
                with self._path.open("a", encoding="utf-8") as fh:
                    fh.write(json.dumps(entry, ensure_ascii=False) + "\n")
            except OSError:
                log.exception("audit write failed")

    def recent(self, limit: int) -> list[dict[str, Any]]:
        with self._lock:
            return list(self._recent[-limit:])


def _clip(text: str, limit: int) -> str:
    if len(text) <= limit:
        return text
    return text[:limit] + f"\n…[truncated {len(text) - limit} chars]"


def _as_text(data: Any) -> str:
    """Partial pipe output on timeout arrives as bytes on POSIX but as str
    on Windows (CPython collects it via communicate() there); decode both."""
    if data is None:
        return ""
    if isinstance(data, bytes):
        return data.decode("utf-8", "replace")
    return str(data)


def _require_str(arguments: dict[str, Any], key: str, *, max_chars: int) -> str:
    value = arguments.get(key)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"'{key}' is required and must be a non-empty string")
    if len(value) > max_chars:
        raise ValueError(f"'{key}' exceeds {max_chars} chars")
    return value


def _optional_int(
    arguments: dict[str, Any], key: str, default: int, *, minimum: int, maximum: int
) -> int:
    value = arguments.get(key, default)
    if isinstance(value, bool) or not isinstance(value, int):
        raise ValueError(f"'{key}' must be an integer")
    return max(minimum, min(maximum, value))


class NeuroAgentBridge:
    """Synchronous bridge: dispatches MCP tools to NeuroAgent functionality."""

    def __init__(
        self,
        *,
        enable_exec: bool = False,
        state: Optional[Path] = None,
    ) -> None:
        self.enable_exec = enable_exec
        self.state_dir = state or state_dir()
        self.memory = MemoryStore(self.state_dir / "memory.json")
        self.audit = AuditLog(self.state_dir / "audit.log.jsonl")
        self._handlers: dict[str, Callable[[dict[str, Any]], dict[str, Any]]] = {
            "neuroagent_status": self._tool_status,
            "neuroagent_memory_save": self._tool_memory_save,
            "neuroagent_memory_search": self._tool_memory_search,
            "neuroagent_run_task": self._tool_run_task,
            "neuroagent_shell": self._tool_shell,
        }

    # -- dispatch ---------------------------------------------------------

    def call_sync(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        handler = self._handlers.get(name)
        if handler is None:
            self.audit.record({"tool": name, "ok": False, "error": "unknown_tool"})
            raise ValueError(f"Unknown tool: {name}")
        try:
            result = handler(arguments)
        except Exception:
            # Failed calls belong in the audit too; never record arguments or
            # command text — they may carry secrets.
            self.audit.record({"tool": name, "ok": False, "error": "failed"})
            raise
        self.audit.record({"tool": name, "ok": True})
        return result

    def close_sync(self) -> None:
        """No persistent connections to close (kept for symmetry with dimonich_mcp)."""

    # -- tools ------------------------------------------------------------

    def _tool_status(self, arguments: dict[str, Any]) -> dict[str, Any]:
        limit = _optional_int(arguments, "history_limit", 10, minimum=1, maximum=100)
        return {
            "server": SERVER_INFO,
            "protocolVersion": PROTOCOL_VERSION,
            "host": "Kai 9000 (SimonSchubert/Kai) via Streamable HTTP MCP",
            "mode": "exec" if self.enable_exec else "dry_run",
            "exec_enabled": self.enable_exec,
            "gates": {
                "shell": self.enable_exec,
                "run_task": self.enable_exec,
                "memory_write": True,
                "memory_read": True,
            },
            "state_dir": str(self.state_dir),
            "memory_count": len(self.memory),
            "tools": [t["name"] for t in TOOLS],
            "recent_audit": self.audit.recent(limit),
            "hint": (
                "dry-run: нейроагент только записывает задачи; "
                "выполнение включите NEUROAGENT_MCP_ENABLE_EXEC=1"
                if not self.enable_exec
                else "exec включён: команды выполняются локально, вывод ограничен"
            ),
        }

    def _tool_memory_save(self, arguments: dict[str, Any]) -> dict[str, Any]:
        content = _require_str(arguments, "content", max_chars=MEMORY_SAVE_MAX_CHARS)
        tags_raw = arguments.get("tags") or []
        if not isinstance(tags_raw, list) or not all(
            isinstance(t, str) for t in tags_raw
        ):
            raise ValueError("'tags' must be an array of strings")
        item = self.memory.save(content.strip(), [t.strip() for t in tags_raw if t.strip()])
        return {"saved": True, "memory": item, "memory_count": len(self.memory)}

    def _tool_memory_search(self, arguments: dict[str, Any]) -> dict[str, Any]:
        query = arguments.get("query", "")
        if not isinstance(query, str):
            raise ValueError("'query' must be a string")
        if len(query) > MEMORY_SEARCH_MAX_KEY_CHARS:
            raise ValueError(f"'query' exceeds {MEMORY_SEARCH_MAX_KEY_CHARS} chars")
        limit = _optional_int(arguments, "limit", 10, minimum=1, maximum=100)
        results = self.memory.search(query, limit)
        return {"count": len(results), "results": results}

    def _dry_run_refusal(self, *, tool: str, payload: str) -> dict[str, Any]:
        return {
            "executed": False,
            "mode": "dry_run",
            "tool": tool,
            "request": payload,
            "hint": (
                "exec отключён. Для выполнения запустите мост с "
                "NEUROAGENT_MCP_ENABLE_EXEC=1 (или --enable-exec)."
            ),
        }

    def _run_command(self, command: str, timeout: int) -> dict[str, Any]:
        try:
            proc = subprocess.run(
                command,
                shell=True,
                capture_output=True,
                text=True,
                timeout=timeout,
                check=False,
            )
            return {
                "executed": True,
                "exit_code": proc.returncode,
                "stdout": _clip(proc.stdout or "", SHELL_OUTPUT_MAX_CHARS),
                "stderr": _clip(proc.stderr or "", SHELL_OUTPUT_MAX_CHARS),
                "timed_out": False,
            }
        except subprocess.TimeoutExpired as exc:
            return {
                "executed": True,
                "exit_code": None,
                "stdout": _clip(_as_text(exc.stdout), SHELL_OUTPUT_MAX_CHARS),
                "stderr": _clip(_as_text(exc.stderr), SHELL_OUTPUT_MAX_CHARS),
                "timed_out": True,
            }

    def _tool_run_task(self, arguments: dict[str, Any]) -> dict[str, Any]:
        task = _require_str(arguments, "task", max_chars=SHELL_COMMAND_MAX_CHARS)
        timeout = _optional_int(
            arguments, "timeout_seconds", SHELL_TIMEOUT_SECONDS, minimum=1, maximum=300
        )
        if not self.enable_exec:
            # Записать в inbox честно, но ничего не выполнять.
            inbox = self.state_dir / "task-inbox.jsonl"
            try:
                self.state_dir.mkdir(parents=True, exist_ok=True)
                with inbox.open("a", encoding="utf-8") as fh:
                    fh.write(json.dumps({"ts": _now_iso(), "task": task}, ensure_ascii=False) + "\n")
            except OSError:
                log.exception("task inbox write failed")
            return self._dry_run_refusal(tool="neuroagent_run_task", payload=task)
        return {"task": task, **self._run_command(task, timeout)}

    def _tool_shell(self, arguments: dict[str, Any]) -> dict[str, Any]:
        command = _require_str(arguments, "command", max_chars=SHELL_COMMAND_MAX_CHARS)
        timeout = _optional_int(
            arguments, "timeout_seconds", SHELL_TIMEOUT_SECONDS, minimum=1, maximum=300
        )
        if not self.enable_exec:
            return self._dry_run_refusal(tool="neuroagent_shell", payload=command)
        return {"command": command, **self._run_command(command, timeout)}


def _jsonrpc_result(req_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


def _jsonrpc_error(req_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": code, "message": message}}


def handle_rpc(
    bridge: NeuroAgentBridge, payload: dict[str, Any]
) -> Optional[dict[str, Any]]:
    """Handle one JSON-RPC message. Returns None for notifications."""
    method = payload.get("method")
    req_id = payload.get("id")
    params = payload.get("params") or {}

    if method == "initialize":
        requested = str(params.get("protocolVersion") or "")
        negotiated = (
            requested
            if requested in SUPPORTED_PROTOCOL_VERSIONS
            else PROTOCOL_VERSION
        )
        return _jsonrpc_result(
            req_id,
            {
                "protocolVersion": negotiated,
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
                    "content": [{"type": "text", "text": f"NeuroAgent error: {exc}"}],
                    "isError": True,
                },
            )
    return _jsonrpc_error(req_id, -32601, f"Method not found: {method}")


def make_handler(
    bridge: NeuroAgentBridge, token: Optional[str] = None
) -> type[BaseHTTPRequestHandler]:
    sessions = SessionStore()

    class NeuroAgentMcpHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: Any) -> None:
            log.info("%s - %s", self.address_string(), fmt % args)

        # -- request gates ------------------------------------------------

        def _bound_host(self) -> str:
            return (self.server.server_address[0] or "").lower()

        def _bound_is_loopback(self) -> bool:
            bound = self._bound_host()
            return bound.startswith("127.") or bound in LOOPBACK_HOSTS

        def _host_name(self) -> Optional[str]:
            value = self.headers.get("Host", "").strip().lower()
            if not value:
                return None
            if value.startswith("["):  # bracketed IPv6: [::1]:8766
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
                # DNS rebinding: an attacker's domain resolving to 127.0.0.1
                # still sends its own Host header, so loopback binds must
                # reject it outright.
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
            # /health answers without the bearer token (the Termux launcher
            # does not know it), but the Host gate still applies to GET.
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

    return NeuroAgentMcpHandler


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="NeuroAgent MCP server for Kai 9000")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--state-dir", default=None)
    parser.add_argument("--enable-exec", action="store_true")
    parser.add_argument(
        "--token",
        default=None,
        help="bearer token (env NEUROAGENT_MCP_TOKEN); required for non-loopback binds",
    )
    args = parser.parse_args(argv)

    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
    )
    enable = args.enable_exec or os.environ.get(ENV_EXEC) == "1"
    token = (args.token or os.environ.get(ENV_TOKEN) or "").strip() or None
    bound_loopback = args.host.startswith("127.") or args.host in LOOPBACK_HOSTS
    if not bound_loopback and not token:
        parser.error(
            f"--host {args.host!r} exposes the bridge beyond loopback; other apps and "
            "anyone on the network could drive it. Set NEUROAGENT_MCP_TOKEN (or --token) "
            "first; loopback binds (127.0.0.1) do not need a token."
        )
    bridge = NeuroAgentBridge(
        enable_exec=enable,
        state=Path(args.state_dir).expanduser() if args.state_dir else None,
    )
    server = ThreadingHTTPServer((args.host, args.port), make_handler(bridge, token))
    log.info(
        "neuroagent_mcp listening on http://%s:%d/mcp (exec=%s, auth=%s, state=%s)",
        args.host,
        args.port,
        enable,
        "bearer" if token else "none",
        bridge.state_dir,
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
