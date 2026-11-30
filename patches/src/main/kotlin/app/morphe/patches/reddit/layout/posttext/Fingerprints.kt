/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.posttext

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.keywordfilter.PreviewTextElementConstructorFingerprint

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
    parameters = { listOf(PreviewTextElementConstructorFingerprint.originalClassDef.type) }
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
