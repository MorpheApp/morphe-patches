/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.restorehomefeed

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patches.youtube.misc.sectionlist.SectionListControllerFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Fills a section list with a feed that has arrived, or with a page scrolled in after one.
 * Parameters: the feed, the load mode, where a page goes, and three flags.
 *
 * The first call gets the cells of the feed and hands them to the list. The name of the page the
 * feed is for is read from the feed message and kept in a field of the list.
 */
internal object SectionListLoadFingerprint : Fingerprint(
    classFingerprint = SectionListControllerFingerprint,
    returnType = "V",
    parameters = listOf("L", "I", "L", "Z", "Z", "Z"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "L"),
        methodCall(
            parameters = listOf("Ljava/util/List;"),
            returnType = "V",
            location = MatchAfterWithin(3)
        ),
        // Page name of the feed message, stored straight into a field of the list.
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
    )
)

/**
 * The method of a feed model that gets the cells of its feed message, the first time from the
 * message itself and after that from a list it keeps.
 */
internal fun feedModelCellsFingerprint(getter: MethodReference, feedType: String) = Fingerprint(
    definingClass = getter.definingClass,
    name = getter.name,
    returnType = getter.returnType,
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = feedType),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = feedType,
            location = MatchAfterWithin(3)
        ),
    )
)

/**
 * Shows a feed the section list already has, such as when a page is returned to.
 * Parameters: the feed, the state of the list, its saved state, and three flags.
 * The first two instructions store the state argument in a field of a field.
 */
internal object SectionListDisplayFingerprint : Fingerprint(
    classFingerprint = SectionListControllerFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "Landroid/os/Bundle;", "Z", "Z", "Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchFirst()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, location = MatchAfterWithin(3)),
    )
)

/**
 * Builds the toolbar buttons from the list of button messages, the same method as
 * `TopBarRendererSecondaryFilterFingerprint`. The cast is to the class of a button message.
 */
internal object ToolbarButtonsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;"
        ),
        methodCall(
            smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;",
            location = MatchAfterWithin(8)
        ),
        checkCast("L", location = MatchAfterWithin(3)),
        literal(120823052L),
    )
)
