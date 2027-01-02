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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.media.MediaPlayer;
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

import app.morphe.extension.music.patches.AppleMusicPlayerPatch;
import app.morphe.extension.music.patches.lyrics.ui.LyricsPanelInstaller;
import app.morphe.extension.music.shared.ArtworkOverlayCleaner;
import app.morphe.extension.music.shared.ParentClipping;
import app.morphe.extension.music.shared.PlayerPage;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.ThemeFilterPatch;

/**
 * Plays an artwork video in a loop over the player artwork, or as the background of the full
 * player, while the player artwork is shown and music is loaded.
 */
@SuppressLint("ViewConstructor")
final class AnimatedArtworkView extends TextureView
        implements TextureView.SurfaceTextureListener, ViewTreeObserver.OnPreDrawListener {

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

    /**
     * Fades the lower part of the player page into the background color.
     */
    private static final int BOTTOM_GRADIENT_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "player_page_scrim_bottom");

    private static final int IMAGE_ALPHA_TRANSPARENT = 0;
    private static final int IMAGE_ALPHA_OPAQUE = 255;

    private static final long FULLSCREEN_AUTO_HIDE_DELAY_MS = 5000;
    private static final long FULLSCREEN_FADE_OUT_MS = 220;
    private static final long FULLSCREEN_FADE_IN_MS = 90;
    /**
     * Transparency of the fade while the full-screen player hides the player controls.
     */
    private static final float FULLSCREEN_FADE_ALPHA = 0.55f;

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

    private final ImageView thumbnail;
    private final File file;
    /**
     * If the video is shown over the whole player page instead of over the player artwork.
     */
    private final boolean playerBackground;
    /**
     * If this view is inside the artwork view of the Apple Music player.
     */
    final boolean embedded;

    // Player background only.
    /**
     * Darkens the video behind the player controls. TextureView can't draw a foreground,
     * so this is a separate view above it that follows its bounds and transparency.
     */
    @Nullable
    private View fade;
    /**
     * Brightness setting of the fade drawable.
     */
    private int fadeBrightness;
    @Nullable
    private ViewGroup playerPage;
    @Nullable
    private View miniplayer;
    @Nullable
    private View bottomGradient;
    private boolean bottomGradientHidden;

    // Full-screen player only.
    /**
     * Song and progress shown while the player controls are hidden.
     */
    @Nullable
    private FullscreenPlayerOverlay fullscreenOverlay;
    /**
     * Toggles the player controls with a tap on the video.
     */
    @Nullable
    private GestureDetector tapDetector;
    /**
     * Covers the player page while the player controls are hidden, to show them with a tap.
     */
    @Nullable
    private View tapTarget;
    private boolean controlsHidden;
    /**
     * Current transparency of the player controls, from 0 when hidden to 1 when shown.
     */
    private float controlsAlpha = 1;
    private boolean autoHideScheduled;
    @Nullable
    private ValueAnimator controlsAnimator;
    /**
     * Original transparency of the player controls while they are faded.
     */
    private final Map<View, Float> controlAlphas = new IdentityHashMap<>();
    private final List<View> controlViews = new ArrayList<>();
    private boolean statusBarHidden;
    private int originalSystemUiVisibility;
    private final Runnable autoHideRunnable = () -> {
        autoHideScheduled = false;
        if (isFullscreenShown()) {
            setControlsHidden(true);
        }
    };

    @Nullable
    private MediaPlayer player;
    @Nullable
    private Surface surface;
    /**
     * Called when the file could not be played, for views not managed by {@link AnimatedArtworkPatch}.
     */
    @Nullable
    private Runnable playbackErrorListener;
    private boolean prepared;
    /**
     * If the video shows its first frame. Until then the view is transparent.
     */
    private boolean rendering;
    private int shownFrames;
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

    /**
     * Adds a view that plays the square artwork file inside the artwork view of the Apple Music player.
     */
    static AnimatedArtworkView addInto(ImageView thumbnail, ViewGroup container, File file,
                                       int width, int height) {
        AnimatedArtworkView view = new AnimatedArtworkView(thumbnail, file, false, true);
        container.addView(view, new ViewGroup.LayoutParams(width, height));
        return view;
    }

    boolean isShownAsPlayerBackground() {
        return playerBackground && rendering && getVisibility() == VISIBLE;
    }

    private static AnimatedArtworkView add(ImageView thumbnail, File file, boolean playerBackground) {
        AnimatedArtworkView view = new AnimatedArtworkView(thumbnail, file, playerBackground, false);
        ViewGroup parent = (ViewGroup) thumbnail.getParent();
        final int index = parent.indexOfChild(thumbnail) + 1;
        parent.addView(view, index, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
        if (playerBackground) {
            View fade = new View(thumbnail.getContext());
            view.fadeBrightness = getFadeBrightness();
            fade.setBackground(createFadeWithScrim(view.fadeBrightness));
            fade.setAlpha(0);
            fade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            parent.addView(fade, index + 1, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
            view.fade = fade;

            if (AnimatedArtworkPatch.FULLSCREEN_PLAYER) {
                FullscreenPlayerOverlay overlay = new FullscreenPlayerOverlay(thumbnail.getContext(), thumbnail);
                parent.addView(overlay, index + 2, new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
                view.fullscreenOverlay = overlay;
                view.tapDetector = view.createTapDetector();
            }
        }
        return view;
    }

    private AnimatedArtworkView(ImageView thumbnail, File file, boolean playerBackground, boolean embedded) {
        super(thumbnail.getContext());
        this.thumbnail = thumbnail;
        this.file = file;
        this.playerBackground = playerBackground;
        this.embedded = embedded;

        // The background video is fit into the player page, so the page shows next to it.
        setOpaque(!playerBackground);
        setAlpha(0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setSurfaceTextureListener(this);

        // The light theme inverts the whole window, so the video needs the inverse to keep its colors.
        float[] photoMatrix = ThemeFilterPatch.createCurrentPhotoMatrix();
        if (photoMatrix != null) {
            ThemeFilterPatch.setLayerMatrix(this, photoMatrix);
        }
    }

    /**
     * The fade with the control scrim above it. TextureView can't draw a foreground,
     * so the scrim is drawn by the fade view.
     */
    private static Drawable createFadeWithScrim(int brightness) {
        return new LayerDrawable(new Drawable[]{
                createFade(brightness), new PlayerBackgroundScrimDrawable()
        });
    }

    private static int getFadeBrightness() {
        return SeekBarPreference.clampToRange(Settings.ARTWORK_BACKGROUND_BRIGHTNESS);
    }

    /**
     * @param brightness 100 for no fade, the default for the default fade, and 0 for black.
     */
    private static ShapeDrawable createFade(int brightness) {
        int[] colors = new int[FADE_ALPHAS.length];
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

    boolean playsFile(@Nullable File file) {
        return this.file.equals(file);
    }

    void remove() {
        resetFullscreenState();
        ArtworkOverlayCleaner.restore(this);
        playbackErrorListener = null;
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
        View tapTarget = this.tapTarget;
        if (tapTarget != null && tapTarget.getParent() instanceof ViewGroup parent) {
            parent.removeView(tapTarget);
        }
        if (playerBackground) {
            setParentClipping(true);
            setThumbnailImageAlpha(IMAGE_ALPHA_OPAQUE);
            setBottomGradientHidden(false);
        }
        releasePlayer();
    }

    void setPlaybackErrorListener(@Nullable Runnable listener) {
        playbackErrorListener = listener;
    }

    /**
     * Plays the video while the view is on screen and music is loaded, including while
     * the music is paused, and pauses it otherwise. The window is not visible while the
     * app is in the background or the screen is off.
     */
    void updatePlayback() {
        MediaPlayer player = this.player;
        if (player == null || !prepared) return;

        try {
            final boolean play = isShown() && getWindowVisibility() == VISIBLE
                    && !AnimatedArtworkPatch.isMusicStopped();
            if (play != player.isPlaying()) {
                if (play) {
                    player.start();
                } else {
                    player.pause();
                }
            }
        } catch (IllegalStateException ex) {
            Logger.printException(() -> "updatePlayback failure", ex);
            reportPlaybackError();
        }
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updatePlayback();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
        updatePlayback();
    }

    @Override
    public void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updatePlayback();
    }

    @Override
    protected void onDetachedFromWindow() {
        resetFullscreenState();
        ArtworkOverlayCleaner.restore(this);
        playerPage = null;
        miniplayer = null;
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (tapDetector != null && isFullscreenShown() && tapDetector.onTouchEvent(event)) {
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
            // The Apple Music player plays the square artwork in its own view.
            if (!playerBackground && !embedded && AppleMusicPlayerPatch.hidesArtwork(thumbnail)) {
                visibility = GONE;
            }
            // Canvas makes way for the artwork that follows a swipe.
            if (playerBackground && AppleMusicPlayerPatch.isSwiping(thumbnail)) {
                visibility = INVISIBLE;
            }
            if (getVisibility() != visibility) {
                // Updates the playback in onVisibilityChanged().
                setVisibility(visibility);
            }

            // The Apple Music player view that contains an embedded view already has the artwork alpha.
            final float alpha = rendering ? (embedded ? 1 : thumbnail.getAlpha()) : 0;
            if (getAlpha() != alpha) {
                setAlpha(alpha);
            }

            if (playerBackground) {
                final boolean shown = visibility == VISIBLE;
                // The page is larger than the parents of the player artwork.
                setParentClipping(!shown);
                // Keep the player artwork until the first frame, then show only the video.
                setThumbnailImageAlpha(shown && rendering ? IMAGE_ALPHA_TRANSPARENT : IMAGE_ALPHA_OPAQUE);
                setBottomGradientHidden(shown && rendering && Settings.ARTWORK_BACKGROUND_HIDE_BOTTOM_GRADIENT.get());
                if (shown && rendering) {
                    // The double tap to seek overlay dims the video where the artwork was.
                    ArtworkOverlayCleaner.clearViewsAbove(this, thumbnail, playerPage);
                } else {
                    ArtworkOverlayCleaner.restore(this);
                }
                if (fullscreenOverlay != null) {
                    // Keep the controls visible while they would also fade the lyrics.
                    if (isLyricsVisibleInSplitLayout()) {
                        cancelAutoHide();
                        if (controlsHidden || controlsAnimator != null) {
                            setControlsHidden(false);
                        }
                    } else if (!shown || !rendering) {
                        resetFullscreenState();
                    } else if (controlsHidden || controlsAnimator != null) {
                        // Keep the controls faded if the app changes them.
                        applyControlsAlpha(controlsHidden && controlsAnimator == null);
                    } else if (!autoHideScheduled) {
                        scheduleAutoHide();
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
        if (playerPage == null || !playerPage.isAttachedToWindow()) {
            playerPage = PlayerPage.find(this);
            if (playerPage == null) {
                miniplayer = null;
                bottomGradient = null;
                return false;
            }
            miniplayer = PlayerPage.findMiniplayer(playerPage);
            bottomGradient = playerPage.findViewById(BOTTOM_GRADIENT_ID);
        }

        ViewGroup page = playerPage;
        if (!PlayerPage.isFullPlayerShown(page, miniplayer)) return false;
        final int width = page.getWidth();
        final int height = page.getHeight();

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
            fade.setBackground(createFadeWithScrim(brightness));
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
        // The video is darkened less while the player controls are hidden.
        final float fadeAlpha = getAlpha() * (FULLSCREEN_FADE_ALPHA + (1 - FULLSCREEN_FADE_ALPHA) * controlsAlpha);
        if (fade.getVisibility() != getVisibility()) fade.setVisibility(getVisibility());
        if (fade.getAlpha() != fadeAlpha) fade.setAlpha(fadeAlpha);

        FullscreenPlayerOverlay overlay = this.fullscreenOverlay;
        if (overlay != null) {
            overlay.update(fade, getAlpha() * (1 - controlsAlpha));
        }
    }

    private GestureDetector createTapDetector() {
        return new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(@NonNull MotionEvent e) {
                setControlsHidden(!controlsHidden);
                return true;
            }
        });
    }

    /**
     * @return If the full-screen player can hide the player controls.
     */
    private boolean isFullscreenShown() {
        return fullscreenOverlay != null && rendering && getVisibility() == VISIBLE;
    }

    /**
     * Whether hiding the controls would also fade the lyrics in the split layout, where the
     * lyrics panel is a child of the player page.
     */
    private boolean isLyricsVisibleInSplitLayout() {
        return fullscreenOverlay != null && LyricsPanelInstaller.isLyricsVisibleInSplitLayout();
    }

    private void scheduleAutoHide() {
        cancelAutoHide();
        // Auto-hide would fade the lyrics as well.
        if (isLyricsVisibleInSplitLayout()) return;
        autoHideScheduled = true;
        postDelayed(autoHideRunnable, FULLSCREEN_AUTO_HIDE_DELAY_MS);
    }

    private void cancelAutoHide() {
        removeCallbacks(autoHideRunnable);
        autoHideScheduled = false;
    }

    private void cancelControlsAnimation() {
        ValueAnimator animator = controlsAnimator;
        if (animator != null) {
            controlsAnimator = null;
            animator.cancel();
        }
    }

    /**
     * Fades the player controls out or back in.
     */
    private void setControlsHidden(boolean hidden) {
        cancelAutoHide();
        cancelControlsAnimation();
        // Hiding the controls would also fade the lyrics.
        if (hidden && isLyricsVisibleInSplitLayout()) return;

        final float endAlpha = hidden ? 0 : 1;
        if (hidden == controlsHidden && controlsAlpha == endAlpha) {
            if (!hidden && isFullscreenShown()) scheduleAutoHide();
            return;
        }

        controlsHidden = hidden;
        setStatusBarHidden(hidden && Settings.FULLSCREEN_HIDE_STATUS_BAR.get());
        setTapTargetShown(hidden);

        ValueAnimator animator = ValueAnimator.ofFloat(controlsAlpha, endAlpha);
        animator.setDuration(hidden ? FULLSCREEN_FADE_OUT_MS : FULLSCREEN_FADE_IN_MS);
        animator.addUpdateListener(animation -> {
            controlsAlpha = (float) animation.getAnimatedValue();
            applyControlsAlpha(false);
            updateFade();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                // Canceled by another fade or a reset.
                if (controlsAnimator != animation) return;
                controlsAnimator = null;

                controlsAlpha = endAlpha;
                if (hidden) {
                    applyControlsAlpha(true);
                } else {
                    restoreControls();
                    if (isFullscreenShown()) scheduleAutoHide();
                }
                updateFade();
            }
        });
        controlsAnimator = animator;
        animator.start();
    }

    /**
     * Shows the player controls at once.
     */
    private void resetFullscreenState() {
        cancelAutoHide();
        cancelControlsAnimation();
        controlsHidden = false;
        controlsAlpha = 1;
        setTapTargetShown(false);
        restoreControls();
        setStatusBarHidden(false);
    }

    private void setTapTargetShown(boolean shown) {
        View target = this.tapTarget;
        if (!shown) {
            if (target != null && target.getVisibility() != GONE) target.setVisibility(GONE);
            return;
        }

        ViewGroup page = this.playerPage;
        if (page == null) return;
        if (target == null) {
            target = createTapTarget();
            this.tapTarget = target;
        }
        if (target.getParent() != page) {
            if (target.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(target);
            }
            page.addView(target, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        target.setVisibility(VISIBLE);
    }

    @SuppressLint("ClickableViewAccessibility")
    private View createTapTarget() {
        View target = new View(getContext());
        target.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        GestureDetector detector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(@NonNull MotionEvent e) {
                FullscreenPlayerOverlay overlay = fullscreenOverlay;
                final boolean onLyrics = overlay != null && overlay.isOnLyrics(e.getRawX(), e.getRawY());
                setControlsHidden(false);
                if (onLyrics) {
                    if (LyricsPanelInstaller.isLandscape(getContext())) {
                        LyricsPanelInstaller.openFullscreenLyrics();
                    } else {
                        LyricsPanelInstaller.openLyricsTab();
                    }
                }
                return true;
            }
        });
        target.setOnTouchListener((v, event) -> detector.onTouchEvent(event));
        return target;
    }

    /**
     * Collects the views of the player page that are faded with the player controls:
     * all except the artwork views and the miniplayer.
     */
    private void collectControlViews() {
        controlViews.clear();
        if (playerPage == null) return;

        View childOnPath = this;
        for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
            collectControlViews(group, childOnPath);
            if (group == playerPage) break;
            childOnPath = group;
        }
    }

    private void collectControlViews(ViewGroup group, @Nullable View skipped) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child == skipped || child == thumbnail || child == fade || child == fullscreenOverlay
                    || child == tapTarget || child == miniplayer) {
                continue;
            }
            if (containsMiniplayer(child)) {
                // Fade only the views next to the miniplayer.
                if (child instanceof ViewGroup childGroup) {
                    collectControlViews(childGroup, null);
                }
            } else if (child.getVisibility() == VISIBLE || controlAlphas.containsKey(child)) {
                controlViews.add(child);
            }
        }
    }

    private boolean containsMiniplayer(View view) {
        View miniplayer = this.miniplayer;
        if (miniplayer == null) return false;

        for (ViewParent parent = miniplayer.getParent(); parent instanceof View parentView;
             parent = parentView.getParent()) {
            if (parentView == view) return true;
            if (parentView == playerPage) break;
        }
        return false;
    }

    /**
     * Gives the player controls the current transparency.
     *
     * @param makeInvisible If the controls are made invisible, so they can't be tapped.
     */
    private void applyControlsAlpha(boolean makeInvisible) {
        collectControlViews();
        for (View view : controlViews) {
            Float originalAlpha = controlAlphas.get(view);
            if (originalAlpha == null) {
                originalAlpha = view.getAlpha();
                controlAlphas.put(view, originalAlpha);
            }
            view.setAlpha(originalAlpha * controlsAlpha);
            if (makeInvisible) {
                if (view.getVisibility() == VISIBLE) view.setVisibility(INVISIBLE);
            } else if (view.getVisibility() == INVISIBLE) {
                view.setVisibility(VISIBLE);
            }
        }
    }

    private void restoreControls() {
        for (Map.Entry<View, Float> entry : controlAlphas.entrySet()) {
            View view = entry.getKey();
            if (view.getVisibility() == INVISIBLE) view.setVisibility(VISIBLE);
            view.setAlpha(entry.getValue());
        }
        controlAlphas.clear();
    }

    @SuppressWarnings("deprecation")
    private void setStatusBarHidden(boolean hidden) {
        if (hidden == statusBarHidden) return;
        Activity activity = Utils.getActivity();
        if (activity == null) return;

        statusBarHidden = hidden;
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
                return;
            }
        }

        if (hidden) {
            originalSystemUiVisibility = decorView.getSystemUiVisibility();
            decorView.setSystemUiVisibility(originalSystemUiVisibility
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } else {
            decorView.setSystemUiVisibility(originalSystemUiVisibility);
        }
    }

    /**
     * Turns the clipping of the parents up to the player page off or back on.
     */
    private void setParentClipping(boolean clip) {
        if (clip) {
            ParentClipping.restore(this);
        } else if (playerPage != null) {
            ParentClipping.disable(this, this, playerPage);
        }
    }

    private void setThumbnailImageAlpha(int alpha) {
        // The Apple Music player keeps the player artwork hidden while it draws its own.
        if (alpha == IMAGE_ALPHA_OPAQUE && AppleMusicPlayerPatch.hidesArtwork(thumbnail)) return;
        if (thumbnail.getImageAlpha() != alpha) {
            thumbnail.setImageAlpha(alpha);
        }
    }

    /**
     * The app changes the transparency of the view while the player moves, so only its drawable is hidden.
     */
    private void setBottomGradientHidden(boolean hidden) {
        if (!hidden && !bottomGradientHidden) return;
        bottomGradientHidden = hidden;

        Drawable gradient = bottomGradient == null ? null : bottomGradient.getBackground();
        if (gradient == null) return;
        final int alpha = hidden ? IMAGE_ALPHA_TRANSPARENT : IMAGE_ALPHA_OPAQUE;
        if (gradient.getAlpha() != alpha) gradient.setAlpha(alpha);
    }

    private void reportPlaybackError() {
        Runnable listener = playbackErrorListener;
        if (listener != null) {
            listener.run();
        }
        AnimatedArtworkPatch.onArtworkPlaybackError(this);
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
        post(this::reportPlaybackError);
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
        shownFrames++;
    }

    /**
     * @return A hash that changes with each frame of the video, and when the video moves or fades.
     */
    int frameHash() {
        int hash = shownFrames;
        hash = 31 * hash + getWidth();
        hash = 31 * hash + getHeight();
        hash = 31 * hash + Float.floatToIntBits(getTranslationX());
        hash = 31 * hash + Float.floatToIntBits(getTranslationY());
        hash = 31 * hash + Float.floatToIntBits(getAlpha());
        return hash;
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
            reportPlaybackError();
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
