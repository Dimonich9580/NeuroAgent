/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.system

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps secrets (API keys) apart from ordinary preferences: one AES-256-GCM key lives in
 * the Android Keystore and never leaves it, while the ciphertext is a small file in app
 * storage. Unlike EncryptedSharedPreferences this does not pull a deprecated library into
 * the code path and gives a plain "key is unavailable" failure instead of a crash.
 *
 * Format: "v1:" + base64(iv) + ":" + base64(ciphertext).
 */
class SecretStore(context: Context) {

    private val file = File(context.filesDir, "secrets.v1")

    private val cache = mutableMapOf<String, String>()

    init {
        runCatching { readAll() }.getOrDefault(emptyMap()).forEach { (k, v) -> cache[k] = v }
    }

    fun get(name: String): String? = cache[name]

    /** Names of stored secrets matching [prefix] — callers never see the values. */
    fun names(prefix: String): Set<String> = cache.keys.filter { it.startsWith(prefix) }.toSet()

    /**
     * @return true when the value reached the on-disk ciphertext store; false when the
     * Keystore refused to encrypt it (callers must then keep their own copy rather than
     * delete the plaintext source and silently lose the secret on the next start).
     */
    fun put(name: String, value: String): Boolean {
        if (value.isBlank()) {
            remove(name)
            return true
        }
        cache[name] = value
        return persist()
    }

    fun remove(name: String): Boolean {
        if (cache.remove(name) == null) return true
        return persist()
    }

    fun clear() {
        cache.clear()
        runCatching { file.delete() }
    }

    private fun persist(): Boolean {
        // If encryption is unavailable, keep the existing on-disk values untouched
        // instead of silently overwriting secrets with empty ciphertext.
        val lines = cache.entries.mapNotNull { (k, v) ->
            encrypt(v)?.let { "$k=$it" }
        }
        if (lines.size < cache.size) {
            android.util.Log.w("SecretStore", "encryption unavailable, secrets not persisted")
            return false
        }
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(lines.joinToString("\n"))
        }.isSuccess
    }

    private fun readAll(): Map<String, String> {
        if (!file.isFile) return emptyMap()
        return file.readLines()
            .mapNotNull { line ->
                val cut = line.indexOf('=')
                if (cut <= 0) return@mapNotNull null
                val name = line.substring(0, cut)
                val plain = decrypt(line.substring(cut + 1)) ?: return@mapNotNull null
                name to plain
            }
            .toMap()
    }

    private fun encrypt(value: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val body = Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        "v1:$iv:$body"
    }.getOrNull()

    private fun decrypt(payload: String): String? = runCatching {
        val parts = payload.split(':')
        if (parts.size != 3 || parts[0] != "v1") return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(128, Base64.decode(parts[1], Base64.NO_WRAP)),
        )
        cipher.doFinal(Base64.decode(parts[2], Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "neuroagent_secrets_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
