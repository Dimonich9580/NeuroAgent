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

/**
 * Lifecycle of one user request. Transitions are enforced in [canMoveTo] so a late
 * cancellation cannot overwrite a finished task and a restarted process cannot resurrect
 * a run it no longer owns.
 */
enum class TaskState {
    PENDING,
    RUNNING,
    CANCELLED,
    FAILED,
    DONE;

    val isTerminal: Boolean get() = this == CANCELLED || this == FAILED || this == DONE

    fun canMoveTo(next: TaskState): Boolean = when (this) {
        PENDING -> next == RUNNING || next == CANCELLED || next == FAILED
        RUNNING -> next == DONE || next == FAILED || next == CANCELLED
        CANCELLED, FAILED, DONE -> false
    }

    companion object {
        fun parse(raw: String): TaskState = entries.firstOrNull { it.name == raw } ?: FAILED
    }
}

/** Why a task ended, so the UI and the log can tell cancellation from a crash. */
object TaskEndReason {
    const val CANCELLED_BY_USER = "cancelled by user"
    const val INTERRUPTED = "interrupted by process restart"
    const val STEP_LIMIT = "step limit reached"
}
