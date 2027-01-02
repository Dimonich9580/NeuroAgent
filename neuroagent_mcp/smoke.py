"""Smoke-тест MCP-моста NeuroAgent (in-process, без сети и Termux)."""

from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

from neuroagent_mcp.server import TOOLS, NeuroAgentBridge, handle_rpc


def _call(bridge: NeuroAgentBridge, name: str, arguments: dict | None = None) -> dict:
    response = handle_rpc(
        bridge,
        {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": name, "arguments": arguments or {}},
        },
    )
    assert response is not None and "result" in response, response
    return response["result"]


def _payload(result: dict) -> dict:
    assert result["isError"] is False, result
    return json.loads(result["content"][0]["text"])


def main() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        state = Path(tmp) / "state"
        bridge = NeuroAgentBridge(enable_exec=False, state=state)

        init = handle_rpc(bridge, {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}})
        assert init["result"]["serverInfo"]["name"] == "neuroagent-mcp"
        assert handle_rpc(bridge, {"jsonrpc": "2.0", "method": "notifications/initialized"}) is None
        assert handle_rpc(bridge, {"jsonrpc": "2.0", "id": 2, "method": "ping"})["result"] == {}

        tools = handle_rpc(bridge, {"jsonrpc": "2.0", "id": 3, "method": "tools/list"})["result"]["tools"]
        assert [t["name"] for t in tools] == [t["name"] for t in TOOLS]
        assert [t["name"] for t in tools] == [
            "neuroagent_status",
            "neuroagent_memory_save",
            "neuroagent_memory_search",
            "neuroagent_run_task",
            "neuroagent_shell",
        ]

        status = _payload(_call(bridge, "neuroagent_status"))
        assert status["mode"] == "dry_run" and status["exec_enabled"] is False
        assert status["memory_count"] == 0
        assert "api_key" not in json.dumps(status).lower()

        saved = _payload(
            _call(bridge, "neuroagent_memory_save", {"content": "Kai9000 host", "tags": ["kai", "tz"]})
        )
        assert saved["saved"] is True and saved["memory"]["content"] == "Kai9000 host"
        found = _payload(_call(bridge, "neuroagent_memory_search", {"query": "kai9000"}))
        assert found["count"] == 1 and found["results"][0]["tags"] == ["kai", "tz"]
        assert _payload(_call(bridge, "neuroagent_memory_search", {}))["count"] == 1

        refused = _payload(_call(bridge, "neuroagent_shell", {"command": "echo pwned"}))
        assert refused["executed"] is False and refused["mode"] == "dry_run"
        assert "NEUROAGENT_MCP_ENABLE_EXEC=1" in refused["hint"]
        refused_task = _payload(_call(bridge, "neuroagent_run_task", {"task": "echo pwned"}))
        assert refused_task["executed"] is False
        assert (state / "task-inbox.jsonl").is_file()

        unknown = _call(bridge, "neuroagent_unknown", {})
        assert unknown["isError"] is True and "Unknown tool" in unknown["content"][0]["text"]
        bad_args = _call(bridge, "neuroagent_memory_save", {"content": ""})
        assert bad_args["isError"] is True
        method_err = handle_rpc(bridge, {"jsonrpc": "2.0", "id": 9, "method": "nope"})
        assert method_err["error"]["code"] == -32601
        # failed calls must also be audited (without arguments)
        recent = bridge.audit.recent(50)
        assert any(e.get("ok") is False and e.get("tool") == "neuroagent_unknown" for e in recent)
        assert all("content" not in e and "command" not in e for e in recent)

        # exec-режим: команда выполняется, вывод и таймаут ограничены
        live = NeuroAgentBridge(enable_exec=True, state=state)
        ok = _payload(_call(live, "neuroagent_shell", {"command": "python -c \"print(6*7)\""}))
        assert ok["executed"] is True and ok["exit_code"] == 0 and "42" in ok["stdout"]
        task = _payload(_call(live, "neuroagent_run_task", {"task": "python -c \"print('ok')\""}))
        assert task["executed"] is True and "ok" in task["stdout"]
        assert len(_payload(_call(live, "neuroagent_status"))["recent_audit"]) > 0

        # таймаут с уже накопленным выводом: не падать, вернуть timed_out
        # (ловушка Windows: TimeoutExpired.stdout там str, а не bytes)
        sleepy = (
            f"{sys.executable!r} -c \"import sys,time;print('partial',flush=True);time.sleep(10)\""
        )
        timed = _payload(_call(live, "neuroagent_shell", {"command": sleepy, "timeout_seconds": 1}))
        assert timed["executed"] is True and timed["timed_out"] is True
        assert "partial" in timed["stdout"], timed

    print("NEUROAGENT MCP SMOKE OK")


if __name__ == "__main__":
    main()
