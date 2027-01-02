/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent

import android.app.Application
import android.content.ComponentCallbacks2
import com.neuroagent.agent.AgentLoop
import com.neuroagent.agent.SubagentManager
import com.neuroagent.agent.ToolRegistry
import com.neuroagent.chat.ConversationStore
import com.neuroagent.data.ConversationRepository
import com.neuroagent.data.MemoryRepository
import com.neuroagent.data.NeuroDatabase
import com.neuroagent.data.TaskRepository
import com.neuroagent.llm.ProviderRouter
import com.neuroagent.mcp.McpManager
import com.neuroagent.settings.SettingsStore
import com.neuroagent.tools.ActionExecutorTool
import com.neuroagent.tools.CalendarCreateTool
import com.neuroagent.tools.CalendarListTool
import com.neuroagent.tools.FileListTool
import com.neuroagent.tools.FileReadTool
import com.neuroagent.tools.FileWriteTool
import com.neuroagent.tools.MemorySaveTool
import com.neuroagent.tools.MemorySearchTool
import com.neuroagent.tools.SafeFiles
import com.neuroagent.tools.ScheduleCancelTool
import com.neuroagent.tools.ScheduleListTool
import com.neuroagent.tools.ScheduleTaskTool
import com.neuroagent.tools.ScreenReaderTool
import com.neuroagent.tools.ShellExecutorTool
import com.neuroagent.tools.ShizukuControllerTool
import com.neuroagent.tools.SubagentStartTool
import com.neuroagent.tools.SubagentStatusTool
import com.neuroagent.tools.SubagentStopTool
import com.neuroagent.tools.WebFetchTool
import com.neuroagent.tools.WebSearchTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Manual dependency container: small app, no DI framework (fewer deps for F-Droid audit). */
class NeuroAgentApp : Application() {

    val settings: SettingsStore by lazy { SettingsStore(this) }

    val database: NeuroDatabase by lazy { NeuroDatabase.get(this) }

    val tasks: TaskRepository by lazy { TaskRepository(database) }

    val memories: MemoryRepository by lazy { MemoryRepository(database) }

    val conversations: ConversationRepository by lazy {
        ConversationRepository(database, ConversationStore(File(filesDir, "chat")))
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // A task still marked RUNNING belongs to a process that no longer exists, and the
        // phase 2 transcript has to reach Room exactly once.
        ioScope.launch {
            // Each boot step is isolated: a broken Room DB or an MCP server must not
            // take the process down before the first frame (v2 crash-on-launch).
            runCatching { tasks.recoverInterrupted() }
                .onFailure { android.util.Log.w("NeuroAgentApp", "recoverInterrupted failed", it) }
            runCatching { conversations.importLegacyIfEmpty() }
                .onFailure { android.util.Log.w("NeuroAgentApp", "importLegacyIfEmpty failed", it) }
            // A configured MCP server is useless until the handshake succeeds, so the
            // tool list is refreshed once per process start.
            runCatching {
                if (settings.allowMcp && settings.mcpServers.isNotEmpty()) mcp.refresh()
            }.onFailure { android.util.Log.w("NeuroAgentApp", "mcp refresh failed", it) }
        }
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS) // long gaps are normal while a model thinks
            .retryOnConnectionFailure(true)
            .build()
    }

    val router: ProviderRouter by lazy { ProviderRouter(settings, http) }

    val mcp: McpManager by lazy { McpManager(settings, http) }

    val subagents: SubagentManager by lazy {
        SubagentManager(
            sink = tasks,
            newAgent = { newAgent() },
            systemPrompt = { settings.systemPrompt },
            scope = ioScope,
        )
    }

    val registry: ToolRegistry by lazy {
        val files = SafeFiles(this, settings)
        ToolRegistry(
            listOf(
                ScreenReaderTool(settings),
                ActionExecutorTool(settings),
                ShellExecutorTool(settings),
                ShizukuControllerTool(settings),
                FileReadTool(settings, files),
                FileWriteTool(settings, files),
                FileListTool(settings, files),
                MemorySaveTool(settings, memories),
                MemorySearchTool(settings, memories),
                SubagentStartTool(settings, subagents),
                SubagentStatusTool(settings, subagents),
                SubagentStopTool(settings, subagents),
                WebSearchTool(settings, http),
                WebFetchTool(settings, http),
                CalendarListTool(this, settings),
                CalendarCreateTool(this, settings),
                ScheduleTaskTool(this, settings),
                ScheduleListTool(this, settings),
                ScheduleCancelTool(this, settings),
            ),
            dynamic = { mcp.tools() },
        )
    }

    fun newAgent(): AgentLoop = AgentLoop(router, registry)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            router.release()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        router.release()
    }
}
