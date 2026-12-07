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

import com.neuroagent.ai.ToolCall
import com.neuroagent.agent.ToolResult
import kotlinx.coroutines.flow.Flow

/**
 * Persists the task lifecycle around one agent run. The agent loop stays free of storage:
 * it emits events, and the view model feeds them here.
 */
class TaskRepository(private val db: NeuroDatabase) {

    private val tasks get() = db.tasks()

    suspend fun create(prompt: String, now: Long = System.currentTimeMillis()): Long =
        tasks.insert(TaskEntity(prompt = prompt, state = TaskState.PENDING.name, createdAt = now, updatedAt = now))

    suspend fun markRunning(id: Long, now: Long = System.currentTimeMillis()) {
        move(id, TaskState.RUNNING, now = now)
    }

    suspend fun appendStep(
        taskId: Long,
        stepIndex: Int,
        call: ToolCall,
        result: ToolResult,
        now: Long = System.currentTimeMillis(),
    ) {
        tasks.insertStep(
            TaskStepEntity(
                taskId = taskId,
                stepIndex = stepIndex,
                toolName = call.name,
                argumentsJson = call.argumentsJson,
                resultContent = result.content,
                success = result.ok,
                createdAt = now,
            ),
        )
    }

    suspend fun finish(
        id: Long,
        state: TaskState,
        result: String? = null,
        error: String? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        val current = tasks.byId(id) ?: return
        // A late callback must not overwrite a terminal state.
        if (!TaskState.parse(current.state).canMoveTo(state)) return
        tasks.updateState(id, state.name, result, error, now)
    }

    private suspend fun move(id: Long, next: TaskState, now: Long) {
        val current = tasks.byId(id) ?: return
        if (!TaskState.parse(current.state).canMoveTo(next)) return
        tasks.updateState(id, next.name, null, null, now)
    }

    /**
     * Called once on application start: any task left RUNNING belongs to a process that
     * died, so it can never finish on its own.
     */
    suspend fun recoverInterrupted(now: Long = System.currentTimeMillis()): Int =
        tasks.failRunning(
            failed = TaskState.FAILED.name,
            running = TaskState.RUNNING.name,
            reason = TaskEndReason.INTERRUPTED,
            now = now,
        )

    suspend fun recent(limit: Int = 50): List<TaskEntity> = tasks.recent(limit)

    fun observeRecent(limit: Int = 50): Flow<List<TaskEntity>> = tasks.observeRecent(limit)

    suspend fun steps(taskId: Long): List<TaskStepEntity> = tasks.steps(taskId)
}
