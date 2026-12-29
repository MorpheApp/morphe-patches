/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7(b) and 7(c) terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.youtube.shared.LithoDrawables.getDrawableView;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.AfterAttached;
import app.morphe.extension.shared.ui.AfterDetached;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch.VideoCopy;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoSurfaces;

@SuppressWarnings("unused")
public final class SnackbarPatch {

    private static final boolean HIDE_SNACKBAR = Settings.HIDE_SNACKBAR.get();

    private static final boolean GLASS = !HIDE_SNACKBAR && GlassStyle.isShown(Settings.SNACKBAR_GLASS);

    /**
     * If the snackbars do not have the colors of the app. The glass is used instead of the custom colors.
     */
    private static final boolean CUSTOM_THEME = GLASS || (!HIDE_SNACKBAR && Settings.CUSTOM_SNACKBAR_THEME.get());

    /**
     * Text color on a dark background. The snackbar of the light theme uses it.
     */
    private static final int LIGHT_TEXT_COLOR = Color.WHITE;

    /**
     * Text color on a light background. The snackbar of the dark theme uses it.
     */
    private static final int DARK_TEXT_COLOR = 0xFF0F0F0F;

    private static final int STROKE_WIDTH = Dim.dp1;

    /**
     * Litho path of a snackbar.
     */
    private static final String LITHO_SNACKBAR_PATH = "snackbar.e";

    private static final int DARK_BACKGROUND_COLOR;
    private static final int LIGHT_BACKGROUND_COLOR;
    private static final int STROKE_COLOR;
    private static final int CORNER_RADIUS;

    static {
        if (GLASS) {
            // Only for the text color. The glass has the colors of the page behind it and of the theme.
            DARK_BACKGROUND_COLOR = Color.BLACK;
            LIGHT_BACKGROUND_COLOR = Color.WHITE;
            STROKE_COLOR = 0;
            CORNER_RADIUS = Dim.dp(loadCornerRadius());
        } else if (CUSTOM_THEME) {
            DARK_BACKGROUND_COLOR = loadColor(Settings.CUSTOM_SNACKBAR_COLOR_DARK);
            LIGHT_BACKGROUND_COLOR = loadColor(Settings.CUSTOM_SNACKBAR_COLOR_LIGHT);
            STROKE_COLOR = loadColor(Settings.CUSTOM_SNACKBAR_STROKE_COLOR);
            CORNER_RADIUS = Dim.dp(loadCornerRadius());
        } else {
            DARK_BACKGROUND_COLOR = 0;
            LIGHT_BACKGROUND_COLOR = 0;
            STROKE_COLOR = 0;
            CORNER_RADIUS = 0;
        }
    }

    /**
     * The Litho snackbar that was created last. Used only on the main thread.
     */
    private static WeakReference<View> lithoSnackbarRef = new WeakReference<>(null);

    private SnackbarPatch() {
    }

    @ColorInt
    private static int loadColor(StringSetting setting) {
        try {
            return Color.parseColor(setting.get());
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid snackbar color: " + setting.get(), ex);
            return Color.parseColor(setting.resetToDefault());
        }
    }

    private static int loadCornerRadius() {
        final int radius = Settings.CUSTOM_SNACKBAR_CORNER_RADIUS.get();
        if (radius < 0) {
            Logger.printException(() -> "Invalid snackbar corner radius: " + radius);
            return Settings.CUSTOM_SNACKBAR_CORNER_RADIUS.resetToDefault();
        }
        return radius;
    }

    @ColorInt
    private static int getBackgroundColor() {
        return Utils.isDarkModeEnabled() ? DARK_BACKGROUND_COLOR : LIGHT_BACKGROUND_COLOR;
    }

    /**
     * @return The text color with the higher contrast ratio on the background, as defined by WCAG.
     */
    @ColorInt
    private static int getTextColor(@ColorInt int backgroundColor) {
        final float background = Color.luminance(backgroundColor) + 0.05f;
        final float dark = Color.luminance(DARK_TEXT_COLOR) + 0.05f;
        final float light = Color.luminance(LIGHT_TEXT_COLOR) + 0.05f;
        return background / dark > light / background ? DARK_TEXT_COLOR : LIGHT_TEXT_COLOR;
    }


    /**
     * Injection point.
     */
    public static boolean hideSnackbar(boolean skipDisplay) {
        return skipDisplay || HIDE_SNACKBAR;
    }

    /**
     * Injection point.
     */
    public static void hideLithoSnackbar(FrameLayout frameLayout) {
        if (HIDE_SNACKBAR) {
            Utils.hideViewByLayoutParams(frameLayout);
        }
    }

    /**
     * Injection point.
     */
    public static void hideSnackbarView(View view) {
        if (HIDE_SNACKBAR) {
            Utils.hideViewByLayoutParams(view);
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when a snackbar that is not drawn by Litho is created, before its content is added.
     */
    public static void onSnackbarCreated(View snackbar) {
        hideSnackbarView(snackbar);
        if (!CUSTOM_THEME) {
            return;
        }

        try {
            snackbar.addOnAttachStateChangeListener((AfterAttached) view -> {
                try {
                    // The theme can change while the snackbar is kept.
                    final int backgroundColor = getBackgroundColor();
                    view.setBackground(GLASS ? glassOf(view) : createBackground(backgroundColor));
                    if (view instanceof ViewGroup group) {
                        setContentColors(group, getTextColor(backgroundColor));
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onViewAttachedToWindow failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onSnackbarCreated failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the view that holds a Litho snackbar is created.
     */
    public static void onLithoSnackbarCreated(FrameLayout snackbar) {
        if (!CUSTOM_THEME) {
            return;
        }

        try {
            // Litho mounts the component after the view is added to the window. The view is
            // forgotten once removed, so the color hook does nothing while no snackbar is shown.
            lithoSnackbarRef = new WeakReference<>(snackbar);
            snackbar.addOnAttachStateChangeListener((AfterDetached) view -> {
                if (lithoSnackbarRef.get() == view) {
                    lithoSnackbarRef = new WeakReference<>(null);
                }
            });

            // The Litho component draws over this background, which then shows only
            // where the corners of the component are rounder than the outline.
            if (GLASS) {
                snackbar.setBackground(glassOf(snackbar));
            } else {
                snackbar.setBackgroundColor(getBackgroundColor());
            }
            if (Color.alpha(STROKE_COLOR) != 0) {
                GradientDrawable stroke = new GradientDrawable();
                stroke.setCornerRadius(CORNER_RADIUS);
                stroke.setStroke(STROKE_WIDTH, STROKE_COLOR);
                snackbar.setForeground(stroke);
            }
            RoundedCorners.clip(snackbar, CORNER_RADIUS);
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoSnackbarCreated failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called with the color of every Litho background.
     */
    public static int getLithoColor(Drawable drawable, int color) {
        if (!CUSTOM_THEME) {
            return color;
        }

        try {
            View snackbar = lithoSnackbarRef.get();
            if (snackbar == null) {
                return color;
            }

            // The background is drawn by the Litho root view,
            // which is inside the view that holds the Litho tree.
            View host = getDrawableView(drawable);
            if (host != null && host.getParent() instanceof View lithoView
                    && lithoView.getParent() == snackbar) {
                if (GLASS) {
                    return Color.TRANSPARENT;
                }
                // The theme patch replaces some exact colors after this hook, such as the gray
                // backgrounds of the dark theme. The lowest bit of blue is not visible.
                return getBackgroundColor() ^ 1;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getLithoColor failure", ex);
        }
        return color;
    }

    /**
     * Injection point.
     * <p>
     * Called with every Litho text, once its style runs are applied as spans. A message without a color
     * of its own has no color span, and the text component then draws it with the text color of the
     * original snackbar, so the whole text of a Litho snackbar gets the color for the custom background.
     */
    public static CharSequence setLithoTextColor(ContextInterface context, CharSequence text) {
        if (!CUSTOM_THEME || Utils.isEmpty(text)) {
            return text;
        }

        try {
            StringBuilder pathBuilder = context.patch_getPathBuilder();
            if (pathBuilder == null || !Utils.contains(pathBuilder, LITHO_SNACKBAR_PATH)) {
                return text;
            }

            SpannableString coloredText = new SpannableString(text);
            for (ForegroundColorSpan span : coloredText.getSpans(0, coloredText.length(), ForegroundColorSpan.class)) {
                coloredText.removeSpan(span);
            }
            coloredText.setSpan(new ForegroundColorSpan(getTextColor(getBackgroundColor())),
                    0, coloredText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return coloredText;
        } catch (Exception ex) {
            Logger.printException(() -> "setLithoTextColor failure", ex);
            return text;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called before every Litho text is drawn. Some snackbar texts are not colored when they are
     * created, such as "Comment added" in Shorts, and keep the text color of the original snackbar,
     * so every text drawn inside the Litho snackbar gets the color for the custom background.
     */
    public static void setLithoTextDrawColor(Drawable textDrawable, Layout layout, CharSequence text) {
        if (!CUSTOM_THEME || layout == null) {
            return;
        }

        try {
            View snackbar = lithoSnackbarRef.get();
            if (snackbar == null) {
                return;
            }

            View view = getDrawableView(textDrawable);
            while (view != null && view != snackbar) {
                view = ViewParents.parentOf(view);
            }
            if (view == null) {
                return;
            }

            final int textColor = getTextColor(getBackgroundColor());
            layout.getPaint().setColor(textColor);
            // The layout can draw a wrapper of the text, such as when it is ellipsized,
            // which draws the color spans of the text itself.
            if (text instanceof Spannable spannable) {
                for (ForegroundColorSpan span : spannable.getSpans(0, spannable.length(), ForegroundColorSpan.class)) {
                    if (span.getForegroundColor() != textColor) {
                        spannable.setSpan(new ForegroundColorSpan(textColor), spannable.getSpanStart(span),
                                spannable.getSpanEnd(span), spannable.getSpanFlags(span));
                        spannable.removeSpan(span);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLithoTextDrawColor failure", ex);
        }
    }

    /**
     * @return The glass of the snackbar, which is kept while the snackbar is shown again.
     */
    private static Drawable glassOf(View snackbar) {
        if (snackbar.getBackground() instanceof GlassCapsuleDrawable glass) {
            glass.updateStyle();
            return glass;
        }
        Logger.printDebug(() -> "Glass snackbar applied to: " + snackbar.getClass().getSimpleName());
        return new GlassCapsuleDrawable(snackbar, new GlassHost(snackbar), 1);
    }

    /**
     * Draws the page behind a snackbar as its glass.
     */
    private static final class GlassHost implements GlassCapsuleDrawable.Host {
        private static final float BLUR_RADIUS = Dim.dp20;

        private final View snackbar;
        private final List<View> viewsBehind = new ArrayList<>();
        private final int[] location = new int[2];
        private int lastX;
        private int lastY;
        @Nullable
        private GlassBackdrop backdrop;
        private boolean backdropFailed;
        /**
         * The video behind the snackbar, or null before Android 12.
         */
        @Nullable
        private final VideoBehind video;

        GlassHost(View snackbar) {
            this.snackbar = snackbar;
            video = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new VideoBehind(snackbar) : null;
            // A snackbar that fades in is drawn in a layer of its own. Where the page is see-through for the light of
            // the ambient mode, the glass is clear in that layer, and the sharp text of the page would show.
            snackbar.forceHasOverlappingRendering(false);
            // The page is blurred again when it scrolls, and while the snackbar slides over it.
            ViewTreeObserver.OnScrollChangedListener scrollListener = snackbar::invalidate;
            ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
                snackbar.getLocationInWindow(location);
                if (location[0] != lastX || location[1] != lastY) {
                    // Also remembered if the snackbar is not drawn, or each frame would ask for another one.
                    lastX = location[0];
                    lastY = location[1];
                    snackbar.invalidate();
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) video.update();
                return true;
            };
            WindowListeners.addWhileAttached(snackbar,
                    observer -> {
                        observer.addOnScrollChangedListener(scrollListener);
                        observer.addOnPreDrawListener(preDrawListener);
                    },
                    observer -> {
                        observer.removeOnScrollChangedListener(scrollListener);
                        observer.removeOnPreDrawListener(preDrawListener);
                    });
        }

        @Override
        public void getCapsule(Rect bounds, RectF capsule) {
            capsule.set(bounds);
        }

        @Nullable
        @Override
        public View getSelectedTabView() {
            return null;
        }

        @Override
        public float getCornerRadius(RectF capsule) {
            return Math.min(CORNER_RADIUS, capsule.height() / 2);
        }

        @Override
        public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
            return LiquidGlassNavBar.draw(LiquidGlassSettings.SNACKBAR, drawable, this, canvas, capsule);
        }

        @Nullable
        @Override
        public GlassBackdrop.SurfaceDrawer getSurfaceDrawer() {
            return video;
        }

        /**
         * The page is blurred on Android 12 and later. Before, the snackbar has the background of the app.
         */
        @Override
        public void drawBackdrop(Canvas canvas) {
            final int background = ThemeUtils.getAppBackgroundColor();
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || backdropFailed || !canvas.isHardwareAccelerated()) {
                canvas.drawColor(background);
                return;
            }

            try {
                GlassBackdrop.collectViewsBehind(snackbar, null, viewsBehind);
                if (backdrop == null) {
                    backdrop = new GlassBackdrop("GlassSnackbar", BLUR_RADIUS);
                }
                backdrop.draw(canvas, snackbar, viewsBehind, background, video);
            } catch (Exception ex) {
                backdropFailed = true;
                Logger.printException(() -> "Glass snackbar backdrop failure", ex);
                canvas.drawColor(background);
            } finally {
                viewsBehind.clear();
            }
        }
    }

    /**
     * Draws a copy of the video behind a snackbar, such as a Short that plays above its comments. The video is on a
     * surface of its own, which the glass cannot draw, and would be black behind it.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class VideoBehind implements GlassBackdrop.SurfaceDrawer, VideoCopy.User {
        private final View snackbar;
        private final Matrix matrix = new Matrix();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        /**
         * Where the video is, relative to the snackbar.
         */
        private final RectF bounds = new RectF();
        private final RectF newBounds = new RectF();
        private WeakReference<View> videoRef = new WeakReference<>(null);
        private int copies;

        VideoBehind(View snackbar) {
            this.snackbar = snackbar;
        }

        /**
         * Called before each frame. Draws the glass again if another video is behind the snackbar, or if it moved.
         */
        void update() {
            try {
                View video = snackbar.isShown() && GlassPlayerControlsPatch.getShownAlpha(255, snackbar, null) > 0
                        ? VideoSurfaces.findLargestSurface(snackbar.getRootView(), this::getAreaBehind)
                        : null;
                if (video == null) {
                    newBounds.setEmpty();
                } else {
                    VideoCopy.getVideoRect(snackbar, video, matrix, newBounds);
                    // The video changes while the snackbar is not drawn again.
                    VideoCopy.SNACKBAR.keepCopying(this, video);
                }
                if (video != videoRef.get() || !newBounds.equals(bounds)) {
                    videoRef = new WeakReference<>(video);
                    bounds.set(newBounds);
                    snackbar.invalidate();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Glass snackbar video failure", ex);
            }
        }

        /**
         * @return How much of the snackbar is over the video.
         */
        private long getAreaBehind(View video) {
            VideoCopy.getVideoRect(snackbar, video, matrix, newBounds);
            return newBounds.intersect(0, 0, snackbar.getWidth(), snackbar.getHeight())
                    ? (long) Math.ceil(newBounds.width() * newBounds.height()) : 0;
        }

        @Override
        public void drawSurface(Canvas canvas, View surfaceView) {
            if (surfaceView != videoRef.get()) return;

            Bitmap copy = VideoCopy.SNACKBAR.get(this, surfaceView);
            if (copy != null) {
                canvas.drawBitmap(copy, null,
                        new Rect(0, 0, surfaceView.getWidth(), surfaceView.getHeight()), paint);
            }
        }

        @Override
        public int stateHash() {
            return 31 * bounds.hashCode() + copies;
        }

        @Override
        public void onVideoCopied() {
            copies++;
            snackbar.invalidate();
        }
    }

    private static GradientDrawable createBackground(@ColorInt int backgroundColor) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(backgroundColor);
        background.setCornerRadius(CORNER_RADIUS);
        if (Color.alpha(STROKE_COLOR) != 0) {
            background.setStroke(STROKE_WIDTH, STROKE_COLOR);
        }
        return background;
    }

    /**
     * Removes the backgrounds of the content, which can cover the background of the snackbar,
     * and colors the text. The action keeps its background, which shows when it is pressed.
     */
    private static void setContentColors(ViewGroup group, @ColorInt int textColor) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (!child.isClickable()) {
                child.setBackground(null);
            }
            if (child instanceof TextView textView) {
                textView.setTextColor(textColor);
            } else if (child instanceof ViewGroup childGroup) {
                setContentColors(childGroup, textColor);
            }
        }
    }
}
