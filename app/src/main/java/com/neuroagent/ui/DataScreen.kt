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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.neuroagent.NeuroAgentApp
import com.neuroagent.R
import com.neuroagent.data.MemoryEntity
import com.neuroagent.data.MemoryKind
import com.neuroagent.data.MemoryScope
import com.neuroagent.data.TaskEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DataViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app as NeuroAgentApp

    val memories = container.memories.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tasks = container.tasks.observeRecent(TASK_LIMIT)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Search is applied in memory: the list is small and this keeps typing instant. */
    var query by mutableStateOf("")

    fun filtered(all: List<MemoryEntity>): List<MemoryEntity> =
        if (query.isBlank()) all else all.filter { it.text.contains(query, ignoreCase = true) }

    fun add(text: String, kind: String, scope: String) {
        if (text.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) { container.memories.add(text, kind, scope) }
    }

    fun update(memory: MemoryEntity, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.memories.update(memory.id, text, memory.kind, memory.scope)
        }
    }

    fun delete(memory: MemoryEntity) {
        viewModelScope.launch(Dispatchers.IO) { container.memories.delete(memory.id) }
    }

    private companion object { const val TASK_LIMIT = 50 }
}

@Composable
fun DataScreen(vm: DataViewModel = viewModel()) {
    val memories by vm.memories.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(MemoryKind.FACT) }
    var scope by remember { mutableStateOf(MemoryScope.LOCAL) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.data_memory), style = MaterialTheme.typography.titleMedium)

        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text(stringResource(R.string.data_memory_new)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MemoryKind.ALL.forEach { candidate ->
                FilterChip(
                    selected = kind == candidate,
                    onClick = { kind = candidate },
                    label = { Text(stringResource(if (candidate == MemoryKind.FACT) R.string.data_kind_fact else R.string.data_kind_pref)) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MemoryScope.ALL.forEach { candidate ->
                FilterChip(
                    selected = scope == candidate,
                    onClick = { scope = candidate },
                    label = { Text(stringResource(if (candidate == MemoryScope.LOCAL) R.string.data_scope_local else R.string.data_scope_sync)) },
                )
            }
        }
        Button(onClick = {
            vm.add(draft, kind, scope)
            draft = ""
        }) { Text(stringResource(R.string.data_add)) }

        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            label = { Text(stringResource(R.string.data_search)) },
            modifier = Modifier.fillMaxWidth(),
        )

        val visible = vm.filtered(memories)
        if (visible.isEmpty()) {
            Text(stringResource(R.string.data_memory_empty), style = MaterialTheme.typography.bodySmall)
        }
        visible.forEach { memory ->
            MemoryRow(memory, onDelete = { vm.delete(memory) })
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.data_tasks), style = MaterialTheme.typography.titleMedium)
        if (tasks.isEmpty()) {
            Text(stringResource(R.string.data_tasks_empty), style = MaterialTheme.typography.bodySmall)
        }
        tasks.forEach { task -> TaskRow(task) }
    }
}

@Composable
private fun MemoryRow(memory: MemoryEntity, onDelete: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(modifier = Modifier.weight(1f)) {
            Text(memory.text)
            Text(
                stringResource(
                    R.string.data_memory_meta,
                    stringResource(if (memory.kind == MemoryKind.FACT) R.string.data_kind_fact else R.string.data_kind_pref),
                    stringResource(if (memory.scope == MemoryScope.LOCAL) R.string.data_scope_local else R.string.data_scope_sync),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDelete) { Text(stringResource(R.string.data_delete)) }
    }
}

@Composable
private fun TaskRow(task: TaskEntity) {
    val stamp = remember(task.updatedAt) {
        SimpleDateFormat("dd.MM HH:mm", Locale.US).format(Date(task.updatedAt))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(8.dp),
    ) {
        Text(task.prompt, maxLines = 2)
        Text(
            stringResource(R.string.data_task_meta, task.state, stamp),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        task.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
