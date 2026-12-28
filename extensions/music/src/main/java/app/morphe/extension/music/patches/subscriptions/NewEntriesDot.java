/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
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
                    icon.setForeground(hasNewEntries(ids, Settings.SUBSCRIPTIONS_SEEN_ENTRIES.get())
                            ? new DotDrawable(icon) : null);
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

    /**
     * Dot at the top right corner of the icon itself. The image view can be larger than the icon drawn in it.
     */
    private static final class DotDrawable extends Drawable {
        private static final int SIZE = Dim.dp7;

        private final ImageView icon;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect bounds = new Rect();
        private final RectF drawn = new RectF();

        DotDrawable(ImageView icon) {
            this.icon = icon;
            paint.setColor(COLOR);
        }

        @Override
        public void draw(Canvas canvas) {
            Drawable image = icon.getDrawable();
            if (image == null) return;

            Rect iconBounds = image.getBounds();
            if (iconBounds.isEmpty()) {
                iconBounds.set(0, 0, image.getIntrinsicWidth(), image.getIntrinsicHeight());
            }
            if (iconBounds.isEmpty()) return;

            drawn.set(iconBounds);
            Matrix matrix = icon.getImageMatrix();
            if (!matrix.isIdentity()) {
                matrix.mapRect(drawn);
            }
            drawn.offset(icon.getPaddingLeft(), icon.getPaddingTop());

            final float radius = SIZE / 2f;
            canvas.drawCircle(drawn.right - radius, drawn.top + radius, radius, paint);
        }

        @Override
        public int getIntrinsicWidth() {
            return SIZE;
        }

        @Override
        public int getIntrinsicHeight() {
            return SIZE;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
