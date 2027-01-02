/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2712
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 * https://github.com/MorpheApp/morphe-patches/pull/7091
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

import android.content.Context;
import android.graphics.Typeface;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.regex.Pattern;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.DependencyHint;
import app.morphe.extension.shared.settings.preference.NewSettingsIndicator;
import app.morphe.extension.shared.settings.preference.PreferenceNavigator;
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
        DependencyHint.appendTo(summaryView, item.preference);
    }

    protected void bindRegularViewHolder(BaseSearchResultItem item, RegularViewHolder holder, View view) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView,
                searchViewController.getCurrentQueryPattern());
        setupPreferenceView(view, holder.titleView, holder.summaryView, prefItem.preference,
                () -> handlePreferenceClick(prefItem),
                () -> showPreference(item));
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
                    boolean newState = !switchPref.isChecked();
                    switchPref.setChecked(newState);
                    holder.switchWidget.setChecked(newState);
                    if (switchPref.getOnPreferenceChangeListener() != null) {
                        switchPref.getOnPreferenceChangeListener().onPreferenceChange(switchPref, newState);
                    }
                    // Toggled without a click on the preference.
                    NewSettingsIndicator.markSeen(switchPref);
                    notifyDataSetChanged();
                },
                () -> showPreference(item));
        holder.switchWidget.setEnabled(switchPref.isEnabled());
    }

    protected void bindColorViewHolder(BaseSearchResultItem item, ColorViewHolder holder, View view) {
        BaseSearchResultItem.PreferenceSearchItem prefItem = (BaseSearchResultItem.PreferenceSearchItem) item;
        bindTitleAndSummary(prefItem, holder.titleView, holder.summaryView,
                searchViewController.getCurrentQueryPattern());
        ColorDot.applyColorDot(holder.colorDot, prefItem.getColor(), prefItem.preference.isEnabled());
        searchViewController.bindColorDot(holder.colorDot, prefItem.preference);
        setupPreferenceView(view, holder.titleView, holder.summaryView, prefItem.preference,
                () -> handlePreferenceClick(prefItem),
                () -> showPreference(item));
    }

    protected void bindGroupHeaderViewHolder(BaseSearchResultItem item, GroupHeaderViewHolder holder, View view) {
        holder.pathView.setText(item.getDisplayTitle(null));
        view.setOnClickListener(v -> openScreen((BaseSearchResultItem.GroupHeaderItem) item));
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
        view.setOnClickListener(v -> {
            if (enabled) {
                onClickAction.run();
            } else {
                DependencyHint.openDependency(preference, this::showPreference);
            }
        });
        view.setOnLongClickListener(v -> {
            onLongClickAction.run();
            return true;
        });
    }

    /**
     * Opens the screen of the item and highlights its preference.
     */
    private void showPreference(BaseSearchResultItem item) {
        // No navigation for URL_LINK items.
        if (item.preferenceType != BaseSearchResultItem.ViewType.URL_LINK
                && item instanceof BaseSearchResultItem.PreferenceSearchItem prefItem) {
            showPreference(prefItem.preference);
        }
    }

    private void showPreference(Preference preference) {
        uncoverScreen(PreferenceNavigator.getScreen(preference));
        fragment.getNavigator().show(preference);
    }

    /**
     * Opens the screen with the items below the header.
     */
    private void openScreen(BaseSearchResultItem.GroupHeaderItem header) {
        if (header.firstItem instanceof BaseSearchResultItem.PreferenceSearchItem prefItem) {
            PreferenceScreen screen = PreferenceNavigator.getScreen(prefItem.preference);
            if (screen != null) {
                uncoverScreen(screen);
                fragment.getNavigator().open(screen);
            }
        }
    }

    /**
     * Closes the search if it is shown over the screen. Any other screen opens on top of the search.
     */
    private void uncoverScreen(@Nullable PreferenceScreen screen) {
        PreferenceScreen subPage = searchViewController.getSubPage();
        if (screen == (subPage != null ? subPage : fragment.getPreferenceScreenForSearch())) {
            searchViewController.closeSearch();
        } else {
            // Otherwise the list of the screen is first laid out above the keyboard.
            searchViewController.inputMethodManager.hideSoftInputFromWindow(
                    searchViewController.searchView.getWindowToken(), 0);
        }
    }

    /**
     * Clicks the preference of a result row, carrying the query highlighting into a list dialog.
     */
    private void handlePreferenceClick(BaseSearchResultItem.PreferenceSearchItem item) {
        if (item.preference instanceof CustomDialogListPreference listPref) {
            // Cleared by the preference itself once its dialog is dismissed.
            CharSequence[] highlightedEntries =
                    item.getHighlightedEntries(searchViewController.getCurrentQueryPattern());
            if (highlightedEntries != null) {
                listPref.setHighlightedEntriesForDialog(highlightedEntries);
            }
        }

        AbstractPreferenceFragment.performClick(item.preference, fragment.getPreferenceScreenForSearch());
        // The click can remove the new setting dot of the title.
        notifyDataSetChanged();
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
