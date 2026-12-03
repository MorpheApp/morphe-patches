package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import java.io.Closeable

abstract class BasePreferenceScreen(
    // Layout of the screens of the root screen, which show an icon.
    private val rootScreenLayout: String,
    private val root: MutableSet<Screen> = mutableSetOf(),
) : Closeable {
    private val declaredScreens = mutableListOf<Screen>()
    private val declaredGroups = mutableListOf<Group>()

    override fun close() {
        if (root.isEmpty()) return

        // Declaration order, so a group shows its screens in the order the app declares them.
        val insertedScreens = declaredScreens.filter { it in root && it.parent == null }

        insertedScreens.filter { it.group == null }.forEach { screen ->
            commit(screen.transform())
        }

        declaredGroups.forEach { group ->
            val screens = insertedScreens.filter { it.group == group }
            if (screens.isNotEmpty()) {
                commit(group.transform(screens))
            }
        }
    }

    /**
     * Former keys of renamed screens, mapped to their current keys.
     */
    val legacyScreenKeys: Map<String, String>
        get() = declaredScreens.mapNotNull { screen ->
            screen.legacyKey?.let { it to screen.key!! }
        }.toMap()

    /**
     * File names of the drawables that the declared screens use as icons.
     */
    val screenIconFiles: Array<String>
        get() = declaredScreens.flatMap { listOfNotNull(it.icon, it.iconBold) }
            .map { it.removePrefix("@drawable/") + ".xml" }
            .distinct()
            .toTypedArray()

    /**
     * Finalize and insert root preference into resource patch
     */
    abstract fun commit(preference: BasePreference)

    /**
     * A screen of the root screen, shown with its icon in a group.
     * The icon names the drawables `morphe_settings_screen_<icon>` and `..._bold`.
     */
    protected fun rootScreen(
        key: String,
        icon: String,
        group: Group,
        titleKey: String = "${key}_title",
        sorting: Sorting = Sorting.BY_TITLE,
        legacyKey: String? = null,
    ) = Screen(
        key = key,
        titleKey = titleKey,
        summaryKey = null,
        icon = "@drawable/morphe_settings_screen_$icon",
        iconBold = "@drawable/morphe_settings_screen_${icon}_bold",
        layout = rootScreenLayout,
        sorting = sorting,
        group = group,
        legacyKey = legacyKey,
    )

    /**
     * A screen or a category of a screen, that preferences can be added to.
     */
    interface PreferenceContainer {
        fun addPreferences(vararg preferences: BasePreference)
    }

    /**
     * A titled section of the root screen.
     */
    open inner class Group(
        val key: String,
        val titleKey: String = "${key}_title",
    ) {
        init {
            declaredGroups += this
        }

        fun transform(screens: List<Screen>) = PreferenceCategory(
            key = key,
            titleKey = titleKey,
            sorting = Sorting.UNSORTED,
            tag = "app.morphe.extension.shared.settings.preference.SettingsGroupCategory",
            preferences = screens.mapTo(linkedSetOf()) { it.transform() },
        )
    }

    open inner class Screen(
        key: String? = null,
        titleKey: String = "${key}_title",
        private val summaryKey: String? = "${key}_summary",
        icon: String? = null,
        iconBold: String? = null,
        layout: String? = null,
        preferences: MutableSet<BasePreference> = mutableSetOf(),
        private val sorting: Sorting = Sorting.BY_TITLE,
        val group: Group? = null,
        val parent: Screen? = null,
        // Add-on patch bundles may still add their preferences by the former key.
        val legacyKey: String? = null,
    ) : BasePreferenceCollection(key, titleKey, icon, iconBold, layout, preferences), PreferenceContainer {
        private val declaredCategories = mutableListOf<Category>()

        init {
            declaredScreens += this
        }

        override fun transform(): PreferenceScreenPreference {
            val nestedScreens = declaredScreens.filter { it.parent == this && it in root }

            return PreferenceScreenPreference(
                key,
                titleKey,
                summaryKey,
                icon,
                iconBold,
                layout,
                sorting,
                // Screens and preferences are sorted at runtime by extension code,
                // so title sorting uses the localized language in use.
                // Categories are shown in the order they are declared, if anything was added to them.
                preferences = preferences +
                        declaredCategories.filter { it.preferences.isNotEmpty() }.map { it.transform() } +
                        nestedScreens.map { it.transform() },
            )
        }

        private fun ensureScreenInserted() {
            // A nested screen is only shown if its parent screen is.
            parent?.ensureScreenInserted()
            // Add to screens if not yet done
            root.add(this)
        }

        override fun addPreferences(vararg preferences: BasePreference) {
            ensureScreenInserted()
            this.preferences.addAll(preferences)
        }

        /**
         * @param categorySorting Sorting of the category, or null to sort like the screen.
         */
        open inner class Category(
            key: String? = null,
            titleKey: String = "${key}_title",
            icon: String? = null,
            iconBold: String? = null,
            layout: String? = null,
            preferences: MutableSet<BasePreference> = mutableSetOf(),
            private val categorySorting: Sorting? = null,
        ) : BasePreferenceCollection(key, titleKey, icon, iconBold, layout, preferences), PreferenceContainer {
            init {
                declaredCategories += this
            }

            override fun transform(): PreferenceCategory {
                return PreferenceCategory(
                    key = key,
                    titleKey = titleKey,
                    icon = icon,
                    iconBold = iconBold,
                    layout = layout,
                    sorting = categorySorting ?: sorting,
                    preferences = preferences,
                )
            }

            override fun addPreferences(vararg preferences: BasePreference) {
                ensureScreenInserted()
                this.preferences.addAll(preferences)
            }
        }
    }

    abstract class BasePreferenceCollection(
        val key: String? = null,
        val titleKey: String = "${key}_title",
        val icon: String? = null,
        val iconBold: String? = null,
        val layout: String? = null,
        val preferences: MutableSet<BasePreference> = mutableSetOf(),
    ) {
        abstract fun transform(): BasePreference
    }
}
