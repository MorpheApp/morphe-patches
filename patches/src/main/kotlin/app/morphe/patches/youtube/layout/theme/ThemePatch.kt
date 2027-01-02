/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 * https://github.com/MorpheApp/morphe-patches/pull/3684
 * https://github.com/MorpheApp/morphe-patches/pull/4109
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.xml.ResourceXml
import app.morphe.patches.shared.layout.theme.STYLE_DEFAULT_COLOR_NAMES_DARK
import app.morphe.patches.shared.layout.theme.STYLE_DEFAULT_COLOR_NAMES_LIGHT
import app.morphe.patches.shared.layout.theme.THEME_COLOR_EXTENSION_CLASS
import app.morphe.patches.shared.layout.theme.THEME_DEFAULT_COLOR_NAMES_DARK
import app.morphe.patches.shared.layout.theme.THEME_DEFAULT_COLOR_NAMES_LIGHT
import app.morphe.patches.shared.layout.theme.ThemeTextColors
import app.morphe.patches.shared.layout.theme.baseThemePatch
import app.morphe.patches.shared.layout.theme.baseThemeResourcePatch
import app.morphe.patches.shared.layout.theme.hookValueColors
import app.morphe.patches.shared.layout.theme.lithoDrawableColorHook
import app.morphe.patches.shared.layout.theme.lithoDrawableDrawHook
import app.morphe.patches.shared.layout.theme.patchedThemeColorDark
import app.morphe.patches.shared.layout.theme.patchedThemeColorLight
import app.morphe.patches.shared.layout.theme.themeColorsPreference
import app.morphe.patches.shared.layout.theme.usePatchedThemeColor
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.layout.seekbar.seekbarColorPatch
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextBackgroundColor
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextImageDraw
import app.morphe.patches.youtube.misc.litho.rendernext.overrideRenderNextBackgroundColor
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.navigation.addBottomBarContainerHook
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_06_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_08_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_41_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.LayoutConstructorFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/theme/ThemePatch;"

private const val SECONDARY_TEXT_ITEM = "yt_sys_color_baseline_text_secondary"

/** The background of the light theme, and also the white the app draws over a video. */
private const val STATIC_WHITE_COLOR_NAME = "yt_white1"

/** The attributes of the second use, which have to stay white to be readable. */
private val STATIC_WHITE_ATTRIBUTE_NAMES = setOf(
    "ytStaticWhite",
    "ytOverlayIconActiveOther"
)

/** Value of 'android.R.color.white'. A public id of the framework never changes. */
private const val ANDROID_WHITE_COLOR_ID = 0x106000B

private val youTubeColorNamesDark = {
    THEME_DEFAULT_COLOR_NAMES_DARK + if (is_21_06_or_greater)
        setOf(
//            "yt_ref_color_constants_default_baseline_black_black0",
//            "yt_ref_color_constants_default_baseline_black_black2",
            "yt_ref_color_constants_default_baseline_black_black3",
//            "yt_ref_color_constants_default_baseline_black_black4",
            "yt_ref_color_constants_cooler_baseline_black_black3",
            "yt_sys_color_baseline_dark_menu_background",
            "yt_sys_color_baseline_dark_static_black",
            "yt_sys_color_baseline_dark_raised_background",
            "yt_sys_color_baseline_dark_base_background",
            "yt_sys_color_baseline_light_inverted_background",
            "yt_sys_color_baseline_light_static_black",
            // 21.43+ names of 'black3', 'black1' and the menu background.
            "yt_ref_color_constants_default_grey5",
            "yt_sys_color_baseline_dark_default_menu_background",
            // The mainstage color theme of 21.43+, which the app applies over the default one.
            "yt_ref_color_constants_colors_mainstage_grey5",
            "yt_ref_color_constants_colors_mainstage_grey20",
            "yt_ref_color_constants_colors_mainstage_grey25"
        ) else emptySet()
}

private val youTubeColorNamesLight = {
    THEME_DEFAULT_COLOR_NAMES_LIGHT + if (is_21_06_or_greater) {
        setOf(
            "yt_sys_color_baseline_light_base_background",
            "yt_sys_color_baseline_light_raised_background",

//            "yt_ref_color_constants_baseline_white_white0",
//            "yt_ref_color_constants_baseline_white_white1", // Light mode background for many places.
//            "yt_ref_color_constants_baseline_white_white2",
//            "yt_ref_color_constants_baseline_white_white3",
//            "yt_ref_color_constants_baseline_white_white4",
//            "yt_ref_color_constants_default_baseline_white_white2",
//            "yt_ref_color_constants_default_baseline_white_white4",
            "yt_ref_color_constants_default_baseline_white_white3",
            // 21.43+ name of 'white3'.
            "yt_ref_color_constants_default_grey95",
            "yt_ref_color_constants_cooler_baseline_white_white3",

            "yt_sys_color_baseline_light_menu_background",
            // 21.43+ name of the menu background.
            "yt_sys_color_baseline_light_default_menu_background",
//            "yt_sys_color_baseline_light_static_white",
//            "yt_sys_color_baseline_light_static_white_background",
//            "yt_sys_color_baseline_dark_inverted_background",
//            "yt_sys_color_baseline_dark_static_white",
//            "yt_sys_color_baseline_dark_static_brand_white",
//            "yt_sys_color_baseline_dark_static_white_background",
//            "yt_sys_color_baseline_dark_wordmark_text",
//            "yt_sys_color_baseline_light_static_brand_white",

//            "yt_sys_color_baseline_dark_wordmark_text",
//            "yt_sys_color_baseline_light_overlay_solid_wash",
//            "yt_sys_color_baseline_light_overlay_text_primary",
//            "yt_sys_color_baseline_light_overlay_touch_response",
//            "yt_sys_color_baseline_light_touch_response_inverse",
//            "yt_sys_color_baseline_mobile_light_default_default_text_primary_inverse",
//            "yt_sys_color_baseline_dark_overlay_solid_wash",
//            "yt_sys_color_baseline_dark_overlay_text_primary",
//            "yt_sys_color_baseline_dark_status_bar",
        )
    } else {
        emptySet()
    }
}

private val youTubeStyleNamesDark = {
    STYLE_DEFAULT_COLOR_NAMES_DARK + if (is_21_35_or_greater) {
        mapOf(
            // The base and raised backgrounds are already covered by the colors they resolve to,
            // but the menu background resolves to a color that is used elsewhere as well.
            "yt.sys.color.baseline.dark" to setOf(
                "yt_sys_color_baseline_menu_background"
            ),
            // The carbon color theme has an overlay of its own with colors of its own.
            "yt.sys.color.baseline.dark.cooler" to setOf(
                "yt_sys_color_baseline_base_background",
                "yt_sys_color_baseline_menu_background",
                "yt_sys_color_baseline_raised_background"
            )
        )
    } else {
        emptyMap()
    }
}

private val youTubeStyleNamesLight = {
    STYLE_DEFAULT_COLOR_NAMES_LIGHT + if (is_21_35_or_greater) {
        mapOf(
            "yt.sys.color.baseline" to setOf(
                "yt_sys_color_baseline_static_white_background",
                "yt_sys_color_baseline_base_background",
                "yt_sys_color_baseline_menu_background",
                "yt_sys_color_baseline_raised_background",
                // Recolors the settings UI switches, but also incorrectly recolors the player seekbar time.
//                "yt_sys_color_baseline_static_brand_white",
            )
        )
    } else {
        emptyMap()
    }
}

private const val LAUNCHER_THEME_NAME = "Theme.YouTube.Home"
private const val LAUNCHER_THEME_PARENT = "@style/Base.V27.Theme.YouTube.Home"
private const val LIGHT_STATUS_BAR_ITEM_NAME = "android:windowLightStatusBar"

/** A values directory of the default configuration or of an Android version. */
private val VALUES_DIRECTORY_REGEX = Regex("""values(-v\d+)?""")

/**
 * Sets a light status bar in the launcher theme, and declares the theme if missing.
 */
private fun ResourceXml.setLauncherThemeLightStatusBar() {
    val theme = resourceOrNull(LAUNCHER_THEME_NAME) ?: root.appendChild("style") {
        setAttribute("name", LAUNCHER_THEME_NAME)
        setAttribute("parent", LAUNCHER_THEME_PARENT)
    }

    val item = theme.children("item").firstOrNull { it.attribute("name") == LIGHT_STATUS_BAR_ITEM_NAME }
        ?: theme.appendChild("item") { setAttribute("name", LIGHT_STATUS_BAR_ITEM_NAME) }
    item.text = "true"
}

val themePatch = baseThemePatch(
    extensionClassDescriptor = EXTENSION_CLASS,
    includeLightColor = true,
    useModernLithoColorHook = {
        is_21_30_or_greater
    },
    block = {
        val themeResourcePatch = patch {
        
            execute {
                fun addColorResource(
                    resourcePath: String,
                    colorName: String,
                    colorValue: String,
                ) {
                    resourceXml(resourcePath, copy = false).use { colors ->
                        colors.root.appendChild("color") {
                            setAttribute("name", colorName)
                            setAttribute("category", "color")
                            text = colorValue
                        }
                    }
                }

                // Replacing the resource repaints both of its uses, because the resource system
                // cannot tell them apart, so these attributes keep the value the app gives them.
                // The launcher theme also needs a light status bar.
                resourceXml("res/values/styles.xml").use { styles ->
                    styles.root.children("style").forEach { style ->
                        style.children("item").forEach { item ->
                            if (item.text == "@color/$STATIC_WHITE_COLOR_NAME"
                                && item.attribute("name") in STATIC_WHITE_ATTRIBUTE_NAMES
                            ) {
                                item.text = "@android:color/white"
                            }
                        }
                    }
                    styles.setLauncherThemeLightStatusBar()
                }

                // Add a dynamic background color to the colors.xml file. Without a patch option
                // this is the default value of the app setting, because the system draws the
                // splash screen before the app can select a background.
                val splashBackgroundColorKey = "morphe_splash_background_color"
                addColorResource(
                    "res/values/colors.xml",
                    splashBackgroundColorKey,
                    patchedThemeColorLight
                )
                addColorResource(
                    "res/values-night/colors.xml",
                    splashBackgroundColorKey,
                    patchedThemeColorDark
                )

                // Edit splash screen files and change the background color.
                val launchScreenName = if (is_21_45_or_greater) {
                    "quantum_launchscreen_youtube_2024_q4"
                } else {
                    "quantum_launchscreen_youtube"
                }
                arrayOf(
                    "res/drawable/$launchScreenName.xml",
                    "res/drawable-sw600dp/$launchScreenName.xml",
                ).forEach editSplashScreen@{ resourceFileName ->
                    resourceXml(resourceFileName).use { drawable ->
                        drawable.elements("layer-list").first().children.forEach { node ->
                            if (node.hasAttribute("android:drawable")) {
                                node.setAttribute("android:drawable", "@color/$splashBackgroundColorKey")
                                return@editSplashScreen
                            }
                        }

                        throw PatchException("Failed to modify launch screen")
                    }
                }

                // Fix the splash screen dark mode background color.
                // In 19.32+ the dark mode splash screen is white and fades to black.
                // Create a night mode specific override for the splash screen background.
                // Fix status and navigation bar showing white on some Android devices,
                // such as SDK 28 Android 10 medium tablet.
                val colorSplashBackgroundColor = "@color/$splashBackgroundColorKey"
                val nightItems = listOf(
                    "android:navigationBarColor" to colorSplashBackgroundColor,
                    "android:windowBackground" to colorSplashBackgroundColor,
                    "android:colorBackground" to colorSplashBackgroundColor,
                    "colorPrimaryDark" to colorSplashBackgroundColor,
                    "android:windowLightStatusBar" to "false",
                )

                // The night theme of each Android version has the parent the app declares for it.
                // Older app versions declare the parent for Android 8.1 and newer in values-v27
                // only, so with that parent the night theme has no parent on Android 8.0, and
                // the app crashes as the activity then has no AppCompat theme.
                listDecodableFiles("res/values*/styles.xml").forEach { stylesPath ->
                    val directory = stylesPath.removePrefix("res/").substringBefore('/')
                    if (!directory.matches(VALUES_DIRECTORY_REGEX)) return@forEach

                    // Parent of the launcher theme declared in the styles file, if the file declares it.
                    val parent = resourceXml(stylesPath).use {
                        it.resourceOrNull(LAUNCHER_THEME_NAME)?.attribute("parent")
                    } ?: return@forEach

                    val nightStylesPath = "res/${directory.replace("values", "values-night")}/styles.xml"
                    resourceXml(nightStylesPath, copy = false).use { nightStyles ->
                        nightStyles.root.appendChild("style") {
                            setAttribute("name", LAUNCHER_THEME_NAME)
                            setAttribute("parent", parent)
                            nightItems.forEach { (name, value) ->
                                appendChild("item") {
                                    setAttribute("name", name)
                                    text = value
                                }
                            }
                        }
                    }
                }

                arrayOf(
                    "res/values-v27/styles.xml",
                    "res/values-v31/styles.xml"
                ).forEach { stylesPath ->
                    resourceXmlOrNull(stylesPath)?.use { it.setLauncherThemeLightStatusBar() }
                }
            }
        }

        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            seekbarColorPatch,
            versionCheckPatch,
            // The colors of the gradients are changed only in the description panel.
            engagementPanelHookPatch,
            // RenderNext draws the fade of a description as an image of the view that draws the text.
            renderNextHookPatch,
            // The system bars of the Shorts player get the dark theme color.
            navigationBarHookPatch,
            playerTypeHookPatch,
            baseThemeResourcePatch(
                includeLightColor = true,
                colorNamesDark = youTubeColorNamesDark,
                colorNamesLight = youTubeColorNamesLight,
                styleColorNamesDark = youTubeStyleNamesDark,
                styleColorNamesLight = youTubeStyleNamesLight,
                // The primary text is the background of the other theme, but the secondary text is a gray of its own.
                textColors = ThemeTextColors(
                    darkStyleItems = mapOf(
                        "yt.sys.color.baseline.dark" to setOf(SECONDARY_TEXT_ITEM),
                        "yt.sys.color.baseline.dark.colors.mainstage" to setOf(SECONDARY_TEXT_ITEM)
                    ),
                    lightStyleItems = mapOf(
                        "yt.sys.color.baseline" to setOf(SECONDARY_TEXT_ITEM),
                        "yt.sys.color.baseline.colors.mainstage" to setOf(SECONDARY_TEXT_ITEM)
                    ),
                    // The summaries of the settings in the dark theme, which do not use the palette.
                    darkColorStateLists = setOf("settings_secondary_text_dark")
                ),
                // The theme of the launcher activity, which the system draws the splash with.
                splashScreenThemeParent = "@style/Theme.YouTube.Home"
            ),
            themeResourcePatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },

    executeBlock = {
        // The feed video cards have the same color as backgrounds that are themed.
        lithoDrawableColorHook("$EXTENSION_CLASS->getFeedCardColor(Landroid/graphics/drawable/Drawable;I)I")
        lithoDrawableDrawHook("$EXTENSION_CLASS->onBackgroundDraw(Landroid/graphics/drawable/Drawable;)Z")

        // RenderNext draws the same backgrounds without a drawable.
        hookRenderNextBackgroundColor("$EXTENSION_CLASS->getRenderNextFeedCardColor(Ljava/lang/Object;I)I")
        overrideRenderNextBackgroundColor("$EXTENSION_CLASS->getValue(I)I")

        // The colors of the linear gradients of Elements components are values the server gives, and they are not
        // passed through the color hook of the other Litho components. A gradient that fades into the background,
        // such as the fade at the end of the collapsed description, is composited as an eraser instead.
        ElementsLinearGradientConstructorFingerprint.matchAll().forEach { constructor ->
            constructor.method.apply {
                addInstructions(
                    0,
                    """
                        invoke-static { p4 }, $EXTENSION_CLASS->getGradientColors([I)[I
                        move-result-object p4
                    """
                )

                addInstruction(
                    indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                    "invoke-static { p0, p1, p2, p3, p4 }, $EXTENSION_CLASS->setGradientColors(" +
                            "Ljava/lang/Object;FLandroid/graphics/PointF;Landroid/graphics/PointF;[I)V"
                )
            }

            // The image drawable that draws the gradient over its image.
            Fingerprint(
                returnType = "V",
                parameters = listOf("Landroid/graphics/Canvas;"),
                filters = listOf(
                    fieldAccess(
                        opcode = Opcode.IGET_OBJECT,
                        definingClass = "this",
                        type = constructor.classDef.type
                    )
                )
            ).let {
                val gradientField = it.instructionMatches.first().getFieldAccessed()
                val shaderField = constructor.classDef.instanceFields.single { field ->
                    field.type == "Landroid/graphics/LinearGradient;"
                }

                // A gradient whose colors changed is made again from its colors, as when the bounds change.
                // Newer versions keep the shader if the bounds are the same, so the shader is removed first.
                it.method.addInstructions(
                    0,
                    """
                        iget-object t0, p0, $gradientField
                        invoke-static { p0, t0 }, $EXTENSION_CLASS->onGradientDraw(Landroid/graphics/drawable/Drawable;Ljava/lang/Object;)Z
                        move-result t1
                        if-eqz t1, :draw
                        const/4 t1, 0x0
                        iput-object t1, t0, $shaderField
                        invoke-virtual { p0 }, Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;
                        move-result-object t0
                        invoke-virtual { p0, t0 }, Landroid/graphics/drawable/Drawable;->onBoundsChange(Landroid/graphics/Rect;)V
                        :draw
                        nop
                    """
                )
            }
        }

        // RenderNext draws the fade at the end of the collapsed description as an image of the view that
        // draws the text, so it is composited as an eraser when it is drawn.
        hookRenderNextImageDraw("$EXTENSION_CLASS->drawRenderNextImage(Ljava/lang/Object;Landroid/graphics/Canvas;)Z")

        // The view below the ambient mode image is always black, and 21.47+ shows it behind the whole watch page.
        // The extension also screens the ambient mode image and its scrim, which fade to black, with the same color.
        CinematicBackgroundPropertyFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val instruction = getInstruction<FiveRegisterInstruction>(index)
                val containerRegister = instruction.registerC
                val colorRegister = instruction.registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$containerRegister, v$colorRegister }, $EXTENSION_CLASS->getCinematicBackgroundColor(Landroid/widget/FrameLayout;I)I
                        move-result v$colorRegister
                    """
                )
            }
        }

        // The white filter of the Cast button of the player is set on the state all copies of the icon share, and a
        // filter wins over a tint, so the Cast icons of the menus ignored the text color. Give the button its own state.
        if (is_20_51_or_greater) {
            PlayerCastButtonFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index
                    val drawableRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                    addInstructions(
                        index,
                        """
                            invoke-virtual { v$drawableRegister }, Landroid/graphics/drawable/Drawable;->mutate()Landroid/graphics/drawable/Drawable;
                            move-result-object v$drawableRegister
                        """
                    )
                }
            }
        }

        // The Shorts player is always dark, so its system bars get the dark theme color with any app theme.
        // Before the other hooks of the navigation bar, so the glass navigation bar gets the color as well.
        addBottomBarContainerHook(
            descriptor = "$EXTENSION_CLASS->setShortsSystemBarsColor(Landroid/view/View;)V",
            highPriority = true
        )

        PreferenceScreen.APPEARANCE.addPreferences(
            themeColorsPreference(),
            SwitchPreference("morphe_gradient_loading_screen", summary = true)
        )

        val preferences = mutableSetOf(
            SwitchPreference("morphe_seekbar_custom_color"),
            ListPreference("morphe_seekbar_color_preset"),
            TextPreference(
                "morphe_seekbar_custom_color_primary",
                tag = "app.morphe.extension.shared.settings.preference.ColorPickerPreference",
                inputType = InputType.TEXT_CAP_CHARACTERS
            ),
            TextPreference(
                "morphe_seekbar_custom_color_accent",
                tag = "app.morphe.extension.shared.settings.preference.ColorPickerPreference",
                inputType = InputType.TEXT_CAP_CHARACTERS
            )
        )

        PreferenceScreen.SEEKBAR.addPreferences(
            noTitleUnsortedPreferenceCategory(preferences)
        )

        // Splash screen is drawn by the system with the theme of the launcher activity, so
        // the activity is handed over as soon as it exists. A patched theme color is
        // already a part of that theme, and no theme is generated to hand over.
        if (!usePatchedThemeColor) {
            MainActivityOnCreateFingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, $THEME_COLOR_EXTENSION_CLASS" +
                        "->setSplashScreenTheme(Landroid/app/Activity;)V"
            )
        }

        // Color of the new content indicator of the pivot bar, which is red in the app and does
        // not go with a Material You color.
        // The notification button of the top bar has an indicator of its own, which is created
        // by a different class than the one of the pivot bar.
        listOf(PivotBarNewContentDotFingerprint, TopBarNewContentCountFingerprint).forEach {
            it.method.apply {
                // Both the dot and the count of the indicator. The last match is hooked first,
                // so the index of the other one is still valid.

                arrayOf(
                    it.instructionMatches.last().index,
                    it.instructionMatches[2].index
                ).forEach { checkCastIndex ->
                    val stubRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

                    addInstruction(
                        checkCastIndex + 1,
                        "invoke-static { v$stubRegister }, $THEME_COLOR_EXTENSION_CLASS" +
                                "->onNewContentIndicator(Landroid/view/ViewStub;)V"
                    )
                }
            }
        }

        // The light theme colors other than white are below that luminance, so the status bar showed
        // white icons on them (https://github.com/MorpheApp/morphe-patches/issues/1023).
        // The newer app code that colors the status bar like the top bar uses 0.5, as is done here.
        StatusBarDarkIconsFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[2].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                replaceInstruction(index, "const-wide v$register, 0x3fe0000000000000L")
            }
        }

        hookValueColors()

        // The player previous and next buttons read the same color as a value and not through
        // an attribute, so the id itself is swapped. A disabled one carries a gray of its own.
        if (is_20_31_or_greater) {
            LayoutConstructorFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(
                    resourceLiteral(ResourceType.COLOR, STATIC_WHITE_COLOR_NAME)
                ).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    replaceInstruction(index, "const v$register, $ANDROID_WHITE_COLOR_ID")
                }
            }
        }

        UseGradientLoadingScreenFingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->gradientLoadingScreenEnabled(Z)Z"
            )
        }

        if (is_21_08_or_greater && !is_21_35_or_greater) {
            CarbonColorThemeFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    false
                )
            }
        }

        // The color the server sends for a page is neither a color resource nor a Litho color, and it replaces
        // the color of the theme. Without it, the page shows the base background of the theme.
        // With the color of the app itself, or a white light theme, the page keeps the color of the server.
        if (is_21_44_or_greater) {
            PageServerBackgroundColorFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->usePageServerBackgroundColor(Z)Z"
                )
            }
        }

        // A transparent top bar and tabs bar of a channel page show the previous page through them
        // while the channel page slides in over it. They keep the background of the theme instead.
        // The transparent top bar itself is kept, as the gradient at the top of the 'You' tab goes on below it.
        // With Interface ambient colors (Ambient mode patch) a glowing feed page keeps them
        // transparent, so the glow goes on below them.
        if (is_21_35_or_greater) {
            val transparentTopBar = "$EXTENSION_CLASS->useTransparentTopBar(Z)Z"
            // The header of a page, such as the one of a channel, gets the background of the theme
            // only while the page transition flag is off.
            PageTransitionTopBarBackgroundFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
                insertLiteralOverride(index, "$EXTENSION_CLASS->usePageTransitionTopBarBackground(Z)Z")
            }
            if (is_21_41_or_greater) {
                ChannelHeaderBelowTopBarFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
                    insertLiteralOverride(index, transparentTopBar)
                }
            }

            // The tabs bar covers the gradient that a channel page has in its own colors,
            // so it gets the colors of the page behind it. The flags above stay as they are.
            TabsBarBackgroundColorFingerprint.let {
                val index = it.instructionMatches.last().index
                val tabsBarRegister = it.method.getInstruction<FiveRegisterInstruction>(index).registerC

                it.method.addInstruction(
                    index + 1,
                    "invoke-static { v$tabsBarRegister }, " +
                            "$EXTENSION_CLASS->setTabsBarPageBackground(Landroid/view/View;)V"
                )
            }

            // The tabs bar of a page is left without a background while the transparent top bar is on.
            if (is_21_39_or_greater) {
                TabsBarTransparentTopBarFeatureFlagFingerprint.clearMatch()
                TabsBarTransparentTopBarFeatureFlagFingerprint.let {
                    val flagIndex = it.instructionMatches[1].index
                    val maskIndex = it.instructionMatches[2].index
                    val orIndex = it.instructionMatches[3].index

                    val maskRegister = it.method.getInstruction<OneRegisterInstruction>(maskIndex).registerA
                    val orInstruction = it.method.getInstruction<TwoRegisterInstruction>(orIndex)
                    val colorRegister = if (orInstruction.registerA == maskRegister) {
                        orInstruction.registerB
                    } else {
                        orInstruction.registerA
                    }

                    // A transparent background color (0) falls through to `color | 0xFF000000` (opaque black)
                    // when the flags above are forced off, so replace it with the theme background color.
                    it.method.addInstructions(
                        orIndex,
                        """
                            invoke-static { v$colorRegister }, $EXTENSION_CLASS->getTabsBarColor(I)I
                            move-result v$colorRegister
                        """
                    )
                    it.method.insertLiteralOverride(flagIndex, transparentTopBar)
                }
            }
        }

        // https://github.com/MorpheApp/morphe-patches/issues/5922
        // The channel flag above also turns off the frosted top bar. With this flag, the status bar of a page
        // without a header, such as the home feed, is then dimmed with translucent black over the top bar.
        // The status bar follows the top bar on every page instead, as in older targets.
        if (is_21_44_or_greater) {
            StatusBarScrollColorOnlyWithHeaderFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(it.instructionMatches.first().index, false)
            }
        }

        // Popup background of drop-down menus (Spinners) falls back to the Android OS
        // default, which remains gray and does not go with a custom theme color.
        SpinnerThemeHookFingerprint.matchAll().forEach { match ->
            val checkCastIndex = match.instructionMatches.last().index
            val spinnerRegister = match.method.getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

            match.method.addInstruction(
                checkCastIndex + 1,
                "invoke-static { v$spinnerRegister }, " +
                        "$EXTENSION_CLASS->overrideSpinnerPopupBackground(Landroid/view/View;)V"
            )
        }
    }
)
