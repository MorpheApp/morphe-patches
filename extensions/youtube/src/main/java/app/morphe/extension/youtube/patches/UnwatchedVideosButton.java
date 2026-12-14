/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Toolbar button that turns "Hide watched videos" on and off, shown on the screens
 * where the videos are filtered.
 */
@SuppressWarnings("unused")
public final class UnwatchedVideosButton {

    private static final String BUTTON_TAG = "morphe_unwatched_videos_button";

    /**
     * Voice search button of the toolbar of the search results.
     */
    private static final int VOICE_SEARCH_ID = ResourceUtils.getIdIdentifier("voice_search");

    private static final int MEDIA_ROUTE_BUTTON_ID = ResourceUtils.getIdIdentifier("media_route_button");

    /**
     * Buttons that were added. Only used on the main thread.
     */
    private static final Set<View> buttons = Collections.newSetFromMap(new WeakHashMap<>());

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

            parentView.post(() -> addBeforeMenuItem(parentView));
        } catch (Exception ex) {
            Logger.printException(() -> "onToolbarIcon failure", ex);
        }
    }

    /**
     * Adds the button before the menu item of the view, if the view is in a toolbar menu item.
     */
    private static void addBeforeMenuItem(View view) {
        try {
            View item = view;
            while (item.getParent() instanceof ViewGroup menu) {
                if (isMenuItem(item)) {
                    addButton(menu, menu.indexOfChild(item), item);
                    return;
                }
                item = menu;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addBeforeMenuItem failure", ex);
        }
    }

    private static boolean isMenuItem(View view) {
        final int id = view.getId();
        // Generated ids, such as of Litho views, have no resource name.
        return id != View.NO_ID && (id >>> 24) != 0
                && view.getResources().getResourceEntryName(id).startsWith("menu_item_");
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

        addButton(menu, menu.indexOfChild(castButton) + 1, voiceSearch);
    }

    /**
     * @param sizeTemplate View whose layout parameters are copied, so the button has the height of the others.
     */
    private static void addButton(ViewGroup menu, int index, View sizeTemplate) {
        FrameLayout button = menu.findViewWithTag(BUTTON_TAG);
        if (button == null) {
            Drawable drawable = ResourceUtils.getDrawable("morphe_unwatched_videos_button");
            if (drawable == null) {
                return;
            }
            drawable.mutate().setTint(ThemeUtils.getAppForegroundColor());

            ImageView icon = new ImageView(menu.getContext());
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageDrawable(drawable);

            button = new FrameLayout(menu.getContext());
            button.setTag(BUTTON_TAG);
            button.setClickable(true);
            button.setFocusable(true);
            button.setOnClickListener(UnwatchedVideosButton::toggle);
            button.addView(icon, new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));

            menu.addView(button, index, createLayoutParams(sizeTemplate.getLayoutParams()));
            buttons.add(button);
        }

        update(button);
    }

    private static ViewGroup.LayoutParams createLayoutParams(@Nullable ViewGroup.LayoutParams template) {
        if (template instanceof LinearLayout.LayoutParams linear) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(linear);
            params.width = Dim.dp48;
            params.weight = 0;
            if (params.height <= 0) {
                params.height = Dim.dp48;
            }
            return params;
        }

        return new ViewGroup.LayoutParams(Dim.dp48, Dim.dp48);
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

                for (View button : buttons) {
                    update(button);
                }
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
