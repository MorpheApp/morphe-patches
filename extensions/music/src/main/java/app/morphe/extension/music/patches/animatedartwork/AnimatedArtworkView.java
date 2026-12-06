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

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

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

    private static final int IMAGE_ALPHA_TRANSPARENT = 0;
    private static final int IMAGE_ALPHA_OPAQUE = 255;

    /** Draws a dark lower-player backing above the Canvas and below the player controls. */
    private static final class PlayerBackgroundScrimView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PlayerBackgroundScrimView(View anchor) {
            super(anchor.getContext());
            setWillNotDraw(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setClickable(false);
            setFocusable(false);
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (width <= 0 || height <= 0) return;
            paint.setShader(new LinearGradient(0, 0, 0, height,
                    new int[]{
                            Color.TRANSPARENT, Color.TRANSPARENT, 0x33000000,
                            0x88000000, 0xB3000000, 0xB3000000,
                            0x99000000, 0x66000000, 0x22000000
                    },
                    new float[]{0f, 0.45f, 0.51f, 0.56f, 0.63f, 0.84f, 0.92f, 0.98f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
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
    @Nullable
    private PlayerBackgroundScrimView playerBackgroundScrim;

    // Player background only.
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
        parent.addView(view, parent.indexOfChild(thumbnail) + 1,
                new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
        if (playerBackground) {
            PlayerBackgroundScrimView scrim = new PlayerBackgroundScrimView(view);
            view.playerBackgroundScrim = scrim;
            scrim.setVisibility(View.INVISIBLE);
            parent.addView(scrim, parent.indexOfChild(view) + 1,
                    new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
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
        setAlpha(0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setSurfaceTextureListener(this);
    }

    /**
     * @return If this view plays the file over the thumbnail.
     */
    boolean shows(@Nullable ImageView thumbnail, @Nullable File file, boolean playerBackground) {
        return this.thumbnail == thumbnail && this.file.equals(file)
                && this.playerBackground == playerBackground && getParent() == thumbnail.getParent();
    }

    void remove() {
        PlayerBackgroundScrimView scrim = playerBackgroundScrim;
        if (scrim != null && scrim.getParent() instanceof ViewGroup parent) {
            parent.removeView(scrim);
        }
        if (getParent() instanceof ViewGroup parent) {
            parent.removeView(this);
        }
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
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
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
                updateScrimBounds(shown && rendering, alpha);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    }

    /** Keeps the transparent edge-darkening layer aligned with the Canvas video. */
    private void updateScrimBounds(boolean shown, float alpha) {
        PlayerBackgroundScrimView scrim = playerBackgroundScrim;
        if (scrim == null) return;

        ViewGroup.LayoutParams params = scrim.getLayoutParams();
        ViewGroup.LayoutParams artworkParams = getLayoutParams();
        if (params.width != artworkParams.width || params.height != artworkParams.height) {
            params.width = artworkParams.width;
            params.height = artworkParams.height;
            scrim.setLayoutParams(params);
        }
        if (scrim.getTranslationX() != getTranslationX()) scrim.setTranslationX(getTranslationX());
        if (scrim.getTranslationY() != getTranslationY()) scrim.setTranslationY(getTranslationY());
        if (scrim.getAlpha() != alpha) scrim.setAlpha(alpha);
        int visibility = shown ? VISIBLE : INVISIBLE;
        if (scrim.getVisibility() != visibility) scrim.setVisibility(visibility);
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
    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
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
    public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture, int width, int height) {
        applyCenterCrop();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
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
