/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TranscriptChunkerTest {
    @Test
    fun `short text stays one chunk`() {
        val chunks = TranscriptChunker.chunk("Hello. World.")
        assertEquals(1, chunks.size)
        assertEquals("Hello. World.", chunks.single().text)
        assertEquals("", chunks.single().separatorAfter)
    }

    @Test
    fun `long text is split under the budget and keeps every word`() {
        val text = "This is a sentence about the project. ".repeat(100)
        val chunks = TranscriptChunker.chunk(text, 300)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.text.length <= 300 }, "oversized chunk: ${chunks.map { it.text.length }}")
        val expected = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val actual = chunks.joinToString(" ") { it.text }.split(Regex("\\s+")).filter { it.isNotBlank() }
        assertEquals(expected, actual)
    }

    @Test
    fun `paragraph breaks are preserved as separators`() {
        val first = "A sentence about the first topic. ".repeat(20)
        val second = "A sentence about the second topic. ".repeat(20)
        val chunks = TranscriptChunker.chunk("$first\n\n$second", 800)
        assertEquals(2, chunks.size)
        assertEquals("\n\n", chunks[0].separatorAfter)
        assertEquals("", chunks[1].separatorAfter)
    }

    @Test
    fun `a sentence without spaces is hard split`() {
        val text = "x".repeat(1_000)
        val chunks = TranscriptChunker.chunk(text, 300)
        assertTrue(chunks.all { it.text.length <= 300 })
        assertEquals(text, chunks.joinToString("") { it.text })
    }

    @Test
    fun `the budget must be sane`() {
        assertFailsWith<IllegalArgumentException> { TranscriptChunker.chunk("text", 100) }
    }
}
