/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object RedditActivityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(),
    filters = listOf(
        string("android:support:lifecycle")
    )
)

internal object GoogleSignInFunctionFingerprint : Fingerprint(
    isStatic = true,
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "continue_with_google"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "V",
            parameters = listOf(
                "I",
                "L",
                "Ljava/lang/String;",
                "Lkotlin/jvm/functions/Function0;",
                "L",
                "Z",
                "Ljava/lang/String;",
                "Z",
                "L",
                "I",
                "I"
            ),
            location = MatchAfterWithin(20)
        )
    )
)

internal const val USER_SETTINGS_SECTION_CLASS =
    "Lcom/reddit/settings/usersettings/UserSettingsSection;"

/**
 * Constructor of the Compose settings row "Privacy policy", which is copied as the Morphe settings row.
 * The class is shared with other rows of the About section, such as "User agreement".
 *
 * 2026.30.0+
 */
internal object PrivacyPolicySettingRowConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    filters = listOf(
        string("key_pref_privacy_policy"),
        // Field of the row key.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Composable content of the "Privacy policy" settings row.
 *
 * 2026.30.0+
 */
internal object PrivacyPolicySettingRowContentFingerprint : Fingerprint(
    classFingerprint = PrivacyPolicySettingRowConstructorFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "label_privacy_policy"),
        // Settings row composable.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "V",
            parameters = listOf(
                "Ljava/lang/String;", // Title.
                "Lkotlin/jvm/functions/Function0;", // On click.
                "L", // Modifier.
                "Z",
                "Ljava/lang/String;", // Subtitle.
                "Lkotlin/jvm/functions/Function2;", // Leading icon.
                "Lkotlin/jvm/functions/Function2;", // Trailing content.
                "L",
                "Z",
                "L", // Composer.
                "I",
                "I"
            )
        )
    )
)

/**
 * Section of the settings row.
 *
 * 2026.30.0+
 */
internal object SettingRowSectionFingerprint : Fingerprint(
    classFingerprint = PrivacyPolicySettingRowConstructorFingerprint,
    isStatic = false,
    returnType = USER_SETTINGS_SECTION_CLASS,
    parameters = listOf()
)

/**
 * Order of the settings row in its section.
 *
 * 2026.30.0+
 */
internal object SettingRowOrderFingerprint : Fingerprint(
    classFingerprint = PrivacyPolicySettingRowConstructorFingerprint,
    name = "getOrder",
    returnType = "I",
    parameters = listOf()
)

/**
 * Constructor of the registry of all Compose settings rows and sections.
 * (rows, sections) It throws if two rows have the same key.
 *
 * 2026.30.0+
 */
internal object UserSettingsRegistryConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("Ljava/util/Set;", "Ljava/util/Set;"),
    filters = listOf(
        newInstance("Lcom/reddit/settings/usersettings/UserSettingsContributionException;")
    )
)

/**
 * Icon data of the Reddit icon set, a vector drawable resource and its size.
 * The constructor is (packed size, drawable resource id, auto mirrored).
 *
 * 2026.30.0+
 */
internal object IconDataToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Icon(resourceId=")
    )
)

/**
 * Icon composable of the Reddit icon set.
 * (icon, content description, modifier, tint, ?, composer, changed, defaults)
 * The icon is the class of [IconDataToStringFingerprint].
 *
 * 2026.30.0+
 */
internal object IconComposableFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    parameters = {
        listOf(
            IconDataToStringFingerprint.originalClassDef.type,
            "Ljava/lang/String;", "L", "J", "Z", "L", "I", "I"
        )
    }
)

// 2026.25.0 - 2026.29.0
internal object StartUrlActivityFingerprint : Fingerprint(
    isStatic = true,
    parameters = listOf(
        "L",
        "Landroid/app/Activity;",
        "Landroid/net/Uri;",
        "Landroid/os/Bundle;",
        "Z",
        "I"
    ),
    filters = listOf(
        methodCall(smali = "Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;"),
        string("android.intent.action.VIEW"),
        methodCall(
            parameters = listOf(
                "Landroid/app/Activity;",
                "Landroid/net/Uri;",
                "I",
                "Ljava/lang/String;",
                "Landroid/os/Bundle;",
                "Z"
            )
        )
    )
)

internal object PreferenceDestinationLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/settings/preferences/",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Lcom/reddit/domain/settings/Destination;"),
    filters = listOf(
        opcode(Opcode.IF_EQZ),
        string("settingIntentProvider")
    )
)

// 2026.29.0 and older
internal object PreferenceManagerLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        opcode(Opcode.CONST),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/content/Context;->getDrawable(I)Landroid/graphics/drawable/Drawable;",
            location = MatchAfterWithin(3)
        ),
        opcode(
            Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.CONST,
            location = MatchAfterWithin(10)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/content/res/Resources;->getString(I)Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        opcode(
            Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        newInstance($$"Lcom/reddit/screen/settings/preferences/PreferencesPresenter$checkIfShouldShowImpressumOption$")
    )
)

internal object WebBrowserActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/webembed/browser/WebBrowserActivity;",
    name = "onCreate",
    returnType = "V",
    filters = listOf(
        anyInstruction(
            opcode(Opcode.INVOKE_SUPER),
            opcode(Opcode.INVOKE_SUPER_RANGE),
        )
    ),
    strings = listOf("com.reddit.extra.initial_url")
)

internal object GooglePlayUpdateCheckFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    ),
    filters = listOf(
        checkCast("Lcom/reddit/appupdate/GooglePlayImmediateUpdateCheck$"),
        string("PlayCore")
    )
)

/**
 * Play Store signature check of the Google Play libraries.
 * The Engage and the Age Signals libraries each have a copy of it. Older app versions
 * have only the Engage copy, newer versions only the Age Signal copy, and some have both.
 */
internal object PlayStoreVerificationFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(
        "Landroid/content/Context;"
    ),
    filters = listOf(
        string("Play Store package is not found.")
    )
)

/**
 * Play Store version code check of the Google Play libraries.
 * The Play Integrity and the Age Signals libraries each have a copy of it,
 * and some app versions have both.
 */
internal object CheckIntegrityPlayStoreFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf(
        "Landroid/content/Context;"
    ),
    filters = listOf(
        string("com.android.vending")
    )
)

internal object IsModernStyleFingerprint : Fingerprint(
    definingClass = SETTINGS_STYLE_EXTENSION_CLASS,
    name = "isModernStyle",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Toggle of the app settings (Compose), which creates the toggle colors from the active theme.
 * The colors class has a constructor with 16 colors: thumb, track, border and icon
 * of the checked, unchecked, disabled checked and disabled unchecked toggle.
 *
 * 2026.40.0+
 */
internal object SettingsToggleFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("Switch"),
        methodCall(
            name = "<init>",
            parameters = List(16) { "J" },
            returnType = "V"
        )
    )
)

/**
 * Check mark icon of the app settings toggle.
 * The icon is tinted with a color of the theme, not with the icon color of the toggle colors.
 *
 * 2026.25.0+
 */
internal object SettingsToggleCheckMarkFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "L", "L", "Z"),
    filters = listOf(
        // Color of an enabled toggle.
        methodCall(returnType = "J", parameters = listOf()),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately()),
        checkCast("Lcom/reddit/ui/compose/icons/IconStyle;"),
        // Icon size.
        literal(12.0f)
    )
)

internal object IsPrivacyPolicyReplacedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isPrivacyPolicyReplaced",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Fragment.requireActivity(), which returns the activity of [RedditActivityFingerprint].
 */
internal object FragmentRequireActivityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = { RedditActivityFingerprint.originalClassDef.type },
    parameters = listOf(),
    filters = listOf(
        string(" not attached to an activity.")
    )
)

/**
 * Fragment.startActivityForResult(), in the class of [FragmentRequireActivityFingerprint].
 */
internal object FragmentStartActivityForResultFingerprint : Fingerprint(
    definingClass = { FragmentRequireActivityFingerprint.originalMethod.definingClass },
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Intent",
        "I",
        "Landroid/os/Bundle;"
    ),
    filters = listOf(
        string(" not attached to Activity"),
    )
)

/**
 * Settings list composable of the app. Parameter 6 is the list header.
 *
 * 2026.46.0+
 */
internal object UserSettingsListFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/settings/usersettings/composables/",
    isStatic = true,
    returnType = "V",
    parameters = listOf(
        "L",
        "L",
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "Landroidx/compose/foundation/lazy/b;",
        "Ljava/lang/String;",
        "Lkotlin/jvm/functions/Function2;",
        "L",
        "I",
        "I"
    )
)

/**
 * Compose AndroidView(factory, modifier, update, composer, changed, defaults).
 */
internal object AndroidViewFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/ui/viewinterop/",
    isStatic = true,
    returnType = "V",
    parameters = listOf(
        "Lkotlin/jvm/functions/Function1;",
        "L",
        "Lkotlin/jvm/functions/Function1;",
        "L",
        "I",
        "I"
    ),
    filters = listOf(
        literal(-1783766393L) // Compose group key.
    )
)
