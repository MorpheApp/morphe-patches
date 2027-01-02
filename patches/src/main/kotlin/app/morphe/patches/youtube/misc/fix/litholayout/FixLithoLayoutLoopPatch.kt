/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5331
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.litholayout

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.litho.context.EXTENSION_CONTEXT_INTERFACE
import app.morphe.patches.shared.misc.litho.context.conversionContextPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_21_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_28_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_34_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixLithoLayoutLoopPatch;"

private const val EXTENSION_LIST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FixLithoLayoutLoopPatch$LithoList;"
private const val EXTENSION_PRESS_LIGHT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FixLithoLayoutLoopPatch$PressLight;"

/**
 * Some A/B tests of the Litho configuration make the layouts run on the wrong thread, move between threads,
 * or calculate the layouts of list items again in a loop. A loop keeps a layout thread and the main thread busy
 * until the app is closed, also while the app is in the background, which uses much battery.
 * The tests are kept off, as for the users who are not in them.
 */
val fixLithoLayoutLoopPatch = patch(
    description = "Fixes the high CPU usage of Litho layouts that are calculated again in a loop."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        conversionContextPatch
    )

    execute {
        LithoConfigurationFeatureFlagsFingerprint.method.apply {
            insertLiteralOverride(LAYOUTS_ON_MAIN_THREAD_FLAG, false)
            insertLiteralOverride(INTERRUPTIBLE_LAYOUTS_FLAG, false)

            if (is_21_28_or_greater) {
                insertLiteralOverride(MEASURE_ITEMS_AFTER_EACH_LAYOUT_FLAG, false)
            }

            // The fixes of these A/B tests are always on, as the server can turn them off.
            if (is_21_23_or_greater) {
                insertLiteralOverride(REMOVE_RELEASED_ITEM_HEIGHTS_FLAG, true)
            }
            if (is_20_51_or_greater) {
                insertLiteralOverride(DETACH_ONLY_OWN_TREE_FLAG, true)
            }
        }

        // A component that dispatches a state update each time it's laid out, such as from its render,
        // makes the layouts loop. Litho reports the 50th state update of a layout as a loop, which is an
        // exception only in its debug builds, and the layouts go on. The report is only logged,
        // as a component tree whose later state updates are not laid out can keep showing an old layout.
        ComponentTreeUpdateStateFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p2 }, $EXTENSION_CLASS->onStateUpdateLoop(Ljava/lang/String;)V"
            )
        }

        // The measure listeners of the list items change the map of the item heights on the layout threads,
        // and the list changes it on the main thread, partly without a lock. A hash map changed by two threads
        // at the same time can break, and a read or a change of a broken map can loop forever on a layout thread.
        // Newer versions create a concurrent map only for the users of an A/B test, so it's always created.
        RecyclerBinderConstructorFingerprint.let {
            it.method.apply {
                val newInstanceIndex = it.instructionMatches.first().index
                val register = getInstruction<OneRegisterInstruction>(newInstanceIndex).registerA

                replaceInstruction(
                    newInstanceIndex,
                    "new-instance v$register, Ljava/util/concurrent/ConcurrentHashMap;"
                )
                replaceInstruction(
                    it.instructionMatches[1].index,
                    "invoke-direct { v$register }, Ljava/util/concurrent/ConcurrentHashMap;-><init>()V"
                )
            }
        }

        // The measure listener of a list item checks if the map has the height of the item, and then gets it.
        // The main thread can remove the height in between without a lock, such as when the item is released,
        // and the listener does not check for null. An item whose height was removed meanwhile is handled
        // the same as an item without a height. The A/B test of the concurrent map checks for null instead.
        ItemMeasureListenerFingerprint.let {
            it.method.apply {
                val noHeightTarget = getInstruction<BuilderInstruction21t>(
                    it.instructionMatches[2].index
                ).target.location.instruction!!
                val castIndex = it.instructionMatches.last().index
                val heightRegister = getInstruction<OneRegisterInstruction>(castIndex).registerA

                addInstructions(
                    castIndex + 1,
                    "if-eqz v$heightRegister, :no_height",
                    ExternalLabel("no_height", noHeightTarget)
                )
            }
        }

        // Removing the view of a list waits on the main thread for the lock of the list, to release its items.
        // A layout thread can hold the lock for seconds to measure the items, such as the Shorts shelf of
        // the history on a slow device, and the app is frozen until then if the page is closed meanwhile.
        // Only the release of the items needs the lock, so it's done once the list is measured.
        RecyclerBinderUnmountFingerprint.let {
            val itemsField = it.instructionMatches[1].fieldReference
            val itemType = it.instructionMatches[2].getInstruction<ReferenceInstruction>().reference
            val keepStateField = it.instructionMatches[3].fieldReference
            val releaseItemMethod = it.instructionMatches[4].methodReference
            val viewField = it.instructionMatches.last().fieldReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_LIST_INTERFACE,
                    "patch_isMeasuring",
                    """
                        iget-object v0, p0, ${RecyclerBinderMeasureFingerprint.instructionMatches.first().fieldReference}
                        invoke-virtual { v0 }, Ljava/util/concurrent/atomic/AtomicBoolean;->get()Z
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(EXTENSION_LIST_INTERFACE, "patch_getView", viewField)
                addPatchInterface(
                    EXTENSION_LIST_INTERFACE,
                    "patch_releaseItems",
                    """
                        iget-object v0, p0, $itemsField
                        invoke-interface { v0 }, Ljava/util/List;->size()I
                        move-result v1
                        iget-boolean v2, p0, $keepStateField
                        :next_item
                        add-int/lit8 v1, v1, -0x1
                        if-ltz v1, :released
                        invoke-interface { v0, v1 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                        move-result-object v3
                        check-cast v3, $itemType
                        invoke-virtual { v3, v2 }, $releaseItemMethod
                        goto :next_item
                        :released
                        return-void
                    """
                )
            }

            it.method.apply {
                val itemsIndex = it.instructionMatches[1].index
                val itemsRegister = getInstruction<TwoRegisterInstruction>(itemsIndex).registerA
                val lockIndex = it.instructionMatches.first().index
                val lockRegister = getInstruction<OneRegisterInstruction>(lockIndex).registerA

                // The extension locks the list instead, if it releases the items now.
                findInstructionIndicesReversedOrThrow(Opcode.MONITOR_EXIT).forEach { index ->
                    if (getInstruction<OneRegisterInstruction>(index).registerA == lockRegister) {
                        replaceInstruction(index, "nop")
                    }
                }
                replaceInstruction(lockIndex, "nop")

                // The app then has no items left to release.
                addInstructions(
                    itemsIndex + 1,
                    """
                        invoke-static { p0 }, $EXTENSION_CLASS->releaseItems($EXTENSION_LIST_INTERFACE)Ljava/util/List;
                        move-result-object v$itemsRegister
                    """
                )
            }
        }

        // The height of the Shorts shelf follows its tallest Short, so all of its Shorts are measured one after
        // another by a single layout, and again after each of their layouts. A shelf with many Shorts, such as
        // in the history, keeps the layout threads busy for seconds on a slow device. The page is black until then,
        // and the shelf is an empty space, as it's measured again only after the layouts of its Shorts.
        // All the Shorts of the shelf have the same height, so only the first Short is measured.
        if (is_21_15_or_greater) {
            CollectionComponentFingerprint.let {
                it.method.apply {
                    val contextRegister = getInstruction<TwoRegisterInstruction>(
                        it.instructionMatches.first().index
                    ).registerA
                    val sizingIndex = it.instructionMatches.last().index
                    val sizingRegister = getInstruction<OneRegisterInstruction>(sizingIndex).registerA

                    addInstructions(
                        sizingIndex + 1,
                        """
                            invoke-static { v$contextRegister, v$sizingRegister }, $EXTENSION_CLASS->getCollectionSizing(${EXTENSION_CONTEXT_INTERFACE}I)I
                            move-result v$sizingRegister
                        """
                    )
                }
            }
        }

        // Log how long the main thread waits for a layout thread, as the app is frozen until then.
        LayoutStateFutureFingerprint.let {
            it.method.apply {
                addInstruction(
                    it.instructionMatches[1].index + 1,
                    "invoke-static { }, $EXTENSION_CLASS->onLayoutWaitFinished()V"
                )
                addInstruction(
                    it.instructionMatches.first().index,
                    "invoke-static { }, $EXTENSION_CLASS->onLayoutWaitStarted()V"
                )
            }
        }

        // The elements keep the screen size of the last orientation change. A small floating window in landscape
        // that is restored on a tablet in landscape does not change the orientation, and the pages opened
        // from then on are laid out for the small window until the app is restarted.
        if (is_21_21_or_greater) {
            ActivityConfigurationChangedFingerprint.let {
                it.instructionMatches.last().getMethodCalled().addInstruction(
                    0,
                    "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->" +
                            "onElementsScreenSizeUpdated(Landroid/content/res/Configuration;)V"
                )

                it.method.apply {
                    val orientationIndex = it.instructionMatches[1].index
                    val orientationRegister =
                        getInstruction<TwoRegisterInstruction>(orientationIndex).registerA

                    addInstructions(
                        orientationIndex + 1,
                        """
                            invoke-static { p1, v$orientationRegister }, $EXTENSION_CLASS->getLastOrientation(Landroid/content/res/Configuration;I)I
                            move-result v$orientationRegister
                        """
                    )
                }
            }
        }

        // The light over a pressed button is turned off when the finger is lifted, which the app detects with
        // the window of the activity. A dialog, such as the playback speed menu, has its own window, so there
        // the light is never turned off and the button stays white.
        if (is_21_34_or_greater) {
            PressLightMountFingerprint.let {
                it.method.apply {
                    val listenerIndex = it.instructionMatches.last().index
                    val listenerRegister = getInstruction<FiveRegisterInstruction>(listenerIndex).registerD
                    val lightRegister = getInstruction<FiveRegisterInstruction>(
                        it.instructionMatches.first().index
                    ).registerD
                    val lightType = getInstruction<ReferenceInstruction>(
                        indexOfFirstInstructionReversedOrThrow(listenerIndex) {
                            opcode == Opcode.IGET_OBJECT &&
                                    (this as TwoRegisterInstruction).registerA == lightRegister
                        }
                    ).getReference<FieldReference>()!!.type

                    // Turns off the light after it was shown for a minimum time.
                    val turnOffMethod = Fingerprint(
                        definingClass = lightType,
                        returnType = "V",
                        parameters = listOf("Landroid/view/View;")
                    ).method

                    mutableClassDefBy(lightType).addPatchInterface(
                        EXTENSION_PRESS_LIGHT_INTERFACE,
                        "patch_turnOff",
                        """
                            invoke-virtual { p0, p1 }, $turnOffMethod
                            return-void
                        """
                    )

                    addInstructions(
                        listenerIndex,
                        """
                            invoke-static { v$listenerRegister, v$lightRegister }, $EXTENSION_CLASS->getPressLightListener(${$$"Landroid/view/View$OnTouchListener;"}$EXTENSION_PRESS_LIGHT_INTERFACE)${$$"Landroid/view/View$OnTouchListener;"}
                            move-result-object v$listenerRegister
                        """
                    )
                }
            }
        }
    }
}
