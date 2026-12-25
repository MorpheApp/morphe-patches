/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dot on the Subscriptions button if there are entries that were not there when the page was open last.
 */
public final class NewEntriesDot {

    private static final int COLOR = 0xFFFF0033;

    /**
     * Newest entries that are compared with the ones that were there when the page was open.
     */
    private static final int COMPARED_ENTRIES = 20;

    /**
     * More than are compared, as entries of artists that are no longer subscribed to make room for older ones.
     */
    private static final int SEEN_ENTRIES = 50;

    private static final String SEPARATOR = ",";

    /**
     * Icon of the Subscriptions button. It is selected while the page is open.
     */
    private static WeakReference<ImageView> buttonIcon = new WeakReference<>(null);

    private NewEntriesDot() {
    }

    /**
     * Must be called on the main thread.
     */
    public static void setButtonIcon(ImageView icon) {
        buttonIcon = new WeakReference<>(icon);
        update();
    }

    /**
     * Shows or hides the dot. Must be called if the entries changed, or the button was selected.
     */
    public static void update() {
        Utils.runOnBackgroundThread(() -> {
            List<String> ids = SubscriptionsFeed.getEntries(FeedFilter.ALL).stream()
                    .limit(SEEN_ENTRIES)
                    .map(entry -> entry.item().id())
                    .collect(Collectors.toList());
            Utils.runOnMainThread(() -> {
                ImageView icon = buttonIcon.get();
                if (icon == null || ids.isEmpty()) return;

                if (icon.isSelected()) {
                    Settings.SUBSCRIPTIONS_SEEN_ENTRIES.save(String.join(SEPARATOR, ids));
                    icon.setForeground(null);
                } else {
                    icon.setForeground(hasNewEntries(ids, Settings.SUBSCRIPTIONS_SEEN_ENTRIES.get()) ? createDot() : null);
                    icon.setForegroundGravity(Gravity.TOP | Gravity.END);
                }
            });
        });
    }

    /**
     * @param ids         Ids of the newest entries.
     * @param seenEntries Ids of the entries when the page was open last, or empty if it was never open.
     */
    static boolean hasNewEntries(List<String> ids, String seenEntries) {
        if (seenEntries.isEmpty()) return false;

        Set<String> seenIds = new HashSet<>(Arrays.asList(seenEntries.split(SEPARATOR)));
        return ids.stream().limit(COMPARED_ENTRIES).anyMatch(id -> !seenIds.contains(id));
    }

    private static GradientDrawable createDot() {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(COLOR);
        dot.setSize(Dim.dp7, Dim.dp7);
        return dot;
    }
}
