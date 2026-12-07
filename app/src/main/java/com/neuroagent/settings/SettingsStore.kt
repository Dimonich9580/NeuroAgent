/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/** One cloud model slot: OpenAI-compatible endpoint, key, model name. */
data class CloudSlot(
    val endpoint: String = "",
    val apiKey: String = "",
    val model: String = "",
) {
    val isConfigured: Boolean get() = endpoint.isNotBlank() && model.isNotBlank()
}

/** Which backend the agent uses for the next request. */
sealed interface ProviderChoice {
    data class Cloud(val slot: Int) : ProviderChoice // 0..2
    data object Local : ProviderChoice
}

/** Dark is the default: an agent console is used in low light more often than not. */
enum class ThemeMode { DARK, LIGHT, SYSTEM }

/**
 * Stores settings. API keys live in EncryptedSharedPreferences (AES256-GCM, Android Keystore).
 * Non-secret settings use the same encrypted file for simplicity.
 */
class SettingsStore(context: Context) {

    private val logDir = File(context.filesDir, "audit")
    private val fontDir = File(context.filesDir, "fonts")

    /**
     * Language lives in plain SharedPreferences on purpose: it must be readable from
     * attachBaseContext() before the Android Keystore-backed prefs are initialised.
     */
    private val uiPrefs = context.getSharedPreferences("neuroagent_ui", Context.MODE_PRIVATE)

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "neuroagent_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun cloudSlot(index: Int): CloudSlot {
        require(index in 0..2) { "Cloud slot must be 0..2" }
        return CloudSlot(
            endpoint = prefs.getString("slot$index.endpoint", "") ?: "",
            apiKey = prefs.getString("slot$index.key", "") ?: "",
            model = prefs.getString("slot$index.model", "") ?: "",
        )
    }

    fun saveCloudSlot(index: Int, slot: CloudSlot) {
        require(index in 0..2)
        prefs.edit()
            .putString("slot$index.endpoint", slot.endpoint.trim())
            .putString("slot$index.key", slot.apiKey.trim())
            .putString("slot$index.model", slot.model.trim())
            .apply()
    }

    var providerChoice: ProviderChoice
        get() = when (val v = prefs.getString("provider", "cloud0")) {
            "local" -> ProviderChoice.Local
            else -> ProviderChoice.Cloud((v ?: "cloud0").removePrefix("cloud").toIntOrNull() ?: 0)
        }
        set(value) {
            val s = when (value) {
                is ProviderChoice.Local -> "local"
                is ProviderChoice.Cloud -> "cloud${value.slot}"
            }
            prefs.edit().putString("provider", s).apply()
        }

    var localModelUri: String
        get() = prefs.getString("local.uri", "") ?: ""
        set(value) { prefs.edit().putString("local.uri", value).apply() }

    var systemPrompt: String
        get() = prefs.getString("system_prompt", DEFAULT_SYSTEM_PROMPT) ?: DEFAULT_SYSTEM_PROMPT
        set(value) { prefs.edit().putString("system_prompt", value).apply() }

    /** Permission gates (ТЗ 3.3 «управление разрешениями»). All default to OFF. */
    var allowShell: Boolean
        get() = prefs.getBoolean("perm.shell", false)
        set(value) { prefs.edit().putBoolean("perm.shell", value).apply() }

    var allowShizuku: Boolean
        get() = prefs.getBoolean("perm.shizuku", false)
        set(value) { prefs.edit().putBoolean("perm.shizuku", value).apply() }

    var allowAccessibilityActions: Boolean
        get() = prefs.getBoolean("perm.a11y_actions", false)
        set(value) { prefs.edit().putBoolean("perm.a11y_actions", value).apply() }

    /**
     * Reading the UI tree is a separate gate from acting on it: dumping the screen
     * exposes third-party app content (messages, balances), so it must be opt-in on its own.
     */
    var allowAccessibilityRead: Boolean
        get() = prefs.getBoolean("perm.a11y_read", false)
        set(value) { prefs.edit().putBoolean("perm.a11y_read", value).apply() }

    /**
     * Bumped whenever an appearance value changes. The activity re-reads the three
     * appearance properties on each bump instead of subscribing to three separate flows.
     */
    val appearanceRevision = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Appearance. Defaults: dark theme, 100 % text, system font, system language. */
    var themeMode: ThemeMode
        get() = when (prefs.getString("ui.theme", null)) {
            "light" -> ThemeMode.LIGHT
            "system" -> ThemeMode.SYSTEM
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.DARK
        }
        set(value) {
            prefs.edit().putString("ui.theme", value.name.lowercase()).apply()
            appearanceRevision.value++
        }

    var fontScalePercent: Int
        get() = prefs.getInt("ui.font_scale", 100).coerceIn(75, 200)
        set(value) {
            prefs.edit().putInt("ui.font_scale", value.coerceIn(75, 200)).apply()
            appearanceRevision.value++
        }

    /** Absolute path of an imported user font, or "" for the system default. */
    var fontPath: String
        get() = prefs.getString("ui.font_path", "") ?: ""
        set(value) {
            prefs.edit().putString("ui.font_path", value).apply()
            appearanceRevision.value++
        }

    /** Empty means "follow the system locale". */
    var languageTag: String
        get() = uiPrefs.getString("ui.language", "") ?: ""
        set(value) {
            uiPrefs.edit().putString("ui.language", value).apply()
            appearanceRevision.value++
        }

    /**
     * Copies a picked TTF/OTF into app storage. The original is often on a removable
     * volume or a SAF document the process may lose access to; llama-style absolute
     * paths also cannot address a content:// URI.
     *
     * @return the copied file, or null when the bytes are not a usable font.
     */
    fun importFont(displayName: String, bytes: ByteArray): File? {
        // magic: 00010000 TrueType, OTTO CFF-flavoured OpenType, true/ttcf collections
        val head = bytes.take(4).toByteArray()
        val isTtf = head.size == 4 && head[0] == 0.toByte() && head[1] == 1.toByte() &&
            head[2] == 0.toByte() && head[3] == 0.toByte()
        val isOtf = bytes.size > 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "OTTO"
        if (!isTtf && !isOtf) return null
        val safe = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "font.ttf" }
        fontDir.mkdirs()
        val target = File(fontDir, safe)
        return runCatching { target.writeBytes(bytes); target }.getOrNull()
    }

    fun appendAuditLog(source: String, command: String, exitCode: Int) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val line = "$stamp [$source] exit=$exitCode ${command.replace('\n', ' ').take(200)}"
        runCatching {
            logDir.mkdirs()
            val f = File(logDir, "audit.log")
            if (f.length() > MAX_LOG_BYTES) {
                val old = File(logDir, "audit.1.log")
                if (old.exists()) old.delete()
                f.renameTo(old)
            }
            f.appendText(line + "\n")
        }
    }

    fun auditLog(): String = runCatching {
        val f = File(logDir, "audit.log")
        if (!f.exists()) "" else f.readText().takeLast(MAX_LOG_BYTES)
    }.getOrDefault("")

    fun clearAuditLog() {
        runCatching { logDir.listFiles()?.forEach { it.delete() } }
    }

    companion object {
        private const val MAX_LOG_BYTES = 64 * 1024
        const val DEFAULT_SYSTEM_PROMPT =
            "Ты — NeuroAgent, автономный агент на Android. Для действий на устройстве используй инструменты. " +
                "Сначала проверь состояние экрана, затем действуй, и после каждого действия проверяй результат. " +
                "Отвечай кратко, на языке пользователя."
    }
}
