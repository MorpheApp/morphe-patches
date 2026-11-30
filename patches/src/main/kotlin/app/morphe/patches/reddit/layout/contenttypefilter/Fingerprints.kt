/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5615
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.contenttypefilter

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal open class FeedElementToStringFingerprint(name: String) : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("$name(linkId=")
    )
)

/**
 * Feed element for a post.
 */
internal object PostElementToStringFingerprint : FeedElementToStringFingerprint("PostElement")

/**
 * Main constructor of [PostElementToStringFingerprint], which sets the child elements field.
 */
internal object PostElementConstructorFingerprint : Fingerprint(
    classFingerprint = PostElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Children.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Feed element for a crosspost wrapping a [PostElementToStringFingerprint].
 */
internal object CrosspostElementToStringFingerprint : FeedElementToStringFingerprint("CrosspostElement")

/**
 * Feed element for a video or GIF post.
 */
internal object VideoElementToStringFingerprint : FeedElementToStringFingerprint("VideoElement")

/**
 * Feed element for a YouTube embed post.
 */
internal object YouTubeElementToStringFingerprint : FeedElementToStringFingerprint("YouTubeElement")

/**
 * Feed element for a single image post.
 */
internal object PostSelfImageElementToStringFingerprint : FeedElementToStringFingerprint("PostSelfImageElement")

/**
 * Feed element for an image gallery post.
 */
internal object GalleryElementToStringFingerprint : FeedElementToStringFingerprint("GalleryElement")

/**
 * Feed element for an image gallery post with a link footer.
 */
internal object GalleryWithLinkFooterElementToStringFingerprint :
    FeedElementToStringFingerprint("GalleryWithLinkFooterElement")

/**
 * Feed element for an external website post.
 */
internal object PostMediaWebsiteElementToStringFingerprint : FeedElementToStringFingerprint("PostMediaWebsiteElement")

/**
 * Feed element for a title with a linked preview.
 */
internal object TitleWithLinkedPreviewElementToStringFingerprint :
    FeedElementToStringFingerprint("TitleWithLinkedPreviewElement")

/**
 * Feed element for a title with a link thumbnail.
 */
internal object TitleWithThumbnailElementToStringFingerprint :
    FeedElementToStringFingerprint("TitleWithThumbnailElement")

/**
 * Feed element for a post in the Classic feed layout.
 */
internal object ClassicPostElementToStringFingerprint : FeedElementToStringFingerprint("ClassicPostElement")
