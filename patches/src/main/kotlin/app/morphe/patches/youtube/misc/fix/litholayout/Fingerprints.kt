/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5331
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.litholayout

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.litho.context.conversionContextClassDef
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * The layouts of the components are calculated on the main thread instead of the layout threads.
 */
internal const val LAYOUTS_ON_MAIN_THREAD_FLAG = 45532131L

/**
 * A layout calculated on a layout thread can be stopped, and resumed on the main thread when
 * the main thread needs it, so the same layout runs on two threads.
 */
internal const val INTERRUPTIBLE_LAYOUTS_FLAG = 45650902L

/**
 * The items of a list whose height follows its tallest item, such as a horizontal shelf, measure their
 * height again after each layout, not only after the state updates. The item is measured again by laying
 * out its mounted component tree with unspecified sizes, which the list then measures again with its height,
 * so the two layouts replace each other in a loop. YouTube 21.28+.
 */
internal const val MEASURE_ITEMS_AFTER_EACH_LAYOUT_FLAG = 45807884L

/**
 * The heights of the items of a list are removed when the items are released.
 * Otherwise, the heights of the released items stay and the list keeps the height of the tallest item ever shown.
 * YouTube 21.23+.
 */
internal const val REMOVE_RELEASED_ITEM_HEIGHTS_FLAG = 45795775L

/**
 * A Litho view that gets another component tree detaches its old tree only if the old tree is still in this view.
 * Otherwise, a tree moved meanwhile to another view, such as a recycled list item, is detached from that view.
 * YouTube 20.51+.
 */
internal const val DETACH_ONLY_OWN_TREE_FLAG = 45708674L

/**
 * RecyclerBinder, which lays out the items of the Litho lists.
 */
internal object RecyclerBinderFingerprint : Fingerprint(
    filters = listOf(
        string("Too many retries -- RecyclerView is stuck in layout. Batch size: ")
    )
)

/**
 * Creates the map of the heights of the list items, which the layout threads and the main thread change.
 */
internal object RecyclerBinderConstructorFingerprint : Fingerprint(
    classFingerprint = RecyclerBinderFingerprint,
    name = "<init>",
    filters = listOf(
        newInstance("Ljava/util/HashMap;"),
        methodCall(smali = "Ljava/util/HashMap;-><init>()V", location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/util/Map;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Called when a list item is measured, on a layout thread or the main thread. Puts the height of the item
 * in the map of the heights of the list items, unless the map already has another height of the item.
 */
internal object ItemMeasureListenerFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(
            // Field of the map of the heights.
            reference = { RecyclerBinderConstructorFingerprint.instructionMatches.last().fieldReference },
            opcodes = listOf(Opcode.IGET_OBJECT)
        ),
        methodCall(
            smali = "Ljava/util/Map;->containsKey(Ljava/lang/Object;)Z",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(5)),
        methodCall(
            smali = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;",
            location = MatchAfterWithin(5)
        ),
        checkCast("Ljava/lang/Integer;", location = MatchAfterWithin(5))
    )
)

/**
 * Measures the list, on a layout thread or the main thread. The list is locked until all of its items that are
 * needed are measured, which are all the items if the height of the list follows its tallest item.
 */
internal object RecyclerBinderMeasureFingerprint : Fingerprint(
    classFingerprint = RecyclerBinderFingerprint,
    returnType = "V",
    strings = listOf(
        "Can't use Unspecified width on a vertical scrolling Recycler if dynamic measurement is not allowed"
    ),
    filters = listOf(
        // If the list is being measured.
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/concurrent/atomic/AtomicBoolean;"),
        methodCall(
            smali = "Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MONITOR_ENTER, location = MatchAfterImmediately())
    )
)

/**
 * Called on the main thread when the view of the list is removed, and releases the items of the list.
 */
internal object RecyclerBinderUnmountFingerprint : Fingerprint(
    classFingerprint = RecyclerBinderFingerprint,
    returnType = "V",
    parameters = listOf("Landroid/support/v7/widget/RecyclerView;"),
    strings = listOf("SectionsRecyclerView has not been set yet."),
    filters = listOf(
        opcode(Opcode.MONITOR_ENTER),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterImmediately()
        ),
        checkCast("L", location = MatchAfterWithin(10)),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Z"),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MONITOR_EXIT, location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/support/v7/widget/RecyclerView;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Calculates a layout, or waits until the thread that already calculates it is done.
 */
internal object LayoutStateFutureFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("I"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "Ljava/lang/Object;",
            parameters = listOf("Ljava/util/concurrent/Future;")
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("FUTURE_TASK_END", location = MatchAfterWithin(15))
    )
)

/**
 * Calculates the layout again after a state update. The state updates dispatched while a layout is calculated
 * are counted, and the 50th is reported as a loop, but the layouts go on.
 */
internal object ComponentTreeUpdateStateFingerprint : Fingerprint(
    definingClass = "Lcom/facebook/litho/ComponentTree;",
    returnType = "V",
    parameters = listOf("Z", "Ljava/lang/String;", "Z"),
    filters = listOf(
        string("State update loop during layout detected. Most recent attribution: ")
    )
)

/**
 * Creates the component of a collection, such as a horizontal shelf. The server sets how the height
 * of a horizontal collection is found. YouTube 21.15+ can use the height of the first item.
 */
internal object CollectionComponentFingerprint : Fingerprint(
    strings = listOf("Span count should be at least 1 for GridCollectionLayout. Provided 0"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { conversionContextClassDef.type }
        ),
        // Scroll direction of the collection.
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "I", parameters = listOf()),
        // How the height is found.
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "I", parameters = listOf()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Sets the Litho configuration from the A/B flags, such as the layout threads.
 */
internal object LithoConfigurationFeatureFlagsFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        literal(LAYOUTS_ON_MAIN_THREAD_FLAG),
        literal(INTERRUPTIBLE_LAYOUTS_FLAG)
    )
)

/**
 * Component of the light that is shown over a pressed button, such as the buttons of the playback speed menu.
 * YouTube 21.34+ on Android 13+, for the users of an A/B test.
 */
private object PressLightComponentFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("Neon")
    )
)

/**
 * Called when the view of the light is mounted. Sets the touch listener that turns on the light.
 */
internal object PressLightMountFingerprint : Fingerprint(
    classFingerprint = PressLightComponentFingerprint,
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Ljava/lang/Object;", "I")
        ),
        methodCall(
            smali = $$"Landroid/view/View;->setOnTouchListener(Landroid/view/View$OnTouchListener;)V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Updates the screen size of the Litho elements only after an orientation change, and not in picture-in-picture.
 * YouTube 21.21+.
 */
internal const val UPDATE_SCREEN_SIZE_ONLY_AFTER_ORIENTATION_CHANGE_FLAG = 45789086L

/**
 * Updates the screen size and the orientation that the Litho elements are laid out with.
 */
internal object ActivityConfigurationChangedFingerprint : Fingerprint(
    name = "onConfigurationChanged",
    returnType = "V",
    parameters = listOf("Landroid/content/res/Configuration;"),
    filters = listOf(
        literal(UPDATE_SCREEN_SIZE_ONLY_AFTER_ORIENTATION_CHANGE_FLAG),
        // Orientation of the last update.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        opcode(Opcode.IF_EQ, location = MatchAfterImmediately()),
        // Updates the elements.
        methodCall(
            parameters = listOf("Landroid/content/res/Configuration;", "Landroid/content/Context;"),
            returnType = "V"
        )
    )
)
