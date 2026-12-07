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

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ScheduleEntry(
    val id: Long,
    val prompt: String,
    /** Epoch milliseconds in UTC; the UI converts to the local zone. */
    val atEpochMs: Long,
) {
    companion object { const val MAX_PROMPT = 2000 }
}

/**
 * One-shot scheduled agent requests. The file is versioned by shape, written atomically
 * and tolerant of corruption: a lost schedule must never crash the receiver, which runs
 * with no UI to show an error.
 */
class ScheduleStore(private val dir: File) {

    private val file = File(dir, "schedules.json")
    private val tmp = File(dir, "schedules.json.tmp")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): List<ScheduleEntry> = runCatching {
        if (!file.isFile) return emptyList()
        json.decodeFromString<List<ScheduleEntry>>(file.readText())
    }.getOrDefault(emptyList())

    fun add(prompt: String, atEpochMs: Long, now: Long = System.currentTimeMillis()): ScheduleEntry? {
        val clean = prompt.trim()
        if (clean.isEmpty() || clean.length > ScheduleEntry.MAX_PROMPT || atEpochMs <= now) return null
        val current = load()
        // Monotonic, but never below the current clock so ids stay meaningful in the log.
        val id = maxOf(now, (current.maxOfOrNull { it.id } ?: 0L) + 1)
        val entry = ScheduleEntry(id = id, prompt = clean, atEpochMs = atEpochMs)
        val next = current.filterNot { it.id == entry.id } + entry
        return if (save(next)) entry else null
    }

    fun remove(id: Long): Boolean {
        val current = load()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        return save(next)
    }

    /** Drops entries whose moment has passed without ever being fired. */
    fun prune(now: Long = System.currentTimeMillis()): List<ScheduleEntry> {
        val current = load()
        val future = current.filter { it.atEpochMs > now }
        if (future.size != current.size) save(future)
        return future
    }

    fun byId(id: Long): ScheduleEntry? = load().firstOrNull { it.id == id }

    private fun save(entries: List<ScheduleEntry>): Boolean = runCatching {
        dir.mkdirs()
        tmp.writeText(json.encodeToString(entries))
        if (file.exists() && !file.delete()) return false
        tmp.renameTo(file)
    }.getOrDefault(false)
}
