/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.colorOption
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.readXml
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patcher.xml.ResourceXml
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.settings.overrideThemeColors
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.inputStreamFromBundledResource
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal const val THEME_COLOR_EXTENSION_CLASS = "Lapp/morphe/extension/shared/theme/ThemeColorPatch;"

private const val THEME_COLOR_PREFERENCE_CLASS = "app.morphe.extension.shared.theme.ThemeColorPreference"

/**
 * The setting that opens the dialog of the theme colors.
 */
internal fun themeColorsPreference(
    summaryKey: String = "morphe_theme_colors_summary"
) = noTitleUnsortedPreferenceCategory(
    NonInteractivePreference(
        "morphe_theme_colors",
        summaryKey = summaryKey,
        tag = THEME_COLOR_PREFERENCE_CLASS,
        selectable = true
    )
)

/**
 * A mobile country code and a mobile network code are three digits, so a device never reports one
 * above 999. Every variant uses a code above it, otherwise the system picks one of them while it
 * draws the splash screen, which is resolved with the configuration of the device.
 */
private const val UNREACHABLE_MOBILE_CODE = 1000

/**
 * Index of the first color of the 8 bit palette. The indices below it belong to the colors
 * that can be selected by name.
 */
private const val PALETTE_INDEX_OFFSET = 100

/**
 * The levels of Lightness, Chroma and Hue in the 8 bit OKLCH palette.
 * The extension picks an index with the same values, and both must stay identical.
 */
private val PALETTE_L_LEVELS_DARK = floatArrayOf(0.0f, 0.02f, 0.05f, 0.1f, 0.2f, 0.35f, 0.6f, 1.0f)
private val PALETTE_L_LEVELS_LIGHT = floatArrayOf(0.0f, 0.4f, 0.65f, 0.8f, 0.9f, 0.95f, 0.98f, 1.0f)
private val PALETTE_C_LEVELS = floatArrayOf(0.0f, 0.03f, 0.07f, 0.15f)
private val PALETTE_H_LEVELS = floatArrayOf(0f, 45f, 90f, 135f, 180f, 225f, 270f, 315f)

/**
 * A color must only be used by the theme it belongs to. The app uses the light colors as
 * its foreground while it is dark, and the other way around. A light color would otherwise
 * replace the color of the text and the icons of the dark theme.
 *
 * The theme of the app is not the night mode of the device, the app has a setting of its own,
 * so a variant cannot be qualified with 'night'. Instead, the extension asks for the variant of
 * the theme the app shows, and the indices of the two themes never overlap.
 */
private const val THEME_INDEX_OFFSET_DARK = 0
private const val THEME_INDEX_OFFSET_LIGHT = 400

/**
 * Must be identical to the name the extension uses with `FabricatedOverlay#setTargetOverlayable`.
 */
private const val THEME_COLOR_OVERLAYABLE_NAME = "MorpheThemeColor"

private const val TEXT_COLOR_NAME_PREFIX = "morphe_theme_text_"

/**
 * Name of the theme that draws the splash screen of a theme, which the extension asks for
 * with the same numbering.
 */
private const val SPLASH_THEME_NAME = "morphe_splash_theme_"

/**
 * A color that can be selected in the app settings.
 *
 * @param value Name of the matching value of the extension enum `ThemeColorPatch.ThemeColorDark`.
 * @param color The color, or null for the unpatched color of the app, which has no variant.
 */
private class ThemeColor(val value: String, val color: String?)

/**
 * Colors that can be selected in the app settings, which the extension selects the color of
 * with the 'mcc' resource qualifier. The Theme patch verifies that this list, the extension enum
 * and the setting entries are all in the same order.
 */
private val THEME_COLORS_DARK = listOf(
    ThemeColor("APP_DEFAULT", null),
    ThemeColor("PURE_BLACK", "@android:color/black"),
    ThemeColor("MATERIAL_YOU_PURE_BLACK", "@android:color/black"),
    ThemeColor("MATERIAL_YOU_NEUTRAL", "@android:color/system_neutral1_900"),
    ThemeColor("MATERIAL_YOU_PRIMARY", "@android:color/system_accent1_800"),
    ThemeColor("MATERIAL_YOU_SECONDARY", "@android:color/system_accent2_800"),
    ThemeColor("MATERIAL_YOU_TERTIARY", "@android:color/system_accent3_800"),
    ThemeColor("CATPPUCCIN_MOCHA", "#181825"),
    ThemeColor("CLASSIC_YOUTUBE", "#212121"),
    ThemeColor("DARK_PINK", "#290025"),
    ThemeColor("DARK_BLUE", "#001029"),
    ThemeColor("DARK_GREEN", "#002905"),
    ThemeColor("DARK_YELLOW", "#282900"),
    ThemeColor("DARK_ORANGE", "#291800"),
    ThemeColor("DARK_RED", "#290000"),
    ThemeColor("CUSTOM", null),
)

/**
 * Selected using the 'mnc' resource qualifier.
 *
 * @see THEME_COLORS_DARK
 */
private val THEME_COLORS_LIGHT = listOf(
    ThemeColor("APP_DEFAULT", null),
    ThemeColor("WHITE", "@android:color/white"),
    ThemeColor("MATERIAL_YOU_WHITE", "@android:color/white"),
    ThemeColor("MATERIAL_YOU_NEUTRAL", "@android:color/system_neutral1_100"),
    ThemeColor("MATERIAL_YOU_PRIMARY", "@android:color/system_accent1_200"),
    ThemeColor("MATERIAL_YOU_SECONDARY", "@android:color/system_accent2_200"),
    ThemeColor("MATERIAL_YOU_TERTIARY", "@android:color/system_accent3_200"),
    ThemeColor("CATPPUCCIN_LATTE", "#E6E9EF"),
    ThemeColor("LIGHT_PINK", "#FCCFF3"),
    ThemeColor("LIGHT_BLUE", "#D1E0FF"),
    ThemeColor("LIGHT_GREEN", "#CCFFCC"),
    ThemeColor("LIGHT_YELLOW", "#FDFFCC"),
    ThemeColor("LIGHT_ORANGE", "#FFE6CC"),
    ThemeColor("LIGHT_RED", "#FFD6D6"),
    ThemeColor("CUSTOM", null),
)

/**
 * Every theme color of the app is an alias of this one, so that a resource variant declares
 * a single entry instead of one for every name.
 */
private const val THEME_COLOR_DARK = "morphe_theme_color_dark"
private const val THEME_COLOR_LIGHT = "morphe_theme_color_light"

/**
 * The splash screen is drawn by the system before the app can select a color,
 * so it always uses the color of the default setting value.
 */
internal const val DEFAULT_THEME_COLOR_DARK = "@android:color/black"
internal const val DEFAULT_THEME_COLOR_LIGHT = "@android:color/white"

/**
 * The default of both color options. It is not a color because an option can only hold a string.
 */
private const val THEME_COLOR_IN_APP = "in-app"

private const val THEME_COLOR_OPTION_DESCRIPTION = "Can be a hex color (#RRGGBB) or a color " +
        "resource reference. Setting a color of either theme applies both while patching and " +
        "removes the in-app theme color settings."

/**
 * Dark theme color of the YouTube and YT Music Theme patch.
 *
 * A color that is set here is what a user of an old device needs: the splash screen the system
 * draws uses it on every Android version, and nothing is generated for the colors that
 * could otherwise be selected in the app settings.
 */
internal val darkThemeColorOption = colorOption(
    key = "darkThemeColor",
    default = THEME_COLOR_IN_APP,
    values = mapOf(
        "Change in the app" to THEME_COLOR_IN_APP,
        "Pure black" to "@android:color/black",
        "Material You (Neutral)" to "@android:color/system_neutral1_900",
        "Material You (Primary)" to "@android:color/system_accent1_800",
        "Material You (Secondary)" to "@android:color/system_accent2_800",
        "Material You (Tertiary)" to "@android:color/system_accent3_800",
        "Modern YouTube" to "#0F0F0F",
        "Classic YouTube" to "#212121",
        "Catppuccin (Mocha)" to "#181825",
        "Dark pink" to "#290025",
        "Dark blue" to "#001029",
        "Dark green" to "#002905",
        "Dark yellow" to "#282900",
        "Dark orange" to "#291800",
        "Dark red" to "#290000",
    ),
    title = "Dark theme color",
    description = THEME_COLOR_OPTION_DESCRIPTION
)

/**
 * Light theme color of the YouTube Theme patch.
 *
 * @see darkThemeColorOption
 */
internal val lightThemeColorOption = colorOption(
    key = "lightThemeColor",
    default = THEME_COLOR_IN_APP,
    values = mapOf(
        "Change in the app" to THEME_COLOR_IN_APP,
        "White" to "@android:color/white",
        "Material You (Neutral)" to "@android:color/system_neutral1_100",
        "Material You (Primary)" to "@android:color/system_accent1_200",
        "Material You (Secondary)" to "@android:color/system_accent2_200",
        "Material You (Tertiary)" to "@android:color/system_accent3_200",
        "Catppuccin (Latte)" to "#E6E9EF",
        "Light pink" to "#FCCFF3",
        "Light blue" to "#D1E0FF",
        "Light green" to "#CCFFCC",
        "Light yellow" to "#FDFFCC",
        "Light orange" to "#FFE6CC",
        "Light red" to "#FFD6D6",
    ),
    title = "Light theme color",
    description = THEME_COLOR_OPTION_DESCRIPTION
)

/**
 * Setting the color of one theme of an app that has two applies both, otherwise one theme could
 * still be changed while the app runs and the other one not.
 */
internal val usePatchedThemeColor: Boolean
    get() = darkThemeColorOption.value != THEME_COLOR_IN_APP ||
            lightThemeColorOption.value != THEME_COLOR_IN_APP

internal val patchedThemeColorDark: String
    get() = patchedThemeColor(
        darkThemeColorOption.value, appThemeColorDark, DEFAULT_THEME_COLOR_DARK
    )

internal val patchedThemeColorLight: String
    get() = patchedThemeColor(
        lightThemeColorOption.value, appThemeColorLight, DEFAULT_THEME_COLOR_LIGHT
    )

/**
 * @param appColor The color the app uses for the color of this theme, which the resource
 *                 patch fills in.
 * @param default  The value the app setting defaults to, which the splash screen has to use
 *                 while the color can still be changed in the app.
 */
private fun patchedThemeColor(value: String?, appColor: String?, default: String) = when {
    value != null && value != THEME_COLOR_IN_APP -> value
    // A theme that is left to the app keeps the color of the app, so that applying the color of
    // one theme does not change the other one as well.
    usePatchedThemeColor -> appColor ?: default
    else -> default
}

/**
 * @param colorString #AARRGGBB, #RRGGBB, or an Android color resource name.
 */
private fun validateColorName(colorString: String): Boolean {
    if (colorString.startsWith("#")) {
        val hex = colorString.substring(1).uppercase(Locale.US)

        if (hex.length == 8) {
            // Transparent colors will crash the app.
            if (hex[0] != 'F' || hex[1] != 'F') {
                return false
            }
        } else if (hex.length != 6) {
            return false
        }

        return hex.all { it.isDigit() || it in 'A'..'F' }
    }

    if (colorString.startsWith("@android:color/")) {
        // Cannot easily validate Android built-in colors, so assume it's a correct color.
        return true
    }

    // Allow any color name, because if it's invalid it will
    // throw an exception during resource compilation.
    return colorString.startsWith("@color/")
}

/**
 * The color the app themes use for the 'ytBaseBackground' attribute, which is the color
 * of the app. Morphe dialogs and settings use the same color so that both always match.
 */
private const val APP_COLOR_NAME_DARK = "yt_sys_color_baseline_mobile_dark_default_base_background"
private const val APP_COLOR_NAME_LIGHT = "yt_sys_color_baseline_mobile_light_default_base_background"

/**
 * The app renamed the colors, so the names are listed newest first and the one
 * this app version declares is used.
 */
private val APP_COLOR_NAMES_DARK = listOf(APP_COLOR_NAME_DARK, "yt_black3")
private val APP_COLOR_NAMES_LIGHT = listOf(APP_COLOR_NAME_LIGHT, "yt_white1")

/**
 * The color resources of each theme that this app version has, with the color of the app
 * first. Filled in by the resource patch, which the patch that hands them to the extension
 * depends on.
 */
private var darkColorNames = emptyList<String>()
private var lightColorNames = emptyList<String>()

/**
 * The color the unpatched app uses for the color of each theme, filled in with the names.
 */
private var appThemeColorDark: String? = null
private var appThemeColorLight: String? = null

/**
 * The alias colors of each theme that this app version has.
 */
private var darkAliasNames = emptyList<String>()
private var lightAliasNames = emptyList<String>()

/**
 * The reds of the app, which the accent of the theme replaces. The extension matches the same values.
 */
private val ACCENT_RED_VALUES = setOf("#ff0000", "#ff0033", "#e1002d", "#cc0000")

/**
 * The color resources of the app that are one of its reds, which an overlay gives the accent.
 */
private var accentColorNames = emptyList<String>()

/**
 * The color resources of the text of each theme, which an overlay gives the text color of the theme, each with
 * the alpha it is given. An app with a light theme draws its primary text with the background of the other
 * theme, which the extension gives the text color instead.
 */
private var darkTextColorAlphas = emptyMap<String, Int>()
private var lightTextColorAlphas = emptyMap<String, Int>()

/**
 * The text colors that are resources, which the value hooks of the text do not reach.
 *
 * @param darkColors Each color resource of text of the dark theme.
 * @param darkStyleItems Each style of the dark theme and its items that color text. Each item gets a color
 *                       resource of its own, with the value of the item, so an overlay can replace it alone.
 * @param lightStyleItems The same of the light theme.
 * @param darkColorStateLists Each color state list of text of the dark theme. Its color without a state gets a
 *                            color resource of its own, and the colors of its states, such as disabled, are kept.
 */
internal class ThemeTextColors(
    val darkColors: Set<String> = emptySet(),
    val darkStyleItems: Map<String, Set<String>> = emptyMap(),
    val lightStyleItems: Map<String, Set<String>> = emptyMap(),
    val darkColorStateLists: Set<String> = emptySet()
)

internal val THEME_DEFAULT_COLOR_NAMES_DARK = setOf(
    "yt_black0", "yt_black1", "yt_black2", "yt_black3", "yt_black4",
    "yt_black1_opacity95", "yt_black1_opacity98",
    "yt_status_bar_background_dark", APP_COLOR_NAME_DARK,
    "yt_ref_color_constants_default_baseline_black_black1",
    "yt_ref_color_constants_default_grey20",
    "yt_sys_color_baseline_mobile_dark_default_raised_background",
    "material_grey_850"
)

internal val THEME_DEFAULT_COLOR_NAMES_LIGHT = setOf(
    "yt_white1", "yt_white2", "yt_white3", "yt_white4",
    "yt_white1_opacity95", "yt_white1_opacity98", APP_COLOR_NAME_LIGHT,
    "yt_sys_color_baseline_mobile_light_default_raised_background",
)

internal val STYLE_DEFAULT_COLOR_NAMES_DARK = emptyMap<String, Set<String>>()

// Style name to color override.
internal val STYLE_DEFAULT_COLOR_NAMES_LIGHT = emptyMap<String, Set<String>>()

/**
 * Hooks every context of the app so the app resources resolve
 * with the theme colors selected in the app settings.
 */
private val themeColorContextHookPatch = patch {
    execute {
        Fingerprint(
            name = "attachBaseContext",
            isStatic = false,
            parameters = listOf("Landroid/content/Context;")
        ).matchAll().forEach {
            it.method.addInstructions(
                0,
                """
                    invoke-static { p1 }, $THEME_COLOR_EXTENSION_CLASS->wrapContext(Landroid/content/Context;)Landroid/content/Context;
                    move-result-object p1
                """
            )
        }

        // Without this the app resolves the colors it ships with after it leaves
        // picture in picture, because the configuration it hands over is one of the device.
        methodCall(
            "Landroid/content/res/Resources;->updateConfiguration(Landroid/content/res/Configuration;Landroid/util/DisplayMetrics;)V"
        ).matchAllMethodIndicesForEach { index ->
            val configurationRegister = getInstruction<FiveRegisterInstruction>(index).registerD

            addInstructions(
                index,
                """
                    invoke-static { v$configurationRegister }, $THEME_COLOR_EXTENSION_CLASS->keepThemeVariant(Landroid/content/res/Configuration;)Landroid/content/res/Configuration;
                    move-result-object v$configurationRegister
                """
            )
        }
    }
}

/**
 * Shared theme patch for YouTube and YT Music.
 */
internal fun baseThemePatch(
    extensionClassDescriptor: String,
    includeLightColor: Boolean = false,
    useModernLithoColorHook: PatchDefinition.() -> Boolean,
    block: PatchDefinition.() -> Unit,
    executeBlock: () -> Unit = {}
) = patch(
    name = "Theme",
    description = "Adds options for theming, and settings to change the app foreground and background colors.",
) {
    darkThemeColorOption()

    if (includeLightColor) {
        lightThemeColorOption()
    }

    block()

    dependsOn(
        lithoColorHookPatch(useModernLithoColorHook),
        themeColorContextHookPatch
    )

    execute {
        if (darkColorNames.isEmpty()) {
            throw PatchException("The resource patch of the theme did not run first")
        }

        setExtensionIsPatchIncluded(THEME_COLOR_EXTENSION_CLASS)

        if (usePatchedThemeColor) {
            overrideThemeColors(
                if (includeLightColor) patchedThemeColorLight else null,
                patchedThemeColorDark
            )

            PatchedThemeColorDarkFingerprint.method.returnEarly(patchedThemeColorDark)
            if (includeLightColor) {
                PatchedThemeColorLightFingerprint.method
                    .returnEarly(patchedThemeColorLight)
            }
        } else {
            verifyColors("ThemeColorDark", THEME_COLORS_DARK)
            if (includeLightColor) {
                verifyColors("ThemeColorLight", THEME_COLORS_LIGHT)
            }

            // Morphe dialogs and settings use the theme color of the app, and the color
            // resources resolve to the color that is selected in the app settings.
            overrideThemeColors(
                if (includeLightColor) THEME_COLOR_LIGHT else null,
                THEME_COLOR_DARK
            )

            // A custom theme color has no resource variant to select,
            // so the extension replaces the same colors with an overlay of the app.
            DarkColorResourceNamesFingerprint.method.returnEarly(darkAliasNames.joinToString(","))
            AccentColorResourceNamesFingerprint.method.returnEarly(accentColorNames.joinToString(","))
            TextColorResourceNamesFingerprint.method.returnEarly(darkTextColorAlphas.encodeAlphas())
            LightTextColorResourceNamesFingerprint.method.returnEarly(lightTextColorAlphas.encodeAlphas())
            if (includeLightColor) {
                LightColorResourceNamesFingerprint.method
                    .returnEarly(lightAliasNames.joinToString(","))
            }
        }

        executeBlock()

        lithoColorOverrideHook(extensionClassDescriptor, "getValue")
    }
}

/**
 * Fails the patch if a color exists in the extension enum and not in the list of the patch,
 * or the other way around. A color is selected by its position in both, so one that is added
 * to only one of them silently shifts every color that follows it.
 */
private fun verifyColors(
    enumName: String,
    colors: List<ThemeColor>
) {
    val enumType = THEME_COLOR_EXTENSION_CLASS.dropLast(1) + '$' + enumName + ";"

    // A value of an enum is a static field of the type of the enum itself.
    val declared = classDefBy(enumType).fields
        .filter { it.type == enumType }
        .map { it.name }
        .toSet()

    val expected = colors.mapTo(mutableSetOf()) { it.value }
    if (declared != expected) {
        throw PatchException(
            "Colors of $enumName do not match the patch. " +
                    "Only in the patch: ${expected - declared}. " +
                    "Only in the extension: ${declared - expected}"
        )
    }
}

/**
 * The color resources of a theme that this app version has, with the color of the app first.
 *
 * A name the app does not declare would be added to the resources as a color of its own, which
 * then exists in the generated variants and nowhere else. The extension shows the color of a
 * theme using the first name, and for the color of the app itself there is no variant
 * to read it from, so such a color cannot be resolved at all.
 *
 * @param appColorNames The name the app uses for its own color, newest version first.
 */
private fun themeColorNames(
    appColorNames: List<String>,
    colorNames: Set<String>,
    declaredColors: Map<String, String>
): List<String> {
    val appColorName = appColorNames.firstOrNull { it in declaredColors }
        ?: throw PatchException("Could not find the theme color of the app: $appColorNames")

    return (listOf(appColorName) + colorNames).distinct().filter { it in declaredColors }
}

/**
 * The names and values of every color the app declares.
 */
private fun declaredColors(colorFiles: List<String>): Map<String, String> {
    val declaredColors = LinkedHashMap<String, String>()

    colorFiles.forEach { path ->
        resourceXml(path).use { colors ->
            colors.root.children.forEach { color ->
                color.attribute("name")?.let { declaredColors[it] = color.text }
            }
        }
    }

    return declaredColors
}

/**
 * The values the app declares for its theme colors, which the app default variant restores.
 * Only valid until the aliases replace them.
 */
private fun originalColors(colorNames: List<String>): Map<String, String> {
    val originalColors = LinkedHashMap<String, String>()

    resourceXml("res/values/colors.xml").use { colors ->
        colorNames.forEach { name ->
            colors.resourceOrNull(name)?.let { originalColors[name] = it.text }
        }
    }

    return originalColors
}

private fun colorFiles(): List<String> =
    listDecodableFiles("res/values*/colors.xml")

private fun styleFiles(): List<String> =
    listDecodableFiles("res/values*/styles.xml")

/**
 * @return The color as #rrggbb if it is opaque, or null.
 */
private fun opaqueRgb(color: String): String? {
    val hex = color.removePrefix("#").lowercase(Locale.US)
    return when {
        !color.startsWith("#") -> null
        hex.length == 6 -> "#$hex"
        hex.length == 8 && hex.startsWith("ff") -> "#" + hex.substring(2)
        else -> null
    }
}

/**
 * @param colorValues All colors the app declares.
 */
private fun resolveColorValue(color: String, colorValues: Map<String, String>): String {
    var current = color
    while (current.startsWith("@color/")) {
        val name = current.substring(7)
        current = colorValues[name] ?: break
    }
    return current
}

/**
 * Adds a color variant of the app color for every value that can be selected in the app
 * settings. The variants are qualified with 'mcc' and 'mnc' because the app itself ignores both,
 * and the extension selects one of them by overriding the configuration of the app contexts.
 */
internal fun baseThemeResourcePatch(
    colorNamesDark: (() -> Set<String>) = { THEME_DEFAULT_COLOR_NAMES_DARK },
    colorNamesLight: (() -> Set<String>) = { THEME_DEFAULT_COLOR_NAMES_LIGHT },
    styleColorNamesDark: (() -> Map<String, Set<String>>) = { STYLE_DEFAULT_COLOR_NAMES_DARK },
    styleColorNamesLight: (() -> Map<String, Set<String>>) = { STYLE_DEFAULT_COLOR_NAMES_LIGHT },
    includeLightColor: Boolean = false,
    includeAccent: Boolean = true,
    textColors: ThemeTextColors = ThemeTextColors(),
    splashScreenThemeParent: String? = null
) = patch {
    execute {
        val colorFiles = colorFiles()
        val declaredColors = declaredColors(colorFiles)
        val styleColorNamesDarkMap = styleColorNamesDark()
        val styleColorNamesLightMap = styleColorNamesLight()
        val styleFiles = styleFiles()

        darkColorNames = themeColorNames(APP_COLOR_NAMES_DARK, colorNamesDark(), declaredColors)
        lightColorNames = if (includeLightColor) {
            themeColorNames(APP_COLOR_NAMES_LIGHT, colorNamesLight(), declaredColors)
        } else {
            emptyList()
        }

        appThemeColorDark = declaredColors[darkColorNames.first()]
        appThemeColorLight = lightColorNames.firstOrNull()?.let { declaredColors[it] }

        // A color that is set while patching is the only color the app can have,
        // so none of the variants and themes below are of any use.
        if (usePatchedThemeColor) {
            // The color of the app can be a reference to one of the theme colors, such as 'black3'
            // on 21.06+, which are all replaced with the color of the theme. A theme that is left to
            // the app would give that color a reference to itself, which crashes the app, so the
            // theme gets the value the color of the app resolves to.
            appThemeColorDark = appThemeColorDark?.let { resolveColorValue(it, declaredColors) }
            appThemeColorLight = appThemeColorLight?.let { resolveColorValue(it, declaredColors) }

            replaceColors(
                colorFiles, styleFiles, declaredColors,
                styleColorNamesDarkMap, styleColorNamesLightMap, includeLightColor
            )
            return@execute
        }

        verifySettingEntries(
            "morphe_theme_color_dark", "values/shared-youtube/arrays.xml",
            THEME_COLORS_DARK
        )

        if (includeLightColor) {
            verifySettingEntries(
                "morphe_theme_color_light", "values/youtube/arrays.xml",
                THEME_COLORS_LIGHT
            )
        }

        // The aliases replace the colors the app declares, so the app default reads them first.
        val originalDarkColors = originalColors(darkColorNames)
        val originalLightColors = if (includeLightColor) {
            originalColors(lightColorNames)
        } else {
            emptyMap()
        }

        val aliasAlphas = addColorAliases(
            colorFiles, styleFiles, declaredColors,
            styleColorNamesDarkMap, styleColorNamesLightMap, includeLightColor
        )

        val darkAliasAlphas = aliasAlphas.filterKeys { isDarkThemeColorAlias(it) }
        darkAliasNames = darkAliasAlphas.keys.toList()
        addColorVariants(
            THEME_INDEX_OFFSET_DARK, THEME_COLORS_DARK, PALETTE_L_LEVELS_DARK,
            darkAliasAlphas, originalDarkColors, true
        )

        if (includeLightColor) {
            val lightAliasAlphas = aliasAlphas.filterKeys { !isDarkThemeColorAlias(it) }
            lightAliasNames = lightAliasAlphas.keys.toList()
            addColorVariants(
                THEME_INDEX_OFFSET_LIGHT, THEME_COLORS_LIGHT, PALETTE_L_LEVELS_LIGHT,
                lightAliasAlphas, originalLightColors, false
            )
        }

        // A red is a value of the app, which keeps its color in every resource variant of the theme.
        accentColorNames = if (includeAccent) {
            declaredColors.keys.filter { name ->
                opaqueRgb(resolveColorValue(declaredColors.getValue(name), declaredColors)) in ACCENT_RED_VALUES
            }
        } else {
            emptyList()
        }

        addTextColors(styleFiles, declaredColors, textColors).let { (dark, light) ->
            darkTextColorAlphas = dark
            lightTextColorAlphas = light
        }

        // Every alias of a theme color, the ones with an alpha of their own included, is a color an overlay
        // replaces.
        declareOverlayableColors(
            (listOf(THEME_COLOR_DARK) + darkAliasNames + if (includeLightColor) {
                listOf(THEME_COLOR_LIGHT) + lightAliasNames
            } else {
                emptyList()
            }).distinct() + accentColorNames + darkTextColorAlphas.keys + lightTextColorAlphas.keys
        )

        // An app without a launcher theme keeps the splash screen it draws itself.
        if (splashScreenThemeParent != null) {
            addSplashScreenThemes(splashScreenThemeParent, includeLightColor)
        }
    }
}

/**
 * Fails the patch if the setting entries of a color do not match the colors of the
 * patch. The app settings show the color of a color by its position in both lists.
 */
private fun verifySettingEntries(
    key: String,
    resourcePath: String,
    colors: List<ThemeColor>
) {
    val stream = inputStreamFromBundledResource("addresources", resourcePath)
        ?: throw PatchException("Could not find the setting entries: $resourcePath")

    val arrays = stream.use { input ->
        readXml(input).use { xml ->
            xml.root.children.associate { array -> array.attribute("name").orEmpty() to array.children("item").map { it.text } }
        }
    }

    val values = colors.map { it.value }
    if (arrays["${key}_entry_values"] != values) {
        throw PatchException("The entry values of $key do not match the patch: $values")
    }

    // The name of a color is shown by the position it has in the values.
    if (arrays["${key}_entries"]?.size != values.size) {
        throw PatchException("The entries of $key do not match the entry values")
    }
}

/**
 * Replaces the value of every theme color of the app, in the color resources and in the styles.
 *
 * @param includeLightColor If the light theme has its own theme color.
 * @param replacement The new value of a color of the dark or the light theme. The parameter is the current value.
 */
private fun transformThemeColors(
    colorFiles: List<String>,
    styleFiles: List<String>,
    styleColorNamesDark: Map<String, Set<String>>,
    styleColorNamesLight: Map<String, Set<String>>,
    includeLightColor: Boolean,
    replacement: (isDark: Boolean, value: String) -> String
) {
    colorFiles.forEach { path ->
        resourceXml(path).use { colors ->
            colors.transformColors(darkColorNames) { replacement(true, it) }
            // Has no names if the light theme does not have its own color.
            colors.transformColors(lightColorNames - darkColorNames.toSet()) { replacement(false, it) }
        }
    }

    val styleNames = styleColorNamesDark.keys + if (includeLightColor) styleColorNamesLight.keys else emptySet()
    if (styleNames.isEmpty()) return

    styleFiles.forEach { path ->
        resourceXml(path).use { styles ->
            styles.transformStyleItems(styleNames) { styleName, itemName, value ->
                when {
                    itemName in styleColorNamesDark[styleName].orEmpty() -> replacement(true, value)
                    includeLightColor && itemName in styleColorNamesLight[styleName].orEmpty() ->
                        replacement(false, value)
                    else -> null
                }
            }
        }
    }
}

/**
 * Gives the theme colors of the app the color that is set as a patch option, which is what
 * the Theme patch did before the color could be changed in the app settings.
 */
private fun replaceColors(
    colorFiles: List<String>,
    styleFiles: List<String>,
    declaredColors: Map<String, String>,
    styleColorNamesDark: Map<String, Set<String>>,
    styleColorNamesLight: Map<String, Set<String>>,
    includeLightColor: Boolean
) {
    val darkColor = patchedThemeColorDark
    if (!validateColorName(darkColor)) {
        throw PatchException("Invalid dark theme color: $darkColor")
    }

    val lightColor = patchedThemeColorLight
    if (includeLightColor && !validateColorName(lightColor)) {
        throw PatchException("Invalid light theme color: $lightColor")
    }

    transformThemeColors(
        colorFiles, styleFiles, styleColorNamesDark, styleColorNamesLight, includeLightColor
    ) { isDark, value ->
        val alpha = parseAlpha(resolveColorValue(value, declaredColors))
        applyAlpha(if (isDark) darkColor else lightColor, alpha)
    }
}

/**
 * Adds a theme for every color, which the system can draw the splash screen of the app with.
 *
 * The splash screen is drawn before the app runs and with the configuration of the device, so the
 * resource variant of the selected color is never used for it. The extension hands one of
 * these themes to the system instead, and the system draws the splash screen with it from then on.
 *
 * @param parentStyle The theme of the launcher activity, so that only the color of it differs.
 */
private fun addSplashScreenThemes(
    parentStyle: String,
    includeLightColor: Boolean
) {
    resourceXml("res/values/styles.xml", copy = false).use { styles ->
        fun addTheme(index: Int, color: String) {
            styles.root.appendChild("style") {
                setAttribute("name", "$SPLASH_THEME_NAME$index")
                setAttribute("parent", parentStyle)

                // The first is used since Android 12, and the second by everything the app draws
                // until the splash screen is gone.
                arrayOf(
                    "android:windowSplashScreenBackground",
                    "android:windowBackground"
                ).forEach { name ->
                    appendChild("item") {
                        setAttribute("name", name)
                        text = color
                    }
                }
            }
        }

        fun addThemes(
            indexOffset: Int,
            colors: List<ThemeColor>,
            lLevels: FloatArray,
            appColor: String?
        ) {
            // The system resolves the splash screen with the configuration of the device, where
            // no variant applies, so the app default needs the color of the app itself.
            themeColors(indexOffset, colors, lLevels, appColor)
                .forEach { (index, color) -> addTheme(index, color) }
        }

        addThemes(
            THEME_INDEX_OFFSET_DARK, THEME_COLORS_DARK, PALETTE_L_LEVELS_DARK,
            appThemeColorDark
        )
        if (includeLightColor) {
            addThemes(
                THEME_INDEX_OFFSET_LIGHT, THEME_COLORS_LIGHT, PALETTE_L_LEVELS_LIGHT,
                appThemeColorLight
            )
        }
    }
}

/**
 * Declares the theme colors as overlayable, which an overlay the app registers for itself
 * requires. Without this the system rejects the overlay of a custom theme color.
 */
private fun declareOverlayableColors(colorNames: List<String>) {
    // A policy item is resolved while encoding, and every name is one of the app declares.
    if (colorNames.isEmpty()) {
        throw PatchException("Could not find any theme color to declare as overlayable")
    }

    // The app can declare overlayables of its own, which are kept, as this only adds one.
    resourceXml("res/values/overlayable.xml", copy = false).use { overlayables ->
        overlayables.root.appendChild("overlayable") {
            setAttribute("name", THEME_COLOR_OVERLAYABLE_NAME)
            appendChild("policy") {
                setAttribute("type", "public")
                colorNames.forEach { name ->
                    appendChild("item") {
                        setAttribute("type", "color")
                        setAttribute("name", name)
                    }
                }
            }
        }
    }
}

/**
 * The color of every theme the extension can ask for, mapped to the index it asks with.
 * The color variants and the splash screen themes are both generated from this.
 *
 * @param appDefaultColor Color of the theme of the app itself, or null to leave it out
 *                        because it keeps the color the app declares.
 */
private fun themeColors(
    indexOffset: Int,
    colors: List<ThemeColor>,
    lLevels: FloatArray,
    appDefaultColor: String? = null
): Map<Int, String> = buildMap {
    colors.forEachIndexed { index, themeColor ->
        // A color the user picks is not known while patching, and the palette below is used
        // for it instead.
        val color = themeColor.color ?: if (index == 0) appDefaultColor else null

        // The configuration value of a theme is its index plus one,
        // and the extension uses the same numbering.
        if (color != null) {
            put(indexOffset + index + 1, color)
        }
    }

    for (index in 0 until 256) {
        put(indexOffset + PALETTE_INDEX_OFFSET + index, paletteColor(lLevels, index))
    }
}

/**
 * @param aliasAlphas The alpha channel of each alias color.
 */
private fun addColorVariants(
    indexOffset: Int,
    colors: List<ThemeColor>,
    lLevels: FloatArray,
    aliasAlphas: Map<String, Int>,
    originalColors: Map<String, String>,
    isDark: Boolean
) {
    // The app default is the only color that keeps the colors the app declares,
    // so it is the only variant that has to undo the alias.
    val appDefaultColors = LinkedHashMap(originalColors)

    // The alias itself is what Morphe draws its own dialogs and settings with, and no name
    // of the app resolves to it here, so it needs the color of the app of its own.
    val appColor = if (isDark) appThemeColorDark else appThemeColorLight
    if (appColor != null) {
        aliasAlphas.forEach { (name, alpha) ->
            appDefaultColors[name] = applyAlpha(appColor, alpha)
        }
    }

    writeColorVariant(indexOffset + 1, appDefaultColors, isDark)

    themeColors(indexOffset, colors, lLevels).forEach { (index, color) ->
        val mappedColors = aliasAlphas.mapValues { (_, alpha) -> applyAlpha(color, alpha) }
        writeColorVariant(index, mappedColors, isDark)
    }
}

/**
 * Gives every theme color of the app the value of a single color, which the generated
 * variants then declare instead of every name.
 *
 * The app keeps resolving the names it always did, including the ones its own code reads by id,
 * because only the value of a name is replaced and not the name itself.
 *
 * @param colorFiles             All color resource files.
 * @param declaredColors         The names and values of every color the app declares.
 * @param includeLightColor      If the light theme has its own theme color.
 * @return The alpha channel of each alias color.
 */
private fun addColorAliases(
    colorFiles: List<String>,
    styleFiles: List<String>,
    declaredColors: Map<String, String>,
    styleColorNamesDark: Map<String, Set<String>>,
    styleColorNamesLight: Map<String, Set<String>>,
    includeLightColor: Boolean
): Map<String, Int> {
    val aliasAlphas = LinkedHashMap<String, Int>()

    fun colorAlias(aliasBaseName: String, value: String): String {
        val alpha = parseAlpha(resolveColorValue(value, declaredColors))
        val colorAlias = if (alpha == 0xFF) {
            aliasBaseName
        } else {
            "${aliasBaseName}_opacity_${"%02X".format(alpha)}"
        }

        aliasAlphas[colorAlias] = alpha
        return "@color/$colorAlias"
    }

    transformThemeColors(
        colorFiles, styleFiles, styleColorNamesDark, styleColorNamesLight, includeLightColor
    ) { isDark, value ->
        colorAlias(if (isDark) THEME_COLOR_DARK else THEME_COLOR_LIGHT, value)
    }

    // Without a variant the alias resolves to the color of the unpatched app, which is
    // what the system draws the splash screen of the app default with.
    resourceXml("res/values/colors.xml", copy = false).use { colors ->
        aliasAlphas.forEach { (name, alpha) ->
            // The color is the unpatched color of the app.
            val originalColor = if (isDarkThemeColorAlias(name)) {
                DEFAULT_THEME_COLOR_DARK
            } else {
                DEFAULT_THEME_COLOR_LIGHT
            }
            colors.root.appendChild("color") {
                setAttribute("name", name)
                text = applyAlpha(originalColor, alpha)
            }
        }
    }

    return aliasAlphas
}

/**
 * Adds a color resource for every style item and color state list of the text colors.
 *
 * @return Each color resource of text of the dark and of the light theme that this app version has, and its alpha.
 */
private fun addTextColors(
    styleFiles: List<String>,
    declaredColors: Map<String, String>,
    textColors: ThemeTextColors
): Pair<Map<String, Int>, Map<String, Int>> {
    val itemColors = LinkedHashMap<String, String>()
    val darkAlphas = LinkedHashMap<String, Int>()
    val lightAlphas = LinkedHashMap<String, Int>()
    textColors.darkColors.forEach { name ->
        declaredColors[name]?.let { darkAlphas[name] = textAlpha(resolveColorValue(it, declaredColors), true) }
    }
    val styleNames = textColors.darkStyleItems.keys + textColors.lightStyleItems.keys
    styleFiles.forEach { path ->
        resourceXml(path).use { styles ->
            styles.transformStyleItems(styleNames) { styleName, itemName, value ->
                val dark = itemName in textColors.darkStyleItems[styleName].orEmpty()
                if (!dark && itemName !in textColors.lightStyleItems[styleName].orEmpty()) {
                    return@transformStyleItems null
                }
                // Styles can give one item different colors, so each style gets a color of its own.
                val name = TEXT_COLOR_NAME_PREFIX + "${styleName}_$itemName".replace('.', '_').lowercase()
                itemColors[name] = value
                (if (dark) darkAlphas else lightAlphas)[name] =
                    textAlpha(resolveColorValue(value, declaredColors), dark)
                "@color/$name"
            }
        }
    }
    textColors.darkColorStateLists.forEach { listName ->
        resourceXmlOrNull("res/color/$listName.xml")?.use { list ->
            val item = list.elements("item").firstOrNull { item ->
                item.attributeNames.none { it.startsWith("android:state_") }
            } ?: return@use
            val value = item.attribute("android:color") ?: return@use
            val name = TEXT_COLOR_NAME_PREFIX + listName
            itemColors[name] = value
            darkAlphas[name] = textAlpha(resolveColorValue(value, declaredColors), true)
            item.setAttribute("android:color", "@color/$name")
        }
    }

    if (itemColors.isNotEmpty()) {
        resourceXml("res/values/colors.xml", copy = false).use { colors ->
            itemColors.forEach { (name, value) ->
                colors.root.appendChild("color") {
                    setAttribute("name", name)
                    text = value
                }
            }
        }
    }

    return darkAlphas to lightAlphas
}

/**
 * Each name and its hexadecimal alpha separated by a colon, the names separated by a comma.
 */
private fun Map<String, Int>.encodeAlphas() =
    entries.joinToString(",") { (name, alpha) -> "$name:${"%02X".format(alpha)}" }

/**
 * The alpha that gives the text color the weight of a text color of the app. Secondary text is a gray or a
 * translucent one, and either is the text color dimmed by the same amount: a darker white on the dark theme,
 * and a lighter black on the light theme.
 */
private fun textAlpha(color: String, dark: Boolean): Int {
    if (!color.startsWith("#")) return 0xFF
    val hex = color.substring(1)
    if (hex.length != 6 && hex.length != 8) return 0xFF
    val channels = hex.takeLast(6).chunked(2).map { it.toInt(16) }
    val weight = if (dark) channels.max() else 0xFF - channels.min()
    return parseAlpha(color) * weight / 0xFF
}

/**
 * Transforms the value of the colors of a colors file that have one of the names. The colors are
 * looked up by name, which is a lot faster than reading every color of the app.
 */
private fun ResourceXml.transformColors(names: Collection<String>, transform: (value: String) -> String) {
    names.forEach { name ->
        val color = resourceOrNull(name) ?: return@forEach
        val value = transform(color.text)
        if (value != color.text) color.text = value
    }
}

/**
 * Transforms the value of the items of the styles of a styles file that have one of the names. The styles
 * are looked up by name, which is a lot faster than reading every style of the app.
 *
 * @param transform Returns the new value of an item, or null to keep it.
 */
private fun ResourceXml.transformStyleItems(
    styleNames: Set<String>,
    transform: (styleName: String, itemName: String, value: String) -> String?
) {
    styleNames.forEach { styleName ->
        val style = resourceOrNull(styleName) ?: return@forEach
        style.children("item").forEach { item ->
            val itemName = item.attribute("name") ?: return@forEach
            val value = transform(styleName, itemName, item.text) ?: return@forEach
            if (value != item.text) item.text = value
        }
    }
}

private fun isDarkThemeColorAlias(aliasName: String) =
    aliasName.startsWith(THEME_COLOR_DARK)

/**
 * @param color #AARRGGBB, #RRGGBB, or an Android color resource reference.
 * @return The alpha channel of the color (0-255).
 */
private fun parseAlpha(color: String): Int {
    if (color.startsWith("#")) {
        val hex = color.substring(1)
        if (hex.length == 8) {
            return hex.substring(0, 2).toInt(16)
        }
    }
    return 0xFF
}

/**
 * Combines a color with an alpha channel.
 */
private fun applyAlpha(color: String, alpha: Int): String {
    if (alpha == 0xFF || !color.startsWith("#")) {
        return color
    }

    val hex = color.substring(1)
    return "#%02X%s".format(alpha, if (hex.length == 8) hex.substring(2) else hex)
}

/**
 * The color of a value of the 8 bit palette, which the extension picks the index of.
 */
private fun paletteColor(lLevels: FloatArray, index: Int): String {
    val l = lLevels[(index shr 5) and 0x7].toDouble()
    val c = PALETTE_C_LEVELS[(index shr 3) and 0x3].toDouble()
    val h = PALETTE_H_LEVELS[index and 0x7].toDouble()

    val hRad = h * (PI / 180.0)
    val a = c * cos(hRad)
    val b = c * sin(hRad)

    val lOklab = l + 0.3963377774 * a + 0.2158037573 * b
    val mOklab = l - 0.1055613458 * a - 0.0638541728 * b
    val sOklab = l - 0.0894841775 * a - 1.2914855480 * b

    val lCubed = lOklab * lOklab * lOklab
    val mCubed = mOklab * mOklab * mOklab
    val sCubed = sOklab * sOklab * sOklab

    var rRgb = +4.0767416621 * lCubed - 3.3077115913 * mCubed + 0.2309699292 * sCubed
    var gRgb = -1.2684380046 * lCubed + 2.6097574011 * mCubed - 0.3413193965 * sCubed
    var bRgb = -0.0041960863 * lCubed - 0.7034186147 * mCubed + 1.7076127010 * sCubed

    // Clamping and sRGB gamma correction
    fun delinearizeSrgb(v: Double): Double {
        return if (v > 0.0031308) {
            1.055 * v.pow(1.0 / 2.4) - 0.055
        } else {
            12.92 * v
        }
    }

    rRgb = delinearizeSrgb(rRgb)
    gRgb = delinearizeSrgb(gRgb)
    bRgb = delinearizeSrgb(bRgb)

    fun toColorInt(v: Double) = (v.toFloat().coerceIn(0f, 1f) * 255).toInt()

    val ri = toColorInt(rRgb)
    val gi = toColorInt(gRgb)
    val bi = toColorInt(bRgb)

    return "#%02X%02X%02X".format(ri, gi, bi)
}

private fun writeColorVariant(
    index: Int,
    colors: Map<String, String>,
    isDark: Boolean
) {
    // The mobile code of a variant is never one a device can have, so the resource system uses
    // a variant only when the app asks for it. The extension uses the same encoding.
    val code = UNREACHABLE_MOBILE_CODE +
            (index - if (isDark) THEME_INDEX_OFFSET_DARK else THEME_INDEX_OFFSET_LIGHT)
    val qualifier = if (isDark) "mcc$code" else "mnc$code"

    // A configuration of its own, which the app does not have.
    resourceXml("res/values-$qualifier/colors.xml", copy = false).use { variant ->
        colors.forEach { (name, color) ->
            variant.root.appendChild("color") {
                setAttribute("name", name)
                text = color
            }
        }
    }
}
