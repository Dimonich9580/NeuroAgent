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

import android.content.Context
import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.schedule.AlarmScheduler
import com.neuroagent.schedule.ScheduleEntry
import com.neuroagent.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScheduleTaskTool(
    private val context: Context,
    private val settings: SettingsStore,
) : Tool {
    override val spec = ToolSpec(
        name = "schedule_task",
        description = "Ставит задачу агента на будущее время (однократно). Укажи at_epoch_ms " +
            "или delay_minutes. Уведомление придёт по завершении.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "prompt":{"type":"string"},
              "at_epoch_ms":{"type":"integer"},
              "delay_minutes":{"type":"integer"}
            },"required":["prompt"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowSchedules

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val prompt = args["prompt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (prompt.isEmpty()) return ToolResult(false, "Пустой prompt")
        if (prompt.length > ScheduleEntry.MAX_PROMPT) return ToolResult(false, "Prompt слишком длинный")
        val now = System.currentTimeMillis()
        val at = args["at_epoch_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: args["delay_minutes"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { now + it * 60_000 }
            ?: return ToolResult(false, "Укажи at_epoch_ms или delay_minutes")
        if (at <= now) return ToolResult(false, "Время уже прошло")

        val store = AlarmScheduler.store(context)
        val entry = store.add(prompt, at, now) ?: return ToolResult(false, "Не удалось сохранить расписание")
        AlarmScheduler.schedule(context, entry)
        return ToolResult(
            true,
            "Запланировано id=${entry.id} на ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(at))}",
        )
    }
}

class ScheduleListTool(
    private val context: Context,
    private val settings: SettingsStore,
) : Tool {
    override val spec = ToolSpec(
        name = "schedule_list",
        description = "Показывает предстоящие задачи по расписанию.",
        parametersSchemaJson = """{"type":"object","properties":{}}""",
    )

    override fun isEnabled() = settings.allowSchedules

    override suspend fun execute(argumentsJson: String): ToolResult {
        val entries = AlarmScheduler.store(context).prune()
        if (entries.isEmpty()) return ToolResult(true, "Расписаний нет")
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)
        return ToolResult(
            true,
            entries.sortedBy { it.atEpochMs }.joinToString("\n") {
                "id=${it.id} · ${fmt.format(Date(it.atEpochMs))} · ${it.prompt.take(80)}"
            },
        )
    }
}

class ScheduleCancelTool(
    private val context: Context,
    private val settings: SettingsStore,
) : Tool {
    override val spec = ToolSpec(
        name = "schedule_cancel",
        description = "Отменяет задачу по расписанию по id.",
        parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}""",
    )

    override fun isEnabled() = settings.allowSchedules

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val id = args["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан id")
        val removed = AlarmScheduler.store(context).remove(id)
        if (removed) AlarmScheduler.cancel(context, id)
        return if (removed) ToolResult(true, "Отменено: id=$id") else ToolResult(false, "Расписание $id не найдено")
    }
}
