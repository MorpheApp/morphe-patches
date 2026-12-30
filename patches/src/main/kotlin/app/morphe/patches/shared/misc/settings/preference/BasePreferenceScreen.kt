package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import java.io.Closeable

private const val SCREEN_ICON_PREFIX = "@drawable/morphe_settings_screen_"

// Info icons of the app, found in both YouTube and YouTube Music.
private const val APP_INFO_ICON = "@drawable/yt_outline_info_circle_vd_theme_24"
private const val APP_INFO_ICON_BOLD = "@drawable/yt_outline_experimental_info_circle_vd_theme_24"

abstract class BasePreferenceScreen(
    // Layout of the screens of the root screen, which show an icon.
    private val rootScreenLayout: String,
    // Class of the titled sections of the root screen.
    private val groupTag: String = "app.morphe.extension.shared.settings.preference.SettingsGroupCategory",
    // Layout of the titles of the sections, or null for the platform category layout.
    private val groupLayout: String? = null,
    // If the app has the bold drawables that screens name as their bold app icon.
    // Called once the app version is known.
    private val hasAppBoldIcons: () -> Boolean = { true },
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
            if (screens.isNotEmpty() || group.preferences.isNotEmpty()) {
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
            // Drawables of the app are not copied.
            .filter { it.startsWith(SCREEN_ICON_PREFIX) }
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
     * [appIcon] and [appIconBold] instead show drawables of the app, such as the icon the app
     * shows for a similar setting.
     */
    protected fun rootScreen(
        key: String,
        group: Group,
        icon: String? = null,
        appIcon: String? = null,
        appIconBold: String? = null,
        titleKey: String = "${key}_title",
        sorting: Sorting = Sorting.BY_TITLE,
        legacyKey: String? = null,
    ): Screen {
        require(icon != null || (appIcon != null && appIconBold != null)) {
            "Screen $key has no icon"
        }
        val normalIcon = appIcon ?: "$SCREEN_ICON_PREFIX$icon"

        return object : Screen(
            key = key,
            titleKey = titleKey,
            summaryKey = null,
            icon = normalIcon,
            layout = rootScreenLayout,
            sorting = sorting,
            group = group,
            legacyKey = legacyKey,
        ) {
            override val iconBold: String
                get() = when {
                    appIconBold == null -> "$SCREEN_ICON_PREFIX${icon}_bold"
                    hasAppBoldIcons() -> appIconBold
                    // The app shows no bold icons, but the bold preferences still name a drawable.
                    else -> normalIcon
                }
        }
    }

    /**
     * Adds the About dialog to the end of a group, shown with an icon like the screens of the root screen.
     * The extension removes it if the settings show the About button in the toolbar.
     */
    fun addAboutPreference(group: Group) {
        group.addPreferences(
            NonInteractivePreference(
                key = "morphe_about",
                titleKey = "morphe_about_screen_title",
                summaryKey = null,
                icon = APP_INFO_ICON,
                iconBold = if (hasAppBoldIcons()) APP_INFO_ICON_BOLD else APP_INFO_ICON,
                layout = rootScreenLayout,
                tag = "app.morphe.extension.shared.settings.preference.about.MorpheAboutPreference",
                selectable = true
            )
        )
    }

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
    ) : PreferenceContainer {
        /**
         * Preferences that are not screens, shown after the screens of the group.
         */
        val preferences = mutableListOf<BasePreference>()

        init {
            declaredGroups += this
        }

        override fun addPreferences(vararg preferences: BasePreference) {
            this.preferences.addAll(preferences)
        }

        fun transform(screens: List<Screen>) = PreferenceCategory(
            key = key,
            titleKey = titleKey,
            layout = groupLayout,
            sorting = Sorting.UNSORTED,
            tag = groupTag,
            preferences = (screens.map { it.transform() } + preferences).toCollection(linkedSetOf()),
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
        parent: Screen? = null,
        // Add-on patch bundles may still add their preferences by the former key.
        val legacyKey: String? = null,
        // Category of another screen that shows this screen, in place of a parent.
        val parentCategory: Category? = null,
    ) : BasePreferenceCollection(key, titleKey, icon, iconBold, layout, preferences), PreferenceContainer {
        val parent: Screen? = parentCategory?.screen ?: parent
        private val declaredCategories = mutableListOf<Category>()

        init {
            declaredScreens += this
        }

        private fun nestedScreens(category: Category?) = declaredScreens.filter {
            it.parent == this && it.parentCategory == category && it in root
        }

        override fun transform(): PreferenceScreenPreference {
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
                preferences = buildSet {
                    addAll(this@Screen.preferences)
                    declaredCategories.map { it.transform() }.filterTo(this) { it.preferences.isNotEmpty() }
                    nestedScreens(null).mapTo(this) { it.transform() }
                },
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
            val screen get() = this@Screen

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
                    preferences = buildSet {
                        nestedScreens(this@Category).mapTo(this) { it.transform() }
                        addAll(this@Category.preferences)
                    },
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
        open val iconBold: String? = null,
        val layout: String? = null,
        val preferences: MutableSet<BasePreference> = mutableSetOf(),
    ) {
        abstract fun transform(): BasePreference
    }
}
