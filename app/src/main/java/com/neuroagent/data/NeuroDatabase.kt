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
    version = 2,
    exportSchema = false,
)
abstract class NeuroDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun tasks(): TaskDao
    abstract fun memories(): MemoryDao

    companion object {
        /**
         * v1 → v2 adds the parent link used by subagents. ALTER TABLE keeps existing
         * tasks (and their logs) instead of recreating the table.
         */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf(
            object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE tasks ADD COLUMN parentTaskId INTEGER")
                }
            },
        )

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
