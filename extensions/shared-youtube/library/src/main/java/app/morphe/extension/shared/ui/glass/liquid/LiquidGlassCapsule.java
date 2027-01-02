/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassNavigationBarLayout;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Params;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Style;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Surface;

/**
 * The liquid glass of a {@link LiquidGlassPlace}. It is drawn again only when it changes by itself or when
 * the copy of the page behind it is outdated, as the pages move in that copy by themselves.
 */
final class LiquidGlassCapsule {

    static final int TINT_DARK = 0xFF1A1C22;
    static final int TINT_LIGHT = 0xFFFFFFFF;
    private static final int TINT_DARK_PLAYER = 0xFF12141A;
    private static final int TINT_VIDEO = 0x4D14161A;
    static final float MIN_TINT_ALPHA = 0.04f;
    static final float MAX_TINT_ALPHA = 0.78f;
    /**
     * The blur of the glass with small text, which is over the texts of the page.
     */
    private static final float SMALL_TEXT_BLUR_DP = 5;
    static final float MAX_VIBRANCE = 1.24f;
    static final float CONTRAST_TINT = 0.55f;
    private static final int ICON_COLOR_DARK = Color.WHITE;
    private static final int ICON_COLOR_LIGHT = 0xFF0F172A;

    /**
     * Room between the capsule and the search button, and between them and the edges of the screen.
     */
    private static final float SEARCH_GAP_DP = 9;
    private static final float SEARCH_MARGIN_DP = 12;
    /**
     * The search button is left out of a bar that has less room than this for the other buttons.
     */
    private static final float MIN_BUTTONS_WIDTH_DP = 120;
    /**
     * How small the other buttons get to make room for the search button.
     */
    private static final float MIN_BUTTONS_SCALE = 0.78f;
    private static final float MIN_BUTTONS_SCALE_Y = 0.88f;
    private static final float PRESSED_SCALE = 0.90f;

    private static final float BUBBLE_INSET_DP = 4;
    private static final float TOUCH_GLOW = 0.85f;
    private static final int FALLBACK_SHADOW_LAYERS = 4;

    private static final Params PARAMS = new Params();
    private static final Rect AREA = new Rect();
    private static final RectF SCRATCH = new RectF();
    private static final Path CLIP = new Path();
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint ICON = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        ICON.setStyle(Paint.Style.STROKE);
        ICON.setStrokeCap(Paint.Cap.ROUND);
    }

    private final LiquidGlassPlace place;
    private final Surface surface = new Surface();
    private final Surface searchSurface = new Surface();
    final LiquidGlassBubble bubble = new LiquidGlassBubble();
    private final RectF bubbleBounds = new RectF();
    private final RectF labelBounds = new RectF();
    /**
     * The page behind the glass, or null before Android 13.
     */
    @Nullable
    private final LiquidGlassBackdrop backdrop;
    /**
     * If the glass was last drawn with the page behind it.
     */
    private boolean showsBackdrop;
    /**
     * If the view was invalidated for an outdated page and the glass was not drawn since. A view that no longer shows
     * the glass would otherwise be invalidated before each frame.
     */
    private boolean redrawRequested;
    /**
     * Draws in place of the videos behind the glass, or null if they are left out.
     */
    @Nullable
    private GlassBackdrop.SurfaceDrawer surfaces;

    /**
     * The touches of the navigation bar. Only used if the place has {@link LiquidGlassPlace#tabActions()}.
     */
    final LiquidGlassTabLens lens;

    /**
     * The glass and the search button in the view, as they were last drawn. The search button is empty if not shown.
     */
    final RectF capsule = new RectF();
    final RectF search = new RectF();
    boolean searchPressed;
    private float buttonsScale = 1;

    boolean isDark;
    float cornerRadius;
    float rimScale;
    /**
     * The color around the glass over a dark player, or 0 if it is over a page.
     */
    private int darkPlayerColor;

    LiquidGlassCapsule(View view, LiquidGlassPlace place) {
        this.place = place;
        lens = new LiquidGlassTabLens(this, place.tabActions());
        backdrop = LiquidGlassEngine.SUPPORTED
                ? new LiquidGlassBackdrop(place.playerId(), place.scrimId(), place.insidePage())
                : null;

        ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
            onPreDraw(view);
            return true;
        };
        WindowListeners.addWhileAttached(view,
                observer -> observer.addOnPreDrawListener(preDrawListener),
                observer -> {
                    observer.removeOnPreDrawListener(preDrawListener);
                    lens.cancel();
                    clearBackdrop();
                });
    }

    /**
     * A view that is invalidated here is still drawn in the same frame.
     */
    private void onPreDraw(View view) {
        try {
            if (!LiquidGlass.isActive()) {
                // Turned off in the settings.
                clearBackdrop();
                if (place.tabActions() != null) {
                    lens.cancel();
                    placeButtons(view, 0, 1);
                }
                return;
            }
            if (LiquidGlassEngine.SUPPORTED && backdrop != null && showsBackdrop && !redrawRequested
                    && view.isShown() && backdrop.isOutdated(view, surfaces)) {
                redrawRequested = true;
                view.invalidate();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
    }

    private void clearBackdrop() {
        if (LiquidGlassEngine.SUPPORTED && showsBackdrop && backdrop != null) {
            showsBackdrop = false;
            backdrop.clear();
        }
    }

    /**
     * @param bounds The capsule as it is laid out. Changed to where the buttons are if they made room for the search
     *               button, without their scale, as the buttons place their touch feedback in it.
     */
    void draw(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host, Canvas canvas, RectF bounds) {
        redrawRequested = false;
        View view = drawable.getView();
        final float density = view.getResources().getDisplayMetrics().density;
        final boolean overDarkPlayer = host.isOverDarkPlayer();
        final boolean overVideo = host.isOverVideo();
        isDark = overDarkPlayer || overVideo || Utils.isDarkModeEnabled();
        darkPlayerColor = overDarkPlayer ? drawable.getDarkPlayerBarColor() : 0;
        rimScale = drawable.getRimScale();

        capsule.set(bounds);
        LiquidGlassPlace.TabActions tabActions = place.tabActions();
        if (tabActions != null) {
            placeSearch(view, tabActions.isSearchShown() && !overDarkPlayer, density);
            View buttons = getButtons(view);
            if (buttons != null && !search.isEmpty()) {
                bounds.left = buttons.getLeft() + buttons.getTranslationX();
                bounds.right = buttons.getRight() + buttons.getTranslationX();
            }
        }
        cornerRadius = LiquidGlassEngine.clamp(host.getCornerRadius(capsule), 0,
                Math.min(capsule.width(), capsule.height()) / 2);

        if (overVideo) {
            // The video is on a surface below the window, so it is seen through the glass but cannot be bent.
            clearBackdrop();
            FILL.setColor(LiquidGlassEngine.withAlpha(TINT_VIDEO,
                    Color.alpha(TINT_VIDEO) / 255f * LiquidGlass.getReadabilityTint()));
            canvas.drawRoundRect(capsule, cornerRadius, cornerRadius, FILL);
            LiquidGlassEngine.drawFinish(canvas, capsule, cornerRadius, true, false,
                    LiquidGlassEngine.GLOSS_PERCENT / 100f, rimScale, 1, density);
            return;
        }
        if (overDarkPlayer) {
            host.drawDarkPlayerBar(canvas, drawable.getBounds(), darkPlayerColor);
        }

        if (LiquidGlassEngine.SUPPORTED && backdrop != null && !overDarkPlayer && host.canCopyBackdrop()
                && canvas.isHardwareAccelerated()) {
            surfaces = host.getSurfaceDrawer();
            backdrop.update(view, surfaces);
            showsBackdrop = true;
        } else {
            clearBackdrop();
        }

        final boolean hasBubble = placeBubble(drawable, host, density);
        setParams(drawable, overDarkPlayer, density);
        PARAMS.setRadius(cornerRadius);
        if (hasBubble) {
            PARAMS.indicator = bubbleBounds;
            PARAMS.indRadius = GlassCapsuleDrawable.getIndicatorRadius(cornerRadius, bubbleBounds.height());
            PARAMS.indZoom = true;
            PARAMS.stretchHint = bubble.getStretch();
        }
        if (lens.isPressed() && capsule.contains(lens.getTouchX(), lens.getTouchY())) {
            PARAMS.touchX = lens.getTouchX();
            PARAMS.touchY = lens.getTouchY();
            PARAMS.touchGlow = TOUCH_GLOW;
        }
        drawGlass(canvas, surface, capsule, cornerRadius, drawable, host, density);

        if (!search.isEmpty()) {
            drawSearch(canvas, drawable, host, density);
        }
    }

    private void setParams(GlassCapsuleDrawable drawable, boolean overDarkPlayer, float density) {
        int tintColor = drawable.getTintColor();
        if (tintColor == 0 && overDarkPlayer) tintColor = TINT_DARK_PLAYER;
        setLook(PARAMS, place.kind(), capsule.height(), tintColor, drawable.getOpacityScale(), rimScale, isDark, density);
        if (overDarkPlayer) {
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    Math.max(0.28f, LiquidGlass.getTint()) * getTintScale(drawable.getOpacityScale()), 0.16f, 0.65f);
        }
    }

    /**
     * Sets how a glass over a page looks, also in the preview of the settings.
     *
     * @param tintColor The color of the glass, or 0 for the color of the theme.
     */
    static void setLook(Params params, LiquidGlassPlace.Kind kind, float height, int tintColor, float opacityScale,
                        float rimScale, boolean isDark, float density) {
        params.setLook(Style.BAR, height, density);
        // Apply the exact sliding-droplet edge physics, clarity, and color tuning to the navbar & Search orb.
        params.lensMode = true;
        if (kind.smallText) {
            params.frostPx = SMALL_TEXT_BLUR_DP * density;
        }
        final float readabilityTint = LiquidGlass.getReadabilityTint();
        params.contrastTint = CONTRAST_TINT * readabilityTint;
        params.vibrance = Math.min(params.vibrance, MAX_VIBRANCE);
        params.isDark = isDark;
        params.rimScale = rimScale;
        params.tintColor = tintColor != 0 ? tintColor : isDark ? TINT_DARK : TINT_LIGHT;
        params.tintAlpha = LiquidGlassEngine.clamp(LiquidGlass.getTint() * getTintScale(opacityScale),
                MIN_TINT_ALPHA * readabilityTint, MAX_TINT_ALPHA);
        if (kind.tabs) {
            // Keep shadow radius compact with cubic falloff so navbar and detached Search orb shadows never overlap
            // inside the 9dp gap between them (eliminating double-darkening/grain).
            params.shadowAlpha = isDark ? 0.22f : 0.09f;
            params.shadowBlurPx = 10.5f * density;
            params.shadowOffsetY = 3.0f * density;
        } else if (kind.clipped) {
            params.shadowAlpha = 0;
        } else {
            params.shadowAlpha = isDark ? 0.16f : 0.07f;
            params.shadowBlurPx = 12 * density;
            params.shadowOffsetY = 3 * density;
        }
    }

    private static float getTintScale(float opacityScale) {
        return LiquidGlassEngine.clamp(0.65f + opacityScale * 0.45f, 0.35f, 1.85f);
    }

    private void drawGlass(Canvas canvas, Surface glass, RectF shape, float radius, GlassCapsuleDrawable drawable,
                           GlassCapsuleDrawable.Host host, float density) {
        PARAMS.getArea(shape, density, AREA);
        if (!glass.render(canvas, shape, AREA, density, PARAMS,
                LiquidGlassEngine.SUPPORTED && showsBackdrop && backdrop != null ? backdrop::draw : null)) {
            drawFallback(canvas, shape, radius, drawable, host, density);
        }
    }

    /**
     * Draws what is behind the glass, for the lens over it.
     *
     * @param canvas A canvas that starts where the view starts.
     */
    void drawBackdrop(Canvas canvas) {
        if (LiquidGlassEngine.SUPPORTED && showsBackdrop && backdrop != null) {
            backdrop.draw(canvas);
        } else {
            canvas.drawColor(darkPlayerColor);
        }
    }

    /**
     * Makes room for the search button. The capsule and its buttons move to the side, and get smaller if there is
     * too little room.
     */
    private void placeSearch(View bar, boolean shown, float density) {
        search.setEmpty();
        View buttons = getButtons(bar);
        if (buttons == null) return;

        // The capsule as it is laid out, without the move of the buttons of the last frame.
        capsule.left = Math.max(bar.getPaddingLeft(), buttons.getLeft());
        capsule.right = Math.min(bar.getWidth() - bar.getPaddingRight(), buttons.getRight());

        final float size = capsule.height();
        final float room = size + SEARCH_GAP_DP * density;
        final float maxWidth = bar.getWidth() - 2 * SEARCH_MARGIN_DP * density - room;
        if (!shown || maxWidth < MIN_BUTTONS_WIDTH_DP * density) {
            searchPressed = false;
            placeButtons(bar, 0, 1);
            return;
        }

        final float width = Math.min(capsule.width(), maxWidth);
        capsule.left = (bar.getWidth() - width - room) / 2;
        capsule.right = capsule.left + width;
        search.set(capsule.right + room - size, capsule.top, capsule.right + room, capsule.bottom);
        placeButtons(bar, capsule.centerX() - (buttons.getLeft() + buttons.getRight()) / 2f,
                LiquidGlassEngine.clamp(width / buttons.getWidth(), MIN_BUTTONS_SCALE, 1));
    }

    private void placeButtons(View bar, float translationX, float scale) {
        buttonsScale = scale;
        View buttons = getButtons(bar);
        if (buttons == null) return;
        // The bar has the room beside the capsule as padding, which moved buttons are drawn over.
        ((ViewGroup) bar).setClipToPadding(translationX == 0);
        buttons.setTranslationX(translationX);
        buttons.setScaleX(scale);
        buttons.setScaleY(Math.max(MIN_BUTTONS_SCALE_Y, scale));
    }

    /**
     * @return The view that holds the buttons of the navigation bar.
     */
    @Nullable
    static ViewGroup getButtons(View bar) {
        return bar instanceof ViewGroup group && group.getChildAt(0) instanceof ViewGroup buttons
                && buttons.getWidth() > 0 ? buttons : null;
    }

    /**
     * @param laidOutLeft The left of a button without the scale of the buttons, or NaN if it is not shown.
     */
    private float scaleButtonLeft(float laidOutLeft) {
        final float center = capsule.centerX();
        return center + (laidOutLeft - center) * buttonsScale;
    }

    /**
     * @return The center of a button in the navigation bar, or NaN if it is not shown.
     */
    float getButtonCenter(View button, View bar) {
        return scaleButtonLeft(GlassNavigationBarLayout.getLeftIn(button, bar)) + button.getWidth() * buttonsScale / 2;
    }

    /**
     * Sets {@link #bubbleBounds}, and draws the glass again while the bubble moves.
     *
     * @return If the bubble is shown.
     */
    private boolean placeBubble(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host, float density) {
        View button = null;
        if (place.kind().tabs) {
            // The button that was let go under the lens is selected only after its click.
            button = lens.getOpenedButton();
            if (button == null) button = host.getSelectedTabView();
        }
        if (lens.isLifted() || button == null
                || button.getVisibility() != View.VISIBLE || button.getWidth() <= 0) {
            return false;
        }
        final float left = scaleButtonLeft(drawable.getTabLeft(button));
        if (Float.isNaN(left)) return false;

        GlassCapsuleDrawable.getIndicatorBounds(left, button.getWidth() * buttonsScale, capsule,
                Math.max(capsule.top, host.getIndicatorTop(capsule)), bubbleBounds);
        final float inset = BUBBLE_INSET_DP * density;
        if (host.getTabLabelBounds(button, labelBounds)) {
            labelBounds.left = left + labelBounds.left * buttonsScale;
            labelBounds.right = left + labelBounds.right * buttonsScale;
            labelBounds.offset(0, drawable.getTabTop(button));
            GlassCapsuleDrawable.fitIndicatorToLabel(bubbleBounds,
                    GlassCapsuleDrawable.getIndicatorRadius(cornerRadius, bubbleBounds.height()),
                    labelBounds, inset, capsule.left, capsule.right);
        }
        if (bubbleBounds.isEmpty()) return false;

        if (bubble.move(bubbleBounds, capsule.left + inset / 2, capsule.right - inset / 2, density)) {
            drawable.getView().postInvalidateOnAnimation();
        }
        return !bubbleBounds.isEmpty();
    }

    private void drawSearch(Canvas canvas, GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                            float density) {
        final int saveCount = canvas.save();
        if (searchPressed) {
            canvas.scale(PRESSED_SCALE, PRESSED_SCALE, search.centerX(), search.centerY());
        }
        final float radius = search.height() / 2;
        PARAMS.setRadius(radius);
        PARAMS.indicator = null;
        PARAMS.touchGlow = 0;
        drawGlass(canvas, searchSurface, search, radius, drawable, host, density);
        drawSearchIcon(canvas, ICON, search.centerX(), search.centerY(), search.height() * 0.165f,
                2.25f * density, isDark);
        canvas.restoreToCount(saveCount);
    }

    static void drawSearchIcon(Canvas canvas, Paint paint, float centerX, float centerY, float radius,
                               float strokeWidth, boolean isDark) {
        paint.setColor(isDark ? ICON_COLOR_DARK : ICON_COLOR_LIGHT);
        paint.setStrokeWidth(strokeWidth);
        // The handle at the bottom right, with both together in the middle.
        final float circleX = centerX - radius * 0.22f;
        final float circleY = centerY - radius * 0.22f;
        canvas.drawCircle(circleX, circleY, radius, paint);
        canvas.drawLine(circleX + radius * 0.72f, circleY + radius * 0.72f,
                circleX + radius * 1.50f, circleY + radius * 1.50f, paint);
    }

    /**
     * Draws the glass without the shader, over the blurred background of the app, or over the one of the bar.
     */
    private void drawFallback(Canvas canvas, RectF shape, float radius, GlassCapsuleDrawable drawable,
                              GlassCapsuleDrawable.Host host, float density) {
        FILL.setColor(Color.BLACK);
        for (int i = FALLBACK_SHADOW_LAYERS; i >= 1; i--) {
            SCRATCH.set(shape);
            SCRATCH.inset(-0.5f * i * density, 0);
            SCRATCH.top += i * density;
            SCRATCH.bottom += 2 * i * density;
            FILL.setAlpha((PARAMS.isDark ? 36 : 18) / i);
            canvas.drawRoundRect(SCRATCH, radius, radius, FILL);
        }
        final boolean overPage = darkPlayerColor == 0;
        Drawable appBackground = overPage ? drawable.getAppBackground() : null;
        if (overPage) {
            final int saveCount = canvas.save();
            CLIP.rewind();
            CLIP.addRoundRect(shape, radius, radius, Path.Direction.CW);
            canvas.clipPath(CLIP);
            if (appBackground != null) {
                appBackground.draw(canvas);
            } else {
                host.drawBackdrop(canvas);
            }
            canvas.restoreToCount(saveCount);
        }
        // Without a blur behind it, the tint hides enough of the page for the buttons to be readable.
        final float alpha = appBackground != null ? PARAMS.tintAlpha * 0.65f
                : Math.max(PARAMS.tintAlpha, (PARAMS.isDark ? 0.52f : 0.68f) * LiquidGlass.getReadabilityTint());
        FILL.setColor(LiquidGlassEngine.withAlpha(PARAMS.tintColor, alpha));
        canvas.drawRoundRect(shape, radius, radius, FILL);

        RectF indicator = PARAMS.indicator;
        if (indicator != null) {
            FILL.setColor(LiquidGlassEngine.withAlpha(Color.WHITE, PARAMS.isDark ? 0.18f : 0.44f));
            canvas.drawRoundRect(indicator, PARAMS.indRadius, PARAMS.indRadius, FILL);
            LiquidGlassEngine.drawRim(canvas, indicator, PARAMS.indRadius, PARAMS.isDark, density, PARAMS.glossScale);
        }
        LiquidGlassEngine.drawFinish(canvas, shape, radius, PARAMS.isDark, false,
                PARAMS.glossScale, PARAMS.rimScale, 1, density);
    }
}
