/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Icon of the 'You' button that is moved to the toolbar.
 * The app only loads the account picture into the 'You' tab of the navigation bar,
 * which still exists while hidden, so the picture is copied from there.
 */
final class YouToolbarButtonIcon {
    private static final NavigationBarPatch.YouTabIcon ICON = Settings.YOU_TAB_ICON.get();

    private static WeakReference<View> youTabRef = new WeakReference<>(null);

    /** The toolbar reuses its views, so the previous binding of a view must be removed. */
    private static final Map<ImageView, WeakReference<PictureBinding>> bindings = new WeakHashMap<>();

    private YouToolbarButtonIcon() {
    }

    static void setYouTab(View tabView) {
        youTabRef = new WeakReference<>(tabView);
    }

    /**
     * Called for every icon the toolbar loads. Must be called on the main thread.
     *
     * @param isYouButton If the view now shows the moved 'You' button.
     */
    static void update(ImageView imageView, boolean isYouButton) {
        try {
            WeakReference<PictureBinding> previousRef = bindings.remove(imageView);
            PictureBinding previous = previousRef == null ? null : previousRef.get();
            if (previous != null) previous.remove(imageView);
            if (!isYouButton) return;

            switch (ICON) {
                case ACCOUNT_PICTURE -> {
                    PictureBinding binding = new PictureBinding(imageView);
                    bindings.put(imageView, new WeakReference<>(binding));
                    binding.add(imageView);
                }
                case LIBRARY -> {
                    imageView.setImageResource(ResourceUtils.getDrawableIdentifier(
                            "morphe_outline_video_library_24"));
                    imageView.setColorFilter(ThemeUtils.getAppForegroundColor());
                    imageView.setContentDescription(ResourceUtils.getString("library"));
                }
                default -> {
                    // The button is already created with the generic account icon.
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "YouToolbarButtonIcon update failure", ex);
        }
    }

    /**
     * Keeps the toolbar button showing the picture of the 'You' tab, which is loaded
     * after the toolbar is created, and changes when the account changes.
     */
    private static final class PictureBinding implements ViewTreeObserver.OnPreDrawListener,
            View.OnAttachStateChangeListener {
        private final WeakReference<ImageView> targetRef;
        @Nullable
        private final Drawable genericIcon;
        @Nullable
        private Drawable shownPicture;
        @Nullable
        private Drawable shownIcon;

        PictureBinding(ImageView target) {
            targetRef = new WeakReference<>(target);
            genericIcon = target.getDrawable();
        }

        void add(ImageView target) {
            target.addOnAttachStateChangeListener(this);
            if (target.isAttachedToWindow()) onViewAttachedToWindow(target);
            onPreDraw();
        }

        void remove(ImageView target) {
            target.removeOnAttachStateChangeListener(this);
            onViewDetachedFromWindow(target);
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            view.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            view.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            ImageView target = targetRef.get();
            if (target == null) return true;

            Drawable picture = findAccountPicture();
            if (picture == null) {
                // Signed out, incognito, or not yet loaded.
                if (shownIcon != null && target.getDrawable() == shownIcon) {
                    target.setImageDrawable(genericIcon);
                }
                shownPicture = null;
                shownIcon = null;
            } else if (picture != shownPicture || target.getDrawable() != shownIcon) {
                shownPicture = picture;
                shownIcon = new CircleDrawable(picture);
                target.setImageDrawable(shownIcon);
            }
            return true;
        }
    }

    @SuppressLint("DiscouragedApi")
    @Nullable
    private static Drawable findAccountPicture() {
        View tab = youTabRef.get();
        if (tab == null) return null;
        final int id = ResourceUtils.getIdIdentifier("pivot_bar_thumbnail");
        if (id == 0 || !(tab.findViewById(id) instanceof ImageView thumbnail)) return null;

        // The hidden tab is never laid out, and image loaders can wait for a view size.
        if (thumbnail.getWidth() == 0) {
            final int spec = View.MeasureSpec.makeMeasureSpec(Dim.dp24, View.MeasureSpec.EXACTLY);
            thumbnail.measure(spec, spec);
            thumbnail.layout(0, 0, Dim.dp24, Dim.dp24);
        }
        return thumbnail.getDrawable();
    }

    /**
     * Draws the account picture as a circle. Draws to the canvas of the view, which supports
     * hardware bitmaps, and ignores the color filter the toolbar applies to its icons.
     */
    private static final class CircleDrawable extends Drawable {
        private final Drawable picture;
        private final Path circle = new Path();

        CircleDrawable(Drawable picture) {
            this.picture = picture;
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            circle.reset();
            circle.addCircle(bounds.exactCenterX(), bounds.exactCenterY(),
                    Math.min(bounds.width(), bounds.height()) / 2f, Path.Direction.CW);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            // The picture is shared with the 'You' tab, so its bounds are restored.
            Rect original = picture.copyBounds();
            final int save = canvas.save();
            canvas.clipPath(circle);
            picture.setBounds(getBounds());
            picture.draw(canvas);
            picture.setBounds(original);
            canvas.restoreToCount(save);
        }

        @Override
        public int getIntrinsicWidth() {
            return Dim.dp24;
        }

        @Override
        public int getIntrinsicHeight() {
            return Dim.dp24;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
