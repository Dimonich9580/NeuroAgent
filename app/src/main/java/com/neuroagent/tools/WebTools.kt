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
import com.neuroagent.net.HtmlText
import com.neuroagent.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Key-less search through DuckDuckGo's HTML endpoint. There is no official free API,
 * so the result page is parsed; [HtmlText.parseDuckDuckGo] is the part tests can pin.
 */
class WebSearchTool(
    private val settings: SettingsStore,
    private val http: OkHttpClient,
) : Tool {
    override val spec = ToolSpec(
        name = "web_search",
        description = "Ищет в интернете и возвращает заголовки, ссылки и фрагменты. Каждый результат содержит URL-источник.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "query":{"type":"string"},
              "limit":{"type":"integer","description":"1..8, по умолчанию 5"}
            },"required":["query"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowWeb

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) return ToolResult(false, "Пустой запрос")
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 8)
        return withContext(Dispatchers.IO) {
            runCatching {
                val url = "https://html.duckduckgo.com/html/?q=" + java.net.URLEncoder.encode(query, "UTF-8")
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "ru,en;q=0.8")
                    .get()
                    .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching ToolResult(false, "Поиск вернул HTTP ${response.code}")
                    val body = response.body?.string().orEmpty()
                    val hits = HtmlText.parseDuckDuckGo(body, limit)
                    if (hits.isEmpty()) {
                        ToolResult(false, "Ничего не найдено или страница поиска изменилась")
                    } else {
                        ToolResult(
                            true,
                            hits.joinToString("\n\n") { hit ->
                                "${hit.title}\n${hit.url}\n${hit.snippet}"
                            },
                        )
                    }
                }
            }.getOrElse { ToolResult(false, "Ошибка поиска: ${it.message ?: it::class.simpleName}") }
        }
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Android 14) NeuroAgent/0.1.1"
    }
}

/** Fetches one page and reduces it to readable text; the URL is always echoed as a source. */
class WebFetchTool(
    private val settings: SettingsStore,
    private val http: OkHttpClient,
) : Tool {
    override val spec = ToolSpec(
        name = "web_fetch",
        description = "Загружает страницу по http(s) и возвращает очищенный текст с указанием источника.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "url":{"type":"string"},
              "max_chars":{"type":"integer","description":"По умолчанию 12000"}
            },"required":["url"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowWeb

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson) as? JsonObject
            ?: return ToolResult(false, "Некорректные аргументы")
        val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (!HtmlText.isFetchable(url)) return ToolResult(false, "Разрешены только http(s)-адреса")
        val maxChars = (args["max_chars"]?.jsonPrimitive?.intOrNull ?: DEFAULT_CHARS).coerceIn(500, MAX_CHARS)
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching ToolResult(false, "HTTP ${response.code}: $url")
                    val source = response.body?.source()
                    val bytes = source?.readByteArray(MAX_BYTES) ?: ByteArray(0)
                    val text = HtmlText.strip(String(bytes, Charsets.UTF_8)).take(maxChars)
                    ToolResult(true, "Источник: $url\n\n$text")
                }
            }.getOrElse { ToolResult(false, "Ошибка загрузки: ${it.message ?: it::class.simpleName}") }
        }
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Android 14) NeuroAgent/0.1.1"
        const val DEFAULT_CHARS = 12_000
        const val MAX_CHARS = 40_000
        const val MAX_BYTES = 512 * 1024L
    }
}
