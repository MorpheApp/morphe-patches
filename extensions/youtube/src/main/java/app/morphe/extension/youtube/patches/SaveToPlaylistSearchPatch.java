/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.components.SaveToPlaylistFilter;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Adds a search field to the Save to playlist menu, which shows only the playlists whose name
 * contains the searched text. Other rows of the menu are always shown.
 * <p>
 * The menu is a bottom sheet with a list of Litho elements. {@link SaveToPlaylistFilter} finds the
 * names of the playlists, and the row of a playlist is the item of the list whose description
 * starts with its name. The rows that are filtered out are measured with no height.
 * All methods except {@link #onPlaylistRow(String)} are used on the main thread.
 */
@SuppressWarnings("unused")
public final class SaveToPlaylistSearchPatch {

    private static final boolean SAVE_TO_PLAYLIST_SEARCH = Settings.SAVE_TO_PLAYLIST_SEARCH.get();

    private static final int BOTTOM_SHEET_LIST_ID = ResourceUtils.getIdIdentifier("bottom_sheet_list");

    /**
     * How deep in the views of a row its description is looked for.
     */
    private static final int ROW_DESCRIPTION_MAX_DEPTH = 3;

    /**
     * Names of the playlists of the menu, as the menu shows them.
     */
    private static final List<String> playlistNames = new ArrayList<>();

    /**
     * Rows that are filtered out, which are measured with no height.
     */
    private static final Set<View> hiddenRows = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The bottom sheet that was created last.
     */
    private static WeakReference<Dialog> bottomSheetRef = new WeakReference<>(null);

    /**
     * Search field of the menu that is shown now.
     */
    private static WeakReference<EditText> searchFieldRef = new WeakReference<>(null);

    /**
     * Lowercase text that is searched now.
     */
    private static String query = "";

    /**
     * Injection point.
     * Called on the main thread when a Litho view is measured. The rows of the list measure
     * themselves with the size of their elements, whatever their layout parameters are.
     *
     * @return If the view is a row that is filtered out, and is measured with no height.
     */
    public static boolean isRowHidden(View view) {
        return SAVE_TO_PLAYLIST_SEARCH && !hiddenRows.isEmpty() && hiddenRows.contains(view);
    }

    /**
     * Injection point.
     * Called when a bottom sheet dialog is created.
     */
    public static void onBottomSheetCreated(@Nullable Dialog dialog) {
        if (!SAVE_TO_PLAYLIST_SEARCH || dialog == null) {
            return;
        }

        bottomSheetRef = new WeakReference<>(dialog);
        searchFieldRef = new WeakReference<>(null);
        // The names of the playlists are kept, as the rows can be created before the sheet.
        query = "";
    }

    /**
     * Called on any thread when the row of a playlist of the menu is created.
     */
    public static void onPlaylistRow(String name) {
        synchronized (playlistNames) {
            if (!playlistNames.contains(name)) {
                playlistNames.add(name);
            }
        }
        Utils.runOnMainThread(SaveToPlaylistSearchPatch::addSearchField);
    }

    private static void addSearchField() {
        try {
            if (searchFieldRef.get() != null) {
                return;
            }
            Dialog dialog = bottomSheetRef.get();
            Window window = dialog == null ? null : dialog.getWindow();
            if (window == null) {
                return;
            }
            View list = window.getDecorView().findViewById(BOTTOM_SHEET_LIST_ID);
            if (!(list instanceof ViewGroup listGroup) || !(list.getParent() instanceof LinearLayout sheetLayout)) {
                Logger.printDebug(() -> "Save to playlist list not found");
                return;
            }

            EditText searchField = CustomDialog.createEditText(list.getContext());
            searchField.setHint(str("morphe_save_to_playlist_search_hint"));
            searchField.setSingleLine(true);
            searchField.setInputType(InputType.TYPE_CLASS_TEXT);
            searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            searchField.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    query = s.toString().trim().toLowerCase(Locale.ROOT);
                    filterRows(listGroup);
                }
            });

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
            sheetLayout.addView(searchField, sheetLayout.indexOfChild(list), params);

            // The list binds its rows again when it scrolls, and a row gets its description after it is added.
            // So the rows are checked before each frame, while the list is in the window.
            ViewTreeObserver.OnPreDrawListener preDrawListener = () -> !filterRows(listGroup);
            list.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
            list.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    view.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
                    view.removeOnAttachStateChangeListener(this);
                }
            });

            searchFieldRef = new WeakReference<>(searchField);
        } catch (Exception ex) {
            Logger.printException(() -> "addSearchField failure", ex);
        }
    }

    /**
     * @return If a row was shown or filtered out, and the list is laid out again.
     */
    private static boolean filterRows(ViewGroup list) {
        try {
            boolean changed = false;
            for (int i = 0, count = list.getChildCount(); i < count; i++) {
                View row = list.getChildAt(i);
                String name = getPlaylistName(row);
                final boolean hide = name != null && !query.isEmpty()
                        && !name.toLowerCase(Locale.ROOT).contains(query);
                changed |= setRowHidden(row, hide);
            }
            if (changed) {
                list.requestLayout();
            }
            return changed;
        } catch (Exception ex) {
            Logger.printException(() -> "filterRows failure", ex);
            return false;
        }
    }

    /**
     * @return The name of the playlist of the row, or null if the row is not a playlist.
     */
    @Nullable
    private static String getPlaylistName(View row) {
        CharSequence description = getDescription(row, ROW_DESCRIPTION_MAX_DEPTH);
        if (description == null) {
            return null;
        }
        String text = description.toString();
        String rowName = null;
        synchronized (playlistNames) {
            // The description is the name, then the other texts of the row after a comma.
            // The longest name is used, as the name of another playlist can start the same.
            for (String name : playlistNames) {
                if (text.startsWith(name + ",") && (rowName == null || name.length() > rowName.length())) {
                    rowName = name;
                }
            }
        }
        return rowName;
    }

    /**
     * @return The first description of the view or of the views in it, which is the description of the row.
     */
    @Nullable
    private static CharSequence getDescription(View view, int depth) {
        CharSequence description = view.getContentDescription();
        if (description != null && description.length() > 0) {
            return description;
        }
        if (depth > 0 && view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                description = getDescription(group.getChildAt(i), depth - 1);
                if (description != null) {
                    return description;
                }
            }
        }
        return null;
    }

    /**
     * @return If the row was changed.
     */
    private static boolean setRowHidden(View row, boolean hide) {
        if (hide == hiddenRows.contains(row)) {
            return false;
        }
        if (hide) {
            hiddenRows.add(row);
        } else {
            hiddenRows.remove(row);
        }
        row.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        // The list measures the row again only if the row asks for it.
        row.requestLayout();
        return true;
    }
}
