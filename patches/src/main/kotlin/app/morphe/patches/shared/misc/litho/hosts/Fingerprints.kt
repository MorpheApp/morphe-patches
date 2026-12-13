/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.litho.hosts

import app.morphe.patcher.Fingerprint
import app.morphe.patches.shared.misc.litho.relayout.COMPONENT_HOST_CLASS
import app.morphe.patches.shared.misc.litho.relayout.COMPONENT_TEXT_CONTENT

/**
 * The text content of the Litho host, with the texts of the drawables mounted in it.
 */
internal object ComponentHostTextContentFingerprint : Fingerprint(
    definingClass = COMPONENT_HOST_CLASS,
    name = "getTextContent",
    returnType = COMPONENT_TEXT_CONTENT,
    parameters = listOf()
)

/**
 * The texts of a Litho text content, such as a Litho text drawable.
 */
internal object TextContentGetTextItemsFingerprint : Fingerprint(
    definingClass = COMPONENT_TEXT_CONTENT,
    name = "getTextItems",
    returnType = "Ljava/util/List;",
    parameters = listOf()
)
