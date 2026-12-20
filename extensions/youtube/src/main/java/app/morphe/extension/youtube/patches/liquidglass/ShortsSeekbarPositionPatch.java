package app.morphe.extension.youtube.patches.liquidglass;

import android.content.Context;
import android.graphics.Canvas;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Repositions the YouTube Shorts default seekbar anywhere along the Y-axis (0% bottom to 100% top).
 *
 * <p>Uses an {@link ViewTreeObserver.OnPreDrawListener} across ALL active Shorts overlays and
 * {@code InlineTimeBarWrapper} instances so YouTube cannot snap {@code translationY} back to 0
 * during layout, swipe, or playback animations.
 */
@SuppressWarnings("unused")
public final class ShortsSeekbarPositionPatch {

    private static final String TAG = "ShortsSeekbar";

    private static int reelTimeBarId;
    private static int timeBarRefId;
    private static int overlayContainerId;
    private static int pageContainerId;

    private static final Map<ViewGroup, Boolean> trackedWrappers = new WeakHashMap<>();
    private static final Map<ViewGroup, Boolean> trackedRoots = new WeakHashMap<>();
    private static final Map<ViewGroup, WeakReference<View>> refViewByRoot = new WeakHashMap<>();
    private static final int[] LOC = new int[2];
    private static int lastLoggedPct = -1;
    private static long lastLogMs;

    private ShortsSeekbarPositionPatch() {
    }

    public static void setDefaultYOffsetDp(int offsetDp) {
        ShortsSeekbarSettings.setDefaultPatchYOffsetDp(offsetDp);
    }

    public static boolean shouldSkipShortsBottomInset(View shortsFragmentLayout) {
        if (shortsFragmentLayout != null) {
            ShortsSeekbarSettings.ensureLoaded(shortsFragmentLayout.getContext());
        }
        return ShortsSeekbarSettings.edgeToEdgeShorts
                && ShortsSeekbarSettings.isAnyShortsNavigationBarHidden();
    }

    public static boolean shouldZeroShortsBottomRoom() {
        return ShortsSeekbarSettings.edgeToEdgeShorts
                && ShortsSeekbarSettings.isAnyShortsNavigationBarHidden();
    }

    /** Called from {@code ShortsCustomLikePatch.onShortsViewCreated} so we also track every Shorts root. */
    public static void onShortsRootCreated(View view) {
        if (!(view instanceof ViewGroup root) || trackedRoots.containsKey(root)) {
            return;
        }
        Context ctx = root.getContext();
        ShortsSeekbarSettings.ensureLoaded(ctx);
        initIds(ctx);
        trackedRoots.put(root, Boolean.TRUE);
        root.addOnAttachStateChangeListener(new RootEnforcer(root));
        Log.i(TAG, "Tracking Shorts root=" + root.getClass().getSimpleName()
                + " reelTimeBarId=" + reelTimeBarId + " refId=" + timeBarRefId
                + " pct=" + ShortsSeekbarSettings.yOffsetPercent);
    }

    /** Hooked at index 0 of {@code InlineTimeBarWrapper.onLayout(...)}. */
    public static void onInlineTimeBarWrapperLayout(ViewGroup wrapper) {
        if (wrapper == null) {
            return;
        }
        Context context = wrapper.getContext();
        ShortsSeekbarSettings.ensureLoaded(context);
        initIds(context);

        if (!isShortsWrapper(wrapper)) {
            return;
        }
        if (!trackedWrappers.containsKey(wrapper)) {
            trackedWrappers.put(wrapper, Boolean.TRUE);
            wrapper.addOnAttachStateChangeListener(new WrapperEnforcer(wrapper));
            Log.i(TAG, "Found Shorts InlineTimeBarWrapper id=" + safeResName(wrapper)
                    + " parent=" + (wrapper.getParent() instanceof View p ? p.getClass().getSimpleName() + "(" + safeResName(p) + ")" : "null")
                    + " pct=" + ShortsSeekbarSettings.yOffsetPercent);
        }
        applyShortsPositioning(wrapper, false);
    }

    public static void refreshShortsSeekbar() {
        lastLoggedPct = -1;
        for (ViewGroup wrapper : new ArrayList<>(trackedWrappers.keySet())) {
            if (wrapper != null) {
                wrapper.post(() -> applyShortsPositioning(wrapper, true));
            }
        }
        for (ViewGroup root : new ArrayList<>(trackedRoots.keySet())) {
            if (root != null) {
                root.post(() -> enforceInRoot(root, true));
            }
        }
    }

    private static boolean isShortsWrapper(ViewGroup wrapper) {
        if (reelTimeBarId != 0 && wrapper.getId() == reelTimeBarId) {
            return true;
        }
        ViewParent p = wrapper.getParent();
        for (int i = 0; i < 8 && p instanceof View pv; i++) {
            int id = pv.getId();
            if ((overlayContainerId != 0 && id == overlayContainerId)
                    || (pageContainerId != 0 && id == pageContainerId)) {
                return true;
            }
            p = pv.getParent();
        }
        return false;
    }

    private static void enforceInRoot(ViewGroup root, boolean forceLog) {
        if (!root.isAttachedToWindow()) {
            return;
        }
        if (reelTimeBarId != 0) {
            List<ViewGroup> found = new ArrayList<>();
            findViewsById(root, reelTimeBarId, found);
            for (ViewGroup w : found) {
                if (!trackedWrappers.containsKey(w)) {
                    trackedWrappers.put(w, Boolean.TRUE);
                    Log.i(TAG, "Found reel_time_bar in Shorts root=" + w.getClass().getSimpleName()
                            + " parent=" + (w.getParent() instanceof View p ? p.getClass().getSimpleName() + "(" + safeResName(p) + ")" : "null"));
                }
                applyShortsPositioning(w, forceLog);
            }
        }
    }

    private static void findViewsById(ViewGroup group, int id, List<ViewGroup> out) {
        for (int i = 0, c = group.getChildCount(); i < c; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == id && child instanceof ViewGroup vg) {
                out.add(vg);
            } else if (child instanceof ViewGroup vg) {
                findViewsById(vg, id, out);
            }
        }
    }

    private static void applyShortsPositioning(ViewGroup wrapper, boolean forceLog) {
        if (wrapper == null || !wrapper.isAttachedToWindow()) {
            return;
        }
        Context ctx = wrapper.getContext();
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();

        // Allow free vertical travel across the entire screen without clipping.
        disableAncestorClipping(wrapper, 6);

        View root = wrapper.getRootView();
        float screenH = (root != null && root.getHeight() > 0) ? root.getHeight() : dm.heightPixels;
        int statusBarPx = getStatusBarHeight(ctx, dm);
        float topSafePx = statusBarPx + TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 44f, dm);
        float wrapperH = Math.max(wrapper.getHeight(),
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, dm));

        // reel_time_bar (InlineTimeBarWrapper) is full-screen (wH == screenH)!
        // Moving the child seekbar inside the full-screen wrapper gives full Y-axis travel
        // AND keeps native touch hit-testing across the entire screen height.
        View child = wrapper.getChildCount() > 0 ? wrapper.getChildAt(0) : null;
        boolean wrapperIsFullScreen = wrapper.getHeight() > screenH * 0.5f;
        View target = (wrapperIsFullScreen && child != null) ? child : wrapper;
        if (wrapperIsFullScreen && wrapper.getTranslationY() != 0f) {
            wrapper.setTranslationY(0f);
        }

        int targetH = target.getHeight();
        float barH = (targetH > 0 && targetH < screenH * 0.3f)
                ? targetH
                : TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 44f, dm);

        float curTY = target.getTranslationY();
        target.getLocationOnScreen(LOC);
        float naturalBottomY = (LOC[1] - curTY) + targetH;
        float naturalBottomGap;
        if (targetH > 0 && targetH < screenH * 0.5f && naturalBottomY > screenH * 0.45f && naturalBottomY <= screenH + barH) {
            naturalBottomGap = Math.max(0f, screenH - naturalBottomY);
        } else {
            naturalBottomGap = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 18f, dm);
        }

        float maxLiftPx = Math.max(0f, screenH - naturalBottomGap - topSafePx - barH);
        int pct = ShortsSeekbarSettings.yOffsetPercent;
        float targetTY = -(maxLiftPx * (SeekbarRenderer.clamp(pct, 0f, 100f) / 100f));

        if (Math.abs(target.getTranslationY() - targetTY) > 0.5f) {
            target.setTranslationY(targetTY);
        }
        // Keep the sibling/other view unshifted so we never double-translate.
        if (target == wrapper && child != null && child.getTranslationY() != 0f) {
            child.setTranslationY(0f);
        }

        // Side margins on time_bar_reference_view.
        if (timeBarRefId != 0 && root instanceof ViewGroup rootVg) {
            WeakReference<View> refHolder = refViewByRoot.get(rootVg);
            View refView = refHolder != null ? refHolder.get() : null;
            if (refView == null || !refView.isAttachedToWindow()) {
                refView = rootVg.findViewById(timeBarRefId);
                if (refView != null) {
                    refViewByRoot.put(rootVg, new WeakReference<>(refView));
                }
            }
            if (refView != null && refView.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                int sidePx = ShortsSeekbarSettings.sideMarginDp <= 0
                        ? 0
                        : Math.round(TypedValue.applyDimension(
                                TypedValue.COMPLEX_UNIT_DIP, ShortsSeekbarSettings.sideMarginDp, dm));
                if (lp.leftMargin != sidePx || lp.rightMargin != sidePx) {
                    lp.leftMargin = sidePx;
                    lp.rightMargin = sidePx;
                    refView.setLayoutParams(lp);
                }
            }
        }

        long now = android.os.SystemClock.uptimeMillis();
        if (forceLog || pct != lastLoggedPct || now - lastLogMs > 3000L) {
            lastLoggedPct = pct;
            lastLogMs = now;
            Log.i(TAG, "apply pct=" + pct + "% target=" + target.getClass().getSimpleName()
                    + " fullWrap=" + wrapperIsFullScreen + " tH=" + targetH + " barH=" + Math.round(barH)
                    + " maxLift=" + Math.round(maxLiftPx) + " targetTY=" + Math.round(targetTY)
                    + " actualTY=" + Math.round(target.getTranslationY())
                    + " locY=" + LOC[1] + " screenH=" + Math.round(screenH)
                    + " natGap=" + Math.round(naturalBottomGap));
        }
    }

    private static final class RootEnforcer implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup root;

        RootEnforcer(ViewGroup root) {
            this.root = root;
            if (root.isAttachedToWindow()) {
                onViewAttachedToWindow(root);
            }
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            v.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            v.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            enforceInRoot(root, false);
            return true;
        }
    }

    private static final class WrapperEnforcer implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup wrapper;

        WrapperEnforcer(ViewGroup wrapper) {
            this.wrapper = wrapper;
            if (wrapper.isAttachedToWindow()) {
                onViewAttachedToWindow(wrapper);
            }
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            v.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            v.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            applyShortsPositioning(wrapper, false);
            return true;
        }
    }

    private static void disableAncestorClipping(View view, int maxLevels) {
        if (view instanceof ViewGroup self) {
            if (self.getClipChildren()) self.setClipChildren(false);
            if (self.getClipToPadding()) self.setClipToPadding(false);
        }
        ViewParent parent = view.getParent();
        for (int i = 0; i < maxLevels && parent instanceof ViewGroup vg; i++) {
            if (vg.getClipChildren()) vg.setClipChildren(false);
            if (vg.getClipToPadding()) vg.setClipToPadding(false);
            parent = vg.getParent();
        }
    }

    private static int getStatusBarHeight(Context context, DisplayMetrics dm) {
        int resId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) {
            return context.getResources().getDimensionPixelSize(resId);
        }
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, dm));
    }

    private static String safeResName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "NO_ID";
        try {
            return v.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return String.valueOf(id);
        }
    }

    /** Always returns false so YouTube draws its native default seekbar. */
    public static boolean drawCustomSeekbar(View seekbarView, Canvas canvas) {
        return false;
    }

    private static void initIds(Context context) {
        String pkg = context.getPackageName();
        if (reelTimeBarId == 0) {
            reelTimeBarId = context.getResources().getIdentifier("reel_time_bar", "id", pkg);
        }
        if (timeBarRefId == 0) {
            timeBarRefId = context.getResources().getIdentifier("time_bar_reference_view", "id", pkg);
        }
        if (overlayContainerId == 0) {
            overlayContainerId = context.getResources().getIdentifier("reel_player_overlay_container", "id", pkg);
        }
        if (pageContainerId == 0) {
            pageContainerId = context.getResources().getIdentifier("reel_player_page_container", "id", pkg);
        }
    }
}
