/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3447
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.util.resource.BaseResource
import app.morphe.patcher.xml.XmlElement

/**
 * A switch preference.
 *
 * @param key The preference key. If null, other parameters must be specified.
 * @param titleKey The preference title key.
 * @param summary Whether to use a summary.
 * @param summaryKey The preference summary key.
 * @param tag The preference tag.
 * @param icon The preference icon resource name.
 * @param layout Layout declaration.
 * @param dependency The key of another preference that this preference depends on.
 */
class SwitchPreference(
    key: String? = null,
    titleKey: String = "${key}_title",
    summary: Boolean = false,
    summaryKey: String? = if (summary) "${key}_summary" else null,
    tag: String = "app.morphe.extension.shared.settings.preference.BooleanSettingPreference",
    icon: String? = null,
    iconBold: String? = null,
    layout: String? = null,
    val dependency: String? = null
) : BasePreference(key, titleKey, summaryKey, icon, iconBold, layout, tag) {
    override fun serialize(parent: XmlElement, index: Int, resourceCallback: (BaseResource) -> Unit) =
        super.serialize(parent, index, resourceCallback).apply {
            dependency?.let { setAttribute("android:dependency", it) }
        }
}
