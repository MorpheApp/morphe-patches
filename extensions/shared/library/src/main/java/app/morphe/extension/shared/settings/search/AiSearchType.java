/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

/**
 * What the settings search uses to find settings by meaning.
 */
public enum AiSearchType {
    /**
     * Gemini Nano if the phone has it, otherwise the downloaded Gemma embeddings model.
     * Not shown in the settings list.
     */
    DEFAULT,
    /**
     * Only the normal search by setting names.
     */
    NONE,
    GEMINI_NANO,
    GEMMA_EMBEDDINGS
}
