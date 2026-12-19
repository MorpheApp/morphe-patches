package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.util.resource.BaseResource
import app.morphe.patcher.xml.XmlElement

/**
 * A preference category.
 *
 * @param key The key of the preference. If null, other parameters must be specified.
 * @param titleKey The key of the preference title.
 * @param icon The preference icon resource name.
 * @param layout Layout declaration.
 * @param tag The tag or full class name of the preference.
 * @param preferences The preferences in this category.
 * @param dependency The key of a switch that must be on for this category to be enabled.
 */
open class PreferenceCategory(
    key: String? = null,
    titleKey: String? = if (key == null) null else "${key}_title",
    icon: String? = null,
    iconBold: String? = null,
    layout: String? = null,
    sorting: Sorting = Sorting.BY_TITLE,
    tag: String = "app.morphe.extension.shared.settings.preference.TitledPreferenceCategory",
    val preferences: Set<BasePreference>,
    val dependency: String? = null,
) : BasePreference(sorting.appendSortType(key), titleKey, null, icon, iconBold, layout, tag) {

    override fun serialize(parent: XmlElement, index: Int, resourceCallback: (BaseResource) -> Unit) =
        super.serialize(parent, index, resourceCallback).apply {
            dependency?.let { setAttribute("android:dependency", it) }
            preferences.forEach {
                it.serialize(this, children.size, resourceCallback)
            }
        }
}

internal fun noTitleUnsortedPreferenceCategory(
    vararg preferences: BasePreference
) = noTitleUnsortedPreferenceCategory(preferences.toSet())

internal fun noTitleUnsortedPreferenceCategory(
    preferences: Set<BasePreference>
) = PreferenceCategory(
    key = null,
    titleKey = null,
    sorting = Sorting.UNSORTED,
    tag = "app.morphe.extension.shared.settings.preference.NoTitlePreferenceCategory",
    preferences = preferences
)

/**
 * Preferences shown in a dialog from the info button of the screen toolbar.
 * Must be a direct child of the screen.
 */
internal fun screenInfoPreferenceCategory(
    key: String,
    preferences: Set<BasePreference>
) = PreferenceCategory(
    key = key,
    titleKey = null,
    sorting = Sorting.UNSORTED,
    tag = "app.morphe.extension.shared.settings.preference.ScreenInfoCategory",
    preferences = preferences
)

/**
 * Switches shown as one row that opens a dialog with them.
 */
internal fun switchesDialogPreference(
    key: String,
    titleKey: String = "${key}_title",
    preferences: Set<BasePreference>
) = PreferenceCategory(
    key = key,
    titleKey = titleKey,
    sorting = Sorting.UNSORTED,
    tag = "app.morphe.extension.shared.settings.preference.SwitchesDialogPreference",
    preferences = preferences
)
