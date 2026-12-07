/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.data

import com.neuroagent.ai.ChatMessage
import com.neuroagent.ai.Role
import com.neuroagent.ai.ToolCall
import com.neuroagent.chat.ConversationStore
import com.neuroagent.chat.Transcript
import com.neuroagent.chat.toDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Room-backed message history. The JSON transcript stays the compatibility reader for the
 * UI items produced by the phase 2 store; on first launch its messages are copied here and
 * from then on Room is the source of truth for the model history.
 */
class ConversationRepository(
    private val db: NeuroDatabase,
    private val legacy: ConversationStore,
) {
    private val dao get() = db.messages()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Imports the phase 2 transcript once when Room is still empty. */
    suspend fun importLegacyIfEmpty(): Int {
        if (dao.count() > 0) return 0
        val messages = legacy.load().messages
        if (messages.isEmpty()) return 0
        messages.forEach { dto ->
            dao.insert(
                MessageEntity(
                    role = dto.role,
                    content = dto.content,
                    toolCallsJson = json.encodeToString(
                        JsonArray.serializer(),
                        JsonArray(dto.toolCalls.map { call ->
                            buildJsonObject {
                                put("id", JsonPrimitive(call.id))
                                put("name", JsonPrimitive(call.name))
                                put("argumentsJson", JsonPrimitive(call.argumentsJson))
                            }
                        }),
                    ),
                    toolCallId = dto.toolCallId,
                    imagePathsJson = json.encodeToString(
                        JsonArray.serializer(),
                        JsonArray(dto.imagePaths.map { JsonPrimitive(it) }),
                    ),
                ),
            )
        }
        return messages.size
    }

    suspend fun append(message: ChatMessage, conversationId: String = MessageEntity.DEFAULT_CONVERSATION) {
        dao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = message.role.name,
                content = message.content,
                toolCallsJson = json.encodeToString(
                    JsonArray.serializer(),
                    JsonArray(message.toolCalls.map { it.toJson() }),
                ),
                toolCallId = message.toolCallId,
                imagePathsJson = json.encodeToString(
                    JsonArray.serializer(),
                    JsonArray(message.imagePaths.map { JsonPrimitive(it) }),
                ),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    /** Replays the stored messages in the same shape the loop consumes. */
    suspend fun load(conversationId: String = MessageEntity.DEFAULT_CONVERSATION): List<ChatMessage> =
        dao.forConversation(conversationId).map { it.toDomain() }

    suspend fun clear(conversationId: String = MessageEntity.DEFAULT_CONVERSATION) = dao.clear(conversationId)

    fun transcriptFromLegacy(): Transcript = legacy.load()

    private fun MessageEntity.toDomain(): ChatMessage = ChatMessage(
        role = Role.entries.firstOrNull { it.name == role } ?: Role.USER,
        content = content,
        toolCalls = runCatching {
            json.parseToJsonElement(toolCallsJson).jsonArray.map { element ->
                val obj = element.jsonObject
                ToolCall(
                    id = obj["id"]?.jsonPrimitive?.content ?: "",
                    name = obj["name"]?.jsonPrimitive?.content ?: "",
                    argumentsJson = obj["argumentsJson"]?.jsonPrimitive?.content ?: "{}",
                )
            }
        }.getOrDefault(emptyList()),
        toolCallId = toolCallId,
        imagePaths = runCatching {
            json.parseToJsonElement(imagePathsJson).jsonArray.map { it.jsonPrimitive.content }
        }.getOrDefault(emptyList()),
    )

    private fun ToolCall.toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("name", JsonPrimitive(name))
        put("argumentsJson", JsonPrimitive(argumentsJson))
    }
}

private val kotlinx.serialization.json.JsonElement.jsonPrimitive
    get() = this as JsonPrimitive
