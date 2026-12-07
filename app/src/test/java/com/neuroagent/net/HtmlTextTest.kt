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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlTextTest {

    @Test
    fun stripDropsScriptsStylesAndTags() {
        val html = """
            <html><head><style>body{color:red}</style><script>alert(1)</script></head>
            <body><h1>Заголовок</h1><p>Первый&nbsp;абзац &amp; ещё</p><div>Второй</div></body></html>
        """.trimIndent()
        val text = HtmlText.strip(html)
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("color:red"))
        assertFalse(text.contains("<"))
        assertTrue(text.contains("Заголовок"))
        assertTrue(text.contains("Первый абзац & ещё"))
        assertTrue(text.contains("Второй"))
    }

    @Test
    fun numericAndNamedEntitiesAreDecoded() {
        assertEquals("a<b>c", HtmlText.decodeEntities("a&lt;b&gt;c"))
        assertEquals("«ё»", HtmlText.decodeEntities("&#171;ё&#187;"))
        assertEquals("A", HtmlText.decodeEntities("&#x41;"))
    }

    @Test
    fun duckDuckGoRedirectsResolveToRealTargets() {
        val html = """
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fpage%3Fid%3D1&amp;rut=abc">Пример</a>
            <a class="result__snippet" href="#">Фрагмент ответа</a>
            <a class="result__a" href="https://direct.example/item">Прямая ссылка</a>
            <a class="result__snippet">Второй фрагмент</a>
        """.trimIndent()
        val hits = HtmlText.parseDuckDuckGo(html)
        assertEquals(2, hits.size)
        assertEquals("https://example.org/page?id=1", hits[0].url)
        assertEquals("Пример", hits[0].title)
        assertEquals("Фрагмент ответа", hits[0].snippet)
        assertEquals("https://direct.example/item", hits[1].url)
        assertEquals("Прямая ссылка", hits[1].title)
    }

    @Test
    fun limitCapsResultCount() {
        val one = """<a class="result__a" href="https://a.test">A</a>"""
        val hits = HtmlText.parseDuckDuckGo(one.repeat(10), limit = 3)
        assertEquals(3, hits.size)
    }

    @Test
    fun fetchableAcceptsOnlyHttpAndHttps() {
        assertTrue(HtmlText.isFetchable("https://example.org"))
        assertTrue(HtmlText.isFetchable("http://example.org/a?b=1"))
        assertFalse(HtmlText.isFetchable("file:///etc/passwd"))
        assertFalse(HtmlText.isFetchable("intent://scan/#Intent;end"))
        assertFalse(HtmlText.isFetchable("javascript:alert(1)"))
        assertFalse(HtmlText.isFetchable("https://example.org/a b"))
    }

    @Test
    fun brokenMarkupDoesNotThrow() {
        assertTrue(HtmlText.parseDuckDuckGo("<a class=\"result__a\" href=\"not a url\">x</a>").isEmpty())
    }
}
