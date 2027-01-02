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

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroagent.NeuroAgentApp
import com.neuroagent.R
import com.neuroagent.settings.CloudSlot
import com.neuroagent.settings.ProviderChoice
import com.neuroagent.settings.ThemeMode
import com.neuroagent.system.NeuroAccessibilityService
import com.neuroagent.system.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NeuroAgentApp
    val s = app.settings
    val scope = rememberCoroutineScope()

    var choice by remember { mutableStateOf(s.providerChoice) }
    var localPath by remember { mutableStateOf(s.localModelUri) }
    var status by remember { mutableStateOf("") }
    var audit by remember { mutableStateOf(s.auditLog()) }
    var theme by remember { mutableStateOf(s.themeMode) }
    var fontScale by remember { mutableFloatStateOf(s.fontScalePercent.toFloat()) }
    var fontPath by remember { mutableStateOf(s.fontPath) }
    var language by remember { mutableStateOf(s.languageTag) }
    var roots by remember { mutableStateOf(s.fileRoots) }
    var mcpServers by remember { mutableStateOf(s.mcpServers) }
    var mcpStatus by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var mcpName by remember { mutableStateOf("") }
    var mcpUrl by remember { mutableStateOf("") }
    var mcpToken by remember { mutableStateOf("") }

    val requestCalendar = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        status = if (grants.values.all { it }) {
            context.getString(R.string.settings_calendar_granted)
        } else {
            context.getString(R.string.settings_calendar_denied)
        }
    }

    val requestNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            status = context.getString(R.string.settings_copying_model)
            // Copy into app-private storage: llama.cpp needs a real file path, not a content:// URI.
            val target = withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "models").apply { mkdirs() }
                val name = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: "model.gguf"
                File(dir, name).also { f ->
                    context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                }
            }
            localPath = target.absolutePath
            s.localModelUri = localPath
            status = context.getString(R.string.settings_model_saved, target.name)
        }
    }

    // A font must be copied and validated before it can be referenced by absolute path.
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            val file = bytes?.let { s.importFont(uri.lastPathSegment ?: "font.ttf", it) }
            if (file == null) {
                status = context.getString(R.string.settings_font_bad)
            } else {
                s.fontPath = file.absolutePath
                fontPath = file.absolutePath
                status = context.getString(R.string.settings_font_imported, file.name)
            }
        }
    }

    // SAF tree grants are persisted so the agent can re-open them after a restart.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            s.addFileRoot(uri.toString())
            roots = s.fileRoots
            status = context.getString(R.string.settings_folder_added)
        }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (!s.securePrefsAvailable) {
            // Keystore down: the settings file is the plain fallback. Secrets stay in
            // SecretStore, but endpoints and prompts are unencrypted until it recovers.
            Text(
                stringResource(R.string.settings_insecure_storage_warning),
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(stringResource(R.string.settings_ai_provider), style = MaterialTheme.typography.titleMedium)
        for (i in 0..2) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = choice == ProviderChoice.Cloud(i), onClick = {
                    choice = ProviderChoice.Cloud(i); s.providerChoice = choice
                })
                Text(stringResource(R.string.settings_cloud_slot, i + 1))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = choice == ProviderChoice.Local, onClick = {
                choice = ProviderChoice.Local; s.providerChoice = choice
            })
            Text(stringResource(R.string.settings_local_gguf))
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        for (i in 0..2) CloudSlotEditor(i, s.cloudSlot(i)) { slot ->
            s.saveCloudSlot(i, slot)
            status = context.getString(R.string.settings_slot_saved, i + 1)
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_local_model), style = MaterialTheme.typography.titleMedium)
        Text(
            if (localPath.isEmpty()) stringResource(R.string.settings_model_not_selected) else localPath,
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { pickModel.launch(arrayOf("*/*")) }, modifier = Modifier.padding(vertical = 4.dp)) {
            Text(stringResource(R.string.settings_pick_gguf))
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleMedium)

        Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge)
        ThemeMode.entries.forEach { mode ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = theme == mode, onClick = { theme = mode; s.themeMode = mode })
                Text(
                    stringResource(
                        when (mode) {
                            ThemeMode.DARK -> R.string.settings_theme_dark
                            ThemeMode.LIGHT -> R.string.settings_theme_light
                            ThemeMode.SYSTEM -> R.string.settings_theme_system
                        },
                    ),
                )
            }
        }

        Text(
            stringResource(R.string.settings_text_size, fontScale.toInt()),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 6.dp),
        )
        Slider(
            value = fontScale,
            onValueChange = { fontScale = it },
            onValueChangeFinished = { s.fontScalePercent = fontScale.toInt() },
            valueRange = 75f..200f,
            steps = 24,
        )

        Text(
            stringResource(R.string.settings_font) + ": " +
                fontPath.substringAfterLast('/').ifEmpty { stringResource(R.string.settings_font_default) },
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickFont.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*")) }) {
                Text(stringResource(R.string.settings_font_import))
            }
            if (fontPath.isNotEmpty()) {
                TextButton(onClick = { s.fontPath = ""; fontPath = "" }) {
                    Text(stringResource(R.string.settings_font_default))
                }
            }
        }

        Text(
            stringResource(R.string.settings_language),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 6.dp),
        )
        listOf(
            "" to R.string.settings_lang_system,
            "ru" to R.string.settings_lang_ru,
            "en" to R.string.settings_lang_en,
        ).forEach { (tag, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = language == tag, onClick = {
                    language = tag
                    s.languageTag = tag
                    status = context.getString(R.string.settings_language_saved)
                    // Resources are resolved from the base context, so a switch needs recreation.
                    (context as? android.app.Activity)?.recreate()
                })
                Text(stringResource(label))
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_permissions), style = MaterialTheme.typography.titleMedium)
        PermissionSwitch(stringResource(R.string.settings_perm_shell), s.allowShell) { s.allowShell = it }
        PermissionSwitch(stringResource(R.string.settings_perm_shizuku), s.allowShizuku) { s.allowShizuku = it }
        PermissionSwitch(stringResource(R.string.settings_perm_a11y_read), s.allowAccessibilityRead) { s.allowAccessibilityRead = it }
        PermissionSwitch(stringResource(R.string.settings_perm_a11y_actions), s.allowAccessibilityActions) { s.allowAccessibilityActions = it }
        PermissionSwitch(stringResource(R.string.settings_perm_files), s.allowFileAccess) { s.allowFileAccess = it }
        PermissionSwitch(stringResource(R.string.settings_perm_memory), s.allowMemory) { s.allowMemory = it }
        PermissionSwitch(stringResource(R.string.settings_perm_subagents), s.allowSubagents) { s.allowSubagents = it }
        PermissionSwitch(stringResource(R.string.settings_perm_web), s.allowWeb) { s.allowWeb = it }
        PermissionSwitch(stringResource(R.string.settings_perm_calendar), s.allowCalendar) { s.allowCalendar = it }
        PermissionSwitch(stringResource(R.string.settings_perm_schedules), s.allowSchedules) { s.allowSchedules = it }
        Button(onClick = {
            requestCalendar.launch(
                arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR),
            )
        }) { Text(stringResource(R.string.settings_calendar_grant)) }
        Button(onClick = {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }) { Text(stringResource(R.string.settings_notifications_grant)) }

        Text(stringResource(R.string.settings_folders), modifier = Modifier.padding(top = 4.dp))
        if (roots.isEmpty()) {
            Text(stringResource(R.string.settings_folders_empty), style = MaterialTheme.typography.bodySmall)
        }
        roots.forEach { root ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(root, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    s.removeFileRoot(root)
                    roots = s.fileRoots
                }) { Text(stringResource(R.string.settings_remove_folder)) }
            }
        }
        Button(onClick = { pickFolder.launch(null) }) {
            Text(stringResource(R.string.settings_add_folder))
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_mcp), style = MaterialTheme.typography.titleMedium)
        PermissionSwitch(stringResource(R.string.settings_perm_mcp), s.allowMcp) { s.allowMcp = it }
        s.mcpServers.forEach { server ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.labelLarge)
                    Text(server.url, style = MaterialTheme.typography.bodySmall)
                    mcpStatus[server.name]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                TextButton(onClick = {
                    s.removeMcpServer(server.name)
                    mcpServers = s.mcpServers
                    scope.launch { mcpStatus = app.mcp.refresh() }
                }) { Text(stringResource(R.string.settings_mcp_remove)) }
            }
        }
        OutlinedTextField(
            value = mcpName,
            onValueChange = { mcpName = it },
            label = { Text(stringResource(R.string.settings_mcp_name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = mcpUrl,
            onValueChange = { mcpUrl = it },
            label = { Text(stringResource(R.string.settings_mcp_url)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = mcpToken,
            onValueChange = { mcpToken = it },
            label = { Text(stringResource(R.string.settings_mcp_token)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                s.addMcpServer(com.neuroagent.mcp.McpServerConfig(mcpName.trim(), mcpUrl.trim(), mcpToken.trim()))
                mcpServers = s.mcpServers
                mcpName = ""
                mcpUrl = ""
                mcpToken = ""
                scope.launch { mcpStatus = app.mcp.refresh() }
            }) { Text(stringResource(R.string.settings_mcp_add)) }
            Button(onClick = {
                scope.launch { mcpStatus = app.mcp.refresh() }
            }) { Text(stringResource(R.string.settings_mcp_refresh)) }
        }
        if (mcpServers.isEmpty()) {
            Text(stringResource(R.string.settings_mcp_empty), style = MaterialTheme.typography.bodySmall)
        }
        Text(
            stringResource(
                R.string.settings_a11y_state,
                stringResource(if (NeuroAccessibilityService.instance != null) R.string.settings_on else R.string.settings_off),
            ),
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(stringResource(R.string.settings_open_a11y)) }
            Button(onClick = { ShizukuManager.requestPermission() }) {
                Text(
                    stringResource(
                        if (ShizukuManager.isGranted) R.string.settings_shizuku_granted else R.string.settings_shizuku_request,
                    ),
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_system_prompt), style = MaterialTheme.typography.titleMedium)
        var prompt by remember { mutableStateOf(s.systemPrompt) }
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it; s.systemPrompt = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_audit_title), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { s.clearAuditLog(); audit = "" }) { Text(stringResource(R.string.settings_audit_clear)) }
        }
        Text(stringResource(R.string.settings_audit_hint), style = MaterialTheme.typography.bodySmall)
        SelectionContainer {
            Text(
                audit.ifBlank { stringResource(R.string.settings_audit_empty) },
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.settings_licenses), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.settings_licenses_body, com.neuroagent.BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodySmall,
        )

        if (status.isNotEmpty()) Text(status, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun CloudSlotEditor(index: Int, initial: CloudSlot, onSave: (CloudSlot) -> Unit) {
    var endpoint by remember { mutableStateOf(initial.endpoint) }
    var key by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.model) }
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(stringResource(R.string.settings_slot_header, index + 1), style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(endpoint, { endpoint = it }, label = { Text(stringResource(R.string.settings_endpoint_label)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(
            key,
            { key = it },
            label = { Text(stringResource(R.string.settings_api_key_label)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.settings_model_label)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(onClick = { onSave(CloudSlot(endpoint, key, model)) }) {
            Text(stringResource(R.string.settings_save_slot, index + 1))
        }
    }
}

@Composable
private fun PermissionSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f))
        // Reads the state from the store on every recomposition; a local remember here
        // would keep showing the old value after the gate is flipped elsewhere.
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
