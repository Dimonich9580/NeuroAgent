/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.termux

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.io.File

/**
 * Bridge to Termux through its RUN_COMMAND service.
 *
 * Termux only honours the intent when
 *  - com.termux is installed,
 *  - `~/../com.termux/files/home/.termux/termux.properties` contains
 *    `allow-external-apps=true`,
 *  - this app holds `com.termux.permission.RUN_COMMAND`.
 *
 * Termux grants that runtime permission itself; the check runs through
 * checkSelfPermission so a missing grant degrades to a manual fallback instead of
 * an ActivityNotFoundException the user cannot read.
 */
object TermuxBridge {

    const val TERMUX_PACKAGE = "com.termux"
    const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"

    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"

    /** Service action is resolved by package; no <queries> entry can cover a service intent. */
    private const val TERMUX_HOME_SUFFIX = "/files/home"

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun hasCommandPermission(context: Context): Boolean =
        context.checkSelfPermission(RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /**
     * True when Termux allows external apps. Termux keeps the flag in
     * `$HOME/.termux/termux.properties`; the app cannot read another app's private
     * storage, so this reports "unknown" (null) unless the state was cached by a
     * previous run. Callers treat null as "attempt and fall back".
     */
    fun cachedExternalAppsAllowed(cacheFile: File): Boolean? {
        if (!cacheFile.isFile) return null
        return cacheFile.readText().trim().toBooleanStrictOrNull()
    }

    fun rememberExternalAppsAllowed(cacheFile: File, allowed: Boolean) {
        cacheFile.parentFile?.mkdirs()
        cacheFile.writeText(allowed.toString())
    }

    /** `~/../com.termux/files/home` — the only workdir Termux accepts for RUN_COMMAND. */
    fun termuxHome(): String = "$TERMUX_HOME_SUFFIX".let { suffix ->
        // /data/data/com.termux/files/home, resolved through the package's data dir when readable
        "/data/data/$TERMUX_PACKAGE$suffix"
    }

    /**
     * Launches a command inside Termux. [script] is an absolute path inside the Termux
     * filesystem (for example `$HOME/NeuroAgent/termux/install.sh`); [arguments] are
     * passed positionally.
     *
     * Returns false when Termux is absent, the permission is missing, or no activity
     * accepted the intent — the caller then shows the manual command.
     */
    fun run(
        context: Context,
        script: String,
        arguments: List<String> = emptyList(),
        workdir: String? = null,
        background: Boolean = true,
        sessionAction: String = "0",
    ): Boolean {
        if (!isInstalled(context) || !hasCommandPermission(context)) return false
        val intent = Intent(ACTION_RUN_COMMAND).apply {
            setPackage(TERMUX_PACKAGE)
            putExtra(EXTRA_COMMAND_PATH, script)
            if (arguments.isNotEmpty()) {
                putExtra(EXTRA_ARGUMENTS, arguments.toTypedArray())
            }
            putExtra(EXTRA_WORKDIR, workdir ?: termuxHome())
            putExtra(EXTRA_BACKGROUND, background)
            putExtra(EXTRA_SESSION_ACTION, sessionAction)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Deep link that opens `termux.properties` instructions in the Termux app itself. */
    fun openTermux(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun marketUri(): Uri = Uri.parse("market://details?id=$TERMUX_PACKAGE")
}
