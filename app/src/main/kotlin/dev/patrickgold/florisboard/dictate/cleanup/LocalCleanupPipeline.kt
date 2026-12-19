/* Copyright 2026. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.cleanup

import dev.patrickgold.florisboard.dictate.vocabulary.HesitationFilter
import dev.patrickgold.florisboard.dictate.vocabulary.TranscriptChunker

/** Request policy shared by every provider entry point, independently of Android/JNI. */
internal object LocalCleanupPipeline {
    suspend fun automatic(input: String, enabled: Boolean, cleanup: suspend () -> String): String =
        if (!enabled || input.none { it.isLetterOrDigit() }) input else cleanup()

    fun requireSupportedTask(modelId: String, cleanupOnly: Boolean) {
        checkNotNull(LocalCleanupModel.byIdOrNull(modelId)) { "The selected cleanup model is unavailable" }
        if (!cleanupOnly) {
            throw UnsupportedOperationException(
                "Manual rewording and spoken editing commands have been removed. Use automatic cleanup instead.",
            )
        }
    }

    suspend fun complete(
        input: String,
        modelId: String,
        cleanupOnly: Boolean,
        language: String? = null,
        instructionOverride: String? = null,
        infer: suspend (prompt: String, prefix: String) -> String,
    ): String {
        requireSupportedTask(modelId, cleanupOnly)
        if (input.isBlank()) return input
        // A turn of nothing but hesitation sounds has nothing to clean; do not spend inference on it.
        // The deterministic filter in TranscriptRefinement removes them on the normal path.
        if (HesitationFilter.apply(input, language).none { it.isLetterOrDigit() }) return input

        // GEC is a single-turn proofreader trained with one exact system prompt; an unrelated or
        // translated instruction pushes it out of distribution, so ignore overrides defensively.
        val personalized = instructionOverride?.takeIf { it.isNotBlank() && LocalCleanupModel.supportsEditing(modelId) }
        val instruction = personalized ?: LocalCleanupPrompt.defaultFor(modelId)
        val chunks = TranscriptChunker.chunk(input, LocalCleanupModel.chunkCharsFor(modelId))
        val output = if (chunks.size == 1) {
            cleanupChunk(input, cleanupOnly, instruction, infer)
        } else {
            buildString {
                for ((index, chunk) in chunks.withIndex()) {
                    if (chunk.text.any { it.isLetterOrDigit() }) {
                        append(cleanupChunk(chunk.text, cleanupOnly, instruction, infer))
                    } else {
                        append(chunk.text)
                    }
                    if (index < chunks.lastIndex) append(chunk.separatorAfter)
                }
            }
        }
        return LocalCleanupText.validatedOutput(output)
    }

    private suspend fun cleanupChunk(
        input: String,
        cleanupOnly: Boolean,
        instruction: String,
        infer: suspend (prompt: String, prefix: String) -> String,
    ): String = LocalCleanupText.validatedOutput(
        infer(
            LocalCleanupText.prompt(input, cleanupOnly, instruction),
            LocalCleanupText.cachePrefix(cleanupOnly, input, instruction),
        ),
    )
}
