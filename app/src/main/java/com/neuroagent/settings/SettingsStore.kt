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
import com.neuroagent.system.SecretStore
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

    /**
     * True when Keystore-backed encrypted prefs are usable. False after a Keystore
     * failure: [prefs] falls back to a plain file and the app still starts (v2 could
     * die before the first frame on a broken Keystore). API keys and MCP server tokens
     * are never written into the fallback — they live in [secrets] — but the fallback
     * still holds endpoints/prompts unencrypted, so the UI warns the user
     * (see [com.neuroagent.ui.SettingsScreen]).
     */
    var securePrefsAvailable: Boolean = true
        private set

    private val prefs: SharedPreferences = run {
        try {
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
        } catch (e: Exception) {
            securePrefsAvailable = false
            android.util.Log.w("SettingsStore", "secure prefs unavailable, plain fallback", e)
            context.applicationContext.getSharedPreferences("neuroagent_prefs_fallback", Context.MODE_PRIVATE)
        }
    }

    /** API keys live outside the preferences file, encrypted by a Keystore-only key. */
    private val secrets = SecretStore(context.applicationContext)

    init {
        // Migration must never abort construction: a failed step leaves the schema
        // version untouched so the next start retries instead of dying on launch.
        runCatching { migrate() }
            .onFailure { android.util.Log.w("SettingsStore", "migration failed", it) }
    }

    /**
     * Key renames must never lose user data: each step is idempotent and the version lives
     * in the plain preferences file so it is readable before the Keystore is available.
     * When a secret cannot be persisted (Keystore down) the schema version is NOT bumped,
     * so the move is retried on a later start instead of deleting the only copy.
     */
    private fun migrate() {
        val from = uiPrefs.getInt(KEY_SCHEMA, 0)
        if (from >= SCHEMA_VERSION) return
        var pending = false

        if (from < 1) {
            // Early builds exposed a single "screen" gate that mixed reading and acting.
            val legacyRead = prefs.getBoolean("perm.screen_read", false)
            val legacyAct = prefs.getBoolean("perm.screen_actions", false)
            if (legacyRead) prefs.edit().putBoolean("perm.a11y_read", true).apply()
            if (legacyAct) prefs.edit().putBoolean("perm.a11y_actions", true).apply()
        }
        if (from < 2) {
            // Move slot API keys from EncryptedSharedPreferences into SecretStore.
            for (index in 0..2) {
                val stored = prefs.getString("slot$index.key", "") ?: ""
                if (stored.isNotBlank() && secrets.get(secretName(index)) == null) {
                    if (secrets.put(secretName(index), stored)) {
                        prefs.edit().remove("slot$index.key").apply()
                    } else {
                        // Keep the encrypted copy until the Keystore accepts it.
                        pending = true
                    }
                }
            }
        }
        if (from < 3) {
            // MCP server tokens move out of the mcp.servers JSON into SecretStore so a
            // plain-prefs fallback (broken Keystore) can never leak them.
            val legacy = com.neuroagent.mcp.JsonRpcCodec.decodeServers(
                prefs.getString("mcp.servers", "[]") ?: "[]"
            )
            if (legacy.any { it.token.isNotBlank() && secrets.get(mcpSecretName(it.name)) == null }) {
                saveMcpServers(legacy)
                if (legacy.any { it.token.isNotBlank() && secrets.get(mcpSecretName(it.name)) == null }) {
                    pending = true
                }
            }
        }

        if (!pending) uiPrefs.edit().putInt(KEY_SCHEMA, SCHEMA_VERSION).apply()
    }

    fun cloudSlot(index: Int): CloudSlot {
        require(index in 0..2) { "Cloud slot must be 0..2" }
        return CloudSlot(
            endpoint = prefs.getString("slot$index.endpoint", "") ?: "",
            apiKey = secrets.get(secretName(index)) ?: prefs.getString("slot$index.key", "") ?: "",
            model = prefs.getString("slot$index.model", "") ?: "",
        )
    }

    fun saveCloudSlot(index: Int, slot: CloudSlot) {
        require(index in 0..2)
        secrets.put(secretName(index), slot.apiKey.trim())
        prefs.edit()
            .putString("slot$index.endpoint", slot.endpoint.trim())
            .remove("slot$index.key")
            .putString("slot$index.model", slot.model.trim())
            .apply()
    }

    private fun secretName(index: Int) = "slot$index.key"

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

    /** Reading and writing files outside app storage; SAF roots are listed separately. */
    var allowFileAccess: Boolean
        get() = prefs.getBoolean("perm.files", false)
        set(value) { prefs.edit().putBoolean("perm.files", value).apply() }

    /** Durable memory the agent may read and extend. Off by default like every capability. */
    var allowMemory: Boolean
        get() = prefs.getBoolean("perm.memory", false)
        set(value) { prefs.edit().putBoolean("perm.memory", value).apply() }

    /** Remote MCP servers. Off by default: a configured URL alone must not enable calls. */
    var allowMcp: Boolean
        get() = prefs.getBoolean("perm.mcp", false)
        set(value) { prefs.edit().putBoolean("perm.mcp", value).apply() }

    /** Background subagents. Off by default: each one is another autonomous request. */
    var allowSubagents: Boolean
        get() = prefs.getBoolean("perm.subagents", false)
        set(value) { prefs.edit().putBoolean("perm.subagents", value).apply() }

    /** Web search and page reading. Read-only network access, still opt-in. */
    var allowWeb: Boolean
        get() = prefs.getBoolean("perm.web", false)
        set(value) { prefs.edit().putBoolean("perm.web", value).apply() }

    /** Device calendar through CalendarContract; the runtime permission is separate. */
    var allowCalendar: Boolean
        get() = prefs.getBoolean("perm.calendar", false)
        set(value) { prefs.edit().putBoolean("perm.calendar", value).apply() }

    /** One-shot scheduled agent tasks. */
    var allowSchedules: Boolean
        get() = prefs.getBoolean("perm.schedules", false)
        set(value) { prefs.edit().putBoolean("perm.schedules", value).apply() }

    /**
     * Configured MCP servers. Tokens live in [secrets] (Keystore-backed), keyed by
     * server name; the `mcp.servers` JSON keeps only name/url. A legacy JSON token is
     * still honoured for reading until migration moves it, and a token the Keystore
     * refused to encrypt stays in the JSON only while the prefs themselves are encrypted
     * — the plain fallback never receives it.
     */
    val mcpServers: List<com.neuroagent.mcp.McpServerConfig>
        get() = com.neuroagent.mcp.JsonRpcCodec.decodeServers(prefs.getString("mcp.servers", "[]") ?: "[]")
            .map { server ->
                server.copy(token = secrets.get(mcpSecretName(server.name)) ?: server.token)
            }

    fun saveMcpServers(servers: List<com.neuroagent.mcp.McpServerConfig>) {
        val stripped = servers.map { server ->
            val token = server.token.trim()
            val stored = if (token.isBlank()) true else secrets.put(mcpSecretName(server.name), token)
            server.copy(
                token = when {
                    stored -> ""
                    securePrefsAvailable -> token // legacy encrypted-prefs path, same safety as before
                    else -> "" // never write a token into the plain fallback
                },
            )
        }
        prefs.edit()
            .putString("mcp.servers", com.neuroagent.mcp.JsonRpcCodec.encodeServers(stripped))
            .apply()
        // Tokens of servers removed from the list must not linger in the store.
        val wanted = servers.map { mcpSecretName(it.name) }.toSet()
        secrets.names("mcp.").filterNot { it in wanted }.forEach { secrets.remove(it) }
    }

    fun addMcpServer(server: com.neuroagent.mcp.McpServerConfig) {
        if (!server.isConfigured) return
        val next = mcpServers.filterNot { it.name == server.name } + server
        saveMcpServers(next)
    }

    fun removeMcpServer(name: String) {
        saveMcpServers(mcpServers.filterNot { it.name == name })
    }

    /** SecretStore key for an MCP server token; the name is flattened to key-safe chars. */
    private fun mcpSecretName(serverName: String) =
        "mcp.${serverName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.token"

    /** SAF tree URIs the user granted via the folder picker. Empty until the user adds one. */
    val fileRoots: Set<String>
        get() = prefs.getStringSet("files.roots", emptySet())?.toSet() ?: emptySet()

    fun addFileRoot(treeUri: String) {
        if (treeUri.isBlank()) return
        val next = fileRoots + treeUri
        prefs.edit().putStringSet("files.roots", next).apply()
    }

    fun removeFileRoot(treeUri: String) {
        val next = fileRoots - treeUri
        prefs.edit().putStringSet("files.roots", next).apply()
    }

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
        private const val KEY_SCHEMA = "schema.version"
        private const val SCHEMA_VERSION = 3
        const val DEFAULT_SYSTEM_PROMPT =
            "Ты — NeuroAgent, автономный агент на Android. Для действий на устройстве используй инструменты. " +
                "Сначала проверь состояние экрана, затем действуй, и после каждого действия проверяй результат. " +
                "Отвечай кратко, на языке пользователя."
    }
}
