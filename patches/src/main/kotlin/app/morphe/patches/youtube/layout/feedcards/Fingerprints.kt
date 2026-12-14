/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3769
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedcards

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.youtube.misc.litho.filter.DividerInfoLookupFingerprint
import app.morphe.patches.youtube.shared.EngagementPanelControllerFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * A resource of the elements that the app receives, such as a template. The first parameter is its name and version.
 */
internal object ResourceMetadataConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/elements/interfaces/ResourceMetadata;",
    name = "<init>",
    returnType = "V"
)

/**
 * Sets the spacing above and below the view of a list item, which is looked up with the item of the view.
 *
 * @param dividerInfoLookupMethod Method of [DividerInfoLookupFingerprint].
 */
internal class DividerItemOffsetsFingerprint(dividerInfoLookupMethod: MethodReference) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Landroid/graphics/Rect;",
        "Landroid/view/View;",
        "Landroid/support/v7/widget/RecyclerView;",
        "L"
    ),
    filters = listOf(
        methodCall(reference = dividerInfoLookupMethod)
    )
)


/**
 * toString of the layout of a section of a list: column count, gaps between rows and columns, and margins.
 * Not available on 21.13 and older.
 */
internal object SectionLayoutDescriptorToStringFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("SectionLayoutDescriptor(columnCount=")
    )
)

/**
 * Constructor of the layout of a section: column count, row gap, column gap, start, end, top and bottom margin
 * (in dp), and section id.
 */
internal object SectionLayoutDescriptorConstructorFingerprint : Fingerprint(
    classFingerprint = SectionLayoutDescriptorToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("I", "F", "F", "F", "F", "F", "F", "I")
)

/**
 * Returns the engagement panel controller of a surface: the controller of the watch page,
 * or the controller of the feed, search and Shorts, which shows its panels over the feed.
 * The fourth match reads the provider of the controller of the feed.
 */
internal object EngagementPanelControllerOfSurfaceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "contains",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Z"
        ),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, location = MatchAfterImmediately()),
        checkCast(
            type = { EngagementPanelControllerFingerprint.originalClassDef.type },
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Closes the panel that the watch page shows, such as when the back button is pressed while the watch page is open.
 *
 * @return If the watch page showed a panel.
 */
internal object WatchPanelCloseFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("L", "Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { EngagementPanelControllerFingerprint.originalClassDef.type }
        ),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { EngagementPanelControllerFingerprint.originalClassDef.type },
            parameters = listOf(),
            returnType = "Z",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { EngagementPanelControllerFingerprint.originalClassDef.type },
            parameters = listOf("Z"),
            returnType = "V"
        )
    )
)

/**
 * ID of the panel that the engagement panel controller shows, or null.
 */
internal object EngagementPanelControllerShownPanelIdFingerprint : Fingerprint(
    classFingerprint = EngagementPanelControllerFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)
