/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.preference.ListPreference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * A custom ListPreference that uses a styled custom dialog with a custom checkmark indicator,
 * supports a static summary and highlighted entries for search functionality.
 */
@SuppressWarnings({"unused", "deprecation"})
public class CustomDialogListPreference extends ListPreference implements SettingPreference {

    public static final int ID_MORPHE_CHECK_ICON = View.generateViewId();
    public static final int ID_MORPHE_CHECK_ICON_PLACEHOLDER = View.generateViewId();
    public static final int ID_MORPHE_ITEM_TEXT = View.generateViewId();
    public static final int DRAWABLE_CHECKMARK = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_custom_checkmark");
    public static final int DRAWABLE_CHECKMARK_BOLD = ResourceUtils.getIdentifierOrThrow(
            ResourceType.DRAWABLE, "morphe_settings_custom_checkmark_bold");

    @Nullable
    private Setting<?> setting;

    /**
     * If this preference saves the setting, which it leaves to a subclass that turned off persisting.
     */
    private boolean savesSetting;

    private CharSequence[] highlightedEntriesForDialog = null;
    @Nullable
    private Set<String> newEntryValues;
    @ColorInt
    private int newEntryColor;

    /**
     * Sets highlighted entries for display in the dialog.
     * These entries are used only for the current dialog and are automatically cleared.
     */
    public void setHighlightedEntriesForDialog(CharSequence[] highlightedEntries) {
        this.highlightedEntriesForDialog = highlightedEntries;
    }

    /**
     * Clears highlighted entries after the dialog is closed.
     */
    public void clearHighlightedEntriesForDialog() {
        this.highlightedEntriesForDialog = null;
    }

    /**
     * @return If an entry that was not shown before is a new option added by an update.
     *         False if the entries depend on the device, installed apps or user data.
     */
    public boolean tracksNewEntries() {
        return true;
    }

    /**
     * Sets the entry values that are shown with a dot in the dialog.
     */
    public void setNewEntryValues(@Nullable Set<String> values, @ColorInt int color) {
        this.newEntryValues = values;
        this.newEntryColor = color;
    }

    /**
     * Returns entries for display in the dialog.
     * If highlighted entries exist, they are used; otherwise, the original entries are returned.
     * New entries are shown with a dot.
     */
    protected CharSequence[] getEntriesForDialog() {
        CharSequence[] entries = highlightedEntriesForDialog != null ? highlightedEntriesForDialog : getEntries();
        CharSequence[] entryValues = getEntryValues();
        if (newEntryValues == null || entries == null || entryValues == null) {
            return entries;
        }

        // Entries can be a String[], which cannot hold the spans added here.
        CharSequence[] marked = Arrays.copyOf(entries, entries.length, CharSequence[].class);
        for (int i = 0, length = Math.min(entries.length, entryValues.length); i < length; i++) {
            if (newEntryValues.contains(entryValues[i].toString())) {
                marked[i] = NewIndicatorSpan.addTo(entries[i], newEntryColor);
            }
        }
        return marked;
    }

    /**
     * Creates a list row with a checkmark, a placeholder of the same size and a text.
     * Find the children with {@link #ID_MORPHE_CHECK_ICON},
     * {@link #ID_MORPHE_CHECK_ICON_PLACEHOLDER} and {@link #ID_MORPHE_ITEM_TEXT}.
     */
    public static LinearLayout createCheckedListItem(Context context) {
        return createCheckedListItem(context, Dim.dp12, Dim.dp24);
    }

    /**
     * A row of {@link #createCheckedListItem(Context)} with the text and checkmark in a color,
     * and the text taking the width left by any view added after it.
     */
    public static LinearLayout createCheckedListItem(Context context, @ColorInt int color) {
        LinearLayout row = createCheckedListItem(context);
        TextView text = row.findViewById(ID_MORPHE_ITEM_TEXT);
        text.setTextColor(color);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView check = row.findViewById(ID_MORPHE_CHECK_ICON);
        check.setColorFilter(color);
        return row;
    }

    /**
     * Shows the checkmark of a row of {@link #createCheckedListItem(Context)},
     * or the empty space that keeps the text of all rows aligned.
     */
    public static void setItemChecked(View row, boolean checked) {
        row.findViewById(ID_MORPHE_CHECK_ICON).setVisibility(checked ? View.VISIBLE : View.GONE);
        row.findViewById(ID_MORPHE_CHECK_ICON_PLACEHOLDER)
                .setVisibility(checked ? View.GONE : View.INVISIBLE);
    }

    /**
     * Adds a dimmed second line below the text of a row of {@link #createCheckedListItem(Context, int)}.
     */
    public static TextView addItemSummary(LinearLayout row) {
        TextView text = row.findViewById(ID_MORPHE_ITEM_TEXT);
        final int index = row.indexOfChild(text);
        LinearLayout column = new LinearLayout(row.getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        row.removeView(text);
        row.addView(column, index, text.getLayoutParams());

        TextView summary = CustomDialog.createSecondaryText(row.getContext(), "", 12);
        column.addView(text, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(summary);
        return summary;
    }

    static LinearLayout createCheckedListItem(Context context, int verticalPadding, int checkMarginEnd) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Dim.dp16, verticalPadding, Dim.dp16, verticalPadding);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView checkIcon = new ImageView(context);
        checkIcon.setId(ID_MORPHE_CHECK_ICON);
        checkIcon.setImageResource(Utils.appIsUsingBoldIcons() ? DRAWABLE_CHECKMARK_BOLD : DRAWABLE_CHECKMARK);
        checkIcon.setVisibility(View.GONE);
        row.addView(checkIcon, checkSizeParams(checkMarginEnd));

        View placeholder = new View(context);
        placeholder.setId(ID_MORPHE_CHECK_ICON_PLACEHOLDER);
        placeholder.setVisibility(View.INVISIBLE);
        row.addView(placeholder, checkSizeParams(checkMarginEnd));

        TextView itemText = new TextView(context);
        itemText.setId(ID_MORPHE_ITEM_TEXT);
        ThemeUtils.setThemeTextStyle(itemText, android.R.attr.textAppearanceListItem,
                android.R.attr.textColorPrimary);
        row.addView(itemText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return row;
    }

    private static LinearLayout.LayoutParams checkSizeParams(int marginEnd) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp24, Dim.dp24);
        params.setMarginEnd(marginEnd);
        return params;
    }

    /**
     * Custom ArrayAdapter to handle checkmark visibility.
     */
    public static class ListPreferenceArrayAdapter extends ArrayAdapter<CharSequence> {
        private static class SubViewDataContainer {
            ImageView checkIcon;
            View placeholder;
            TextView itemText;
        }

        final CharSequence[] entryValues;
        String selectedValue;
        /**
         * If the rows keep a column for the checkmark, which a list of actions has no use for.
         */
        private boolean checkColumn = true;

        public ListPreferenceArrayAdapter(Context context,
                                          CharSequence[] entries,
                                          CharSequence[] entryValues,
                                          String selectedValue) {
            super(context, 0, entries);
            this.entryValues = entryValues;
            this.selectedValue = selectedValue;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View view = convertView;
            SubViewDataContainer holder;

            if (view == null) {
                view = createCheckedListItem(getContext(), ThemeUtils.getDialogTextColor());
                holder = new SubViewDataContainer();
                holder.placeholder = view.findViewById(ID_MORPHE_CHECK_ICON_PLACEHOLDER);
                holder.itemText = view.findViewById(ID_MORPHE_ITEM_TEXT);
                holder.checkIcon = view.findViewById(ID_MORPHE_CHECK_ICON);
                view.setTag(holder);
            } else {
                holder = (SubViewDataContainer) view.getTag();
            }

            CharSequence itemText = getItem(position);
            holder.itemText.setText(itemText);

            // Show or hide checkmark and placeholder.
            String currentValue = entryValues[position].toString();
            boolean isSelected = currentValue.equals(selectedValue);
            holder.checkIcon.setVisibility(isSelected ? View.VISIBLE : View.GONE);
            holder.placeholder.setVisibility(isSelected || !checkColumn ? View.GONE : View.VISIBLE);

            return view;
        }

        public void setSelectedValue(String value) {
            this.selectedValue = value;
        }

        public CharSequence getEntryValue(int position) {
            return entryValues[position];
        }
    }

    public CustomDialogListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        PreferenceTranslations.translateEntries(this, attrs);
    }

    public CustomDialogListPreference(Context context) {
        super(context);
    }

    /**
     * Uses the title and entry arrays declared for the setting key.
     */
    public CustomDialogListPreference(Context context, Setting<?> setting) {
        this(context);

        String key = setting.key;
        setKey(key);
        this.setting = setting;
        setTitle(str(key + "_title"));
        setEntries(ResourceUtils.getStringArray(key + "_entries"));
        setEntryValues(ResourceUtils.getStringArray(key + "_entry_values"));
    }

    /**
     * Removes an entry that is not supported by this app version or the included patches.
     */
    public void removeEntry(String value) {
        final int index = findIndexOfValue(value);
        if (index < 0) return;

        List<CharSequence> entries = new ArrayList<>(Arrays.asList(getEntries()));
        List<CharSequence> values = new ArrayList<>(Arrays.asList(getEntryValues()));
        entries.remove(index);
        values.remove(index);
        setEntries(entries.toArray(new CharSequence[0]));
        setEntryValues(values.toArray(new CharSequence[0]));
    }

    @Nullable
    public Setting<?> getSetting() {
        return setting;
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        if (setting == null) {
            setting = SettingChange.findSetting(this, Setting.class);
        }
        savesSetting = SettingChange.takeOverPersisting(this, setting);

        super.onAttachedToHierarchy(preferenceManager);
        updateFromSetting();
    }

    @Override
    protected boolean persistString(String value) {
        if (!savesSetting || setting == null) {
            return super.persistString(value);
        }

        SettingChange.save(this, setting, value);
        return true;
    }

    /**
     * Shows the value of the setting, with its entry as the summary.
     */
    @Override
    public void updateFromSetting() {
        if (setting == null) {
            return;
        }

        String value = setting.get().toString();
        setValue(value);
        final int entryIndex = findIndexOfValue(value);
        if (entryIndex >= 0) {
            setSummary(getEntries()[entryIndex]);
        } else {
            // Value is not an available option.
            // User manually edited import data, or options changed and current selection is no longer available.
            // Still show the value in the summary, so it's clear that something is selected.
            setSummary(value);
        }
        setEnabled(setting.isAvailable());
    }

    /**
     * Opens the selection dialog, as if the preference row itself was tapped.
     * Allows another preference to present this list on its behalf.
     */
    public void showSelectionDialog() {
        showDialog(null);
    }

    /**
     * Creates the styled single choice dialog without showing it, for any preference.
     * Picking an entry passes its index to {@code onSelected} and dismisses the dialog.
     */
    public static Dialog createListDialog(Context context, String title,
                                          CharSequence[] entries, CharSequence[] entryValues,
                                          @Nullable String selectedValue, IntConsumer onSelected) {
        return createListDialog(context, title, entries, entryValues, selectedValue, onSelected,
                null, null);
    }

    /**
     * @param neutralText  The text of an extra button, or null for none.
     * @param neutralClick What the extra button does.
     */
    public static Dialog createListDialog(Context context, String title,
                                          CharSequence[] entries, CharSequence[] entryValues,
                                          @Nullable String selectedValue, IntConsumer onSelected,
                                          @Nullable CharSequence neutralText,
                                          @Nullable Runnable neutralClick) {
        return createListDialog(context, title, entries, entryValues, selectedValue, onSelected,
                neutralText, neutralClick, true, null);
    }

    /**
     * Creates the styled single choice dialog with a search bar above the list.
     * Typing filters the entries, and {@code onSelected} still receives the index in {@code entries}.
     *
     * @param searchHint The hint of the search bar.
     */
    public static Dialog createSearchableListDialog(Context context, String title,
                                                    CharSequence[] entries, CharSequence[] entryValues,
                                                    @Nullable String selectedValue, IntConsumer onSelected,
                                                    String searchHint) {
        return createListDialog(context, title, entries, entryValues, selectedValue, onSelected,
                null, null, true, searchHint);
    }

    /**
     * Creates the styled dialog of a list of actions without showing it. Unlike a list of choices,
     * its rows have no checkmark column, as none of them is ever the current one.
     *
     * @param title The title, which can be styled, or null for none.
     * @param onSelected Receives the index of the action tapped, and the dialog closes.
     */
    public static Dialog createActionListDialog(Context context, @Nullable CharSequence title,
                                                CharSequence[] actions, IntConsumer onSelected) {
        return createListDialog(context, title, actions, actions, null, onSelected, null, null, false, null);
    }

    private static Dialog createListDialog(Context context, @Nullable CharSequence title,
                                           CharSequence[] entries, CharSequence[] entryValues,
                                           @Nullable String selectedValue, IntConsumer onSelected,
                                           @Nullable CharSequence neutralText,
                                           @Nullable Runnable neutralClick, boolean checkColumn,
                                           @Nullable String searchHint) {
        // Create ListView.
        ListView listView = new ListView(context);
        listView.setId(android.R.id.list);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        listView.setDividerHeight(0);

        // The index in entries of each row shown, which differ while a search filters the list.
        List<Integer> shownIndexes = new ArrayList<>();
        showEntries(listView, entries, entryValues, selectedValue, checkColumn, shownIndexes, "");

        // Create the custom dialog without OK button.
        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .setCancelButton()
                .setNeutralButton(neutralText, neutralClick)
                .build();

        Dialog dialog = customDialog.getDialog();

        // Add the ListView to the main layout.
        LinearLayout.LayoutParams listViewParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1.0f
        );
        if (searchHint != null) {
            EditText searchBar = CustomDialog.createSearchBar(context, searchHint,
                    query -> showEntries(listView, entries, entryValues, selectedValue,
                            checkColumn, shownIndexes, query));
            LinearLayout.LayoutParams searchBarParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            searchBarParams.bottomMargin = Dim.dp8;
            customDialog.addContent(searchBar, searchBarParams);
        }
        customDialog.addContent(listView, listViewParams);

        // Handle item click to select value and dismiss dialog.
        listView.setOnItemClickListener((parent, view, position, id) -> {
            onSelected.accept(shownIndexes.get(position));
            dialog.dismiss();
        });

        return dialog;
    }

    /**
     * Shows the entries that contain {@code query}, and checks the selected one if it is shown.
     *
     * @param shownIndexes Receives the index in entries of each row shown.
     */
    private static void showEntries(ListView listView, CharSequence[] entries,
                                    CharSequence[] entryValues, @Nullable String selectedValue,
                                    boolean checkColumn, List<Integer> shownIndexes, String query) {
        String normalizedQuery = Utils.normalizeTextToLowercase(query);
        shownIndexes.clear();
        for (int i = 0, length = entries.length; i < length; i++) {
            if (normalizedQuery.isEmpty()
                    || Utils.normalizeTextToLowercase(entries[i]).contains(normalizedQuery)) {
                shownIndexes.add(i);
            }
        }

        final int count = shownIndexes.size();
        CharSequence[] shownEntries = new CharSequence[count];
        CharSequence[] shownValues = new CharSequence[count];
        for (int i = 0; i < count; i++) {
            shownEntries[i] = entries[shownIndexes.get(i)];
            shownValues[i] = entryValues[shownIndexes.get(i)];
        }

        ListPreferenceArrayAdapter adapter = new ListPreferenceArrayAdapter(
                listView.getContext(),
                shownEntries,
                shownValues,
                selectedValue
        );
        adapter.checkColumn = checkColumn;
        listView.setAdapter(adapter);

        // Set checked item.
        listView.clearChoices();
        if (selectedValue != null) {
            for (int i = 0; i < count; i++) {
                if (selectedValue.equals(shownValues[i].toString())) {
                    listView.setItemChecked(i, true);
                    listView.setSelection(i);
                    break;
                }
            }
        }
    }

    /**
     * @return The hint of a search bar above the list, or null for no search bar.
     */
    @Nullable
    protected String getSearchHint() {
        return null;
    }

    @Override
    protected void showDialog(Bundle state) {
        CharSequence[] entryValues = getEntryValues();

        Dialog dialog = createListDialog(
                getContext(),
                getTitle() != null ? getTitle().toString() : "",
                getEntriesForDialog(),
                entryValues,
                getValue(),
                position -> {
                    String selectedValue = entryValues[position].toString();
                    if (callChangeListener(selectedValue)) {
                        setValue(selectedValue);

                        // Update summaries from the original entries (without highlighting).
                        CharSequence[] originalEntries = getEntries();
                        if (originalEntries != null && position < originalEntries.length) {
                            setSummary(originalEntries[position]);
                        }
                    }
                },
                null, null, true, getSearchHint()
        );

        // Add a listener to clear when the dialog is closed in any way.
        dialog.setOnDismissListener(dialogInterface -> clearHighlightedEntriesForDialog());

        // Show the dialog.
        dialog.show();
    }
}
