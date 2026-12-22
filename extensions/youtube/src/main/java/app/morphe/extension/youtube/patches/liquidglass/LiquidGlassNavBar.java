/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.youtube.patches.MinimalMiniplayerPatch;
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Draws the glass navigation bar and the glass miniplayer ({@link GlassCapsuleDrawable}) as liquid glass:
 * - The navigation bar, with an optional detached round search button
 * - Hold and drag across the tabs with a lifted magnifying lens that extends past the capsule
 * - The minimal miniplayer, over the feed and over the video
 */
@SuppressWarnings("unused")
public final class LiquidGlassNavBar {

    private static final float INDICATOR_INSET_DP = 4f;
    private static final float INDICATOR_MAX_WIDTH_DP = 96f;
    private static final float SEARCH_GAP_DP = 9f;
    private static final float OUTER_MARGIN_DP = 12f;
    private static final long HOLD_ACTIVATE_MS = 180L;
    private static final long BACKDROP_MIN_INTERVAL_MS = 16L;
    private static final long MINIMIZE_SETTLE_MS = 380L;
    private static final int[] TAB_REFRESH_DELAYS_MS = {0, 60, 140, 260, 450, 750, 1200};

    private static final class GlassState {
        final WeakReference<View> viewRef;
        final boolean isNavbar;
        final boolean isMiniplayer;
        final LiquidGlassEngine.Surface surface;
        final LiquidGlassEngine.Surface searchSurface;
        boolean listenerAttached;
        ViewTreeObserver.OnScrollChangedListener scrollListener;
        ViewTreeObserver.OnPreDrawListener preDrawListener;
        View.OnAttachStateChangeListener attachListener;
        WeakReference<ViewTreeObserver> observedVtoRef = new WeakReference<>(null);
        int lastSourceScrollHash;
        int lastBarWinX = Integer.MIN_VALUE;
        int lastBarWinY = Integer.MIN_VALUE;

        // Shared backdrop RenderNode recorded once per update and shared by main capsule,
        // detached Search circle, and the lifted drag lens.
        Object sharedBackdropNode; // RenderNode on API 33+
        int sharedLeft;
        int sharedTop;
        int sharedW;
        int sharedH;
        int sharedSourceWinX = Integer.MIN_VALUE;
        int sharedSourceWinY = Integer.MIN_VALUE;
        int sharedHostWinX = Integer.MIN_VALUE;
        int sharedHostWinY = Integer.MIN_VALUE;
        int sharedSourceId;
        int sharedPageBg;
        boolean hasSharedBackdrop;
        boolean backdropDirty = true;
        long lastBackdropRecordMs;

        // Damped spring physics for the sliding Liquid Glass bubble indicator.
        float indLeft = Float.NaN;
        float indRight = Float.NaN;
        float indVelLeft;
        float indVelRight;
        float indStretch;
        long lastSpringTimeMs;

        // Detached circular Search button geometry (in pivotBar coordinates).
        final RectF lastMainCapsule = new RectF();
        final RectF lastSearchCircle = new RectF();
        boolean hasDetachedSearch;
        boolean searchPressed;
        float searchPressScale = 1f;
        boolean lastIsDark;
        float lastCornerFraction = 0.5f;
        float lastRimScale = 1f;
        WeakReference<View> observedSourceRef = new WeakReference<>(null);
        ViewTreeObserver.OnDrawListener sourceDrawListener;
        WeakReference<ViewTreeObserver> observedSourceVtoRef = new WeakReference<>(null);

        GlassState(View view, boolean isNavbar, boolean isMiniplayer) {
            this.viewRef = new WeakReference<>(view);
            this.isNavbar = isNavbar;
            this.isMiniplayer = isMiniplayer;
            this.surface = new LiquidGlassEngine.Surface(isMiniplayer ? "lg_miniplayer" : "lg_navbar");
            this.searchSurface = isNavbar ? new LiquidGlassEngine.Surface("lg_search_circle") : null;
        }
    }

    private static final Map<Object, GlassState> STATES = new WeakHashMap<>();
    private static WeakReference<View> blurSourceRef = new WeakReference<>(null);
    private static WeakReference<View> activeBarRef = new WeakReference<>(null);
    private static WeakReference<View> activeMiniRef = new WeakReference<>(null);
    private static WeakReference<GlassState> activeBarStateRef = new WeakReference<>(null);
    private static boolean recordingOwnBackdrop;
    private static volatile boolean navbarShaderFailed;
    private static boolean playerListenerRegistered;
    private static volatile long lastWatchTransitionMs;

    // Hold and drag state, with a lifted magnifying lens.
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static boolean touchActive;
    private static boolean touchInSearch;
    private static boolean draggingLens;
    private static boolean sentCancelToBar;
    private static float touchDownX;
    private static float touchDownY;
    private static float lastTouchX;
    private static float lastTouchY;
    private static float lensFingerX;
    private static float lensCurrentX;
    private static float lensLiftProgress; // 0 = seated, 1 = lifted above/below capsule
    private static boolean lensDismissing;
    private static int hoveredTabIndex = -1;
    private static final List<View> dragTabs = new ArrayList<>();
    private static WeakReference<View> lensOverlayRootRef = new WeakReference<>(null);
    private static FloatingLensOverlay lensOverlay;
    private static long lensLastFrameMs;
    @Nullable
    private static MotionEvent pendingRecycleCancel;

    private static final Runnable RECYCLE_CANCEL_RUNNABLE = () -> {
        MotionEvent ev = pendingRecycleCancel;
        pendingRecycleCancel = null;
        if (ev != null) {
            ev.recycle();
        }
    };

    private static final Runnable HOLD_RUNNABLE = () -> {
        View bar = activeBarRef.get();
        GlassState state = activeBarStateRef.get();
        if (touchActive && !touchInSearch && !draggingLens && LiquidGlassSettings.holdDragTabs
                && bar != null && state != null && bar.isAttachedToWindow() && bar.isShown()
                && state.lastMainCapsule.contains(lastTouchX, lastTouchY)) {
            startDragLens(bar, state, lastTouchX);
        }
    };

    private static final RectF SCRATCH_CAPSULE = new RectF();
    private static final RectF SCRATCH_MAIN = new RectF();
    private static final RectF SCRATCH_SEARCH = new RectF();
    private static final RectF SCRATCH_INDICATOR = new RectF();
    private static final RectF SCRATCH_LABEL = new RectF();
    private static final RectF SCRATCH_RECT = new RectF();
    private static final Path CLIP_PATH = new Path();
    private static final int[] BAR_LOC = new int[2];
    private static final int[] SRC_LOC = new int[2];
    private static final int[] SCREEN_LOC = new int[2];
    private static final LiquidGlassEngine.Params PARAMS = new LiquidGlassEngine.Params();

    private static final Paint FB_SHADOW = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FB_FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FB_IND_SHADOW = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FB_IND_FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FB_IND_RIM = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint ICON_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        FB_SHADOW.setStyle(Paint.Style.FILL);
        FB_SHADOW.setColor(Color.BLACK);
        FB_FILL.setStyle(Paint.Style.FILL);
        FB_IND_SHADOW.setStyle(Paint.Style.FILL);
        FB_IND_SHADOW.setColor(Color.BLACK);
        FB_IND_FILL.setStyle(Paint.Style.FILL);
        FB_IND_RIM.setStyle(Paint.Style.STROKE);
        ICON_PAINT.setStyle(Paint.Style.STROKE);
        ICON_PAINT.setStrokeCap(Paint.Cap.ROUND);
        ICON_PAINT.setStrokeJoin(Paint.Join.ROUND);
    }

    private LiquidGlassNavBar() {
    }

    private static final Runnable TAB_REFRESH_RUNNABLE = () -> {
        View bar = activeBarRef.get();
        GlassState state = activeBarStateRef.get();
        if (bar != null && state != null && bar.isAttachedToWindow()) {
            state.lastSourceScrollHash = Integer.MIN_VALUE;
            state.backdropDirty = true;
            state.surface.invalidateOutput();
            if (state.searchSurface != null) {
                state.searchSurface.invalidateOutput();
            }
            bar.postInvalidateOnAnimation();
        }
    };

    private static final Runnable WATCH_SETTLE_REFRESH_RUNNABLE = () -> {
        View bar = activeBarRef.get();
        GlassState state = activeBarStateRef.get();
        if (bar != null && state != null && bar.isAttachedToWindow()
                && !isPlayerSliding(PlayerType.getCurrent())
                && !MinimalMiniplayerPatch.isMorphingOrSliding()) {
            state.lastSourceScrollHash = Integer.MIN_VALUE;
            state.backdropDirty = true;
            state.surface.invalidateOutput();
            if (state.searchSurface != null) {
                state.searchSurface.invalidateOutput();
            }
            bar.postInvalidateOnAnimation();
        }
    };

    public static void onAmbientLightUpdated() {
        Utils.runOnMainThreadNowOrLater(() -> {
            for (GlassState s : STATES.values()) {
                s.backdropDirty = true;
                View v = s.viewRef.get();
                if (v != null && v.isAttachedToWindow()) {
                    v.postInvalidateOnAnimation();
                }
            }
        });
    }

    public static void onBlurSourceSeen(View source) {
        if (source != null && blurSourceRef.get() != source) {
            blurSourceRef = new WeakReference<>(source);
            GlassState barState = activeBarStateRef.get();
            if (barState != null) {
                barState.backdropDirty = true;
            }
        }
    }

    /**
     * Returns true when Liquid Glass replaces YouTube's own blurred navigation bar background,
     * allowing {@code NavigationBarPatch.drawNavigationBarBlurSource} to skip its duplicate full-window capture.
     */
    public static boolean skipsAppBlurSource() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && LiquidGlassSettings.isNavbarActive()
                && !navbarShaderFailed;
    }

    /**
     * Marks the navbar backdrop dirty and schedules short settle refreshes after a tab switch
     * so the glass picks up the new tab content instead of a blank transition frame.
     */
    public static void onSelectedTabChanged() {
        if (!LiquidGlassSettings.isNavbarActive()) {
            return;
        }
        MAIN_HANDLER.removeCallbacks(TAB_REFRESH_RUNNABLE);
        GlassState activeState = activeBarStateRef.get();
        if (activeState != null) {
            activeState.sharedSourceId = 0;
            activeState.lastSourceScrollHash = Integer.MIN_VALUE;
            activeState.backdropDirty = true;
            activeState.surface.invalidateOutput();
            if (activeState.searchSurface != null) {
                activeState.searchSurface.invalidateOutput();
            }
        }
        for (int delayMs : TAB_REFRESH_DELAYS_MS) {
            if (delayMs == 0) {
                TAB_REFRESH_RUNNABLE.run();
            } else {
                MAIN_HANDLER.postDelayed(TAB_REFRESH_RUNNABLE, delayMs);
            }
        }
    }

    private static void ensurePlayerTypeListener() {
        if (playerListenerRegistered) {
            return;
        }
        playerListenerRegistered = true;
        PlayerType.getOnChange().addObserver(type -> {
            lastWatchTransitionMs = SystemClock.uptimeMillis();
            if (!isPlayerSliding(type)) {
                MAIN_HANDLER.removeCallbacks(WATCH_SETTLE_REFRESH_RUNNABLE);
                MAIN_HANDLER.postDelayed(WATCH_SETTLE_REFRESH_RUNNABLE, MINIMIZE_SETTLE_MS + 30L);
            }
        });
    }

    private static boolean isPlayerSliding(PlayerType type) {
        return type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED
                || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_FULLSCREEN_DISMISSED;
    }

    public static void invalidateActive() {
        for (GlassState s : STATES.values()) {
            s.backdropDirty = true;
            View v = s.viewRef.get();
            if (v != null) {
                // Reset translation if detached Search was toggled off.
                if (s.isNavbar && !LiquidGlassSettings.detachedSearch && v instanceof ViewGroup vg && vg.getChildCount() > 0) {
                    View tabs = vg.getChildAt(0);
                    tabs.setTranslationX(0f);
                    tabs.setScaleX(1f);
                    tabs.setScaleY(1f);
                }
                v.post(v::invalidate);
            }
        }
        View bar = activeBarRef.get();
        if (bar != null) bar.post(bar::invalidate);
        View mini = activeMiniRef.get();
        if (mini != null) mini.post(mini::invalidate);
    }

    /**
     * Hooked at index 0 of {@code PivotBar.dispatchTouchEvent(MotionEvent)}.
     *
     * <p>Return contract:
     * <ul>
     *   <li>{@code null}: event was fully handled - {@code dispatchTouchEvent} MUST return {@code true}
     *       so Android continues delivering {@code ACTION_MOVE} and {@code ACTION_UP} to this bar.</li>
     *   <li>{@code cancelCopy}: cancels the in-progress tab press inside YouTube once when hold-drag starts.</li>
     *   <li>{@code event}: untouched normal tab interaction.</li>
     * </ul>
     */
    @Nullable
    public static MotionEvent filterPivotBarTouch(View bar, MotionEvent event) {
        if (event == null) {
            return null;
        }
        GlassState state = activeBarStateRef.get();
        if (bar == null || state == null || bar != activeBarRef.get()
                || !bar.isShown() || !LiquidGlassSettings.isNavbarActive()) {
            return event;
        }

        try {
            bar.getLocationOnScreen(SCREEN_LOC);
            float lx = event.getRawX() - SCREEN_LOC[0];
            float ly = event.getRawY() - SCREEN_LOC[1];
            int action = event.getActionMasked();
            float density = bar.getResources().getDisplayMetrics().density;
            int touchSlop = ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();

            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                    dragTabs.clear();
                    hoveredTabIndex = -1;
                    touchActive = false;
                    touchInSearch = false;
                    draggingLens = false;
                    sentCancelToBar = false;

                    // 1) Detached circular Search button tap: return null so dispatchTouchEvent returns true.
                    if (state.hasDetachedSearch && LiquidGlassSettings.detachedSearch
                            && expandContains(state.lastSearchCircle, lx, ly, 6f * density)) {
                        touchActive = true;
                        touchInSearch = true;
                        state.searchPressed = true;
                        state.searchPressScale = 0.90f;
                        bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        bar.invalidate();
                        return null;
                    }

                    // 2) Main capsule press for hold & drag magnifying lens (keep returning event for normal clicks).
                    // Never hijack stationary long-presses on tabs that have Morphe long-press shortcuts
                    // (e.g., Account switcher on You tab, Settings button); horizontal drag still activates the lens.
                    if (LiquidGlassSettings.holdDragTabs && state.lastMainCapsule.contains(lx, ly)) {
                        touchActive = true;
                        touchDownX = lx;
                        touchDownY = ly;
                        lastTouchX = lx;
                        lastTouchY = ly;
                        lensFingerX = lx;
                        if (!NavigationBarPatch.hasTabLongPress(bar, event)) {
                            MAIN_HANDLER.postDelayed(HOLD_RUNNABLE, HOLD_ACTIVATE_MS);
                        }
                    }
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!touchActive) {
                        return event;
                    }
                    lastTouchX = lx;
                    lastTouchY = ly;
                    if (touchInSearch) {
                        boolean inside = expandContains(state.lastSearchCircle, lx, ly, 16f * density);
                        if (inside != state.searchPressed) {
                            state.searchPressed = inside;
                            state.searchPressScale = inside ? 0.90f : 1f;
                            bar.invalidate();
                        }
                        return null;
                    }
                    if (LiquidGlassSettings.holdDragTabs) {
                        float dx = Math.abs(lx - touchDownX);
                        float dy = Math.abs(ly - touchDownY);
                        if (!draggingLens) {
                            if (dy > touchSlop && dy >= dx) {
                                MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                                touchActive = false;
                                return event;
                            }
                            if (!state.lastMainCapsule.contains(lx, ly) && dy > touchSlop) {
                                MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                                touchActive = false;
                                return event;
                            }
                            if (dx > touchSlop && dx > dy * 0.9f) {
                                MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                                startDragLens(bar, state, lx);
                            }
                        }
                        if (draggingLens) {
                            lensFingerX = lx;
                            updateHoveredTab(bar, state, lx);
                            View overlayRoot = lensOverlayRootRef.get();
                            if (overlayRoot != null) {
                                overlayRoot.postInvalidateOnAnimation();
                            } else if (lensOverlay != null) {
                                lensOverlay.invalidateSelf();
                            }
                            if (!sentCancelToBar) {
                                sentCancelToBar = true;
                                return cancelCopy(event);
                            }
                            return null;
                        }
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                    if (touchInSearch) {
                        boolean trigger = state.searchPressed
                                || expandContains(state.lastSearchCircle, lx, ly, 16f * density);
                        state.searchPressed = false;
                        state.searchPressScale = 1f;
                        touchActive = false;
                        touchInSearch = false;
                        bar.invalidate();
                        if (trigger) {
                            NavigationBarPatch.openSearch(bar);
                        }
                        return null;
                    }
                    if (draggingLens) {
                        boolean validRelease = expandContains(state.lastMainCapsule, lx, ly, 40f * density);
                        View target = (validRelease && hoveredTabIndex >= 0 && hoveredTabIndex < dragTabs.size())
                                ? dragTabs.get(hoveredTabIndex) : null;
                        dismissDragLens();
                        dragTabs.clear();
                        hoveredTabIndex = -1;
                        touchActive = false;
                        draggingLens = false;
                        boolean alreadyCancelled = sentCancelToBar;
                        sentCancelToBar = false;
                        if (target != null && target.isAttachedToWindow() && target.isShown()) {
                            target.post(target::performClick);
                        }
                        return alreadyCancelled ? null : cancelCopy(event);
                    }
                    dragTabs.clear();
                    hoveredTabIndex = -1;
                    touchActive = false;
                    sentCancelToBar = false;
                }
                case MotionEvent.ACTION_CANCEL -> {
                    MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                    if (touchInSearch) {
                        state.searchPressed = false;
                        state.searchPressScale = 1f;
                        bar.invalidate();
                    }
                    if (draggingLens) {
                        dismissDragLens();
                    }
                    dragTabs.clear();
                    hoveredTabIndex = -1;
                    touchActive = false;
                    touchInSearch = false;
                    draggingLens = false;
                    sentCancelToBar = false;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "filterPivotBarTouch failure", ex);
        }
        return event;
    }

    private static MotionEvent cancelCopy(MotionEvent original) {
        MAIN_HANDLER.removeCallbacks(RECYCLE_CANCEL_RUNNABLE);
        if (pendingRecycleCancel != null) {
            pendingRecycleCancel.recycle();
            pendingRecycleCancel = null;
        }
        MotionEvent cancel = MotionEvent.obtain(original);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        pendingRecycleCancel = cancel;
        MAIN_HANDLER.post(RECYCLE_CANCEL_RUNNABLE);
        return cancel;
    }

    private static boolean expandContains(RectF r, float x, float y, float slop) {
        return !r.isEmpty()
                && x >= r.left - slop && x <= r.right + slop
                && y >= r.top - slop && y <= r.bottom + slop;
    }

    private static void startDragLens(View bar, GlassState state, float startX) {
        collectVisibleTabs(bar, dragTabs);
        if (dragTabs.isEmpty()) {
            return;
        }
        draggingLens = true;
        lensDismissing = false;
        lensFingerX = startX;
        lensCurrentX = startX;
        lensLiftProgress = 0.08f;
        lensLastFrameMs = SystemClock.uptimeMillis();
        hoveredTabIndex = -1;
        updateHoveredTab(bar, state, startX);

        View root = bar.getRootView();
        if (root != null) {
            if (lensOverlay == null || lensOverlayRootRef.get() != root) {
                removeLensOverlay();
                lensOverlay = new FloatingLensOverlay(bar, state);
                lensOverlayRootRef = new WeakReference<>(root);
                root.getOverlay().add(lensOverlay);
            } else {
                lensOverlay.attach(bar, state);
            }
            lensOverlay.invalidateSelf();
            root.invalidate();
        }
        bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private static final Runnable LENS_SAFETY_REMOVE = () -> {
        if (!draggingLens) {
            lensDismissing = false;
            lensLiftProgress = 0f;
            removeLensOverlay();
        }
    };

    private static void dismissDragLens() {
        lensDismissing = true;
        lensLastFrameMs = SystemClock.uptimeMillis();
        MAIN_HANDLER.removeCallbacks(LENS_SAFETY_REMOVE);
        MAIN_HANDLER.postDelayed(LENS_SAFETY_REMOVE, 280L);
        if (lensOverlay != null) {
            lensOverlay.invalidateSelf();
        }
        View root = lensOverlayRootRef.get();
        if (root != null) {
            root.invalidate();
            root.postInvalidateOnAnimation();
        }
    }

    private static void removeLensOverlay() {
        MAIN_HANDLER.removeCallbacks(LENS_SAFETY_REMOVE);
        View prevRoot = lensOverlayRootRef.get();
        if (prevRoot != null && lensOverlay != null) {
            prevRoot.getOverlay().remove(lensOverlay);
            prevRoot.invalidate();
        }
        lensOverlay = null;
        lensOverlayRootRef = new WeakReference<>(null);
        if (!draggingLens) {
            dragTabs.clear();
            hoveredTabIndex = -1;
        }
    }

    private static void collectVisibleTabs(View bar, List<View> out) {
        out.clear();
        if (!(bar instanceof ViewGroup bg) || bg.getChildCount() == 0) return;
        View first = bg.getChildAt(0);
        if (!(first instanceof ViewGroup tabs)) return;
        for (int i = 0, count = tabs.getChildCount(); i < count; i++) {
            View child = tabs.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && child.getWidth() > 0) {
                out.add(child);
            }
        }
    }

    private static void updateHoveredTab(View bar, GlassState state, float localX) {
        if (dragTabs.isEmpty()) return;
        int bestIdx = 0;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < dragTabs.size(); i++) {
            View tab = dragTabs.get(i);
            float tabLeft = getLeftIn(tab, bar);
            if (Float.isNaN(tabLeft)) continue;
            float scaleX = tab.getParent() instanceof View pv ? pv.getScaleX() : 1f;
            float cx = tabLeft + tab.getWidth() * scaleX * 0.5f;
            float d = Math.abs(localX - cx);
            if (d < bestDist) {
                bestDist = d;
                bestIdx = i;
            }
        }
        if (bestIdx != hoveredTabIndex) {
            hoveredTabIndex = bestIdx;
            bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /**
     * Draws the capsule of the glass navigation bar or of the glass miniplayer.
     *
     * @return If the capsule was drawn. If not, the glass is drawn as usual.
     */
    public static boolean drawCapsule(GlassCapsuleDrawable drawable, GlassCapsuleDrawable.Host host,
                                      Canvas canvas, boolean isNavbar) {
        if (isNavbar ? !LiquidGlassSettings.isNavbarActive() : !LiquidGlassSettings.isMiniplayerActive()) {
            return false;
        }
        if (recordingOwnBackdrop) {
            return true;
        }

        try {
            View hostView = drawable.getView();
            Context context = hostView.getContext();
            GlassState state = getOrCreateState(drawable, hostView, isNavbar);
            if (state.isNavbar) {
                activeBarRef = new WeakReference<>(hostView);
                activeBarStateRef = new WeakReference<>(state);
                ensurePlayerTypeListener();
            } else {
                activeMiniRef = new WeakReference<>(hostView);
            }
            ensureViewObservers(hostView, state);

            Rect bounds = drawable.getBounds();
            if (bounds.isEmpty()) {
                return false;
            }
            host.getCapsule(bounds, SCRATCH_CAPSULE);
            if (SCRATCH_CAPSULE.width() <= 0f || SCRATCH_CAPSULE.height() <= 0f) {
                return true;
            }

            final float radius = LiquidGlassEngine.clamp(
                    host.getCornerRadius(SCRATCH_CAPSULE),
                    0f,
                    Math.min(SCRATCH_CAPSULE.width(), SCRATCH_CAPSULE.height()) * 0.5f
            );
            state.lastCornerFraction = LiquidGlassEngine.clamp(
                    radius / Math.max(1f, SCRATCH_CAPSULE.height()), 0.28f, 0.50f);
            // Read live player state directly so a stale drawable style cannot paint a black bar
            // when minimizing the miniplayer or switching away from Shorts.
            final boolean overDarkPlayer = host.isOverDarkPlayer();
            final boolean overVideo = host.isOverVideo();
            final boolean isDark = overDarkPlayer || overVideo || drawable.isDarkStyle() || Utils.isDarkModeEnabled();
            state.lastIsDark = isDark;

            if (overDarkPlayer && !overVideo) {
                int barColor = drawable.getDarkPlayerBarColor();
                host.drawDarkPlayerBar(canvas, bounds, barColor != 0 ? barColor : Color.BLACK);
            }

            final DisplayMetrics dm = hostView.getResources().getDisplayMetrics();
            final float density = dm.density;

            // Compute navigation bar layout: [mainCapsule] [gap] [searchCircle].
            SCRATCH_MAIN.set(SCRATCH_CAPSULE);
            state.hasDetachedSearch = false;
            if (state.isNavbar && LiquidGlassSettings.detachedSearch && !overDarkPlayer) {
                float circleSize = SCRATCH_CAPSULE.height();
                float gap = SEARCH_GAP_DP * density;
                float outer = OUTER_MARGIN_DP * density;
                float availW = bounds.width() - 2f * outer;
                if (availW >= circleSize + gap + 120f * density) {
                    float mainW = Math.min(SCRATCH_CAPSULE.width(), availW - gap - circleSize);
                    float totalW = mainW + gap + circleSize;
                    float mainLeft = bounds.left + (bounds.width() - totalW) * 0.5f;
                    SCRATCH_MAIN.set(mainLeft, SCRATCH_CAPSULE.top, mainLeft + mainW, SCRATCH_CAPSULE.bottom);
                    SCRATCH_SEARCH.set(SCRATCH_MAIN.right + gap, SCRATCH_CAPSULE.top,
                            SCRATCH_MAIN.right + gap + circleSize, SCRATCH_CAPSULE.bottom);
                    state.lastSearchCircle.set(SCRATCH_SEARCH);
                    state.hasDetachedSearch = true;
                    alignTabsInsideCapsule(hostView, SCRATCH_MAIN);
                } else {
                    resetTabsAlignment(hostView);
                    state.lastSearchCircle.setEmpty();
                    state.searchPressed = false;
                    state.searchPressScale = 1f;
                }
            } else if (state.isNavbar) {
                resetTabsAlignment(hostView);
                state.lastSearchCircle.setEmpty();
                state.searchPressed = false;
                state.searchPressScale = 1f;
            }
            state.lastMainCapsule.set(SCRATCH_MAIN);

            final boolean hasIndicator = state.isNavbar && computeSpringIndicator(
                    host, state, hostView, SCRATCH_MAIN, density);
            final float indRadius = hasIndicator
                    ? getIndicatorRadius(radius, SCRATCH_INDICATOR.height(), density)
                    : 0f;

            final int customTint = drawable.getTintColor();
            final float rimScale = Math.max(0f, drawable.getRimScale());
            state.lastRimScale = rimScale;
            final float opacityScale = Math.max(0f, drawable.getOpacityScale());
            final Drawable appBackground = drawable.getAppBackground();

            // Type 2 miniplayer sits directly over playing video surface.
            if (state.isMiniplayer && overVideo) {
                float glossScale = LiquidGlassSettings.glossPercent / 100f;
                FB_FILL.setColor(LiquidGlassEngine.withAlpha(0xFF0A0E14, 0.30f));
                canvas.drawRoundRect(SCRATCH_MAIN, radius, radius, FB_FILL);
                LiquidGlassEngine.drawGlassOverlayFinish(
                        canvas, SCRATCH_MAIN, radius, radius, true, false,
                        glossScale, rimScale, 1f, density
                );
                return true;
            }

            final boolean canUseShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && canvas.isHardwareAccelerated()
                    && !GlassBackdrop.isRecording();

            View source = (canUseShader && !overDarkPlayer) ? resolveBackdropSource(hostView) : null;
            boolean backdropChanged = false;
            if (canUseShader) {
                backdropChanged = ensureSharedBackdrop(
                        state, hostView, source, overDarkPlayer ? null : appBackground,
                        SCRATCH_MAIN, state.hasDetachedSearch ? SCRATCH_SEARCH : null,
                        overDarkPlayer, density
                );
            }
            boolean drawnByShader = false;
            if (canUseShader) {
                drawnByShader = renderShapeWithEngine(
                        state.surface, canvas, hostView, source, overDarkPlayer ? null : appBackground,
                        SCRATCH_MAIN, radius, hasIndicator ? SCRATCH_INDICATOR : null, indRadius,
                        isDark, overDarkPlayer, customTint, opacityScale, rimScale,
                        density, context, state, backdropChanged
                );
                if (state.isNavbar) {
                    navbarShaderFailed = state.surface.isFailed();
                }
            }

            if (!drawnByShader) {
                drawFallbackGlass(
                        canvas, SCRATCH_MAIN, radius,
                        overDarkPlayer ? null : appBackground,
                        hasIndicator ? SCRATCH_INDICATOR : null, indRadius,
                        isDark, overDarkPlayer, customTint, opacityScale, rimScale, density
                );
            }

            // Draw the detached circular Search Liquid Glass button, reusing the exact same shared backdrop.
            if (state.hasDetachedSearch) {
                drawDetachedSearchCircle(
                        canvas, hostView, source, appBackground, SCRATCH_SEARCH,
                        isDark, customTint, opacityScale, rimScale, density, context, state, backdropChanged
                );
            }

            if (hasIndicator && (state.indStretch > 0.002f || !isSpringSettled(state))) {
                hostView.postInvalidateOnAnimation();
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "drawCapsule failure", ex);
            return false;
        }
    }

    private static void alignTabsInsideCapsule(View hostView, RectF mainCapsule) {
        if (!(hostView instanceof ViewGroup bg) || bg.getChildCount() == 0) return;
        View tabs = bg.getChildAt(0);
        int tw = tabs.getWidth();
        if (tw <= 0) return;
        float scale = 1f;
        if (tw > mainCapsule.width()) {
            scale = LiquidGlassEngine.clamp(mainCapsule.width() / tw, 0.78f, 1f);
        }
        float targetCenterX = mainCapsule.centerX();
        float naturalCenterX = tabs.getLeft() + tw * 0.5f;
        float targetTx = targetCenterX - naturalCenterX;
        if (Math.abs(tabs.getScaleX() - scale) > 0.005f) {
            tabs.setPivotX(tw * 0.5f);
            tabs.setPivotY(tabs.getHeight() * 0.5f);
            tabs.setScaleX(scale);
            tabs.setScaleY(Math.max(0.88f, scale));
        }
        if (Math.abs(tabs.getTranslationX() - targetTx) > 0.5f) {
            tabs.setTranslationX(targetTx);
        }
    }

    private static void resetTabsAlignment(View hostView) {
        if (!(hostView instanceof ViewGroup bg) || bg.getChildCount() == 0) return;
        View tabs = bg.getChildAt(0);
        if (tabs.getTranslationX() != 0f) tabs.setTranslationX(0f);
        if (tabs.getScaleX() != 1f) tabs.setScaleX(1f);
        if (tabs.getScaleY() != 1f) tabs.setScaleY(1f);
    }

    private static boolean ensureSharedBackdrop(
            GlassState state,
            View hostView,
            @Nullable View source,
            @Nullable Drawable appBackground,
            RectF mainCapsule,
            @Nullable RectF searchCircle,
            boolean overDarkPlayer,
            float density
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || overDarkPlayer
                || (source == null && appBackground == null)) {
            return false;
        }
        final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
        final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
        final float frostPx = LiquidGlassSettings.blurDp * density;
        final float shiftPx = (refractionScale <= 0.001f ? 0f : (4f + 16f * refractionScale)) * density;
        final float dispPx = 3.4f * dispersionScale * density;
        final float shadowBlurPx = (state.isMiniplayer ? 7f : 11f) * density;
        final float shadowOffsetY = (state.isMiniplayer ? 2f : 3f) * density;
        final int pad = (int) Math.ceil(Math.max(
                shiftPx + dispPx + frostPx + 4f * density,
                shadowBlurPx + shadowOffsetY + 4f * density
        ));

        float unionLeft = mainCapsule.left;
        float unionTop = mainCapsule.top;
        float unionRight = mainCapsule.right;
        float unionBottom = mainCapsule.bottom;
        if (searchCircle != null && !searchCircle.isEmpty()) {
            unionLeft = Math.min(unionLeft, searchCircle.left);
            unionTop = Math.min(unionTop, searchCircle.top);
            unionRight = Math.max(unionRight, searchCircle.right);
            unionBottom = Math.max(unionBottom, searchCircle.bottom);
        }
        final int left = (int) Math.floor(unionLeft) - pad;
        final int top = (int) Math.floor(unionTop) - pad;
        final int w = Math.max(1, (int) Math.ceil(unionRight) + pad - left);
        final int h = Math.max(1, (int) Math.ceil(unionBottom) + pad - top);

        long now = SystemClock.uptimeMillis();
        // Keep the existing clean feed backdrop while the watch player or miniplayer transition is
        // sliding/settling across the navbar so the dark transition scrim never turns the navbar black.
        PlayerType curType = PlayerType.getCurrent();
        boolean watchOverlayActive = isPlayerSliding(curType)
                || curType == PlayerType.WATCH_WHILE_MAXIMIZED
                || curType == PlayerType.WATCH_WHILE_FULLSCREEN
                || MinimalMiniplayerPatch.isMorphingOrSliding()
                || (now - lastWatchTransitionMs < MINIMIZE_SETTLE_MS);
        if (state.isNavbar && state.hasSharedBackdrop && state.sharedBackdropNode != null && watchOverlayActive) {
            return false;
        }

        hostView.getLocationInWindow(BAR_LOC);
        if (source != null) {
            source.getLocationInWindow(SRC_LOC);
        } else {
            SRC_LOC[0] = 0;
            SRC_LOC[1] = 0;
        }
        final int sourceId = System.identityHashCode(source != null ? source : appBackground);
        final int pageBg = LiquidGlassEngine.resolvePageBackground();
        final boolean boundsChanged = left != state.sharedLeft || top != state.sharedTop
                || w != state.sharedW || h != state.sharedH;
        final boolean moved = BAR_LOC[0] != state.sharedHostWinX || BAR_LOC[1] != state.sharedHostWinY
                || SRC_LOC[0] != state.sharedSourceWinX || SRC_LOC[1] != state.sharedSourceWinY;
        final boolean sourceChanged = sourceId != state.sharedSourceId || pageBg != state.sharedPageBg;

        boolean needsRecord = !state.hasSharedBackdrop || state.sharedBackdropNode == null
                || boundsChanged || moved || sourceChanged
                || (state.backdropDirty && now - state.lastBackdropRecordMs >= BACKDROP_MIN_INTERVAL_MS);
        if (!needsRecord) {
            return false;
        }

        if (state.isNavbar && source != null) {
            observeSource(hostView, state, source);
        }

        RenderNode node = (RenderNode) state.sharedBackdropNode;
        if (node == null) {
            node = new RenderNode(state.isMiniplayer ? "lg_mini_backdrop" : "lg_nav_backdrop");
            node.setClipToBounds(true);
            state.sharedBackdropNode = node;
        }
        node.setPosition(0, 0, w, h);
        RecordingCanvas rec = node.beginRecording(w, h);
        boolean ok = false;
        recordingOwnBackdrop = true;
        try {
            rec.drawColor(pageBg);
            if (source != null) {
                rec.translate(SRC_LOC[0] - BAR_LOC[0] - left, SRC_LOC[1] - BAR_LOC[1] - top);
                View excluded = resolveExcludedBranch(hostView, source);
                View excludedWatch = state.isNavbar ? resolveExcludedWatchBranch(hostView, source) : null;
                GlassBackdrop.drawWithoutSurfaceViews(rec, source, excluded, excludedWatch);
                ok = true;
            } else if (appBackground != null) {
                rec.translate(-left, -top);
                appBackground.draw(rec);
                ok = true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Shared liquid glass backdrop record failed", ex);
            ok = false;
        } finally {
            recordingOwnBackdrop = false;
            node.endRecording();
        }
        state.sharedLeft = left;
        state.sharedTop = top;
        state.sharedW = w;
        state.sharedH = h;
        state.sharedHostWinX = BAR_LOC[0];
        state.sharedHostWinY = BAR_LOC[1];
        state.sharedSourceWinX = SRC_LOC[0];
        state.sharedSourceWinY = SRC_LOC[1];
        state.sharedSourceId = sourceId;
        state.sharedPageBg = pageBg;
        state.hasSharedBackdrop = ok;
        state.backdropDirty = false;
        state.lastBackdropRecordMs = now;
        return true;
    }

    private static void drawDetachedSearchCircle(
            Canvas canvas,
            View hostView,
            View source,
            Drawable appBackground,
            RectF circle,
            boolean isDark,
            int customTint,
            float opacityScale,
            float rimScale,
            float density,
            Context context,
            GlassState state,
            boolean backdropChanged
    ) {
        float scale = state.searchPressScale;
        int save = canvas.save();
        if (scale != 1f) {
            canvas.scale(scale, scale, circle.centerX(), circle.centerY());
        }
        float r = circle.height() * 0.5f;
        boolean ok = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && canvas.isHardwareAccelerated() && state.searchSurface != null) {
            ok = renderShapeWithEngine(
                    state.searchSurface, canvas, hostView, source, appBackground,
                    circle, r, null, 0f, isDark, false, customTint, opacityScale,
                    rimScale, density, context, state, backdropChanged
            );
        }
        if (!ok) {
            drawFallbackGlass(canvas, circle, r, appBackground, null, 0f,
                    isDark, false, customTint, opacityScale, rimScale, density);
        }

        // Crisp vector magnifying glass icon.
        float cx = circle.centerX();
        float cy = circle.centerY();
        float glassR = Math.min(circle.width(), circle.height()) * 0.165f;
        ICON_PAINT.setColor(isDark ? 0xFFFFFFFF : 0xFF0F172A);
        ICON_PAINT.setStrokeWidth(2.25f * density);
        float ocx = cx - glassR * 0.22f;
        float ocy = cy - glassR * 0.22f;
        canvas.drawCircle(ocx, ocy, glassR, ICON_PAINT);
        float startX = ocx + glassR * 0.72f;
        float startY = ocy + glassR * 0.72f;
        canvas.drawLine(startX, startY, startX + glassR * 0.78f, startY + glassR * 0.78f, ICON_PAINT);
        canvas.restoreToCount(save);
    }

    private static boolean renderShapeWithEngine(
            LiquidGlassEngine.Surface surface,
            Canvas canvas,
            View hostView,
            View source,
            Drawable appBackground,
            RectF shape,
            float radius,
            RectF indicator,
            float indRadius,
            boolean isDark,
            boolean overDarkPlayer,
            int customTint,
            float opacityScale,
            float rimScale,
            float density,
            Context context,
            GlassState state,
            boolean backdropChanged
    ) {
        final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
        final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
        final float glossScale = LiquidGlassSettings.glossPercent / 100f;
        final float vibrance = LiquidGlassSettings.vibrancePercent / 100f;
        final float frostPx = LiquidGlassSettings.blurDp * density;
        final float shiftPx = (refractionScale <= 0.001f ? 0f : (4f + 16f * refractionScale)) * density;
        final float bandPx = Math.min(shape.height() * 0.48f, (16f + 10f * refractionScale) * density);
        final float dispPx = 3.4f * dispersionScale * density;
        final float shadowBlurPx = (state.isMiniplayer ? 7f : 11f) * density;
        final float shadowOffsetY = (state.isMiniplayer ? 2f : 3f) * density;

        final int pad = (int) Math.ceil(Math.max(
                shiftPx + dispPx + frostPx + 4f * density,
                shadowBlurPx + shadowOffsetY + 4f * density
        ));
        final int nodeLeft = (int) Math.floor(shape.left) - pad;
        final int nodeTop = (int) Math.floor(shape.top) - pad;
        final int nodeW = Math.max(1, (int) Math.ceil(shape.right) + pad - nodeLeft);
        final int nodeH = Math.max(1, (int) Math.ceil(shape.bottom) + pad - nodeTop);

        int tintInt = customTint != 0
                ? customTint
                : (overDarkPlayer ? 0xFF0A0D12 : (isDark ? 0xFF161B24 : 0xFFF7FAFF));
        float baseTint = LiquidGlassSettings.tintOpacityPercent / 100f;
        float opFactor = opacityScale <= 0f ? 0.35f : LiquidGlassEngine.clamp(0.65f + opacityScale * 0.45f, 0.35f, 1.85f);
        float finalTintAlpha = overDarkPlayer
                ? LiquidGlassEngine.clamp(0.36f * opFactor, 0.20f, 0.65f)
                : LiquidGlassEngine.clamp(baseTint * opFactor, 0.04f, 0.78f);

        PARAMS.topRadius = radius;
        PARAMS.bottomRadius = radius;
        PARAMS.dockedBottom = false;
        PARAMS.isDark = isDark;
        PARAMS.overDarkOverlay = overDarkPlayer;
        PARAMS.badgeMode = false;
        PARAMS.tintColor = tintInt;
        PARAMS.tintAlpha = finalTintAlpha;
        PARAMS.refractionScale = refractionScale;
        PARAMS.dispersionScale = dispersionScale;
        PARAMS.frostPx = frostPx;
        PARAMS.glossScale = glossScale;
        PARAMS.rimScale = rimScale;
        PARAMS.vibrance = vibrance;
        PARAMS.shiftPx = shiftPx;
        PARAMS.bandPx = bandPx;
        PARAMS.dispPx = dispPx;
        PARAMS.shadowAlpha = state.isMiniplayer ? (isDark ? 0.12f : 0.06f) : (isDark ? 0.22f : 0.10f);
        PARAMS.shadowBlurPx = shadowBlurPx;
        PARAMS.shadowOffsetY = shadowOffsetY;
        PARAMS.dimAmount = 0f;
        PARAMS.alphaMul = 1f;
        PARAMS.indicator = indicator;
        PARAMS.indRadius = indRadius;
        PARAMS.indZoom = LiquidGlassSettings.bubbleZoom;
        PARAMS.stretchHint = state.indStretch;
        if (state.isNavbar && touchActive && !draggingLens && shape.contains(lastTouchX, lastTouchY)) {
            PARAMS.touchX = lastTouchX;
            PARAMS.touchY = lastTouchY;
            PARAMS.touchGlow = 0.85f;
        } else {
            PARAMS.touchX = 0f;
            PARAMS.touchY = 0f;
            PARAMS.touchGlow = 0f;
        }

        boolean hasBackdrop = !overDarkPlayer && state.hasSharedBackdrop && state.sharedBackdropNode != null;
        return surface.renderShared(
                canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                hasBackdrop ? state.sharedBackdropNode : null,
                state.sharedLeft - nodeLeft, state.sharedTop - nodeTop,
                1f, 1f, hasBackdrop, backdropChanged
        );
    }

    /**
     * Lifted floating magnifying squircle lens overlay drawn onto {@code rootView.getOverlay()}
     * so it breaks freely above and below the capsule while dragging across tabs.
     */
    private static final class FloatingLensOverlay extends Drawable {
        private WeakReference<View> barRef;
        private WeakReference<GlassState> stateRef;
        private final LiquidGlassEngine.Surface lensSurface = new LiquidGlassEngine.Surface("lg_drag_lens");
        private final LiquidGlassEngine.Params lp = new LiquidGlassEngine.Params();
        private final RectF lensRect = new RectF();
        private final int[] rootLoc = new int[2];
        private final int[] barLoc = new int[2];
        private final int[] srcLoc = new int[2];
        private final Paint capGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        FloatingLensOverlay(View bar, GlassState state) {
            this.barRef = new WeakReference<>(bar);
            this.stateRef = new WeakReference<>(state);
        }

        void attach(View bar, GlassState state) {
            this.barRef = new WeakReference<>(bar);
            this.stateRef = new WeakReference<>(state);
        }

        @Override
        public void draw(Canvas canvas) {
            try {
                drawLens(canvas);
            } catch (Exception ex) {
                Logger.printException(() -> "FloatingLensOverlay draw failure", ex);
            }
        }

        private void drawLens(Canvas canvas) {
            View bar = barRef.get();
            GlassState state = stateRef.get();
            if (bar == null || state == null || !bar.isAttachedToWindow() || (!draggingLens && !lensDismissing)) {
                MAIN_HANDLER.post(LiquidGlassNavBar::removeLensOverlay);
                return;
            }
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, Math.max(0.001f, (now - lensLastFrameMs) / 1000f));
            lensLastFrameMs = now;

            if (lensDismissing) {
                lensLiftProgress -= dt * 6.5f;
                if (lensLiftProgress <= 0f) {
                    lensLiftProgress = 0f;
                    lensDismissing = false;
                    MAIN_HANDLER.post(LiquidGlassNavBar::removeLensOverlay);
                    return;
                }
            } else {
                lensLiftProgress = Math.min(1f, lensLiftProgress + dt * 7.5f);
            }

            // Smooth magnetic tracking toward finger X.
            lensCurrentX += (lensFingerX - lensCurrentX) * Math.min(1f, dt * 22f);

            float density = bar.getResources().getDisplayMetrics().density;
            View root = bar.getRootView();
            root.getLocationInWindow(rootLoc);
            bar.getLocationInWindow(barLoc);
            float barOffX = barLoc[0] - rootLoc[0];
            float barOffY = barLoc[1] - rootLoc[1];

            RectF main = state.lastMainCapsule;
            if (main.isEmpty()) return;

            float baseW = Math.min(main.width() * 0.42f, 108f * density);
            float baseH = main.height();
            float lift = easeOutBack(lensLiftProgress);
            float lensW = baseW * (0.86f + 0.24f * lift);
            float lensH = baseH * (0.90f + 0.48f * lift); // breaks ~12-16dp above & below capsule.

            float cx = barOffX + LiquidGlassEngine.clamp(
                    lensCurrentX, main.left + lensW * 0.38f, main.right - lensW * 0.38f);
            float cy = barOffY + main.centerY();
            lensRect.set(cx - lensW * 0.5f, cy - lensH * 0.5f, cx + lensW * 0.5f, cy + lensH * 0.5f);
            float cornerFrac = LiquidGlassEngine.clamp(state.lastCornerFraction, 0.30f, 0.50f);
            float radius = lensH * cornerFrac;

            boolean isDark = state.lastIsDark;
            float alpha = LiquidGlassEngine.clamp(lensLiftProgress * 1.15f, 0f, 1f);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated()) {
                float shiftPx = 22f * density;
                float dispPx = 3.8f * density;
                float frostPx = 0.8f * density;
                int pad = (int) Math.ceil(shiftPx + dispPx + 14f * density);
                int nl = (int) Math.floor(lensRect.left) - pad;
                int nt = (int) Math.floor(lensRect.top) - pad;
                int nw = (int) Math.ceil(lensRect.right) + pad - nl;
                int nh = (int) Math.ceil(lensRect.bottom) + pad - nt;

                lp.topRadius = radius;
                lp.bottomRadius = radius;
                lp.dockedBottom = false;
                lp.isDark = isDark;
                lp.badgeMode = false;
                lp.tintColor = isDark ? 0xFF0A0D12 : 0xFFFDFEFF;
                lp.tintAlpha = isDark ? 0.14f : 0.12f;
                lp.frostPx = frostPx;
                lp.glossScale = 1.0f;
                lp.rimScale = state.lastRimScale <= 0.01f ? 0f : 1.15f;
                lp.vibrance = 1.45f;
                lp.shiftPx = shiftPx;
                lp.bandPx = lensH * 0.42f;
                lp.dispPx = dispPx;
                lp.shadowAlpha = isDark ? 0.38f : 0.22f;
                lp.shadowBlurPx = 14f * density;
                lp.shadowOffsetY = 4f * density;
                lp.dimAmount = 0f;
                lp.alphaMul = alpha;
                lp.indicator = null;

                // Reuse the cached navbar backdrop node instead of re-recording the full YouTube tree on every drag frame.
                RenderNode cachedBackdrop = state.hasSharedBackdrop ? (RenderNode) state.sharedBackdropNode : null;
                int pageBg = LiquidGlassEngine.resolvePageBackground();
                lensSurface.render(canvas, lensRect, nl, nt, nw, nh, density, lp, rec -> {
                    recordingOwnBackdrop = true;
                    try {
                        rec.drawColor(pageBg);
                        if (cachedBackdrop != null && cachedBackdrop.hasDisplayList()) {
                            int saveSrc = rec.save();
                            rec.translate(barOffX + state.sharedLeft - nl, barOffY + state.sharedTop - nt);
                            rec.drawRenderNode(cachedBackdrop);
                            rec.restoreToCount(saveSrc);
                        } else {
                            View src = resolveBackdropSource(bar);
                            if (src != null) {
                                int saveSrc = rec.save();
                                src.getLocationInWindow(srcLoc);
                                rec.translate(srcLoc[0] - rootLoc[0] - nl, srcLoc[1] - rootLoc[1] - nt);
                                GlassBackdrop.drawWithoutSurfaceViews(rec, src, resolveExcludedBranch(bar, src));
                                rec.restoreToCount(saveSrc);
                            }
                        }
                        // Capture only the bar's tabs (drawCapsule returns immediately while recordingOwnBackdrop is true).
                        int saveBar = rec.save();
                        rec.translate(barOffX - nl, barOffY - nt);
                        bar.draw(rec);
                        rec.restoreToCount(saveBar);
                        return true;
                    } finally {
                        recordingOwnBackdrop = false;
                    }
                });
            }

            // Thick curved top AND bottom specular glass caps.
            clip.reset();
            clip.addRoundRect(lensRect, radius, radius, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);

            float capH = lensRect.height() * 0.24f;
            capGlow.setShader(new LinearGradient(
                    0f, lensRect.top, 0f, lensRect.top + capH,
                    LiquidGlassEngine.withAlpha(Color.WHITE, (isDark ? 0.48f : 0.72f) * alpha),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(lensRect.left, lensRect.top, lensRect.right, lensRect.top + capH, capGlow);

            capGlow.setShader(new LinearGradient(
                    0f, lensRect.bottom - capH, 0f, lensRect.bottom,
                    Color.TRANSPARENT,
                    LiquidGlassEngine.withAlpha(Color.WHITE, (isDark ? 0.42f : 0.58f) * alpha),
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(lensRect.left, lensRect.bottom - capH, lensRect.right, lensRect.bottom, capGlow);
            capGlow.setShader(null);

            // Magnified active tab icon + label floating inside the lifted crystal lens.
            if (hoveredTabIndex >= 0 && hoveredTabIndex < dragTabs.size()) {
                View tab = dragTabs.get(hoveredTabIndex);
                float tabScale = 1.12f;
                int tabSave = canvas.save();
                canvas.translate(lensRect.centerX(), lensRect.centerY());
                canvas.scale(tabScale, tabScale);
                canvas.translate(-tab.getWidth() * 0.5f, -tab.getHeight() * 0.5f);
                recordingOwnBackdrop = true;
                try {
                    tab.draw(canvas);
                } finally {
                    recordingOwnBackdrop = false;
                }
                canvas.restoreToCount(tabSave);
            }
            canvas.restoreToCount(save);

            if (lensDismissing || lensLiftProgress < 1f || Math.abs(lensFingerX - lensCurrentX) > 0.5f) {
                root.postInvalidateOnAnimation();
            }
        }

        private static float easeOutBack(float t) {
            float c1 = 1.25f;
            float c3 = c1 + 1f;
            float x = t - 1f;
            return 1f + c3 * x * x * x + c1 * x * x;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static GlassState getOrCreateState(GlassCapsuleDrawable key, View hostView, boolean isNavbar) {
        GlassState state = STATES.get(key);
        if (state == null) {
            state = new GlassState(hostView, isNavbar, !isNavbar);
            STATES.put(key, state);
        }
        return state;
    }

    private static void ensureViewObservers(View hostView, GlassState state) {
        if (state.attachListener == null) {
            WeakReference<GlassState> stateWeak = new WeakReference<>(state);
            state.scrollListener = () -> {
                GlassState s = stateWeak.get();
                if (s == null || s.backdropDirty) return;
                View v = s.viewRef.get();
                if (v != null && v.isShown() && v.getVisibility() == View.VISIBLE) {
                    s.backdropDirty = true;
                    v.invalidate();
                }
            };
            state.preDrawListener = () -> {
                try {
                    GlassState s = stateWeak.get();
                    if (s == null) return true;
                    View v = s.viewRef.get();
                    if (v == null || !v.isAttachedToWindow() || !v.isShown() || v.getAlpha() <= 0f) {
                        return true;
                    }
                    v.getLocationInWindow(BAR_LOC);
                    boolean moved = BAR_LOC[0] != s.lastBarWinX || BAR_LOC[1] != s.lastBarWinY;
                    View src = s.observedSourceRef.get();
                    if (src == null || !src.isAttachedToWindow()) {
                        src = blurSourceRef.get();
                    }
                    int hash = src != null ? quickStateHash(src, 0) : 0;
                    if (moved || hash != s.lastSourceScrollHash) {
                        s.lastBarWinX = BAR_LOC[0];
                        s.lastBarWinY = BAR_LOC[1];
                        s.lastSourceScrollHash = hash;
                        if (!s.backdropDirty) {
                            s.backdropDirty = true;
                            v.postInvalidateOnAnimation();
                        }
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onPreDraw failure", ex);
                }
                return true;
            };
            state.attachListener = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    GlassState s = stateWeak.get();
                    if (s != null) {
                        attachVtoListeners(v, s);
                    }
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    GlassState s = stateWeak.get();
                    if (s != null) {
                        detachVtoListeners(v, s);
                        if (s.isNavbar && activeBarRef.get() == v) {
                            MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                            touchActive = false;
                            touchInSearch = false;
                            draggingLens = false;
                            sentCancelToBar = false;
                            dragTabs.clear();
                            hoveredTabIndex = -1;
                            removeLensOverlay();
                            activeBarStateRef = new WeakReference<>(null);
                            activeBarRef = new WeakReference<>(null);
                        } else if (s.isMiniplayer && activeMiniRef.get() == v) {
                            activeMiniRef = new WeakReference<>(null);
                        }
                    }
                }
            };
            hostView.addOnAttachStateChangeListener(state.attachListener);
        }
        if (hostView.isAttachedToWindow()) {
            attachVtoListeners(hostView, state);
        }
    }

    private static void attachVtoListeners(View hostView, GlassState state) {
        if (state.listenerAttached) {
            return;
        }
        ViewTreeObserver vto = hostView.getViewTreeObserver();
        if (vto == null || !vto.isAlive()) {
            return;
        }
        state.listenerAttached = true;
        state.observedVtoRef = new WeakReference<>(vto);
        if (state.scrollListener != null) {
            vto.addOnScrollChangedListener(state.scrollListener);
        }
        if (state.preDrawListener != null) {
            vto.addOnPreDrawListener(state.preDrawListener);
        }
    }

    private static void detachVtoListeners(View hostView, GlassState state) {
        ViewTreeObserver vto = state.observedVtoRef.get();
        if (vto == null || !vto.isAlive()) {
            vto = hostView.getViewTreeObserver();
        }
        if (vto != null && vto.isAlive()) {
            if (state.scrollListener != null) {
                vto.removeOnScrollChangedListener(state.scrollListener);
            }
            if (state.preDrawListener != null) {
                vto.removeOnPreDrawListener(state.preDrawListener);
            }
        }
        detachSourceObserver(state);
        state.observedVtoRef = new WeakReference<>(null);
        state.listenerAttached = false;
    }

    private static void observeSource(View hostView, GlassState state, View source) {
        View root = hostView.getRootView();
        if (source == root || source == hostView || state.observedSourceRef.get() == source) {
            return;
        }
        detachSourceObserver(state);
        ViewTreeObserver vto = source.getViewTreeObserver();
        if (vto == null || !vto.isAlive()) {
            return;
        }
        WeakReference<GlassState> stateWeak = new WeakReference<>(state);
        ViewTreeObserver.OnDrawListener drawListener = () -> {
            if (recordingOwnBackdrop || GlassBackdrop.isRecording()) {
                return;
            }
            GlassState s = stateWeak.get();
            if (s == null || s.backdropDirty) {
                return;
            }
            View v = s.viewRef.get();
            if (v != null && v.isAttachedToWindow() && v.isShown()) {
                s.backdropDirty = true;
                v.postInvalidateOnAnimation();
            }
        };
        vto.addOnDrawListener(drawListener);
        state.observedSourceRef = new WeakReference<>(source);
        state.sourceDrawListener = drawListener;
        state.observedSourceVtoRef = new WeakReference<>(vto);
    }

    private static void detachSourceObserver(GlassState state) {
        View prevSource = state.observedSourceRef.get();
        ViewTreeObserver vto = state.observedSourceVtoRef.get();
        if ((vto == null || !vto.isAlive()) && prevSource != null) {
            vto = prevSource.getViewTreeObserver();
        }
        if (vto != null && vto.isAlive() && state.sourceDrawListener != null) {
            try {
                vto.removeOnDrawListener(state.sourceDrawListener);
            } catch (Exception ignored) {
            }
        }
        state.observedSourceRef = new WeakReference<>(null);
        state.sourceDrawListener = null;
        state.observedSourceVtoRef = new WeakReference<>(null);
    }

    private static int quickStateHash(View node, int depth) {
        int h = node.getScrollX() * 31 + node.getScrollY();
        h = h * 31 + Math.round(node.getTranslationY());
        if (node instanceof ViewGroup group) {
            int count = group.getChildCount();
            h = h * 31 + count;
            int limit = depth == 0 ? Math.min(count, 8) : Math.min(count, 4);
            for (int i = 0; i < limit; i++) {
                View c = group.getChildAt(i);
                if (c.getVisibility() == View.VISIBLE && c.getAlpha() > 0f) {
                    h = h * 31 + System.identityHashCode(c);
                    h = h * 31 + c.getTop() + c.getScrollY() + Math.round(c.getTranslationY());
                    if (depth < 4 && c instanceof ViewGroup) {
                        h = h * 31 + quickStateHash(c, depth + 1);
                    }
                }
            }
        }
        return h;
    }

    private static View resolveBackdropSource(View hostView) {
        View cached = blurSourceRef.get();
        if (cached != null && cached.isAttachedToWindow() && cached.isShown() && cached.getAlpha() > 0.05f
                && cached.getWidth() > 0 && cached.getHeight() > 0
                && cached.getRootView() == hostView.getRootView()) {
            hostView.getLocationInWindow(BAR_LOC);
            cached.getLocationInWindow(SRC_LOC);
            boolean overlapsVertically = SRC_LOC[1] + cached.getHeight() > BAR_LOC[1]
                    && SRC_LOC[1] < BAR_LOC[1] + hostView.getHeight();
            boolean overlapsHorizontally = SRC_LOC[0] + cached.getWidth() > BAR_LOC[0]
                    && SRC_LOC[0] < BAR_LOC[0] + hostView.getWidth();
            if (overlapsVertically && overlapsHorizontally) {
                return cached;
            }
        }
        View root = hostView.getRootView();
        if (root instanceof ViewGroup) {
            View best = hostView;
            ViewParent p = hostView.getParent();
            while (p instanceof ViewGroup vg) {
                best = vg;
                if (vg.getHeight() >= root.getHeight() * 0.85f && vg.getChildCount() >= 2) {
                    return vg;
                }
                p = vg.getParent();
            }
            return best != hostView ? best : root;
        }
        return null;
    }

    @Nullable
    private static View resolveExcludedWatchBranch(View hostView, View source) {
        if (!(source instanceof ViewGroup group)) {
            return null;
        }
        View playerView = Utils.getChildViewByResourceName(source, "watch_player");
        if (playerView == null || !playerView.isShown()) {
            return null;
        }
        // Only exclude the watch overlay branch when it actually overlaps the navbar or is animating
        // a watch/miniplayer transition; when resting as a small bar above the navbar it doesn't cover it.
        hostView.getLocationInWindow(BAR_LOC);
        playerView.getLocationInWindow(SRC_LOC);
        boolean overlapsBar = SRC_LOC[1] + playerView.getHeight() > BAR_LOC[1] - 4
                && SRC_LOC[1] < BAR_LOC[1] + hostView.getHeight();
        if (!overlapsBar && !MinimalMiniplayerPatch.isMorphingOrSliding()
                && !isPlayerSliding(PlayerType.getCurrent())) {
            return null;
        }
        View excludedHostBranch = resolveExcludedBranch(hostView, source);
        View branch = playerView;
        ViewParent p = playerView.getParent();
        while (p instanceof View v && v != source) {
            if (v == excludedHostBranch || isAncestor(v, hostView)) {
                return null;
            }
            branch = v;
            p = v.getParent();
        }
        return branch != excludedHostBranch ? branch : null;
    }

    private static boolean isAncestor(View candidateAncestor, View target) {
        for (ViewParent p = target.getParent(); p instanceof View v; p = v.getParent()) {
            if (v == candidateAncestor) return true;
        }
        return false;
    }

    private static View resolveExcludedBranch(View hostView, View source) {
        if (hostView == null || source == null) {
            return hostView;
        }
        View branch = hostView;
        ViewParent p = hostView.getParent();
        while (p instanceof View v && v != source) {
            if (v.getHeight() > 0 && v.getHeight() < source.getHeight() * 0.45f) {
                branch = v;
            } else {
                break;
            }
            p = v.getParent();
        }
        return branch;
    }

    private static boolean computeSpringIndicator(
            GlassCapsuleDrawable.Host host,
            GlassState state,
            View pivotBar,
            RectF capsule,
            float density
    ) {
        if (!LiquidGlassSettings.bubbleIndicator || draggingLens) {
            return false;
        }
        View tab = host.getSelectedTabView();
        if (tab == null || tab.getVisibility() != View.VISIBLE || tab.getWidth() <= 0) {
            return false;
        }

        // Convert tab center into pivotBar space so detached-search translation/scale stays aligned.
        float tabLeft = getLeftIn(tab, pivotBar);
        if (Float.isNaN(tabLeft)) return false;
        float tabW = tab.getWidth();
        if (tab.getParent() instanceof View parent) {
            tabW *= parent.getScaleX();
        }

        float inset = INDICATOR_INSET_DP * density;
        float maxWidth = INDICATOR_MAX_WIDTH_DP * density;
        float top = Math.max(capsule.top, host.getIndicatorTop(capsule));
        float targetLeft = tabLeft + inset;
        float targetRight = tabLeft + tabW - inset;
        if (targetRight - targetLeft > maxWidth) {
            float center = (targetLeft + targetRight) * 0.5f;
            targetLeft = center - maxWidth * 0.5f;
            targetRight = center + maxWidth * 0.5f;
        }
        targetLeft = Math.max(targetLeft, capsule.left + inset);
        targetRight = Math.min(targetRight, capsule.right - inset);
        float indTop = top + inset;
        float indBottom = capsule.bottom - inset;
        if (indBottom <= indTop || targetRight <= targetLeft) return false;

        long now = SystemClock.uptimeMillis();
        if (Float.isNaN(state.indLeft) || Float.isNaN(state.indRight)
                || Math.abs(targetLeft - state.indLeft) > capsule.width()) {
            state.indLeft = targetLeft;
            state.indRight = targetRight;
            state.indVelLeft = 0f;
            state.indVelRight = 0f;
            state.indStretch = 0f;
            state.lastSpringTimeMs = now;
        } else {
            float dt = Math.min(0.033f, Math.max(0.001f, (now - state.lastSpringTimeMs) / 1000f));
            state.lastSpringTimeMs = now;
            boolean movingRight = targetLeft > state.indLeft;
            float kL = movingRight ? 250f : 420f;
            float dL = movingRight ? 24f : 29f;
            float kR = movingRight ? 420f : 250f;
            float dR = movingRight ? 29f : 24f;
            state.indVelLeft += ((targetLeft - state.indLeft) * kL - state.indVelLeft * dL) * dt;
            state.indVelRight += ((targetRight - state.indRight) * kR - state.indVelRight * dR) * dt;
            state.indLeft = LiquidGlassEngine.clamp(
                    state.indLeft + state.indVelLeft * dt, capsule.left + inset * 0.5f, capsule.right - inset * 0.5f);
            state.indRight = LiquidGlassEngine.clamp(
                    state.indRight + state.indVelRight * dt, state.indLeft + 8f * density, capsule.right - inset * 0.5f);
            state.indStretch = LiquidGlassEngine.clamp(
                    (Math.abs(state.indVelLeft) + Math.abs(state.indVelRight)) / (900f * density), 0f, 1f);
            if (Math.abs(targetLeft - state.indLeft) < 0.35f && Math.abs(targetRight - state.indRight) < 0.35f
                    && Math.abs(state.indVelLeft) < 2f && Math.abs(state.indVelRight) < 2f) {
                state.indLeft = targetLeft;
                state.indRight = targetRight;
                state.indVelLeft = 0f;
                state.indVelRight = 0f;
                state.indStretch = 0f;
            }
        }
        float squashY = state.indStretch * 2.2f * density;
        SCRATCH_INDICATOR.set(state.indLeft, indTop + squashY, state.indRight, indBottom - squashY);
        return SCRATCH_INDICATOR.width() > 0f && SCRATCH_INDICATOR.height() > 0f;
    }

    private static boolean isSpringSettled(GlassState state) {
        return Math.abs(state.indVelLeft) < 0.5f && Math.abs(state.indVelRight) < 0.5f && state.indStretch <= 0.002f;
    }

    private static float getIndicatorRadius(float capsuleRadius, float indicatorHeight, float density) {
        return Math.max(0f, Math.min(indicatorHeight * 0.5f, capsuleRadius - INDICATOR_INSET_DP * density));
    }

    private static float getLeftIn(View view, View ancestor) {
        float x = 0f;
        View current = view;
        while (current != ancestor) {
            ViewParent p = current.getParent();
            if (!(p instanceof View pv)) return Float.NaN;
            float left = current.getLeft() + current.getTranslationX();
            float sx = pv.getScaleX();
            if (sx != 1f) {
                float pivot = pv.getPivotX();
                left = pivot + (left - pivot) * sx;
            }
            x = x * sx + left - pv.getScrollX();
            current = pv;
        }
        return x;
    }

    private static void drawFallbackGlass(
            Canvas canvas,
            RectF capsule,
            float radius,
            Drawable appBackground,
            RectF indicator,
            float indRadius,
            boolean isDark,
            boolean overDarkPlayer,
            int customTint,
            float opacityScale,
            float rimScale,
            float density
    ) {
        float gloss = LiquidGlassSettings.glossPercent / 100f;
        float tintAmt = LiquidGlassEngine.clamp(
                (LiquidGlassSettings.tintOpacityPercent / 100f) * Math.min(1.8f, Math.max(0.4f, opacityScale)),
                0f, 0.85f
        );
        for (int i = 4; i >= 1; i--) {
            float expand = i * 1.4f * density;
            SCRATCH_RECT.set(capsule.left - expand * 0.4f, capsule.top + i * 1.1f * density,
                    capsule.right + expand * 0.4f, capsule.bottom + i * 1.9f * density);
            FB_SHADOW.setAlpha(Math.round((isDark ? 36f : 18f) / i));
            canvas.drawRoundRect(SCRATCH_RECT, Math.min(radius + expand * 0.4f, SCRATCH_RECT.height() * 0.5f),
                    Math.min(radius + expand * 0.4f, SCRATCH_RECT.height() * 0.5f), FB_SHADOW);
        }
        if (appBackground != null && !overDarkPlayer) {
            int save = canvas.save();
            try {
                CLIP_PATH.reset();
                CLIP_PATH.addRoundRect(capsule, radius, radius, Path.Direction.CW);
                canvas.clipPath(CLIP_PATH);
                appBackground.draw(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
        }
        int bodyColor = customTint != 0 ? customTint : (isDark ? 0xFF141820 : 0xFFF7FAFF);
        float fillAlpha = overDarkPlayer
                ? LiquidGlassEngine.clamp(0.44f * Math.max(0.6f, opacityScale), 0.25f, 0.72f)
                : (appBackground != null ? tintAmt * 0.65f : Math.max(tintAmt, isDark ? 0.52f : 0.68f));
        FB_FILL.setColor(LiquidGlassEngine.withAlpha(bodyColor, fillAlpha));
        canvas.drawRoundRect(capsule, radius, radius, FB_FILL);
        if (indicator != null && indicator.width() > 0f && indicator.height() > 0f) {
            SCRATCH_RECT.set(indicator);
            SCRATCH_RECT.offset(0f, 1.4f * density);
            FB_IND_SHADOW.setAlpha(isDark ? 55 : 22);
            canvas.drawRoundRect(SCRATCH_RECT, indRadius, indRadius, FB_IND_SHADOW);
            FB_IND_FILL.setColor(LiquidGlassEngine.withAlpha(Color.WHITE, isDark ? 0.18f : 0.44f));
            canvas.drawRoundRect(indicator, indRadius, indRadius, FB_IND_FILL);
            FB_IND_RIM.setStrokeWidth(1.0f * density);
            FB_IND_RIM.setShader(new LinearGradient(
                    indicator.left, indicator.top, indicator.right, indicator.bottom,
                    new int[]{
                            LiquidGlassEngine.withAlpha(Color.WHITE, (isDark ? 0.55f : 0.90f) * gloss),
                            LiquidGlassEngine.withAlpha(Color.WHITE, 0.08f * gloss),
                            LiquidGlassEngine.withAlpha(Color.WHITE, (isDark ? 0.34f : 0.65f) * gloss)
                    },
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            SCRATCH_RECT.set(indicator);
            SCRATCH_RECT.inset(0.5f * density, 0.5f * density);
            canvas.drawRoundRect(SCRATCH_RECT, Math.max(0f, indRadius - 0.5f * density),
                    Math.max(0f, indRadius - 0.5f * density), FB_IND_RIM);
        }
        LiquidGlassEngine.drawGlassOverlayFinish(
                canvas, capsule, radius, radius, isDark, false, gloss, rimScale, 1f, density);
    }
}
