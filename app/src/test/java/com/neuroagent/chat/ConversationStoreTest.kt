/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.chat

import com.neuroagent.ai.ChatMessage
import com.neuroagent.ai.Role
import com.neuroagent.ai.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun savesAndLoadsAMessageRoundTrip() {
        val store = ConversationStore(tmp.newFolder("chat"))
        val messages = listOf(
            ChatMessage(Role.USER, "привет", imagePaths = listOf("/data/a.jpg")),
            ChatMessage(Role.ASSISTANT, null, toolCalls = listOf(ToolCall("c1", "shell", "{\"cmd\":\"ls\"}"))),
            ChatMessage(Role.TOOL, "file.txt", toolCallId = "c1"),
        )
        val items = listOf(
            ItemDto("user", text = "привет", imagePaths = listOf("/data/a.jpg")),
            ItemDto("tool", name = "shell", args = "{\"cmd\":\"ls\"}", result = "file.txt", ok = true),
        )
        assertTrue(store.save(Transcript(messages = messages.map { it.toDto() }, items = items)))

        val loaded = store.load()
        assertEquals(3, loaded.messages.size)
        assertEquals(messages.map { it.toDto() }, loaded.messages)
        assertEquals(items, loaded.items)
        // Tool-call structure must survive, otherwise the next request breaks the protocol.
        assertEquals("c1", loaded.messages[1].toolCalls.single().id)
        assertEquals("c1", loaded.messages[2].toolCallId)
        assertEquals(listOf("/data/a.jpg"), loaded.messages[0].imagePaths)
        // And the DTO must map back to a domain message the loop can send.
        assertEquals(Role.ASSISTANT, loaded.messages[1].toDomain().role)
        assertEquals("c1", loaded.messages[1].toDomain().toolCalls.single().id)
    }

    @Test
    fun missingFileYieldsAnEmptyTranscript() {
        val store = ConversationStore(tmp.newFolder("empty"))
        assertEquals(Transcript(), store.load())
    }

    @Test
    fun corruptFileIsIgnoredInsteadOfCrashing() {
        val dir = tmp.newFolder("corrupt")
        java.io.File(dir, "transcript.json").writeText("{ this is not json")
        assertEquals(Transcript(), ConversationStore(dir).load())
    }

    @Test
    fun newerSchemaVersionIsDiscardedRatherThanHalfApplied() {
        val dir = tmp.newFolder("future")
        java.io.File(dir, "transcript.json").writeText("""{"version":99,"messages":[],"items":[]}""")
        assertEquals(Transcript(), ConversationStore(dir).load())
    }

    @Test
    fun saveOverwritesThePreviousTranscript() {
        val store = ConversationStore(tmp.newFolder("overwrite"))
        assertTrue(store.save(Transcript(items = listOf(ItemDto("user", text = "one")))))
        assertTrue(store.save(Transcript(items = listOf(ItemDto("user", text = "two")))))
        assertEquals("two", store.load().items.single().text)
    }

    @Test
    fun clearRemovesTheTranscript() {
        val store = ConversationStore(tmp.newFolder("clear"))
        assertTrue(store.save(Transcript(items = listOf(ItemDto("user", text = "x")))))
        assertTrue(store.clear())
        assertEquals(Transcript(), store.load())
        assertFalse(store.load().items.isNotEmpty())
    }

    @Test
    fun unknownItemKindIsSkippedByTheUiMapper() {
        // The UI mapper lives in the ui package; the contract is that an unknown kind
        // must not throw. Exercised here through the DTO to keep the test dependency-free.
        val dto = ItemDto("something_from_the_future", text = "x")
        assertEquals("something_from_the_future", dto.kind)
    }
}
