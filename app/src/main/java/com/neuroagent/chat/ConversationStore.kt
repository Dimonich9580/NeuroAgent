/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.chat

import com.neuroagent.ai.ChatMessage
import com.neuroagent.ai.Role
import com.neuroagent.ai.ToolCall
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Flat on-disk shape of one conversation. Versioned so phase 3 can migrate these rows
 * into Room without guessing what the old layout meant.
 */
@Serializable
data class Transcript(
    val version: Int = VERSION,
    val messages: List<MessageDto> = emptyList(),
    val items: List<ItemDto> = emptyList(),
) {
    companion object { const val VERSION = 1 }
}

@Serializable
data class MessageDto(
    val role: String,
    val content: String? = null,
    val toolCalls: List<ToolCallDto> = emptyList(),
    val toolCallId: String? = null,
    val imagePaths: List<String> = emptyList(),
)

@Serializable
data class ToolCallDto(val id: String, val name: String, val argumentsJson: String)

/** Mirror of ui.UiItem, kept separate so the UI model can change without a migration. */
@Serializable
data class ItemDto(
    val kind: String,
    val text: String = "",
    val reasoning: String = "",
    val name: String = "",
    val args: String = "",
    val result: String? = null,
    val ok: Boolean? = null,
    val imagePaths: List<String> = emptyList(),
    val step: Int = 0,
    val totalSteps: Int = 0,
)

fun ChatMessage.toDto() = MessageDto(
    role = role.name,
    content = content,
    toolCalls = toolCalls.map { ToolCallDto(it.id, it.name, it.argumentsJson) },
    toolCallId = toolCallId,
    imagePaths = imagePaths,
)

fun MessageDto.toDomain(): ChatMessage = ChatMessage(
    role = runCatching { Role.valueOf(role) }.getOrDefault(Role.USER),
    content = content,
    toolCalls = toolCalls.map { ToolCall(it.id, it.name, it.argumentsJson) },
    toolCallId = toolCallId,
    imagePaths = imagePaths,
)

/**
 * Persists the live conversation so a process kill (or the user swiping the task away)
 * does not lose it. Writes land in a temp file and are renamed over the target: a crash
 * mid-write leaves the previous transcript intact rather than a truncated one.
 *
 * Phase 2 scope is deliberately messages only — no tasks, no memory. Phase 3 moves this
 * data into Room and keeps this class as the compatibility reader.
 */
class ConversationStore(private val dir: File) {

    private val file = File(dir, "transcript.json")
    private val tmp = File(dir, "transcript.json.tmp")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    /** Returns an empty transcript when nothing was saved or the file is unreadable. */
    fun load(): Transcript = runCatching {
        if (!file.isFile) return Transcript()
        val parsed = json.decodeFromString<Transcript>(file.readText())
        // Unknown future versions are ignored rather than half-applied.
        if (parsed.version > Transcript.VERSION) Transcript() else parsed
    }.getOrDefault(Transcript())

    fun save(transcript: Transcript): Boolean = runCatching {
        dir.mkdirs()
        tmp.writeText(json.encodeToString(transcript))
        // renameTo does not replace on all filesystems; delete first.
        if (file.exists() && !file.delete()) return false
        tmp.renameTo(file)
    }.getOrDefault(false)

    fun clear(): Boolean = runCatching { file.delete() || !file.exists() }.getOrDefault(false)
}
