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

import kotlinx.coroutines.flow.Flow

/**
 * Facts and preferences that outlive a conversation. Scope is explicit: LOCAL rows never
 * leave the device, SYNC rows are the only ones a future synchronisation may upload.
 */
class MemoryRepository(private val db: NeuroDatabase) {

    private val memories get() = db.memories()

    suspend fun add(
        text: String,
        kind: String = MemoryKind.FACT,
        scope: String = MemoryScope.LOCAL,
        now: Long = System.currentTimeMillis(),
    ): Long {
        val clean = normalize(text)
        require(clean.isNotEmpty()) { "Memory text is empty" }
        require(kind in MemoryKind.ALL) { "Unknown memory kind: $kind" }
        require(scope in MemoryScope.ALL) { "Unknown memory scope: $scope" }
        return memories.insert(
            MemoryEntity(kind = kind, text = clean, scope = scope, createdAt = now, updatedAt = now),
        )
    }

    suspend fun update(
        id: Long,
        text: String,
        kind: String,
        scope: String,
        now: Long = System.currentTimeMillis(),
    ) {
        val clean = normalize(text)
        require(clean.isNotEmpty()) { "Memory text is empty" }
        require(kind in MemoryKind.ALL) { "Unknown memory kind: $kind" }
        require(scope in MemoryScope.ALL) { "Unknown memory scope: $scope" }
        memories.update(id, clean, kind, scope, now)
    }

    suspend fun delete(id: Long) = memories.delete(id)

    /** Case-insensitive substring search; an empty query returns everything. */
    suspend fun search(query: String, kind: String? = null): List<MemoryEntity> =
        memories.search(normalize(query), kind?.takeIf { it in MemoryKind.ALL })

    fun observeAll(): Flow<List<MemoryEntity>> = memories.observeAll()

    private fun normalize(value: String) = value.trim().replace(Regex("\\s+"), " ")
}
