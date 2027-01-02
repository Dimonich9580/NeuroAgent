"""Stdio-MCP shim: neuroagent_mcp для терминального kai9000-orchestrator.

Читает JSON-RPC сообщения по одной строке из stdin, отвечает в stdout —
тот же handle_rpc, что и у Streamable-HTTP сервера. Нужен варианту
kai9000-orchestrator (romanyukzhenya82-sketch/kai9000-orchestrator),
чей конфиг — TOML [[mcp_client.servers]] с name/command/args/env:

    [[mcp_client.servers]]
    name = "neuroagent"
    command = "python3"
    args = ["-m", "neuroagent_mcp.stdio"]
    env = { NEUROAGENT_MCP_ENABLE_EXEC = "0" }

Запуск вручную: python -m neuroagent_mcp.stdio
"""

from __future__ import annotations

import json
import logging
import os
import sys
from pathlib import Path

from .server import ENV_EXEC, ENV_STATE_DIR, NeuroAgentBridge, handle_rpc

log = logging.getLogger("neuroagent.mcp.stdio")


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
        stream=sys.stderr,
    )
    enable = os.environ.get(ENV_EXEC) == "1"
    state_override = os.environ.get(ENV_STATE_DIR)
    bridge = NeuroAgentBridge(
        enable_exec=enable,
        state=Path(state_override).expanduser() if state_override else None,
    )
    log.info("neuroagent_mcp stdio (exec=%s, state=%s)", enable, bridge.state_dir)
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            payload = json.loads(line)
        except ValueError:
            log.warning("invalid json line skipped")
            continue
        if not isinstance(payload, dict):
            log.warning("non-object payload skipped")
            continue
        response = handle_rpc(bridge, payload)
        if response is not None:
            sys.stdout.write(json.dumps(response, ensure_ascii=False) + "\n")
            sys.stdout.flush()
    bridge.close_sync()
    return 0


if __name__ == "__main__":
    sys.exit(main())
