/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.system

import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Cancellation-aware process wait. On coroutine cancellation the child is killed
 * before the caller unwinds, so a stopped request never leaves an orphan process.
 */
internal suspend fun Process.awaitExit(timeoutMs: Long): Boolean =
    suspendCancellableCoroutine { cont ->
        val waiter = Thread {
            val ok = runCatching { waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (cont.isActive) cont.resume(ok)
        }.apply {
            isDaemon = true
            name = "proc-wait"
            start()
        }
        cont.invokeOnCancellation {
            runCatching { destroyForcibly() }
            waiter.interrupt()
        }
    }