/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.speed

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.music.misc.playermenu.PlayerMenuAppItemsFingerprint
import com.android.tools.smali.dexlib2.Opcode

/** Combines the current song's menu with the player-supplied rows before it is shown. */
internal object MergedPlayerMenuFingerprint : Fingerprint(
    classFingerprint = PlayerMenuAppItemsFingerprint,
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(name = "createBuilder", parameters = listOf(), returnType = "L"),
        methodCall(parameters = listOf("L", "Z"), returnType = "Ljava/util/List;"),
        methodCall(smali = "Ljava/util/List;->addAll(Ljava/util/Collection;)Z"),
        methodCall(parameters = listOf("Ljava/lang/Iterable;"), returnType = "V"),
        methodCall(name = "build", parameters = listOf(), returnType = "L"),
    ),
)

/** The player menu that binds both native rows and Litho elements. */
internal object RenderedPlayerMenuFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;", opcode = Opcode.INVOKE_INTERFACE),
        string("VIDEO_QUALITY_DETAIL_TEXT"),
        methodCall(smali = "Landroid/widget/ListView;->setAdapter(Landroid/widget/ListAdapter;)V"),
    ),
)

/** Native controller for the speed actions in both player layouts. */
internal object OpenNativePlaybackSpeedFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "varispeed_unavailable_message"),
        methodCall(name = "show", parameters = listOf(), returnType = "V"),
    ),
)
