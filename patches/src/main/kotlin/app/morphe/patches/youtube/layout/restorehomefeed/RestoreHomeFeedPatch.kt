/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.restorehomefeed

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.immutableMethodRef
import app.morphe.patches.shared.misc.fix.proto.mutableCopyMethodRef
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.sectionlist.sectionListHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.hookToolBar
import app.morphe.patches.youtube.misc.toolbar.toolBarHookPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/restorehomefeed/RestoreHomeFeedPatch;"

private const val EXTENSION_FEED_MODEL_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/restorehomefeed/FeedModel$Feed;"

private const val EXTENSION_FEED_SINK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/restorehomefeed/RestoreHomeFeedPatch$FeedSink;"

@Suppress("unused")
val restoreHomeFeedPatch = bytecodePatch(
    name = "Restore home feed",
    description = "Adds an option to show an undo button after the Home feed is refreshed, " +
            "which brings back the feed the refresh replaced.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        navigationBarHookPatch,
        browseIdHookPatch,
        toolBarHookPatch,
        fixProtoLibraryPatch,
        sectionListHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_restore_home_feed", summary = true),
            SwitchPreference("morphe_restore_home_feed_redo", summary = true),
        )

        hookToolBar("$EXTENSION_CLASS->hookToolbarButton")

        // The Home feed has its browse id, and so do the pages opened from Home, such as the page
        // of a channel. The search results have none.
        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")
        addSearchResultsHook("$EXTENSION_CLASS->onSearchResultsShown()V")

        // A feed is passed around in a model that holds the feed message, along with lists it
        // derives from the message and keeps. The extension reads and grows the feed through it.
        SectionListLoadFingerprint.let {
            val cellsGetter = it.instructionMatches[0].methodReference
            val pageField = it.instructionMatches[2].fieldReference
            val feedType = pageField.definingClass

            feedModelCellsFingerprint(cellsGetter, feedType).let { getter ->
                val feedField = getter.instructionMatches[0].fieldReference
                val cellsField = getter.instructionMatches[1].fieldReference
                val modelClass = getter.classDef
                val derivedFields = modelClass.fields.filter { field ->
                    !AccessFlags.STATIC.isSet(field.accessFlags) && field.type == cellsGetter.returnType
                }
                val messageClass = classDefBy(feedType).superclass!!

                modelClass.addPatchInterface(
                    EXTENSION_FEED_MODEL_INTERFACE,
                    "patch_getPageName",
                    """
                        iget-object v0, p0, $feedField
                        iget-object v0, v0, $pageField
                        return-object v0
                    """
                )

                modelClass.addPatchInterface(
                    EXTENSION_FEED_MODEL_INTERFACE,
                    "patch_getCells",
                    """
                        iget-object v0, p0, $feedField
                        iget-object v0, v0, $cellsField
                        return-object v0
                    """
                )

                // The message is changed in place, so the size it remembers is cleared, and so
                // are the lists the model derived from the cells it had before.
                modelClass.addPatchInterface(
                    EXTENSION_FEED_MODEL_INTERFACE,
                    "patch_setCells",
                    """
                        iget-object v0, p0, $feedField
                        iget-object v1, v0, $cellsField
                        invoke-interface { v1 }, ${immutableMethodRef.get()}
                        move-result v2
                        if-nez v2, :modifiable
                        invoke-static { v1 }, ${mutableCopyMethodRef.get()}
                        move-result-object v1
                        iput-object v1, v0, $cellsField
                        :modifiable
                        invoke-interface { v1 }, Ljava/util/List;->clear()V
                        invoke-interface { v1, p1 }, Ljava/util/List;->addAll(Ljava/util/Collection;)Z
                        invoke-virtual { v0 }, $messageClass->clearMemoizedSerializedSize()V
                        const/4 v1, 0x0
                        ${derivedFields.joinToString("\n") { field -> "iput-object v1, p0, $field" }}
                        return-void
                    """
                )
            }
        }

        // Every list of sections is filled through one method of the class that builds them, the
        // Home feed among them. Watching it keeps what was shown.
        SectionListLoadFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p6 }, $EXTENSION_CLASS->onFeedLoaded(" +
                    "${EXTENSION_FEED_SINK_INTERFACE}Ljava/lang/Object;ILjava/lang/Object;ZZZ)V"
        )

        // Showing a feed the list already has is a method of its own, the one a page uses when it
        // is returned to. Calling it with a kept feed is what a restore is.
        SectionListDisplayFingerprint.let {
            // The method starts by storing its state argument in a field of a field. That
            // argument cannot be made here, so what is already stored is handed back.
            val stateHolderField = it.instructionMatches[0].fieldReference
            val stateField = it.instructionMatches[1].fieldReference

            val displayMethod = it.method
            val displayInvoke = if (AccessFlags.PRIVATE.isSet(displayMethod.accessFlags)) {
                "invoke-direct/range"
            } else {
                "invoke-virtual/range"
            }

            // The last three arguments are what the app passes when it puts a different feed on
            // screen, which empties the list before filling it. Otherwise sections are appended.
            it.classDef.addPatchInterface(
                EXTENSION_FEED_SINK_INTERFACE,
                "patch_setFeed",
                """
                    move-object v0, p0
                    check-cast p1, ${displayMethod.parameterTypes[0]}
                    move-object v1, p1
                    iget-object v2, p0, $stateHolderField
                    iget-object v2, v2, $stateField
                    const/4 v3, 0x0
                    const/4 v4, 0x0
                    const/4 v5, 0x0
                    const/4 v6, 0x1
                    $displayInvoke { v0 .. v6 }, $displayMethod
                    return-void
                """
            )

            displayMethod.addInstruction(
                0,
                "invoke-static { p0, p1, p4, p5, p6 }, $EXTENSION_CLASS->onFeedDisplayed(" +
                        "${EXTENSION_FEED_SINK_INTERFACE}Ljava/lang/Object;ZZZ)V"
            )
        }
    }

    // After the other patches, as the Navigation bar patch changes the same list of toolbar
    // buttons, and its changes shift the index of the hook.
    finalize {
        ToolbarButtonsFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val listMatch = it.instructionMatches.first()
                val listIndex = listMatch.index
                val listRegister = listMatch.instruction.registersUsed[0]

                val buttonsClass = it.instructionMatches[2].instruction
                    .getReference<TypeReference>()!!.type

                addInstructionsWithLabels(
                    listIndex,
                    """
                        invoke-static { v$listRegister }, $EXTENSION_CLASS->createToolbarButton(Ljava/util/List;)[B
                        move-result-object t1
                        if-eqz t1, :no_button

                        # A list read from a message cannot be changed. The method iterates a copy.
                        invoke-interface { v$listRegister }, ${immutableMethodRef.get()}
                        move-result t0
                        if-nez t0, :modifiable
                        invoke-static { v$listRegister }, ${mutableCopyMethodRef.get()}
                        move-result-object v$listRegister
                        :modifiable

                        sget-object t0, ${protoDefaultInstance(buttonsClass)}
                        invoke-static { t0, t1 }, ${parseByteArrayMethodRef.get()!!}
                        move-result-object t0
                        check-cast t0, $buttonsClass
                        invoke-interface { v$listRegister, t0 }, Ljava/util/List;->add(Ljava/lang/Object;)Z
                        invoke-static { v$listRegister }, $EXTENSION_CLASS->applyToolbarButtonIndex(Ljava/util/List;)V

                        :no_button
                        nop
                    """
                )
            }
        }
    }
}
