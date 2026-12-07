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

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY id ASC")
    suspend fun forConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)

    @Query("DELETE FROM messages")
    suspend fun clearAll()
}

@Dao
interface TaskDao {
    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Query("UPDATE tasks SET state = :state, result = :result, error = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateState(id: Long, state: String, result: String?, error: String?, updatedAt: Long)

    @Query("UPDATE tasks SET state = :failed, error = :reason, updatedAt = :now WHERE state = :running")
    suspend fun failRunning(failed: String, running: String, reason: String, now: Long): Int

    @Query("SELECT * FROM tasks ORDER BY id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<TaskEntity>

    @Query("SELECT * FROM tasks ORDER BY id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun byId(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE parentTaskId = :parentId ORDER BY id DESC")
    suspend fun childrenOf(parentId: Long): List<TaskEntity>

    @Insert
    suspend fun insertStep(step: TaskStepEntity): Long

    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY stepIndex ASC")
    suspend fun steps(taskId: Long): List<TaskStepEntity>
}

@Dao
interface MemoryDao {
    @Insert
    suspend fun insert(memory: MemoryEntity): Long

    @Query("UPDATE memories SET text = :text, kind = :kind, scope = :scope, updatedAt = :updatedAt WHERE id = :id")
    suspend fun update(id: Long, text: String, kind: String, scope: String, updatedAt: Long)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE (:kind IS NULL OR kind = :kind) AND text LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun search(query: String, kind: String?): List<MemoryEntity>
}
