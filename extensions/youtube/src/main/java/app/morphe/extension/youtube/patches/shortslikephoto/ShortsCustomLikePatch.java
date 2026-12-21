/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortslikephoto;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Fills the liked heart of the Shorts player with a picked photo.
 * <p>
 * The liked heart of the action buttons is drawn by
 * {@link app.morphe.extension.youtube.videoplayer.AppPlayerIconDrawable} with {@link #drawLikedHeart(Canvas, Rect)}.
 * The big heart of a double tap is an animation, so a view with the photo is placed over it
 * while it shows. Regular videos, posts and comments are not changed.
 */
@SuppressWarnings("unused")
public final class ShortsCustomLikePatch {

    private static final int SAMPLE_SIZE = 48;
    /**
     * The fewest red pixels of a sample that are a red heart.
     */
    private static final int MIN_RED_HEART_PIXELS = 14;
    /**
     * A view with less opacity than this is treated as not shown.
     */
    private static final float MIN_VISIBLE_ALPHA = 0.02f;
    private static final long BIG_HEART_SCAN_INTERVAL_MS = 200L;
    private static final float DEFAULT_BIG_HEART_SIZE_FRACTION = 0.85f;
    private static final float BIG_HEART_MIN_SIZE_DP = 64f;
    private static final float BIG_HEART_ELEVATION_DP = 24f;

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
    private static final Set<RootListener> rootListeners = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<ViewGroup, Boolean> trackedRoots = new WeakHashMap<>();
    private static final int[] BIG_LOC = new int[2];
    private static final int[] ROOT_LOC = new int[2];
    private static final RectF HEART_RECT = new RectF();

    // Reused sampling buffer, only used on the main thread.
    private static final Bitmap SAMPLE_BITMAP = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
    private static final Canvas SAMPLE_CANVAS = new Canvas(SAMPLE_BITMAP);
    private static final int[] SAMPLE_PIXELS = new int[SAMPLE_SIZE * SAMPLE_SIZE];

    private ShortsCustomLikePatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isBigHeartActive() {
        return isPatchIncluded() && ShortsLikePhotoSettings.bigHeartEnabled && ShortsLikePhotoSettings.isActive()
                && (bigHeartIds.length > 0 || bigHeartContainerIds.length > 0);
    }

    /**
     * Called by the liked heart icon of the Shorts action buttons.
     *
     * @return If the photo was drawn instead of the icon.
     */
    public static boolean drawLikedHeart(Canvas canvas, Rect bounds) {
        try {
            if (!isPatchIncluded() || !ShortsLikePhotoSettings.enabled || bounds.isEmpty()) {
                return false;
            }
            Bitmap photo = ShortsLikePhotoSettings.getRenderBitmap();
            if (photo == null) {
                return false;
            }

            final float size = Math.min(bounds.width(), bounds.height()) * ShortsLikePhotoSettings.HEART_ICON_FRACTION
                    * (ShortsLikePhotoSettings.sizePercent / 100f);
            final float half = size / 2;
            HEART_RECT.set(bounds.exactCenterX() - half, bounds.exactCenterY() - half,
                    bounds.exactCenterX() + half, bounds.exactCenterY() + half);
            canvas.drawBitmap(photo, null, HEART_RECT, ShortsLikePhotoSettings.BITMAP_PAINT);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "drawLikedHeart failure", ex);
            return false;
        }
    }

    /**
     * Called when a Shorts player view is created.
     */
    public static void onShortsViewCreated(View view) {
        try {
            if (!isPatchIncluded() || !(view instanceof ViewGroup root) || trackedRoots.containsKey(root)) {
                return;
            }
            trackedRoots.put(root, Boolean.TRUE);
            RootListener listener = new RootListener(root);
            rootListeners.add(listener);
            root.addOnAttachStateChangeListener(listener);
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

    /**
     * Applies changed settings to the Shorts players that are open.
     */
    public static void invalidateAll() {
        for (RootListener listener : new ArrayList<>(rootListeners)) {
            listener.updateObservers();
            listener.root.postInvalidate();
        }
    }

    private static final class RootListener implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup root;
        private final List<View> bigHeartTargets = new ArrayList<>();
        private final List<View> genericTapTargets = new ArrayList<>();
        @Nullable
        private ViewTreeObserver observer;
        @Nullable
        private ImageView bigHeartOverlay;
        @Nullable
        private Bitmap lastBigBitmap;
        private WeakReference<ImageView> mutedBigTargetRef = new WeakReference<>(null);
        private WeakReference<View> lockedBigViewRef = new WeakReference<>(null);
        private float lockedBigCxFrac = 0.5f;
        private float lockedBigCyFrac = 0.5f;
        private float lockedBigSizeFrac = DEFAULT_BIG_HEART_SIZE_FRACTION;
        private long lastBigScanMs;
        private boolean layoutDirty = true;

        RootListener(ViewGroup root) {
            this.root = root;
            updateObservers();
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            updateObservers();
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            removeObservers();
        }

        /**
         * Listens to every draw only while the big heart is replaced.
         */
        void updateObservers() {
            if (root.isAttachedToWindow() && isBigHeartActive()) {
                if (observer == null) {
                    ViewTreeObserver vto = root.getViewTreeObserver();
                    vto.addOnGlobalLayoutListener(this);
                    vto.addOnPreDrawListener(this);
                    observer = vto;
                    layoutDirty = true;
                }
            } else {
                removeObservers();
            }
        }

        private void removeObservers() {
            if (observer != null) {
                if (observer.isAlive()) {
                    observer.removeOnGlobalLayoutListener(this);
                    observer.removeOnPreDrawListener(this);
                }
                observer = null;
            }
            bigHeartTargets.clear();
            genericTapTargets.clear();
            hideBigHeart(true);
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
            Bitmap custom = ShortsLikePhotoSettings.getRenderBitmap();
            if (custom == null) {
                hideBigHeart(false);
                return;
            }

            ViewGroup searchRoot = root.getRootView() instanceof ViewGroup rg ? rg : root;
            // Scans again after a layout and every few frames, since the views are inflated on the first double tap.
            if (layoutDirty || (bigHeartTargets.isEmpty() && genericTapTargets.isEmpty()) || now - lastBigScanMs >= BIG_HEART_SCAN_INTERVAL_MS) {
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
                    && getEffectiveAlphaUpToRoot(locked) > MIN_VISIBLE_ALPHA) {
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
                            if (sr.redCount >= MIN_RED_HEART_PIXELS) {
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
                if (sr.redCount >= MIN_RED_HEART_PIXELS) {
                    lockFromSample(sr, inner);
                } else {
                    lockedBigCxFrac = 0.5f;
                    lockedBigCyFrac = 0.5f;
                    lockedBigSizeFrac = DEFAULT_BIG_HEART_SIZE_FRACTION;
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
                iv.setElevation(dp(root, BIG_HEART_ELEVATION_DP));
                iv.setTranslationZ(dp(root, BIG_HEART_ELEVATION_DP));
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
            int drawSize = Math.max(Math.round(dp(root, BIG_HEART_MIN_SIZE_DP)),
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
            if (getEffectiveAlphaUpToRoot(inner) <= MIN_VISIBLE_ALPHA) {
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
                lockedBigSizeFrac = DEFAULT_BIG_HEART_SIZE_FRACTION;
            }
        }

        private boolean isVisibleLarge(View v) {
            return v != bigHeartOverlay
                    && v.isAttachedToWindow()
                    && v.getWidth() > 0 && v.getHeight() > 0
                    && getEffectiveAlphaUpToRoot(v) > MIN_VISIBLE_ALPHA;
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
                if (alpha <= MIN_VISIBLE_ALPHA) {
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
            ViewParent p = view.getParent();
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
            if (sr.redCount < MIN_RED_HEART_PIXELS && target instanceof ImageView iv && iv.getDrawable() != null) {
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
                updateBigHeart(SystemClock.uptimeMillis());
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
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

    private static float dp(View v, float val) {
        return val * v.getResources().getDisplayMetrics().density;
    }
}
