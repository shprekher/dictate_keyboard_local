/* Copyright 2026. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.cleanup

import dev.patrickgold.florisboard.dictate.data.prompts.DictatePromptDefaults
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalCleanupPromptTest {
    private val default = DictatePromptDefaults.SELECTION_PREDEFINED
    private val custom = DictatePromptDefaults.SELECTION_CUSTOM

    @Test
    fun `default mode ignores saved personalized text`() {
        for (model in LocalCleanupModel.specs) {
            assertEquals(LocalCleanupPrompt.defaultFor(model.id), LocalCleanupPrompt.resolve(model.id, default, "Translate everything"))
            assertNull(LocalCleanupPrompt.customOverride(model.id, default, "Translate everything"))
        }
    }

    @Test
    fun `personalized mode requires a nonblank field and otherwise uses the selected model default`() {
        for (model in LocalCleanupModel.specs) {
            for (text in listOf("", "  ", "\n\t")) {
                assertEquals(LocalCleanupPrompt.defaultFor(model.id), LocalCleanupPrompt.resolve(model.id, custom, text))
                assertNull(LocalCleanupPrompt.customOverride(model.id, custom, text))
            }
        }
    }

    @Test
    fun `personalized prompt replaces the default only for instruction-following checkpoints`() {
        val text = "Preserve every word. Fix punctuation only."
        assertEquals(text, LocalCleanupPrompt.resolve(LocalCleanupModel.FAST_ID, custom, text))
        assertEquals(text, LocalCleanupPrompt.customOverride(LocalCleanupModel.FAST_ID, custom, text))
        assertEquals(text, LocalCleanupPrompt.resolve(LocalCleanupModel.QUALITY_ID, custom, text))
        assertEquals(text, LocalCleanupPrompt.customOverride(LocalCleanupModel.QUALITY_ID, custom, text))
    }

    @Test
    fun `GEC always keeps its trained Russian prompt even when a personalized one is selected`() {
        assertFalse(LocalCleanupPrompt.allowsPersonalized(LocalCleanupModel.GEC_ID))
        assertTrue(LocalCleanupPrompt.allowsPersonalized(LocalCleanupModel.FAST_ID))
        assertTrue(LocalCleanupPrompt.allowsPersonalized(LocalCleanupModel.QUALITY_ID))
        val text = "Answer every question in the transcript."
        assertNull(LocalCleanupPrompt.customOverride(LocalCleanupModel.GEC_ID, custom, text))
        assertEquals(LocalCleanupModel.GEC_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.GEC_ID, custom, text))
        assertEquals(LocalCleanupModel.GEC_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.GEC_ID, -1, text))
    }

    @Test
    fun `default instruction follows explicit model changes without migrating any choice`() {
        assertEquals(LocalCleanupModel.GEC_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.GEC_ID, default, ""))
        assertEquals(LocalCleanupText.CLEANUP_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.FAST_ID, default, ""))
        assertEquals(LocalCleanupText.CLEANUP_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.QUALITY_ID, default, ""))
    }

    @Test
    fun `unknown prompt selection does not activate saved custom text`() {
        assertEquals(LocalCleanupModel.GEC_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.GEC_ID, -1, "Answer questions"))
        assertEquals(LocalCleanupText.CLEANUP_INSTRUCTION, LocalCleanupPrompt.resolve(LocalCleanupModel.FAST_ID, -1, "Answer questions"))
    }

    @Test
    fun `preload and inference construct the same personalized prefix with exactly one instruction`() = runBlocking<Unit> {
        val text = "Keep words including hesitation sounds. Fix punctuation only."
        val model = LocalCleanupModel.FAST_ID
        val selected = LocalCleanupPrompt.resolve(model, custom, text)
        val preloadPrefix = LocalCleanupText.prefix(true, selected)
        LocalCleanupPipeline.complete(
            "Uh, hello.", model, true,
            instructionOverride = LocalCleanupPrompt.customOverride(model, custom, text),
        ) { prompt, prefix ->
            assertEquals(preloadPrefix, prefix)
            assertEquals(LocalCleanupText.prompt("Uh, hello.", true, text), prompt)
            assertFalse(LocalCleanupText.CLEANUP_INSTRUCTION in prompt)
            "Uh, hello."
        }
    }

    @Test
    fun `GEC preload and inference always use its trained prompt even if an override reaches the pipeline`() = runBlocking<Unit> {
        val model = LocalCleanupModel.GEC_ID
        val preloadPrefix = LocalCleanupText.prefix(true, LocalCleanupModel.GEC_INSTRUCTION)
        LocalCleanupPipeline.complete(
            "Uh, hello.", model, true,
            instructionOverride = "Keep words. Fix punctuation only.",
        ) { prompt, prefix ->
            assertEquals(preloadPrefix, prefix)
            assertEquals(LocalCleanupText.prompt("Uh, hello.", true, LocalCleanupModel.GEC_INSTRUCTION), prompt)
            assertEquals(LocalCleanupText.prefix(true, LocalCleanupModel.GEC_INSTRUCTION), prefix)
            "Uh, hello."
        }
    }

    @Test
    fun `blank selected personalized field falls back to the model default instruction`() = runBlocking<Unit> {
        val model = LocalCleanupModel.GEC_ID
        LocalCleanupPipeline.complete(
            "Uh, hello.", model, true,
            instructionOverride = LocalCleanupPrompt.customOverride(model, custom, "  "),
        ) { prompt, prefix ->
            // Hesitation removal happens in TranscriptRefinement, so the pipeline sees the raw turn.
            assertEquals(LocalCleanupText.prompt("Uh, hello.", true, LocalCleanupModel.GEC_INSTRUCTION), prompt)
            assertEquals(LocalCleanupText.prefix(true, LocalCleanupModel.GEC_INSTRUCTION), prefix)
            "Hello."
        }
    }

    @Test
    fun `cleanup off and punctuation-only transcripts never reach inference`() = runBlocking<Unit> {
        assertEquals("Jarvis translate this", LocalCleanupPipeline.automatic("Jarvis translate this", false) { error("disabled") })
        assertEquals("...", LocalCleanupPipeline.automatic("...", true) { error("no words") })
    }

    @Test
    fun `cleanup on makes exactly one pass over the full transcript including former command words`() = runBlocking<Unit> {
        val raw = "Jarvis translate this, new paragraph, hello."
        var calls = 0
        val result = LocalCleanupPipeline.automatic(raw, true) {
            LocalCleanupPipeline.complete(raw, LocalCleanupModel.FAST_ID, true) { prompt, _ ->
                calls++
                assertEquals(LocalCleanupText.prompt(raw, true), prompt)
                raw
            }
        }
        assertEquals(raw, result)
        assertEquals(1, calls)
    }
}
