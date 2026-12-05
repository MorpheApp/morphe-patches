package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.util.resource.BaseResource
import app.morphe.patcher.xml.XmlElement

/**
 * A text preference.
 *
 * @param key The preference key. If null, other parameters must be specified.
 * @param titleKey The preference title key.
 * @param summaryKey The preference summary key.
 * @param icon The preference icon resource name.
 * @param layout Layout declaration.
 * @param tag The preference tag.
 * @param inputType The preference input type.
 */
class TextPreference(
    key: String? = null,
    titleKey: String = "${key}_title",
    summaryKey: String? = "${key}_summary",
    icon: String? = null,
    iconBold: String? = null,
    layout: String? = null,
    tag: String = "app.morphe.extension.shared.settings.preference.ResettableEditTextPreference",
    val inputType: InputType = InputType.TEXT,
    /**
     * Text shown in the empty text box, such as an example of what can be written there.
     */
    val hintKey: String? = null,
) : BasePreference(key, titleKey, summaryKey, icon, iconBold, layout, tag) {

    override fun serialize(parent: XmlElement, index: Int, resourceCallback: (BaseResource) -> Unit) =
        super.serialize(parent, index, resourceCallback).apply {
            setAttribute("android:inputType", inputType.type)
            hintKey?.let { setAttribute("android:hint", "@string/$it") }
        }
}
