/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.tools

import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.data.MemoryKind
import com.neuroagent.data.MemoryRepository
import com.neuroagent.data.MemoryScope
import com.neuroagent.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Lets the agent persist an explicit fact or preference the user asked it to remember. */
class MemorySaveTool(
    private val settings: SettingsStore,
    private val memories: MemoryRepository,
) : Tool {
    override val spec = ToolSpec(
        name = "memory_save",
        description = "Сохраняет факт или предпочтение пользователя в долговременную память. " +
            "Вызывай только когда пользователь прямо просит запомнить.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "text":{"type":"string"},
              "kind":{"type":"string","enum":["fact","preference"],"description":"По умолчанию fact"},
              "scope":{"type":"string","enum":["local","sync"],"description":"По умолчанию local — не покидает устройство"}
            },"required":["text"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowMemory

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson).let { it as? JsonObject ?: return ToolResult(false, "Некорректные аргументы") }
        val text = args["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return ToolResult(false, "Пустой текст")
        val kind = args["kind"]?.jsonPrimitive?.contentOrNull ?: MemoryKind.FACT
        val scope = args["scope"]?.jsonPrimitive?.contentOrNull ?: MemoryScope.LOCAL
        if (kind !in MemoryKind.ALL) return ToolResult(false, "Неизвестный kind: $kind")
        if (scope !in MemoryScope.ALL) return ToolResult(false, "Неизвестный scope: $scope")
        val id = memories.add(text, kind, scope)
        return ToolResult(true, "Сохранено в память (id=$id, $kind/$scope)")
    }
}

/** Searches durable memory so a later conversation can reuse earlier facts. */
class MemorySearchTool(
    private val settings: SettingsStore,
    private val memories: MemoryRepository,
) : Tool {
    override val spec = ToolSpec(
        name = "memory_search",
        description = "Ищет сохранённые факты и предпочтения пользователя.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "query":{"type":"string"},
              "kind":{"type":"string","enum":["fact","preference"]}
            },"required":["query"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowMemory

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson).let { it as? JsonObject ?: return ToolResult(false, "Некорректные аргументы") }
        val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val kind = args["kind"]?.jsonPrimitive?.contentOrNull
        val rows = memories.search(query, kind)
        if (rows.isEmpty()) return ToolResult(true, "Ничего не найдено")
        val text = rows.joinToString("\n") { "- [${it.kind}/${it.scope}] ${it.text}" }
        return ToolResult(true, text)
    }
}
