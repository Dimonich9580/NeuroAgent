/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.neuroagent.NeuroAgentApp
import com.neuroagent.agent.AgentEvent
import com.neuroagent.ai.ChatMessage
import com.neuroagent.ai.Role
import com.neuroagent.chat.ConversationStore
import com.neuroagent.chat.ItemDto
import com.neuroagent.chat.Transcript
import com.neuroagent.chat.toDomain
import com.neuroagent.chat.toDto
import com.neuroagent.data.TaskEndReason
import com.neuroagent.data.TaskState
import com.neuroagent.system.AttachmentStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One item shown in the chat list. */
sealed interface UiItem {
    data class User(val text: String, val imagePaths: List<String> = emptyList()) : UiItem
    data class Assistant(val text: String, val reasoning: String = "") : UiItem
    data class ToolCall(val name: String, val args: String, val result: String? = null, val ok: Boolean? = null) : UiItem
    data class Error(val text: String) : UiItem
}

data class ChatUiState(
    val items: List<UiItem> = emptyList(),
    val busy: Boolean = false,
    /** Progress of the current request; 0/0 when idle. */
    val step: Int = 0,
    val totalSteps: Int = 0,
    /** True right after a transcript was restored from disk; cleared once shown. */
    val restored: Boolean = false,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app as NeuroAgentApp
    private val store = ConversationStore(java.io.File(app.filesDir, "chat"))
    private val repo = container.conversations
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /** Conversation sent to the model (system prompt is prepended on each request). */
    private val history = mutableListOf<ChatMessage>()
    private var job: Job? = null
    private var saveJob: Job? = null

    /** Row of the task currently being executed, so late callbacks can update it. */
    private var taskId: Long? = null

    init {
        restore()
    }

    /** Rehydrates items and model history from the last successful write. */
    private fun restore() {
        val t = store.load()
        if (t.items.isEmpty() && t.messages.isEmpty()) {
            restoreFromRoom()
            return
        }
        val items = t.items.mapNotNull { it.toUiItem() }
        history += t.messages.map { it.toDomain() }
        _state.update { it.copy(items = items, restored = items.isNotEmpty()) }
    }

    /**
     * Second-chance restore: the phase 2 transcript file may be gone while Room kept the
     * messages (for example after an app-data cleanup of the cache directory).
     */
    private fun restoreFromRoom() {
        viewModelScope.launch {
            val messages = withContext(Dispatchers.IO) { repo.load() }
            if (messages.isEmpty()) return@launch
            history += messages
            val items = messages.mapNotNull { m ->
                when (m.role) {
                    Role.USER -> UiItem.User(m.content.orEmpty(), m.imagePaths)
                    Role.ASSISTANT -> m.content?.takeIf { it.isNotBlank() }?.let { UiItem.Assistant(it) }
                    Role.TOOL -> UiItem.ToolCall(
                        name = m.toolCalls.firstOrNull()?.name ?: "tool",
                        args = "",
                        result = m.content,
                        ok = null,
                    )
                    Role.SYSTEM -> null
                }
            }
            _state.update { it.copy(items = items, restored = items.isNotEmpty()) }
        }
    }

    fun consumeRestored() = _state.update { it.copy(restored = false) }

    /**
     * Sends a message. Images are imported first because the picker's URI grant ends with
     * the activity; the message is only enqueued once every image is safely in app storage.
     */
    fun send(text: String, imageUris: List<Uri> = emptyList()) {
        val trimmed = text.trim()
        if ((trimmed.isEmpty() && imageUris.isEmpty()) || _state.value.busy) return
        job = viewModelScope.launch {
            val paths = withContext(Dispatchers.IO) {
                imageUris.mapNotNull { AttachmentStore.import(getApplication(), it) }
            }
            if (trimmed.isEmpty() && paths.isEmpty()) return@launch
            dispatch(trimmed, paths)
        }
    }

    private fun dispatch(text: String, imagePaths: List<String>) {
        val userMessage = ChatMessage(Role.USER, text.ifBlank { null }, imagePaths = imagePaths)
        history += userMessage
        _state.update {
            it.copy(items = it.items + UiItem.User(text, imagePaths), busy = true, step = 0, totalSteps = 0)
        }
        // Start a fresh assistant bubble; the stream appends to it.
        _state.update { it.copy(items = it.items + UiItem.Assistant("")) }
        scheduleSave()

        job = viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                container.tasks.create(text, null, System.currentTimeMillis()).also { task ->
                    container.tasks.markRunning(task, System.currentTimeMillis())
                    repo.append(userMessage)
                }
            }
            taskId = id
            val request = listOf(ChatMessage(Role.SYSTEM, container.settings.systemPrompt)) + history
            try {
                container.newAgent().run(request).collect { ev -> handle(ev) }
                finishTask(TaskState.DONE, result = _state.value.items.lastOrNull()?.let { last ->
                    (last as? UiItem.Assistant)?.text
                })
            } catch (e: CancellationException) {
                finishTask(TaskState.CANCELLED, error = TaskEndReason.CANCELLED_BY_USER)
                throw e
            } catch (e: Exception) {
                append(UiItem.Error(e.message ?: e::class.java.simpleName))
                finishTask(TaskState.FAILED, error = e.message ?: e::class.java.simpleName)
            } catch (e: LinkageError) {
                // Errors such as UnsatisfiedLinkError (native llama lib missing for the
                // device ABI) used to escape and leave the task stuck in RUNNING.
                // LinkageError specifically: OOM/StackOverflow must keep killing the
                // process instead of being dressed up as a failed chat turn.
                append(UiItem.Error(e.message ?: e::class.java.simpleName))
                finishTask(TaskState.FAILED, error = e.message ?: e::class.java.simpleName)
            } finally {
                dropEmptyTrailingAssistant()
                _state.update { it.copy(busy = false, step = 0, totalSteps = 0) }
                scheduleSave()
            }
        }
    }

    /** Persists the terminal state even when the coroutine was cancelled. */
    private fun finishTask(state: TaskState, result: String? = null, error: String? = null) {
        val id = taskId ?: return
        taskId = null
        viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                container.tasks.finish(id, state, result, error, System.currentTimeMillis())
            }
        }
    }

    /** Cancels the running request and keeps whatever streamed so far. */
    fun stop() {
        job?.cancel()
        finishTask(TaskState.CANCELLED, error = TaskEndReason.CANCELLED_BY_USER)
        dropEmptyTrailingAssistant()
        _state.update { it.copy(busy = false, step = 0, totalSteps = 0) }
        scheduleSave()
    }

    /**
     * Re-sends the last user message. The failed turn is dropped and its user message is
     * re-enqueued, so the transcript keeps a single copy of the request.
     */
    fun retry() {
        if (_state.value.busy) return
        val lastUserIndex = _state.value.items.indexOfLast { it is UiItem.User }
        if (lastUserIndex < 0) return
        val user = _state.value.items[lastUserIndex] as UiItem.User
        _state.update { st -> st.copy(items = st.items.take(lastUserIndex)) }
        // The matching user message is still the tail of the model history.
        while (history.isNotEmpty() && history.last().role == Role.USER) history.removeAt(history.lastIndex)
        dispatch(user.text, user.imagePaths)
    }

    fun newChat() {
        if (_state.value.busy) stop()
        history.clear()
        _state.update { ChatUiState() }
        viewModelScope.launch(Dispatchers.IO) {
            store.clear()
            repo.clear()
        }
    }

    private fun handle(ev: AgentEvent) {
        when (ev) {
            is AgentEvent.Step -> _state.update { it.copy(step = ev.index, totalSteps = ev.total) }
            is AgentEvent.Token -> updateLastAssistant { it.copy(text = it.text + ev.text) }
            is AgentEvent.Reasoning -> updateLastAssistant { it.copy(reasoning = it.reasoning + ev.text) }
            is AgentEvent.ToolStarted -> {
                // Close the current bubble, then show the tool call and a new bubble for the next step.
                append(UiItem.ToolCall(ev.call.name, ev.call.argumentsJson))
                scheduleSave()
            }
            is AgentEvent.ToolFinished -> _state.update { st ->
                val items = st.items.toMutableList()
                val idx = items.indexOfLast { it is UiItem.ToolCall && it.result == null }
                if (idx >= 0) {
                    val tc = items[idx] as UiItem.ToolCall
                    items[idx] = tc.copy(result = ev.result.content, ok = ev.result.ok)
                }
                items += UiItem.Assistant("")
                st.copy(items = items)
                // The task log must outlive the process, so it is written on IO.
            }.also {
                val id = taskId
                if (id != null) {
                    viewModelScope.launch(Dispatchers.IO) {
                        container.tasks.appendStep(id, _state.value.step - 1, ev.call, ev.result, System.currentTimeMillis())
                        repo.append(ChatMessage(Role.TOOL, ev.result.content, toolCallId = ev.call.id))
                    }
                }
            }
            is AgentEvent.Done -> {
                history += ChatMessage(Role.ASSISTANT, ev.finalText)
                viewModelScope.launch(Dispatchers.IO) {
                    repo.append(ChatMessage(Role.ASSISTANT, ev.finalText))
                }
                dropEmptyTrailingAssistant()
                scheduleSave()
            }
            is AgentEvent.Error -> {
                dropEmptyTrailingAssistant()
                append(UiItem.Error(ev.message))
                finishTask(TaskState.FAILED, error = ev.message)
                scheduleSave()
            }
        }
    }

    private fun append(item: UiItem) = _state.update { it.copy(items = it.items + item) }

    private fun updateLastAssistant(f: (UiItem.Assistant) -> UiItem.Assistant) = _state.update { st ->
        val items = st.items.toMutableList()
        val idx = items.indexOfLast { it is UiItem.Assistant }
        if (idx >= 0) items[idx] = f(items[idx] as UiItem.Assistant) else items += f(UiItem.Assistant(""))
        st.copy(items = items)
    }

    private fun dropEmptyTrailingAssistant() = _state.update { st ->
        val last = st.items.lastOrNull()
        if (last is UiItem.Assistant && last.text.isEmpty() && last.reasoning.isEmpty()) st.copy(items = st.items.dropLast(1)) else st
    }

    /**
     * Coalesces writes: streaming emits many events per second, and the on-disk transcript
     * only needs to be current at turn boundaries and roughly every 500 ms in between.
     */
    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            val snapshot = Transcript(
                messages = history.map { it.toDto() },
                items = _state.value.items.map { it.toDto() },
            )
            withContext(Dispatchers.IO) { store.save(snapshot) }
        }
    }

    private companion object { const val SAVE_DEBOUNCE_MS = 500L }
}

private fun UiItem.toDto(): ItemDto = when (this) {
    is UiItem.User -> ItemDto("user", text = text, imagePaths = imagePaths)
    is UiItem.Assistant -> ItemDto("assistant", text = text, reasoning = reasoning)
    is UiItem.ToolCall -> ItemDto("tool", name = name, args = args, result = result, ok = ok)
    is UiItem.Error -> ItemDto("error", text = text)
}

private fun ItemDto.toUiItem(): UiItem? = when (kind) {
    "user" -> UiItem.User(text, imagePaths)
    "assistant" -> UiItem.Assistant(text, reasoning)
    "tool" -> UiItem.ToolCall(name, args, result, ok)
    "error" -> UiItem.Error(text)
    else -> null
}
