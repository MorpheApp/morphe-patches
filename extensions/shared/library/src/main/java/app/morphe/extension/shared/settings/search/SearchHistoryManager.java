package app.morphe.extension.shared.settings.search;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedList;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.BulletPointPreference;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Manager for search history functionality.
 */
@SuppressWarnings("unused")
public class SearchHistoryManager {
    /**
     * Interface for handling history item selection.
     */
    private static final int MAX_HISTORY_SIZE = 5;  // Maximum history items stored.

    private static final int ID_CLEAR_HISTORY_BUTTON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "clear_history_button");
    private static final int ID_HISTORY_TEXT = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "history_text");
    private static final int ID_HISTORY_ICON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "history_icon");
    private static final int ID_DELETE_ICON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "delete_icon");
    private static final int ID_EMPTY_HISTORY_TITLE = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "empty_history_title");
    private static final int ID_EMPTY_HISTORY_SUMMARY = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "empty_history_summary");
    private static final int ID_SEARCH_HISTORY_HEADER = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "search_history_header");
    private static final int ID_SEARCH_TIPS_TITLE = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_settings_search_tips_title");
    private static final int ID_SEARCH_TIPS_SUMMARY = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_settings_search_tips_summary");
    private static final int LAYOUT_MORPHE_PREFERENCE_SEARCH_HISTORY_SCREEN = ResourceUtils.getIdentifierOrThrow(
            ResourceType.LAYOUT, "morphe_preference_search_history_screen");
    private static final int LAYOUT_MORPHE_PREFERENCE_SEARCH_HISTORY_ITEM = ResourceUtils.getIdentifierOrThrow(
            ResourceType.LAYOUT, "morphe_preference_search_history_item");
    private static final int ID_SEARCH_HISTORY_LIST = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "search_history_list");
    private static final int ID_SEARCH_REMOVE_ICON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_search_remove");
    private static final int ID_SEARCH_REMOVE_ICON_BOLD = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_search_remove_bold");
    private static final int ID_SEARCH_ARROW_TIME_ICON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_arrow_time");
    private static final int ID_SEARCH_ARROW_TIME_ICON_BOLD = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_arrow_time_bold");

    private final Deque<String> searchHistory;
    private final Activity activity;
    private final SearchHistoryAdapter searchHistoryAdapter;
    private final boolean showSettingsSearchHistory;
    private final FrameLayout searchHistoryContainer;
    /**
     * Holds a view above the history, such as the guide of the search assistant.
     */
    private final FrameLayout headerContainer;

    public interface OnSelectHistoryItemListener {
        void onSelectHistoryItem(String query);
    }

    /**
     * Constructor for SearchHistoryManager.
     *
     * @param activity                  The parent activity.
     * @param overlayContainer          The overlay container to hold the search history container.
     * @param onSelectHistoryItemAction Callback for when a history item is selected.
     */
    SearchHistoryManager(Activity activity, FrameLayout overlayContainer,
                         OnSelectHistoryItemListener onSelectHistoryItemAction) {
        this.activity = activity;
        this.showSettingsSearchHistory = SharedSettings.SETTINGS_SEARCH_HISTORY.get();
        this.searchHistory = new LinkedList<>();

        // Initialize search history from settings.
        if (showSettingsSearchHistory) {
            String entries = SharedSettings.SETTINGS_SEARCH_ENTRIES.get();
            if (!entries.isBlank()) {
                // Imports can carry far more than the saved size limit, including blank
                // segments. Entries are newest first, so keep the first MAX_HISTORY_SIZE
                // non-blank ones and stop there instead of splitting the whole value.
                int start = 0;
                while (searchHistory.size() < MAX_HISTORY_SIZE) {
                    int entryEnd = entries.indexOf('\n', start);
                    String entry = (entryEnd == -1)
                            ? entries.substring(start) : entries.substring(start, entryEnd);
                    if (!entry.isBlank()) {
                        searchHistory.add(entry);
                    }
                    if (entryEnd == -1) break;
                    start = entryEnd + 1;
                }
            }
        } else {
            // Clear old saved history if the feature is disabled.
            SharedSettings.SETTINGS_SEARCH_ENTRIES.resetToDefault();
        }

        // Create search history container.
        this.searchHistoryContainer = new FrameLayout(activity);
        searchHistoryContainer.setVisibility(View.GONE);

        // Inflate search history layout.
        LayoutInflater inflater = LayoutInflater.from(activity);
        View historyView = inflater.inflate(LAYOUT_MORPHE_PREFERENCE_SEARCH_HISTORY_SCREEN,
                searchHistoryContainer, false);
        searchHistoryContainer.addView(historyView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Add history container to overlay.
        FrameLayout.LayoutParams overlayParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        overlayParams.gravity = Gravity.TOP;
        overlayContainer.addView(searchHistoryContainer, overlayParams);

        // Find the LinearLayout for the history list within the container.
        LinearLayout searchHistoryListView = searchHistoryContainer.findViewById(ID_SEARCH_HISTORY_LIST);
        if (searchHistoryListView == null) {
            throw new IllegalStateException("Search history list view not found in container");
        }

        // Set up history adapter. Use a copy of the search history.
        this.searchHistoryAdapter = new SearchHistoryAdapter(activity, searchHistoryListView,
                new ArrayList<>(searchHistory), onSelectHistoryItemAction);

        // Set up clear history button.
        TextView clearHistoryButton = searchHistoryContainer.findViewById(ID_CLEAR_HISTORY_BUTTON);
        clearHistoryButton.setText(str("morphe_settings_search_clear_history"));
        clearHistoryButton.setOnClickListener(v -> createAndShowDialog(
                str("morphe_settings_search_clear_history"),
                str("morphe_settings_search_clear_history_message"),
                this::clearAllSearchHistory
        ));

        TextView historyHeader = searchHistoryContainer.findViewById(ID_SEARCH_HISTORY_HEADER);
        historyHeader.setText(str("morphe_settings_search_recent_searches"));

        headerContainer = new FrameLayout(activity);
        headerContainer.setVisibility(View.GONE);
        ((ViewGroup) historyHeader.getParent()).addView(headerContainer, 0);
        if (!showSettingsSearchHistory) {
            // Only the header view is shown.
            ViewGroup content = (ViewGroup) historyHeader.getParent();
            for (int i = 0, count = content.getChildCount(); i < count; i++) {
                View child = content.getChildAt(i);
                if (child != headerContainer) {
                    child.setVisibility(View.GONE);
                }
            }
        }

        // Set up search tips.
        TextView tipsTitle = historyView.findViewById(ID_SEARCH_TIPS_TITLE);
        tipsTitle.setText(str("morphe_settings_search_tips_title"));
        CharSequence text = BulletPointPreference.formatIntoBulletPoints(
                str("morphe_settings_search_tips_summary"));
        TextView tipsSummary = historyView.findViewById(ID_SEARCH_TIPS_SUMMARY);
        tipsSummary.setText(text);
    }

    /**
     * Shows search history screen - either with history items or empty history message.
     */
    public void showSearchHistory() {
        if (!showSettingsSearchHistory) {
            if (headerContainer.getVisibility() == View.VISIBLE) {
                searchHistoryContainer.setVisibility(View.VISIBLE);
            }
            return;
        }

        // Find all view elements.
        TextView emptyHistoryTitle = searchHistoryContainer.findViewById(ID_EMPTY_HISTORY_TITLE);
        TextView emptyHistorySummary = searchHistoryContainer.findViewById(ID_EMPTY_HISTORY_SUMMARY);
        TextView historyHeader = searchHistoryContainer.findViewById(ID_SEARCH_HISTORY_HEADER);
        LinearLayout historyList = searchHistoryContainer.findViewById(ID_SEARCH_HISTORY_LIST);
        TextView clearHistoryButton = searchHistoryContainer.findViewById(ID_CLEAR_HISTORY_BUTTON);

        if (searchHistory.isEmpty()) {
            // Show empty history state.
            emptyHistoryTitle.setVisibility(View.VISIBLE);
            emptyHistoryTitle.setText(str("morphe_settings_search_empty_history_title"));
            emptyHistorySummary.setVisibility(View.VISIBLE);
            emptyHistorySummary.setText(str("morphe_settings_search_empty_history_summary"));
            historyHeader.setVisibility(View.GONE);
            historyList.setVisibility(View.GONE);
            clearHistoryButton.setVisibility(View.GONE);
        } else {
            // Show history list state.
            emptyHistoryTitle.setVisibility(View.GONE);
            emptyHistorySummary.setVisibility(View.GONE);
            historyHeader.setVisibility(View.VISIBLE);
            historyList.setVisibility(View.VISIBLE);
            clearHistoryButton.setVisibility(View.VISIBLE);

            // Update adapter with current history.
            searchHistoryAdapter.clear();
            searchHistoryAdapter.addAll(searchHistory);
            searchHistoryAdapter.notifyDataSetChanged();
        }

        // Show the search history container.
        searchHistoryContainer.setVisibility(View.VISIBLE);
    }

    /**
     * @param view Shown above the history, or null for none.
     */
    void setHeaderView(@Nullable View view) {
        if (headerContainer.getChildCount() == 1 && headerContainer.getChildAt(0) == view) {
            return;
        }
        headerContainer.removeAllViews();
        if (view != null) {
            if (view.getParent() instanceof ViewGroup parent) {
                parent.removeView(view);
            }
            headerContainer.addView(view);
        }
        headerContainer.setVisibility(view != null ? View.VISIBLE : View.GONE);
    }

    /**
     * Saves a search query to the history, maintaining the size limit.
     */
    public void saveSearchQuery(String query) {
        if (!showSettingsSearchHistory) return;

        searchHistory.remove(query); // Remove if already exists to update position.
        searchHistory.addFirst(query); // Add to the most recent.

        // Remove ancient entries.
        while (searchHistory.size() > MAX_HISTORY_SIZE) {
            String last = searchHistory.removeLast();
            Logger.printDebug(() -> "Removing search history query: " + last);
        }

        saveSearchHistory();
    }

    /**
     * Saves the search history to shared preferences.
     */
    protected void saveSearchHistory() {
        Logger.printDebug(() -> "Saving search history: " + searchHistory);
        SharedSettings.SETTINGS_SEARCH_ENTRIES.save(String.join("\n", searchHistory));
    }

    /**
     * Clears all search history.
     */
    public void clearAllSearchHistory() {
        searchHistory.clear();
        saveSearchHistory();
        searchHistoryAdapter.clear();
        searchHistoryAdapter.notifyDataSetChanged();
        showSearchHistory();
    }

    /**
     * Checks if search history feature is enabled.
     */
    public boolean isSearchHistoryEnabled() {
        return showSettingsSearchHistory;
    }


    /**
     * Hides the search history container.
     */
    public void hideSearchHistoryContainer() {
        searchHistoryContainer.setVisibility(View.GONE);
    }

    /**
     * Creates and shows a dialog with the specified title, message, and confirmation action.
     *
     * @param title            The title of the dialog.
     * @param message          The message to display in the dialog.
     * @param confirmAction    The action to perform when the dialog is confirmed.
     */
    protected void createAndShowDialog(String title, String message, Runnable confirmAction) {
        CustomDialog customDialog = new CustomDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setOkButton(confirmAction)
                .setCancelButton()
                .build();

        Dialog dialog = customDialog.getDialog();
        dialog.setCancelable(true);
        dialog.show();
    }


    /**
     * Custom adapter for search history items.
     */
    protected class SearchHistoryAdapter {
        protected final Collection<String> history;
        protected final LayoutInflater inflater;
        protected final LinearLayout container;
        protected final OnSelectHistoryItemListener onSelectHistoryItemListener;

        public SearchHistoryAdapter(Context context, LinearLayout container, Collection<String> history,
                                    OnSelectHistoryItemListener listener) {
            this.history = history;
            this.inflater = LayoutInflater.from(context);
            this.container = container;
            this.onSelectHistoryItemListener = listener;
        }

        /**
         * Updates the container with current history items.
         */
        public void notifyDataSetChanged() {
            container.removeAllViews();
            for (String query : history) {
                View view = inflater.inflate(LAYOUT_MORPHE_PREFERENCE_SEARCH_HISTORY_ITEM,
                        container, false);
                // Set click listener for main item (select query).
                view.setOnClickListener(v -> onSelectHistoryItemListener.onSelectHistoryItem(query));

                // Set history icon.
                ImageView historyIcon = view.findViewById(ID_HISTORY_ICON);
                historyIcon.setImageResource(Utils.appIsUsingBoldIcons()
                        ? ID_SEARCH_ARROW_TIME_ICON_BOLD
                        : ID_SEARCH_ARROW_TIME_ICON
                );

                TextView historyText = view.findViewById(ID_HISTORY_TEXT);
                historyText.setText(query);

                // Set click listener for delete icon.
                ImageView deleteIcon = view.findViewById(ID_DELETE_ICON);
                deleteIcon.setContentDescription(str("morphe_settings_search_remove"));

                deleteIcon.setImageResource(Utils.appIsUsingBoldIcons()
                                ? ID_SEARCH_REMOVE_ICON_BOLD
                                : ID_SEARCH_REMOVE_ICON
                );

                deleteIcon.setOnClickListener(v -> createAndShowDialog(
                        query,
                        str("morphe_settings_search_remove_message"),
                        () -> {
                            searchHistory.remove(query);
                            saveSearchHistory();
                            remove(query);
                            notifyDataSetChanged();
                        }
                ));

                container.addView(view);
            }
        }

        /**
         * Clears all views from the container and history list.
         */
        public void clear() {
            history.clear();
            container.removeAllViews();
        }

        /**
         * Adds all provided history items to the container.
         */
        public void addAll(Collection<String> items) {
            history.addAll(items);
            notifyDataSetChanged();
        }

        /**
         * Removes a query from the history and updates the container.
         */
        public void remove(String query) {
            history.remove(query);
            if (history.isEmpty()) {
                // If history is now empty, show the empty history state.
                showSearchHistory();
            } else {
                notifyDataSetChanged();
            }
        }
    }
}
