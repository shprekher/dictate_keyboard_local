/* Copyright 2026. SPDX-License-Identifier: Apache-2.0 */
package dev.patrickgold.florisboard.dictate.cleanup

import dev.patrickgold.florisboard.dictate.data.prompts.DictatePromptDefaults

object LocalCleanupPrompt {
    fun defaultFor(modelId: String): String =
        LocalCleanupModel.instructionFor(modelId) ?: LocalCleanupText.CLEANUP_INSTRUCTION

    /** Personalized prompts are only for instruction-following checkpoints, never the GEC proofreader. */
    fun allowsPersonalized(modelId: String?): Boolean = LocalCleanupModel.supportsEditing(modelId)

    fun customOverride(modelId: String?, selection: Int, custom: String): String? =
        if (!allowsPersonalized(modelId)) null
        else custom.takeIf { selection == DictatePromptDefaults.SELECTION_CUSTOM && it.isNotBlank() }

    fun resolve(modelId: String, selection: Int, custom: String): String =
        customOverride(modelId, selection, custom) ?: defaultFor(modelId)
}
