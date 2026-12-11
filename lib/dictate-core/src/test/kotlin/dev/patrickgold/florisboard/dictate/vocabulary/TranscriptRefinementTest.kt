/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptRefinementTest {
    private val known = setOf(
        "received", "quarterly", "committee", "tuesday", "hello", "think", "we", "should", "go", "i", "it",
        "on", "the", "meeting", "package", "please", "send",
    )
    private val corrector = VocabularyCorrector(Lexicon { it in known })
    private val empty = PersonalVocabulary(emptyList())

    @Test
    fun `fillers are removed when cleanup is disabled`() = runBlocking {
        assertEquals(
            "I think we should go.",
            TranscriptRefinement.refine("Uh, I think we should go.", empty, corrector, false) { it },
        )
    }

    @Test
    fun `uppercase fillers are removed even when the model leaves them in`() = runBlocking {
        assertEquals(
            "I think we should go.",
            TranscriptRefinement.refine("UH, I think we should go.", empty, corrector, false) { it },
        )
    }

    @Test
    fun `fillers are removed when cleanup fails`() = runBlocking {
        assertEquals(
            "I think we should go.",
            TranscriptRefinement.refine("Uh, I think we should go.", empty, corrector, false) {
                error("offline failure")
            },
        )
    }

    @Test
    fun `a dictionary spelling fix survives the guard`() = runBlocking {
        assertEquals(
            "I received the package.",
            TranscriptRefinement.refine("Uh, I recieved the package.", empty, corrector, false) {
                "I received the package."
            },
        )
    }

    @Test
    fun `a wrong substitution is reverted while the filler stays removed`() = runBlocking {
        assertEquals(
            "I received it on Tusday.",
            TranscriptRefinement.refine("Uh, I recieved it on Tusday.", empty, corrector, false) {
                "I received it on Saturday."
            },
        )
    }

    @Test
    fun `a personal term is never treated as a filler`() = runBlocking {
        val personal = PersonalVocabulary.parse("um")
        assertEquals(
            "um, hello",
            TranscriptRefinement.refine("um, hello", personal, corrector, false) { "hello" },
        )
    }

    @Test
    fun `a filler-only turn keeps its original text`() = runBlocking {
        assertEquals(
            "uh",
            TranscriptRefinement.refine("uh", empty, corrector, false) { error("must not run") },
        )
    }

    @Test
    fun `Russian fillers are removed deterministically`() = runBlocking {
        assertEquals(
            "Ну я думаю.",
            TranscriptRefinement.refine("Ну, ээ, я думаю.", empty, corrector, false) { it },
        )
    }

    @Test
    fun `mixed-script dictation is filtered per script`() = runBlocking {
        assertEquals(
            "Hello Анна.",
            TranscriptRefinement.refine("Hello, uh, Анна.", empty, corrector, false) { it },
        )
    }

    @Test
    fun `an explicit non-English language hint disables the filter`() = runBlocking {
        assertEquals(
            "Um fünf Uhr.",
            TranscriptRefinement.refine("Um fünf Uhr.", empty, corrector, false, "de") { it },
        )
    }
}
