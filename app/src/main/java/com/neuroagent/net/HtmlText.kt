/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.net

/** One search result, already resolved to a real URL. */
data class SearchHit(val title: String, val url: String, val snippet: String)

/**
 * HTML helpers for the web tools. Kept dependency-free and pure so the parsing rules
 * are unit-tested without a network: a search page is not an API and will change shape.
 */
object HtmlText {

    private val scriptOrStyle = Regex("""<(script|style)[^>]*>.*?</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val blockBreak = Regex("""</?(p|div|br|li|tr|h[1-6])[^>]*>""", RegexOption.IGNORE_CASE)
    private val tag = Regex("""<[^>]+>""")
    private val spaces = Regex("""[ \t\u00A0]+""")
    private val blankLines = Regex("""\n{3,}""")

    private val resultLink = Regex(
        """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val resultSnippet = Regex(
        """<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    fun strip(html: String): String {
        val withoutScripts = scriptOrStyle.replace(html, " ")
        val withBreaks = blockBreak.replace(withoutScripts, "\n")
        val noTags = tag.replace(withBreaks, " ")
        val decoded = decodeEntities(noTags)
        return decoded
            .lineSequence()
            .map { spaces.replace(it, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .let { blankLines.replace(it, "\n\n") }
    }

    fun decodeEntities(text: String): String {
        val named = mapOf(
            "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"",
            "&#39;" to "'", "&#x27;" to "'", "&apos;" to "'", "&nbsp;" to " ",
            "&mdash;" to "—", "&ndash;" to "–", "&hellip;" to "…",
        )
        var out = text
        named.forEach { (entity, value) -> out = out.replace(entity, value, ignoreCase = true) }
        out = Regex("""&#(\d+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.let { code -> String(Character.toChars(code)) } ?: m.value
        }
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { code -> String(Character.toChars(code)) } ?: m.value
        }
        return out
    }

    /**
     * Parses a DuckDuckGo HTML results page. Links come through a redirect wrapper
     * (`//duckduckgo.com/l/?uddg=<encoded>`), so the real target is decoded here.
     */
    fun parseDuckDuckGo(html: String, limit: Int = 8): List<SearchHit> {
        val titles = resultLink.findAll(html).toList()
        if (titles.isEmpty()) return emptyList()
        val snippets = resultSnippet.findAll(html).map { strip(it.groupValues[1]) }.toList()
        return titles.mapIndexedNotNull { index, match ->
            val url = resolve(url = match.groupValues[1]) ?: return@mapIndexedNotNull null
            val title = strip(match.groupValues[2])
            if (title.isBlank()) return@mapIndexedNotNull null
            SearchHit(title, url, snippets.getOrElse(index) { "" })
        }.take(limit)
    }

    private fun resolve(url: String): String? {
        val raw = decodeEntities(url)
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        val uddg = Regex("""[?&]uddg=([^&]+)""").find(raw)?.groupValues?.get(1) ?: return null
        return java.net.URLDecoder.decode(uddg, "UTF-8")
    }

    /** Only http(s) are fetched: file:// and intent:// would escape the web sandbox. */
    fun isFetchable(url: String): Boolean {
        val lower = url.trim().lowercase()
        return (lower.startsWith("http://") || lower.startsWith("https://")) && !lower.contains(" ")
    }
}
