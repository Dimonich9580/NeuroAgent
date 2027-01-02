"""HTTP-смоук MCP-моста NeuroAgent: поднимает сервер на эфемерном порту и
проходит ровно тот путь, которым ходит Kai (McpClient.kt): initialize →
notifications/initialized → tools/list → tools/call, плюс сессионный режим
(Mcp-Session-Id), batch, DELETE и stateless-режим.

Запуск из корня репозитория:
    python -m neuroagent_mcp.smoke_http
"""

from __future__ import annotations

import json
import tempfile
import threading
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path
from typing import Any

from neuroagent_mcp.server import PROTOCOL_VERSION, NeuroAgentBridge, make_handler

TIMEOUT = 10.0


def _post_session(
    url: str, payload: Any, session_id: str | None = None
) -> tuple[int, Any, str | None]:
    """POST с поддержкой Mcp-Session-Id; возвращает (status, body, session_id)."""
    body = json.dumps(payload).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
    }
    if session_id is not None:
        headers["Mcp-Session-Id"] = session_id
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            raw = resp.read()
            return (
                resp.status,
                (json.loads(raw) if raw else None),
                resp.headers.get("Mcp-Session-Id"),
            )
    except urllib.error.HTTPError as exc:
        raw = exc.read()
        return (
            exc.code,
            (json.loads(raw) if raw else None),
            exc.headers.get("Mcp-Session-Id"),
        )


def _delete(url: str, session_id: str) -> tuple[int, Any]:
    req = urllib.request.Request(
        url, headers={"Mcp-Session-Id": session_id}, method="DELETE"
    )
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            raw = resp.read()
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as exc:
        raw = exc.read()
        return exc.code, (json.loads(raw) if raw else None)


def _get(url: str) -> tuple[int, Any]:
    with urllib.request.urlopen(url, timeout=TIMEOUT) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


def main() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        state = Path(tmp) / "state"
        bridge = NeuroAgentBridge(enable_exec=False, state=state)
        server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(bridge))
        port = server.server_address[1]
        base = f"http://127.0.0.1:{port}"
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            status, health = _get(f"{base}/health")
            assert status == 200, status
            assert health == {"status": "ok", "server": "neuroagent-mcp"}, health
            print("health:", health)

            status, init, sid = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "method": "initialize",
                    "params": {
                        "protocolVersion": PROTOCOL_VERSION,
                        "capabilities": {},
                        "clientInfo": {"name": "Kai 9000", "version": "1.0"},
                    },
                },
            )
            assert status == 200, status
            assert init["result"]["protocolVersion"] == PROTOCOL_VERSION, init
            assert init["result"]["serverInfo"]["name"] == "neuroagent-mcp", init
            assert sid, "initialize must return Mcp-Session-Id"
            print("initialize:", init["result"]["protocolVersion"], "session:", sid[:8] + "…")

            status, note, _ = _post_session(
                f"{base}/mcp",
                {"jsonrpc": "2.0", "method": "notifications/initialized"},
                session_id=sid,
            )
            assert status == 202, status
            assert note is None, note
            print("notifications/initialized: 202")

            status, listed, _ = _post_session(
                f"{base}/mcp",
                {"jsonrpc": "2.0", "id": 2, "method": "tools/list"},
                session_id=sid,
            )
            assert status == 200, status
            names = [t["name"] for t in listed["result"]["tools"]]
            assert len(names) == 5, names
            print("tools:", ", ".join(names))

            status, called, _ = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 3,
                    "method": "tools/call",
                    "params": {"name": "neuroagent_status", "arguments": {}},
                },
                session_id=sid,
            )
            assert status == 200, status
            result = called["result"]
            assert result["isError"] is False, result
            data = json.loads(result["content"][0]["text"])
            assert data["mode"] == "dry_run", data
            assert data["exec_enabled"] is False, data
            print("neuroagent_status: dry_run=True exec=False")

            status, saved, _ = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 4,
                    "method": "tools/call",
                    "params": {
                        "name": "neuroagent_memory_save",
                        "arguments": {"content": "remember kai", "tags": ["kai"]},
                    },
                },
                session_id=sid,
            )
            assert status == 200, status
            assert json.loads(saved["result"]["content"][0]["text"])["saved"] is True
            print("memory save: ok")

            status, refused, _ = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 5,
                    "method": "tools/call",
                    "params": {
                        "name": "neuroagent_shell",
                        "arguments": {"command": "echo hi"},
                    },
                },
                session_id=sid,
            )
            assert status == 200, status
            payload = json.loads(refused["result"]["content"][0]["text"])
            assert payload["executed"] is False and payload["mode"] == "dry_run", payload
            print("shell refused in dry-run: ok")

            status, unknown, _ = _post_session(
                f"{base}/mcp",
                {"jsonrpc": "2.0", "id": 6, "method": "nope"},
                session_id=sid,
            )
            assert status == 200, status
            assert unknown["error"]["code"] == -32601, unknown
            print("unknown method: -32601")

            status, batch, _ = _post_session(
                f"{base}/mcp",
                [
                    {"jsonrpc": "2.0", "id": 7, "method": "tools/list"},
                    {"jsonrpc": "2.0", "id": 8, "method": "ping"},
                ],
                session_id=sid,
            )
            assert status == 200, status
            assert isinstance(batch, list) and len(batch) == 2, batch
            assert batch[0]["id"] == 7 and "tools" in batch[0]["result"], batch[0]
            assert batch[1]["result"] == {}, batch[1]
            print("batch: 2 responses")

            status, _, _ = _post_session(
                f"{base}/mcp",
                {"jsonrpc": "2.0", "id": 9, "method": "ping"},
                session_id="deadbeefdeadbeefdeadbeefdeadbeef",
            )
            assert status == 404, status
            print("unknown session: 404")

            status, closed = _delete(f"{base}/mcp", sid)
            assert status == 200, (status, closed)
            status, _, _ = _post_session(
                f"{base}/mcp",
                {"jsonrpc": "2.0", "id": 10, "method": "ping"},
                session_id=sid,
            )
            assert status == 404, status
            print("session DELETE: 200, then 404")

            status, ping, _ = _post_session(
                f"{base}/mcp", {"jsonrpc": "2.0", "id": 11, "method": "ping"}
            )
            assert status == 200 and ping["result"] == {}, (status, ping)
            print("stateless ping: 200")

            # negotiate the 2025-03-26 Streamable HTTP version when asked
            status, init25, _ = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 12,
                    "method": "initialize",
                    "params": {"protocolVersion": "2025-03-26", "capabilities": {}, "clientInfo": {"name": "cli", "version": "0"}},
                },
            )
            assert status == 200 and init25["result"]["protocolVersion"] == "2025-03-26", init25
            status, init_bad, _ = _post_session(
                f"{base}/mcp",
                {
                    "jsonrpc": "2.0",
                    "id": 13,
                    "method": "initialize",
                    "params": {"protocolVersion": "1999-01-01", "capabilities": {}, "clientInfo": {"name": "cli", "version": "0"}},
                },
            )
            assert init_bad["result"]["protocolVersion"] == PROTOCOL_VERSION, init_bad
            print("protocol negotiation: 2025-03-26 accepted, unknown ->", PROTOCOL_VERSION)

            # --- security gates: bearer token + Host/Origin validation ---
            token_bridge = NeuroAgentBridge(enable_exec=False, state=state)
            token_server = ThreadingHTTPServer(
                ("127.0.0.1", 0), make_handler(token_bridge, token="s3cret")
            )
            tbase = f"http://127.0.0.1:{token_server.server_address[1]}"
            tthread = threading.Thread(target=token_server.serve_forever, daemon=True)
            tthread.start()
            try:
                ping_bytes = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "ping"}).encode()
                plain_headers = {"Content-Type": "application/json", "Accept": "application/json"}

                def raw_post(url: str, headers: dict[str, str]) -> int:
                    req = urllib.request.Request(url, data=ping_bytes, headers=headers, method="POST")
                    try:
                        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
                            return resp.status
                    except urllib.error.HTTPError as exc:
                        return exc.code

                assert raw_post(f"{tbase}/mcp", plain_headers) == 401, "missing token must be 401"
                assert raw_post(f"{tbase}/mcp", {**plain_headers, "Authorization": "Bearer wrong"}) == 401
                assert raw_post(f"{tbase}/mcp", {**plain_headers, "Authorization": "Bearer s3cret"}) == 200
                print("bearer token: 401/401/200")

                # Host spoofing (DNS rebinding) must fail even with a valid token
                assert raw_post(
                    f"{tbase}/mcp",
                    {**plain_headers, "Authorization": "Bearer s3cret", "Host": "evil.example"},
                ) == 400
                # …and without auth mode too
                assert raw_post(f"{base}/mcp", {**plain_headers, "Host": "evil.example"}) == 400
                print("spoofed Host: 400")

                # non-loopback Origin is refused while unauthenticated
                assert raw_post(f"{base}/mcp", {**plain_headers, "Origin": "http://evil.example"}) == 403
                assert raw_post(f"{base}/mcp", {**plain_headers, "Origin": f"http://127.0.0.1:{port}"}) == 200
                print("Origin gate: 403/200")
            finally:
                token_server.shutdown()
                token_server.server_close()
                tthread.join(timeout=5)
                token_bridge.close_sync()
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)
            bridge.close_sync()

    print("NEUROAGENT MCP HTTP SMOKE OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
