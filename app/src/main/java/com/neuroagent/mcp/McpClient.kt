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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class McpException(message: String, val code: Int = -1) : Exception(message)

/**
 * Streamable-HTTP MCP client. One instance per server: the session id belongs to the
 * initialise handshake and must be replayed on every later request.
 */
class McpClient(
    private val http: OkHttpClient,
    private val config: McpServerConfig,
) {
    private val nextId = AtomicLong(1)

    @Volatile
    private var sessionId: String? = null

    @Volatile
    var serverInfo: String? = null
        private set

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val outcome = post(JsonRpcCodec.initializeRequest(nextId.getAndIncrement()))
        serverInfo = when (outcome) {
            is RpcOutcome.Success -> outcome.result["serverInfo"].toString()
            is RpcOutcome.Failure -> throw McpException(outcome.message, outcome.code)
        }
        notify(JsonRpcCodec.initializedNotification())
    }

    suspend fun listTools(): List<McpToolSpec> = withContext(Dispatchers.IO) {
        val outcome = post(JsonRpcCodec.listToolsRequest(nextId.getAndIncrement()))
        when (outcome) {
            is RpcOutcome.Success -> JsonRpcCodec.parseTools(outcome.result)
            is RpcOutcome.Failure -> throw McpException(outcome.message, outcome.code)
        }
    }

    suspend fun callTool(name: String, argumentsJson: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val outcome = post(JsonRpcCodec.callToolRequest(nextId.getAndIncrement(), name, argumentsJson))
            when (outcome) {
                is RpcOutcome.Success -> JsonRpcCodec.parseCallResult(outcome.result)
                is RpcOutcome.Failure ->
                    false to "MCP error ${outcome.code}: ${outcome.message}"
            }
        }

    /** True after a successful initialise; a failed call can invalidate it. */
    val isReady: Boolean get() = sessionId != null

    fun invalidate() {
        sessionId = null
    }

    private fun requestBuilder(payload: String): Request.Builder {
        val builder = Request.Builder()
            .url(config.url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .post(payload.toRequestBody(JSON))
        if (config.token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${config.token}")
        }
        sessionId?.let { builder.header("Mcp-Session-Id", it) }
        return builder
    }

    private fun post(payload: String): RpcOutcome {
        val call = http.newBuilder()
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
            .newCall(requestBuilder(payload).build())
        call.execute().use { response ->
            response.header("Mcp-Session-Id")?.let { sessionId = it }
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw McpException("HTTP ${response.code} from ${config.name}")
            }
            val jsonBody = if (response.header("Content-Type")?.contains("text/event-stream") == true) {
                // The response may carry notifications before the reply; take the last frame.
                JsonRpcCodec.parseSseFrames(body).lastOrNull()
                    ?: throw McpException("Empty SSE response from ${config.name}")
            } else {
                body
            }
            return JsonRpcCodec.parseResponse(jsonBody)
        }
    }

    /** Initialised notification has no id and no response body worth reading. */
    private fun notify(payload: String) {
        runCatching {
            http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
                .newCall(requestBuilder(payload).build())
                .execute()
                .close()
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
