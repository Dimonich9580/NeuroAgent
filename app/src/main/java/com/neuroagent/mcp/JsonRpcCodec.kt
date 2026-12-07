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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One user-configured MCP server. The token is stored by the secret store, not here. */
data class McpServerConfig(
    val name: String,
    val url: String,
    val token: String = "",
) {
    val isConfigured: Boolean get() = name.isNotBlank() && url.isNotBlank()
}

/** A tool advertised by a server, before it is wrapped into a local [com.neuroagent.agent.Tool]. */
data class McpToolSpec(
    val name: String,
    val description: String,
    val inputSchema: String,
)

sealed interface RpcOutcome {
    data class Success(val id: Long?, val result: JsonObject) : RpcOutcome
    data class Failure(val id: Long?, val code: Int, val message: String) : RpcOutcome
}

/**
 * Pure JSON-RPC helpers: everything here is testable without a socket, which keeps the
 * transport thin and the protocol details in one place.
 */
object JsonRpcCodec {

    const val PROTOCOL_VERSION = "2025-06-18"
    const val CLIENT_NAME = "NeuroAgent"
    const val CLIENT_VERSION = "0.1.1"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun initializeRequest(id: Long): String = request(
        id,
        "initialize",
        buildJsonObject {
            put("protocolVersion", JsonPrimitive(PROTOCOL_VERSION))
            put("capabilities", buildJsonObject {})
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", JsonPrimitive(CLIENT_NAME))
                    put("version", JsonPrimitive(CLIENT_VERSION))
                },
            )
        },
    )

    fun initializedNotification(): String = buildJsonObject {
        put("jsonrpc", JsonPrimitive("2.0"))
        put("method", JsonPrimitive("notifications/initialized"))
    }.toString()

    fun listToolsRequest(id: Long): String = request(id, "tools/list", buildJsonObject {})

    fun callToolRequest(id: Long, tool: String, argumentsJson: String): String {
        val args = runCatching { json.parseToJsonElement(argumentsJson) as? JsonObject }
            .getOrNull() ?: buildJsonObject {}
        return request(
            id,
            "tools/call",
            buildJsonObject {
                put("name", JsonPrimitive(tool))
                put("arguments", args)
            },
        )
    }

    fun request(id: Long, method: String, params: JsonObject? = null): String = buildJsonObject {
        put("jsonrpc", JsonPrimitive("2.0"))
        put("id", JsonPrimitive(id))
        put("method", JsonPrimitive(method))
        if (params != null) put("params", params)
    }.toString()

    /** Parses a single JSON-RPC response object. */
    fun parseResponse(body: String): RpcOutcome {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return RpcOutcome.Failure(null, -32700, "Invalid JSON")
        val id = (root["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        val error = root["error"] as? JsonObject
        if (error != null) {
            val code = (error["code"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: -32000
            val message = (error["message"] as? JsonPrimitive)?.contentOrNull ?: "Unknown error"
            return RpcOutcome.Failure(id, code, message)
        }
        val result = root["result"] as? JsonObject
            ?: return RpcOutcome.Failure(id, -32603, "Response has no result")
        return RpcOutcome.Success(id, result)
    }

    /** Extracts the JSON payloads of SSE `data:` frames; non-JSON frames are skipped. */
    fun parseSseFrames(body: String): List<String> =
        body.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.startsWith("{") }
            .toList()

    fun parseTools(result: JsonObject): List<McpToolSpec> =
        runCatching {
            result["tools"]?.jsonArray.orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                McpToolSpec(
                    name = name,
                    description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    inputSchema = obj["inputSchema"]?.toString() ?: """{"type":"object"}""",
                )
            }
        }.getOrDefault(emptyList())

    /** MCP returns a content array; text parts are joined, other parts are named. */
    fun parseCallResult(result: JsonObject): Pair<Boolean, String> {
        val isError = (result["isError"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false
        val text = runCatching {
            result["content"]?.jsonArray.orEmpty().joinToString("\n") { element ->
                val obj = element as? JsonObject
                when (obj?.get("type")?.jsonPrimitive?.contentOrNull) {
                    "text" -> obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    null -> element.toString()
                    else -> "[${
                        obj["type"]?.jsonPrimitive?.contentOrNull
                    }] " + (obj["text"]?.jsonPrimitive?.contentOrNull ?: "")
                }
            }
        }.getOrDefault("").ifBlank { result.toString() }
        return !isError to text
    }

    fun encodeServers(servers: List<McpServerConfig>): String = json.encodeToString(
        JsonArray.serializer(),
        JsonArray(
            servers.map { server ->
                buildJsonObject {
                    put("name", JsonPrimitive(server.name))
                    put("url", JsonPrimitive(server.url))
                    put("token", JsonPrimitive(server.token))
                }
            },
        ),
    )

    fun decodeServers(raw: String): List<McpServerConfig> = runCatching {
        json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            McpServerConfig(
                name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                token = obj["token"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ).takeIf { it.isConfigured }
        }
    }.getOrDefault(emptyList())
}
