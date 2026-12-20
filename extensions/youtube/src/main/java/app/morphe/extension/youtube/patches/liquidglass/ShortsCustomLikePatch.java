/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Replaces the liked heart of the Shorts player ({@code reel_player_overlay_container}) with a picked photo.
 * Regular videos, posts and comments are not changed.
 * <p>
 * The like button is the topmost action button of the Shorts player, and it is liked when its icon
 * is red, a filled heart, or selected.
 */
@SuppressWarnings("unused")
public final class ShortsCustomLikePatch {

    private static final int SAMPLE_SIZE = 48;
    private static final long SCAN_INTERVAL_MS = 140L;

    private static final int overlayContainerId = ResourceUtils.getIdIdentifier("reel_player_overlay_container");
    /**
     * The views that only show the big heart of a double tap.
     */
    private static final int[] bigHeartIds = getIds(
            "like_tap_feedback_shorts_heart",
            "like_tap_feedback",
            "like_tap_feedback_cairo",
            "reel_player_overlay_tap_feedback_shorts_heart",
            "reel_player_overlay_tap_feedback_shorts_heart_with_lens"
    );
    /**
     * The views of any tap feedback. Only a red heart in them is replaced, so play and pause stay.
     */
    private static final int[] bigHeartContainerIds = getIds(
            "reel_player_overlay_tap_feedback",
            "reel_player_overlay_tap_feedback_with_lens",
            "reel_player_overlay_tap_feedback_container",
            "reel_player_overlay_tap_feedback_stub"
    );
    private static final Map<ViewGroup, Boolean> trackedRoots = new WeakHashMap<>();
    private static final Set<OverlayTracker> activeTrackers = Collections.newSetFromMap(new WeakHashMap<>());
    private static final int[] BIG_LOC = new int[2];
    private static final int[] ROOT_LOC = new int[2];

    // Reused sampling buffer (main thread only -> zero GC churn per frame).
    private static final Bitmap SAMPLE_BITMAP = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
    private static final Canvas SAMPLE_CANVAS = new Canvas(SAMPLE_BITMAP);
    private static final int[] SAMPLE_PIXELS = new int[SAMPLE_SIZE * SAMPLE_SIZE];

    private ShortsCustomLikePatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Called when a Shorts player view is created.
     */
    public static void onShortsViewCreated(View view) {
        try {
            if (!isPatchIncluded() || !(view instanceof ViewGroup root) || trackedRoots.containsKey(root)) {
                return;
            }
            if (overlayContainerId == 0) {
                return;
            }
            trackedRoots.put(root, Boolean.TRUE);
            root.addOnAttachStateChangeListener(new RootListener(root));
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsViewCreated failure", ex);
        }
    }

    private static int[] getIds(String... names) {
        List<Integer> list = new ArrayList<>();
        for (String name : names) {
            final int id = ResourceUtils.getIdIdentifier(name);
            if (id != 0) list.add(id);
        }
        int[] ids = new int[list.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = list.get(i);
        return ids;
    }

    public static void invalidateAll() {
        for (OverlayTracker t : new ArrayList<>(activeTrackers)) {
            ViewGroup ov = t.overlayRef.get();
            if (ov != null) {
                t.forceRescan = true;
                ov.postInvalidate();
            }
        }
    }

    private static final class RootListener implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup root;
        private final Map<ViewGroup, OverlayTracker> trackers = new WeakHashMap<>();
        private final List<View> bigHeartTargets = new ArrayList<>();
        private final List<View> genericTapTargets = new ArrayList<>();
        private ImageView bigHeartOverlay;
        private Bitmap lastBigBitmap;
        private WeakReference<ImageView> mutedBigTargetRef = new WeakReference<>(null);
        private WeakReference<View> lockedBigViewRef = new WeakReference<>(null);
        private float lockedBigCxFrac = 0.5f;
        private float lockedBigCyFrac = 0.5f;
        private float lockedBigSizeFrac = 0.85f;
        private long lastBigScanMs;
        private boolean layoutDirty = true;
        private boolean wasInactive = true;
        private long lastOverlayFindMs;

        RootListener(ViewGroup root) {
            this.root = root;
            if (root.isAttachedToWindow()) {
                onViewAttachedToWindow(root);
            }
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            ViewTreeObserver vto = v.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.addOnGlobalLayoutListener(this);
                vto.addOnPreDrawListener(this);
            }
            layoutDirty = true;
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            ViewTreeObserver vto = v.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.removeOnGlobalLayoutListener(this);
                vto.removeOnPreDrawListener(this);
            }
            for (OverlayTracker t : trackers.values()) {
                t.release();
                activeTrackers.remove(t);
            }
            trackers.clear();
            bigHeartTargets.clear();
            genericTapTargets.clear();
            hideBigHeart(true);
            wasInactive = true;
        }

        private void hideBigHeart(boolean releaseView) {
            ImageView muted = mutedBigTargetRef.get();
            if (muted != null && muted.getImageAlpha() == 0) {
                muted.setImageAlpha(255);
            }
            mutedBigTargetRef = new WeakReference<>(null);
            lockedBigViewRef = new WeakReference<>(null);
            if (bigHeartOverlay != null) {
                if (bigHeartOverlay.getVisibility() != View.GONE) {
                    bigHeartOverlay.setVisibility(View.GONE);
                }
                if (releaseView) {
                    if (bigHeartOverlay.getParent() instanceof ViewGroup pg) {
                        pg.removeView(bigHeartOverlay);
                    }
                    bigHeartOverlay = null;
                    lastBigBitmap = null;
                }
            }
        }

        private void updateBigHeart(long now) {
            if (!ShortsLikePhotoSettings.bigHeartEnabled || (bigHeartIds.length == 0 && bigHeartContainerIds.length == 0)) {
                hideBigHeart(false);
                return;
            }
            Bitmap custom = ShortsLikePhotoSettings.getRenderBitmap();
            if (custom == null) {
                hideBigHeart(false);
                return;
            }

            ViewGroup searchRoot = root.getRootView() instanceof ViewGroup rg ? rg : root;
            // Re-scan when layout changes or every 200ms (catches lazy ViewStub inflation on first double-tap!).
            if (layoutDirty || (bigHeartTargets.isEmpty() && genericTapTargets.isEmpty()) || now - lastBigScanMs >= 200L) {
                lastBigScanMs = now;
                bigHeartTargets.clear();
                genericTapTargets.clear();
                collectTapFeedbackViews(searchRoot, bigHeartOverlay, bigHeartTargets, genericTapTargets);
            }

            View activeTarget = null;
            View inner = null;
            boolean needRedCheck = false;

            // 1) Keep tracking an already-locked big heart while validating ancestor visibility/alpha.
            View locked = lockedBigViewRef.get();
            if (locked != null && locked.isAttachedToWindow()
                    && locked.getWidth() > 0 && locked.getHeight() > 0
                    && getEffectiveAlphaUpToRoot(locked) > 0.02f) {
                activeTarget = locked;
                inner = locked;
            } else {
                // 2) Exact heart-only IDs.
                for (int i = 0, c = bigHeartTargets.size(); i < c; i++) {
                    View candidate = bigHeartTargets.get(i);
                    if (isVisibleLarge(candidate)) {
                        activeTarget = candidate;
                        inner = findBigInnerImage(candidate);
                        break;
                    }
                }
                // 3) Any tap feedback view, only with a red heart in it, so the white play and pause icons
                //    are not replaced.
                if (activeTarget == null) {
                    for (int i = 0, c = genericTapTargets.size(); i < c; i++) {
                        View candidate = genericTapTargets.get(i);
                        if (isVisibleLarge(candidate)) {
                            View img = findBigInnerImage(candidate);
                            SampleResult sr = sampleViewOrDrawable(img);
                            if (sr.redCount >= 14) {
                                activeTarget = candidate;
                                inner = img;
                                needRedCheck = true;
                                lockFromSample(sr, img);
                                break;
                            }
                        }
                    }
                }
            }

            if (activeTarget == null || inner == null) {
                hideBigHeart(false);
                return;
            }

            if (!needRedCheck && lockedBigViewRef.get() != inner) {
                SampleResult sr = sampleViewOrDrawable(inner);
                if (sr.redCount >= 14) {
                    lockFromSample(sr, inner);
                } else {
                    lockedBigCxFrac = 0.5f;
                    lockedBigCyFrac = 0.5f;
                    lockedBigSizeFrac = 0.85f;
                }
            }
            lockedBigViewRef = new WeakReference<>(inner);

            // Place floating custom heart directly on root so it never fights ViewStub/parent layout.
            ViewGroup hostParent = root;
            if (bigHeartOverlay == null || bigHeartOverlay.getParent() != hostParent) {
                ImageView iv = new ImageView(root.getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setClickable(false);
                iv.setFocusable(false);
                iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                iv.setElevation(dp(root, 24f));
                iv.setTranslationZ(dp(root, 24f));
                iv.setVisibility(View.GONE);
                hostParent.addView(iv, new ViewGroup.LayoutParams(
                        Math.max(1, inner.getWidth()), Math.max(1, inner.getHeight())));
                bigHeartOverlay = iv;
                lastBigBitmap = null;
            }
            if (lastBigBitmap != custom) {
                bigHeartOverlay.setImageBitmap(custom);
                lastBigBitmap = custom;
            }

            int tw = inner.getWidth();
            int th = inner.getHeight();
            if (tw <= 0 || th <= 0) {
                hideBigHeart(false);
                return;
            }

            // Size matched directly to the detected red heart bounding box (with gentle margin so no pink peeks).
            float sizeMult = ShortsLikePhotoSettings.sizePercent / 100f;
            int drawSize = Math.max(Math.round(dp(root, 64f)),
                    Math.round(Math.max(tw, th) * lockedBigSizeFrac * Math.min(1.22f, Math.max(0.95f, sizeMult))));
            ViewGroup.LayoutParams lp = bigHeartOverlay.getLayoutParams();
            if (lp.width != drawSize || lp.height != drawSize) {
                lp.width = drawSize;
                lp.height = drawSize;
                bigHeartOverlay.setLayoutParams(lp);
            }

            // Mirror exact screen center, scale, rotation, and alpha without double-multiplying hostParent's fade.
            root.getLocationOnScreen(ROOT_LOC);
            inner.getLocationOnScreen(BIG_LOC);
            float sx = inner.getScaleX();
            float sy = inner.getScaleY();
            float cx = (BIG_LOC[0] - ROOT_LOC[0]) + tw * sx * lockedBigCxFrac;
            float cy = (BIG_LOC[1] - ROOT_LOC[1]) + th * sy * lockedBigCyFrac;
            if (getEffectiveAlphaUpToRoot(inner) <= 0.02f) {
                hideBigHeart(false);
                return;
            }
            float overlayAlpha = isDescendantOf(inner, hostParent)
                    ? getEffectiveAlphaRelativeTo(inner, hostParent)
                    : getEffectiveAlphaUpToRoot(inner);

            bigHeartOverlay.setPivotX(drawSize * 0.5f);
            bigHeartOverlay.setPivotY(drawSize * 0.5f);
            bigHeartOverlay.setX(cx - drawSize * 0.5f);
            bigHeartOverlay.setY(cy - drawSize * 0.5f);
            bigHeartOverlay.setScaleX(sx);
            bigHeartOverlay.setScaleY(sy);
            bigHeartOverlay.setRotation(inner.getRotation());
            bigHeartOverlay.setAlpha(overlayAlpha);

            int lastIdx = hostParent.getChildCount() - 1;
            if (lastIdx >= 0 && hostParent.getChildAt(lastIdx) != bigHeartOverlay) {
                bigHeartOverlay.bringToFront();
            }
            if (bigHeartOverlay.getVisibility() != View.VISIBLE) {
                bigHeartOverlay.setVisibility(View.VISIBLE);
            }

            // Mute YouTube's underlying heart pixels via setImageAlpha(0) so View.getAlpha() keeps animating.
            if (inner instanceof ImageView targetIv) {
                if (mutedBigTargetRef.get() != targetIv) {
                    ImageView prev = mutedBigTargetRef.get();
                    if (prev != null && prev.getImageAlpha() == 0) prev.setImageAlpha(255);
                    mutedBigTargetRef = new WeakReference<>(targetIv);
                }
                if (targetIv.getImageAlpha() != 0) {
                    targetIv.setImageAlpha(0);
                }
            }
        }

        private void lockFromSample(SampleResult sr, View inner) {
            if (sr.redCount > 0) {
                lockedBigCxFrac = (sr.sumX / (float) sr.redCount + 0.5f) / SAMPLE_SIZE;
                lockedBigCyFrac = (sr.sumY / (float) sr.redCount + 0.5f) / SAMPLE_SIZE;
                float bwFrac = (sr.maxX - sr.minX + 1) / (float) SAMPLE_SIZE;
                float bhFrac = (sr.maxY - sr.minY + 1) / (float) SAMPLE_SIZE;
                lockedBigSizeFrac = Math.max(0.45f, Math.min(1.1f, Math.max(bwFrac, bhFrac) * 1.06f));
            } else {
                lockedBigCxFrac = 0.5f;
                lockedBigCyFrac = 0.5f;
                lockedBigSizeFrac = 0.85f;
            }
        }

        private boolean isVisibleLarge(View v) {
            return v != bigHeartOverlay
                    && v.isAttachedToWindow()
                    && v.getWidth() > 0 && v.getHeight() > 0
                    && getEffectiveAlphaUpToRoot(v) > 0.02f;
        }

        private static float getEffectiveAlphaUpToRoot(View v) {
            return getEffectiveAlphaRelativeTo(v, null);
        }

        private static float getEffectiveAlphaRelativeTo(View v, @Nullable View stopAncestor) {
            float alpha = 1f;
            View cur = v;
            while (cur != null && cur != stopAncestor) {
                if (cur.getVisibility() != View.VISIBLE) {
                    return 0f;
                }
                alpha *= cur.getAlpha();
                if (alpha <= 0.02f) {
                    return 0f;
                }
                if (cur.getParent() instanceof View pv) {
                    cur = pv;
                } else {
                    break;
                }
            }
            return alpha;
        }

        private static boolean isDescendantOf(View view, View ancestor) {
            if (view == null || ancestor == null) return false;
            android.view.ViewParent p = view.getParent();
            while (p instanceof View pv) {
                if (pv == ancestor) return true;
                p = pv.getParent();
            }
            return false;
        }

        private View findBigInnerImage(View candidate) {
            if (candidate instanceof ImageView) return candidate;
            if (candidate instanceof ViewGroup) {
                View img = findFirstImage(candidate);
                if (img != null && img != bigHeartOverlay) return img;
            }
            return candidate;
        }

        private SampleResult sampleViewOrDrawable(View target) {
            SampleResult sr = sampleRed(target, false);
            if (sr.redCount < 14 && target instanceof ImageView iv && iv.getDrawable() != null) {
                SampleResult dr = sampleDrawable(iv.getDrawable());
                if (dr.redCount > sr.redCount) return dr;
            }
            return sr;
        }

        @Override
        public void onGlobalLayout() {
            layoutDirty = true;
        }

        @Override
        public boolean onPreDraw() {
            try {
                updateHearts();
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void updateHearts() {
            final long now = SystemClock.uptimeMillis();
            if (!ShortsLikePhotoSettings.isActive()) {
                for (OverlayTracker t : trackers.values()) {
                    t.restoreAndHide();
                }
                hideBigHeart(false);
                wasInactive = true;
                return;
            }
            if (wasInactive) {
                wasInactive = false;
                layoutDirty = true;
            }
            if (layoutDirty || now - lastOverlayFindMs >= 260L) {
                layoutDirty = false;
                lastOverlayFindMs = now;
                List<ViewGroup> overlays = new ArrayList<>();
                findOverlays(root, overlays);
                for (ViewGroup ov : overlays) {
                    if (!trackers.containsKey(ov)) {
                        OverlayTracker t = new OverlayTracker(ov);
                        trackers.put(ov, t);
                        activeTrackers.add(t);
                    }
                }
            }
            for (OverlayTracker t : trackers.values()) {
                t.update(now);
            }
            updateBigHeart(now);
        }
    }

    private static void findOverlays(ViewGroup group, List<ViewGroup> out) {
        for (int i = 0, c = group.getChildCount(); i < c; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == overlayContainerId && child instanceof ViewGroup vg) {
                out.add(vg);
            } else if (child instanceof ViewGroup vg) {
                findOverlays(vg, out);
            }
        }
    }

    private static void collectTapFeedbackViews(
            ViewGroup group, View ignore, List<View> exactHearts, List<View> genericTaps
    ) {
        for (int i = 0, c = group.getChildCount(); i < c; i++) {
            View child = group.getChildAt(i);
            if (child == ignore) continue;
            int id = child.getId();
            if (id != View.NO_ID) {
                if (containsId(bigHeartIds, id)) {
                    exactHearts.add(child);
                } else if (containsId(bigHeartContainerIds, id)) {
                    genericTaps.add(child);
                }
            }
            if (child instanceof ViewGroup vg) {
                collectTapFeedbackViews(vg, ignore, exactHearts, genericTaps);
            }
        }
    }

    private static boolean containsId(int[] arr, int target) {
        for (int v : arr) {
            if (v == target) return true;
        }
        return false;
    }

    private static final class OverlayTracker {
        final WeakReference<ViewGroup> overlayRef;
        private ImageView heartOverlayView;
        private WeakReference<View> likeButtonRef = new WeakReference<>(null);
        private WeakReference<View> iconViewRef = new WeakReference<>(null);
        private WeakReference<View> fadedIconRef = new WeakReference<>(null);
        private Bitmap lastBoundBitmap;
        private long lastScanMs;
        boolean forceRescan = true;

        private boolean liked;
        private float heartCenterInBtnX;
        private float heartCenterInBtnY;
        private float heartSizePx;

        OverlayTracker(ViewGroup overlay) {
            this.overlayRef = new WeakReference<>(overlay);
        }

        void restoreAndHide() {
            View faded = fadedIconRef.get();
            if (faded != null && faded.getAlpha() == 0f) {
                faded.setAlpha(1f);
            }
            fadedIconRef = new WeakReference<>(null);
            if (heartOverlayView != null && heartOverlayView.getVisibility() != View.GONE) {
                heartOverlayView.setVisibility(View.GONE);
            }
            liked = false;
        }

        void release() {
            restoreAndHide();
            if (heartOverlayView != null) {
                if (heartOverlayView.getParent() instanceof ViewGroup pg) {
                    pg.removeView(heartOverlayView);
                }
                heartOverlayView = null;
                lastBoundBitmap = null;
            }
            likeButtonRef = new WeakReference<>(null);
            iconViewRef = new WeakReference<>(null);
        }

        void update(long now) {
            ViewGroup overlay = overlayRef.get();
            if (overlay == null || !overlay.isAttachedToWindow()) {
                return;
            }
            Bitmap custom = ShortsLikePhotoSettings.getRenderBitmap();
            if (custom == null) {
                restoreAndHide();
                return;
            }

            View likeBtn = likeButtonRef.get();
            boolean needRescan = forceRescan
                    || likeBtn == null
                    || !likeBtn.isShown()
                    || isOutside(overlay, likeBtn)
                    || (now - lastScanMs >= SCAN_INTERVAL_MS);

            if (needRescan) {
                forceRescan = false;
                lastScanMs = now;
                likeBtn = findLikeButton(overlay, heartOverlayView);
                likeButtonRef = new WeakReference<>(likeBtn);
                if (likeBtn != null) {
                    View iconView = findBestIconView(likeBtn);
                    iconViewRef = new WeakReference<>(iconView);
                    detectLikedHeart(likeBtn, iconView);
                } else {
                    liked = false;
                }
            }

            if (!liked || likeBtn == null || !likeBtn.isShown()) {
                restoreAndHide();
                return;
            }

            float visibleAlpha = getVisibleAlpha(overlay, likeBtn);
            if (visibleAlpha <= 0.02f) {
                restoreAndHide();
                return;
            }

            ensureHeartView(overlay, custom);

            float[] btnPos = getPositionInOverlay(overlay, likeBtn);
            float scaleMult = ShortsLikePhotoSettings.sizePercent / 100f;
            float size = Math.max(dp(overlay, 24f), heartSizePx * scaleMult);
            int sizeInt = Math.round(size);

            ViewGroup.LayoutParams lp = heartOverlayView.getLayoutParams();
            if (lp.width != sizeInt || lp.height != sizeInt) {
                lp.width = sizeInt;
                lp.height = sizeInt;
                heartOverlayView.setLayoutParams(lp);
            }

            float targetX = btnPos[0] + heartCenterInBtnX - size * 0.5f;
            float targetY = btnPos[1] + heartCenterInBtnY - size * 0.5f;
            heartOverlayView.setX(targetX);
            heartOverlayView.setY(targetY);
            heartOverlayView.setAlpha(visibleAlpha);
            // Only reorder when needed so we never trigger requestLayout() every frame.
            int lastIdx = overlay.getChildCount() - 1;
            if (lastIdx >= 0 && overlay.getChildAt(lastIdx) != heartOverlayView) {
                heartOverlayView.bringToFront();
            }
            if (heartOverlayView.getVisibility() != View.VISIBLE) {
                heartOverlayView.setVisibility(View.VISIBLE);
            }

            // Hide underlying red icon strictly when it's a separate child icon (no count TextView inside.)
            // so transparent PNG stickers show cleanly with zero red peeking through.
            View iconView = iconViewRef.get();
            boolean hideIconUnderlay = iconView != null
                    && iconView != likeBtn
                    && !containsTextView(iconView);
            if (hideIconUnderlay) {
                if (fadedIconRef.get() != iconView) {
                    View prev = fadedIconRef.get();
                    if (prev != null && prev.getAlpha() == 0f) prev.setAlpha(1f);
                    fadedIconRef = new WeakReference<>(iconView);
                }
                if (iconView.getAlpha() != 0f) {
                    iconView.setAlpha(0f);
                }
            } else {
                View prev = fadedIconRef.get();
                if (prev != null && prev.getAlpha() == 0f) prev.setAlpha(1f);
                fadedIconRef = new WeakReference<>(null);
            }
        }

        private void ensureHeartView(ViewGroup overlay, Bitmap bitmap) {
            if (heartOverlayView == null || heartOverlayView.getParent() != overlay) {
                ImageView iv = new ImageView(overlay.getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setClickable(false);
                iv.setFocusable(false);
                iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                iv.setElevation(dp(overlay, 16f));
                iv.setTranslationZ(dp(overlay, 16f));
                iv.setVisibility(View.GONE);
                overlay.addView(iv, new FrameLayout.LayoutParams(
                        Math.round(dp(overlay, 32f)), Math.round(dp(overlay, 32f)),
                        Gravity.TOP | Gravity.START));
                heartOverlayView = iv;
                lastBoundBitmap = null;
            }
            if (lastBoundBitmap != bitmap) {
                heartOverlayView.setImageBitmap(bitmap);
                lastBoundBitmap = bitmap;
            }
        }

        private void detectLikedHeart(View likeBtn, View iconView) {
            int bw = likeBtn.getWidth();
            int bh = likeBtn.getHeight();
            if (bw <= 0 || bh <= 0) {
                liked = false;
                return;
            }

            View target = (iconView != null && iconView.getWidth() > 0 && iconView.getHeight() > 0)
                    ? iconView : likeBtn;
            SampleResult res = sampleRed(target, target == likeBtn && bh > bw * 1.1f);

            // Fallback: if ImageView.draw returned empty/no red, draw its Drawable directly.
            if (res.redCount < 8 && target instanceof ImageView iv && iv.getDrawable() != null) {
                SampleResult dRes = sampleDrawable(iv.getDrawable());
                if (dRes.redCount > res.redCount) {
                    res = dRes;
                }
            }

            // Fallback: if child iconView had no red, scan the full like button's top 70%.
            if (res.redCount < 8 && target != likeBtn) {
                SampleResult btnRes = sampleRed(likeBtn, bh > bw * 1.1f);
                if (btnRes.redCount > res.redCount) {
                    target = likeBtn;
                    res = btnRes;
                }
            }

            boolean stateLiked = isSelectedOrLikedTree(likeBtn);
            // Some versions show a filled white heart (about 1100 opaque pixels and a filled center) when liked,
            // and a white outline (about 530 opaque pixels and an empty center) when not liked.
            boolean solidHeartLiked = res.opaqueCount >= 760 && res.centerOpaque >= 16;
            boolean redHeartLiked = res.redCount >= 8;

            float[] targetInBtn = getRelativePosition(likeBtn, target);
            int tw = Math.max(1, target.getWidth());
            int th = Math.max(1, target.getHeight());
            float sampleHeight = (target == likeBtn && bh > bw * 1.1f) ? th * 0.70f : th;

            if (redHeartLiked) {
                liked = true;
                float cxNorm = (res.sumX / (float) res.redCount + 0.5f) / SAMPLE_SIZE;
                float cyNorm = (res.sumY / (float) res.redCount + 0.5f) / SAMPLE_SIZE;
                heartCenterInBtnX = targetInBtn[0] + cxNorm * tw;
                heartCenterInBtnY = targetInBtn[1] + cyNorm * sampleHeight;
                float boxW = ((res.maxX - res.minX + 1) / (float) SAMPLE_SIZE) * tw;
                float boxH = ((res.maxY - res.minY + 1) / (float) SAMPLE_SIZE) * sampleHeight;
                heartSizePx = Math.max(boxW, boxH);
            } else if (solidHeartLiked) {
                liked = true;
                float cxNorm = (res.opSumX / (float) res.opaqueCount + 0.5f) / SAMPLE_SIZE;
                float cyNorm = (res.opSumY / (float) res.opaqueCount + 0.5f) / SAMPLE_SIZE;
                heartCenterInBtnX = targetInBtn[0] + cxNorm * tw;
                heartCenterInBtnY = targetInBtn[1] + cyNorm * sampleHeight;
                float boxW = ((res.opMaxX - res.opMinX + 1) / (float) SAMPLE_SIZE) * tw;
                float boxH = ((res.opMaxY - res.opMinY + 1) / (float) SAMPLE_SIZE) * sampleHeight;
                heartSizePx = Math.max(boxW, boxH);
            } else if (stateLiked) {
                liked = true;
                heartCenterInBtnX = targetInBtn[0] + tw * 0.5f;
                heartCenterInBtnY = targetInBtn[1] + sampleHeight * 0.5f;
                heartSizePx = Math.min(tw, sampleHeight) * 0.85f;
            } else {
                liked = false;
            }
        }
    }

    private static final class SampleResult {
        int redCount;
        int opaqueCount;
        int centerOpaque;
        int minX = SAMPLE_SIZE, minY = SAMPLE_SIZE, maxX = -1, maxY = -1;
        long sumX, sumY;
        int opMinX = SAMPLE_SIZE, opMinY = SAMPLE_SIZE, opMaxX = -1, opMaxY = -1;
        long opSumX, opSumY;
    }

    private static SampleResult sampleRed(View target, boolean topPortionOnly) {
        SampleResult out = new SampleResult();
        int tw = target.getWidth();
        int th = target.getHeight();
        if (tw <= 0 || th <= 0) return out;
        float sampleHeight = topPortionOnly ? th * 0.70f : th;
        SAMPLE_BITMAP.eraseColor(Color.TRANSPARENT);
        int save = SAMPLE_CANVAS.save();
        SAMPLE_CANVAS.scale((float) SAMPLE_SIZE / tw, (float) SAMPLE_SIZE / sampleHeight);
        try {
            target.draw(SAMPLE_CANVAS);
        } finally {
            SAMPLE_CANVAS.restoreToCount(save);
        }
        analyzeSamplePixels(out);
        return out;
    }

    private static SampleResult sampleDrawable(Drawable drawable) {
        SampleResult out = new SampleResult();
        SAMPLE_BITMAP.eraseColor(Color.TRANSPARENT);
        android.graphics.Rect saved = drawable.copyBounds();
        drawable.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
        try {
            drawable.draw(SAMPLE_CANVAS);
        } finally {
            drawable.setBounds(saved);
        }
        analyzeSamplePixels(out);
        return out;
    }

    private static void analyzeSamplePixels(SampleResult out) {
        SAMPLE_BITMAP.getPixels(SAMPLE_PIXELS, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
        int cxLo = SAMPLE_SIZE / 2 - 2;
        int cxHi = SAMPLE_SIZE / 2 + 2;
        int cyLo = SAMPLE_SIZE / 2 - 2;
        int cyHi = SAMPLE_SIZE / 2 + 2;
        for (int y = 0; y < SAMPLE_SIZE; y++) {
            int row = y * SAMPLE_SIZE;
            for (int x = 0; x < SAMPLE_SIZE; x++) {
                int c = SAMPLE_PIXELS[row + x];
                int a = (c >>> 24) & 0xFF;
                if (a < 100) continue;
                out.opaqueCount++;
                out.opSumX += x;
                out.opSumY += y;
                if (x < out.opMinX) out.opMinX = x;
                if (x > out.opMaxX) out.opMaxX = x;
                if (y < out.opMinY) out.opMinY = y;
                if (y > out.opMaxY) out.opMaxY = y;
                if (x >= cxLo && x <= cxHi && y >= cyLo && y <= cyHi) {
                    out.centerOpaque++;
                }
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                // Matches YouTube red/pink/rose filled hearts (#FF0033, #FF0000, #FE2C55, #FF2D55, #E62117).
                if (r > 155 && (r - g) > 65 && (r - b) > 40) {
                    out.redCount++;
                    out.sumX += x;
                    out.sumY += y;
                    if (x < out.minX) out.minX = x;
                    if (x > out.maxX) out.maxX = x;
                    if (y < out.minY) out.minY = y;
                    if (y > out.maxY) out.maxY = y;
                }
            }
        }
    }

    @Nullable
    private static View findLikeButton(ViewGroup overlay, View ignore) {
        final int ow = overlay.getWidth();
        final int oh = overlay.getHeight();
        if (ow <= 0 || oh <= 0) return null;

        final float minX = ow * 0.48f;
        final float minY = oh * 0.16f;
        final float maxW = dp(overlay, 132f);
        final float minH = dp(overlay, 20f);
        final float maxH = dp(overlay, 180f);

        List<View> candidates = new ArrayList<>();
        collectActionCandidates(overlay, ignore, 0, 0, ow, oh, minX, minY, maxW, minH, maxH, candidates);
        // The like button is the topmost of the action buttons at the right side,
        // above the dislike, comment and share buttons.
        if (candidates.size() < 3) return null;
        candidates.sort(Comparator.comparingDouble(v -> getPositionInOverlay(overlay, v)[1]));
        return candidates.get(0);
    }

    private static void collectActionCandidates(
            ViewGroup group, View ignore, int ox, int oy, int ow, int oh,
            float minX, float minY, float maxW, float minH, float maxH, List<View> out
    ) {
        for (int i = 0, c = group.getChildCount(); i < c; i++) {
            View child = group.getChildAt(i);
            if (child == ignore || child.getVisibility() != View.VISIBLE) continue;
            int left = ox + child.getLeft() + Math.round(child.getTranslationX());
            int top = oy + child.getTop() + Math.round(child.getTranslationY());
            int w = child.getWidth();
            int h = child.getHeight();
            boolean hasCd = child.getContentDescription() != null && child.getContentDescription().length() > 0;
            if (w > 0 && w <= maxW && h >= minH && h <= maxH
                    && left >= minX && left + w >= ow - dp(group, 76f)
                    && top >= minY && top + h <= oh
                    && (child.isClickable() || hasCd)) {
                out.add(child);
                continue;
            }
            if (child instanceof ViewGroup vg) {
                collectActionCandidates(vg, ignore, left - child.getScrollX(), top - child.getScrollY(),
                        ow, oh, minX, minY, maxW, minH, maxH, out);
            }
        }
    }

    private static boolean isSelectedOrLikedTree(View v) {
        if (v.isSelected() || v.isActivated()) return true;
        if (v instanceof ViewGroup vg) {
            for (int i = 0, c = vg.getChildCount(); i < c; i++) {
                if (isSelectedOrLikedTree(vg.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static View findBestIconView(View button) {
        View img = findFirstImage(button);
        if (img != null && img != button) {
            if (img.getParent() instanceof View parent && parent != button
                    && (img.getLeft() < 0 || img.getTop() < 0
                    || img.getRight() > parent.getWidth() || img.getBottom() > parent.getHeight())) {
                return parent;
            }
            return img;
        }
        return button;
    }

    private static View findFirstImage(View v) {
        if (v instanceof ImageView) return v;
        if (v instanceof ViewGroup vg) {
            for (int i = 0, c = vg.getChildCount(); i < c; i++) {
                View found = findFirstImage(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean containsTextView(View v) {
        if (v instanceof TextView) return true;
        if (v instanceof ViewGroup vg) {
            for (int i = 0, c = vg.getChildCount(); i < c; i++) {
                if (containsTextView(vg.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static boolean isOutside(View ancestor, View view) {
        for (View p = view.getParent() instanceof View pv ? pv : null;
             p != null;
             p = p.getParent() instanceof View pv ? pv : null) {
            if (p == ancestor) return false;
        }
        return true;
    }

    private static float getVisibleAlpha(ViewGroup overlay, View v) {
        float a = 1f;
        View cur = v;
        while (cur != null && cur != overlay) {
            if (cur.getVisibility() != View.VISIBLE) return 0f;
            a *= cur.getAlpha();
            cur = cur.getParent() instanceof View p ? p : null;
        }
        return cur == overlay ? a : 0f;
    }

    private static float[] getPositionInOverlay(ViewGroup overlay, View v) {
        float x = 0f;
        float y = 0f;
        View cur = v;
        while (cur != null && cur != overlay) {
            x += cur.getLeft() + cur.getTranslationX();
            y += cur.getTop() + cur.getTranslationY();
            View p = cur.getParent() instanceof View pv ? pv : null;
            if (p != null) {
                x -= p.getScrollX();
                y -= p.getScrollY();
            }
            cur = p;
        }
        return new float[]{x, y};
    }

    private static float[] getRelativePosition(View ancestor, View child) {
        if (child == ancestor) return new float[]{0f, 0f};
        float x = 0f;
        float y = 0f;
        View cur = child;
        while (cur != null && cur != ancestor) {
            x += cur.getLeft() + cur.getTranslationX();
            y += cur.getTop() + cur.getTranslationY();
            View p = cur.getParent() instanceof View pv ? pv : null;
            if (p != null) {
                x -= p.getScrollX();
                y -= p.getScrollY();
            }
            cur = p;
        }
        return new float[]{x, y};
    }

    private static float dp(View v, float val) {
        return val * v.getResources().getDisplayMetrics().density;
    }
}
