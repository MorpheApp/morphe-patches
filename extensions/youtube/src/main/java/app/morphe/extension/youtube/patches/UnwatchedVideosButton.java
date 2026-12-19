/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.shared.ToolbarViewButton;

/**
 * Toolbar button that turns "Hide watched videos" on and off, shown on the screens
 * where the videos are filtered.
 */
@SuppressWarnings("unused")
public final class UnwatchedVideosButton {

    /**
     * Voice search button of the toolbar of the search results.
     */
    private static final int VOICE_SEARCH_ID = ResourceUtils.getIdIdentifier("voice_search");

    private static final int MEDIA_ROUTE_BUTTON_ID = ResourceUtils.getIdIdentifier("media_route_button");

    private static final ToolbarViewButton BUTTON = new ToolbarViewButton("morphe_unwatched_videos_button",
            UnwatchedVideosButton::toggle, UnwatchedVideosButton::update);

    private static boolean listenersRegistered;

    private UnwatchedVideosButton() {
    }

    /**
     * Injection point.
     * Called when the icon of a toolbar menu item is set, which can be before the item is in the toolbar.
     */
    public static void onToolbarIcon(String enumName, View parentView, ImageView imageView) {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get()) {
            return;
        }

        try {
            if (!listenersRegistered) {
                listenersRegistered = true;
                NavigationBar.addOnNavigationButtonChangedListener(button -> refresh());
                ShortsPlayerState.getOnChange().addObserver(open -> refresh());
                PlayerType.getOnChange().addObserver(type -> refresh());
            }

            BUTTON.addBeforeMenuItem(parentView);
        } catch (Exception ex) {
            Logger.printException(() -> "onToolbarIcon failure", ex);
        }
    }

    /**
     * The toolbar of the search results has no menu item icons that call {@link #onToolbarIcon},
     * so the button is added after its Cast button.
     */
    private static void addToSearchToolbar() {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return;
        }

        View voiceSearch = activity.findViewById(VOICE_SEARCH_ID);
        if (voiceSearch == null || !(voiceSearch.getParent() instanceof View searchBox)
                || !(searchBox.getParent() instanceof ViewGroup toolbar)) {
            return;
        }

        View castButton = toolbar.findViewById(MEDIA_ROUTE_BUTTON_ID);
        if (castButton == null || !(castButton.getParent() instanceof ViewGroup menu)) {
            Logger.printDebug(() -> "Search toolbar has no Cast button");
            return;
        }

        BUTTON.add(menu, menu.indexOfChild(castButton) + 1, voiceSearch);
    }

    /**
     * Updates the buttons after the shown screen or the setting changed.
     */
    public static void refresh() {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get()) {
            return;
        }

        Utils.runOnMainThread(() -> {
            try {
                if (WatchedVideoFilter.getCurrentScreen(null) == Screen.SEARCH) {
                    addToSearchToolbar();
                }

                BUTTON.update();
                UnwatchedChannelButton.refresh();
            } catch (Exception ex) {
                Logger.printException(() -> "refresh failure", ex);
            }
        });
    }

    private static void update(View button) {
        final boolean active = Settings.HIDE_WATCHED_VIDEOS.get();
        // On a channel page that has the "Unwatched" chip, the chip is used instead.
        final boolean show = WatchedVideoFilter.isEnabledOn(WatchedVideoFilter.getCurrentScreen(null))
                && !UnwatchedChannelButton.isChipShown();

        button.setVisibility(show ? View.VISIBLE : View.GONE);
        button.setSelected(active);
        button.setAlpha(active ? 1 : 0.5f);
        button.setContentDescription(str(active
                ? "morphe_unwatched_videos_show_all"
                : "morphe_unwatched_videos_show_unwatched"));
    }

    /**
     * Turns the filter on or off, and reloads the list of the screen so the videos are filtered again.
     */
    static void toggle(View button) {
        try {
            Settings.HIDE_WATCHED_VIDEOS.save(!Settings.HIDE_WATCHED_VIDEOS.get());
            refresh();

            // The list is loaded again, so the videos are filtered again.
            if (!SectionList.refreshClosest(button)) {
                Utils.showToastLong(str("morphe_unwatched_videos_refresh"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "toggle failure", ex);
        }
    }
}
