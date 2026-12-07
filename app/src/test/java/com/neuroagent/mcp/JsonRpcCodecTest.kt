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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonRpcCodecTest {

    @Test
    fun initializeRequestCarriesIdMethodAndProtocolVersion() {
        val request = JsonRpcCodec.initializeRequest(7)
        assertTrue(request.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(request.contains("\"id\":7"))
        assertTrue(request.contains("\"method\":\"initialize\""))
        assertTrue(request.contains(JsonRpcCodec.PROTOCOL_VERSION))
    }

    @Test
    fun callToolRequestEmbedsArgumentsObject() {
        val request = JsonRpcCodec.callToolRequest(3, "get_issue", """{"id":42}""")
        assertTrue(request.contains("\"method\":\"tools/call\""))
        assertTrue(request.contains("\"name\":\"get_issue\""))
        assertTrue(request.contains("\"id\":42"))
    }

    @Test
    fun malformedArgumentsDegradeToEmptyObject() {
        val request = JsonRpcCodec.callToolRequest(4, "x", "not json")
        assertTrue(request.contains("\"arguments\":{}"))
    }

    @Test
    fun responseWithResultIsSuccess() {
        val outcome = JsonRpcCodec.parseResponse("""{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}""")
        assertTrue(outcome is RpcOutcome.Success)
        assertEquals(1L, (outcome as RpcOutcome.Success).id)
    }

    @Test
    fun responseWithErrorKeepsCodeAndMessage() {
        val outcome = JsonRpcCodec.parseResponse(
            """{"jsonrpc":"2.0","id":2,"error":{"code":-32601,"message":"Method not found"}}""",
        )
        val failure = outcome as RpcOutcome.Failure
        assertEquals(-32601, failure.code)
        assertEquals("Method not found", failure.message)
    }

    @Test
    fun brokenJsonBecomesParseErrorInsteadOfCrashing() {
        val failure = JsonRpcCodec.parseResponse("<html>nope</html>") as RpcOutcome.Failure
        assertEquals(-32700, failure.code)
    }

    @Test
    fun sseFramesAreExtractedAndNonJsonSkipped() {
        val body = """
            event: message
            data: {"jsonrpc":"2.0","id":1,"result":{}}

            event: ping
            data: keep-alive
        """.trimIndent()
        val frames = JsonRpcCodec.parseSseFrames(body)
        assertEquals(1, frames.size)
        assertTrue(frames.single().startsWith("{"))
    }

    @Test
    fun toolsAreMappedAndNamelessEntriesSkipped() {
        val result = JsonRpcCodec.parseResponse(
            """{"jsonrpc":"2.0","id":1,"result":{"tools":[
                {"name":"search","description":"Find","inputSchema":{"type":"object"}},
                {"description":"no name"}
            ]}}""",
        ) as RpcOutcome.Success
        val tools = JsonRpcCodec.parseTools(result.result)
        assertEquals(1, tools.size)
        assertEquals("search", tools.single().name)
        assertEquals("Find", tools.single().description)
    }

    @Test
    fun callResultJoinsTextPartsAndRespectsIsError() {
        val ok = JsonRpcCodec.parseCallResult(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"content":[{"type":"text","text":"line1"},{"type":"text","text":"line2"}]}""",
            ) as kotlinx.serialization.json.JsonObject,
        )
        assertEquals(true, ok.first)
        assertEquals("line1\nline2", ok.second)

        val failed = JsonRpcCodec.parseCallResult(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"isError":true,"content":[{"type":"text","text":"boom"}]}""",
            ) as kotlinx.serialization.json.JsonObject,
        )
        assertFalse(failed.first)
        assertEquals("boom", failed.second)
    }

    @Test
    fun serverConfigRoundTripsAndInvalidEntriesAreDropped() {
        val encoded = JsonRpcCodec.encodeServers(
            listOf(McpServerConfig("gh", "https://example.test/mcp", "t")),
        )
        val decoded = JsonRpcCodec.decodeServers(encoded)
        assertEquals(listOf(McpServerConfig("gh", "https://example.test/mcp", "t")), decoded)

        val partial = JsonRpcCodec.decodeServers("""[{"name":"only-name"}]""")
        assertTrue(partial.isEmpty())
        assertTrue(JsonRpcCodec.decodeServers("garbage").isEmpty())
    }

    @Test
    fun localToolNameIsNamespacedAndSafe() {
        assertEquals("mcp_gh_get_issue", McpTool.localName("gh", "get_issue"))
        assertEquals("mcp_my_server_do_it", McpTool.localName("my.server", "do-it"))
    }
}
