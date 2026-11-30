/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5615
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.contenttypefilter

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.flair.FeedElementProcessorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch;"
private const val POST_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$PostElement;"
private const val CROSSPOST_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$CrosspostElement;"
private const val VIDEO_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$VideoElement;"
private const val IMAGE_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$ImageElement;"
private const val LINK_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$LinkElement;"
private const val CLASSIC_POST_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/ContentTypeFilterPatch$ClassicPostElement;"

@Suppress("unused")
val contentTypeFilterPatch = patch(
    name = "Content-type filter",
    description = "Adds an option to show only video, image, text or link posts in the Home and Popular feeds."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        // Each feed page, with the feed type and the elements already in the feed.
        FeedElementProcessorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p3 }, $EXTENSION_CLASS->filterFeedElements(Ljava/lang/Object;Ljava/util/List;Ljava/util/List;)Ljava/util/List;
                move-result-object p2
            """
        )

        PostElementConstructorFingerprint.let {
            it.classDef.addPatchInterface(
                POST_ELEMENT_INTERFACE,
                "patch_getChildren",
                it.instructionMatches[1].fieldReference
            )
        }

        CrosspostElementToStringFingerprint.classDef.let { crosspost ->
            crosspost.addPatchInterface(
                CROSSPOST_ELEMENT_INTERFACE,
                "patch_getPost",
                crosspost.fields.single { it.type == PostElementToStringFingerprint.classDef.type }
            )
        }

        // Element types that the extension checks with instanceof.
        mapOf(
            VIDEO_ELEMENT_INTERFACE to listOf(
                VideoElementToStringFingerprint,
                YouTubeElementToStringFingerprint
            ),
            IMAGE_ELEMENT_INTERFACE to listOf(
                PostSelfImageElementToStringFingerprint,
                GalleryElementToStringFingerprint,
                GalleryWithLinkFooterElementToStringFingerprint
            ),
            LINK_ELEMENT_INTERFACE to listOf(
                PostMediaWebsiteElementToStringFingerprint,
                TitleWithLinkedPreviewElementToStringFingerprint,
                TitleWithThumbnailElementToStringFingerprint
            ),
            CLASSIC_POST_ELEMENT_INTERFACE to listOf(
                ClassicPostElementToStringFingerprint
            )
        ).forEach { (type, fingerprints) ->
            fingerprints.forEach { it.classDef.interfaces.add(type) }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
