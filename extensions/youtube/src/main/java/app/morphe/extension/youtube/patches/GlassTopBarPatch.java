/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7239
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Turns on the frosted top bar YouTube has for the Home feed: the feed scrolls behind the top bar and the
 * status bar, and is shown blurred through them. The other pages keep their top bar.
 */
@SuppressWarnings("unused")
public final class GlassTopBarPatch {

    /**
     * The feed behind the top bar, blurred, below the tint of the glass. It is drawn in place of the blur of the app,
     * so it is recorded in the same frame as the feed and leaves out the videos that play in it
     * ({@link GlassBackdrop#drawLive(Canvas, View, GlassBackdrop.SurfaceDrawer)}).
     */
    @RequiresApi(Build.VERSION_CODES.S)
    public static final class GlassTopBarDrawable extends TranslucentDrawable {
        /**
         * About the radius of the app.
         */
        private static final float BLUR_RADIUS = Dim.dp20;

        /**
         * More of the feed is blurred than is shown, so what scrolls below the top bar does not appear in the blur
         * all at once.
         */
        private static final int BLUR_MARGIN = Dim.dp40;

        /**
         * Falls off slowly at the start and faster at the end, so the glass has no visible edge and leaves no thin
         * haze below it.
         */
        private static final int[] FADE_COLORS = {
                Color.BLACK, 0xF5000000, 0xD6000000, 0xA6000000, 0x6A000000, 0x2B000000, Color.TRANSPARENT
        };

        private final WeakReference<View> backdropRef;
        /**
         * The view behind the backdrop, which holds the feed.
         */
        private WeakReference<View> sourceRef = new WeakReference<>(null);
        private final RenderNode blur = new RenderNode("GlassTopBar");
        private final Rect blurBounds = new Rect();
        private final Paint fadePaint = new Paint();
        private final int[] backdropLocation = new int[2];
        private final int[] sourceLocation = new int[2];

        private int fadeBottom = -1;
        private int sourceStateHash;
        /**
         * If the feed is blurred. Liquid glass blurs what it bends by itself.
         */
        private boolean blurred;

        private GlassTopBarDrawable(View backdrop) {
            backdropRef = new WeakReference<>(backdrop);
            fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            setBlurred(true);

            ViewTreeObserver.OnScrollChangedListener scrollListener = backdrop::invalidate;
            ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
                invalidateIfSourceChanged();
                return true;
            };
            WindowListeners.addWhileAttached(backdrop,
                    observer -> {
                        observer.addOnScrollChangedListener(scrollListener);
                        observer.addOnPreDrawListener(preDrawListener);
                    },
                    observer -> {
                        observer.removeOnScrollChangedListener(scrollListener);
                        observer.removeOnPreDrawListener(preDrawListener);
                        // Lets go of the views of the feed.
                        blur.discardDisplayList();
                    });
        }

        private void setBlurred(boolean blur) {
            if (blurred == blur) return;
            blurred = blur;
            setBlurEffect();
        }

        private void setBlurEffect() {
            if (!blurred) {
                blur.setRenderEffect(null);
                return;
            }
            // The edge of the feed at the top of the screen is mirrored, or a single line of it would color the blur.
            blur.setRenderEffect(RenderEffect.createBlurEffect(BLUR_RADIUS, BLUR_RADIUS, Shader.TileMode.MIRROR));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            draw(canvas, null);
        }

        /**
         * @param pageGlow Draws the glow of the page in the bounds. Null if the page does not glow.
         */
        public void draw(Canvas canvas, @Nullable BiConsumer<Canvas, Rect> pageGlow) {
            Rect bounds = getBounds();
            if (bounds.isEmpty() || drawLiquidGlass(canvas, bounds, pageGlow)) return;

            final int saveCount = FADE
                    ? canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null)
                    : canvas.save();
            canvas.clipRect(bounds);

            try {
                if (canvas.isHardwareAccelerated()
                        && (GlassBackdrop.isRecording() ? hasLastBlur(bounds) : recordBlur(bounds, pageGlow))) {
                    canvas.drawRenderNode(blur);
                } else {
                    drawPage(canvas, bounds, pageGlow);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Glass top bar draw failure", ex);
            }

            if (TINT_ALPHA > 0) {
                final int tintLayer = canvas.saveLayerAlpha(
                        bounds.left, bounds.top, bounds.right, bounds.bottom, TINT_ALPHA);
                drawPage(canvas, bounds, pageGlow);
                canvas.restoreToCount(tintLayer);
            }

            if (FADE) {
                if (fadeBottom != bounds.bottom) {
                    fadeBottom = bounds.bottom;
                    fadePaint.setShader(new LinearGradient(0, fadeBottom - FADE_HEIGHT, 0, fadeBottom,
                            FADE_COLORS, null, Shader.TileMode.CLAMP));
                }
                canvas.drawRect(bounds, fadePaint);
            }
            canvas.restoreToCount(saveCount);
        }

        /**
         * @return If the liquid glass was drawn. It ends with its bent edge where the top bar ends, and does not fade out.
         */
        private boolean drawLiquidGlass(Canvas canvas, Rect bounds, @Nullable BiConsumer<Canvas, Rect> pageGlow) {
            View backdrop = backdropRef.get();
            boolean drawn = false;
            if (backdrop != null && canvas.isHardwareAccelerated() && LiquidGlass.isBending()) {
                try {
                    setBlurred(false);
                    drawn = (GlassBackdrop.isRecording() ? hasLastBlur(bounds) : recordBlur(bounds, pageGlow))
                            && LiquidGlassNavBar.drawTopBar(backdrop, canvas, bounds.bottom - glassBelowTopBar,
                                    blurBounds, feed -> feed.drawRenderNode(blur));
                } catch (Exception ex) {
                    Logger.printException(() -> "Liquid glass top bar failure", ex);
                }
            }
            if (!drawn) setBlurred(true);
            return drawn;
        }

        private static void drawPage(Canvas canvas, Rect bounds, @Nullable BiConsumer<Canvas, Rect> pageGlow) {
            canvas.drawColor(ThemeUtils.getAppBackgroundColor());
            if (pageGlow != null) pageGlow.accept(canvas, bounds);
        }

        /**
         * Another blurred backdrop that draws this view keeps the last blur. If that is missing or has another size,
         * this view is drawn again by itself, as it would otherwise stay as it is drawn now.
         *
         * @return If the last blur can be drawn.
         */
        private boolean hasLastBlur(Rect bounds) {
            final boolean hasBlur = blur.hasDisplayList();
            if (!hasBlur || blur.getWidth() != bounds.right || blur.getHeight() != bounds.bottom + BLUR_MARGIN) {
                View backdrop = backdropRef.get();
                if (backdrop != null) backdrop.postInvalidateOnAnimation();
            }
            return hasBlur;
        }

        /**
         * @return If the blur can be drawn.
         */
        private boolean recordBlur(Rect bounds, @Nullable BiConsumer<Canvas, Rect> pageGlow) {
            View backdrop = backdropRef.get();
            View source = sourceRef.get();
            if (backdrop == null || source == null || !(source.getParent() instanceof View sourceParent)) return false;

            backdrop.getLocationInWindow(backdropLocation);
            sourceParent.getLocationInWindow(sourceLocation);

            blurBounds.set(0, 0, bounds.right, bounds.bottom + BLUR_MARGIN);
            blur.setPosition(blurBounds);
            RecordingCanvas recording = blur.beginRecording(blurBounds.right, blurBounds.bottom);
            try {
                // The feed is transparent around its videos, where the feed itself would show through.
                drawPage(recording, blurBounds, pageGlow);
                recording.translate(
                        sourceLocation[0] - backdropLocation[0] - sourceParent.getScrollX(),
                        sourceLocation[1] - backdropLocation[1] - sourceParent.getScrollY());
                GlassBackdrop.drawLive(recording, source, null);
            } finally {
                blur.endRecording();
            }
            if (GlassBackdrop.RENEW_BLUR_AFTER_RECORDING) setBlurEffect();
            return true;
        }

        /**
         * The blur shows the views of the feed as they are, but not those copied into it because a video plays in them.
         */
        private void invalidateIfSourceChanged() {
            try {
                View backdrop = backdropRef.get();
                View source = sourceRef.get();
                // The background is null while the top bar is not glass. The glow of the page can wrap this drawable.
                if (backdrop == null || source == null || backdrop.getBackground() == null || !backdrop.isShown()) return;

                source.getLocationInWindow(sourceLocation);
                backdrop.getLocationInWindow(backdropLocation);
                final int stateHash = 31 * GlassBackdrop.liveStateHash(source)
                        + sourceLocation[1] - backdropLocation[1];
                if (sourceStateHash != stateHash) {
                    sourceStateHash = stateHash;
                    backdrop.invalidate();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Glass top bar source failure", ex);
            }
        }
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    private static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && isPatchIncluded() && GlassStyle.isShown(Settings.TOP_BAR_GLASS);

    private static final boolean FADE = ENABLED && Settings.TOP_BAR_GLASS_FADE.get();

    /**
     * The end of the glass that fades out. Starts a little above the end of the top bar, below the chips.
     */
    private static final int FADE_HEIGHT = Dim.dp28;

    /**
     * How far the glass goes on below the top bar to fade out, at most.
     */
    private static final int FADE_BELOW_TOP_BAR = Dim.dp16;

    /**
     * How far the glass goes on below the top bar.
     */
    private static int glassBelowTopBar;

    /**
     * If the top bar last ended above the end of the status bar. Only used to log when it changes.
     */
    private static boolean topBarScrolledAway;

    private static final int TINT_ALPHA = Math.round(
            SeekBarPreference.clampToRange(Settings.TOP_BAR_GLASS_OPACITY) * 255 / 100f);

    /**
     * If the page shown has the glass top bar.
     */
    private static volatile boolean topBarGlass;

    /**
     * The glass of the view each frosted backdrop is drawn in.
     */
    private static final Map<View, GlassTopBarDrawable> glassOfBackdrops = new WeakHashMap<>();

    /**
     * @return If this patch was included during patching.
     */
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean isEnabled() {
        return ENABLED;
    }

    /**
     * @return If the page shown has the glass top bar, so nothing opaque can be drawn over it.
     */
    public static boolean isTopBarGlass() {
        return topBarGlass;
    }

    /**
     * Injection point.
     * <p>
     * Called before the app gives the top bar another background.
     * If it is a frosted one, {@link #onFrostedTopBarShown()} is called next.
     */
    public static void onTopBarChanged() {
        topBarGlass = false;
    }

    /**
     * Injection point.
     */
    public static void onFrostedTopBarShown() {
        topBarGlass = ENABLED;
    }

    /**
     * Injection point.
     */
    public static boolean useTranslucentTopBar(boolean original) {
        return ENABLED || original;
    }

    /**
     * Injection point.
     * <p>
     * The same flag makes the top bar of a channel transparent, so it is turned on only for a glass top bar.
     */
    public static boolean useFrostedTopBar(boolean original) {
        return topBarGlass || original;
    }

    /**
     * Injection point.
     * <p>
     * The other ways of the app to draw the frosted top bar, which are replaced by {@link GlassTopBarDrawable}.
     */
    public static boolean useTopBarStyle(boolean original) {
        return !ENABLED && original;
    }

    /**
     * Injection point.
     *
     * @param original     Where the glass ends, which is never above the end of the status bar.
     * @param topBarBottom Where the top bar ends. 0 if it is scrolled away.
     */
    public static int getGlassBottom(int original, int topBarBottom) {
        // Without a status bar above it, the top bar is scrolled away completely, and no glass can stay behind.
        // The app still keeps the glass behind the display cutout, which the top bar is laid out below.
        final int glassBottom = original;
        final boolean scrolledAway = topBarBottom < glassBottom;
        final boolean statusBarHidden = scrolledAway && HideStatusBarPatch.isStatusBarHidden();
        if (statusBarHidden) original = Math.max(0, topBarBottom);

        if (topBarScrolledAway != scrolledAway) {
            topBarScrolledAway = scrolledAway;
            final int newGlassBottom = original;
            Logger.printDebug(() -> "Glass top bar scrolled away: " + scrolledAway + " top bar bottom: " + topBarBottom
                    + " glass bottom: " + glassBottom + " -> " + newGlassBottom
                    + " status bar hidden: " + statusBarHidden);
        }

        glassBelowTopBar = FADE ? Math.min(original, FADE_BELOW_TOP_BAR) : 0;
        return original + glassBelowTopBar;
    }

    /**
     * Injection point.
     *
     * @param backdrop The view the glass is the background of.
     * @param source   The view behind it.
     */
    public static void setGlassSource(View backdrop, View source) {
        if (ENABLED) {
            glassOfBackdrops.computeIfAbsent(backdrop, GlassTopBarDrawable::new).sourceRef = new WeakReference<>(source);
        }
    }

    /**
     * Injection point.
     *
     * @param background The blur of the app, set each time the feed is scrolled, or null at the top of the feed.
     */
    public static void setGlassBackground(View backdrop, @Nullable Drawable background) {
        if (ENABLED && background != null) {
            background = glassOfBackdrops.get(backdrop);
        }
        backdrop.setBackground(background);
    }
}
