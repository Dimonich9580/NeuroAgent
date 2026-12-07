/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.llm

import com.neuroagent.ai.StreamEvent

/**
 * Local GGUF models have no native tool-calling API, so they emit calls as text:
 *   <tool_call>{"name": "...", "arguments": {...}}</tool_call>
 * This filter streams normal text through and turns tagged blocks into ToolCallDelta events.
 */
class LocalToolCallParser(private val emit: (StreamEvent) -> Unit) {
    private val open = "<tool_call>"
    private val close = "</tool_call>"
    private var pending = StringBuilder()
    private var inTool = false
    private var toolIndex = 0

    fun feed(token: String) {
        pending.append(token)
        while (true) {
            if (inTool) {
                val end = matchingClose(pending.toString())
                if (end < 0) return
                emitToolCall(pending.substring(0, end))
                pending = StringBuilder(pending.substring(end + close.length))
                inTool = false
            } else {
                val start = pending.indexOf(open)
                if (start >= 0) {
                    if (start > 0) emit(StreamEvent.ContentDelta(pending.substring(0, start)))
                    pending = StringBuilder(pending.substring(start + open.length))
                    inTool = true
                } else {
                    // keep a tail that might be the beginning of the open tag
                    val safe = pending.length - (open.length - 1)
                    if (safe > 0) {
                        emit(StreamEvent.ContentDelta(pending.substring(0, safe)))
                        pending = StringBuilder(pending.substring(safe))
                    }
                    return
                }
            }
        }
    }

    /** Call when generation has finished. Flushes buffered text. */
    fun finish() {
        if (inTool && pending.isNotEmpty()) {
            // Unterminated block: showing the raw text is better than silently dropping it.
            emit(StreamEvent.ContentDelta(open + pending))
        } else if (pending.isNotEmpty()) {
            emit(StreamEvent.ContentDelta(pending.toString()))
        }
        pending = StringBuilder()
        emit(StreamEvent.Finished(if (toolIndex > 0) "tool_calls" else "stop"))
    }

    /**
     * Arguments are free-form JSON and may legitimately contain the literal text of a
     * nested call, so the closing tag is found by depth, not by the first occurrence.
     * Returns the index of the matching close tag, or -1 while it is still incomplete.
     */
    private fun matchingClose(text: String): Int {
        var index = 0
        var depth = 0
        while (true) {
            val openAt = text.indexOf(open, index)
            val closeAt = text.indexOf(close, index)
            if (closeAt < 0) return -1
            if (openAt in 0 until closeAt) {
                depth++
                index = openAt + open.length
            } else {
                if (depth == 0) return closeAt
                depth--
                index = closeAt + close.length
            }
        }
    }

    private fun emitToolCall(body: String) {
        val parsed = ToolCallJson.parse(body.trim()) ?: run {
            emit(StreamEvent.ContentDelta(open + body + close)) // not a valid call: show as text
            return
        }
        val idx = toolIndex++
        emit(StreamEvent.ToolCallDelta(idx, "local_$idx", parsed.first, parsed.second))
    }
}

/** Minimal extraction of name + arguments JSON without depending on a full schema. */
internal object ToolCallJson {
    fun parse(body: String): Pair<String, String>? {
        return try {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(body).let { it as? kotlinx.serialization.json.JsonObject }
                ?: return null
            val name = (obj["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return null
            val args = obj["arguments"]?.toString() ?: "{}"
            name to args
        } catch (_: Exception) {
            null
        }
    }
}
