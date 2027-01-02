/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.os.Build;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassBackdrop.SurfaceDrawer;

/**
 * The page behind a glass view, recorded from the render nodes of the views behind it. The pages scroll and change
 * in it by themselves. It only has to be recorded again when {@link #isOutdated(View, SurfaceDrawer)} finds that
 * something it copied changed: which views are behind the glass, where they are, a view that holds a video ({@link
 * GlassBackdrop#liveStateHash(View)}), or what is drawn in place of the video.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
final class LiquidGlassBackdrop {

    /**
     * Room around the glass view, more than the glass and the lens over it reach.
     */
    private static final int MARGIN = Dim.dp(72);

    private final int playerId;
    private final int scrimId;
    private final boolean insidePage;
    private final RenderNode node = new RenderNode("LiquidGlassBackdrop");
    private final List<View> views = new ArrayList<>();
    private final int[] targetLocation = new int[2];
    private final int[] parentLocation = new int[2];
    private WeakReference<View> playerRef = new WeakReference<>(null);
    private int recordedHash;

    /**
     * @param playerId   See {@link LiquidGlassPlace#playerId()}.
     * @param scrimId    See {@link LiquidGlassPlace#scrimId()}.
     * @param insidePage See {@link LiquidGlassPlace#insidePage()}.
     */
    LiquidGlassBackdrop(int playerId, int scrimId, boolean insidePage) {
        this.playerId = playerId;
        this.scrimId = scrimId;
        this.insidePage = insidePage;
    }

    /**
     * Finds the views behind the target, without the player and the scrim that are left out.
     *
     * @param surfaces Draws in place of the videos, or null.
     * @return A hash of everything that is copied from them.
     */
    private int collectViews(View target, @Nullable SurfaceDrawer surfaces) {
        views.clear();
        GlassBackdrop.collectViewsBehind(target, findPlayer(target), insidePage, views);
        if (scrimId != 0) {
            views.removeIf(view -> view.getId() == scrimId);
        }

        target.getLocationInWindow(targetLocation);
        int hash = ThemeUtils.getAppBackgroundColor();
        hash = 31 * hash + target.getWidth();
        hash = 31 * hash + target.getHeight();
        for (View view : views) {
            getParentOffset(view);
            hash = 31 * hash + System.identityHashCode(view);
            hash = 31 * hash + parentLocation[0];
            hash = 31 * hash + parentLocation[1];
            hash = 31 * hash + (insidePage && ViewParents.isInside(target, view)
                    ? System.identityHashCode(view.getBackground())
                    : GlassBackdrop.liveStateHash(view));
        }
        if (surfaces != null) hash = 31 * hash + surfaces.stateHash();
        return hash;
    }

    @Nullable
    private View findPlayer(View target) {
        if (playerId == 0) return null;
        View player = playerRef.get();
        if (player == null || !player.isAttachedToWindow()) {
            player = target.getRootView().findViewById(playerId);
            playerRef = new WeakReference<>(player);
        }
        return player;
    }

    /**
     * Sets {@link #parentLocation} to where the parent of a view draws its children, relative to the target.
     */
    private void getParentOffset(View view) {
        View parent = ViewParents.parentOf(view);
        if (parent == null) return;
        parent.getLocationInWindow(parentLocation);
        parentLocation[0] -= parent.getScrollX() + targetLocation[0];
        parentLocation[1] -= parent.getScrollY() + targetLocation[1];
    }

    boolean isOutdated(View target, @Nullable SurfaceDrawer surfaces) {
        final int hash = collectViews(target, surfaces);
        views.clear();
        return !node.hasDisplayList() || hash != recordedHash;
    }

    /**
     * Records the page again if it is outdated.
     *
     * @param surfaces Draws in place of the videos behind the target, or null if they are left out.
     */
    void update(View target, @Nullable SurfaceDrawer surfaces) {
        final int hash = collectViews(target, surfaces);
        try {
            if (node.hasDisplayList() && hash == recordedHash) return;

            node.setPosition(-MARGIN, -MARGIN, target.getWidth() + MARGIN, target.getHeight() + MARGIN);
            RecordingCanvas canvas = node.beginRecording();
            try {
                canvas.translate(MARGIN, MARGIN);
                for (View view : views) {
                    getParentOffset(view);
                    final int saveCount = canvas.save();
                    canvas.translate(parentLocation[0], parentLocation[1]);
                    if (insidePage && ViewParents.isInside(target, view)) {
                        canvas.translate(view.getLeft(), view.getTop());
                        GlassBackdrop.drawBackgroundIfHolder(canvas, target, view);
                    } else {
                        GlassBackdrop.drawLive(canvas, view, surfaces);
                    }
                    canvas.restoreToCount(saveCount);
                }
                // The page has no background of its own everywhere, and the glass is never see-through.
                // Drawn below the page after it, as the app clears its window where a surface below the window is
                // shown, such as the light of the ambient mode, and that would also clear a color drawn before.
                canvas.drawColor(ThemeUtils.getAppBackgroundColor(), BlendMode.DST_OVER);
            } finally {
                node.endRecording();
            }
            recordedHash = hash;
        } finally {
            views.clear();
        }
    }

    /**
     * @param canvas A canvas that starts where the target starts.
     */
    void draw(Canvas canvas) {
        canvas.drawRenderNode(node);
    }

    /**
     * Lets go of the views, such as when the target is no longer shown.
     */
    void clear() {
        node.discardDisplayList();
    }
}
