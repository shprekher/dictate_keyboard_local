/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeaningGuardTest {
    private val spell: (String, String) -> Boolean = { from, to ->
        when (from.lowercase() to to.lowercase()) {
            "recieved" to "received", "qarterly" to "quarterly",
            "commitee" to "committee", "tusday" to "tuesday" -> true
            else -> false
        }
    }

    @Test
    fun `fillers and immediate repeats may be deleted`() {
        assertTrue(MeaningGuard.accept("um hello hello", "Hello!"))
        assertEquals("Hello!", MeaningGuard.repair("um hello hello", "Hello!"))
        assertEquals("I think we should go.", MeaningGuard.repair("Uh, I, uh, think we should go.", "I think we should go."))
    }

    @Test
    fun `a dictionary spelling fix is accepted and survives`() {
        assertEquals("I received the package.", MeaningGuard.repair("I recieved the package.", "I received the package.", spell))
        assertEquals("I received it on Tusday.", MeaningGuard.repair("I recieved it on Tusday.", "I received it on Saturday.", spell))
        assertEquals("received", MeaningGuard.repair("recieved uh", "received", spell))
    }

    @Test
    fun `a disallowed substitution is reverted without discarding the rest`() {
        assertEquals("Hello, Анна.", MeaningGuard.repair("Hello, uh, Анна.", "Hello, Anna."))
        assertEquals("the cat sat", MeaningGuard.repair("the cat sat", "a cat sat"))
        assertEquals("US", MeaningGuard.repair("US", "us"))
        assertEquals("iPhone", MeaningGuard.repair("iPhone", "Iphone"))
    }

    @Test
    fun `a protected term cannot be deleted`() {
        assertEquals("um hello", MeaningGuard.repair("um hello", "hello", protected = { it == "um" }))
        assertFalse(MeaningGuard.accept("um hello", "hello", protected = { it == "um" }))
    }

    @Test
    fun `structural changes keep the pre-model text`() {
        for ((before, after) in listOf(
            "hello" to "um hello",
            "hello" to "hello hello",
            "hello world" to "world hello",
            "gonna go" to "going to go",
            "minus five" to "five",
        )) {
            assertEquals(before, MeaningGuard.repair(before, after), "$before -> $after")
            assertFalse(MeaningGuard.accept(before, after), "$before -> $after")
        }
    }

    @Test
    fun `numbers negations and symbols are invariants`() {
        for ((before, after) in listOf(
            "I paid 1.05" to "I paid 1.50",
            "10%" to "10",
            "do not go" to "do go",
            "не надо" to "надо",
            "не не надо" to "не надо",
            "John" to "Jane",
            "кринжовый вайб" to "неприятное ощущение",
        )) {
            assertFalse(MeaningGuard.accept(before, after), "$before -> $after")
        }
    }

    @Test
    fun `punctuation and capitalisation are free`() {
        assertEquals("Hello!", MeaningGuard.repair("Hello.", "Hello!"))
        assertEquals("Hello.", MeaningGuard.repair("hello", "Hello."))
        assertTrue(MeaningGuard.accept("hello", "Hello."))
    }

    @Test
    fun `a rejected split or merge keeps the rest of the cleanup including question mark and casing`() {
        assertEquals(
            "Кто то пришёл?",
            MeaningGuard.repair("кто то пришёл", "Кто-то пришёл?"),
        )
        assertEquals(
            "Кто-то пришёл?",
            MeaningGuard.repair("кто то пришёл", "Кто-то пришёл?", compoundFix = { from, to ->
                from == "кто то" && to.lowercase() == "кто-то"
            }),
        )
    }

    @Test
    fun `a rejected insertion is dropped locally while punctuation survives`() {
        assertEquals(
            "Ты знаешь, где он живёт?",
            MeaningGuard.repair("ты знаешь где он живёт", "Ты просто знаешь, где он живёт?"),
        )
        assertEquals(
            "Ты знаешь, где он живёт?",
            MeaningGuard.repair("ты знаешь где он живёт", "Ты знаешь, где он живёт? Он дома."),
        )
    }

    @Test
    fun `accepted and rejected replacements are judged locally and keep model punctuation`() {
        val school = { from: String, to: String -> from == "школа" && to == "школу" }
        assertEquals(
            "Они пошли в школу?",
            MeaningGuard.repair("они пошли в школа", "Они пошли в школу?", spellingFix = school),
        )
        assertEquals(
            "Они пошли в школа?",
            MeaningGuard.repair("они пошли в школа", "Они пошли в школу?", spellingFix = { _, _ -> false }),
        )
        assertEquals(
            "They went to their house?",
            MeaningGuard.repair("they went to there house", "They went to their house?", spellingFix = { from, to ->
                from == "there" && to == "their"
            }),
        )
    }

    @Test
    fun `split and merge reverts restore source words locally`() {
        assertEquals(
            "They have alot of work?",
            MeaningGuard.repair("they have alot of work", "They have a lot of work?"),
        )
        assertEquals(
            "They have a lot of work?",
            MeaningGuard.repair("they have alot of work", "They have a lot of work?", compoundFix = { from, to ->
                from == "alot" && to == "a lot"
            }),
        )
        assertEquals(
            "They have some thing?",
            MeaningGuard.repair("they have some thing", "They have something?", compoundFix = { _, _ -> false }),
        )
    }

    @Test
    fun `protected tokens cannot be changed by broad replacements`() {
        assertFalse(
            MeaningGuard.accept(
                "um hello", "hi hello",
                spellingFix = { _, _ -> true },
                protected = { it == "um" },
            ),
        )
        assertEquals(
            "um hello",
            MeaningGuard.repair("um hello", "hi hello", spellingFix = { _, _ -> true }, protected = { it == "um" }),
        )
    }
}
