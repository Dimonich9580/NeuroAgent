"""neuroagent_mcp — Streamable-HTTP MCP-мост NeuroAgent для Kai 9000.

Программа Kai9000 — оболочка/хост (SimonSchubert/Kai, Apache-2.0), а
NeuroAgent — функционал внутри неё. Этот пакет отдаёт инструменты
NeuroAgent (status, memory, shell, run_task) чату Kai по MCP; см.
README.md и server.py. Stdio-вариант для терминального оркестратора
kai9000-orchestrator — neuroagent_mcp.stdio.
"""

from .server import TOOLS, NeuroAgentBridge, handle_rpc, main, make_handler

__all__ = ["NeuroAgentBridge", "TOOLS", "handle_rpc", "main", "make_handler"]
