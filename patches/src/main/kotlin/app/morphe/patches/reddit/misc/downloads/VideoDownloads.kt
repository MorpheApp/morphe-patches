/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.version.is_2026_53_0_or_greater
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_VIDEO_DOWNLOADS_CLASS =
    "Lapp/morphe/extension/reddit/patches/AllowVideoDownloadsPatch;"

private const val EXTENSION_VIDEO_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/AllowVideoDownloadsPatch$CommentVideoPage;"

private const val EXTENSION_MENU_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/AllowVideoDownloadsPatch$CommentVideoMenuItem;"

private const val EXTENSION_CLICKED_EVENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/AllowVideoDownloadsPatch$VideoClickedEvent;"

/**
 * Downloads videos that have no download url from their packaged or playback MP4 url.
 */
internal fun hookVideoDownloads() {
    RedditVideoGetDownloadUrlFingerprint.let {
        val downloadUrlField = it.instructionMatches.first().fieldReference
        val (mp4Getter, mp4Type) = if (is_2026_53_0_or_greater) {
            "getPlaybackMp4s" to "Lcom/reddit/domain/model/PlaybackMp4s;"
        } else {
            "getPackagedMp4Url" to "Ljava/lang/String;"
        }

        // The getter can reuse the register of p0 for the url, so read the field here and return.
        it.method.addInstructions(
            0,
            """
                iget-object t0, p0, $downloadUrlField
                invoke-virtual { p0 }, Lcom/reddit/domain/model/RedditVideo;->$mp4Getter()$mp4Type
                move-result-object t1
                invoke-static { t0, t1 }, $EXTENSION_VIDEO_DOWNLOADS_CLASS->getDownloadUrl(Ljava/lang/String;$mp4Type)Ljava/lang/String;
                move-result-object t0
                return-object t0
            """
        )
    }

    setExtensionIsPatchIncluded(EXTENSION_VIDEO_DOWNLOADS_CLASS)
}

/**
 * The viewer of videos in comments has no Download, so a Download item is added to its menu.
 */
internal fun hookCommentVideoDownloads() {
    CommentVideoPageToStringFingerprint.let {
        it.classDef.addPatchInterface(
            EXTENSION_VIDEO_PAGE_INTERFACE,
            "patch_getVideoUrls",
            it.instructionMatches[1].fieldReference
        )
    }

    CommentVideoMenuItemConstructorFingerprint.let {
        it.classDef.addPatchInterface(
            EXTENSION_MENU_ITEM_INTERFACE,
            "patch_getEvent",
            it.instructionMatches.first().fieldReference
        )
    }

    CommentVideoClickedEventConstructorFingerprint.let {
        it.classDef.addPatchInterface(
            EXTENSION_CLICKED_EVENT_INTERFACE,
            "patch_getMediaId",
            it.instructionMatches.first().fieldReference
        )
    }

    // Called before the page type check, so the url of the previous menu is cleared for image pages.
    CommentVideoOpenMenuFingerprint.let {
        val instanceOfIndex = it.instructionMatches[1].index
        val pageRegister = it.method.getInstruction<TwoRegisterInstruction>(instanceOfIndex).registerB

        it.method.addInstruction(
            instanceOfIndex,
            "invoke-static { v$pageRegister }, $EXTENSION_VIDEO_DOWNLOADS_CLASS->setMenuPage(Ljava/lang/Object;)V"
        )
    }

    CommentVideoMenuItemsFingerprint.let {
        val buildMatch = it.instructionMatches.last()
        val listRegister = buildMatch.instruction.registersUsed[0]

        it.method.addInstruction(
            buildMatch.index,
            "invoke-static { v$listRegister }, $EXTENSION_VIDEO_DOWNLOADS_CLASS->addMenuItems(Ljava/util/List;)V"
        )
    }

    CommentVideoHandleEventFingerprint.let {
        it.method.apply {
            val eventTypeIndex = it.instructionMatches[1].index
            val eventRegister = getInstruction<TwoRegisterInstruction>(eventTypeIndex).registerB

            addInstructions(
                eventTypeIndex,
                """
                    invoke-static { v$eventRegister }, $EXTENSION_VIDEO_DOWNLOADS_CLASS->handleEvent(Ljava/lang/Object;)Z
                    move-result t0
                    if-nez t0, :handled
                """,
                ExternalLabel("handled", getInstruction(it.instructionMatches.last().index))
            )
        }
    }
}
