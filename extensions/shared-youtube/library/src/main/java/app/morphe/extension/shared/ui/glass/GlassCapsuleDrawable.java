/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4338
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import static app.morphe.extension.shared.ui.ColorAlpha.withOpacity;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorMix;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;

/**
 * Draws a navigation bar or a miniplayer as a floating, rounded, translucent capsule, shared by the apps.
 * <p>
 * No extra copy of the content behind the bar is made. If the app draws its own blurred background,
 * that background is kept and clipped to the capsule. The frosted look otherwise comes from a tinted fill,
 * a soft gradient, a rim lit from outside, a dark line inside it and a shadow, all drawn by this drawable,
 * which is set as the background of the navigation bar. Everything outside the capsule is left transparent.
 * The selected button has a rounded indicator, which moves to the next selected button.
 */
@SuppressWarnings("deprecation")
public final class GlassCapsuleDrawable extends Drawable {

    /**
     * What the app tells the drawable.
     */
    public interface Host {
        /**
         * Sets where the capsule is drawn.
         *
         * @param bounds  The bounds of the drawable, the size of the navigation bar.
         * @param capsule Set to the capsule.
         */
        void getCapsule(Rect bounds, RectF capsule);

        /**
         * @return The view of the selected button, or null if none.
         */
        @Nullable
        View getSelectedTabView();

        /**
         * @return If the bar is over a player that is always dark, whatever the app theme,
         *         such as the Shorts player. The bar then keeps the color the app gives it there,
         *         or black, around the capsule.
         */
        default boolean isOverDarkPlayer() {
            return false;
        }

        /**
         * Draws the bar around the capsule over a dark player, by default with the color given.
         */
        default void drawDarkPlayerBar(Canvas canvas, Rect bounds, int color) {
            canvas.drawColor(color);
        }

        /**
         * @return If the capsule is drawn over a playing video, such as a miniplayer that shows the video
         *         behind its controls. The capsule then has the colors it has over a dark player,
         *         but nothing is drawn around it.
         */
        default boolean isOverVideo() {
            return false;
        }

        /**
         * Draws what is behind the bar, such as blurred, if the app does not give the bar a blurred
         * background. The canvas is clipped to the capsule, and the fill of the glass is drawn over it.
         */
        default void drawBackdrop(Canvas canvas) {
        }

        /**
         * @return If the views drawn before the capsule are what is seen behind it. If not, such as over a background
         *         of a parent of the view, liquid glass does not bend it and lets it show through.
         */
        default boolean canCopyBackdrop() {
            return true;
        }

        /**
         * @return Draws in place of the videos behind the capsule, or null if they are left out.
         */
        @Nullable
        default GlassBackdrop.SurfaceDrawer getSurfaceDrawer() {
            return null;
        }

        /**
         * @return The corner radius of the capsule, by default half its height.
         */
        default float getCornerRadius(RectF capsule) {
            return capsule.height() / 2;
        }

        /**
         * @return If the shadow around the capsule is drawn. Not if the view is as large as the capsule and is
         *         clipped, or only the corners of the shadow would show.
         */
        default boolean hasShadow() {
            return true;
        }

        /**
         * @return The top edge of the selected tab indicator region, by default {@code capsule.top}.
         *         When the navigation bar is merged with a miniplayer above it, this restricts the
         *         full-height pill indicator to the navigation bar section of the dock.
         */
        default float getIndicatorTop(RectF capsule) {
            return capsule.top;
        }

        /**
         * @return The ancestor view used to compute the position of the selected tab, which can be
         *         outside the drawable's host view, or null to use the drawable's host view.
         */
        @Nullable
        default View getTabCoordinateRoot() {
            return null;
        }

        /**
         * @param out Set to the text of the label of the tab, in the coordinates of the tab.
         * @return If the tab shows a label. The selected tab indicator is then made wider if its round
         *         corners would cut the label, such as a label longer than the labels of the other tabs.
         */
        default boolean getTabLabelBounds(View tab, RectF out) {
            return false;
        }

        /**
         * Draws the whole capsule in place of the drawable, such as with another glass style.
         *
         * @param capsule The capsule, in the coordinates of the drawable. If the buttons were moved, it is changed to
         *                where they are now, as the touch feedback of the buttons is placed in it.
         * @return If the capsule was drawn. If not, the drawable draws it.
         */
        default boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
            return false;
        }
    }

    private static final int STYLE_UNKNOWN = -1;
    private static final int STYLE_LIGHT = 0;
    private static final int STYLE_DARK = 1;
    private static final int STYLE_DARK_PLAYER = 2;

    private static final int SHADOW_LAYERS = 3;

    private static final long INDICATOR_ANIMATION_MILLISECONDS = 200;

    private static final int INDICATOR_INSET = Dim.dp4;
    private static final int INDICATOR_MAX_WIDTH = Dim.dp(96);
    private static final float STROKE_WIDTH = Dim.dp1;
    /**
     * The rim of the capsule, lit from outside, and the dark line inside it, which give the glass its thickness.
     */
    private static final float RIM_WIDTH = Dim.dp(1.5f);
    private static final float BEVEL_WIDTH = Dim.dp1;
    /**
     * The thin rim of one color, also drawn around the frosted glass of the YouTube player controls and badges.
     */
    public static final float UNIFORM_RIM_WIDTH_DP = 0.7f;
    @ColorInt
    public static final int UNIFORM_RIM_COLOR = 0x33FFFFFF;

    /**
     * The view the drawable is the background of.
     */
    private final View view;
    private final Host host;

    /**
     * How opaque the glass is: 1 keeps the default alphas, 0 is fully clear, 2 doubles them.
     */
    private float opacityScale;

    /**
     * If the glass is tinted white with the dark theme.
     */
    private boolean lightTint;

    /**
     * How bright the rim is: 1 keeps the default alphas, 0 draws no rim, 2 doubles them.
     */
    private float rimScale;

    /**
     * If the rim is a thin line of one color, in place of the rim lit from outside and the dark line inside it.
     */
    private boolean uniformRim;

    /**
     * The color the glass is tinted with, such as of the album art, or 0 for the colors of the theme.
     */
    @ColorInt
    private int tintColor;

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bevelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uniformRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF capsule = new RectF();
    private final RectF labelBounds = new RectF();
    private final Path capsulePath = new Path();

    /**
     * The blurred background of the app, drawn inside the capsule, or null if the app
     * gave the bar a plain color.
     */
    @Nullable
    private Drawable appBackground;

    /**
     * The plain color the app gave the bar over a dark player, such as the theme color of the navigation bar
     * of the Shorts player, drawn around the capsule there, or 0 if the app gave none yet.
     */
    @ColorInt
    private int darkPlayerBarColor;

    /**
     * If drawing the background of the app failed, so it is no longer drawn.
     */
    private static boolean appBackgroundFailed;

    private final Drawable.Callback appBackgroundCallback = new Drawable.Callback() {
        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    };
    private final RectF scratch = new RectF();
    private final int[] windowLocation = new int[2];

    private int style = STYLE_UNKNOWN;
    private int shadowAlpha;
    @ColorInt
    private int sheenTopColor;
    @ColorInt
    private int strokeTopColor;
    @ColorInt
    private int strokeBottomColor;
    /**
     * The rim is brightest at the rounded ends of the capsule, where the light hits the edge.
     */
    @ColorInt
    private int rimEndColor;
    @ColorInt
    private int rimMiddleColor;

    /**
     * The edges of the capsule the gradients were made for.
     */
    private float shaderTop = Float.NaN;
    private float shaderBottom = Float.NaN;
    private float shaderLeft = Float.NaN;
    private float shaderRight = Float.NaN;
    private float shaderRadius = Float.NaN;

    @ColorInt
    private int fillColor;
    /**
     * There is no fill over the blurred background of the app, which has its own tint.
     */
    private boolean fillOverBlur;

    private final ValueAnimator indicatorAnimator = ValueAnimator.ofFloat(0, 1);
    private float animationFromLeft;
    private float animationFromRight;
    private boolean animationFromValid;

    /**
     * The horizontal edges of the selected tab indicator in the last frame.
     */
    private float lastIndicatorLeft;
    private float lastIndicatorRight;
    private boolean lastIndicatorValid;

    /**
     * @param view         The view the drawable is set as the background of.
     * @param opacityScale How opaque the glass is: 1 keeps the default alphas, 0 is fully clear, 2 doubles them.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale) {
        this(view, host, opacityScale, false);
    }

    /**
     * @param lightTint If the glass is tinted white with the dark theme, a lighter and clearer glass,
     *                  instead of with a lighter shade of the background.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale, boolean lightTint) {
        this(view, host, opacityScale, lightTint, 1);
    }

    /**
     * @param rimScale How bright the rim is: 1 keeps the default alphas, 0 draws no rim, 2 doubles them.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale, boolean lightTint, float rimScale) {
        this.view = view;
        this.host = host;
        this.opacityScale = opacityScale;
        this.lightTint = lightTint;
        this.rimScale = rimScale;

        fillPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.BLACK);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(STROKE_WIDTH);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(RIM_WIDTH);
        bevelPaint.setStyle(Paint.Style.STROKE);
        bevelPaint.setStrokeWidth(BEVEL_WIDTH);
        uniformRimPaint.setStyle(Paint.Style.STROKE);
        uniformRimPaint.setStrokeWidth(UNIFORM_RIM_WIDTH_DP * view.getResources().getDisplayMetrics().density);
        uniformRimPaint.setColor(UNIFORM_RIM_COLOR);
        indicatorPaint.setStyle(Paint.Style.FILL);

        indicatorAnimator.setDuration(INDICATOR_ANIMATION_MILLISECONDS);
        indicatorAnimator.setInterpolator(new DecelerateInterpolator());
        indicatorAnimator.addUpdateListener(animation -> invalidateSelf());

        updateStyle();
    }

    /**
     * @return The alpha scaled by the opacity, at most fully opaque.
     */
    public static float scaledAlpha(float alpha, float opacityScale) {
        return Math.max(0, Math.min(1, alpha * opacityScale));
    }

    private float scaledAlpha(float alpha) {
        return scaledAlpha(alpha, opacityScale);
    }

    @ColorInt
    private static int whiten(@ColorInt int color, float fraction) {
        return ColorMix.mix(color, Color.WHITE, fraction);
    }

    /**
     * Makes a color vivid and bright enough to tint the glass, so a dark or dull color of an album art
     * still gives a clear tint.
     */
    @ColorInt
    public static int toTintColor(@ColorInt int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        if (hsv[1] > 0.06f) {
            hsv[1] = Math.max(0.48f, Math.min(0.88f, hsv[1] * 1.3f));
            hsv[2] = Math.max(0.58f, Math.min(0.88f, hsv[2] * 1.4f));
        } else {
            // Gray stays gray.
            hsv[2] = Math.max(0.50f, Math.min(0.80f, hsv[2]));
        }
        return Color.HSVToColor(hsv);
    }

    /**
     * Changes how opaque the glass is, if it is tinted white and how bright the rim is,
     * such as after the settings changed.
     */
    public void setStyle(float opacityScale, boolean lightTint, float rimScale) {
        if (this.opacityScale == opacityScale && this.lightTint == lightTint && this.rimScale == rimScale) return;
        this.opacityScale = opacityScale;
        this.lightTint = lightTint;
        this.rimScale = rimScale;
        style = STYLE_UNKNOWN;
        updateStyle();
    }

    /**
     * @param uniformRim If the rim is a thin line of one color, in place of the rim lit from outside. It has the
     *                   same color with every theme and rim scale, but a rim scale of 0 still draws no rim.
     */
    public void setUniformRim(boolean uniformRim) {
        if (this.uniformRim == uniformRim) return;
        this.uniformRim = uniformRim;
        invalidateSelf();
    }

    /**
     * Tints the glass with a color, such as of the album art.
     *
     * @param color The color, made vivid with {@link #toTintColor(int)}, or 0 for the colors of the theme.
     */
    public void setTintColor(@ColorInt int color) {
        final int newTint = color == 0 ? 0 : toTintColor(color);
        if (newTint == tintColor) return;
        tintColor = newTint;
        style = STYLE_UNKNOWN;
        updateStyle();
    }

    /**
     * Updates the colors if the theme changed or the bar moved over or away from a dark player.
     */
    public void updateStyle() {
        final int newStyle = host.isOverDarkPlayer() || host.isOverVideo()
                ? STYLE_DARK_PLAYER
                : Utils.isDarkModeEnabled() ? STYLE_DARK : STYLE_LIGHT;
        if (newStyle == style) return;
        style = newStyle;

        if (tintColor != 0) {
            // The tint is drawn over the blurred background of the app as well.
            final int base = lightTint ? whiten(tintColor, 0.55f) : tintColor;
            fillColor = withOpacity(base, scaledAlpha(lightTint ? 0.44f : 0.54f));
            sheenTopColor = withOpacity(whiten(tintColor, lightTint ? 0.75f : 0.45f), lightTint ? 0.28f : 0.18f);
            strokeTopColor = withOpacity(whiten(tintColor, 0.70f), 0.40f * rimScale);
            strokeBottomColor = withOpacity(tintColor, 0.12f * rimScale);
            rimEndColor = withOpacity(whiten(tintColor, 0.80f), 0.60f * rimScale);
            rimMiddleColor = withOpacity(whiten(tintColor, 0.50f), 0.18f * rimScale);
            bevelPaint.setColor(withOpacity(Color.BLACK, (lightTint ? 0.18f : 0.30f) * rimScale));
            indicatorPaint.setColor(withOpacity(whiten(tintColor, lightTint ? 0.65f : 0.35f), 0.30f));
            shadowAlpha = Math.round(0.14f * 255);
        } else switch (newStyle) {
            case STYLE_DARK_PLAYER -> {
                // The player is always dark, whatever the app theme.
                fillColor = withOpacity(Color.BLACK, scaledAlpha(0.45f));
                sheenTopColor = withOpacity(Color.WHITE, 0.06f);
                strokeTopColor = withOpacity(Color.WHITE, 0.20f * rimScale);
                strokeBottomColor = withOpacity(Color.WHITE, 0.05f * rimScale);
                rimEndColor = withOpacity(Color.WHITE, 0.45f * rimScale);
                rimMiddleColor = withOpacity(Color.WHITE, 0.10f * rimScale);
                bevelPaint.setColor(withOpacity(Color.BLACK, 0.35f * rimScale));
                indicatorPaint.setColor(withOpacity(Color.WHITE, 0.15f));
                shadowAlpha = Math.round(0.10f * 255);
            }
            case STYLE_DARK -> {
                final int background = ThemeUtils.getAppBackgroundColor();
                fillColor = lightTint
                        ? withOpacity(Color.WHITE, scaledAlpha(0.30f))
                        : withOpacity(whiten(background, 0.14f), scaledAlpha(0.50f));
                sheenTopColor = withOpacity(Color.WHITE, lightTint ? 0.16f : 0.10f);
                strokeTopColor = withOpacity(Color.WHITE, 0.30f * rimScale);
                strokeBottomColor = withOpacity(Color.WHITE, 0.06f * rimScale);
                rimEndColor = withOpacity(Color.WHITE, 0.50f * rimScale);
                rimMiddleColor = withOpacity(Color.WHITE, 0.12f * rimScale);
                bevelPaint.setColor(withOpacity(Color.BLACK, 0.35f * rimScale));
                indicatorPaint.setColor(withOpacity(Color.WHITE, 0.15f));
                shadowAlpha = Math.round(0.10f * 255);
            }
            default -> {
                final int background = ThemeUtils.getAppBackgroundColor();
                fillColor = withOpacity(whiten(background, 0.6f), scaledAlpha(0.50f));
                sheenTopColor = withOpacity(Color.WHITE, 0.35f);
                strokeTopColor = withOpacity(Color.WHITE, 0.95f * rimScale);
                strokeBottomColor = withOpacity(Color.BLACK, 0.07f * rimScale);
                rimEndColor = withOpacity(Color.WHITE, 0.95f * rimScale);
                rimMiddleColor = withOpacity(Color.WHITE, 0.50f * rimScale);
                bevelPaint.setColor(withOpacity(Color.BLACK, 0.08f * rimScale));
                indicatorPaint.setColor(withOpacity(Color.BLACK, 0.08f));
                shadowAlpha = Math.round(0.05f * 255);
            }
        }

        updateFillPaint();

        // The gradients are made again with the new colors.
        shaderTop = Float.NaN;
        invalidateSelf();
    }

    /**
     * @param background The background the app gave the navigation bar.
     */
    public void setAppBackground(@Nullable Drawable background) {
        if (appBackground != null && appBackground != background) {
            appBackground.setCallback(null);
        }

        // Only a color given while the bar is over the dark player, so a color of the bar
        // elsewhere, such as white with the light theme, is never drawn over the player.
        if (background instanceof ColorDrawable colorBackground && host.isOverDarkPlayer()
                && Color.alpha(colorBackground.getColor()) == 255) {
            darkPlayerBarColor = colorBackground.getColor();
        }

        // A plain color or an opaque background is the solid bar of the app, such as in
        // the Shorts player, and is left out so the capsule stays translucent.
        appBackground = background == null || appBackgroundFailed
                || background instanceof ColorDrawable
                || background.getOpacity() == PixelFormat.OPAQUE
                ? null
                : background;
        if (appBackground != null) {
            appBackground.setCallback(appBackgroundCallback);
            appBackground.setVisible(isVisible(), false);
            appBackground.setBounds(getBounds());
        }
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        if (appBackground != null) {
            appBackground.setBounds(bounds);
        }
    }

    /**
     * The view hides and shows its background, which here holds the background of the app, as a view does with
     * its own background. The blurred background of the app drops the copy it recorded when hidden, so it is
     * recorded again once shown.
     */
    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        if (appBackground != null) {
            appBackground.setVisible(visible, restart);
        }
        return changed;
    }

    /**
     * Moves the indicator to the selected button.
     */
    public void onSelectedTabChanged() {
        animationFromValid = lastIndicatorValid;
        animationFromLeft = lastIndicatorLeft;
        animationFromRight = lastIndicatorRight;

        indicatorAnimator.cancel();
        if (animationFromValid) {
            indicatorAnimator.start();
        } else {
            invalidateSelf();
        }
    }

    private void updateShaders() {
        final float radius = host.getCornerRadius(capsule);
        if (capsule.top == shaderTop && capsule.bottom == shaderBottom
                && capsule.left == shaderLeft && capsule.right == shaderRight && radius == shaderRadius) return;
        shaderTop = capsule.top;
        shaderBottom = capsule.bottom;
        shaderLeft = capsule.left;
        shaderRight = capsule.right;
        shaderRadius = radius;

        capsulePath.reset();
        capsulePath.addRoundRect(capsule, radius, radius, Path.Direction.CW);

        // Only made again when the size of the capsule or the colors change, not on every frame.
        sheenPaint.setShader(new LinearGradient(0, capsule.top, 0, capsule.bottom,
                sheenTopColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        strokePaint.setShader(new LinearGradient(0, capsule.top, 0, capsule.bottom,
                strokeTopColor, strokeBottomColor, Shader.TileMode.CLAMP));
        final float end = Math.min(0.5f, radius / capsule.width());
        rimPaint.setShader(new LinearGradient(capsule.left, 0, capsule.right, 0,
                new int[]{rimEndColor, rimMiddleColor, rimMiddleColor, rimEndColor},
                new float[]{0, end, 1 - end, 1}, Shader.TileMode.CLAMP));
    }

    private void updateFillPaint() {
        // The blurred background of the app is already tinted, unless the glass has a tint of its own.
        fillPaint.setColor(fillOverBlur && tintColor == 0 ? Color.TRANSPARENT : fillColor);
    }

    public View getView() {
        return view;
    }

    /**
     * @return The blurred background of the app, or null if the app gave the bar a plain color.
     */
    @Nullable
    public Drawable getAppBackground() {
        return appBackground;
    }

    /**
     * @return The color around the capsule over a dark player. The player is always dark, so it is black
     *         if the app gave none.
     */
    @ColorInt
    public int getDarkPlayerBarColor() {
        return darkPlayerBarColor != 0 ? darkPlayerBarColor : Color.BLACK;
    }

    public float getOpacityScale() {
        return opacityScale;
    }

    public float getRimScale() {
        return rimScale;
    }

    /**
     * @return The color the glass is tinted with, or 0 for the colors of the theme.
     */
    @ColorInt
    public int getTintColor() {
        return tintColor;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        try {
            host.getCapsule(getBounds(), capsule);
            if (capsule.width() <= 0 || capsule.height() <= 0) return;
            if (host.drawCapsule(this, canvas, capsule)) return;

            final float radius = host.getCornerRadius(capsule);
            updateShaders();

            // The dark player can end above the navigation bar, so the background of the window
            // would show around the capsule, which is white with the light theme.
            // The bar keeps the color the app gives it over the player, such as a dark theme color,
            // or black, as the player is always dark.
            if (style == STYLE_DARK_PLAYER && !host.isOverVideo()) {
                host.drawDarkPlayerBar(canvas, getBounds(), getDarkPlayerBarColor());
            }

            // Soft shadow below the capsule.
            for (int i = host.hasShadow() ? SHADOW_LAYERS : 0; i >= 1; i--) {
                scratch.set(capsule);
                scratch.inset(-i * 0.5f * STROKE_WIDTH, -i * 0.5f * STROKE_WIDTH);
                scratch.offset(0, i * STROKE_WIDTH);
                shadowPaint.setAlpha(shadowAlpha / i);
                final float shadowRadius = host.getCornerRadius(scratch);
                canvas.drawRoundRect(scratch, shadowRadius, shadowRadius, shadowPaint);
            }

            final boolean overBlur = appBackground != null && style != STYLE_DARK_PLAYER;
            if (overBlur != fillOverBlur) {
                fillOverBlur = overBlur;
                updateFillPaint();
            }
            if (overBlur) {
                // The blurred background of the app, only inside the capsule.
                final int saveCount = canvas.save();
                try {
                    canvas.clipPath(capsulePath);
                    appBackground.draw(canvas);
                } catch (Exception ex) {
                    // The background of the app may expect to be drawn by the bar itself.
                    Logger.printException(() -> "Glass navigation bar app background failure", ex);
                    appBackgroundFailed = true;
                    setAppBackground(null);
                } finally {
                    canvas.restoreToCount(saveCount);
                }
            } else if (style != STYLE_DARK_PLAYER) {
                final int saveCount = canvas.save();
                try {
                    canvas.clipPath(capsulePath);
                    host.drawBackdrop(canvas);
                } finally {
                    canvas.restoreToCount(saveCount);
                }
            }

            if (Color.alpha(fillPaint.getColor()) != 0) {
                canvas.drawRoundRect(capsule, radius, radius, fillPaint);
            }
            canvas.drawRoundRect(capsule, radius, radius, sheenPaint);

            drawIndicator(canvas);

            if (rimScale <= 0) return;

            if (uniformRim) {
                drawEdgeLine(canvas, radius, uniformRimPaint.getStrokeWidth() / 2, uniformRimPaint);
                return;
            }

            // The dark line inside the rim.
            drawEdgeLine(canvas, radius, RIM_WIDTH + BEVEL_WIDTH / 2, bevelPaint);

            // The rim lit from outside, brighter at the top.
            drawEdgeLine(canvas, radius, RIM_WIDTH / 2, rimPaint);
            drawEdgeLine(canvas, radius, RIM_WIDTH / 2, strokePaint);
        } catch (Exception ex) {
            Logger.printException(() -> "Glass navigation bar draw failure", ex);
        }
    }

    /**
     * Draws a line inside the capsule, with corners that follow the capsule.
     *
     * @param radius The corner radius of the capsule.
     * @param inset  The room between the edge of the capsule and the middle of the line.
     */
    private void drawEdgeLine(Canvas canvas, float radius, float inset, Paint paint) {
        scratch.set(capsule);
        scratch.inset(inset, inset);
        final float lineRadius = Math.max(0, radius - inset);
        canvas.drawRoundRect(scratch, lineRadius, lineRadius, paint);
    }

    private void drawIndicator(Canvas canvas) {
        lastIndicatorValid = false;

        View tab = host.getSelectedTabView();
        if (tab == null || tab.getVisibility() != View.VISIBLE || tab.getWidth() <= 0) return;

        final float tabLeft = getTabLeft(tab);
        if (Float.isNaN(tabLeft)) return;

        final float indicatorTop = Math.max(capsule.top, host.getIndicatorTop(capsule));
        getIndicatorBounds(tabLeft, tab.getWidth(), capsule, indicatorTop, scratch);
        // The corners follow the corners of the capsule, half the height with a round capsule.
        final float radius = getIndicatorRadius(host.getCornerRadius(capsule), scratch.height());
        if (host.getTabLabelBounds(tab, labelBounds)) {
            labelBounds.offset(tabLeft, getTabTop(tab));
            fitIndicatorToLabel(scratch, radius, labelBounds, INDICATOR_INSET, capsule.left, capsule.right);
        }
        final float targetLeft = scratch.left;
        final float targetRight = scratch.right;

        float left = targetLeft;
        float right = targetRight;
        if (animationFromValid && indicatorAnimator.isRunning()) {
            final float fraction = (float) indicatorAnimator.getAnimatedValue();
            left = animationFromLeft + (targetLeft - animationFromLeft) * fraction;
            right = animationFromRight + (targetRight - animationFromRight) * fraction;
        }
        if (right - left <= 0) return;

        scratch.set(left, scratch.top, right, scratch.bottom);
        if (scratch.height() <= 0) return;
        canvas.drawRoundRect(scratch, radius, radius, indicatorPaint);

        lastIndicatorLeft = left;
        lastIndicatorRight = right;
        lastIndicatorValid = true;
    }

    /**
     * @return The left of the tab in the coordinates of the view, or NaN if the tab is not visible.
     */
    public float getTabLeft(View tab) {
        View root = host.getTabCoordinateRoot();
        return root == null
                ? GlassNavigationBarLayout.getLeftIn(tab, view)
                : GlassNavigationBarLayout.getLeftIn(tab, root) + getOffsetInWindow(root, 0);
    }

    /**
     * @return The top of the tab in the coordinates of the view.
     */
    public int getTabTop(View tab) {
        View root = host.getTabCoordinateRoot();
        return root == null
                ? GlassNavigationBarLayout.getTopIn(tab, view)
                : GlassNavigationBarLayout.getTopIn(tab, root) + getOffsetInWindow(root, 1);
    }

    /**
     * @param axis 0 for the horizontal, 1 for the vertical position.
     * @return The position of the other view in the coordinates of the view. Neither has to hold the other.
     */
    private int getOffsetInWindow(View other, int axis) {
        other.getLocationInWindow(windowLocation);
        final int position = windowLocation[axis];
        view.getLocationInWindow(windowLocation);
        return position - windowLocation[axis];
    }

    /**
     * The selected button indicator of a button, also used for the touch feedback of the buttons.
     *
     * @param tabLeft  The left of the button, in the coordinates of the capsule.
     * @param tabWidth The width of the button.
     * @param top      The top of the part of the capsule the buttons are in.
     * @param out      Set to the indicator.
     */
    public static void getIndicatorBounds(float tabLeft, float tabWidth, RectF capsule, float top, RectF out) {
        float left = tabLeft + INDICATOR_INSET;
        float right = tabLeft + tabWidth - INDICATOR_INSET;
        if (right - left > INDICATOR_MAX_WIDTH) {
            final float center = (left + right) / 2;
            left = center - INDICATOR_MAX_WIDTH / 2f;
            right = center + INDICATOR_MAX_WIDTH / 2f;
        }
        out.set(Math.max(left, capsule.left + INDICATOR_INSET), top + INDICATOR_INSET,
                Math.min(right, capsule.right - INDICATOR_INSET), capsule.bottom - INDICATOR_INSET);
    }

    /**
     * Makes a selected button indicator wider if its round corners would cut the label of the button,
     * such as a label longer than the usual labels, which the width of the buttons comes from.
     *
     * @param indicator    The indicator, made wider if needed.
     * @param radius       The corner radius of the indicator.
     * @param label        The text of the label, in the coordinates of the indicator.
     * @param inset        The least room between the label and the edges of the indicator,
     *                     also between the indicator and the ends of the capsule.
     * @param capsuleLeft  The left end of the capsule.
     * @param capsuleRight The right end of the capsule.
     */
    public static void fitIndicatorToLabel(RectF indicator, float radius, RectF label, float inset,
                                           float capsuleLeft, float capsuleRight) {
        // How far the top or the bottom of the label reaches into the round corners.
        final float depth = Math.min(radius, Math.max(indicator.top + radius - label.top,
                label.bottom - (indicator.bottom - radius)));
        final float cornerRoom = depth > 0 ? radius - (float) Math.sqrt(radius * radius - depth * depth) : 0;
        indicator.left = Math.max(capsuleLeft + inset, Math.min(indicator.left, label.left - inset - cornerRoom));
        indicator.right = Math.min(capsuleRight - inset, Math.max(indicator.right, label.right + inset + cornerRoom));
    }

    /**
     * @return The corner radius of the selected button indicator inside a capsule with this corner radius.
     */
    public static float getIndicatorRadius(float capsuleRadius, float indicatorHeight) {
        return Math.max(0, Math.min(indicatorHeight / 2, capsuleRadius - INDICATOR_INSET));
    }

    /**
     * @return If the capsule is drawn dark, with the dark theme or over a dark player.
     */
    public boolean isDark() {
        return style == STYLE_DARK || style == STYLE_DARK_PLAYER;
    }

    /**
     * The selected button indicator a button has in this capsule, see {@link ButtonRipple}.
     *
     * @param out Set to the indicator, in the coordinates of the button.
     * @return The corner radius of the indicator, or NaN if the capsule or the button is not laid out.
     */
    public float getButtonIndicator(View button, RectF out) {
        final float buttonLeft = getTabLeft(button);
        if (capsule.isEmpty() || Float.isNaN(buttonLeft)) return Float.NaN;

        getIndicatorBounds(buttonLeft, button.getWidth(), capsule,
                Math.max(capsule.top, host.getIndicatorTop(capsule)), out);
        final float radius = getIndicatorRadius(host.getCornerRadius(capsule), out.height());
        out.offset(-buttonLeft, -getTabTop(button));
        return radius;
    }

    /**
     * Where the touch feedback of a button is drawn.
     */
    public interface ButtonIndicator {
        /**
         * @param out Set to the selected button indicator of the button, in the coordinates of the button.
         * @return The corner radius of the indicator, or NaN if the button has none yet.
         */
        float getButtonIndicator(View button, RectF out);
    }

    /**
     * Touch feedback of a navigation button, drawn inside its selected button indicator. The apps give
     * the buttons an unbounded ripple, which is drawn on the bar, the parent with a background, past the capsule.
     * <p>
     * The indicator of liquid glass is a bubble that moves to the touched button, so there the feedback has no edge,
     * which would look like a second bubble.
     */
    public static final class ButtonRipple extends RippleDrawable {
        private static final int COLOR_DARK = 0x33FFFFFF;
        private static final int COLOR_LIGHT = 0x1F000000;
        private static final int GLOW_ENTER_MILLISECONDS = 60;
        private static final int GLOW_EXIT_MILLISECONDS = 200;

        private final boolean dark;
        private final boolean liquid;
        private final IndicatorMask mask;
        /**
         * The indicator when the ripple was made. The mask of a ripple is only drawn again when its size changes.
         */
        private final RectF indicator = new RectF();
        private final float radius;
        private final RectF scratch = new RectF();

        public ButtonRipple(View button, ButtonIndicator source, boolean dark) {
            this(button, source, dark, LiquidGlass.isActive(), new IndicatorMask(button, source));
        }

        private ButtonRipple(View button, ButtonIndicator source, boolean dark, boolean liquid, IndicatorMask mask) {
            super(ColorStateList.valueOf(liquid ? Color.TRANSPARENT : dark ? COLOR_DARK : COLOR_LIGHT),
                    liquid ? createGlow(button, source, dark ? COLOR_DARK : COLOR_LIGHT) : null, mask);
            this.dark = dark;
            this.liquid = liquid;
            this.mask = mask;
            radius = source.getButtonIndicator(button, indicator);
        }

        private static Drawable createGlow(View button, ButtonIndicator source, @ColorInt int color) {
            StateListDrawable glow = new StateListDrawable();
            glow.setEnterFadeDuration(GLOW_ENTER_MILLISECONDS);
            glow.setExitFadeDuration(GLOW_EXIT_MILLISECONDS);
            glow.addState(new int[]{android.R.attr.state_pressed}, new IndicatorGlow(button, source, color));
            glow.addState(new int[]{android.R.attr.state_focused}, new IndicatorGlow(button, source, color));
            return glow;
        }

        /**
         * @return If the ripple has the colors given and the glass style used now.
         */
        public boolean hasStyle(boolean dark) {
            return dark == this.dark && liquid == LiquidGlass.isActive();
        }

        /**
         * @return If the ripple also has the indicator the button has now.
         */
        public boolean matches(boolean dark) {
            if (!hasStyle(dark)) return false;
            final float newRadius = mask.source.getButtonIndicator(mask.button, scratch);
            return Float.compare(newRadius, radius) == 0 && (Float.isNaN(radius) || scratch.equals(indicator));
        }

        /**
         * Gives the buttons that still have a ripple their own background again.
         *
         * @param appBackgrounds Button -> its background before the ripple. Cleared.
         */
        public static void restoreBackgrounds(Map<View, Drawable> appBackgrounds) {
            for (Map.Entry<View, Drawable> entry : appBackgrounds.entrySet()) {
                View button = entry.getKey();
                if (button.getBackground() instanceof ButtonRipple) {
                    button.setBackground(entry.getValue());
                }
            }
            appBackgrounds.clear();
        }
    }

    /**
     * The selected button indicator of a button, where its touch feedback is drawn.
     */
    private static final class IndicatorMask extends TranslucentDrawable {
        private final View button;
        private final ButtonIndicator source;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF indicator = new RectF();

        IndicatorMask(View button, ButtonIndicator source) {
            this.button = button;
            this.source = source;
            paint.setColor(Color.WHITE);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            final float radius = source.getButtonIndicator(button, indicator);
            if (Float.isNaN(radius)) {
                canvas.drawRect(bounds, paint);
                return;
            }
            indicator.offset(bounds.left, bounds.top);
            canvas.drawRoundRect(indicator, radius, radius, paint);
        }
    }

    /**
     * A light in the middle of the selected button indicator of a button, which fades out to its edge. The mask of a
     * ripple can not fade out, as it is only used to cut the ripple off.
     */
    private static final class IndicatorGlow extends TranslucentDrawable {
        private final View button;
        private final ButtonIndicator source;
        @ColorInt
        private final int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF indicator = new RectF();

        IndicatorGlow(View button, ButtonIndicator source, @ColorInt int color) {
            this.button = button;
            this.source = source;
            this.color = color;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (Float.isNaN(source.getButtonIndicator(button, indicator)) || indicator.isEmpty()) return;

            Rect bounds = getBounds();
            indicator.offset(bounds.left, bounds.top);
            final float radius = Math.min(indicator.width(), indicator.height()) / 2;
            paint.setShader(new RadialGradient(indicator.centerX(), indicator.centerY(), radius,
                    color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawCircle(indicator.centerX(), indicator.centerY(), radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            if (paint.getAlpha() != alpha) {
                paint.setAlpha(alpha);
                invalidateSelf();
            }
        }
    }

    @Override
    public void setAlpha(int alpha) {
        // The glass keeps its own translucency.
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        // The colors come from the theme.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
