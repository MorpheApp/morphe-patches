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

import android.animation.AnimatorSet;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.lock.SettingsLockDialog;
import app.morphe.extension.shared.settings.lock.SettingsLockManager;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.NewIndicatorSpan;
import app.morphe.extension.shared.settings.preference.NewSettingsIndicator;
import app.morphe.extension.shared.settings.preference.URLLinkPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.Dim;

/**
 * Adapter for displaying search results in overlay ListView with ViewHolder pattern.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SearchResultsAdapter extends ArrayAdapter<BaseSearchResultItem> {
    protected final LayoutInflater inflater;
    protected final BaseSearchViewController.BasePreferenceFragment fragment;
    protected final BaseSearchViewController searchViewController;
    protected AnimatorSet currentAnimator;

    protected static final int BLINK_DURATION = 400;
    protected static final int PAUSE_BETWEEN_BLINKS = 100;

    protected static final int ID_PREFERENCE_TITLE = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "preference_title");
    protected static final int ID_PREFERENCE_SUMMARY = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "preference_summary");
    protected static final int ID_PREFERENCE_SWITCH = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "preference_switch");
    protected static final int ID_PREFERENCE_COLOR_DOT = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "preference_color_dot");

    protected static class RegularViewHolder {
        TextView titleView;
        TextView summaryView;
    }

    protected static class SwitchViewHolder {
        TextView titleView;
        TextView summaryView;
        Switch switchWidget;
    }

    protected static class ColorViewHolder {
        TextView titleView;
        TextView summaryView;
        View colorDot;
    }

    protected static class GroupHeaderViewHolder {
        TextView pathView;
    }

    protected static class NoResultsViewHolder {
        TextView titleView;
        TextView summaryView;
        ImageView iconView;
    }

    public SearchResultsAdapter(Context context, List<BaseSearchResultItem> items,
                                BaseSearchViewController.BasePreferenceFragment fragment,
                                BaseSearchViewController searchViewController) {
        super(context, 0, items);
        this.inflater = LayoutInflater.from(context);
        this.fragment = fragment;
        this.searchViewController = searchViewController;
    }

    @Override
    public int getItemViewType(int position) {
        BaseSearchResultItem item = getItem(position);
        if (item == null) return 0;
        // A custom view belongs to its row and must not be handed to another one.
        if (item.preferenceType == BaseSearchResultItem.ViewType.CUSTOM_VIEW) return IGNORE_ITEM_VIEW_TYPE;
        return item.preferenceType.ordinal();
    }

    @Override
    public int getViewTypeCount() {
        return BaseSearchResultItem.ViewType.values().length;
    }

    @NonNull
    @Override
    public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
        BaseSearchResultItem item = getItem(position);
        if (item == null) return new View(getContext());
        if (item instanceof BaseSearchResultItem.ViewItem viewItem) return viewItem.view;
        // Use the ViewType enum.
        BaseSearchResultItem.ViewType viewType = item.preferenceType;
        // Create or reuse preference view based on type.
        return createPreferenceView(item, convertView, viewType, parent);
    }

    @Override
    public boolean isEnabled(int position) {
        BaseSearchResultItem item = getItem(position);
        // Disable for NO_RESULTS items to prevent ripple/selection.
        // Custom views handle their own clicks.
        return item != null && item.preferenceType != BaseSearchResultItem.ViewType.NO_RESULTS
                && item.preferenceType != BaseSearchResultItem.ViewType.CUSTOM_VIEW;
    }

    /**
     * Creates or reuses a view for the given SearchResultItem.
     * <p>
     * Thanks to {@link #getItemViewType(int)} and {@link #getViewTypeCount()}, ListView knows
     * how many different row types exist and keeps a separate "recycling pool" for each.
     * That means convertView passed here is ALWAYS of the correct type for this position.
     * So only need to check if (view == null), and if so - inflate a new layout and create the proper ViewHolder.
     */
    protected View createPreferenceView(BaseSearchResultItem item, View convertView,
                                        BaseSearchResultItem.ViewType viewType, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = inflateViewForType(viewType, parent);
            createViewHolderForType(view, viewType);
        }

        // Retrieve the cached ViewHolder.
        Object holder = view.getTag();
        bindDataToViewHolder(item, holder, viewType, view);
        return view;
    }

    protected View inflateViewForType(BaseSearchResultItem.ViewType viewType, ViewGroup parent) {
        if (viewType == BaseSearchResultItem.ViewType.GROUP_HEADER) {
            return createGroupHeaderView(parent.getContext());
        }
        return inflater.inflate(viewType.getLayoutResourceId(), parent, false);
    }

    private static TextView createGroupHeaderView(Context context) {
        TextView view = new TextView(context);
        view.setPadding(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp4);
        ThemeUtils.setThemeTextStyle(view, android.R.attr.textAppearanceSmall,
                android.R.attr.textColorTertiary);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        view.setTypeface(view.getTypeface(), Typeface.ITALIC);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setMaxLines(1);
        view.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackground));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    protected void createViewHolderForType(View view, BaseSearchResultItem.ViewType viewType) {
        switch (viewType) {
            case REGULAR, LIST, URL_LINK -> {
                RegularViewHolder regularHolder = new RegularViewHolder();
                regularHolder.titleView = view.findViewById(ID_PREFERENCE_TITLE);
                regularHolder.summaryView = view.findViewById(ID_PREFERENCE_SUMMARY);
                view.setTag(regularHolder);
            }
            case SWITCH -> {
                SwitchViewHolder switchHolder = new SwitchViewHolder();
                switchHolder.titleView = view.findViewById(ID_PREFERENCE_TITLE);
                switchHolder.summaryView = view.findViewById(ID_PREFERENCE_SUMMARY);
                switchHolder.switchWidget = view.findViewById(ID_PREFERENCE_SWITCH);
                view.setTag(switchHolder);
            }
            case COLOR_PICKER -> {
                ColorViewHolder colorHolder = new ColorViewHolder();
                colorHolder.titleView = view.findViewById(ID_PREFERENCE_TITLE);
                colorHolder.summaryView = view.findViewById(ID_PREFERENCE_SUMMARY);
                colorHolder.colorDot = view.findViewById(ID_PREFERENCE_COLOR_DOT);
                view.setTag(colorHolder);
            }
            case GROUP_HEADER -> {
                GroupHeaderViewHolder groupHolder = new GroupHeaderViewHolder();
                groupHolder.pathView = (TextView) view;
                view.setTag(groupHolder);
            }
            case NO_RESULTS -> {
                NoResultsViewHolder noResultsHolder = new NoResultsViewHolder();
                noResultsHolder.titleView = view.findViewById(ID_PREFERENCE_TITLE);
                noResultsHolder.summaryView = view.findViewById(ID_PREFERENCE_SUMMARY);
                noResultsHolder.iconView = view.findViewById(android.R.id.icon);
                view.setTag(noResultsHolder);
            }
            default -> throw new IllegalStateException("Unknown viewType: " + viewType);
        }
    }

    protected void bindDataToViewHolder(BaseSearchResultItem item, Object holder,
                                        BaseSearchResultItem.ViewType viewType, View view) {
        switch (viewType) {
            case REGULAR, URL_LINK, LIST -> bindRegularViewHolder(item, (RegularViewHolder) holder, view);
            case SWITCH -> bindSwitchViewHolder(item, (SwitchViewHolder) holder, view);
            case COLOR_PICKER -> bindColorViewHolder(item, (ColorViewHolder) holder, view);
            case GROUP_HEADER -> bindGroupHeaderViewHolder(item, (GroupHeaderViewHolder) holder, view);
            case NO_RESULTS -> bindNoResultsViewHolder(item, (NoResultsViewHolder) holder);
            default -> throw new IllegalStateException("Unknown viewType: " + viewType);
        }
    }

    /**
     * Fills the title and summary from the preference as it is right now.
     *
     * @param queryPattern The query to highlight, or null to show the text as is.
     */
    private void bindTitleAndSummary(BaseSearchResultItem.PreferenceSearchItem item, TextView titleView,
                                     TextView summaryView, @Nullable Pattern queryPattern) {
        CharSequence summary = item.getDisplaySummary(queryPattern);
        titleView.setText(item.getDisplayTitle(queryPattern));
        summaryView.setText(summary);
        summaryView.setVisibility(Utils.isEmpty(summary) ? View.GONE : View.VISIBLE);
    }

    protected void bindRegularViewHolder(BaseSearchResultItem item, RegularViewHolder holder, View view) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView,
                searchViewController.getCurrentQueryPattern());
        setupPreferenceView(view, holder.titleView, holder.summaryView, prefItem.preference,
                () -> handlePreferenceClick(prefItem),
                () -> navigateAndScrollToPreference(item));
    }

    protected void bindSwitchViewHolder(BaseSearchResultItem item, SwitchViewHolder holder, View view) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        SwitchPreference switchPref = (SwitchPreference) prefItem.preference;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView,
                searchViewController.getCurrentQueryPattern());
        holder.switchWidget.setBackground(null); // Remove ripple/highlight.
        // Sync switch state with preference without animation.
        boolean currentState = switchPref.isChecked();
        if (holder.switchWidget.isChecked() != currentState) {
            holder.switchWidget.setChecked(currentState);
            holder.switchWidget.jumpDrawablesToCurrentState();
        }
        setupPreferenceView(view, holder.titleView, holder.summaryView, switchPref,
                () -> {
                    String targetKey = findChallengeTargetKey(switchPref, item.navigationKeys);
                    if (targetKey != null) {
                        holder.switchWidget.setChecked(switchPref.isChecked());
                        showUnlockChallenge(switchPref, targetKey,
                                () -> applySwitchToggle(switchPref, holder),
                                () -> holder.switchWidget.setChecked(switchPref.isChecked()));
                        return;
                    }
                    applySwitchToggle(switchPref, holder);
                },
                () -> navigateAndScrollToPreference(item));
        holder.switchWidget.setEnabled(switchPref.isEnabled());
    }

    private void applySwitchToggle(SwitchPreference switchPref, SwitchViewHolder holder) {
        final boolean newState = !switchPref.isChecked();
        switchPref.setChecked(newState);
        holder.switchWidget.setChecked(newState);
        if (switchPref.getOnPreferenceChangeListener() != null) {
            switchPref.getOnPreferenceChangeListener().onPreferenceChange(switchPref, newState);
        }
        // Toggled without a click on the preference.
        NewSettingsIndicator.markSeen(switchPref);
        notifyDataSetChanged();
    }

    protected void bindColorViewHolder(BaseSearchResultItem item, ColorViewHolder holder, View view) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView,
                searchViewController.getCurrentQueryPattern());
        ColorDot.applyColorDot(holder.colorDot, prefItem.getColor(), prefItem.preference.isEnabled());
        searchViewController.bindColorDot(holder.colorDot, prefItem.preference);
        setupPreferenceView(view, holder.titleView, holder.summaryView, prefItem.preference,
                () -> handlePreferenceClick(prefItem),
                () -> navigateAndScrollToPreference(item));
    }

    protected void bindGroupHeaderViewHolder(BaseSearchResultItem item, GroupHeaderViewHolder holder, View view) {
        holder.pathView.setText(item.getDisplayTitle(null));
        view.setOnClickListener(v -> navigateToTargetScreen(item));
    }

    protected void bindNoResultsViewHolder(BaseSearchResultItem item, NoResultsViewHolder holder) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView, null);
        holder.iconView.setImageDrawable(BaseSearchViewController.getSearchIconDrawable());
    }

    /**
     * Sets up a preference view with click listeners and proper enabled state handling.
     */
    protected void setupPreferenceView(View view, TextView titleView, TextView summaryView, Preference preference,
                                       Runnable onClickAction, Runnable onLongClickAction) {
        boolean enabled = preference.isEnabled();

        // To enable long-click navigation for disabled settings, manually control the enabled state of the title
        // and summary and disable the ripple effect instead of using 'view.setEnabled(enabled)'.

        titleView.setEnabled(enabled);
        summaryView.setEnabled(enabled);

        if (!enabled) view.setBackground(null); // Disable ripple effect.

        // In light mode, alpha 0.5 is applied to a disabled title automatically,
        // but in dark mode it needs to be applied manually.
        if (Utils.isDarkModeEnabled()) {
            titleView.setAlpha(enabled ? 1.0f : ColorPickerPreference.DISABLED_ALPHA);
        }
        // Set up click and long-click listeners.
        view.setOnClickListener(enabled ? v -> onClickAction.run() : null);
        view.setOnLongClickListener(v -> {
            onLongClickAction.run();
            return true;
        });
    }

    /**
     * Navigates to the settings screen containing the given search result item and triggers scrolling.
     */
    public void navigateAndScrollToPreference(BaseSearchResultItem item) {
        navigateAndScrollToPreference(item, false);
    }

    public void navigateAndScrollToPreferenceAccurately(BaseSearchResultItem item) {
        navigateAndScrollToPreference(item, true);
    }

    private void navigateAndScrollToPreference(BaseSearchResultItem item, boolean accurateScrolling) {
        // No navigation for URL_LINK items.
        if (item.preferenceType == BaseSearchResultItem.ViewType.URL_LINK) return;

        PreferenceScreen targetScreen = navigateToTargetScreen(item,
                () -> navigateAndScrollToPreference(item, accurateScrolling));
        if (targetScreen == null) return;
        if (!(item instanceof BaseSearchResultItem.PreferenceSearchItem prefItem)) return;

        Preference targetPreference = prefItem.preference;

        PreferenceScreen subPage = searchViewController.getSubPage();
        if (targetScreen == fragment.getPreferenceScreenForSearch() || targetScreen == subPage) {
            searchViewController.closeSearch();
        }

        // The view of the fragment is not shown while searching on a sub-page.
        View postView = subPage != null
                ? subPage.getDialog().getWindow().getDecorView()
                : fragment.getView();
        postView.post(() -> {
            ListView listView = targetScreen == fragment.getPreferenceScreenForSearch()
                    ? getPreferenceListView()
                    : targetScreen.getDialog().findViewById(android.R.id.list);

            if (listView == null) return;

            int targetPosition = findPreferencePosition(targetPreference, listView);
            if (targetPosition == -1) return;

            if (accurateScrolling) {
                scrollPreferenceToTop(listView, targetPosition, 8);
                return;
            }

            int firstVisible = listView.getFirstVisiblePosition();
            int lastVisible = listView.getLastVisiblePosition();

            if (targetPosition >= firstVisible && targetPosition <= lastVisible) {
                // The preference is already visible, but still scroll it to the bottom of the list for consistency.
                View child = listView.getChildAt(targetPosition - firstVisible);
                if (child != null) {
                    // Calculate how much to scroll so the item is aligned at the bottom.
                    int scrollAmount = child.getBottom() - listView.getHeight();
                    if (scrollAmount > 0) {
                        // Perform smooth scroll animation for better user experience.
                        listView.smoothScrollBy(scrollAmount, 300);
                    }
                }
                // Highlight the preference once it is positioned.
                highlightPreferenceAtPosition(listView, targetPosition);
            } else {
                // The preference is outside the current visible range, scroll to it from the top.
                listView.smoothScrollToPositionFromTop(targetPosition, 0);

                Handler handler = new Handler(Looper.getMainLooper());
                // Fallback runnable in case the OnScrollListener does not trigger.
                Runnable fallback = () -> {
                    listView.setOnScrollListener(null);
                    highlightPreferenceAtPosition(listView, targetPosition);
                };
                // Post fallback with a small delay.
                handler.postDelayed(fallback, 350);

                listView.setOnScrollListener(new AbsListView.OnScrollListener() {
                    private boolean isScrolling = false;

                    @Override
                    public void onScrollStateChanged(AbsListView view, int scrollState) {
                        if (scrollState == SCROLL_STATE_TOUCH_SCROLL || scrollState == SCROLL_STATE_FLING) {
                            // Mark that scrolling has started.
                            isScrolling = true;
                        }
                        if (scrollState == SCROLL_STATE_IDLE && isScrolling) {
                            // Scrolling is finished, cleanup listener and cancel fallback.
                            isScrolling = false;
                            listView.setOnScrollListener(null);
                            handler.removeCallbacks(fallback);
                            // Highlight the target preference when scrolling is done.
                            highlightPreferenceAtPosition(listView, targetPosition);
                        }
                    }

                    @Override
                    public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {}
                });
            }
        });
    }

    private void scrollPreferenceToTop(ListView listView, int targetPosition, int attemptsLeft) {
        if (attemptsLeft <= 0) {
            highlightPreferenceAtPosition(listView, targetPosition);
            return;
        }

        int firstVisible = listView.getFirstVisiblePosition();
        int lastVisible = listView.getLastVisiblePosition();
        if (targetPosition >= firstVisible && targetPosition <= lastVisible) {
            View child = listView.getChildAt(targetPosition - firstVisible);
            if (child != null) {
                int scrollAmount = child.getTop() - listView.getListPaddingTop();
                if (scrollAmount == 0) {
                    highlightPreferenceAtPosition(listView, targetPosition);
                    return;
                }
                listView.smoothScrollBy(scrollAmount, 0);
                listView.postOnAnimation(
                        () -> scrollPreferenceToTop(listView, targetPosition, attemptsLeft - 1));
                return;
            }
        }

        listView.setSelectionFromTop(targetPosition, listView.getListPaddingTop());
        listView.postOnAnimation(() -> scrollPreferenceToTop(listView, targetPosition, attemptsLeft - 1));
    }

    /**
     * Navigates to the final PreferenceScreen using preference keys or titles as fallback.
     */
    protected PreferenceScreen navigateToTargetScreen(BaseSearchResultItem item) {
        return navigateToTargetScreen(item, null);
    }

    private PreferenceScreen navigateToTargetScreen(BaseSearchResultItem item, @Nullable Runnable onUnlocked) {
        PreferenceScreen currentScreen = fragment.getPreferenceScreenForSearch();
        Preference targetPref = null;

        // Try key-based navigation first.
        if (item.navigationKeys != null && !item.navigationKeys.isEmpty()) {
            String finalKey = item.navigationKeys.get(item.navigationKeys.size() - 1);
            targetPref = findPreferenceByKey(currentScreen, finalKey);
        }

        // Fallback to title-based navigation.
        if (targetPref == null && Utils.isNotEmpty(item.navigationPath)) {
            String[] pathSegments = item.navigationPath.split(" > ");
            String finalSegment = pathSegments[pathSegments.length - 1].trim();
            if (Utils.isNotEmpty(finalSegment)) {
                targetPref = findPreferenceByTitle(currentScreen, finalSegment);
            }
        }

        if (targetPref instanceof PreferenceScreen targetScreen) {
            // The sub-page of the search is already open.
            if (targetScreen != searchViewController.getSubPage()) {
                String targetKey = findChallengeTargetKey(targetScreen, item.navigationKeys);
                if (targetKey != null) {
                    showUnlockChallenge(targetScreen, targetKey,
                            onUnlocked != null ? onUnlocked : () -> handlePreferenceClick(targetScreen),
                            null);
                    return null;
                }
                handlePreferenceClick(targetScreen);
            }
            return targetScreen;
        }

        return currentScreen;
    }

    /**
     * Recursively searches for a preference by title in a preference group.
     */
    protected Preference findPreferenceByTitle(PreferenceGroup group, String title) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference pref = group.getPreference(i);
            CharSequence prefTitle = NewIndicatorSpan.removeFrom(pref.getTitle());
            if (prefTitle != null && (prefTitle.toString().trim().equalsIgnoreCase(title)
                    || normalizeString(prefTitle.toString()).equals(normalizeString(title)))) {
                return pref;
            }
            if (pref instanceof PreferenceGroup) {
                Preference found = findPreferenceByTitle((PreferenceGroup) pref, title);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Normalizes string for comparison (removes extra characters, spaces etc.).
     */
    protected String normalizeString(String input) {
        if (Utils.isEmpty(input)) return "";
        return input.trim().toLowerCase(Locale.getDefault()).replaceAll("\\s+", " ").replaceAll("[^\\w\\s]", "");
    }

    /**
     * Gets the ListView from the PreferenceFragment.
     */
    protected ListView getPreferenceListView() {
        View fragmentView = fragment.getView();
        if (fragmentView != null) {
            ListView listView = findListViewInViewGroup(fragmentView);
            if (listView != null) {
                return listView;
            }
        }
        return fragment.getActivity().findViewById(android.R.id.list);
    }

    /**
     * Recursively searches for a ListView in a ViewGroup.
     */
    protected ListView findListViewInViewGroup(View view) {
        if (view instanceof ListView) {
            return (ListView) view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                ListView result = findListViewInViewGroup(group.getChildAt(i));
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    /**
     * Finds the position of a preference in the ListView adapter.
     */
    protected int findPreferencePosition(Preference targetPreference, ListView listView) {
        ListAdapter adapter = listView.getAdapter();
        if (adapter == null) {
            return -1;
        }

        for (int i = 0, count = adapter.getCount(); i < count; i++) {
            Object item = adapter.getItem(i);
            if (item == targetPreference) {
                return i;
            }
            if (item instanceof Preference pref && targetPreference.getKey() != null) {
                if (targetPreference.getKey().equals(pref.getKey())) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * Highlights a preference at the specified position with a blink effect.
     */
    protected void highlightPreferenceAtPosition(ListView listView, int position) {
        int firstVisible = listView.getFirstVisiblePosition();
        if (position < firstVisible || position > listView.getLastVisiblePosition()) {
            return;
        }

        View itemView = listView.getChildAt(position - firstVisible);
        if (itemView != null) {
            blinkView(itemView);
        }
    }

    /**
     * Creates a smooth double-blink effect on a view's background without affecting the text.
     * @param view The View to apply the animation to.
     */
    protected void blinkView(View view) {
        // If a previous animation is still running, cancel it to prevent conflicts.
        if (currentAnimator != null && currentAnimator.isRunning()) {
            currentAnimator.cancel();
        }
        final int startColor = ThemeUtils.getAppBackgroundColor();
        final int highlightColor = Utils.adjustColorBrightness(
                startColor,
                Utils.isDarkModeEnabled() ? 1.25f : 0.8f
        );
        // Animator for transitioning from the start color to the highlight color.
        ObjectAnimator fadeIn = ObjectAnimator.ofObject(
                view,
                "backgroundColor",
                new ArgbEvaluator(),
                startColor,
                highlightColor
        );
        fadeIn.setDuration(BLINK_DURATION);
        // Animator to return to the start color.
        ObjectAnimator fadeOut = ObjectAnimator.ofObject(
                view,
                "backgroundColor",
                new ArgbEvaluator(),
                highlightColor,
                startColor
        );
        fadeOut.setDuration(BLINK_DURATION);

        currentAnimator = new AnimatorSet();
        // Create the sequence: fadeIn -> fadeOut -> (pause) -> fadeIn -> fadeOut.
        AnimatorSet firstBlink = new AnimatorSet();
        firstBlink.playSequentially(fadeIn, fadeOut);
        AnimatorSet secondBlink = new AnimatorSet();
        secondBlink.playSequentially(fadeIn.clone(), fadeOut.clone()); // Use clones for the second blink.

        currentAnimator.play(secondBlink).after(firstBlink).after(PAUSE_BETWEEN_BLINKS);
        currentAnimator.start();
    }

    /**
     * Recursively finds a preference by key in a preference group.
     */
    protected Preference findPreferenceByKey(PreferenceGroup group, String key) {
        if (group == null || Utils.isEmpty(key)) {
            return null;
        }

        // First search on current level.
        for (int i = 0, count = group.getPreferenceCount(); i < count; i++) {
            Preference pref = group.getPreference(i);
            if (key.equals(pref.getKey())) {
                return pref;
            }
            if (pref instanceof PreferenceGroup) {
                Preference found = findPreferenceByKey((PreferenceGroup) pref, key);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Clicks the preference of a result row, carrying the query highlighting into a list dialog.
     */
    private void handlePreferenceClick(BaseSearchResultItem.PreferenceSearchItem item) {
        String targetKey = findChallengeTargetKey(item.preference, item.navigationKeys);
        if (targetKey != null) {
            showUnlockChallenge(item.preference, targetKey, () -> executePreferenceClick(item), null);
            return;
        }
        executePreferenceClick(item);
    }

    private void executePreferenceClick(BaseSearchResultItem.PreferenceSearchItem item) {
        if (item.preference instanceof CustomDialogListPreference listPref) {
            // Cleared by the preference itself once its dialog is dismissed.
            CharSequence[] highlightedEntries =
                    item.getHighlightedEntries(searchViewController.getCurrentQueryPattern());
            if (highlightedEntries != null) {
                listPref.setHighlightedEntriesForDialog(highlightedEntries);
            }
        }

        handlePreferenceClick(item.preference);
        // The click can remove the new setting dot of the title.
        notifyDataSetChanged();
    }

    @Nullable
    private String findChallengeTargetKey(@Nullable Preference preference, @Nullable List<String> navigationKeys) {
        if (preference == null || !SettingsLockManager.isLockActive()) {
            return null;
        }
        return SettingsLockManager.findChallengeTargetKey(
                preference, fragment.getPreferenceScreenForSearch(), navigationKeys);
    }

    private void showUnlockChallenge(Preference preference,
                                     String targetKey,
                                     Runnable onUnlocked,
                                     @Nullable Runnable onCancelled) {
        Activity activity = fragment.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            if (onCancelled != null) {
                onCancelled.run();
            }
            return;
        }
        CharSequence rawTitle = NewIndicatorSpan.removeFrom(preference.getTitle());
        String title = rawTitle != null ? rawTitle.toString() : null;
        SettingsLockDialog.showUnlockDialog(activity, title, targetKey, () -> {
            SettingsLockManager.markKeyUnlocked(targetKey);
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                onUnlocked.run();
            }
        }, onCancelled);
    }

    private void handlePreferenceClick(Preference preference) {
        AbstractPreferenceFragment.performClick(preference, fragment.getPreferenceScreenForSearch());
    }

    /**
     * Checks if a preference has navigation capability (can open a new screen).
     */
    boolean hasNavigationCapability(Preference preference) {
        // PreferenceScreen always allows navigation.
        if (preference instanceof PreferenceScreen) return true;
        // URLLinkPreference does not navigate to a new screen, it opens an external URL.
        if (preference instanceof URLLinkPreference) return false;
        // Other group types that might have their own screens.
        if (preference instanceof PreferenceGroup) {
            // Check if it has its own fragment or intent.
            return preference.getIntent() != null || preference.getFragment() != null;
        }
        return false;
    }
}
