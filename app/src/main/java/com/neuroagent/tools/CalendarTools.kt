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

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Reads and writes the device calendar through CalendarContract. No Google account or
 * OAuth is needed: whichever calendar apps and accounts the user already synced are
 * visible to the provider, and Android enforces the permission at the call site.
 */
class CalendarListTool(
    private val context: Context,
    private val settings: SettingsStore,
) : Tool {
    override val spec = ToolSpec(
        name = "calendar_list",
        description = "Показывает события календаря за интервал (epoch milliseconds).",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "from_ms":{"type":"integer"},
              "to_ms":{"type":"integer"},
              "limit":{"type":"integer","description":"По умолчанию 25"}
            },"required":["from_ms","to_ms"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowCalendar && hasPermission()

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val from = args["from_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан from_ms")
        val to = args["to_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан to_ms")
        if (to <= from) return ToolResult(false, "to_ms должен быть больше from_ms")
        val limit = (args["limit"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 25).coerceIn(1, 100)

        if (!hasPermission()) return ToolResult(false, "Нет разрешения на чтение календаря")

        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_TIMEZONE,
        )
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        return runCatching {
            val rows = mutableListOf<String>()
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                arrayOf(from.toString(), to.toString()),
                "${CalendarContract.Events.DTSTART} ASC",
            )?.use { cursor ->
                val fmt = formatter()
                while (cursor.moveToNext() && rows.size < limit) {
                    val id = cursor.getLong(0)
                    val title = cursor.getString(1) ?: "(без названия)"
                    val start = cursor.getLong(2)
                    val end = if (cursor.isNull(3)) start else cursor.getLong(3)
                    val zone = cursor.getString(4) ?: TimeZone.getDefault().id
                    rows += "id=$id · $title · ${fmt.format(Date(start))}–${fmt.format(Date(end))} · $zone"
                }
            }
            ToolResult(true, rows.joinToString("\n").ifEmpty { "Событий нет" })
        }.getOrElse { ToolResult(false, "Ошибка календаря: ${it.message ?: it::class.simpleName}") }
    }

    private fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun formatter() = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)
}

class CalendarCreateTool(
    private val context: Context,
    private val settings: SettingsStore,
) : Tool {
    override val spec = ToolSpec(
        name = "calendar_create",
        description = "Создаёт событие в первом доступном для записи календаре.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "title":{"type":"string"},
              "begin_ms":{"type":"integer"},
              "end_ms":{"type":"integer"},
              "description":{"type":"string"},
              "calendar_id":{"type":"integer","description":"Необязательно"}
            },"required":["title","begin_ms","end_ms"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowCalendar && hasWritePermission()

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (title.isEmpty()) return ToolResult(false, "Не указан title")
        val begin = args["begin_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан begin_ms")
        val end = args["end_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: return ToolResult(false, "Не указан end_ms")
        if (end <= begin) return ToolResult(false, "end_ms должен быть больше begin_ms")
        if (!hasWritePermission()) return ToolResult(false, "Нет разрешения на запись в календарь")

        val explicitCalendar = args["calendar_id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        val calendarId = explicitCalendar ?: writableCalendarId()
            ?: return ToolResult(false, "Нет календаря, доступного для записи")

        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, args["description"]?.jsonPrimitive?.contentOrNull)
            put(CalendarContract.Events.DTSTART, begin)
            put(CalendarContract.Events.DTEND, end)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
        return runCatching {
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return ToolResult(false, "Провайдер календаря отклонил событие")
            val id = ContentUris.parseId(uri)
            ToolResult(true, "Событие создано: id=$id, календарь=$calendarId, ${formatter().format(Date(begin))}")
        }.getOrElse { ToolResult(false, "Ошибка создания: ${it.message ?: it::class.simpleName}") }
    }

    private fun writableCalendarId(): Long? = runCatching {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
            "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
    }.getOrNull()

    private fun hasWritePermission() =
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun formatter() = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)
}
