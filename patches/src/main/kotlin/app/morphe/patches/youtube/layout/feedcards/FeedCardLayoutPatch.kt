/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3768
 * https://github.com/MorpheApp/morphe-patches/pull/3769
 * https://github.com/MorpheApp/morphe-patches/pull/6849
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedcards

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/FeedCardLayoutPatch;"

val feedCardLayoutPatch = patch(
    name = "Feed card layout",
    description = "Adds an option to show or hide the card layout of feed videos, which YouTube sends as an A/B test."
) {
    dependsOn(
        sharedExtensionPatch,
        fixProtoLibraryPatch,
        settingsPatch,
        elementProtoParserHookPatch,
        commandRouterHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            ListPreference("morphe_feed_card_layout")
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        hookElement("$EXTENSION_CLASS->setFeedCardLayout")

        // The elements are converted to a template whose version the server sends with the elements.
        ResourceMetadataConstructorFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onResourceReceived(Ljava/lang/String;)V"
        )

        // The comment button of the cards shows the comments panel over the feed, and the commands of the comments,
        // such as the command that opens the replies, show their panel over the feed too.
        EngagementPanelControllerOfSurfaceFingerprint.let {
            val feedControllerProvider = it.instructionMatches[3].fieldReference
            val getController = it.instructionMatches[4].methodReference
            val controllerClass = it.method.returnType
            val getShownPanelId = EngagementPanelControllerShownPanelIdFingerprint.method.let { method ->
                "${method.definingClass}->${method.name}()Ljava/lang/String;"
            }

            it.method.apply {
                val feedControllerIndex = it.instructionMatches[5].index
                val feedControllerRegister =
                    getInstruction<OneRegisterInstruction>(feedControllerIndex).registerA

                addInstruction(
                    feedControllerIndex + 1,
                    "invoke-static { v$feedControllerRegister }, " +
                            "$EXTENSION_CLASS->setFeedPanelController(Ljava/lang/Object;)V"
                )

                addInstructions(
                    0,
                    """
                        invoke-static { p1 }, $EXTENSION_CLASS->isPanelWithoutSurface(Ljava/lang/Enum;)Z
                        move-result t0
                        if-eqz t0, :surface_controller
                        iget-object t0, p0, $feedControllerProvider
                        invoke-interface { t0 }, $getController
                        move-result-object t0
                        check-cast t0, $controllerClass
                        invoke-virtual { t0 }, $getShownPanelId
                        move-result-object t0
                        invoke-static { t0 }, $EXTENSION_CLASS->isCommentsPanel(Ljava/lang/String;)Z
                        move-result t0
                        if-eqz t0, :surface_controller
                        iget-object t0, p0, $feedControllerProvider
                        invoke-interface { t0 }, $getController
                        move-result-object t0
                        check-cast t0, $controllerClass
                        return-object t0
                        :surface_controller
                        nop
                    """
                )
            }

            // The comments panel that the cards of the watch page open is shown over the watch page,
            // so the back button closes it before the panels of the watch page.
            WatchPanelCloseFingerprint.let { close ->
                close.method.apply {
                    val controllerIndex = close.instructionMatches.first().index
                    val controllerRegister =
                        getInstruction<TwoRegisterInstruction>(controllerIndex).registerA

                    addInstructions(
                        controllerIndex + 1,
                        """
                            invoke-static { }, $EXTENSION_CLASS->getFeedPanelController()Ljava/lang/Object;
                            move-result-object t0
                            if-eqz t0, :watch_panel
                            check-cast t0, $controllerClass
                            invoke-virtual { t0 }, $getShownPanelId
                            move-result-object t1
                            invoke-static { t1 }, $EXTENSION_CLASS->isCommentsPanel(Ljava/lang/String;)Z
                            move-result t1
                            if-eqz t1, :watch_panel
                            move-object v$controllerRegister, t0
                            :watch_panel
                            nop
                        """
                    )
                }
            }
        }
    }
}
