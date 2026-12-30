"""dimonich_mcp — Streamable-HTTP MCP-мост Dimonich для Kai 9000."""

from .server import DimonichBridge, TOOLS, handle_rpc, main, make_handler

__all__ = ["DimonichBridge", "TOOLS", "handle_rpc", "main", "make_handler"]
