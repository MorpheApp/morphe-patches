/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6059
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Pair;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistsRequest;
import app.morphe.extension.youtube.patches.utils.requests.PlaylistCleanupRequest;
import app.morphe.extension.youtube.patches.utils.requests.PlaylistCleanupRequest.Entry;
import app.morphe.extension.youtube.patches.utils.requests.PlaylistCleanupRequest.Playlist;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Removes many videos of a playlist at once, such as all but the newest videos of Watch later,
 * which stops accepting videos at 5000. Opened from the overflow menu of a playlist page,
 * the menu of a playlist in the library, or the settings.
 */
@SuppressWarnings("unused")
public final class PlaylistCleanupPatch {

    /**
     * Playlist pages use the playlist id with this prefix as their browse id.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    private static final String WATCH_LATER_PLAYLIST_ID = "WL";

    /**
     * Name of the edit item of the menu of a playlist.
     */
    private static final String PLAYLIST_EDIT_BUTTON = "EDIT";

    private static final int MENU_SEARCH_ID = ResourceUtils.getIdIdentifier("menu_search");

    private static final int MENU_ITEM_ID = View.generateViewId();

    /**
     * Browse id of the page the user is on.
     */
    private static String currentBrowseId = "";

    /**
     * Cleanup item of the action bar menu that was created last.
     */
    private static WeakReference<MenuItem> menuItemRef = new WeakReference<>(null);

    /**
     * Only one cleanup runs at a time, as two would remove from the same playlist.
     */
    private static volatile boolean isRunning;

    @Nullable
    private static Drawable icon;

    private static final int NO_NUMBER = -1;

    private enum Mode {
        KEEP_FIRST("morphe_playlist_cleanup_keep_first", "morphe_playlist_cleanup_keep_number", 20),
        KEEP_LAST("morphe_playlist_cleanup_keep_last", "morphe_playlist_cleanup_keep_number", 20),
        REMOVE_WATCHED("morphe_playlist_cleanup_remove_watched", "morphe_playlist_cleanup_remove_watched_number", 90),
        REMOVE_UNAVAILABLE("morphe_playlist_cleanup_remove_unavailable"),
        REMOVE_SHORTS("morphe_playlist_cleanup_remove_shorts"),
        REMOVE_ALL("morphe_playlist_cleanup_remove_all");

        final String label;
        @Nullable
        final String numberLabel;
        /**
         * Default of the number the mode uses, or {@link #NO_NUMBER} if it uses none.
         */
        final int defaultNumber;

        Mode(String label) {
            this(label, null, NO_NUMBER);
        }

        Mode(String label, @Nullable String numberLabel, int defaultNumber) {
            this.label = label;
            this.numberLabel = numberLabel;
            this.defaultNumber = defaultNumber;
        }

        boolean hasNumber() {
            return defaultNumber != NO_NUMBER;
        }

        boolean removes(Entry entry, int position, int total, int number) {
            return switch (this) {
                case KEEP_FIRST -> position >= number;
                case KEEP_LAST -> position < total - number;
                case REMOVE_WATCHED -> entry.watchedPercent > 0 && entry.watchedPercent >= number;
                case REMOVE_UNAVAILABLE -> entry.isUnavailable;
                case REMOVE_SHORTS -> entry.isShort;
                case REMOVE_ALL -> true;
            };
        }
    }

    private PlaylistCleanupPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Called by {@link FlyoutUtils} for menus that belong to no video, such as the menu of a playlist
     * in the library.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex) {
        try {
            if (!Settings.PLAYLIST_CLEANUP.get() || AuthUtils.isNotLoggedIn()) {
                return nextButtonIndex;
            }

            final String playlistId = FlyoutUtils.getFlyoutPlaylistIdOfMenu();
            // Only the playlists of the user can be edited. Their menus have an edit item,
            // except Watch later, which cannot be renamed or deleted.
            if (playlistId.isEmpty() || !(WATCH_LATER_PLAYLIST_ID.equals(playlistId)
                    || FlyoutUtils.hasVisibleFlyoutButton(PLAYLIST_EDIT_BUTTON))) {
                return nextButtonIndex;
            }

            if (icon == null) {
                icon = ResourceUtils.getDrawable("morphe_playlist_cleanup_flyout");
            }
            return FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    icon,
                    str("morphe_playlist_cleanup_menu_item"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        Activity activity = Utils.getActivity();
                        if (activity != null) {
                            startCleanup(activity, playlistId);
                        }
                    },
                    nextButtonIndex
            );
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutButton failure", ex);
            return nextButtonIndex;
        }
    }

    /**
     * Lets the user choose one of the playlists of the account, including Watch later, and cleans it up.
     */
    public static void showPlaylistPicker(Context context) {
        if (!Settings.PLAYLIST_CLEANUP.get()) {
            return;
        }
        if (AuthUtils.isNotLoggedIn()) {
            Utils.showToastShort(str("morphe_playlist_cleanup_not_logged_in"));
            return;
        }

        final Map<String, String> requestHeader = AuthUtils.getRequestHeader();
        Utils.showToastShort(str("morphe_playlist_cleanup_loading_playlists"));
        Utils.runOnBackgroundThread(() -> {
            // The request lists the playlists a video could be saved to, so it needs a video or playlist.
            GetPlaylistsRequest.clear();
            List<Pair<String, String>> playlists = GetPlaylistsRequest
                    .fetchRequestIfNeeded(WATCH_LATER_PLAYLIST_ID, requestHeader)
                    .getPlaylists();
            Utils.runOnMainThread(() -> {
                if (playlists == null || playlists.isEmpty()) {
                    Utils.showToastLong(str("morphe_playlist_cleanup_load_playlists_failed"));
                    return;
                }

                final int textColor = ThemeUtils.getDialogTextColor();
                List<String> labels = new ArrayList<>(playlists.size());
                for (Pair<String, String> playlist : playlists) {
                    labels.add(playlist.second);
                }
                RadioGroup choices = createRadioGroup(context, labels, textColor);
                checkFirst(choices);
                ScrollView scroll = new ScrollView(context);
                scroll.addView(choices);

                new CustomDialog.Builder(context)
                        .setTitle(str("morphe_playlist_cleanup_choose"))
                        .addContent(scroll)
                        .setOkButton(() -> {
                            final int index = checkedIndex(choices);
                            if (index >= 0 && index < playlists.size()) {
                                startCleanup(context, playlists.get(index).first);
                            }
                        })
                        .setCancelButton()
                        .show();
            });
        });
    }

    /**
     * Injection point.
     * Called on main thread.
     */
    public static void setBrowseId(@Nullable String browseId) {
        try {
            if (!Settings.PLAYLIST_CLEANUP.get()) {
                return;
            }

            currentBrowseId = browseId == null ? "" : browseId;
            updateMenuItem();
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowseId failure", ex);
        }
    }

    /**
     * Injection point.
     * The search feed is not a browse page, and returning to it from a playlist sets no browse id.
     */
    public static void clearBrowseId() {
        setBrowseId(null);
    }

    /**
     * Injection point.
     * Called after the menu of the action bar of a page is created. A playlist page has an action bar
     * of its own with a search item, and the cleanup item is shown in its overflow menu only while a
     * playlist is open.
     */
    public static void addMenuItem(Menu menu) {
        try {
            if (!Settings.PLAYLIST_CLEANUP.get()) {
                return;
            }

            if (menu.findItem(MENU_SEARCH_ID) == null || menu.findItem(MENU_ITEM_ID) != null) {
                return;
            }

            MenuItem menuItem = menu.add(Menu.NONE, MENU_ITEM_ID, Menu.NONE,
                    str("morphe_playlist_cleanup_menu_item"));
            menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
            menuItem.setOnMenuItemClickListener(item -> {
                onMenuItemClick();
                return true;
            });
            menuItemRef = new WeakReference<>(menuItem);
            updateMenuItem();
        } catch (Exception ex) {
            Logger.printException(() -> "addMenuItem failure", ex);
        }
    }

    private static void updateMenuItem() {
        MenuItem menuItem = menuItemRef.get();
        if (menuItem != null) {
            menuItem.setVisible(isPlaylistBrowseId(currentBrowseId) && !AuthUtils.isNotLoggedIn());
        }
    }

    private static void onMenuItemClick() {
        String browseId = currentBrowseId;
        Activity activity = Utils.getActivity();
        if (!isPlaylistBrowseId(browseId) || activity == null) {
            return;
        }
        startCleanup(activity, browseId.substring(PLAYLIST_BROWSE_ID_PREFIX.length()));
    }

    /**
     * Loads the playlist and shows what can be removed from it.
     */
    private static void startCleanup(Context context, String playlistId) {
        if (isRunning) {
            Utils.showToastShort(str("morphe_playlist_cleanup_running"));
            return;
        }

        final Map<String, String> requestHeader = AuthUtils.getRequestHeader();
        Utils.showToastShort(str("morphe_playlist_cleanup_loading"));
        Utils.runOnBackgroundThread(() -> {
            Playlist playlist = PlaylistCleanupRequest.fetch(playlistId, requestHeader);
            Utils.runOnMainThread(() -> {
                if (playlist == null) {
                    Utils.showToastLong(str("morphe_playlist_cleanup_load_failed"));
                } else if (!playlist.isEditable && !WATCH_LATER_PLAYLIST_ID.equals(playlistId)) {
                    Utils.showToastLong(str("morphe_playlist_cleanup_not_editable"));
                } else if (playlist.entries.isEmpty()) {
                    Utils.showToastShort(str("morphe_playlist_cleanup_empty"));
                } else {
                    showOptionsDialog(context, playlistId, playlist, requestHeader);
                }
            });
        });
    }

    private static void showOptionsDialog(Context activity, String playlistId, Playlist playlist,
                                          Map<String, String> requestHeader) {
        final int textColor = ThemeUtils.getDialogTextColor();
        final int total = playlist.entries.size();

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);

        Mode[] values = Mode.values();
        List<String> modeLabels = new ArrayList<>(values.length);
        for (Mode value : values) {
            modeLabels.add(str(value.label));
        }
        RadioGroup modes = createRadioGroup(activity, modeLabels, textColor);
        content.addView(modes);

        // A label above the field, as its hint is hidden once the field has a value.
        TextView numberLabel = new TextView(activity);
        numberLabel.setTextColor(textColor);
        LinearLayout.LayoutParams numberLabelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        numberLabelParams.topMargin = Dim.dp12;
        content.addView(numberLabel, numberLabelParams);

        EditText number = CustomDialog.createEditText(activity);
        number.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams numberParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        numberParams.topMargin = Dim.dp4;
        content.addView(number, numberParams);

        TextView preview = new TextView(activity);
        preview.setTextColor(textColor);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewParams.topMargin = Dim.dp12;
        content.addView(preview, previewParams);

        List<Entry> selection = new ArrayList<>();
        Runnable updatePreview = () -> {
            Mode mode = selectedMode(modes);
            selection.clear();
            selection.addAll(select(playlist.entries, mode, parseNumber(number, mode)));
            preview.setText(str("morphe_playlist_cleanup_preview", selection.size(), total));
        };

        modes.setOnCheckedChangeListener((group, checkedId) -> {
            Mode mode = selectedMode(modes);
            String numberLabelKey = mode.numberLabel;
            final int visibility = numberLabelKey != null ? View.VISIBLE : View.GONE;
            numberLabel.setVisibility(visibility);
            number.setVisibility(visibility);
            if (numberLabelKey != null) {
                numberLabel.setText(str(numberLabelKey));
                number.setText(String.valueOf(mode.defaultNumber));
            }
            updatePreview.run();
        });
        number.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updatePreview.run();
            }
        });
        checkFirst(modes);

        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_playlist_cleanup_menu_item"))
                .setMessage(str("morphe_playlist_cleanup_message", playlist.title, total))
                .addContent(content)
                .setOkButton(str("morphe_playlist_cleanup_remove"), () -> {
                    List<Entry> toRemove = new ArrayList<>(selection);
                    if (toRemove.isEmpty()) {
                        Utils.showToastShort(str("morphe_playlist_cleanup_nothing"));
                        return;
                    }
                    showConfirmDialog(activity, playlistId, playlist, toRemove, requestHeader);
                })
                .setCancelButton()
                .show();
    }

    private static void showConfirmDialog(Context activity, String playlistId, Playlist playlist,
                                          List<Entry> toRemove, Map<String, String> requestHeader) {
        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_playlist_cleanup_menu_item"))
                .setMessage(str("morphe_playlist_cleanup_confirm", toRemove.size(), playlist.entries.size(),
                        playlist.title))
                .setOkButton(str("morphe_playlist_cleanup_remove"),
                        () -> removeEntries(activity, playlistId, toRemove, requestHeader))
                .setCancelButton()
                .show();
    }

    private static void removeEntries(Context activity, String playlistId, List<Entry> toRemove,
                                      Map<String, String> requestHeader) {
        // Two option dialogs can be open, as the playlist loads before the cleanup runs.
        if (isRunning) {
            Utils.showToastShort(str("morphe_playlist_cleanup_running"));
            return;
        }
        isRunning = true;
        AtomicBoolean cancelled = new AtomicBoolean();

        TextView progress = new TextView(activity);
        progress.setTextColor(ThemeUtils.getDialogTextColor());
        progress.setText(str("morphe_playlist_cleanup_progress", 0, toRemove.size()));
        CustomDialog dialog = new CustomDialog.Builder(activity)
                .setTitle(str("morphe_playlist_cleanup_menu_item"))
                .addContent(progress)
                .setCancelButton(str("morphe_playlist_cleanup_stop"), () -> cancelled.set(true))
                .build();
        dialog.getDialog().setCancelable(false);
        dialog.show();

        Utils.runOnBackgroundThread(() -> {
            int removed = 0;
            try {
                removed = PlaylistCleanupRequest.remove(playlistId, toRemove, requestHeader,
                        cancelled::get,
                        (done, total) -> Utils.runOnMainThread(() ->
                                progress.setText(str("morphe_playlist_cleanup_progress", done, total))));
            } finally {
                isRunning = false;
                final int removedCount = removed;
                Utils.runOnMainThread(() -> {
                    dialog.dismiss();
                    Utils.showToastLong(removedCount == toRemove.size()
                            ? str("morphe_playlist_cleanup_done", removedCount)
                            : str("morphe_playlist_cleanup_progress", removedCount, toRemove.size()));
                });
            }
        });
    }

    private static RadioGroup createRadioGroup(Context context, List<String> labels, int textColor) {
        RadioGroup group = new RadioGroup(context);
        for (String label : labels) {
            RadioButton button = new RadioButton(context);
            button.setId(View.generateViewId());
            button.setText(label);
            button.setTextColor(textColor);
            button.setMinHeight(Dim.dp36);
            group.addView(button, new RadioGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return group;
    }

    private static void checkFirst(RadioGroup group) {
        View first = group.getChildAt(0);
        if (first != null) {
            group.check(first.getId());
        }
    }

    private static int checkedIndex(RadioGroup group) {
        View checked = group.findViewById(group.getCheckedRadioButtonId());
        return checked == null ? -1 : group.indexOfChild(checked);
    }

    private static Mode selectedMode(RadioGroup modes) {
        final int index = checkedIndex(modes);
        Mode[] values = Mode.values();
        return index >= 0 && index < values.length ? values[index] : Mode.KEEP_FIRST;
    }

    /**
     * @return The number of the field, or -1 if it is empty or not a number, which selects nothing.
     */
    private static int parseNumber(EditText number, Mode mode) {
        if (!mode.hasNumber()) {
            return 0;
        }
        try {
            return Integer.parseInt(number.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static List<Entry> select(List<Entry> entries, Mode mode, int number) {
        List<Entry> selected = new ArrayList<>();
        if (number < 0) {
            return selected;
        }

        final int total = entries.size();
        Set<String> keptVideoIds = new HashSet<>();
        for (int i = 0; i < total; i++) {
            Entry entry = entries.get(i);
            if (mode.removes(entry, i, total, number)) {
                selected.add(entry);
            } else {
                keptVideoIds.add(entry.videoId);
            }
        }
        // Removing by video removes every entry of the video, also one that is kept.
        selected.removeIf(entry -> entry.setVideoId.isEmpty() && keptVideoIds.contains(entry.videoId));
        return selected;
    }

    private static boolean isPlaylistBrowseId(String browseId) {
        return browseId.length() > PLAYLIST_BROWSE_ID_PREFIX.length()
                && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX);
    }
}
