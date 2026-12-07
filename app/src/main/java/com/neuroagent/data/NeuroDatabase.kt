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

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Local store. Exported schema is deliberately off: the version plus explicit
 * migrations in [NeuroDatabase.MIGRATIONS] is the source of truth, and shipping the
 * generated JSON would leak build paths into the APK.
 */
@Database(
    entities = [MessageEntity::class, TaskEntity::class, TaskStepEntity::class, MemoryEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class NeuroDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun tasks(): TaskDao
    abstract fun memories(): MemoryDao

    companion object {
        /**
         * No migrations yet (version 1). When the schema changes, add a Migration here
         * and bump the version: dropping the database would lose the chat and task log.
         */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = emptyArray()

        @Volatile
        private var instance: NeuroDatabase? = null

        fun get(context: Context): NeuroDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NeuroDatabase::class.java,
                    "neuroagent.db",
                )
                    .addMigrations(*MIGRATIONS)
                    .build()
                    .also { instance = it }
            }
    }
}
