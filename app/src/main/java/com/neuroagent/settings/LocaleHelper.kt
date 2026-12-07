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
import android.content.res.Configuration
import java.util.Locale

/**
 * Applies the in-app language override. Reading it straight from the plain
 * "neuroagent_ui" file avoids touching the Keystore during attachBaseContext(),
 * which runs before any activity exists.
 */
object LocaleHelper {

    fun applyLanguageTag(context: Context): String =
        context.getSharedPreferences("neuroagent_ui", Context.MODE_PRIVATE)
            .getString("ui.language", "")
            .orEmpty()

    /** Returns a context configured for the override, or the original when following the system. */
    fun wrap(base: Context): Context {
        val tag = applyLanguageTag(base)
        if (tag.isBlank()) return base
        val locale = runCatching { Locale.forLanguageTag(tag) }.getOrNull() ?: return base
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}