/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.agent

import com.neuroagent.ai.ChatMessage
import com.neuroagent.ai.Role
import com.neuroagent.ai.ToolCall
import com.neuroagent.data.TaskEndReason
import com.neuroagent.data.TaskEntity
import com.neuroagent.data.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Storage the manager needs; [com.neuroagent.data.TaskRepository] is the real one. */
interface TaskSink {
    suspend fun create(prompt: String, parentId: Long?, now: Long): Long
    suspend fun markRunning(id: Long, now: Long)
    suspend fun appendStep(taskId: Long, stepIndex: Int, call: ToolCall, result: ToolResult, now: Long)
    suspend fun finish(id: Long, state: TaskState, result: String?, error: String?, now: Long)
    suspend fun byId(id: Long): TaskEntity?
    suspend fun recent(limit: Int): List<TaskEntity>
}

/**
 * Runs independent agent tasks in the application scope. A subagent has its own task row
 * and can be stopped individually; the parent keeps running. Progress is written through
 * [TaskSink] so a process kill leaves a FAILED row, not a silent orphan.
 */
class SubagentManager(
    private val sink: TaskSink,
    private val newAgent: () -> AgentLoop,
    private val systemPrompt: () -> String,
    private val scope: CoroutineScope,
) {
    private val jobs = ConcurrentHashMap<Long, Job>()

    /** Starts a task and returns its id immediately; the run continues in the background. */
    suspend fun start(
        prompt: String,
        parentId: Long? = null,
        onFinished: ((TaskEntity) -> Unit)? = null,
    ): Long {
        val now = System.currentTimeMillis()
        val id = sink.create(prompt, parentId, now)
        sink.markRunning(id, now)
        jobs[id] = scope.launch { run(id, prompt, onFinished) }
        return id
    }

    private suspend fun run(id: Long, prompt: String, onFinished: ((TaskEntity) -> Unit)? = null) {
        val history = listOf(
            ChatMessage(Role.SYSTEM, systemPrompt()),
            ChatMessage(Role.USER, prompt),
        )
        var step = 0
        try {
            newAgent().run(history).collect { event ->
                when (event) {
                    is AgentEvent.Step -> step = event.index
                    is AgentEvent.ToolFinished -> sink.appendStep(
                        id,
                        step,
                        event.call,
                        event.result,
                        System.currentTimeMillis(),
                    )
                    is AgentEvent.Done -> sink.finish(
                        id,
                        TaskState.DONE,
                        event.finalText,
                        null,
                        System.currentTimeMillis(),
                    )
                    is AgentEvent.Error -> sink.finish(
                        id,
                        TaskState.FAILED,
                        null,
                        event.message,
                        System.currentTimeMillis(),
                    )
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            sink.finish(id, TaskState.CANCELLED, null, TaskEndReason.CANCELLED_BY_USER, System.currentTimeMillis())
            throw e
        } catch (e: Exception) {
            sink.finish(id, TaskState.FAILED, null, e.message ?: e::class.java.simpleName, System.currentTimeMillis())
        } finally {
            jobs.remove(id)
            if (onFinished != null) {
                runCatching { sink.byId(id)?.let(onFinished) }
            }
        }
    }

    fun stop(id: Long): Boolean {
        val job = jobs.remove(id) ?: return false
        job.cancel()
        return true
    }

    fun isRunning(id: Long): Boolean = jobs.containsKey(id)

    fun runningCount(): Int = jobs.size

    suspend fun status(id: Long): TaskEntity? = sink.byId(id)

    suspend fun recent(limit: Int = 20): List<TaskEntity> = sink.recent(limit)
}

/** Longest prompt accepted for a subagent; prevents a runaway model from queueing novels. */
const val MAX_SUBAGENT_PROMPT = 2000
