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

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One chat message. Tool calls and image paths are JSON strings: they are a small,
 * write-only list from Room's point of view and a converter would add a dependency
 * without making any query possible.
 */
@Entity(tableName = "messages", indices = [Index("conversationId"), Index("createdAt")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String = DEFAULT_CONVERSATION,
    val role: String,
    val content: String? = null,
    val toolCallsJson: String = "[]",
    val toolCallId: String? = null,
    val imagePathsJson: String = "[]",
    val createdAt: Long = 0,
) {
    companion object { const val DEFAULT_CONVERSATION = "default" }
}

/** A user request tracked through the agent cycle. */
@Entity(tableName = "tasks", indices = [Index("state"), Index("createdAt"), Index("parentTaskId")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prompt: String,
    val state: String = TaskState.PENDING.name,
    val result: String? = null,
    val error: String? = null,
    /** Set when the task was started by another task (a subagent). */
    val parentTaskId: Long? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** One tool invocation inside a task, kept so the log survives a process restart. */
@Entity(
    tableName = "task_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId")],
)
data class TaskStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val stepIndex: Int,
    val toolName: String,
    val argumentsJson: String,
    val resultContent: String,
    val success: Boolean,
    val createdAt: Long = 0,
)

/** A durable fact or preference the agent may reuse across conversations. */
@Entity(tableName = "memories", indices = [Index("kind"), Index("scope")])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String = MemoryKind.FACT,
    val text: String,
    /** LOCAL never leaves the device; SYNC is eligible for a future server sync. */
    val scope: String = MemoryScope.LOCAL,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

object MemoryKind {
    const val FACT = "fact"
    const val PREFERENCE = "preference"
    val ALL = listOf(FACT, PREFERENCE)
}

object MemoryScope {
    const val LOCAL = "local"
    const val SYNC = "sync"
    val ALL = listOf(LOCAL, SYNC)
}
