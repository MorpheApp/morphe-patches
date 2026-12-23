package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patcher.xml.XmlElement

/**
 * A non-interactive preference.
 *
 * Typically used to present static text, but also used for custom extension code that responds to taps.
 *
 * @param key The preference key.
 * @param summaryKey The preference summary key.
 * @param icon The preference icon resource name.
 * @param layout Layout declaration.
 * @param tag The tag or full class name of the preference.
 * @param selectable If the preference is selectable and responds to tap events.
 */
class NonInteractivePreference(
    key: String,
    titleKey: String? = "${key}_title",
    summaryKey: String? = "${key}_summary",
    icon: String? = null,
    iconBold: String? = null,
    layout: String? = null,
    tag: String = "Preference",
    val selectable: Boolean = false,
    dependency: String? = null,
) : BasePreference(key, titleKey, summaryKey, icon, iconBold, layout, tag, dependency) {
    override fun serialize(parent: XmlElement, index: Int) =
        super.serialize(parent, index).apply {
            setAttribute("android:selectable", selectable.toString())
        }
}

/**
 * A number that is changed with a slider.
 */
internal fun seekBarPreference(
    key: String,
    titleKey: String = "${key}_title",
    summaryKey: String? = "${key}_summary",
    selectable: Boolean = false,
    dependency: String? = null
) = NonInteractivePreference(
    key = key,
    titleKey = titleKey,
    summaryKey = summaryKey,
    tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
    selectable = selectable,
    dependency = dependency
)

/**
 * Text that is shown as a list with bullet points.
 */
internal fun bulletPointPreference(key: String) = NonInteractivePreference(
    key = key,
    titleKey = null,
    tag = "app.morphe.extension.shared.settings.preference.BulletPointPreference"
)
