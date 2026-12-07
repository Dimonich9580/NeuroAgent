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
import android.net.Uri
import android.provider.DocumentsContract
import com.neuroagent.agent.Tool
import com.neuroagent.agent.ToolResult
import com.neuroagent.ai.ToolSpec
import com.neuroagent.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Confines file access to locations the user actually granted: the app's own directories
 * plus SAF trees picked in Settings. A path outside those roots is rejected before any
 * I/O happens, so a prompt injection cannot read /sdcard or /data.
 */
class SafeFiles(private val context: Context, private val settings: SettingsStore) {

    fun isAllowed(uriString: String): Boolean {
        if (uriString.isBlank()) return false
        val lower = uriString.lowercase()
        if (lower.startsWith("content://")) {
            return settings.fileRoots.any { root -> lower.startsWith(root.lowercase()) }
        }
        val canonical = runCatching { File(uriString).canonicalFile }.getOrNull() ?: return false
        val roots = buildList {
            add(context.filesDir.canonicalFile)
            add(context.cacheDir.canonicalFile)
            context.getExternalFilesDir(null)?.let { add(it.canonicalFile) }
        }
        return roots.any { root -> canonical == root || canonical.path.startsWith(root.path + File.separator) }
    }

    fun read(uriString: String, maxBytes: Int): String {
        if (!isAllowed(uriString)) return "Отказано: путь вне разрешённых папок"
        return runCatching {
            if (uriString.lowercase().startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                    String(readLimited(input, maxBytes), Charsets.UTF_8)
                } ?: "Не удалось открыть документ"
            } else {
                val file = File(uriString)
                if (!file.isFile) "Файл не найден"
                else file.inputStream().use { String(readLimited(it, maxBytes), Charsets.UTF_8) }
            }
        }.getOrElse { "Ошибка чтения: ${it.message ?: it::class.simpleName}" }
    }

    /** Streams at most [limit] bytes: readNBytes is API 33+, minSdk here is 26. */
    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(minOf(limit, 8192))
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (total < limit) {
            val want = minOf(buffer.size, limit - total)
            val read = input.read(buffer, 0, want)
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    fun write(uriString: String, content: String, append: Boolean): Boolean {
        if (!isAllowed(uriString)) return false
        return runCatching {
            if (uriString.lowercase().startsWith("content://")) {
                val mode = if (append) "wa" else "wt"
                context.contentResolver.openOutputStream(Uri.parse(uriString), mode)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    true
                } ?: false
            } else {
                val file = File(uriString)
                file.parentFile?.mkdirs()
                if (append) file.appendText(content) else file.writeText(content)
                true
            }
        }.getOrDefault(false)
    }

    fun list(uriString: String): String {
        if (!isAllowed(uriString)) return "Отказано: путь вне разрешённых папок"
        return runCatching {
            if (uriString.lowercase().startsWith("content://")) {
                val tree = Uri.parse(uriString)
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree,
                    DocumentsContract.getDocumentId(tree),
                )
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                )
                val rows = mutableListOf<String>()
                context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(0)
                        val mime = cursor.getString(1)
                        val size = cursor.getLong(2)
                        rows += if (mime == DocumentsContract.Document.MIME_TYPE_DIR) "$name/" else "$name ($size B)"
                    }
                }
                rows.joinToString("\n").ifEmpty { "(пусто)" }
            } else {
                val dir = File(uriString)
                if (!dir.isDirectory) "Не папка"
                else dir.listFiles()?.sortedBy { it.name }
                    ?.joinToString("\n") { f -> if (f.isDirectory) "${f.name}/" else "${f.name} (${f.length()} B)" }
                    .orEmpty().ifEmpty { "(пусто)" }
            }
        }.getOrElse { "Ошибка чтения каталога: ${it.message ?: it::class.simpleName}" }
    }
}

class FileReadTool(
    private val settings: SettingsStore,
    private val files: SafeFiles,
) : Tool {
    override val spec = ToolSpec(
        name = "file_read",
        description = "Читает текстовый файл только из разрешённых папок (filesDir, кэш приложения, SAF-корни).",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "path":{"type":"string","description":"Абсолютный путь или content:// URI"},
              "max_bytes":{"type":"integer","description":"Лимит чтения, по умолчанию 32768"}
            },"required":["path"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowFileAccess

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson).let { it as? JsonObject ?: return ToolResult(false, "Некорректные аргументы") }
        val path = args["path"]?.jsonPrimitive?.contentOrNull ?: return ToolResult(false, "Не указан path")
        val max = args["max_bytes"]?.jsonPrimitive?.intOrNull ?: DEFAULT_MAX_BYTES
        val text = files.read(path, max.coerceIn(1, MAX_BYTES))
        return ToolResult(!text.startsWith("Отказано") && !text.startsWith("Ошибка") && text != "Файл не найден", text)
    }

    private companion object {
        const val DEFAULT_MAX_BYTES = 32 * 1024
        const val MAX_BYTES = 256 * 1024
    }
}

class FileWriteTool(
    private val settings: SettingsStore,
    private val files: SafeFiles,
) : Tool {
    override val spec = ToolSpec(
        name = "file_write",
        description = "Пишет текстовый файл в разрешённую папку. append=true дописывает в конец.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "path":{"type":"string"},
              "content":{"type":"string"},
              "append":{"type":"boolean","description":"По умолчанию false — перезапись"}
            },"required":["path","content"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowFileAccess

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson).let { it as? JsonObject ?: return ToolResult(false, "Некорректные аргументы") }
        val path = args["path"]?.jsonPrimitive?.contentOrNull ?: return ToolResult(false, "Не указан path")
        val content = args["content"]?.jsonPrimitive?.contentOrNull ?: return ToolResult(false, "Не указан content")
        val append = args["append"]?.jsonPrimitive?.booleanOrNull ?: false
        val ok = files.write(path, content, append)
        return ToolResult(ok, if (ok) "Записано ${content.length} символов" else "Отказано или ошибка записи")
    }
}

class FileListTool(
    private val settings: SettingsStore,
    private val files: SafeFiles,
) : Tool {
    override val spec = ToolSpec(
        name = "file_list",
        description = "Перечисляет содержимое разрешённой папки или SAF-корня.",
        parametersSchemaJson = """
            {"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}
        """.trimIndent(),
    )

    override fun isEnabled() = settings.allowFileAccess

    override suspend fun execute(argumentsJson: String): ToolResult {
        val args = Json.parseToJsonElement(argumentsJson).let { it as? JsonObject ?: return ToolResult(false, "Некорректные аргументы") }
        val path = args["path"]?.jsonPrimitive?.contentOrNull ?: return ToolResult(false, "Не указан path")
        val listing = files.list(path)
        return ToolResult(!listing.startsWith("Отказано") && !listing.startsWith("Ошибка"), listing)
    }
}
