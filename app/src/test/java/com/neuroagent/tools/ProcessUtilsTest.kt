/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.tools

import com.neuroagent.system.awaitExit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the cancellation contract of shell-backed tools: cancel kills the child, it does not wait out the timeout. */
class ProcessUtilsTest {

    /** Stand-in for a long-running shell command. The OS call is what matters, not the shell. */
    private fun spawnSleeper(): Process {
        val cmd = if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
            listOf("cmd.exe", "/c", "ping -n 60 127.0.0.1 > NUL")
        } else {
            listOf("sh", "-c", "sleep 30")
        }
        return ProcessBuilder(cmd).redirectErrorStream(true).start()
    }

    @Test
    fun cancellationKillsTheChildProcess() {
        runBlocking {
            val process = spawnSleeper()
            val job = launch(Dispatchers.IO) {
                // 60 s budget: far longer than the test would ever wait if cancellation is ignored.
                process.awaitExit(60_000)
            }
            Thread.sleep(200) // let the waiter thread reach waitFor()
            job.cancel()
            val exited = withTimeoutOrNull(5_000) {
                job.join()
                process.waitFor()
                true
            } ?: false
            assertTrue("child must be dead after job.cancel()", exited)
            runCatching { process.destroyForcibly() }
        }
    }

    @Test
    fun timeoutReturnsFalseInsteadOfHanging() {
        runBlocking {
            val process = spawnSleeper()
            try {
                val finished = withContext(Dispatchers.IO) { process.awaitExit(300) }
                assertFalse("a 30 s sleep must not report finished after a 300 ms budget", finished)
            } finally {
                process.destroyForcibly()
            }
        }
    }
}
