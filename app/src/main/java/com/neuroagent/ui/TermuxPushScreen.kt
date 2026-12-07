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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroagent.NeuroAgentApp
import com.neuroagent.termux.TermuxBridge
import java.io.File

private data class PushStep(
    val id: String,
    val title: String,
    val script: String,
    val arguments: List<String> = emptyList(),
    val background: Boolean = true,
)

private data class PushResult(val step: String, val ok: Boolean, val detail: String)

/**
 * Push panel for the Termux workflow: install → tunnel → agent start → live log →
 * manual actions → stop. Each step launches a script inside Termux through
 * RUN_COMMAND; when the bridge is unavailable the exact command is shown so it can
 * be pasted into TerminalScreen.
 */
@Composable
fun TermuxPushScreen() {
    val app = LocalContext.current.applicationContext as NeuroAgentApp
    val context = LocalContext.current
    val cacheFile = remember { File(app.filesDir, "termux/allow-external-apps.txt") }

    var installed by remember { mutableStateOf(TermuxBridge.isInstalled(context)) }
    var permitted by remember { mutableStateOf(TermuxBridge.hasCommandPermission(context)) }
    var externalApps by remember { mutableStateOf(TermuxBridge.cachedExternalAppsAllowed(cacheFile)) }
    val results = remember { mutableStateListOf<PushResult>() }
    var tunnelTarget by remember { mutableStateOf("user@cluster-host") }

    val home = TermuxBridge.termuxHome()
    val repo = "$home/NeuroAgent"

    val steps = listOf(
        PushStep(id = "install", title = "1 · Установка", script = "$repo/termux/install.sh"),
        PushStep(
            id = "tunnel", title = "2 · Туннель", script = "$repo/termux/tunnel.sh",
            arguments = listOf(tunnelTarget), background = true,
        ),
        PushStep(
            id = "agent", title = "3 · Запуск агента", script = "$home/../usr/bin/tmux",
            arguments = listOf("new", "-d", "-s", "dimonich", "-c", repo, "python -m Dimonich.termux_entry"),
            background = true,
        ),
        PushStep(
            id = "log", title = "4 · Живой лог", script = "$home/../usr/bin/tmux",
            arguments = listOf("attach", "-t", "dimonich"), background = false,
        ),
        PushStep(
            id = "stop", title = "6 · Стоп", script = "$home/../usr/bin/tmux",
            arguments = listOf("kill-session", "-t", "dimonich"), background = true,
        ),
    )

    fun launch(step: PushStep) {
        val ok = TermuxBridge.run(
            context = context,
            script = step.script,
            arguments = step.arguments,
            workdir = if (step.id == "install" || step.id == "tunnel") repo else home,
            background = step.background,
        )
        if (ok) {
            TermuxBridge.rememberExternalAppsAllowed(cacheFile, true)
            externalApps = true
            results.add(0, PushResult(step.title, true, "отправлено в Termux"))
        } else {
            installed = TermuxBridge.isInstalled(context)
            permitted = TermuxBridge.hasCommandPermission(context)
            val manual = buildString {
                append(step.script)
                if (step.arguments.isNotEmpty()) {
                    append(' ')
                    append(step.arguments.joinToString(" "))
                }
            }
            results.add(0, PushResult(step.title, false, "вручную: $manual"))
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Пульт Termux", style = MaterialTheme.typography.titleMedium)
                Text(
                    buildString {
                        append(if (installed) "Termux: установлен" else "Termux: не установлен")
                        append(" · ")
                        append(if (permitted) "RUN_COMMAND: разрешён" else "RUN_COMMAND: нет доступа")
                        append(" · ")
                        append(
                            when (externalApps) {
                                true -> "allow-external-apps: да"
                                false -> "allow-external-apps: нет"
                                null -> "allow-external-apps: неизвестно"
                            }
                        )
                    },
                    fontSize = 12.sp,
                )
                if (!installed) {
                    Text(
                        "Установите Termux из F-Droid. Версия из Google Play устарела и не принимает RUN_COMMAND.",
                        fontSize = 12.sp,
                    )
                    Button(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, TermuxBridge.marketUri()))
                    }) { Text("Открыть магазин") }
                }
                if (installed && !permitted) {
                    Text(
                        "Разрешите NeuroAgent выполнение команд в Termux: Termux → Настройки → " +
                            "allow-external-apps=true, затем подтвердите запрос доступа.",
                        fontSize = 12.sp,
                    )
                    OutlinedButton(onClick = { TermuxBridge.openTermux(context) }) { Text("Открыть Termux") }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Адрес кластера для туннеля", fontSize = 12.sp)
                OutlinedTextField(
                    value = tunnelTarget,
                    onValueChange = { tunnelTarget = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(steps) { step ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { launch(step) }, modifier = Modifier.weight(1f)) { Text(step.title) }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("5 · Ручные действия", fontSize = 12.sp)
                        Text(
                            "Вкладка «Терминал» выполняет команды через ShellExecutorTool. " +
                                "Если RUN_COMMAND недоступен, скопируйте строку из журнала ниже.",
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            if (results.isNotEmpty()) {
                item { Text("Журнал", style = MaterialTheme.typography.titleSmall) }
                items(results) { r ->
                    Text(
                        "${if (r.ok) "OK" else "FAIL"} · ${r.step} · ${r.detail}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (r.ok) Color(0xFF0DBC79) else Color(0xFFCD3131),
                        modifier = Modifier.background(Color(0xFF111111)).fillMaxWidth().padding(6.dp),
                    )
                }
            }
        }
    }
}
