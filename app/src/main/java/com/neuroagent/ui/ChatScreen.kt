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

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.neuroagent.R

@Composable
fun ChatScreen(vm: ChatViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var pendingImages by remember { mutableStateOf(listOf<Uri>()) }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.items.size, state.items.lastOrNull()) {
        if (state.items.isNotEmpty()) listState.animateScrollToItem(state.items.lastIndex)
    }

    // A restored transcript is confirmed once, then the flag is cleared.
    LaunchedEffect(state.restored) {
        if (state.restored) {
            kotlinx.coroutines.delay(4000)
            vm.consumeRestored()
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) pendingImages = pendingImages + uri
    }

    fun submit() {
        if (state.busy || (input.isBlank() && pendingImages.isEmpty())) return
        vm.send(input, pendingImages)
        input = ""
        pendingImages = emptyList()
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.chat_new)) },
            text = { Text(stringResource(R.string.chat_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm.newChat() }) {
                    Text(stringResource(R.string.settings_audit_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_chat), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { if (state.items.isEmpty()) vm.newChat() else confirmClear = true }) {
                Text(stringResource(R.string.chat_new))
            }
        }

        if (state.busy && state.totalSteps > 0) {
            Text(
                stringResource(R.string.chat_step_progress, state.step, state.totalSteps),
                style = MaterialTheme.typography.labelMedium,
            )
            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
        }

        if (state.items.isEmpty()) {
            Text(
                stringResource(R.string.chat_empty),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else if (state.restored) {
            Text(
                stringResource(R.string.chat_restored),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(state.items) { _, item -> ChatItem(item, onRetry = vm::retry) }
        }

        // Attachment strip: images are copied into app storage only on send.
        if (pendingImages.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pendingImages.forEach { uri ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                uri.lastPathSegment?.takeLast(16).orEmpty(),
                                modifier = Modifier.padding(6.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            TextButton(onClick = { pendingImages = pendingImages - uri }) { Text("✕") }
                        }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
            TextButton(onClick = { pickImage.launch("image/*") }, enabled = !state.busy) { Text("📎") }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.chat_placeholder)) },
                maxLines = 5,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
            )
            if (state.busy) {
                TextButton(onClick = vm::stop) { Text(stringResource(R.string.chat_stop)) }
            } else {
                Button(
                    onClick = { submit() },
                    enabled = input.isNotBlank() || pendingImages.isNotEmpty(),
                ) { Text(stringResource(R.string.chat_send)) }
            }
        }
    }
}

@Composable
private fun ChatItem(item: UiItem, onRetry: () -> Unit) {
    when (item) {
        is UiItem.User -> Bubble(alignEnd = true) {
            item.imagePaths.forEach { path -> AttachedImage(path) }
            if (item.text.isNotBlank()) Text(item.text)
        }
        is UiItem.Assistant -> Bubble(alignEnd = false) {
            if (item.reasoning.isNotEmpty()) ChainOfThought(item.reasoning)
            if (item.text.isEmpty() && item.reasoning.isEmpty()) Text(stringResource(R.string.chat_thinking))
            else MarkdownText(item.text)
        }
        is UiItem.ToolCall -> Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(10.dp)) {
                Text(
                    stringResource(R.string.chat_tool_label, item.name),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(item.args, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                item.result?.let { r ->
                    Text(
                        stringResource(
                            if (item.ok == true) R.string.chat_tool_ok else R.string.chat_tool_fail,
                            r.take(1500),
                        ),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        is UiItem.Error -> Column {
            Text("⚠ ${item.text}", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text(stringResource(R.string.chat_retry)) }
        }
    }
}

/** Decodes at a reduced sample size: a 1024 px JPEG previewed at full size wastes heap. */
@Composable
private fun AttachedImage(path: String) {
    val bitmap = remember(path) {
        runCatching { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.chat_image_alt),
            modifier = Modifier.size(180.dp).padding(bottom = 4.dp),
        )
    }
}

/** Collapsible Chain of Thought (ТЗ 3.3 «отображение Chain of Thought»). */
@Composable
private fun ChainOfThought(text: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = !open }) {
            Text(stringResource(if (open) R.string.chat_cot_collapse else R.string.chat_cot_expand))
        }
        if (open) Text(text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Bubble(alignEnd: Boolean, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (alignEnd) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.fillMaxWidth(0.92f),
        ) { Column(Modifier.padding(10.dp)) { content() } }
    }
}
