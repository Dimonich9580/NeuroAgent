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

import com.neuroagent.agent.MAX_SUBAGENT_PROMPT
import com.neuroagent.agent.SubagentManager
import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

class SubagentStartTool(
    private val settings: SettingsStore,
    private val subagents: SubagentManager,
) : Tool {
    override val spec = ToolSpec(
        name = "subagent_start",
        description = "Запускает отдельную фоновую задачу агента. Возвращает id для " +
            "subagent_status/subagent_stop. Родительская задача продолжает выполняться.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "prompt":{"type":"string","description":"Что должен сделать подагент"}
            },"required":["prompt"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowSubagents

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val prompt = args["prompt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (prompt.isEmpty()) return ToolResult(false, "Пустой prompt")
        if (prompt.length > MAX_SUBAGENT_PROMPT) return ToolResult(false, "Prompt длиннее $MAX_SUBAGENT_PROMPT символов")
        if (subagents.runningCount() >= MAX_RUNNING) {
            return ToolResult(false, "Слишком много активных подагентов (максимум $MAX_RUNNING)")
        }
        val id = subagents.start(prompt)
        return ToolResult(true, "Подагент запущен: id=$id")
    }

    private companion object { const val MAX_RUNNING = 4 }
}

class SubagentStatusTool(
    private val settings: SettingsStore,
    private val subagents: SubagentManager,
) : Tool {
    override val spec = ToolSpec(
        name = "subagent_status",
        description = "Показывает состояние подагента по id или список последних задач.",
        parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer"}}}""",
    )

    override fun isEnabled() = settings.allowSubagents

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject ?: JsonObject(emptyMap())
        val id = args["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        if (id != null) {
            val task = subagents.status(id) ?: return ToolResult(false, "Задача $id не найдена")
            val body = buildString {
                append("id=${task.id} state=${task.state}")
                task.result?.let { append("\nresult: $it") }
                task.error?.let { append("\nerror: $it") }
            }
            return ToolResult(true, body)
        }
        val rows = subagents.recent(20)
        if (rows.isEmpty()) return ToolResult(true, "Задач нет")
        return ToolResult(
            true,
            rows.joinToString("\n") { "id=${it.id} ${it.state} ${it.prompt.take(80)}" },
        )
    }
}

class SubagentStopTool(
    private val settings: SettingsStore,
    private val subagents: SubagentManager,
) : Tool {
    override val spec = ToolSpec(
        name = "subagent_stop",
        description = "Останавливает подагента по id, не затрагивая другие задачи.",
        parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}""",
    )

    override fun isEnabled() = settings.allowSubagents

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val id = args["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан id")
        return if (subagents.stop(id)) {
            ToolResult(true, "Остановка запрошена: id=$id")
        } else {
            ToolResult(false, "Подагент $id не выполняется")
        }
    }
}
