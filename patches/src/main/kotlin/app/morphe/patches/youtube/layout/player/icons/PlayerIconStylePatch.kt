/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3287
 * https://github.com/MorpheApp/morphe-patches/pull/3451
 * https://github.com/MorpheApp/morphe-patches/pull/6157
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.player.icons

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.decode
import app.morphe.patcher.patch.deleteResource
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.readXml
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.filePathOption
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.util.resource.copyXmlResource
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playservice.is_20_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversed
import app.morphe.util.fiveRegisters
import app.morphe.util.inputStreamFromBundledResource
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.io.File
import java.util.logging.Logger
import java.util.zip.ZipFile

// A style does not have to cover every icon, so its variants are copied only when bundled.
// Player button patches do not depend on playerIconStylePatch, the styles are only added when it is included.
private val iconStyleSuffixes = listOf(
    "_fluent",
    "_phosphor", "_phosphor_light", "_phosphor_fill", "_phosphor_duotone",
    "_ionicons",
    "_sharp"
)

private fun iconStyleVariants(resourceDirectory: String, baseNames: Array<out String>) =
    baseNames.flatMap { baseName -> iconStyleSuffixes.map { suffix -> "$baseName$suffix.xml" } }
        .filter { file ->
            inputStreamFromBundledResource(resourceDirectory, "drawable/$file")?.use { true } ?: false
        }

private val logger = Logger.getLogger(Patch::class.java.name)

/**
 * User provided icons of the Custom style, by the base name of the icon each one replaces.
 * Only the icons of the included patches are copied, so the file can have more than those.
 */
internal class CustomIcons(path: String) {
    private class Icon(val bytes: ByteArray, val png: Boolean)

    private val icons: Map<String, Icon>
    private val copied = mutableSetOf<String>()

    init {
        val source = File(path.trim())
        if (!source.exists()) throw PatchException("Custom icons file not found: ${source.absolutePath}")

        // Archives made on macOS carry a "._" metadata file next to every file.
        fun isIcon(name: String) = (name.endsWith(".xml") || name.endsWith(".png")) && !name.startsWith("._")

        // A folder works too, which is easier than a zip file when patching with the CLI.
        val files: List<Pair<String, ByteArray>> = if (source.isDirectory) {
            source.walk().filter { it.isFile && isIcon(it.name) }.map { it.name to it.readBytes() }.toList()
        } else {
            ZipFile(source).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && isIcon(it.name.substringAfterLast('/')) }
                    .map { entry ->
                        entry.name.substringAfterLast('/') to zip.getInputStream(entry).use { it.readBytes() }
                    }.toList()
            }
        }

        icons = files.groupBy { (name, _) -> name.substringBeforeLast('.') }.mapValues { (baseName, found) ->
            // Two files for one icon, either in both formats or in two folders, leave it unclear which one to use.
            if (found.size > 1) {
                throw PatchException("Custom icon $baseName is in the file more than once: ${found.joinToString { it.first }}")
            }
            val (name, bytes) = found.single()
            val png = name.endsWith(".png")
            if (png) validatePng(name, bytes) else validateVector(name, bytes)
            Icon(bytes, png)
        }

        if (icons.isEmpty()) throw PatchException("No icons found in: ${source.absolutePath}")
    }

    fun copy(baseNames: Array<out String>) {
        baseNames.forEach { baseName ->
            val icon = icons[baseName] ?: return@forEach
            // A bitmap of the highest density, the system scales it down for the other densities.
            val file = if (icon.png) {
                resourceFile("res/drawable-xxxhdpi/${baseName}_custom.png").also { it.parentFile.mkdirs() }
            } else {
                resourceFile("res/drawable/${baseName}_custom.xml")
            }
            file.writeBytes(icon.bytes)
            copied += baseName
        }
    }

    /**
     * Logs the icons no included patch asked for, usually a misspelled file name.
     */
    fun warnUnused() {
        val unused = icons.keys.filter { it !in copied }.sorted()
        if (unused.isNotEmpty()) {
            logger.warning("Custom icons not used by any included patch: ${unused.joinToString()}")
        }
    }

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        fun validatePng(name: String, bytes: ByteArray) {
            // The signature is followed by the IHDR chunk, which starts with the width and height.
            if (bytes.size < 24 || !bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) {
                throw PatchException("Custom icon $name is not a PNG image")
            }
            fun int(offset: Int) = (0 until 4).fold(0) { value, i -> (value shl 8) or (bytes[offset + i].toInt() and 0xFF) }
            val width = int(16)
            val height = int(20)
            // The buttons are square, a different shape would be squeezed.
            if (width != height) {
                throw PatchException("Custom icon $name must be square, found ${width}x$height")
            }
        }

        fun validateVector(name: String, bytes: ByteArray) {
            val root = try {
                readXml(bytes.inputStream()).use { it.root.tag }
            } catch (ex: Exception) {
                throw PatchException("Custom icon $name is not valid XML: ${ex.message}")
            }

            if (root != "vector" && root != "animated-vector") {
                throw PatchException("Custom icon $name must be a vector drawable, found <$root>")
            }
        }
    }
}

/**
 * Icons of the Custom player icon style, or null if the patch option is not set.
 */
internal var customPlayerIcons: CustomIcons? = null
    private set

// Resource directory by base name of the icons of the included patches.
// The player icon style patch copies their styles in its finalize block, once every patch has executed.
private val styledPlayerIcons = LinkedHashMap<String, String>()

/**
 * Copies the style variants and the custom icons of the given icons.
 */
internal fun copyIconStyles(
    resourceDirectory: String,
    baseNames: Array<out String>,
    customIcons: CustomIcons?,
) {
    copyResources(
        resourceDirectory,
        ResourceGroup("drawable", *iconStyleVariants(resourceDirectory, baseNames).toTypedArray())
    )
    customIcons?.copy(baseNames)
}

/**
 * Copies icons that have no bold variant, such as the swipe controls icons.
 */
internal fun copyPlayerIcons(resourceDirectory: String, vararg baseNames: String) {
    copyResources(resourceDirectory, ResourceGroup("drawable", *baseNames.map { "$it.xml" }.toTypedArray()))
    copyPlayerIconStyles(resourceDirectory, *baseNames)
}

/**
 * Copies player button icons, the base and bold icons must exist.
 */
internal fun copyPlayerButtonIcons(resourceDirectory: String, vararg baseNames: String) {
    copyResources(
        resourceDirectory,
        ResourceGroup("drawable", *baseNames.flatMap { listOf("$it.xml", "${it}_bold.xml") }.toTypedArray())
    )
    copyPlayerIconStyles(resourceDirectory, *baseNames)
}

/**
 * Adds the style variants of the icons if the player icon style patch is included.
 * Called alone for an icon the app itself provides in the thin and bold styles.
 */
internal fun copyPlayerIconStyles(resourceDirectory: String, vararg baseNames: String) {
    baseNames.forEach { styledPlayerIcons[it] = resourceDirectory }
}

/**
 * @param hasCustomIcons If the list also has the style of the icons that were added when patching.
 */
internal fun iconStylePreference(key: String, hasCustomIcons: Boolean): ListPreference {
    val entriesPrefix = if (hasCustomIcons) "${key}_custom" else key

    return ListPreference(
        key = key,
        tag = "app.morphe.extension.youtube.settings.preference.PlayerIconStyleListPreference",
        entriesKey = "${entriesPrefix}_entries",
        entryValuesKey = "${entriesPrefix}_entry_values"
    )
}

internal fun customIconsOptionDescription(example: String) = """
    Zip file with icons to use as the 'Custom' icon style.

    Each icon is named after the icon it replaces, such as '$example'.
    An icon is a vector drawable (.xml), or a white square PNG image (.png, 96x96 pixels is recommended).
    Icons missing from the file keep the 'Automatic' style.
"""

/**
 * The wrapper that takes the place of an app icon and shows the selected style instead,
 * AppPlayerIconDrawable in the extension.
 *
 * @param styleIcon Base name of the style icons.
 * @param originalIcon The app icon under its new name, which the default style shows.
 * @param shortsSize Size in dp of a Shorts icon, or null for a player icon.
 * @param likedHeart If this is the liked heart of the Shorts player, which can be filled with a picked photo.
 */
internal class AppIconWrapper(
    val styleIcon: String,
    val originalIcon: String,
    val shortsSize: Int? = null,
    val shortsMargin: Int = 0,
    val likedHeart: Boolean = false,
) {
    /**
     * @param disabled Draws the icon faded, for the disabled item of an app selector.
     * @param appIcon The app icon the wrapper keeps for the default style, instead of [originalIcon].
     */
    fun attributes(disabled: Boolean = false, appIcon: String? = null) = buildMap {
        put("class", "app.morphe.extension.youtube.videoplayer.AppPlayerIconDrawable")
        put("styleIcon", styleIcon)
        put("originalIcon", originalIcon)
        shortsSize?.let { put("shortsSize", it.toString()) }
        if (shortsMargin > 0) put("shortsMargin", shortsMargin.toString())
        if (disabled) put("disabled", "true")
        if (likedHeart) put("likedHeart", "true")
        appIcon?.let { put("android:drawable", it) }
    }

    fun xml(appIcon: String? = null): String {
        val attributes = attributes(appIcon = appIcon).entries.joinToString(" ") { (name, value) -> "$name=\"$value\"" }
        return """
            <?xml version="1.0" encoding="utf-8"?>
            <drawable xmlns:android="http://schemas.android.com/apk/res/android" $attributes />
        """.trimIndent()
    }
}

private fun fullscreenWrapper(styleIcon: String, appIcon: String) = AppIconWrapper(styleIcon, "morphe_yt_player_$appIcon")

// App icon and the wrapper that takes its place. The original is moved to the wrapper's original icon.
private val appPlayerIcons = listOf(
    "yt_outline_experimental_player_full_enter_vd_theme_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter"),
    "yt_outline_experimental_player_full_enter_alt_vd_theme_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter_alt"),
    "yt_outline_experimental_player_full_enter_portrait_vd_theme_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter_portrait"),
    "yt_outline_experimental_player_full_exit_vd_theme_24" to fullscreenWrapper("morphe_fullscreen_exit", "full_exit"),
    "yt_outline_experimental_player_full_exit_alt_vd_theme_24" to fullscreenWrapper("morphe_fullscreen_exit", "full_exit_alt"),
)

// Bitmap versions of the same icons, the bold player shows these. The wrapper falls back to the vector above.
private val appPlayerBitmapIcons = listOf(
    "yt_outline_experimental_player_full_enter_black_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter"),
    "yt_outline_experimental_player_full_enter_alt_black_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter_alt"),
    "yt_outline_experimental_player_full_enter_portrait_black_24" to fullscreenWrapper("morphe_fullscreen_enter", "full_enter_portrait"),
    "yt_outline_experimental_player_full_exit_black_24" to fullscreenWrapper("morphe_fullscreen_exit", "full_exit"),
    "yt_outline_experimental_player_full_exit_alt_black_24" to fullscreenWrapper("morphe_fullscreen_exit", "full_exit_alt"),
)

// Selectors the skip buttons show without the bold player, and the wrapper of their icons.
private val appSkipSelectors = listOf(
    "player_next" to AppIconWrapper("morphe_player_next", "quantum_ic_skip_next_white_36"),
    "player_prev" to AppIconWrapper("morphe_player_previous", "quantum_ic_skip_previous_white_36"),
)

/**
 * Replaces app icons that exist only as density specific bitmaps with wrappers.
 * A density specific bitmap wins over a default drawable, so every bitmap is removed.
 * An icon the app does not have is left out.
 *
 * @param icons The app icon names, each with its wrapper.
 * @param keepOriginals Keeps the original bitmaps under the original icon name of the wrapper.
 */
internal fun wrapAppBitmapIcons(
    icons: List<Pair<String, AppIconWrapper>>,
    keepOriginals: Boolean = false,
) {
    // Decoded together, since each decode searches every drawable of the app.
    val bitmapsByName = decode(*icons.map { (appName, _) -> "res/drawable*/$appName.*" }.toTypedArray())
        .map { path -> resourceFile(path, false) }
        .groupBy { it.name }

    icons.forEach { (appName, wrapper) ->
        val bitmaps = listOf("png", "webp").flatMap { extension -> bitmapsByName["$appName.$extension"].orEmpty() }
        if (bitmaps.isEmpty()) return@forEach

        bitmaps.forEach { bitmap ->
            val directory = bitmap.parentFile.name
            if (keepOriginals) {
                bitmap.copyTo(resourceFile("res/$directory/${wrapper.originalIcon}.${bitmap.extension}"), overwrite = true)
            }
            deleteResource("res/$directory/${bitmap.name}")
        }
        // Replaces the file without decoding it.
        resourceFile("res/drawable/$appName.xml", false).writeText(wrapper.xml())
    }
}

/**
 * Puts a wrapper around every icon of an app selector, which keeps its states.
 * The wrapper gets the app icon as android:drawable, since the icon differs per screen size.
 *
 * @param selectorPaths The paths of the selector in each configuration.
 */
private fun wrapAppSelectorIcons(selectorPaths: List<String>, wrapper: AppIconWrapper) {
    selectorPaths.forEach { path ->
        resourceXml(path).use { selector ->
            selector.elements("item").toList().forEach { item ->
                // The disabled item is a tinted <bitmap> child instead of an android:drawable attribute.
                val bitmap = item.children("bitmap").firstOrNull()
                val icon = item.attribute("android:drawable").orEmpty().ifEmpty {
                    bitmap?.attribute("android:src").orEmpty()
                }
                if (icon.isEmpty()) return@forEach

                item.removeAttribute("android:drawable")
                bitmap?.remove()
                val disabled = item.attribute("android:state_enabled") == "false"
                item.appendChild("drawable") {
                    wrapper.attributes(disabled, icon).forEach { (name, value) -> setAttribute(name, value) }
                }
            }
        }
    }
}

// Layouts with the player settings button. Decoding every layout to find them is slow.
// Newer targets have only some of them.
private val playerOverflowButtonLayouts = listOf(
    "youtube_controls_layout",
    "youtube_controls_overlay_subtitle_button",
    "youtube_cf_minimal_impact_controls_layout",
    "youtube_cf_navigation_improvement_controls_layout",
    "youtube_portrait_fullscreen_only_controls_layout",
)

private const val EXTENSION_PLAY_PAUSE_ICONS =
    "Lapp/morphe/extension/youtube/videoplayer/PlayPauseIcons;"

// The cast button, which loads the icon of each cast state itself.
private const val MDX_ENTRY_POINT_BUTTON_CLASS =
    "Lcom/google/android/libraries/youtube/mdx/mediaroute/entrypoint/MdxEntryPointButton;"

private const val EXTENSION_PLAYER_BUTTON_ICONS =
    "Lapp/morphe/extension/youtube/videoplayer/PlayerButtonIcons;"

private const val EXTENSION_PLAYER_ICON_TINT =
    "Lapp/morphe/extension/youtube/videoplayer/PlayerIconTint;"

// The extension takes an ImageView, so only calls on these classes can be redirected to it.
private val imageViewClasses = listOf(
    "Landroid/widget/ImageView;",
    TOUCH_IMAGE_VIEW_CLASS,
)

private val drawableLoaderClasses = listOf(
    "Landroid/content/res/Resources;",
    "Landroid/content/Context;",
)

/**
 * Routes the icons a class sets by resource id through the extension, which swaps in the style icon.
 * Calls with other icons keep their original behavior.
 * The white these classes color their icons with is also replaced, if the icons are tinted.
 */
private fun MutableClass.hookIconsSetFromCode() {
    methods.filter { it.implementation != null }.forEach { method ->
        method.apply {
            imageViewClasses.forEach { imageViewClass ->
                findInstructionIndicesReversed(
                    methodCall(
                        opcode = Opcode.INVOKE_VIRTUAL,
                        definingClass = imageViewClass,
                        name = "setImageResource",
                        parameters = listOf("I")
                    )
                ).forEach { index ->
                    replaceInstruction(
                        index,
                        "invoke-static { ${fiveRegisters(index)} }, " +
                                "$EXTENSION_PLAYER_BUTTON_ICONS->setImageResource(Landroid/widget/ImageView;I)V"
                    )
                }

                findInstructionIndicesReversed(
                    methodCall(
                        opcode = Opcode.INVOKE_VIRTUAL,
                        definingClass = imageViewClass,
                        name = "setColorFilter",
                        parameters = listOf("I")
                    )
                ).forEach { index ->
                    replaceInstruction(
                        index,
                        "invoke-static { ${fiveRegisters(index)} }, " +
                                "$EXTENSION_PLAYER_ICON_TINT->setColorFilter(Landroid/widget/ImageView;I)V"
                    )
                }
            }

            // Loads the icon by id to tint it before setting it. Same registers, same result type.
            drawableLoaderClasses.forEach { loaderClass ->
                findInstructionIndicesReversed(
                    methodCall(
                        opcode = Opcode.INVOKE_VIRTUAL,
                        definingClass = loaderClass,
                        name = "getDrawable",
                        parameters = listOf("I")
                    )
                ).forEach { index ->
                    replaceInstruction(
                        index,
                        "invoke-static { ${fiveRegisters(index)} }, $EXTENSION_PLAYER_BUTTON_ICONS->" +
                                "getDrawable(${loaderClass}I)Landroid/graphics/drawable/Drawable;"
                    )
                }
            }

            // A helper that loads the icon by id and adds its own effects, the style replaces its result.
            // It returns nothing, so no move-result has to stay right after it.
            findInstructionIndicesReversed(
                methodCall(
                    opcode = Opcode.INVOKE_VIRTUAL_RANGE,
                    returnType = "V",
                    parameters = listOf("Landroid/widget/ImageView;", "I", "I", "I", "I", "I")
                )
            ).forEach { index ->
                val view = getInstruction<RegisterRangeInstruction>(index).startRegister + 1
                addInstruction(
                    index + 1,
                    "invoke-static { v$view, v${view + 1} }, " +
                            "$EXTENSION_PLAYER_BUTTON_ICONS->applyStyle(Landroid/widget/ImageView;I)Z"
                )
            }
        }
    }
}

/**
 * Applies the style and the tint to the app's player buttons that get their icons from code.
 */
private val playerButtonIconStylePatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        // The same icons are on screens outside the player, so only these classes are changed.
        PlayerOverlayControlsFingerprint.classDef.hookIconsSetFromCode()
        // Older targets do not have this loader.
        if (is_20_49_or_greater) {
            PlayerControlIconLoaderFingerprint.let {
                it.classDef.hookIconsSetFromCode()
                // The app draws this color into the icon, so the extension does not tint these buttons again.
                it.method.addInstructions(
                    0,
                    """
                        invoke-static/range { p4 .. p4 }, $EXTENSION_PLAYER_ICON_TINT->getSkipIconColor(I)I
                        move-result p4
                    """
                )
            }
        }
        PlayerCaptionsButtonFingerprint.classDef.hookIconsSetFromCode()
        mutableClassDefBy(MDX_ENTRY_POINT_BUTTON_CLASS).hookIconsSetFromCode()

        addPlayerTopButton(EXTENSION_PLAYER_ICON_TINT, "initialize")

        PlayPauseButtonStateFingerprint.let {
            val imageViewField = it.instructionMatches.first().instruction.getReference<FieldReference>()
            // Older targets set the icon here and newer ones in a helper, so storing the state covers both.
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                """
                    iget-object t0, p0, $imageViewField
                    invoke-static { t0 }, $EXTENSION_PLAY_PAUSE_ICONS->onStateChanged(Landroid/widget/ImageView;)V
                """
            )
        }
    }
}

/**
 * Adds the player icon style picker, shared by the player buttons and the swipe controls,
 * and applies the style and the tint to the app's own player buttons.
 */
val playerIconStylePatch = patch(
    name = "Player icon style",
    description = "Adds options to change the style and the color of the player button icons.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerButtonIconStylePatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    val customIcons by filePathOption(
        key = "customIcons",
        title = "Custom icons",
        description = customIconsOptionDescription("morphe_yt_copy.xml"),
        allowedExtensions = listOf("zip"),
    )

    execute {
        customPlayerIcons = customIcons?.takeIf { it.isNotBlank() }?.let(::CustomIcons)

        PreferenceScreen.PLAYER.addPreferences(
            iconStylePreference("morphe_player_icon_style", hasCustomIcons = customPlayerIcons != null),
            SwitchPreference("morphe_tint_player_icons", summary = true)
        )

        // The base icons are the Thin style, the app has no thin fullscreen icon of its own.
        copyPlayerIcons("playericons", "morphe_fullscreen_enter", "morphe_fullscreen_exit")

        // The app loads these by resource id from code, so the wrapper replaces the resource itself.
        val decodableDrawables = listDecodableFiles("res/drawable/*.xml").toSet()
        val vectorCopies = appPlayerIcons.filter { (appName, wrapper) ->
            val appIconPath = "res/drawable/$appName.xml"
            // Targets before the bold player do not have these icons.
            if (appIconPath !in decodableDrawables) return@filter false

            copyXmlResource(appIconPath, "res/drawable/${wrapper.originalIcon}.xml")
            // Replaces the file without decoding it.
            resourceFile(appIconPath, false).writeText(wrapper.xml())
            true
        }.map { (_, wrapper) -> wrapper.originalIcon }.toSet()

        // A bitmap wrapper falls back to the vector copy, so it is only safe where that copy exists.
        wrapAppBitmapIcons(appPlayerBitmapIcons.filter { (_, wrapper) -> wrapper.originalIcon in vectorCopies })

        // The app has its own icons for these in every style, so only the style variants are copied.
        copyPlayerIconStyles(
            "playericons",
            "morphe_player_play",
            "morphe_player_pause",
            "morphe_player_replay",
            "morphe_player_next",
            "morphe_player_previous",
            "morphe_player_settings",
            "morphe_player_captions_on",
            "morphe_player_captions_off",
            "morphe_player_cast",
            // The minimal miniplayer's close button.
            "morphe_player_close",
        )

        // Older players show these selectors from the layout, the bold player sets its icons from code.
        val selectorPaths = appSkipSelectors.flatMap { (selectorName, _) ->
            listDecodableFiles("res/drawable*/$selectorName.xml")
        }.sorted()
        appSkipSelectors.forEach { (selectorName, wrapper) ->
            wrapAppSelectorIcons(selectorPaths.filter { it.endsWith("/$selectorName.xml") }, wrapper)
        }

        // Without the bold player the settings button keeps the gear of its layout, which other screens share,
        // so only the button points to a wrapper. The wrapper keeps whatever icon the layout had.
        var settingsIcon: String? = null
        playerOverflowButtonLayouts.flatMap { listDecodableFiles("res/layout*/$it.xml") }
            .sorted()
            .forEach { path ->
                resourceXml(path).use { layout ->
                    layout.elements().filter { it.attribute("android:id") == "@id/player_overflow_button" }.forEach { element ->
                        val icon = element.attribute("android:src").orEmpty()
                        // Only the icon of the first layout goes into the wrapper, another icon stays as it is.
                        if (icon.isEmpty() || (settingsIcon != null && icon != settingsIcon)) return@forEach

                        settingsIcon = icon
                        element.setAttribute("android:src", "@drawable/morphe_player_settings_app")
                    }
                }
            }
        settingsIcon?.let {
            resourceFile("res/drawable/morphe_player_settings_app.xml").writeText(
                AppIconWrapper("morphe_player_settings", "yt_outline_gear_white_24").xml(appIcon = it)
            )
        }
    }

    finalize {
        styledPlayerIcons.entries.groupBy({ it.value }, { it.key }).forEach { (resourceDirectory, baseNames) ->
            copyIconStyles(resourceDirectory, baseNames.toTypedArray(), customPlayerIcons)
        }
        styledPlayerIcons.clear()

        customPlayerIcons?.warnUnused()
    }
}
