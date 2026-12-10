/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5082
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 *
 * Feature ported from <a href="https://github.com/Archimetrix/VIVIMUSIC_XTEN">ViviMusic Xten</a>
 * (AGPL-3.0) with permission from the original author to license this Morphe adaptation under
 * plain GPLv3. All code in this file is new for Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.media.MediaPlayer;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.ui.LyricsPanelInstaller;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Plays an artwork video in a loop over the player artwork, or as the background of the full
 * player, while the player artwork is shown and the music plays.
 */
@SuppressLint("ViewConstructor")
final class AnimatedArtworkView extends TextureView
        implements TextureView.SurfaceTextureListener, ViewTreeObserver.OnPreDrawListener {

    private static final int PLAYER_PAGE_ID = ResourceUtils.getIdentifier(ResourceType.ID, "player_page");
    private static final int MINI_PLAYER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player");

    /**
     * The miniplayer fades in while the player collapses. From this alpha on, the player is
     * treated as collapsed.
     */
    private static final float MINI_PLAYER_SHOWN_ALPHA = 0.85f;

    /**
     * Darkness of the background video at each fade position, at the default brightness.
     * The top is darkened and the bottom more so, so the player controls can be read over
     * a bright video.
     */
    private static final float[] FADE_ALPHAS = {0.45f, 0f, 0f, 0.55f, 0.9f};
    private static final float[] FADE_POSITIONS = {0f, 0.22f, 0.38f, 0.7f, 1f};
    /**
     * Brightness of the default fade, as the average brightness of the video it leaves.
     */
    private static final int FADE_DEFAULT_BRIGHTNESS = 65;

    private static final int IMAGE_ALPHA_TRANSPARENT = 0;
    private static final int IMAGE_ALPHA_OPAQUE = 255;

    private static final long FULLSCREEN_AUTO_HIDE_DELAY_MS = 5000L;
    private static final long FULLSCREEN_FADE_OUT_MS = 220L;
    private static final long FULLSCREEN_FADE_IN_MS = 90L;

    /**
     * Darkens only the top and bottom edges of a Canvas so white player controls remain legible
     * over bright frames. The controls are drawn above this TextureView and stay undimmed.
     */
    private static final class PlayerBackgroundScrimDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PlayerBackgroundScrimDrawable() {
            paint.setShader(new LinearGradient(0, 0, 0, 1,
                    new int[]{
                            0x55000000, 0x36000000, Color.TRANSPARENT, Color.TRANSPARENT,
                            0x2A000000, 0x4D000000, 0x66000000
                    },
                    new float[]{0f, 0.06f, 0.20f, 0.48f, 0.58f, 0.76f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;

            canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width(), bounds.height());
            canvas.drawRect(0, 0, 1, 1, paint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable android.graphics.ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private record ClipState(ViewGroup group, boolean clipChildren, boolean clipToPadding,
                             boolean clipToOutline) {
    }

    private final ImageView thumbnail;
    private final File file;
    /**
     * If the video is shown over the whole player page instead of over the player artwork.
     */
    private final boolean playerBackground;

    // Player background only.
    /**
     * Darkens the video behind the player controls. TextureView can't draw a foreground,
     * so this is a separate view above it that follows its bounds and transparency.
     */
    @Nullable
    private View fade;
    @Nullable
    private PlayerBackgroundScrimDrawable scrimDrawable;
    @Nullable
    private FullscreenPlayerOverlay fullscreenOverlay;
    @Nullable
    private View fullscreenTapTarget;
    /**
     * Brightness setting of the fade drawable.
     */
    private int fadeBrightness;
    @Nullable
    private ViewGroup playerPage;
    @Nullable
    private View miniplayer;
    /**
     * Clipping of the parents up to the player page, while it is turned off.
     */
    @Nullable
    private List<ClipState> clipStates;

    @Nullable
    private final GestureDetector tapDetector;
    private boolean controlsHidden;
    private float controlsAlpha = 1f;
    private boolean autoHideScheduled;
    @Nullable
    private ValueAnimator controlsAnimator;
    private final Map<View, Float> hiddenControlAlphas = new IdentityHashMap<>();
    private final List<View> scratchControlViews = new ArrayList<>();
    private boolean statusBarHidden;
    private int originalSystemUiVisibility;
    private final Runnable autoHideRunnable = () -> {
        autoHideScheduled = false;
        if (isFullscreenModeEnabled()) {
            setControlsHidden(true);
        }
    };

    @Nullable
    private MediaPlayer player;
    @Nullable
    private Surface surface;
    private boolean prepared;
    /**
     * If the video shows its first frame. Until then the view is transparent.
     */
    private boolean rendering;
    private int videoWidth;
    private int videoHeight;

    /**
     * Adds a view that plays the artwork file over the player artwork, below the player controls.
     */
    static AnimatedArtworkView addAbove(ImageView thumbnail, File file) {
        return add(thumbnail, file, false);
    }

    /**
     * Adds a view that plays the artwork file over the whole full player, below the player controls.
     * The player artwork is hidden while it plays.
     */
    static AnimatedArtworkView addPlayerBackground(ImageView thumbnail, File file) {
        return add(thumbnail, file, true);
    }

    private static AnimatedArtworkView add(ImageView thumbnail, File file, boolean playerBackground) {
        AnimatedArtworkView view = new AnimatedArtworkView(thumbnail, file, playerBackground);
        ViewGroup parent = (ViewGroup) thumbnail.getParent();
        final int index = parent.indexOfChild(thumbnail) + 1;
        parent.addView(view, index, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
        if (playerBackground) {
            View fade = new View(thumbnail.getContext());
            view.fadeBrightness = getFadeBrightness();
            fade.setBackground(createFade(view.fadeBrightness));
            view.scrimDrawable = new PlayerBackgroundScrimDrawable();
            fade.setForeground(view.scrimDrawable);
            fade.setAlpha(0);
            fade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            parent.addView(fade, index + 1, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
            view.fade = fade;

            FullscreenPlayerOverlay overlay = new FullscreenPlayerOverlay(thumbnail.getContext(), thumbnail);
            parent.addView(overlay, index + 2, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
            view.fullscreenOverlay = overlay;
        }
        return view;
    }

    private AnimatedArtworkView(ImageView thumbnail, File file, boolean playerBackground) {
        super(thumbnail.getContext());
        this.thumbnail = thumbnail;
        this.file = file;
        this.playerBackground = playerBackground;

        // The background video is fit into the player page, so the page shows next to it.
        setOpaque(!playerBackground);
        if (playerBackground) {
            tapDetector = new GestureDetector(thumbnail.getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(@NonNull MotionEvent e) {
                    return isFullscreenModeEnabled();
                }

                @Override
                public boolean onSingleTapUp(@NonNull MotionEvent e) {
                    if (!isFullscreenModeEnabled()) return false;
                    setControlsHidden(!controlsHidden);
                    return true;
                }
            });
        } else {
            tapDetector = null;
        }
        setAlpha(0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setSurfaceTextureListener(this);
    }

    private static int getFadeBrightness() {
        return SeekBarPreference.clampToRange(Settings.ARTWORK_BACKGROUND_BRIGHTNESS);
    }

    /**
     * @param brightness 100 for no fade, the default for the default fade, and 0 for black.
     */
    private static ShapeDrawable createFade(int brightness) {
        final int[] colors = new int[FADE_ALPHAS.length];
        for (int i = 0; i < colors.length; i++) {
            final float alpha = FADE_ALPHAS[i];
            final float scaled;
            if (brightness >= FADE_DEFAULT_BRIGHTNESS) {
                // Lighten towards no fade.
                scaled = alpha * (100 - brightness) / (100 - FADE_DEFAULT_BRIGHTNESS);
            } else {
                // Darken towards black.
                scaled = alpha + (1 - alpha) * (FADE_DEFAULT_BRIGHTNESS - brightness) / FADE_DEFAULT_BRIGHTNESS;
            }
            colors[i] = Math.round(scaled * 255) << 24;
        }

        // The shader factory is used only if the drawable has a shape.
        ShapeDrawable fade = new ShapeDrawable(new RectShape());
        fade.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override
            public Shader resize(int width, int height) {
                return new LinearGradient(0, 0, 0, height,
                        colors, FADE_POSITIONS, Shader.TileMode.CLAMP);
            }
        });
        return fade;
    }

    /**
     * @return If this view plays the file over the thumbnail.
     */
    boolean shows(@Nullable ImageView thumbnail, @Nullable File file, boolean playerBackground) {
        return thumbnail != null && this.thumbnail == thumbnail && this.file.equals(file)
                && this.playerBackground == playerBackground && getParent() == thumbnail.getParent();
    }

    void remove() {
        resetFullscreenState();
        if (getParent() instanceof ViewGroup parent) {
            parent.removeView(this);
        }
        View fade = this.fade;
        if (fade != null && fade.getParent() instanceof ViewGroup parent) {
            parent.removeView(fade);
        }
        FullscreenPlayerOverlay overlay = this.fullscreenOverlay;
        if (overlay != null && overlay.getParent() instanceof ViewGroup parent) {
            parent.removeView(overlay);
        }
        View tapTarget = this.fullscreenTapTarget;
        if (tapTarget != null && tapTarget.getParent() instanceof ViewGroup parent) {
            parent.removeView(tapTarget);
        }
        fullscreenTapTarget = null;
        if (playerBackground) {
            setParentClipping(true);
            setThumbnailImageAlpha(IMAGE_ALPHA_OPAQUE);
        }
        releasePlayer();
    }

    /**
     * Plays the video while the music plays and the view is shown, and pauses it otherwise.
     */
    void updatePlayback() {
        MediaPlayer player = this.player;
        if (player == null || !prepared) return;

        final boolean play = AnimatedArtworkPatch.isMusicPlaying() && getVisibility() == VISIBLE;
        if (play != player.isPlaying()) {
            if (play) {
                player.start();
            } else {
                player.pause();
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        resetFullscreenState();
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (tapDetector != null && isFullscreenModeEnabled() && tapDetector.onTouchEvent(event)) {
            return true;
        }
        return super.onTouchEvent(event);
    }

    /**
     * Follows the visibility and the transparency of the player artwork,
     * which is hidden while the player shows a video.
     */
    @Override
    public boolean onPreDraw() {
        try {
            int visibility = thumbnail.getVisibility();
            if (playerBackground && visibility == VISIBLE && !updatePlayerPageBounds()) {
                visibility = INVISIBLE;
            }
            if (getVisibility() != visibility) {
                setVisibility(visibility);
                updatePlayback();
            }

            final float alpha = rendering ? thumbnail.getAlpha() : 0;
            if (getAlpha() != alpha) {
                setAlpha(alpha);
            }

            if (playerBackground) {
                final boolean shown = visibility == VISIBLE;
                // The page is larger than the parents of the player artwork.
                setParentClipping(!shown);
                // Keep the player artwork until the first frame, then show only the video.
                setThumbnailImageAlpha(shown && rendering ? IMAGE_ALPHA_TRANSPARENT : IMAGE_ALPHA_OPAQUE);
                if (!shown || !rendering || !Settings.FULLSCREEN_ANIMATED_PLAYER.get()) {
                    resetFullscreenState();
                } else {
                    if (!controlsHidden && !autoHideScheduled && controlsAnimator == null) {
                        scheduleAutoHide();
                    }
                    if (controlsHidden || controlsAnimator != null) {
                        applyControlsAlpha(controlsAlpha, controlsHidden && controlsAnimator == null);
                    }
                }
                updateFade();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    }

    /**
     * Sizes and moves this view to cover the player page.
     *
     * @return If the full player is shown.
     */
    private boolean updatePlayerPageBounds() {
        if (playerPage == null) {
            for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
                if (group.getId() == PLAYER_PAGE_ID) {
                    playerPage = group;
                    miniplayer = group.findViewById(MINI_PLAYER_ID);
                    break;
                }
            }
            if (playerPage == null) return false;
        }

        View miniplayer = this.miniplayer;
        if (miniplayer != null && miniplayer.isShown() && miniplayer.getHeight() > 0
                && miniplayer.getAlpha() >= MINI_PLAYER_SHOWN_ALPHA) {
            return false;
        }

        ViewGroup page = playerPage;
        final int width = page.getWidth();
        final int height = page.getHeight();
        if (width == 0 || height == 0) return false;
        View root = page.getRootView();
        if (root != null && root.getHeight() > 0 && height < root.getHeight() * 0.5f) {
            return false;
        }

        ViewGroup.LayoutParams params = getLayoutParams();
        if (params.width != width || params.height != height) {
            params.width = width;
            params.height = height;
            setLayoutParams(params);
        }

        int[] pageLocation = new int[2];
        int[] parentLocation = new int[2];
        page.getLocationInWindow(pageLocation);
        ((View) getParent()).getLocationInWindow(parentLocation);
        final float x = pageLocation[0] - parentLocation[0] - getLeft();
        final float y = pageLocation[1] - parentLocation[1] - getTop();
        if (getTranslationX() != x) setTranslationX(x);
        if (getTranslationY() != y) setTranslationY(y);
        return true;
    }

    /**
     * Gives the fade the bounds, visibility and transparency of this view.
     */
    private void updateFade() {
        View fade = this.fade;
        if (fade == null) return;

        final int brightness = getFadeBrightness();
        if (fadeBrightness != brightness) {
            fadeBrightness = brightness;
            fade.setBackground(createFade(brightness));
        }

        ViewGroup.LayoutParams params = getLayoutParams();
        ViewGroup.LayoutParams fadeParams = fade.getLayoutParams();
        if (fadeParams.width != params.width || fadeParams.height != params.height) {
            fadeParams.width = params.width;
            fadeParams.height = params.height;
            fade.setLayoutParams(fadeParams);
        }
        // The parent may lay out the fade elsewhere than this view.
        final float x = getLeft() + getTranslationX() - fade.getLeft();
        final float y = getTop() + getTranslationY() - fade.getTop();
        if (fade.getTranslationX() != x) fade.setTranslationX(x);
        if (fade.getTranslationY() != y) fade.setTranslationY(y);
        final float scrimFactor = 0.55f + 0.45f * controlsAlpha;
        final float targetFadeAlpha = getAlpha() * scrimFactor;
        if (fade.getVisibility() != getVisibility()) fade.setVisibility(getVisibility());
        if (fade.getAlpha() != targetFadeAlpha) fade.setAlpha(targetFadeAlpha);
        if (scrimDrawable != null) {
            scrimDrawable.setAlpha(Math.round(255 * scrimFactor));
        }
        if (fullscreenOverlay != null) {
            fullscreenOverlay.syncBounds(fade, getAlpha(), 1f - controlsAlpha);
        }
    }

    private boolean isFullscreenModeEnabled() {
        return playerBackground && Settings.FULLSCREEN_ANIMATED_PLAYER.get()
                && rendering && getVisibility() == VISIBLE;
    }

    private void scheduleAutoHide() {
        removeCallbacks(autoHideRunnable);
        autoHideScheduled = true;
        postDelayed(autoHideRunnable, FULLSCREEN_AUTO_HIDE_DELAY_MS);
    }

    private void cancelAutoHide() {
        removeCallbacks(autoHideRunnable);
        autoHideScheduled = false;
    }

    private void setControlsHidden(boolean hidden) {
        cancelAutoHide();
        if (controlsAnimator != null) {
            controlsAnimator.cancel();
            controlsAnimator = null;
        }

        if (hidden == controlsHidden && ((hidden && controlsAlpha == 0f) || (!hidden && controlsAlpha == 1f))) {
            if (!hidden && isFullscreenModeEnabled()) {
                scheduleAutoHide();
            }
            return;
        }

        controlsHidden = hidden;
        setStatusBarHidden(hidden && Settings.FULLSCREEN_HIDE_STATUS_BAR.get());
        updateFullscreenTapTarget(hidden);

        if (!hidden) {
            restoreHiddenControlVisibility();
        }

        final float startAlpha = controlsAlpha;
        final float endAlpha = hidden ? 0f : 1f;
        ValueAnimator animator = ValueAnimator.ofFloat(startAlpha, endAlpha);
        animator.setDuration(hidden ? FULLSCREEN_FADE_OUT_MS : FULLSCREEN_FADE_IN_MS);
        animator.addUpdateListener(animation -> {
            controlsAlpha = (float) animation.getAnimatedValue();
            applyControlsAlpha(controlsAlpha, false);
            updateFade();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (controlsAnimator == animation) {
                    controlsAnimator = null;
                }
                if (canceled) return;
                controlsAlpha = endAlpha;
                applyControlsAlpha(endAlpha, hidden);
                updateFade();
                if (!hidden && isFullscreenModeEnabled()) {
                    scheduleAutoHide();
                }
            }
        });
        controlsAnimator = animator;
        animator.start();
    }

    private void resetFullscreenState() {
        cancelAutoHide();
        if (controlsAnimator != null) {
            controlsAnimator.cancel();
            controlsAnimator = null;
        }
        if (controlsHidden || controlsAlpha != 1f || !hiddenControlAlphas.isEmpty() || statusBarHidden) {
            controlsHidden = false;
            controlsAlpha = 1f;
            updateFullscreenTapTarget(false);
            restoreHiddenControls();
            setStatusBarHidden(false);
        }
    }

    private void updateFullscreenTapTarget(boolean show) {
        ViewGroup page = this.playerPage;
        if (page == null) return;
        if (show) {
            if (fullscreenTapTarget == null) {
                View target = new View(getContext());
                target.setClickable(true);
                target.setFocusable(false);
                target.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                GestureDetector detector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(@NonNull MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapUp(@NonNull MotionEvent e) {
                        boolean onLyrics = fullscreenOverlay != null
                                && fullscreenOverlay.isTapOnLyricPreview(e.getRawX(), e.getRawY());
                        setControlsHidden(false);
                        if (onLyrics) {
                            post(LyricsPanelInstaller::openLyricsTab);
                        }
                        return true;
                    }
                });
                target.setOnTouchListener((v, event) -> detector.onTouchEvent(event));
                fullscreenTapTarget = target;
            }
            if (fullscreenTapTarget.getParent() != page) {
                if (fullscreenTapTarget.getParent() instanceof ViewGroup oldParent) {
                    oldParent.removeView(fullscreenTapTarget);
                }
                page.addView(fullscreenTapTarget, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                ));
            }
            fullscreenTapTarget.setVisibility(VISIBLE);
        } else if (fullscreenTapTarget != null) {
            fullscreenTapTarget.setVisibility(GONE);
        }
    }

    private void collectControlViews(List<View> out) {
        out.clear();
        if (playerPage == null) return;

        View childOnPath = this;
        for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = parent.getParent()) {
            final int count = group.getChildCount();
            for (int i = 0; i < count; i++) {
                View child = group.getChildAt(i);
                if (child == childOnPath || child == thumbnail || child == fade
                        || child == fullscreenOverlay || child == fullscreenTapTarget
                        || child == miniplayer) {
                    continue;
                }
                if (containsMiniplayer(child)) {
                    if (child instanceof ViewGroup mpBranch) {
                        collectSiblingsAroundMiniplayer(mpBranch, out);
                    }
                    continue;
                }
                if (child.getVisibility() == VISIBLE || hiddenControlAlphas.containsKey(child)) {
                    out.add(child);
                }
            }
            if (group == playerPage) break;
            childOnPath = group;
        }
    }

    private void collectSiblingsAroundMiniplayer(ViewGroup branch, List<View> out) {
        final int count = branch.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = branch.getChildAt(i);
            if (child == miniplayer || child == fullscreenTapTarget) continue;
            if (containsMiniplayer(child)) {
                if (child instanceof ViewGroup subBranch) {
                    collectSiblingsAroundMiniplayer(subBranch, out);
                }
                continue;
            }
            if (child.getVisibility() == VISIBLE || hiddenControlAlphas.containsKey(child)) {
                out.add(child);
            }
        }
    }

    private boolean containsMiniplayer(View view) {
        View mp = this.miniplayer;
        if (mp == null) return false;
        if (view == mp) return true;
        for (ViewParent p = mp.getParent(); p instanceof View; p = p.getParent()) {
            if (p == view) return true;
            if (p == playerPage) break;
        }
        return false;
    }

    private void applyControlsAlpha(float alpha, boolean makeInvisible) {
        collectControlViews(scratchControlViews);
        for (View view : scratchControlViews) {
            if (!hiddenControlAlphas.containsKey(view)) {
                hiddenControlAlphas.put(view, view.getAlpha());
            }
            Float originalAlpha = hiddenControlAlphas.get(view);
            float baseAlpha = originalAlpha != null ? originalAlpha : 1f;
            view.setAlpha(baseAlpha * alpha);
            if (makeInvisible) {
                if (view.getVisibility() == VISIBLE) {
                    view.setVisibility(INVISIBLE);
                }
            } else if (view.getVisibility() == INVISIBLE && alpha > 0f) {
                view.setVisibility(VISIBLE);
            }
        }
    }

    private void restoreHiddenControlVisibility() {
        for (View view : hiddenControlAlphas.keySet()) {
            if (view.getVisibility() == INVISIBLE) {
                view.setVisibility(VISIBLE);
            }
        }
    }

    private void restoreHiddenControls() {
        for (Map.Entry<View, Float> entry : hiddenControlAlphas.entrySet()) {
            View view = entry.getKey();
            if (view.getVisibility() == INVISIBLE) {
                view.setVisibility(VISIBLE);
            }
            view.setAlpha(entry.getValue());
        }
        hiddenControlAlphas.clear();
    }

    private void setStatusBarHidden(boolean hidden) {
        if (hidden == statusBarHidden) return;
        Activity activity = Utils.getActivity();
        if (activity == null) return;

        try {
            View decorView = activity.getWindow().getDecorView();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController controller = decorView.getWindowInsetsController();
                if (controller != null) {
                    if (hidden) {
                        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        controller.hide(WindowInsets.Type.statusBars());
                    } else {
                        controller.show(WindowInsets.Type.statusBars());
                    }
                    statusBarHidden = hidden;
                    return;
                }
            }
            if (hidden) {
                originalSystemUiVisibility = decorView.getSystemUiVisibility();
                decorView.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                );
            } else {
                decorView.setSystemUiVisibility(originalSystemUiVisibility);
            }
            statusBarHidden = hidden;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not set status bar visibility", ex);
        }
    }

    /**
     * Turns the clipping of the parents up to the player page off or back on.
     */
    private void setParentClipping(boolean clip) {
        if (clip) {
            List<ClipState> states = clipStates;
            if (states == null) return;
            clipStates = null;
            for (ClipState state : states) {
                state.group.setClipChildren(state.clipChildren);
                state.group.setClipToPadding(state.clipToPadding);
                state.group.setClipToOutline(state.clipToOutline);
            }
            return;
        }

        if (clipStates != null || playerPage == null) return;
        List<ClipState> states = new ArrayList<>();
        for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
            states.add(new ClipState(group, group.getClipChildren(), group.getClipToPadding(),
                    group.getClipToOutline()));
            group.setClipChildren(false);
            group.setClipToPadding(false);
            // The rounded player card clips to its outline even without clipChildren.
            group.setClipToOutline(false);
            if (group == playerPage) break;
        }
        clipStates = states;
    }

    private void setThumbnailImageAlpha(int alpha) {
        if (thumbnail.getImageAlpha() != alpha) {
            thumbnail.setImageAlpha(alpha);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
        try {
            if (file.exists()) {
                startPlayer(surfaceTexture);
                return;
            }
            Logger.printDebug(() -> "Artwork file no longer exists: " + file);
        } catch (Exception ex) {
            Logger.printException(() -> "onSurfaceTextureAvailable failure", ex);
        }
        // This is called while the view draws, and removing the view now
        // crashes the TextureView that still uses its surface.
        post(() -> AnimatedArtworkPatch.onArtworkPlaybackError(this));
    }

    @Override
    public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
        applyCenterCrop();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
    }

    private void startPlayer(SurfaceTexture surfaceTexture) throws IOException {
        releasePlayer();

        MediaPlayer player = new MediaPlayer();
        this.player = player;
        surface = new Surface(surfaceTexture);
        player.setSurface(surface);
        player.setDataSource(file.getAbsolutePath());
        player.setVolume(0, 0);
        player.setLooping(true);
        player.setOnVideoSizeChangedListener((mediaPlayer, width, height) -> {
            videoWidth = width;
            videoHeight = height;
            applyCenterCrop();
        });
        player.setOnPreparedListener(mediaPlayer -> {
            prepared = true;
            updatePlayback();
        });
        player.setOnInfoListener((mediaPlayer, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                rendering = true;
                invalidate();
            }
            return false;
        });
        player.setOnErrorListener((mediaPlayer, what, extra) -> {
            Logger.printInfo(() -> "Artwork playback error: " + what + " extra: " + extra + " file: " + file);
            AnimatedArtworkPatch.onArtworkPlaybackError(this);
            return true;
        });
        player.prepareAsync();
    }

    private void releasePlayer() {
        MediaPlayer player = this.player;
        if (player != null) {
            this.player = null;
            player.release();
        }

        Surface surface = this.surface;
        if (surface != null) {
            this.surface = null;
            surface.release();
        }

        prepared = false;
        rendering = false;
    }

    /**
     * Scales the video to fill the view, like the center crop of the player artwork.
     * Canvas backgrounds may be cropped at the edges when their aspect ratio differs from the player.
     */
    private void applyCenterCrop() {
        final int width = getWidth();
        final int height = getHeight();
        if (videoWidth <= 0 || videoHeight <= 0 || width == 0 || height == 0) return;

        final float widthScale = (float) width / videoWidth;
        final float heightScale = (float) height / videoHeight;
        final float scale = Math.max(widthScale, heightScale);
        Matrix matrix = new Matrix();
        matrix.setScale(videoWidth * scale / width, videoHeight * scale / height, width / 2f, height / 2f);
        setTransform(matrix);
    }
}
