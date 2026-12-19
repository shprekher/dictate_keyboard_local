/* Copyright 2026 The Dictate Contributors. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.vocabulary

import kotlinx.coroutines.CancellationException

/**
 * ASR -> personal vocabulary -> deterministic hesitation filter -> optional model -> edit-aware
 * guard -> numbers -> final guard.
 *
 * The hesitation filter is deliberately before the model and outside its control: a transcript is
 * freed of standalone fillers whether cleanup is enabled, installed, or succeeds. The model is then
 * asked to do the part it is good at (punctuation, casing, spelling, context repairs,
 * self-corrections), and the guard judges its edits one by one: bounded replacements and
 * splits/merges are accepted, while rejected edits are reverted locally instead of discarding the
 * whole answer (punctuation fixes survive).
 *
 * Uncertain fuzzy candidates are not injected into the model prompt: that could manufacture words.
 */
object TranscriptRefinement {
    /** Existing callers without a language hint keep the previous behaviour. */
    suspend fun refine(
        raw: String,
        personal: PersonalVocabulary,
        corrector: VocabularyCorrector,
        normalizeNumbers: Boolean,
        cleanup: suspend (String) -> String,
    ): String = refine(raw, personal, corrector, normalizeNumbers, null, cleanup)

    suspend fun refine(
        raw: String,
        personal: PersonalVocabulary,
        corrector: VocabularyCorrector,
        normalizeNumbers: Boolean,
        language: String?,
        cleanup: suspend (String) -> String,
    ): String {
        if (raw.length > 100_000) return raw
        val vocabulary = corrector.analyze(raw, personal)
        val source = HesitationFilter.apply(
            vocabulary.text,
            language,
            personal.protectedRanges(vocabulary.text),
        )
        // A turn that consisted only of hesitation sounds keeps its original text: erasing the
        // field is worse than leaving "uh" in it.
        if (source.none { it.isLetterOrDigit() } && raw.any { it.isLetterOrDigit() }) return raw

        val proposed = try {
            cleanup(source)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            source
        }
        val spellingFix: (String, String) -> Boolean = { from, to ->
            personal.mapsTo(from, to) || corrector.isCleanupFix(from, to)
        }
        val repaired = MeaningGuard.repair(
            source, proposed, spellingFix, personal::isPreferred, corrector::isCompoundFix,
        )
        val cleaned = if (personal.retainsTerms(source, repaired)) personal.apply(repaired) else source
        // Without number normalization the first guard pass already validated the text; do not
        // align and judge the same output a second time.
        if (!normalizeNumbers) return cleaned
        val normalized = NumberNormalizer.normalize(cleaned, personal.protectedRanges(cleaned))
        val expected = NumberNormalizer.normalize(source, personal.protectedRanges(source))
        // Number normalization already ran deterministically on both sides; only re-check when it
        // actually changed something, so an ordinary transcript pays for one guard pass.
        if (normalized == cleaned && expected == source) return cleaned
        return if (MeaningGuard.accept(
                expected, normalized, spellingFix, personal::isPreferred, corrector::isCompoundFix,
            )
        ) {
            normalized
        } else {
            expected
        }
    }
}
