/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patcher.xml.XmlElement

/**
 * List preference.
 *
 * @param key The preference key. If null, other parameters must be specified.
 * @param titleKey The preference title key.
 * @param icon The preference icon resource name.
 * @param layout Layout declaration.
 * @param tag The preference class type.
 * @param entriesKey The entries array key.
 * @param entryValuesKey The entry values array key.
 */
@Suppress("MemberVisibilityCanBePrivate")
class ListPreference(
    key: String? = null,
    titleKey: String = "${key}_title",
    icon: String? = null,
    iconBold: String? = null,
    layout: String? = null,
    tag: String = "app.morphe.extension.shared.settings.preference.CustomDialogListPreference",
    val entriesKey: String? = "${key}_entries",
    val entryValuesKey: String? = "${key}_entry_values"
) : BasePreference(key, titleKey, null, icon, iconBold, layout, tag) {
    override fun serialize(parent: XmlElement, index: Int) =
        super.serialize(parent, index).apply {
            entriesKey?.let { setAttribute("android:entries", "@array/$it") }
            entryValuesKey?.let { setAttribute("android:entryValues", "@array/$it") }
        }
}

/**
 * Tag of a list that shows its summary, declared for the key of the list, below the chosen entry.
 */
internal const val EXPLAINED_LIST_PREFERENCE =
    "app.morphe.extension.shared.settings.preference.ExplainedListPreference"

/**
 * If a Settings button is shown, and what a tap on it opens.
 */
internal fun settingsButtonPreference(key: String) = ListPreference(
    key = key,
    titleKey = "morphe_show_settings_button_title",
    entriesKey = "morphe_settings_button_entries",
    entryValuesKey = "morphe_settings_button_entry_values"
)
