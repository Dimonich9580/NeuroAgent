"""Смоук stdio-шима: реальный подпроцесс ``python -m neuroagent_mcp.stdio``.

Прогоняет initialize → notifications/initialized → tools/list → tools/call
построчно, как это делает kai9000-orchestrator ([[mcp_client.servers]]), и
проверяет, что stdio остаётся чистым JSON-RPC (лог — в stderr).

Запуск из корня репозитория:
    python -m neuroagent_mcp.smoke_stdio
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


def main() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        messages = [
            {
                "jsonrpc": "2.0",
                "id": 1,
                "method": "initialize",
                "params": {
                    "protocolVersion": "2024-11-05",
                    "capabilities": {},
                    "clientInfo": {"name": "kai9000-orchestrator", "version": "0"},
                },
            },
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
            {"jsonrpc": "2.0", "id": 2, "method": "tools/list"},
            {
                "jsonrpc": "2.0",
                "id": 3,
                "method": "tools/call",
                "params": {
                    "name": "neuroagent_memory_save",
                    "arguments": {"content": "stdio smoke", "tags": ["smoke"]},
                },
            },
        ]
        stdin = b"".join(
            (json.dumps(m, ensure_ascii=True) + "\n").encode("ascii") for m in messages
        )
        env = dict(os.environ, NEUROAGENT_MCP_STATE_DIR=str(Path(tmp) / "state"))
        proc = subprocess.run(
            [sys.executable, "-m", "neuroagent_mcp.stdio"],
            input=stdin,
            capture_output=True,
            cwd=REPO_ROOT,
            env=env,
            timeout=60,
        )
        assert proc.returncode == 0, proc.stderr.decode("utf-8", "replace")
        # stdout обязан оставаться чистым потоком JSON-RPC (по строке на ответ)
        responses = [
            json.loads(line)
            for line in proc.stdout.decode("utf-8").splitlines()
            if line.strip()
        ]
        assert len(responses) == 3, responses  # уведомление без id ответа не имеет
        assert responses[0]["result"]["serverInfo"]["name"] == "neuroagent-mcp", responses[0]
        names = [t["name"] for t in responses[1]["result"]["tools"]]
        assert names == [
            "neuroagent_status",
            "neuroagent_memory_save",
            "neuroagent_memory_search",
            "neuroagent_run_task",
            "neuroagent_shell",
        ], names
        saved = json.loads(responses[2]["result"]["content"][0]["text"])
        assert saved["saved"] is True, saved
        assert (Path(tmp) / "state" / "memory.json").is_file()
    print("NEUROAGENT MCP STDIO SMOKE OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
