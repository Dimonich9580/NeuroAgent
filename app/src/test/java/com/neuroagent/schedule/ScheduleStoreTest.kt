/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScheduleStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store() = ScheduleStore(temp.newFolder("schedules"))

    @Test
    fun addPersistsAndSurvivesReload() {
        val dir = temp.newFolder("persist")
        val now = 1_000_000L
        val first = ScheduleStore(dir)
        val entry = first.add("напомни", now + 60_000, now)
        assertNotNull(entry)

        val second = ScheduleStore(dir)
        assertEquals(listOf(entry), second.load())
    }

    @Test
    fun pastOrEmptyEntriesAreRejected() {
        val store = store()
        assertNull(store.add("   ", 2_000, 1_000))
        assertNull(store.add("past", 500, 1_000))
        assertNull(store.add("too long".repeat(500), 2_000, 1_000))
    }

    @Test
    fun removeDropsOnlyTheRequestedEntry() {
        val store = store()
        val now = 1_000L
        val a = store.add("a", now + 1_000, now)!!
        val b = store.add("b", now + 2_000, now)!!
        assertTrue(store.remove(a.id))
        assertEquals(listOf(b), store.load())
        assertFalse(store.remove(999))
    }

    @Test
    fun pruneKeepsFutureEntriesOnly() {
        val store = store()
        val now = 1_000L
        store.add("soon", now + 500, now)
        store.add("later", now + 86_400_000, now)
        val future = store.prune(now = now + 1_000)
        assertEquals(1, future.size)
        assertEquals("later", future.single().prompt)
        assertEquals(1, store.load().size)
    }

    @Test
    fun corruptFileReadsAsEmptyAndNewEntriesStillWork() {
        val dir = temp.newFolder("corrupt")
        dir.resolve("schedules.json").writeText("{not json")
        val store = ScheduleStore(dir)
        assertTrue(store.load().isEmpty())
        assertNotNull(store.add("after", 2_000, 1_000))
        assertEquals(1, store.load().size)
    }
}
