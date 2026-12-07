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
import com.neuroagent.ai.LlmClient
import com.neuroagent.ai.StreamEvent
import com.neuroagent.ai.ToolCall
import com.neuroagent.data.TaskEntity
import com.neuroagent.data.TaskState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SubagentManagerTest {

    private class FakeSink : TaskSink {
        val rows = mutableMapOf<Long, TaskEntity>()
        val steps = mutableListOf<Triple<Long, Int, String>>()
        private var next = 1L

        override suspend fun create(prompt: String, parentId: Long?, now: Long): Long {
            val id = next++
            rows[id] = TaskEntity(id = id, prompt = prompt, parentTaskId = parentId, createdAt = now, updatedAt = now)
            return id
        }

        override suspend fun markRunning(id: Long, now: Long) {
            rows[id] = rows.getValue(id).copy(state = TaskState.RUNNING.name, updatedAt = now)
        }

        override suspend fun appendStep(
            taskId: Long,
            stepIndex: Int,
            call: ToolCall,
            result: ToolResult,
            now: Long,
        ) {
            steps += Triple(taskId, stepIndex, call.name)
        }

        override suspend fun finish(id: Long, state: TaskState, result: String?, error: String?, now: Long) {
            rows[id] = rows.getValue(id).copy(
                state = state.name,
                result = result,
                error = error,
                updatedAt = now,
            )
        }

        override suspend fun byId(id: Long): TaskEntity? = rows[id]

        override suspend fun recent(limit: Int): List<TaskEntity> = rows.values.sortedByDescending { it.id }.take(limit)
    }

    private class FinalAnswer(private val answer: String) : LlmClient {
        override fun stream(messages: List<ChatMessage>, tools: List<com.neuroagent.ai.ToolSpec>): Flow<StreamEvent> =
            kotlinx.coroutines.flow.flow {
                emit(StreamEvent.ContentDelta(answer))
                emit(StreamEvent.Finished("stop"))
            }
    }

    private fun manager(
        sink: TaskSink,
        scope: kotlinx.coroutines.CoroutineScope,
        answer: String = "готово",
    ) = SubagentManager(
        sink = sink,
        newAgent = { AgentLoop(FinalAnswer(answer), ToolRegistry(emptyList())) },
        systemPrompt = { "system" },
        scope = scope,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun startRunsInBackgroundAndFinishesWithTheAnswer() = runTest {
        val sink = FakeSink()
        val manager = manager(sink, this)

        val id = manager.start("посчитай")
        advanceUntilIdle()

        val row = sink.byId(id)!!
        assertEquals(TaskState.DONE.name, row.state)
        assertEquals("готово", row.result)
        assertFalse(manager.isRunning(id))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun stopOnANonRunningTaskReportsFalse() = runTest {
        val manager = manager(FakeSink(), this)
        assertFalse(manager.stop(42))
    }

    @Test
    fun parentIdIsStoredForTraceability() = runTest {
        val sink = FakeSink()
        val manager = manager(sink, this)
        val id = manager.start("child", parentId = 7)
        advanceUntilIdle()
        assertEquals(7L, sink.byId(id)!!.parentTaskId)
    }
}
