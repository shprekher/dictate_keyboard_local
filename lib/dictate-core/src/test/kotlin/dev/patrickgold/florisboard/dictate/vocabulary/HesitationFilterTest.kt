/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import kotlin.test.Test
import kotlin.test.assertEquals

class HesitationFilterTest {
    private fun filter(input: String, language: String? = null) = HesitationFilter.apply(input, language)

    @Test
    fun `non-matching input is byte-for-byte unchanged`() {
        for (input in listOf(
            "  First  paragraph.\r\n\r\n\tSecond paragraph.  ",
            "Первый абзац.\n\nВторой абзац.",
            "Umbrella, human, humble.",
            "The UM model and the UH campus.",
            "I think, Uh, we should go.",
            "Ask Um about the meeting.",
            "Um Smith joined yesterday.",
            "Keep a gap of 20 um.",
            "Use um 20.",
            "10 mm is one centimetre.",
            "5 мм — это полсантиметра.",
            "Uh-huh, um-hum, uh‑huh, uh–huh, uh—huh, uh−huh.",
            "Visit uh.com and example.um or https://example.com/um.",
            "Use @uh or uh@example.com and folder/um or C:\\um.",
            "He said \"uh\", not \"ah\".",
            "He said \"I uh think so\".",
            "He said 'I don't uh think so'.",
            "He said ‘I don’t uh think so’.",
            "He said «I uh think so».",
            "He said „I uh think so“.",
            "An unfinished quote: \"I uh think",
            "He said \"I \\\"uh\\\" think so\".",
            "Keep `I uh think` verbatim.",
        )) {
            assertEquals(input, filter(input), input)
        }
    }

    @Test
    fun `quoted sounds are removed only outside the quote`() {
        assertEquals("He said \"uh\".", filter("Um, He said \"uh\"."))
        assertEquals("He said \"uh\", I agree.", filter("He said \"uh\", um, I agree."))
    }

    @Test
    fun `uppercase and capitalised fillers at sentence starts are removed`() {
        for ((input, expected) in listOf(
            "UH, I think we should go." to "I think we should go.",
            "UM, I think so." to "I think so.",
            "Uh I think we should go." to "I think we should go.",
            "Uh so what happened?" to "So what happened?",
            "Hmm, let me see." to "Let me see.",
            "Mm, okay." to "Okay.",
            "Er, that's fine." to "That's fine.",
            "Umm, I don't know." to "I don't know.",
            "uhh, yeah, I guess so." to "Yeah, I guess so.",
            "Uh eight year old kid." to "Eight year old kid.",
            "Uh, um, okay" to "Okay",
            "uh, um, okay" to "Okay",
            "Uh... so I said" to "So I said",
        )) {
            assertEquals(expected, filter(input), input)
        }
    }

    @Test
    fun `Russian and mixed-script dictation is filtered per script`() {
        assertEquals("Я думаю, да.", filter("Э, я думаю, да."))
        assertEquals("Я думаю.", filter("Эээ, я думаю."))
        assertEquals("Ну я думаю.", filter("Ну, ээ, я думаю."))
        assertEquals("Ну я думаю.", filter("Ну, эм, я думаю."))
        assertEquals("Я думаю", filter("эм, я думаю"))
        assertEquals("Hello Анна.", filter("Hello, uh, Анна.", "en"))
        assertEquals("Hello Анна.", filter("Hello, uh, Анна.", "detect"))
        assertEquals("Сказал слово.", filter("Сказал um слово.", "detect"))
        assertEquals("Я", filter("Э, я", "ru"))
    }

    @Test
    fun `an explicit non-English language disables the filter`() {
        assertEquals("Um, five.", filter("Um, five.", "de"))
        assertEquals("Um fünf Uhr.", filter("Um fünf Uhr.", "de"))
        assertEquals("Um, five.", filter("Um, five.", "kk"))
        assertEquals("Um, five.", filter("Um, five.", "ru"))
        assertEquals("Э, я", filter("Э, я", "en"))
    }

    @Test
    fun `only whitespace and capitalisation adjacent to a removed sound are repaired`() {
        for ((input, expected) in listOf(
            "Uh, I, uh, think we should meet." to "I think we should meet.",
            "I, uh, um, think." to "I think.",
            "I uh think." to "I think.",
            "I uh." to "I.",
            "I, uh, think." to "I think.",
            "We met. Uh. It rained." to "We met. It rained.",
            "First uh.\n\nUm, Second." to "First.\n\nSecond.",
            "  Uh, I  think.\n\n\tUm, I agree.  " to "  I  think.\n\n\tI agree.  ",
            "Uh, I agree." to "I agree.",
            "Uh, um, okay." to "Okay.",
        )) {
            assertEquals(expected, filter(input), input)
        }
    }

    @Test
    fun `personal terms are never removed`() {
        assertEquals("Um, hello", HesitationFilter.apply("Um, hello", null, listOf(0..1)))
        assertEquals("um, hello", HesitationFilter.apply("Uh, um, hello", null, listOf(4..5)))
    }

    @Test
    fun `filtering is idempotent`() {
        for (input in listOf("Uh, I, uh, think.", "\"I uh think\" um I agree.", "uh um", "Ну, ээ, я думаю.")) {
            val once = filter(input)
            assertEquals(once, filter(once))
        }
    }
}
