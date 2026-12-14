/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.ColorPickerPreference.DISABLED_ALPHA;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ImportExportPreference;
import app.morphe.extension.shared.settings.preference.NewIndicatorSpan;
import app.morphe.extension.shared.settings.preference.NoTitlePreferenceCategory;
import app.morphe.extension.shared.settings.preference.SettingsGroupCategory;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Searchable multi-select dialog allowing the user to pick individual preferences or entire
 * PreferenceScreen sub-menus to lock in {@code SELECTED_SETTINGS} mode.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LockedSettingsPickerDialog {

    private static final float TITLE_SIZE_SP = 15f;
    private static final float SUBTITLE_SIZE_SP = 12f;

    private record LockableItem(
            String key,
            String title,
            String subtitle,
            boolean isScreen,
            List<String> ancestorScreenKeys,
            String searchText) {
    }

    private LockedSettingsPickerDialog() {
    }

    /**
     * Shows the picker dialog populated from {@code rootScreen}.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void show(@Nullable Activity activity,
                            @Nullable PreferenceScreen rootScreen,
                            @Nullable Runnable onSaved) {
        try {
            Utils.verifyOnMainThread();
            if (activity == null || activity.isFinishing() || activity.isDestroyed() || rootScreen == null) {
                return;
            }

            List<LockableItem> allItems = new ArrayList<>();
            collectItems(rootScreen, "", List.of(), allItems);

            Set<String> selectedKeys = new LinkedHashSet<>(SettingsLockManager.getLockedKeys());
            for (LockableItem item : allItems) {
                if (isCoveredBySelectedAncestor(item, selectedKeys)) {
                    selectedKeys.remove(item.key());
                }
            }
            List<LockableItem> filteredItems = new ArrayList<>(allItems);

            TextView countView = CustomDialog.createSecondaryText(
                    activity,
                    str("morphe_settings_lock_picker_count", selectedKeys.size()),
                    TITLE_SIZE_SP);

            TextView emptyView = CustomDialog.createEmptyText(
                    activity,
                    str("morphe_settings_lock_picker_empty"));
            emptyView.setVisibility(filteredItems.isEmpty() ? View.VISIBLE : View.GONE);

            PickerAdapter adapter = new PickerAdapter(activity, filteredItems, selectedKeys);

            ListView listView = new ListView(activity);
            listView.setDividerHeight(0);
            listView.setPadding(0, Dim.dp4, 0, Dim.dp4);
            listView.setClipToPadding(false);
            listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            listView.setBackground(CustomDialog.createCardBackground());
            listView.setClipToOutline(true);
            listView.setAdapter(adapter);

            EditText searchBar = CustomDialog.createSearchBar(
                    activity,
                    str("morphe_settings_lock_search_hint"),
                    query -> {
                        filterItems(allItems, filteredItems, query);
                        emptyView.setVisibility(filteredItems.isEmpty() ? View.VISIBLE : View.GONE);
                        listView.setVisibility(filteredItems.isEmpty() ? View.GONE : View.VISIBLE);
                        adapter.notifyDataSetChanged();
                    });

            listView.setOnItemClickListener((parent, view, position, id) -> {
                LockableItem item = filteredItems.get(position);
                if (isCoveredBySelectedAncestor(item, selectedKeys)) {
                    return;
                }
                if (selectedKeys.contains(item.key())) {
                    selectedKeys.remove(item.key());
                } else {
                    selectedKeys.add(item.key());
                    if (item.isScreen()) {
                        for (LockableItem candidate : allItems) {
                            if (candidate.ancestorScreenKeys().contains(item.key())) {
                                selectedKeys.remove(candidate.key());
                            }
                        }
                    }
                }
                countView.setText(str("morphe_settings_lock_picker_count", selectedKeys.size()));
                adapter.notifyDataSetChanged();
            });

            listView.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    hideKeyboard(activity, searchBar);
                }
                return false;
            });

            LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            countParams.bottomMargin = Dim.dp8;

            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            searchParams.bottomMargin = Dim.dp8;

            LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
            LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);

            CustomDialog customDialog = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_settings_lock_manage_keys_title"))
                    .addContent(countView, countParams)
                    .addContent(searchBar, searchParams)
                    .addContent(listView, listParams)
                    .addContent(emptyView, emptyParams)
                    .setOkButton(str("morphe_settings_save"), () -> {
                        SettingsLockManager.setLockedKeys(selectedKeys);
                        if (onSaved != null) {
                            onSaved.run();
                        }
                    })
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_clear"), () -> {
                        selectedKeys.clear();
                        countView.setText(str("morphe_settings_lock_picker_count", 0));
                        adapter.notifyDataSetChanged();
                    })
                    .keepOpenOnNeutralClick()
                    .build();

            customDialog.showFullHeight(true);
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static void collectItems(PreferenceGroup group,
                                     String parentPath,
                                     List<String> ancestorScreenKeys,
                                     List<LockableItem> outItems) {
        String screenTag = str("morphe_settings_lock_item_screen");

        for (int i = 0, count = group.getPreferenceCount(); i < count; i++) {
            Preference pref = group.getPreference(i);
            if (pref == null || pref instanceof ImportExportPreference) {
                continue;
            }

            String normalizedKey = SettingsLockManager.normalizeKey(pref.getKey());
            if (SettingsLockManager.isProtectedKey(normalizedKey)) {
                continue;
            }

            CharSequence rawTitle = NewIndicatorSpan.removeFrom(pref.getTitle());
            String title = rawTitle != null ? rawTitle.toString().trim() : "";

            final boolean isLayoutGroup = pref instanceof PreferenceCategory
                    || pref instanceof NoTitlePreferenceCategory
                    || pref instanceof SettingsGroupCategory;
            final boolean isScreen = pref instanceof PreferenceScreen;

            if (!isLayoutGroup && normalizedKey != null && !title.isEmpty()) {
                String subtitle;
                if (isScreen) {
                    subtitle = parentPath.isEmpty() ? screenTag : parentPath + " > " + screenTag;
                } else {
                    subtitle = parentPath;
                }
                String searchText = (title + " " + subtitle + " " + normalizedKey).toLowerCase(Locale.ROOT);
                outItems.add(new LockableItem(
                        normalizedKey,
                        title,
                        subtitle,
                        isScreen,
                        List.copyOf(ancestorScreenKeys),
                        searchText));
            }

            if (pref instanceof PreferenceGroup subGroup) {
                String nextPath = parentPath;
                if (!(pref instanceof NoTitlePreferenceCategory)
                        && !(pref instanceof SettingsGroupCategory)
                        && !title.isEmpty()) {
                    nextPath = parentPath.isEmpty() ? title : parentPath + " > " + title;
                }
                List<String> nextAncestors = ancestorScreenKeys;
                if (isScreen && normalizedKey != null) {
                    nextAncestors = new ArrayList<>(ancestorScreenKeys);
                    nextAncestors.add(normalizedKey);
                }
                collectItems(subGroup, nextPath, nextAncestors, outItems);
            }
        }
    }

    private static boolean isCoveredBySelectedAncestor(LockableItem item, Set<String> selectedKeys) {
        for (String ancestorKey : item.ancestorScreenKeys()) {
            if (selectedKeys.contains(ancestorKey)) {
                return true;
            }
        }
        return false;
    }

    private static void filterItems(List<LockableItem> allItems,
                                    List<LockableItem> filteredItems,
                                    String query) {
        filteredItems.clear();
        String trimmed = query.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            filteredItems.addAll(allItems);
            return;
        }
        for (LockableItem item : allItems) {
            if (item.searchText().contains(trimmed)) {
                filteredItems.add(item);
            }
        }
    }

    private static void hideKeyboard(Context context, EditText searchBar) {
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchBar.getWindowToken(), 0);
        }
        searchBar.clearFocus();
    }

    private static final class PickerAdapter extends BaseAdapter {
        private final Context context;
        private final List<LockableItem> items;
        private final Set<String> selectedKeys;

        private static final class ViewHolder {
            CheckBox checkBox;
            TextView titleView;
            TextView subtitleView;
        }

        PickerAdapter(Context context, List<LockableItem> items, Set<String> selectedKeys) {
            this.context = context;
            this.items = items;
            this.selectedKeys = selectedKeys;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            return !isCoveredBySelectedAncestor(items.get(position), selectedKeys);
        }

        @Override
        public View getView(int position, @Nullable View convertView, ViewGroup parent) {
            ViewHolder holder;
            LinearLayout row;
            if (convertView instanceof LinearLayout existingRow) {
                row = existingRow;
                holder = (ViewHolder) row.getTag();
            } else {
                row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);

                CheckBox checkBox = CustomDialog.createCheckBox(context, "", false);
                checkBox.setClickable(false);
                checkBox.setFocusable(false);
                LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                checkParams.setMarginEnd(Dim.dp8);
                row.addView(checkBox, checkParams);

                LinearLayout textColumn = new LinearLayout(context);
                textColumn.setOrientation(LinearLayout.VERTICAL);

                TextView titleView = CustomDialog.createText(context, "", TITLE_SIZE_SP);
                textColumn.addView(titleView, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView subtitleView = CustomDialog.createSecondaryText(context, "", SUBTITLE_SIZE_SP);
                textColumn.addView(subtitleView, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                row.addView(textColumn, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

                holder = new ViewHolder();
                holder.checkBox = checkBox;
                holder.titleView = titleView;
                holder.subtitleView = subtitleView;
                row.setTag(holder);
            }

            LockableItem item = items.get(position);
            final boolean coveredByParent = isCoveredBySelectedAncestor(item, selectedKeys);
            holder.checkBox.setChecked(coveredByParent || selectedKeys.contains(item.key()));
            holder.checkBox.setEnabled(!coveredByParent);
            row.setAlpha(coveredByParent ? DISABLED_ALPHA : 1.0f);
            holder.titleView.setText(item.title());
            if (item.subtitle().isEmpty()) {
                holder.subtitleView.setVisibility(View.GONE);
            } else {
                holder.subtitleView.setVisibility(View.VISIBLE);
                holder.subtitleView.setText(item.subtitle());
            }
            return row;
        }
    }
}
