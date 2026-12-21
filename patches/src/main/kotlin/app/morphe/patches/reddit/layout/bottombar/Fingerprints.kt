/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5460
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Color of a selected and of an unselected navigation button, chosen with the selected state.
 */
private val buttonColorFilters = arrayOf(
    // Selected color.
    methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "J"),
    opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
    // Unselected color.
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        parameters = listOf(),
        returnType = "J",
        // +2 for ThemePatch's hook after the selected move-result-wide.
        location = MatchAfterWithin(10)
    ),
    opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately())
)

/**
 * Button of the bottom navigation bar and of the side rail. Some app versions have two of these
 * methods, chosen by a server flag. Each chooses the icon color and then creates
 * the composable lambda that draws the label.
 */
internal object BottomNavButtonColorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("bottom_nav_button"),
        *buttonColorFilters,
        // Label lambda.
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>"),
        // Compose group key.
        opcode(Opcode.CONST, location = MatchAfterImmediately()),
        // rememberComposableLambda()
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "Landroidx/compose/runtime/internal/a;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Label lambda of a navigation button, that chooses the label color.
 * It can be a lambda class shared with other composables.
 */
internal class BottomNavButtonLabelFingerprint(labelClass: String) : Fingerprint(
    definingClass = labelClass,
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(*buttonColorFilters)
)

/**
 * Design-system tab used by every top tab row. Chooses the disabled, selected and then
 * the unselected content color.
 */
internal object TopTabContentColorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        // Disabled color.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "J"),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        // Selected color.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "J",
            location = MatchAfterWithin(8)
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        // Unselected color.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "J",
            // +2 for ThemePatch's hook after the selected move-result-wide.
            location = MatchAfterWithin(10)
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        // TabSize.getIconSize()
        methodCall(definingClass = "Lcom/reddit/ui/compose/ds/TabSize;", returnType = "F")
    )
)

/**
 * Text style of the navigation bar button labels, which is a copy of a design system style.
 * The copy method has one parameter more in newer app versions.
 */
internal object NavigationLabelStyleFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/widget/bottomnav/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        // Default parameters mask.
        literal(0xff7fff),
        // TextStyle.copy(): style, color, font size, ..., default parameters mask.
        methodCall(opcode = Opcode.INVOKE_STATIC_RANGE, returnType = "L")
    )
)

/**
 * Measures every navigation bar label, and hides all labels if one does not fit.
 */
internal object NavigationLabelFitCheckFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(reference = { NavigationLabelStyleFingerprint.method }),
        // TextLayoutResult.hasVisualOverflow(), after measuring the label.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z",
            location = MatchAfterWithin(20)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Design system text composable: text, modifier, color, font size, font style, font weight,
 * font family, letter spacing, text decoration, text align, line height, overflow, soft wrap,
 * max lines, min lines, on text layout, style, composer, changed flags and default parameters mask.
 */
internal val TEXT_COMPOSABLE_CALL = methodCall(
    opcode = Opcode.INVOKE_STATIC_RANGE,
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/String;",
        "L",
        "J",
        "J",
        "L",
        "L",
        "L",
        "J",
        "L",
        "I",
        "J",
        "I",
        "Z",
        "I",
        "I",
        "L",
        "L",
        "L",
        "I",
        "I",
        "I"
    )
)

/**
 * Constants of the bottom navigation bar before 2026.24.0, starting with the 50dp height of the row of buttons.
 */
internal object BottomNavRowHeightLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/widget/bottomnav/",
    name = "<clinit>",
    filters = listOf(
        literal(50),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterImmediately()),
        // Within, for the hooks of the other navigation size patches after the conversion.
        fieldAccess(opcode = Opcode.SPUT, type = "F", location = MatchAfterWithin(5))
    )
)

/**
 * Button of the bottom navigation bar, with the 24dp size of its icon box and the 24dp icon size
 * given to its icon. Some app versions have two of these methods, chosen by a server flag.
 */
internal object BottomNavButtonIconSizeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("bottom_nav_button"),
        // Modifier.size() of the icon box.
        literal(24f),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        fieldAccess(definingClass = "Lcom/reddit/ui/compose/icons/IconStyle;", name = "Filled"),
        // Icon size provided to the icon.
        literal(24f),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("F", "L"),
            returnType = "L",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Button of the bottom navigation bar before 2026.24.0. The 24dp is converted to float once,
 * and that value is both the size of the icon box and the icon size given to the icon.
 * Some app versions have two of these methods, chosen by a server flag.
 */
internal object BottomNavButtonIconSizeLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("bottom_nav_button"),
        literal(24),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterImmediately()),
        // Modifier.size() of the icon box.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(definingClass = "Lcom/reddit/ui/compose/icons/IconStyle;", name = "Filled"),
        // Icon size provided to the icon.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("F", "L"),
            returnType = "L"
        )
    )
)
