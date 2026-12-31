/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7347
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Icon of the 'You' button that is moved to the toolbar.
 * The app only loads the account picture into the 'You' tab of the navigation bar,
 * which still exists while hidden, so the picture is copied from there.
 */
final class YouToolbarButtonIcon {
    private static final NavigationBarPatch.YouTabIcon ICON = Settings.YOU_TAB_ICON.get();

    private static final int accountPictureId = ResourceUtils.getIdIdentifier("pivot_bar_thumbnail");

    /** View of the hidden 'You' tab that the app loads the account picture into. */
    private static WeakReference<ImageView> tabPictureRef = new WeakReference<>(null);

    /**
     * Icon the tab shows until the picture is loaded. It is not used for the toolbar,
     * because it does not have the color of the toolbar icons and can be black on a dark toolbar.
     */
    private static WeakReference<Drawable> tabPlaceholderRef = new WeakReference<>(null);

    /** Toolbar buttons that already show the picture of the tab. */
    private static final Set<ImageView> pictureButtons = Collections.newSetFromMap(new WeakHashMap<>());

    private YouToolbarButtonIcon() {
    }

    /**
     * Called on the main thread when the app creates the 'You' tab, which it does again if the account changes.
     */
    static void setYouTab(View tabView) {
        if (ICON != NavigationBarPatch.YouTabIcon.ACCOUNT_PICTURE) return;

        try {
            // The tab has a regular icon if the user is logged out or is using incognito mode.
            ImageView tabPicture = tabView.findViewById(accountPictureId);
            if (tabPicture != null) {
                // The view has the size of its parent, and the app loads the picture when the size is known.
                // The hidden tab is never laid out, so it needs a fixed size.
                ViewGroup.LayoutParams params = tabPicture.getLayoutParams();
                params.width = Dim.dp24;
                params.height = Dim.dp24;
                tabPicture.setLayoutParams(params);
            }
            tabPictureRef = new WeakReference<>(tabPicture);
            // The size was not known yet, so this is not the picture.
            tabPlaceholderRef = new WeakReference<>(tabPicture == null ? null : tabPicture.getDrawable());
        } catch (Exception ex) {
            Logger.printException(() -> "setYouTab failure", ex);
        }
    }

    /**
     * Called on the main thread before the app sets the icon of the button. The app creates the menu
     * of a toolbar more than once, and then sets the icon of the same view again.
     */
    static void setIcon(ImageView button) {
        switch (ICON) {
            case ACCOUNT_PICTURE -> {
                if (!pictureButtons.add(button)) return;

                // The app loads the picture after the toolbar is created, and changes it with the account.
                ViewTreeObserver.OnPreDrawListener listener = () -> {
                    updateAccountPicture(button);
                    return true;
                };
                WindowListeners.addWhileAttached(button,
                        observer -> observer.addOnPreDrawListener(listener),
                        observer -> observer.removeOnPreDrawListener(listener));
            }
            case LIBRARY -> Utils.runOnMainThread(() -> {
                button.setImageResource(ResourceUtils.getDrawableIdentifier("morphe_outline_video_library_24"));
                button.setColorFilter(ThemeUtils.getAppForegroundColor());
                button.setContentDescription(ResourceUtils.getString("library"));
            });
            case GENERIC -> {
                // The button is created with this icon.
            }
        }
    }

    private static void updateAccountPicture(ImageView button) {
        ImageView tabPicture = tabPictureRef.get();
        Drawable tabIcon = tabPicture == null ? null : tabPicture.getDrawable();
        Drawable picture = tabIcon == tabPlaceholderRef.get() ? null : tabIcon;
        Drawable icon = button.getDrawable();
        CircleDrawable circle = icon instanceof CircleDrawable shown ? shown : null;
        if (picture == (circle == null ? null : circle.source)) return;

        Drawable genericIcon = circle == null ? icon : circle.genericIcon;
        button.setImageDrawable(picture == null ? genericIcon : new CircleDrawable(picture, genericIcon));
    }

    /**
     * Draws the account picture as a circle. Draws to the canvas of the view, which supports
     * hardware bitmaps, and ignores the color the toolbar applies to its icons.
     */
    private static final class CircleDrawable extends Drawable {
        /** Drawable of the tab this is a copy of. */
        final Drawable source;
        /** Icon the app set on the button, shown again if the tab has no picture. */
        @Nullable
        final Drawable genericIcon;
        private final Drawable picture;
        private final Path circle = new Path();

        CircleDrawable(Drawable source, @Nullable Drawable genericIcon) {
            this.source = source;
            this.genericIcon = genericIcon;
            // The copy has its own bounds and alpha. Changing the bounds of the source redraws the window.
            ConstantState state = source.getConstantState();
            picture = state == null ? source : state.newDrawable().mutate();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            picture.setBounds(bounds);
            circle.reset();
            circle.addCircle(bounds.exactCenterX(), bounds.exactCenterY(),
                    Math.min(bounds.width(), bounds.height()) / 2f, Path.Direction.CW);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final int save = canvas.save();
            canvas.clipPath(circle);
            picture.draw(canvas);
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
            picture.setAlpha(alpha);
            invalidateSelf();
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
