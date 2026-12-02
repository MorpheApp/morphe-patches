/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/** A toolbar toggle that shares the same enabled state as the settings switch. */
@SuppressWarnings("unused")
public final class UnwatchedVideosButton {
    private static final String BUTTON_TAG = "morphe_unwatched_videos_button";
    private static final Set<FrameLayout> buttons =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static boolean listenersRegistered;

    private UnwatchedVideosButton() {
    }

    /** Injection point. YouTube can build an icon before attaching its menu item. */
    public static void onToolbarIcon(String enumName, View parentView, ImageView imageView) {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get()) return;
        try {
            if (!listenersRegistered) {
                listenersRegistered = true;
                NavigationBar.addOnNavigationButtonChangedListener(button -> refresh());
                ShortsPlayerState.getOnChange().addObserver(open -> refresh());
                PlayerType.getOnChange().addObserver(type -> refresh());
            }
            parentView.post(() -> attach(parentView));
        } catch (Exception ex) {
            Logger.printException(() -> "UnwatchedVideosButton.onToolbarIcon failure", ex);
        }
    }

    private static void attach(View item) {
        try {
            View current = item;
            while (current.getParent() instanceof ViewGroup menu) {
                if (current.getId() != View.NO_ID && current.getId() != 0
                        && current.getResources().getResourceEntryName(current.getId()).startsWith("menu_item_")) {
                    FrameLayout button = menu.findViewWithTag(BUTTON_TAG);
                    if (button == null) {
                        button = new FrameLayout(item.getContext());
                        button.setTag(BUTTON_TAG);
                        button.setClickable(true);
                        button.setFocusable(true);
                        button.setOnClickListener(UnwatchedVideosButton::toggle);

                        ImageView icon = new ImageView(item.getContext());
                        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        Drawable drawable = ResourceUtils.getDrawable("morphe_unwatched_videos_button");
                        if (drawable == null) {
                            Logger.printException(() -> "Unwatched videos drawable not found");
                            return;
                        }
                        drawable.setTint(ThemeUtils.getAppForegroundColor());
                        icon.setImageDrawable(drawable);
                        button.addView(icon, new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));

                        ViewGroup.LayoutParams params = current.getLayoutParams();
                        ViewGroup.LayoutParams copy = params instanceof LinearLayout.LayoutParams linear
                                ? new LinearLayout.LayoutParams(linear) : new ViewGroup.LayoutParams(params);
                        copy.width = Dim.dp48;
                        if (copy.height <= 0) copy.height = Dim.dp48;
                        if (copy instanceof LinearLayout.LayoutParams linear) linear.weight = 0;
                        menu.addView(button, Math.max(0, menu.indexOfChild(current)), copy);
                        buttons.add(button);
                    }
                    update(button);
                    return;
                }
                current = menu;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "UnwatchedVideosButton.attach failure", ex);
        }
    }

    /** Called when a browse page, search feed or navigation tab changes. */
    public static void refresh() {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get()) return;
        Utils.runOnMainThread(() -> {
            try {
                if (!Settings.UNWATCHED_VIDEOS_BUTTON.get()) return;
                synchronized (buttons) {
                    for (FrameLayout button : buttons) update(button);
                }
                UnwatchedChannelButton.refresh();
            } catch (Exception ex) {
                Logger.printException(() -> "UnwatchedVideosButton.refresh failure", ex);
            }
        });
    }

    private static void update(FrameLayout button) {
        final boolean active = Settings.HIDE_WATCHED_VIDEOS.get();
        button.setVisibility(WatchedVideoFilter.isEnabledOn(WatchedVideoFilter.getCurrentScreen(null))
                && !UnwatchedChannelButton.hasSortBar()
                ? View.VISIBLE : View.GONE);
        button.setSelected(active);
        button.setAlpha(active ? 1 : 0.5f);
        button.setContentDescription(str(active ? "morphe_unwatched_videos_show_all"
                : "morphe_unwatched_videos_show_unwatched"));
    }

    static void toggle(View button) {
        try {
            final boolean hide = !Settings.HIDE_WATCHED_VIDEOS.get();
            Settings.HIDE_WATCHED_VIDEOS.save(hide);
            refresh();
            // Rebuild the data list so removed videos leave no slots and pagination can continue.
            if (!SectionList.reloadClosest(button)) {
                Utils.showToastLong(str("morphe_unwatched_videos_refresh"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "UnwatchedVideosButton.toggle failure", ex);
        }
    }
}
