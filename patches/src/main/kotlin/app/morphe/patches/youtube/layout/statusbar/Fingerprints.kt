/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3337
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.statusbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patcher.util.p0Register
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal const val EDGE_TO_EDGE_TOP_BAR_FEATURE_FLAG = 45400535L

/**
 * Lays out the Shorts player and the feeds for the edge to edge top bar.
 */
internal const val EDGE_TO_EDGE_PAGES_FEATURE_FLAG = 45686740L

/**
 * Draws the top bars behind the status bar. 21.29 and older read it with a single
 * accessor method, newer targets read it inline in every class that uses it.
 */
internal object EdgeToEdgeTopBarFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(EDGE_TO_EDGE_TOP_BAR_FEATURE_FLAG)
    )
)

/**
 * Colors the status bar like the top bar while it scrolls. Needs the edge to edge top bar.
 * Not present in older targets.
 */
internal object StatusBarScrollColorFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45830993L)
    )
)

/**
 * Shows the view drawn behind the status bar and sets its color.
 */
internal object StatusBarBackgroundShowFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(),
        filters = listOf(
            methodCall(smali = "Landroid/view/View;->bringToFront()V"),
            methodCall(smali = "Landroid/view/View;->getParent()Landroid/view/ViewParent;"),
            methodCall(smali = "Landroid/view/View;->bringToFront()V")
        )
    ),
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->setVisibility(I)V"),
        methodCall(smali = "Landroid/view/View;->setBackgroundColor(I)V")
    )
)

/**
 * Maps the window insets to the insets the player is laid out with.
 * Reads the stable insets from the window insets.
 */
internal object PlayerStableInsetsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        methodCall(name = "isInMultiWindowMode"),
        methodCall(smali = "Landroid/graphics/Rect;-><init>(IIII)V")
    )
)

/**
 * Pads the Shorts player with the top inset of the window, without the edge to edge top bar.
 * The padding is set in two places, before and after the static header is looked up.
 */
internal object ShortsPlayerTopInsetPaddingFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(name = "setPadding"),
        resourceLiteral(ResourceType.ID, "reel_static_header_group"),
        methodCall(name = "setPadding")
    )
)

/**
 * Applies the system UI visibility to the window. With the edge to edge top bar, the views laid out
 * with the window insets are then told to lay out again, by sending true to a subject they observe.
 * Without it, only the window insets are updated.
 */
internal object SystemUiVisibilityChangedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->setSystemUiVisibility(I)V"),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(1)),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterWithin(2)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterWithin(1)
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * Sends a copy of the system window insets to the views that lay out below the status bar,
 * together with the view the insets are read from. The insets are sent to the subject
 * of the third instruction match.
 */
internal object SystemWindowInsetsChangedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Rect;-><init>(Landroid/graphics/Rect;)V"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/view/View;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V"
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * Display cutout handed to the views of the edge to edge layout, with its safe insets.
 */
internal object DisplayCutoutConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;", "L"),
    filters = listOf(
        string("Null boundingRects")
    )
)

/**
 * Insets handed to the views of the edge to edge layout: system window insets,
 * display cutout, mandatory system gesture insets and stable insets.
 * Newer targets also take if the keyboard is visible.
 */
internal object WindowInsetsConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        string("Null mandatorySystemGestureInsets")
    )
)

/**
 * Field of the stable insets, the fourth parameter of [WindowInsetsConstructorFingerprint].
 */
internal val stableInsetsField: FieldReference
    get() = WindowInsetsConstructorFingerprint.originalMethod.let { method ->
        val stableInsetsRegister = method.p0Register + 4
        method.implementation!!.instructions.single { instruction ->
            instruction.opcode == Opcode.IPUT_OBJECT
                    && (instruction as TwoRegisterInstruction).registerA == stableInsetsRegister
        }.let { (it as ReferenceInstruction).reference as FieldReference }
    }

/**
 * Shows the dialog with the live chat input field, which is drawn above the keyboard.
 */
internal object LiveChatInputDialogShowFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/app/Dialog;->show()V"),
        string("live-chat-message-input")
    )
)

/**
 * Insets of the player overlays in fullscreen and in multi-window, on each side the largest of
 * the display cutout and the stable insets, and with 21.25+ also of the system window insets.
 */
internal object PlayerOverlaysInsetsFingerprint : Fingerprint(
    returnType = "Landroid/graphics/Rect;",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, reference = { stableInsetsField }),
        methodCall(smali = "Ljava/lang/Math;->max(II)I"),
        methodCall(smali = "Landroid/graphics/Rect;-><init>(IIII)V"),
        methodCall(smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V")
    )
)

/**
 * Constructor of the class of [PlayerOverlaysInsetsFingerprint]. Twice it reads the insets
 * that the views of the player are given, of the first and last instruction matches. 20.51+.
 * 20.26 reads them only with the edge to edge top bar, and otherwise the subject
 * of [SystemWindowInsetsChangedFingerprint], of the class of the fourth instruction match.
 */
internal object PlayerOverlaysInsetsConstructorFingerprint : Fingerprint(
    classFingerprint = PlayerOverlaysInsetsFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { SystemWindowInsetsChangedFingerprint.originalClassDef.type }
        ),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately())
    )
)
