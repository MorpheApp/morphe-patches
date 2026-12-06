/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.shared.PlayerTypeFingerprint
import app.morphe.patches.youtube.video.information.PlayerInitFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_SUBTITLE_MANAGER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$SubtitleManagerInterface;"
private const val EXTENSION_PLAYBACK_CONTROLLER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/VideoInformation$PlaybackController;"
private const val EXTENSION_CAPTION_SESSION_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch$CaptionSession;"
private const val EXTENSION_CAPTION_HOST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch$CaptionHost;"
private const val REEL_PLAYER_VIEW_CLASS =
    "Lcom/google/android/libraries/youtube/reel/internal/player/ReelPlayerView;"

/**
 * Lets the extension find the player of a subtitle manager, and if that player shows Shorts.
 * Requires YouTube 21.30+.
 *
 * @param nonceGetter Method of the subtitle manager that returns the nonce of its playback session.
 */
internal fun installCaptionPlayerScope(nonceGetter: MethodReference) {
    val manager = mutableClassDefBy(nonceGetter.definingClass)
    val controller = PlayerInitFingerprint.classDef

    val session = Fingerprint(
        definingClass = manager.type,
        name = nonceGetter.name,
        parameters = listOf(),
        returnType = "Ljava/lang/String;",
        filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this")),
    ).instructionMatches.first().fieldReference

    val currentSession = Fingerprint(
        definingClass = controller.type,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = session.type,
        parameters = listOf(),
    ).originalMethod

    // 21.42+ can wrap a session, so compare the sessions that are wrapped.
    val unwrapSession = if (is_21_42_or_greater) {
        """
            if-eqz v0, :null
            invoke-static { v0 }, ${playbackSessionUnwrapFingerprint(session.type).originalMethod}
            move-result-object v0
            :null
            nop
        """
    } else {
        ""
    }

    manager.addPatchInterface(
        EXTENSION_SUBTITLE_MANAGER_INTERFACE,
        "patch_getCaptionNativeSession",
        """
            iget-object v0, p0, $session
            $unwrapSession
            return-object v0
        """
    )

    controller.addPatchInterface(
        EXTENSION_PLAYBACK_CONTROLLER_INTERFACE,
        "patch_getCaptionSession",
        """
            invoke-virtual { p0 }, $currentSession
            move-result-object v0
            $unwrapSession
            return-object v0
        """
    )

    val surface = PlaybackModalitySurfaceFingerprint.instructionMatches.first().fieldReference
    val modality = controller.fields.single { it.type == surface.definingClass }
    val surfaceView = Fingerprint(
        definingClass = surface.type,
        returnType = "Landroid/view/ViewGroup;",
        parameters = listOf(),
    ).originalMethod

    controller.addPatchInterface(
        EXTENSION_PLAYBACK_CONTROLLER_INTERFACE,
        "patch_getCaptionHostView",
        """
            iget-object v0, p0, $modality
            if-eqz v0, :null
            iget-object v0, v0, $surface
            if-eqz v0, :null
            invoke-interface { v0 }, $surfaceView
            move-result-object v0
            return-object v0
            :null
            const/4 v0, 0x0
            return-object v0
        """
    )

    // A session keeps its controller in fields of the callback interfaces of the controller.
    // Several fields can hold the same controller. A session with different controllers has no owner.
    Fingerprint(name = "<init>", interfaces = listOf(session.type)).matchAll()
        .map { it.classDef }
        .distinctBy { it.type }
        .forEach { sessionClass ->
            val ownerFields = sessionClass.fields.filter {
                it.type in controller.interfaces && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                        !AccessFlags.STATIC.isSet(it.accessFlags)
            }
            // The 21.42+ session wrappers have no controller field, and are unwrapped instead.
            if (ownerFields.isEmpty()) return@forEach

            val ownerSmali = ownerFields.mapIndexed { index, field ->
                """
                    iget-object v1, p0, $field
                    instance-of v2, v1, ${controller.type}
                    if-eqz v2, :next_$index
                    if-eqz v0, :owner_$index
                    if-ne v0, v1, :null
                    :owner_$index
                    move-object v0, v1
                    :next_$index
                    nop
                """
            }.joinToString("\n")

            sessionClass.addPatchInterface(
                EXTENSION_CAPTION_SESSION_INTERFACE,
                "patch_getCaptionPlayer",
                """
                    const/4 v0, 0x0
                    $ownerSmali
                    if-eqz v0, :null
                    check-cast v0, ${controller.type}
                    return-object v0
                    :null
                    const/4 v0, 0x0
                    return-object v0
                """
            )
        }

    PlayerTypeFingerprint.classDef.addPatchInterface(
        EXTENSION_CAPTION_HOST_INTERFACE,
        "patch_isShortsCaptionHost",
        """
            const/4 v0, 0x0
            return v0
        """
    )

    mutableClassDefBy(REEL_PLAYER_VIEW_CLASS).addPatchInterface(
        EXTENSION_CAPTION_HOST_INTERFACE,
        "patch_isShortsCaptionHost",
        """
            const/4 v0, 0x1
            return v0
        """
    )
}
