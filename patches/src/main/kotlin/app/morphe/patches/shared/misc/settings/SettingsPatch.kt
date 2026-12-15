/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.settings

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.all.misc.resources.addAppResources
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.layout.branding.addLicensePatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patcher.xml.XmlElement
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources

const val MORPHE_SETTINGS_INTENT = "morphe_settings_intent"

/**
 * Preferences of the Morphe settings screen that are the same in every app: the name of the
 * settings, the indicator of new settings, import and export, the language and the update notice.
 */
internal fun morpheSettingsPreferences() = arrayOf<BasePreference>(
    customSettingsNamePreference(),
    noTitleUnsortedPreferenceCategory(
        NonInteractivePreference(
            key = "morphe_settings_new_indicator_days",
            tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
            selectable = true
        ),
        NonInteractivePreference(
            key = "morphe_settings_new_indicator_clear",
            tag = "app.morphe.extension.shared.settings.preference.ClearNewSettingsIndicatorPreference",
            selectable = true
        )
    ),
    TextPreference(
        key = null,
        titleKey = "morphe_pref_import_export_title",
        summaryKey = "morphe_pref_import_export_summary",
        inputType = InputType.TEXT_MULTI_LINE,
        tag = "app.morphe.extension.shared.settings.preference.ImportExportPreference"
    ),
    NonInteractivePreference(
        key = "morphe_auto_export",
        titleKey = "morphe_auto_export_title",
        summaryKey = null,
        tag = "app.morphe.extension.shared.settings.autoexport.AutoExportPreference",
        selectable = true
    ),
    ListPreference(
        key = "morphe_language",
        tag = "app.morphe.extension.shared.settings.preference.SortedListPreference"
    ),
    ListPreference("morphe_patches_update_notice")
)

private var lightThemeColor : String? = null
private var darkThemeColor : String? = null

/**
 * Sets the default theme colors used in various Morphe specific settings menus.
 * By default, these colors are white and black, but instead can be set to the
 * same color the target app uses for its own settings.
 */
fun overrideThemeColors(lightThemeColorString: String?, darkThemeColorString: String) {
    lightThemeColor = lightThemeColorString
    darkThemeColor = darkThemeColorString
}

/**
 * Resources of the settings search and the settings toolbar, in the "settings" resource directory.
 */
internal val settingsSearchResources = arrayOf(
    ResourceGroup("drawable",
        "morphe_settings_arrow_time.xml",
        "morphe_settings_arrow_time_bold.xml",
        "morphe_settings_language.xml",
        "morphe_settings_language_bold.xml",
        // Loading indicator of the About dialog.
        "morphe_settings_logo.xml",
        "morphe_settings_reset.xml",
        "morphe_settings_reset_bold.xml",
        "morphe_settings_search_icon.xml",
        "morphe_settings_search_icon_bold.xml",
        "morphe_settings_search_remove.xml",
        "morphe_settings_search_remove_bold.xml",
    ),
    ResourceGroup("layout",
        // Also used by the color picker.
        "morphe_color_dot_widget.xml",
        "morphe_preference_search_history_item.xml",
        "morphe_preference_search_history_screen.xml",
        "morphe_preference_search_no_result.xml",
        "morphe_preference_search_result_color.xml",
        "morphe_preference_search_result_list.xml",
        "morphe_preference_search_result_regular.xml",
        "morphe_preference_search_result_switch.xml",
        "morphe_settings_search_bar.xml",
    ),
)

private val settingsColorPatch = patch {
    finalize {
        lightThemeColor?.let { ThemeLightColorResourceNameFingerprint.method.returnEarly(it) }
        darkThemeColor?.let { ThemeDarkColorResourceNameFingerprint.method.returnEarly(it) }
    }
}

/**
 * A resource patch that adds settings to a settings fragment.
 *
 * @param rootPreferences List of intent preferences and the name of the fragment file to add it to.
 *                        File names that do not exist are ignored and not processed.
 * @param preferences A set of preferences to add to the Morphe fragment.
 * @param legacyScreenKeys Former keys of renamed screens, mapped to their current keys.
 */
fun settingsPatch (
    rootPreferences: List<Pair<BasePreference, String>>? = null,
    preferences: Set<BasePreference>,
    legacyScreenKeys: Map<String, String> = emptyMap(),
) = patch {
    dependsOn(
        addResourcesPatch,
        settingsColorPatch,
        addLicensePatch
    )

    execute {
        addAppResources("shared")

        copyResources(
            "settings",
            ResourceGroup("xml",
                "morphe_prefs.xml"
            ),
            ResourceGroup("drawable",
                // CustomListPreference resources.
                "morphe_ic_dialog_alert.xml",
                "morphe_settings_custom_checkmark.xml",
                "morphe_settings_custom_checkmark_bold.xml",
                "morphe_settings_toolbar_arrow_left.xml",
                "morphe_settings_toolbar_arrow_left_bold.xml",
            ),
            ResourceGroup("layout",
                "morphe_settings_with_toolbar.xml"
            ),
            *settingsSearchResources
        )

        // The variants with icons start from the same empty screen.
        arrayOf("morphe_prefs_icons.xml", "morphe_prefs_icons_bold.xml").forEach { fileName ->
            resourceFile("res/xml/morphe_prefs.xml").copyTo(resourceFile("res/xml/$fileName"), overwrite = true)
        }
    }

    finalize {
        fun XmlElement.addPreference(preference: BasePreference) {
            preference.serialize(this, 0) { _ -> }
        }

        // Appended in order, since the Morphe screen shows its sections in the order they are added.
        fun XmlElement.appendPreference(preference: BasePreference) {
            preference.serialize(this, children.size) { _ -> }
        }

        // Add the root preference to an existing fragment if needed.
        rootPreferences?.let {
            var modified = false

            it.forEach { (intent, fileName) ->
                resourceXmlOrNull("res/xml/$fileName.xml")?.use { xml ->
                    xml.elements("PreferenceScreen").first().addPreference(intent)
                    modified = true
                }
            }

            if (!modified) throw PatchException("No declared preference files exists: $rootPreferences")
        }

        // Add all preferences to the Morphe fragment.
        resourceXml("res/xml/morphe_prefs_icons.xml").use { xml ->
            val morphePreferenceScreen = xml.elements("PreferenceScreen").first()
            preferences.forEach { morphePreferenceScreen.appendPreference(it) }
        }

        // Because the icon preferences require declaring a layout resource,
        // there is no easy way to change to the Android default preference layout
        // after the preference is inflated.
        // Using two different preference files is the simplest and most robust solution.
        fun removeIconsAndLayout(preferences: Collection<BasePreference>, removeAllIconsAndLayout: Boolean) {
            preferences.forEach { preference ->
                preference.icon = null
                if (removeAllIconsAndLayout) {
                    preference.iconBold = null
                    preference.layout = null
                }

                if (preference is PreferenceCategory) {
                    removeIconsAndLayout(preference.preferences, removeAllIconsAndLayout)
                } else if (preference is PreferenceScreenPreference) {
                    removeIconsAndLayout(preference.preferences, removeAllIconsAndLayout)
                }
            }
        }

        // Bold icons.
        removeIconsAndLayout(preferences, false)
        resourceXml("res/xml/morphe_prefs_icons_bold.xml").use { xml ->
            val morphePreferenceScreen = xml.elements("PreferenceScreen").first()
            preferences.forEach { morphePreferenceScreen.appendPreference(it) }
        }

        removeIconsAndLayout(preferences, true)

        resourceXml("res/xml/morphe_prefs.xml").use { xml ->
            val morphePreferenceScreen = xml.elements("PreferenceScreen").first()
            preferences.forEach { morphePreferenceScreen.appendPreference(it) }
        }

        // Add-on bundles are loaded in their own class loader and cannot use the preference
        // classes of this bundle, so they declare their preferences as plain XML instead.
        // This runs last, because the screens an add-on adds to are created above.
        mergeAddOnPreferences(legacyScreenKeys)
    }
}

/**
 * Path of the file an add-on patch bundle declares its preferences in.
 * The file is merged into the Morphe preference files and then removed.
 *
 * The file is intentionally not a resource file, so a leftover declaration
 * of an add-on used without this patch cannot break resource compilation.
 */
const val ADD_ON_PREFERENCES_FILE_PATH = "morphe_addon_prefs.xml"

/**
 * Preferences an add-on patch bundle declared, and where to add them.
 *
 * @param screenKey Key of the screen to add the preferences to,
 *                  or null to add them to the root screen.
 * @param afterKey Key of the preference to add the preferences after.
 *                 Takes precedence over [screenKey].
 */
private class AddOnPreferences(
    val screenKey: String?,
    val afterKey: String?,
    val preferences: List<XmlElement>,
)

/**
 * Merges the preferences declared by add-on patch bundles into the Morphe preference files.
 *
 * The declaration file is a list of screens, and each screen declares where its preferences go.
 * Either next to an existing preference, which is how an add-on adds itself next to the built-in
 * feature it extends, or into a screen by key:
 *
 * ```xml
 * <morphe-add-on-preferences>
 *     <screen after="morphe_vot_screen">
 *         <PreferenceScreen android:key="..." android:title="@string/..." />
 *     </screen>
 *     <screen key="morphe_video_screen">
 *         <SwitchPreference android:key="..." android:title="@string/..." />
 *     </screen>
 * </morphe-add-on-preferences>
 * ```
 *
 * Both attributes are optional. Preferences of a screen without either of them, or with keys
 * that do not exist, are added to the root screen. Screens that sort their preferences do so
 * by key, so an add-on that wants to stay next to a preference must also use a key that sorts next
 * to it. Icons are not supported, since the same nodes are used for all preference file variants.
 *
 * @param legacyScreenKeys Former keys of renamed screens, so add-ons that use them still find the screen.
 */
private fun mergeAddOnPreferences(legacyScreenKeys: Map<String, String>) {
    resourceXmlOrNull(ADD_ON_PREFERENCES_FILE_PATH)?.use { declarations ->
        val declarationsNode = declarations.root.takeIf { it.tag == "morphe-add-on-preferences" }
            ?: throw PatchException("Invalid add-on preference declaration: $ADD_ON_PREFERENCES_FILE_PATH")

        val addOnPreferences = declarationsNode.children.map { screen ->
            AddOnPreferences(
                screenKey = screen.attribute("key")?.takeIf { it.isNotEmpty() }
                    ?.let { legacyScreenKeys[it] ?: it },
                afterKey = screen.attribute("after")?.takeIf { it.isNotEmpty() }
                    ?.let { legacyScreenKeys[it] ?: it },
                preferences = screen.children,
            )
        }

        if (addOnPreferences.isNotEmpty()) {
            arrayOf(
                "res/xml/morphe_prefs.xml",
                "res/xml/morphe_prefs_icons.xml",
                "res/xml/morphe_prefs_icons_bold.xml"
            ).forEach { preferenceFilePath ->
                resourceXmlOrNull(preferenceFilePath)?.use { xml ->
                    val rootNode = xml.elements("PreferenceScreen").first()

                    addOnPreferences.forEach { addOn ->
                        val siblingNode = addOn.afterKey?.let { rootNode.findPreferenceByKey(it) }

                        if (siblingNode != null) {
                            val parent = siblingNode.parent!!
                            var index = siblingNode.index
                            addOn.preferences.forEach { preference ->
                                parent.insertCopy(++index, preference)
                            }
                        } else {
                            val screenNode = addOn.screenKey?.let { rootNode.findPreferenceByKey(it) }
                                ?: rootNode

                            addOn.preferences.forEach { preference ->
                                screenNode.appendCopy(preference)
                            }
                        }
                    }
                }
            }
        }
    }

    // The declaration file itself is not part of the app.
    resourceFile(ADD_ON_PREFERENCES_FILE_PATH).delete()
}

/**
 * @return The preference element with the given key,
 *         or null if no preference with that key exists.
 */
private fun XmlElement.findPreferenceByKey(key: String): XmlElement? {
    children.forEach { element ->
        val elementKey = element.attribute("android:key").orEmpty()
        // Screens and categories that are sorted have the sort type appended to their key.
        if (elementKey == key || elementKey.startsWith("${key}_sort_by")) {
            return element
        }

        element.findPreferenceByKey(key)?.let { return it }
    }

    return null
}
