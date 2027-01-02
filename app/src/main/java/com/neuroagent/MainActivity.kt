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

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.neuroagent.settings.LocaleHelper
import com.neuroagent.ui.ChatScreen
import com.neuroagent.ui.DataScreen
import com.neuroagent.ui.NeuroAgentTheme
import com.neuroagent.ui.SettingsScreen
import com.neuroagent.ui.TerminalScreen
import com.neuroagent.ui.TermuxPushScreen

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as NeuroAgentApp
        setContent {
            val s = app.settings
            val revision by s.appearanceRevision.collectAsState()
            // Reading through revision makes the theme recompose when a setting changes.
            // A Keystore/prefs failure must not kill the activity before the first
            // frame (v2 did not launch on some devices), so fall back to defaults.
            val themeMode = remember(revision) {
                runCatching { s.themeMode }.getOrDefault(com.neuroagent.settings.ThemeMode.DARK)
            }
            val fontScale = remember(revision) {
                runCatching { s.fontScalePercent }.getOrDefault(100)
            }
            val fontPath = remember(revision) {
                runCatching { s.fontPath }.getOrDefault("")
            }

            NeuroAgentTheme(themeMode, fontScale, fontPath) {
                Surface(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AppRoot()
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            (application as NeuroAgentApp).router.release()
        }
        super.onDestroy()
    }
}

private enum class Tab(val route: String, val labelRes: Int) {
    CHAT("chat", R.string.tab_chat),
    DATA("data", R.string.tab_data),
    TERMINAL("terminal", R.string.tab_terminal),
    PUSH("push", R.string.tab_push),
    SETTINGS("settings", R.string.tab_settings),
}

@Composable
private fun AppRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Text(stringResource(tab.labelRes).take(1)) },
                        label = { Text(stringResource(tab.labelRes)) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.CHAT.route, modifier = Modifier.padding(padding)) {
            composable(Tab.CHAT.route) { ChatScreen() }
            composable(Tab.DATA.route) { DataScreen() }
            composable(Tab.TERMINAL.route) { TerminalScreen() }
            composable(Tab.PUSH.route) { TermuxPushScreen() }
            composable(Tab.SETTINGS.route) { SettingsScreen() }
        }
    }
}
