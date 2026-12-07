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
class TaskRepository(private val db: NeuroDatabase) : com.neuroagent.agent.TaskSink {

    private val tasks get() = db.tasks()

    override suspend fun create(
        prompt: String,
        parentId: Long?,
        now: Long,
    ): Long = tasks.insert(
        TaskEntity(
            prompt = prompt,
            state = TaskState.PENDING.name,
            parentTaskId = parentId,
            createdAt = now,
            updatedAt = now,
        ),
    )

    override suspend fun markRunning(id: Long, now: Long) {
        move(id, TaskState.RUNNING, now = now)
    }

    override suspend fun appendStep(
        taskId: Long,
        stepIndex: Int,
        call: ToolCall,
        result: ToolResult,
        now: Long,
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

    override suspend fun finish(
        id: Long,
        state: TaskState,
        result: String?,
        error: String?,
        now: Long,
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

    override suspend fun byId(id: Long): TaskEntity? = tasks.byId(id)

    override suspend fun recent(limit: Int): List<TaskEntity> = tasks.recent(limit)

    fun observeRecent(limit: Int = 50): Flow<List<TaskEntity>> = tasks.observeRecent(limit)

    suspend fun steps(taskId: Long): List<TaskStepEntity> = tasks.steps(taskId)
}
