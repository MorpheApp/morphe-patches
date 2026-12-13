/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.litho.hosts

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.litho.relayout.COMPONENT_TEXT_CONTENT

private const val EXTENSION_LITHO_HOST_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/ElementHostsPatch$LithoHostInterface;"

private const val EXTENSION_TEXT_CONTENT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/ElementHostsPatch$TextContentInterface;"

/**
 * Lets the extension recognize the Litho hosts and read the texts they draw.
 */
val lithoHostsPatch = patch(
    description = "Adds support to read the texts drawn by Litho hosts."
) {
    execute {
        ComponentHostTextContentFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_LITHO_HOST_INTERFACE,
                "patch_getTextContent",
                it.method
            )
        }

        // Added to the interface, so every Litho text content has it.
        mutableClassDefBy(COMPONENT_TEXT_CONTENT).apply {
            addPatchInterface(
                EXTENSION_TEXT_CONTENT_INTERFACE,
                "patch_getTextItems",
                methods.single { it.name == "getTextItems" }
            )
        }
    }
}
