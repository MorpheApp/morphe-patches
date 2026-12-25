package app.morphe.patches.youtube.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/** Value of 'android.R.id.title'. A public id of the framework never changes. */
private const val ANDROID_TITLE_ID = 0x1020016L

internal const val SETTINGS_SECTION_HEADER_CATEGORY_CLASS =
    "com.google.android.apps.youtube.app.settings.SettingsSectionHeaderCategory"

internal const val YOUTUBE_TEXT_VIEW_CLASS = "Lcom/google/android/libraries/youtube/common/ui/YouTubeTextView;"

internal object SetThemeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "app_theme_appearance_dark"),
    )
)

internal object CairoFragmentConfigFingerprint : Fingerprint(
    filters = listOf(
        literal(45532100L)
    )
)

/**
 * Lays out the snackbars and the other bottom messages, then keeps the top of the shown one.
 */
internal object BottomUiContainerOnLayoutFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
    name = "onLayout",
    filters = listOf(
        methodCall(smali = "Landroid/widget/FrameLayout;->onLayout(ZIIII)V")
    )
)

/**
 * Sets the bottom margin of the container of the snackbars and the other bottom messages.
 */
internal object BottomUiContainerMarginFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;"
        ),
        methodCall(
            definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
            name = "getLayoutParams"
        ),
        fieldAccess(smali = "Landroid/view/ViewGroup\$MarginLayoutParams;->bottomMargin:I")
    )
)

/**
 * Binds a section title of the settings and shows it in the font the app chooses.
 * Found in 21.45 and later.
 */
internal object SettingsSectionHeaderCategoryBindFingerprint : Fingerprint(
    definingClass = "L${SETTINGS_SECTION_HEADER_CATEGORY_CLASS.replace('.', '/')};",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        literal(ANDROID_TITLE_ID),
        // Sets the font, or is null if the app does not use its own font.
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT),
        // Style of the section titles.
        fieldAccess(definingClass = "this", opcode = Opcode.SGET_OBJECT),
        methodCall(
            returnType = "V",
            parameters = listOf("L", "Landroid/content/Context;", YOUTUBE_TEXT_VIEW_CLASS)
        )
    )
)
