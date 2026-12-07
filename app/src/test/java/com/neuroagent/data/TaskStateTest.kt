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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStateTest {

    @Test
    fun pendingMayStartOrBeAbortedButNotFinish() {
        assertTrue(TaskState.PENDING.canMoveTo(TaskState.RUNNING))
        assertTrue(TaskState.PENDING.canMoveTo(TaskState.CANCELLED))
        assertTrue(TaskState.PENDING.canMoveTo(TaskState.FAILED))
        assertFalse(TaskState.PENDING.canMoveTo(TaskState.DONE))
    }

    @Test
    fun runningMayEndInAnyTerminalState() {
        assertTrue(TaskState.RUNNING.canMoveTo(TaskState.DONE))
        assertTrue(TaskState.RUNNING.canMoveTo(TaskState.FAILED))
        assertTrue(TaskState.RUNNING.canMoveTo(TaskState.CANCELLED))
        assertFalse(TaskState.RUNNING.canMoveTo(TaskState.PENDING))
    }

    @Test
    fun terminalStatesNeverMoveAgain() {
        TaskState.entries.filter { it.isTerminal }.forEach { state ->
            TaskState.entries.forEach { next ->
                assertFalse("$state -> $next must be rejected", state.canMoveTo(next))
            }
        }
    }

    @Test
    fun unknownStoredStateReadsAsFailed() {
        assertEquals(TaskState.FAILED, TaskState.parse("WHATEVER"))
        assertEquals(TaskState.RUNNING, TaskState.parse("RUNNING"))
    }
}
