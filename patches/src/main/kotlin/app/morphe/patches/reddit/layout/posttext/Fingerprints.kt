/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.posttext

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.flair.FeedPostSectionToStringFingerprint
import app.morphe.patches.reddit.layout.keywordfilter.PreviewTextElementConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Draws a feed post, and then its sections.
 */
internal object FeedPostSectionContentFingerprint : Fingerprint(
    classFingerprint = FeedPostSectionToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        // Composer.
        opcode(Opcode.CHECK_CAST),
        // Starts the restart group of the post, and returns the composer.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "L",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Section that shows the preview text of text posts.
 */
internal object PreviewTextSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("PreviewTextSection(data=")
    )
)

internal object PreviewTextSectionConstructorFingerprint : Fingerprint(
    classFingerprint = PreviewTextSectionToStringFingerprint,
    name = "<init>",
    parameters = { listOf(PreviewTextElementConstructorFingerprint.originalClassDef.type) },
    filters = listOf(
        // Preview text element.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this"
        )
    )
)

/**
 * Shows the preview text section. The text is padded at the sides and below,
 * but not above, as in text posts it follows the title.
 */
internal object PreviewTextSectionContentFingerprint : Fingerprint(
    classFingerprint = PreviewTextSectionToStringFingerprint,
    returnType = "V",
    filters = listOf(
        // Test tag of the text modifier, which returns the modifier.
        string("post_preview_text"),
        methodCall(
            parameters = listOf("L", "Ljava/lang/String;"),
            returnType = "L",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Section that shows the formatted text of text posts.
 */
internal object RichTextSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("RichTextSection(data=")
    )
)

//
// Media sections of image, gallery and video posts. The post text is added after these.
//

internal object ImageSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("ImageSection(data=")
    )
)

internal object GallerySectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("GallerySection(data=")
    )
)

internal object VideoSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("VideoSection(feedElement=")
    )
)
