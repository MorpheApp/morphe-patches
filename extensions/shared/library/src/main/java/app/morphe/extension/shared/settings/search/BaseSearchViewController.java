/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2712
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 * https://gitlab.com/ReVanced/revanced-patches/-/merge_requests/4881
 * https://gitlab.com/ReVanced/revanced-patches/-/merge_requests/5806
 * https://gitlab.com/ReVanced/revanced-patches/-/merge_requests/5838
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.search;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toolbar;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.SettingsNamePatch;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.lock.SettingsLockDialog;
import app.morphe.extension.shared.settings.lock.SettingsLockManager;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.NewIndicatorSpan;
import app.morphe.extension.shared.settings.preference.NoTitlePreferenceCategory;
import app.morphe.extension.shared.settings.preference.SettingsGroupCategory;
import app.morphe.extension.shared.settings.preference.ToolbarButtons;
import app.morphe.extension.shared.settings.preference.about.MorpheAboutPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LanguageDirection;

/**
 * Abstract controller for managing the overlay search view in Morphe settings.
 * Subclasses must implement app-specific preference handling.
 */
@SuppressWarnings({"unused", "deprecation"})
public abstract class BaseSearchViewController {
    protected SearchResultsAdapter searchResultsAdapter;
    protected boolean isSearchActive;
    protected boolean isShowingSearchHistory;
    protected final Activity activity;
    protected final Window window;
    protected final BasePreferenceFragment fragment;
    protected final CharSequence originalTitle;
    protected final InputMethodManager inputMethodManager;
    protected final List<BaseSearchResultItem> allSearchItems;
    protected final List<BaseSearchResultItem> filteredSearchItems;
    protected final Map<String, BaseSearchResultItem> keyToSearchItem;
    protected final Toolbar toolbar;
    protected MenuItem searchMenuItem;
    /**
     * The search icon with the AI badge, created once AI search is on.
     */
    @Nullable
    private AiSearchIconDrawable aiSearchIcon;
    /**
     * The search field background, with a border that shows when AI search is on.
     */
    private AiSearchBorderDrawable searchViewBorder;
    protected FrameLayout overlayContainer;
    protected final FrameLayout searchContainer;
    protected Object nativeBackCallback;
    protected final SearchHistoryManager searchHistoryManager;
    protected SearchView searchView;
    protected EditText searchEditText;

    /**
     * The sub-page this search is shown on, or null for the main screen.
     * Results of the sub-page are shown first.
     */
    @Nullable
    private final PreferenceScreen subPage;
    @Nullable
    private final String subPageKey;

    /**
     * If the search field is shown in place of the title, with Language and About buttons,
     * instead of a search button. Only the main screen has it, sub-pages always use a search button.
     * Read once, so a changed setting does not apply to open settings.
     */
    private final boolean wideSearchBar;

    /**
     * The query the result rows highlight, or null when nothing is being searched.
     */
    @Nullable
    protected Pattern currentQueryPattern;

    @Nullable
    protected SearchAssistant searchAssistant;
    /**
     * Rows of the search assistant, shown above the search results while the query is
     * {@link #assistantRowsQuery}.
     */
    private List<SearchAssistant.Row> assistantRows = Collections.emptyList();
    @Nullable
    private String assistantRowsQuery;

    /**
     * Result rows read the preferences when they are bound, so any preference that updates itself
     * at runtime only needs the list to be told to rebind.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener =
            (sharedPreferences, key) -> Utils.runOnMainThread(this::refreshSearchResults);

    protected static final int MAX_SEARCH_RESULTS = 50; // Maximum number of search results displayed.

    protected static final int ID_MORPHE_SEARCH_VIEW = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_search_view");
    private static final int ID_MORPHE_SEARCH_VIEW_CONTAINER = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_search_view_container");
    private static final int LAYOUT_MORPHE_SETTINGS_SEARCH_BAR = ResourceUtils.getIdentifierOrThrow(
            ResourceType.LAYOUT, "morphe_settings_search_bar");

    /**
     * @return A frame that holds the toolbar and the search bar that is shown over it.
     *         Used for the toolbar of a sub-page, see
     *         {@link #BaseSearchViewController(Activity, Toolbar, PreferenceScreen, BasePreferenceFragment)}.
     */
    public static FrameLayout wrapToolbarWithSearchBar(Toolbar toolbar) {
        Context context = toolbar.getContext();
        FrameLayout frame = new FrameLayout(context);
        frame.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(toolbar);
        frame.addView(LayoutInflater.from(context).inflate(
                LAYOUT_MORPHE_SETTINGS_SEARCH_BAR, frame, false));
        return frame;
    }

    /**
     * @return The search icon, bold or not depending on the Morphe UI setting, and colored like
     *         everything else Morphe draws. The drawable follows the text color of the platform,
     *         which is not the foreground color of the app.
     */
    public static Drawable getSearchIconDrawable() {
        return ToolbarButtons.getToolbarIconDrawable("morphe_settings_search_icon");
    }

    /**
     * @return Hint of the settings search fields, such as "Morphe Search".
     */
    public static String getSearchHint() {
        return str("morphe_settings_search_bar_hint", SettingsNamePatch.getSettingsName());
    }

    /**
     * Constructs a new BaseSearchViewController instance.
     *
     * @param activity        The activity hosting the search view.
     * @param window          The window that shows the settings, such as the window of a dialog.
     * @param toolbar         The toolbar containing the search action.
     * @param searchContainer The morphe_search_view_container view that is shown over the toolbar.
     * @param overlayParent   The container of the preference fragment, the search results are shown over it.
     * @param fragment        The preference fragment to manage search preferences.
     */
    protected BaseSearchViewController(Activity activity, Window window, Toolbar toolbar,
                                       FrameLayout searchContainer, FrameLayout overlayParent,
                                       BasePreferenceFragment fragment) {
        this(activity, window, toolbar, searchContainer, overlayParent, fragment, null);
    }

    /**
     * Constructs a search controller for a sub-page, shown in the dialog of the sub-page screen.
     * The search covers all settings and shows the results of the sub-page first.
     * Call {@link #initializeSearchData()} after this.
     *
     * @param toolbar The toolbar of the sub-page, in the frame of {@link #wrapToolbarWithSearchBar(Toolbar)}.
     * @param subPage The sub-page screen, with its dialog showing.
     */
    @SuppressLint("GestureBackNavigation") // Back is also handled by the predictive back callback.
    protected BaseSearchViewController(Activity activity, Toolbar toolbar, PreferenceScreen subPage,
                                       BasePreferenceFragment fragment) {
        this(activity,
                Objects.requireNonNull(subPage.getDialog().getWindow()),
                toolbar,
                ((View) toolbar.getParent()).findViewById(ID_MORPHE_SEARCH_VIEW_CONTAINER),
                subPage.getDialog().findViewById(android.R.id.content),
                fragment,
                subPage);

        subPage.getDialog().setOnKeyListener((dialog, keyCode, event) ->
                keyCode == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP
                        && handleBackPress());
        // Stop listening to setting changes if the page closes while searching.
        searchContainer.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                if (isSearchActive) {
                    closeSearch();
                }
            }
        });
    }

    private BaseSearchViewController(Activity activity, Window window, Toolbar toolbar,
                                     FrameLayout searchContainer, FrameLayout overlayParent,
                                     BasePreferenceFragment fragment, @Nullable PreferenceScreen subPage) {
        this.activity = activity;
        this.window = window;
        this.toolbar = toolbar;
        this.searchContainer = searchContainer;
        this.fragment = fragment;
        this.subPage = subPage;
        this.wideSearchBar = subPage == null && SharedSettings.SETTINGS_SEARCH_BAR.get();
        this.subPageKey = subPage != null && Utils.isNotEmpty(subPage.getKey())
                ? subPage.getKey()
                : null;
        this.originalTitle = toolbar.getTitle();
        this.allSearchItems = new ArrayList<>();
        this.filteredSearchItems = new ArrayList<>();
        this.keyToSearchItem = new HashMap<>();
        this.inputMethodManager = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        this.isShowingSearchHistory = false;

        // Initialize components
        initializeSearchView();
        initializeOverlayContainer(overlayParent);
        searchHistoryManager = new SearchHistoryManager(activity, overlayContainer, query -> {
            searchView.setQuery(query, true);
            hideSearchHistory();
        });
        setupToolbarMenu();
        setupListeners();

        if (wideSearchBar) {
            showIdleSearchBar();
        }
    }

    /**
     * Initializes the search view with proper configurations, such as background, query hint, and RTL support.
     */
    private void initializeSearchView() {
        // Retrieve SearchView from XML.
        searchView = searchContainer.findViewById(ID_MORPHE_SEARCH_VIEW);
        searchEditText = searchView.findViewById(ResourceUtils.getIdentifierOrThrow(
                null, "android:id/search_src_text"));
        // Disable fullscreen keyboard mode.
        searchEditText.setImeOptions(searchEditText.getImeOptions() | EditorInfo.IME_FLAG_NO_EXTRACT_UI);

        // Set background and query hint.
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(Dim.dp28);
        background.setColor(getSearchFieldColor());
        searchViewBorder = new AiSearchBorderDrawable(background);
        searchView.setBackground(searchViewBorder);
        searchView.setQueryHint(getSearchHint());

        // Set text size.
        searchEditText.setTextSize(16);

        if (wideSearchBar) {
            // A search icon at the start, like the search bar of YouTube.
            // The icon of the search view itself is not shown with a search view that is never iconified.
            setSearchFieldIcon(createSearchIcon());
            searchEditText.setCompoundDrawablePadding(Dim.dp8);
        }

        // Set cursor color.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setCursorColor(searchEditText);
        }

        if (LanguageDirection.isRightToLeft()) {
            LanguageDirection.apply(searchView);
            searchView.setTextAlignment(View.TEXT_ALIGNMENT_INHERIT);
        }
    }

    /**
     * Sets the cursor color (for Android 10+ devices).
     */
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private void setCursorColor(EditText editText) {
        // Get the cursor color based on the current theme.
        final int cursorColor = Utils.isDarkModeEnabled() ? Color.WHITE : Color.BLACK;

        // Create cursor drawable.
        GradientDrawable cursorDrawable = new GradientDrawable();
        cursorDrawable.setShape(GradientDrawable.RECTANGLE);
        cursorDrawable.setSize(Dim.dp2, -1); // Width: 2dp, Height: match text height.
        cursorDrawable.setColor(cursorColor);

        // Set cursor drawable.
        editText.setTextCursorDrawable(cursorDrawable);
    }

    /**
     * Initializes the overlay container for displaying search results and history.
     */
    private void initializeOverlayContainer(FrameLayout overlayParent) {
        // Create overlay container for search results and history.
        overlayContainer = new FrameLayout(activity);
        overlayContainer.setVisibility(View.GONE);
        overlayContainer.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        overlayContainer.setElevation(Dim.dp8);

        // Container for search results.
        FrameLayout searchResultsContainer = new FrameLayout(activity);
        searchResultsContainer.setVisibility(View.VISIBLE);

        // Create a ListView for the results.
        ListView searchResultsListView = new ListView(activity);
        searchResultsListView.setDivider(null);
        searchResultsListView.setDividerHeight(0);
        searchResultsAdapter = new SearchResultsAdapter(activity, filteredSearchItems, fragment, this);
        searchResultsListView.setAdapter(searchResultsAdapter);

        // Add results list into container.
        searchResultsContainer.addView(searchResultsListView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Add results container into overlay.
        overlayContainer.addView(searchResultsContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Add overlay to the main content container.
        FrameLayout.LayoutParams overlayParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        overlayParams.gravity = Gravity.TOP;
        overlayParent.addView(overlayContainer, overlayParams);
    }

    // Abstract interface for preference fragments.
    public interface BasePreferenceFragment {
        PreferenceScreen getPreferenceScreenForSearch();
        View getView();
        Activity getActivity();
    }

    /**
     * Determines whether a preference should be included in the search index.
     *
     * @param preference   The preference to evaluate.
     * @param currentDepth The current depth in the preference hierarchy.
     * @param includeDepth The maximum depth to include in the search index.
     * @return True if the preference should be included, false otherwise.
     */
    protected boolean shouldIncludePreference(Preference preference, int currentDepth, int includeDepth) {
        return includeDepth <= currentDepth
                && !(preference instanceof PreferenceCategory)
                && !(preference instanceof NoTitlePreferenceCategory)
                && !(preference instanceof PreferenceScreen);
    }

    /**
     * Sets up the toolbar menu for the search action.
     */
    protected void setupToolbarMenu() {
        searchMenuItem = ToolbarButtons.addToolbarButton(toolbar,
                "morphe_settings_search_icon", str("morphe_settings_search_hint"), this::openSearch);
        searchMenuItem.getIcon().setTint(getIconColor());

        if (wideSearchBar) {
            MenuItem language = ToolbarButtons.addToolbarButton(toolbar,
                    "morphe_settings_language", str("morphe_language_title"), this::showLanguageDialog);
            MenuItem about = ToolbarButtons.addToolbarButton(toolbar,
                    getAboutIconName(), getAboutIconBoldName(),
                    str("morphe_about_screen_title"), this::showAboutDialog);
            language.getIcon().setTint(getIconColor());
            about.getIcon().setTint(getIconColor());
        }
    }

    /**
     * Shows the search icon with or without the AI badge, depending on whether AI search is on.
     *
     * @param animate If the badge is shown, the search is closed and the user has not closed the
     *                assistant guide, glows the icon briefly, or spins a border around the wide
     *                search bar.
     */
    public void updateSearchIcon(boolean animate) {
        final boolean aiSearchOn = isAiSearchOn();
        Drawable icon;
        if (aiSearchOn) {
            if (aiSearchIcon == null) {
                aiSearchIcon = new AiSearchIconDrawable(createSearchIcon());
            }
            icon = aiSearchIcon;
        } else {
            stopSearchIconAnimation();
            icon = createSearchIcon();
        }

        if (wideSearchBar) {
            setSearchFieldIcon(icon);
        } else {
            searchMenuItem.setIcon(icon);
        }

        if (aiSearchOn && animate && !isSearchActive && !searchAssistant.isGuideDismissed()) {
            if (wideSearchBar) {
                searchViewBorder.startSpin();
            } else {
                aiSearchIcon.startPulse();
            }
        }
    }

    /**
     * Sets the icon at the start of the wide search bar.
     */
    private void setSearchFieldIcon(Drawable icon) {
        icon.setBounds(0, 0, Dim.dp20, Dim.dp20);
        searchEditText.setCompoundDrawablesRelative(icon, null, null, null);
    }

    /**
     * @return The search icon of the toolbar and the search field, in the icon color.
     */
    private Drawable createSearchIcon() {
        Drawable icon = getSearchIconDrawable();
        icon.setTint(getIconColor());
        return icon;
    }

    private boolean isAiSearchOn() {
        return searchAssistant != null && searchAssistant.isEnabled();
    }

    /**
     * @return If the search bar glows briefly when the search opens. The guide of the assistant
     *         is then not shown, so the glow shows that the search is an AI search.
     */
    private boolean glowsOnOpen() {
        return isAiSearchOn() && searchAssistant.isGuideDismissed();
    }

    private void stopSearchIconAnimation() {
        if (aiSearchIcon != null) {
            aiSearchIcon.cancelPulse();
        }
        searchViewBorder.cancelAnimation();
    }

    /**
     * Called from the constructor of this class, so it must not use fields of the subclass.
     *
     * @return Color of the toolbar icons and of the search icon in the search field.
     */
    protected int getIconColor() {
        return ThemeUtils.getAppForegroundColor();
    }

    /**
     * Called from the constructor of this class, so it must not use fields of the subclass.
     *
     * @return Fill color of the search field.
     */
    protected int getSearchFieldColor() {
        return getDefaultSearchFieldColor();
    }

    /**
     * @return Default fill color of the search field.
     */
    public static int getDefaultSearchFieldColor() {
        return Utils.adjustColorBrightness(ThemeUtils.getDialogBackgroundColor(),
                Utils.isDarkModeEnabled() ? 1.11f : 0.95f);
    }

    /**
     * @return The sub-page this search is shown on, or null for the main screen.
     */
    @Nullable
    public PreferenceScreen getSubPage() {
        return subPage;
    }

    private boolean isInSubPage(BaseSearchResultItem item) {
        return subPageKey != null && item.navigationKeys.contains(subPageKey);
    }

    /**
     * Shows the search field without searching.
     * Tapping it starts the search.
     */
    @SuppressLint("ClickableViewAccessibility") // The touch listener does not consume the touch.
    private void showIdleSearchBar() {
        searchMenuItem.setVisible(false);
        toolbar.setTitle("");
        // TalkBack gets a label that says what tapping does.
        searchEditText.setContentDescription(str("morphe_settings_search_idle_description"));
        // Not focusable, so the keyboard does not open with the settings.
        searchEditText.setFocusable(false);
        searchEditText.setOnClickListener(v -> openSearch());
        // Glow on touch down. Opening the search the first time takes a while, and the glow
        // would only start after that if it was started by the click.
        searchEditText.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && !isSearchActive && glowsOnOpen()) {
                searchViewBorder.startGlow();
            }
            return false;
        });
        // The buttons next to the field stay visible while not searching.
        // All toolbar buttons except the hidden search button.
        setSearchViewEndMargin(Dim.dp8 + (toolbar.getMenu().size() - 1) * Dim.dp48);
        searchContainer.setVisibility(View.VISIBLE);
    }

    private void setSearchViewEndMargin(int margin) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) searchView.getLayoutParams();
        params.setMarginEnd(margin);
        searchView.setLayoutParams(params);
    }

    /**
     * @return Drawable name of the About button icon.
     */
    protected abstract String getAboutIconName();

    /**
     * @return Drawable name of the About button icon used with bold icons.
     */
    protected abstract String getAboutIconBoldName();

    private void showLanguageDialog() {
        try {
            // The language preference handles the confirmation and the restart.
            PreferenceScreen screen = fragment.getPreferenceScreenForSearch();
            Preference language = screen == null
                    ? null
                    : screen.findPreference(BaseSettings.MORPHE_LANGUAGE.key);
            if (language != null) {
                if (SettingsLockManager.isLockActive()) {
                    String targetKey = SettingsLockManager.findChallengeTargetKey(language, screen);
                    if (targetKey != null) {
                        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                            return;
                        }
                        CharSequence rawTitle = NewIndicatorSpan.removeFrom(language.getTitle());
                        SettingsLockDialog.showUnlockDialog(
                                activity,
                                rawTitle != null ? rawTitle.toString() : null,
                                targetKey,
                                () -> {
                                    SettingsLockManager.markKeyUnlocked(targetKey);
                                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                                        AbstractPreferenceFragment.performClick(language, screen);
                                    }
                                },
                                null
                        );
                        return;
                    }
                }
                AbstractPreferenceFragment.performClick(language, screen);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showLanguageDialog failure", ex);
        }
    }

    private void showAboutDialog() {
        try {
            MorpheAboutPreference about = new MorpheAboutPreference(activity);
            about.getOnPreferenceClickListener().onPreferenceClick(about);
        } catch (Exception ex) {
            Logger.printException(() -> "showAboutDialog failure", ex);
        }
    }

    /**
     * Configures listeners for the search view and toolbar navigation.
     */
    protected void setupListeners() {
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                try {
                    String queryTrimmed = query.trim();
                    if (!queryTrimmed.isEmpty()) {
                        searchHistoryManager.saveSearchQuery(queryTrimmed);
                    }
                    if (searchAssistant != null && isSearchActive) {
                        searchAssistant.onQueryChanged(queryTrimmed, true);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onQueryTextSubmit failure", ex);
                }
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                try {
                    Logger.printDebug(() -> "Search query: " + newText);

                    String trimmedText = newText.trim();
                    if (!isSearchActive) {
                        Logger.printDebug(() -> "Search is not active, skipping query processing");
                        return true;
                    }

                    if (!trimmedText.equals(assistantRowsQuery)) {
                        clearAssistantRows();
                    }
                    if (trimmedText.isEmpty()) {
                        // If empty query: show history.
                        hideSearchResults();
                        showSearchHistory();
                    } else {
                        // If it has search text: hide history and show search results.
                        hideSearchHistory();
                        filterAndShowResults(newText);
                    }
                    if (searchAssistant != null) {
                        searchAssistant.onQueryChanged(trimmedText, false);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onQueryTextChange failure", ex);
                }
                return true;
            }
        });
        // Set navigation click listener.
        toolbar.setNavigationOnClickListener(view -> {
            if (isSearchActive) {
                closeSearch();
            } else {
                closeSettingsOrSubPage();
            }
        });
    }

    private void closeSettingsOrSubPage() {
        if (subPage != null) {
            subPage.getDialog().dismiss();
        } else {
            closeSettings();
        }
    }

    public boolean navigateAndScrollToPreferenceByKey(String preferenceKey) {
        BaseSearchResultItem item = keyToSearchItem.get(preferenceKey);
        if (item == null) return false;
        searchResultsAdapter.navigateAndScrollToPreferenceAccurately(item);
        return true;
    }

    /**
     * Closes the settings, such as with the toolbar back button of the main screen while
     * search is not open.
     */
    protected abstract void closeSettings();

    /**
     * Binds app specific state to the color dot of a color search result.
     */
    protected void bindColorDot(View colorDot, Preference preference) {
    }

    /**
     * Initializes search data by collecting all searchable preferences from the fragment.
     * This method should be called after the preference fragment is fully loaded.
     * Runs on the UI thread to ensure proper access to preference components.
     */
    public void initializeSearchData() {
        allSearchItems.clear();
        keyToSearchItem.clear();
        // Wait until fragment is properly initialized.
        activity.runOnUiThread(() -> {
            try {
                PreferenceScreen screen = fragment.getPreferenceScreenForSearch();
                if (screen != null) {
                    collectSearchablePreferencesWithKeys(screen, "", new ArrayList<>(), 1, 0);
                    for (BaseSearchResultItem item : allSearchItems) {
                        if (item instanceof BaseSearchResultItem.PreferenceSearchItem prefItem) {
                            String key = prefItem.preference.getKey();
                            if (key != null) {
                                keyToSearchItem.put(key, item);
                            }
                        }
                    }
                    Logger.printDebug(() -> "Collected " + allSearchItems.size() + " searchable preferences");
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to initialize search data", ex);
            }
        });
    }

    /**
     * Collects searchable preferences with their navigation paths and keys.
     *
     * @param group        The preference group to collect from.
     * @param parentPath   The navigation path of the parent group.
     * @param parentKeys   The keys of parent preferences.
     * @param includeDepth The maximum depth to include in the search index.
     * @param currentDepth The current depth in the preference hierarchy.
     */
    protected void collectSearchablePreferencesWithKeys(PreferenceGroup group, String parentPath,
                                                        List<String> parentKeys, int includeDepth, int currentDepth) {
        if (group == null) return;

        for (int i = 0, count = group.getPreferenceCount(); i < count; i++) {
            Preference preference = group.getPreference(i);

            // Add to search results only if it is not a category, special group, or PreferenceScreen.
            if (shouldIncludePreference(preference, currentDepth, includeDepth)) {
                allSearchItems.add(new BaseSearchResultItem.PreferenceSearchItem(
                        preference, parentPath, parentKeys));
            }

            // If the preference is a group, recurse into it.
            if (preference instanceof PreferenceGroup subGroup) {
                String newPath = parentPath;
                List<String> newKeys = new ArrayList<>(parentKeys);

                // Append the group title to the path and save key for navigation.
                if (!(preference instanceof NoTitlePreferenceCategory)
                        && !(preference instanceof SettingsGroupCategory)) {
                    CharSequence title = NewIndicatorSpan.removeFrom(preference.getTitle());
                    if (Utils.isNotEmpty(title)) {
                        newPath = Utils.isEmpty(parentPath)
                                ? title.toString()
                                : parentPath + " > " + title;
                    }

                    // Add key for navigation if this is a PreferenceScreen or group with navigation capability.
                    String key = preference.getKey();
                    if (Utils.isNotEmpty(key) && (preference instanceof PreferenceScreen
                            || searchResultsAdapter.hasNavigationCapability(preference))) {
                        newKeys.add(key);
                    }
                }

                collectSearchablePreferencesWithKeys(subGroup, newPath, newKeys, includeDepth, currentDepth + 1);
            }
        }
    }

    /**
     * Filters all search items based on the provided query and displays results in the overlay.
     * Applies highlighting to matching text and shows a "no results" message if nothing matches.
     */
    protected void filterAndShowResults(String query) {
        hideSearchHistory();
        filteredSearchItems.clear();

        String queryLower = Utils.normalizeTextToLowercase(query);
        currentQueryPattern = Pattern.compile(Pattern.quote(queryLower), Pattern.CASE_INSENSITIVE);

        // Settings the assistant shows are not repeated in the results.
        Set<BaseSearchResultItem> assistantItems = new HashSet<>();
        for (SearchAssistant.Row row : assistantRows) {
            if (row.item != null) {
                assistantItems.add(row.item);
            }
        }

        List<BaseSearchResultItem> matched = new ArrayList<>();
        if (subPageKey != null) {
            // Results of the sub-page first, so the result limit does not cut them off.
            addMatches(matched, queryLower, assistantItems, true);
        }
        addMatches(matched, queryLower, assistantItems, false);

        // Build filteredSearchItems, inserting parent enablers for disabled dependents.
        Set<String> addedParentKeys = new HashSet<>(2 * matched.size());
        for (BaseSearchResultItem item : matched) {
            if (item instanceof BaseSearchResultItem.PreferenceSearchItem prefItem) {
                String key = prefItem.preference.getKey();
                Setting<?> setting = (key != null) ? Setting.getSettingFromPath(key) : null;
                if (setting != null && !setting.isAvailable()) {
                    List<Setting<?>> parentSettings = setting.getParentSettings();
                    for (Setting<?> parentSetting : parentSettings) {
                        BaseSearchResultItem parentItem = keyToSearchItem.get(parentSetting.key);
                        if (parentItem != null && !addedParentKeys.contains(parentSetting.key)) {
                            if (!parentItem.matchesQuery(queryLower) && !assistantItems.contains(parentItem)) {
                                filteredSearchItems.add(parentItem);
                            }
                            addedParentKeys.add(parentSetting.key);
                        }
                    }
                }
                filteredSearchItems.add(item);
                if (key != null) {
                    addedParentKeys.add(key);
                }
            }
        }

        if (!filteredSearchItems.isEmpty()) {
            filteredSearchItems.sort(Comparator
                    .comparing((BaseSearchResultItem item) -> !isInSubPage(item))
                    .thenComparing(item -> item.navigationPath));
            List<BaseSearchResultItem> displayItems = new ArrayList<>();
            String currentPath = null;
            for (BaseSearchResultItem item : filteredSearchItems) {
                if (!item.navigationPath.equals(currentPath)) {
                    BaseSearchResultItem header = new BaseSearchResultItem.GroupHeaderItem(item.navigationPath, item.navigationKeys);
                    displayItems.add(header);
                    currentPath = item.navigationPath;
                }
                displayItems.add(item);
            }
            filteredSearchItems.clear();
            filteredSearchItems.addAll(displayItems);
        }
        addAssistantRows(!assistantItems.isEmpty());
        // Show "No results found" if search results are empty.
        if (filteredSearchItems.isEmpty()) {
            Preference noResultsPreference = new Preference(activity);
            noResultsPreference.setKey("no_results_placeholder");
            noResultsPreference.setTitle(str("morphe_settings_search_no_results_title", query));
            noResultsPreference.setSummary(str("morphe_settings_search_no_results_summary"));
            noResultsPreference.setSelectable(false);
            noResultsPreference.setIcon(getSearchIconDrawable());
            filteredSearchItems.add(new BaseSearchResultItem.PreferenceSearchItem(noResultsPreference, "", Collections.emptyList()));
        }

        searchResultsAdapter.notifyDataSetChanged();
        overlayContainer.setVisibility(View.VISIBLE);
    }

    /**
     * Adds the items that match the query, up to the result limit.
     *
     * @param inSubPage Add only the items of the sub-page, or only the other items.
     */
    private void addMatches(List<BaseSearchResultItem> matched, String queryLower,
                            Set<BaseSearchResultItem> assistantItems, boolean inSubPage) {
        for (BaseSearchResultItem item : allSearchItems) {
            if (matched.size() >= MAX_SEARCH_RESULTS) break;
            if (isInSubPage(item) == inSubPage && item.matchesQuery(queryLower)
                    && !assistantItems.contains(item)) {
                matched.add(item);
            }
        }
    }

    /**
     * Puts the rows of the search assistant above the search results. Each setting gets the path
     * heading the search results have, unless the setting before it has the same path.
     *
     * @param hasAssistantSettings If any assistant row is a setting.
     */
    private void addAssistantRows(boolean hasAssistantSettings) {
        if (assistantRows.isEmpty()) {
            return;
        }
        List<BaseSearchResultItem> rows = new ArrayList<>(2 * assistantRows.size() + 1);
        String currentPath = null;
        for (SearchAssistant.Row row : assistantRows) {
            if (row.view != null) {
                rows.add(new BaseSearchResultItem.ViewItem(row.view));
                currentPath = null;
                continue;
            }
            BaseSearchResultItem item = row.item;
            if (item == null) {
                continue;
            }
            if (!item.navigationPath.isEmpty() && !item.navigationPath.equals(currentPath)) {
                rows.add(new BaseSearchResultItem.GroupHeaderItem(item.navigationPath, item.navigationKeys));
            }
            currentPath = item.navigationPath;
            rows.add(item);
        }
        if (hasAssistantSettings && !filteredSearchItems.isEmpty()) {
            rows.add(new BaseSearchResultItem.ViewItem(
                    createSectionHeader(str("morphe_settings_search_more_results"))));
        }
        filteredSearchItems.addAll(0, rows);
    }

    private View createSectionHeader(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp4);
        ThemeUtils.setThemeTextStyle(view, android.R.attr.textAppearanceSmall,
                android.R.attr.textColorSecondary);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        view.setTypeface(view.getTypeface(), Typeface.BOLD);
        return view;
    }

    private void clearAssistantRows() {
        assistantRows = Collections.emptyList();
        assistantRowsQuery = null;
    }

    /**
     * @param assistant Adds its results above the search results, or null for none.
     */
    public void setSearchAssistant(@Nullable SearchAssistant assistant) {
        searchAssistant = assistant;
        updateSearchIcon(animatesOnOpen());
    }

    /**
     * @return If the search icon or search bar animates when the settings open.
     */
    protected boolean animatesOnOpen() {
        return true;
    }

    /**
     * @return The trimmed text of the search field.
     */
    public String getCurrentQuery() {
        CharSequence query = searchView.getQuery();
        return query != null ? query.toString().trim() : "";
    }

    /**
     * Shows rows of the search assistant above the search results, replacing any shown before.
     *
     * @param query The query the rows are for. They are dropped if the query changed since.
     * @param rows  Empty to show only the search results.
     */
    public void showAssistantRows(String query, List<SearchAssistant.Row> rows) {
        if (!isSearchActive || !query.equals(getCurrentQuery())) {
            return;
        }
        assistantRows = new ArrayList<>(rows);
        assistantRowsQuery = query;
        if (!query.isEmpty()) {
            filterAndShowResults(query);
        }
    }

    /**
     * Opens the search interface by showing the search view and hiding the menu item.
     * Configures the UI for search mode, shows the keyboard, and displays search suggestions.
     */
    public void openSearch() {
        if (SettingsLockManager.isLockActive()
                && SettingsLockManager.getLockScope() == LockScope.FULL_SETTINGS
                && !SettingsLockManager.isFullSettingsUnlocked()) {
            return;
        }
        if (isSearchActive) {
            return;
        }
        isSearchActive = true;
        if (wideSearchBar) {
            searchEditText.setFocusableInTouchMode(true);
            searchEditText.setContentDescription(null);
            setSearchViewEndMargin(Dim.dp8);
        }
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(preferenceChangeListener);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && nativeBackCallback == null) {
            nativeBackCallback = PredictiveBackHandler.register(window, this::handleBackPress);
        }

        if (aiSearchIcon != null) {
            aiSearchIcon.cancelPulse();
        }
        if (!glowsOnOpen()) {
            searchViewBorder.cancelAnimation();
        } else if (!searchViewBorder.isAnimating()) {
            // Not started yet on touch down, such as with the search button or TalkBack.
            searchViewBorder.startGlow();
        }
        setMenuItemsVisible(false);
        toolbar.setTitle("");
        searchContainer.setVisibility(View.VISIBLE);
        searchView.requestFocus();
        // Configure soft input mode to adjust layout and show keyboard.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        inputMethodManager.showSoftInput(searchView, InputMethodManager.SHOW_IMPLICIT);
        // Always show search history when opening search.
        showSearchHistory();
    }

    /**
     * Closes the search interface and restores the normal UI state.
     * Hides the overlay, clears search results, dismisses the keyboard, and removes highlighting.
     */
    public void closeSearch() {
        isSearchActive = false;
        isShowingSearchHistory = false;
        clearAssistantRows();
        if (searchAssistant != null) {
            searchAssistant.onSearchClosed();
        }
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && nativeBackCallback != null) {
            PredictiveBackHandler.unregister(window, nativeBackCallback);
            nativeBackCallback = null;
        }

        searchHistoryManager.hideSearchHistoryContainer();
        overlayContainer.setVisibility(View.GONE);

        filteredSearchItems.clear();

        searchContainer.setVisibility(View.GONE);
        setMenuItemsVisible(true);
        toolbar.setTitle(originalTitle);
        searchView.setQuery("", false);
        // Hide keyboard and reset soft input mode.
        inputMethodManager.hideSoftInputFromWindow(searchView.getWindowToken(), 0);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        currentQueryPattern = null;

        searchResultsAdapter.notifyDataSetChanged();

        if (wideSearchBar) {
            searchView.clearFocus();
            showIdleSearchBar();
        }
    }

    /**
     * Shows or hides all toolbar buttons, including buttons the app added.
     */
    private void setMenuItemsVisible(boolean visible) {
        Menu menu = toolbar.getMenu();
        for (int i = 0, size = menu.size(); i < size; i++) {
            menu.getItem(i).setVisible(visible);
        }
    }

    /**
     * Shows the search history if enabled.
     */
    protected void showSearchHistory() {
        View assistantHeader = searchAssistant != null
                ? searchAssistant.getHistoryHeaderView()
                : null;
        searchHistoryManager.setHeaderView(assistantHeader);
        if (searchHistoryManager.isSearchHistoryEnabled() || assistantHeader != null) {
            overlayContainer.setVisibility(View.VISIBLE);
            searchHistoryManager.showSearchHistory();
            isShowingSearchHistory = true;
        } else {
            // Hides all overlay containers, including search results and history.
            hideSearchHistory();
            hideSearchResults();
        }
    }

    /**
     * Hides the search history container.
     */
    protected void hideSearchHistory() {
        searchHistoryManager.hideSearchHistoryContainer();
        isShowingSearchHistory = false;
    }

    /**
     * Hides the search results overlay and clears the filtered results.
     */
    protected void hideSearchResults() {
        overlayContainer.setVisibility(View.GONE);
        filteredSearchItems.clear();
        currentQueryPattern = null;
        searchResultsAdapter.notifyDataSetChanged();
    }

    /**
     * Refreshes the search results display if the search is active and history is not shown.
     */
    protected void refreshSearchResults() {
        if (isSearchActive && !isShowingSearchHistory) {
            searchResultsAdapter.notifyDataSetChanged();
        }
    }

    public List<BaseSearchResultItem> getSearchItems() {
        return Collections.unmodifiableList(allSearchItems);
    }

    public BasePreferenceFragment getFragment() {
        return fragment;
    }

    @Nullable
    public Pattern getCurrentQueryPattern() {
        return currentQueryPattern;
    }

    /**
     * Handles the back press logic intelligently.
     * If the keyboard is open, it hides the keyboard. Otherwise, it closes the search.
     *
     * @return true if the back press was handled.
     */
    @SuppressWarnings("UnusedReturnValue")
    public boolean handleBackPress() {
        if (!isSearchActive) return false;

        boolean isKeyboardVisible = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsets insets = window.getDecorView().getRootWindowInsets();
            if (insets != null) {
                isKeyboardVisible = insets.isVisible(WindowInsets.Type.ime());
            }
        }

        if (isKeyboardVisible) {
            inputMethodManager.hideSoftInputFromWindow(searchView.getWindowToken(), 0);
        } else {
            closeSearch();
        }
        return true;
    }

    /**
     * Return if a search is currently active.
     */
    public boolean isSearchActive() {
        return isSearchActive;
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static class PredictiveBackHandler {
        static Object register(Window window, Runnable onBackAction) {
            OnBackInvokedCallback callback = onBackAction::run;
            window.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    callback
            );
            return callback;
        }

        static void unregister(Window window, Object callbackObj) {
            if (callbackObj instanceof OnBackInvokedCallback callback) {
                window.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
            }
        }
    }
}
