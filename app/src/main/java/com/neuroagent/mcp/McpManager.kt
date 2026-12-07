/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.mcp

import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.settings.SettingsStore
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Discovers and owns the MCP-backed tools. A tool is only advertised to the model while
 * its server is connected: configuration without a successful handshake is not an
 * integration (plan §3). Calls re-initialise once before giving up.
 */
class McpManager(
    private val settings: SettingsStore,
    private val http: OkHttpClient,
) {
    private val clients = ConcurrentHashMap<String, McpClient>()
    private val errors = ConcurrentHashMap<String, String>()

    @Volatile
    private var discovered: List<McpTool> = emptyList()

    fun tools(): List<Tool> = if (settings.allowMcp) discovered else emptyList()

    fun status(): Map<String, String> = buildMap {
        settings.mcpServers.forEach { server ->
            put(server.name, errors[server.name] ?: if (clients.containsKey(server.name)) "connected" else "not connected")
        }
    }

    /** Connects to every configured server, refreshing the advertised tool list. */
    suspend fun refresh(): Map<String, String> {
        clients.clear()
        errors.clear()
        if (!settings.allowMcp) {
            discovered = emptyList()
            return status()
        }

        val tools = mutableListOf<McpTool>()
        settings.mcpServers.forEach { server ->
            var lastError: String? = null
            repeat(MAX_ATTEMPTS) { attempt ->
                try {
                    val client = McpClient(http, server)
                    client.initialize()
                    val specs = client.listTools()
                    clients[server.name] = client
                    tools += specs.map { McpTool(this, server.name, it) }
                    lastError = null
                    return@forEach
                } catch (e: Exception) {
                    lastError = e.message ?: e::class.simpleName ?: "connection failed"
                    if (attempt + 1 < MAX_ATTEMPTS) delay(BACKOFF_MS * (attempt + 1))
                }
            }
            lastError?.let { errors[server.name] = it }
        }
        discovered = tools
        return status()
    }

    suspend fun call(serverName: String, toolName: String, argumentsJson: String): ToolResult {
        val client = clients[serverName] ?: return ToolResult(false, "MCP-сервер «$serverName» не подключён")
        if (!client.isReady) {
            return runCatching { reconnect(serverName) }
                .map { ToolResult(false, "MCP-сеанс истёк, переподключение выполнено; повторите вызов") }
                .getOrElse { ToolResult(false, "MCP-сеанс истёк: ${it.message}") }
        }
        return runCatching {
            val (ok, text) = client.callTool(toolName, argumentsJson)
            ToolResult(ok, text)
        }.getOrElse {
            client.invalidate()
            ToolResult(false, "MCP-вызов не удался: ${it.message ?: it::class.simpleName}")
        }
    }

    private suspend fun reconnect(serverName: String) {
        val server = settings.mcpServers.firstOrNull { it.name == serverName } ?: return
        val client = McpClient(http, server)
        client.initialize()
        clients[serverName] = client
    }

    private companion object {
        const val MAX_ATTEMPTS = 2
        const val BACKOFF_MS = 500L
    }
}

/** One remote tool, presented to the agent under a namespaced local name. */
class McpTool(
    private val manager: McpManager,
    private val serverName: String,
    private val remote: McpToolSpec,
) : Tool {
    override val spec = ToolSpec(
        name = localName(serverName, remote.name),
        description = "[MCP $serverName] ${remote.description}",
        parametersSchemaJson = remote.inputSchema,
    )

    override fun isEnabled(): Boolean = true // manager.tools() already filters by gate/connection

    override suspend fun execute(argumentsJson: String): ToolResult =
        manager.call(serverName, remote.name, argumentsJson)

    companion object {
        /**
         * Tool names must be stable and collision-free across servers. Anything outside
         * [a-z0-9_] is folded to an underscore so the name survives JSON schemas.
         */
        fun localName(server: String, tool: String): String {
            val clean = { raw: String ->
                raw.lowercase().map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
            }
            return "mcp_${clean(server)}_${clean(tool)}"
        }
    }
}
