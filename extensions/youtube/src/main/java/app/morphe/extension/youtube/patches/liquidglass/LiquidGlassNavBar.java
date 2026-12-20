package app.morphe.extension.youtube.patches.liquidglass;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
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

/**
 * Apple Liquid Glass renderer for Morphe YouTube's {@code GlassCapsuleDrawable} surfaces:
 * - Official Apple-style bottom navbar with detached circular Search button
 * - Hold & drag across tabs with a lifted magnifying squircle glass lens breaking outside the capsule
 * - Floating minimal miniplayer (Type 1 over feed and Type 2 over video)
 */
@SuppressWarnings("unused")
public final class LiquidGlassNavBar {

    private static final String TAG = "LiquidGlassNavBar";

    private static final int STYLE_DARK = 1;
    private static final int STYLE_DARK_PLAYER = 2;

    private static final float INDICATOR_INSET_DP = 4f;
    private static final float INDICATOR_MAX_WIDTH_DP = 96f;
    private static final float SEARCH_GAP_DP = 9f;
    private static final float OUTER_MARGIN_DP = 12f;
    private static final long HOLD_ACTIVATE_MS = 160L;

    public interface CapsuleAccess {
        void patch_lg_prepareCapsule(Rect bounds, RectF out);

        float patch_lg_getCornerRadius(RectF capsule);

        View patch_lg_getView();

        String patch_lg_getHostClassName();

        Drawable patch_lg_getAppBackground();

        int patch_lg_getStyle();

        int patch_lg_getDarkPlayerBarColor();

        float patch_lg_getOpacityScale();

        float patch_lg_getRimScale();

        int patch_lg_getTintColor();

        boolean patch_lg_isOverVideo();

        boolean patch_lg_isOverDarkPlayer();

        View patch_lg_getSelectedTabView();

        View patch_lg_getTabCoordinateRoot();

        float patch_lg_getIndicatorTop(RectF capsule);

        boolean patch_lg_getTabLabelBounds(View tab, RectF out);

        void patch_lg_drawDarkPlayerBar(Canvas canvas, Rect bounds, int color);

        boolean patch_lg_isExternalRecording();
    }

    public interface SearchTrigger {
        boolean trigger(View anchor);
    }

    private static volatile SearchTrigger searchTrigger;

    public static void setSearchTrigger(SearchTrigger trigger) {
        searchTrigger = trigger;
    }

    /**
     * Helper called by smali hook on NavigationBarPatch to fire Morphe's captured Search listener if present.
     */
    private static volatile View.OnClickListener capturedSearchListener;
    private static volatile View.OnClickListener capturedRawSearchListener;

    public static void onSearchClickListenerCaptured(View.OnClickListener listener) {
        if (listener != null) {
            capturedSearchListener = listener;
        }
    }

    public static void onRawSearchListenerCaptured(View.OnClickListener listener) {
        if (listener != null) {
            capturedRawSearchListener = listener;
        }
    }

    private static final class GlassState {
        final WeakReference<View> viewRef;
        final boolean isNavbar;
        final boolean isMiniplayer;
        final LiquidGlassEngine.Surface surface;
        final LiquidGlassEngine.Surface searchSurface;
        boolean listenerAttached;
        boolean backdropDirty = true;
        int lastSourceScrollHash;
        int lastBarWinX = Integer.MIN_VALUE;
        int lastBarWinY = Integer.MIN_VALUE;
        boolean loggedMode;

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
    private static GlassState activeBarState;
    private static boolean recordingOwnBackdrop;
    private static boolean errorLogged;

    // Hold-and-drag state (Image 1: lifted floating magnifying squircle lens).
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static boolean touchActive;
    private static boolean touchInSearch;
    private static boolean draggingLens;
    private static boolean sentCancelToBar;
    private static float touchDownX;
    private static float touchDownY;
    private static float lensFingerX;
    private static float lensCurrentX;
    private static float lensLiftProgress; // 0 = seated, 1 = lifted above/below capsule
    private static boolean lensDismissing;
    private static int hoveredTabIndex = -1;
    private static final List<View> dragTabs = new ArrayList<>();
    private static WeakReference<View> lensOverlayRootRef = new WeakReference<>(null);
    private static FloatingLensOverlay lensOverlay;
    private static long lensLastFrameMs;

    private static final Runnable HOLD_RUNNABLE = () -> {
        if (touchActive && !touchInSearch && !draggingLens && LiquidGlassSettings.holdDragTabs) {
            View bar = activeBarRef.get();
            if (bar != null && activeBarState != null) {
                startDragLens(bar, activeBarState, touchDownX);
            }
        }
    };

    private static final RectF SCRATCH_CAPSULE = new RectF();
    private static final RectF SCRATCH_MAIN = new RectF();
    private static final RectF SCRATCH_SEARCH = new RectF();
    private static final RectF SCRATCH_INDICATOR = new RectF();
    private static final RectF SCRATCH_LABEL = new RectF();
    private static final RectF SCRATCH_RECT = new RectF();
    private static final Rect CLIP_BOUNDS = new Rect();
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

    public static void onBlurSourceSeen(View source) {
        if (source != null && blurSourceRef.get() != source) {
            blurSourceRef = new WeakReference<>(source);
        }
    }

    public static void onSelectedTabChanged(Object drawableObj) {
        GlassState state = STATES.get(drawableObj);
        if (state != null) {
            state.backdropDirty = true;
            View v = state.viewRef.get();
            if (v != null) {
                v.invalidate();
            }
        }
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
     *   <li>{@code null}: event was fully handled — {@code dispatchTouchEvent} MUST return {@code true}
     *       so Android continues delivering {@code ACTION_MOVE} and {@code ACTION_UP} to this bar.</li>
     *   <li>{@code cancelCopy}: cancels the in-progress tab press inside YouTube once when hold-drag starts.</li>
     *   <li>{@code event}: untouched normal tab interaction.</li>
     * </ul>
     */
    public static MotionEvent filterPivotBarTouch(View bar, MotionEvent event) {
        if (event == null) {
            return null;
        }
        GlassState state = activeBarState;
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
                    touchActive = false;
                    touchInSearch = false;
                    draggingLens = false;
                    sentCancelToBar = false;

                    // 1) Detached circular Search button tap: return null so dispatchTouchEvent returns true!
                    if (state.hasDetachedSearch && LiquidGlassSettings.detachedSearch
                            && expandContains(state.lastSearchCircle, lx, ly, 6f * density)) {
                        touchActive = true;
                        touchInSearch = true;
                        state.searchPressed = true;
                        state.searchPressScale = 0.90f;
                        bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        bar.invalidate();
                        Log.i(TAG, "Detached Search ACTION_DOWN accepted");
                        return null;
                    }

                    // 2) Main capsule press for hold & drag magnifying lens (keep returning event for normal clicks).
                    if (LiquidGlassSettings.holdDragTabs && state.lastMainCapsule.contains(lx, ly)) {
                        touchActive = true;
                        touchDownX = lx;
                        touchDownY = ly;
                        lensFingerX = lx;
                        MAIN_HANDLER.postDelayed(HOLD_RUNNABLE, HOLD_ACTIVATE_MS);
                    }
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!touchActive) {
                        return event;
                    }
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
                        if (!draggingLens && dx > touchSlop && dx > dy * 0.9f) {
                            MAIN_HANDLER.removeCallbacks(HOLD_RUNNABLE);
                            startDragLens(bar, state, lx);
                        }
                        if (draggingLens) {
                            lensFingerX = lx;
                            updateHoveredTab(bar, state, lx);
                            if (lensOverlay != null) lensOverlay.invalidateSelf();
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
                            openYouTubeSearch(bar);
                        }
                        return null;
                    }
                    if (draggingLens) {
                        View target = (hoveredTabIndex >= 0 && hoveredTabIndex < dragTabs.size())
                                ? dragTabs.get(hoveredTabIndex) : null;
                        dismissDragLens();
                        touchActive = false;
                        draggingLens = false;
                        boolean alreadyCancelled = sentCancelToBar;
                        sentCancelToBar = false;
                        if (target != null) {
                            target.post(target::performClick);
                        }
                        return alreadyCancelled ? null : cancelCopy(event);
                    }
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
                    touchActive = false;
                    touchInSearch = false;
                    draggingLens = false;
                    sentCancelToBar = false;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "filterPivotBarTouch error", t);
        }
        return event;
    }

    /**
     * Legacy entry kept for compatibility if anything still calls it directly.
     */
    public static MotionEvent onPivotBarTouch(MotionEvent event) {
        return event;
    }

    private static MotionEvent cancelCopy(MotionEvent original) {
        MotionEvent cancel = MotionEvent.obtain(original);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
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
            try {
                prevRoot.getOverlay().remove(lensOverlay);
                prevRoot.invalidate();
            } catch (Throwable ignored) {
            }
        }
        lensOverlay = null;
        lensOverlayRootRef = new WeakReference<>(null);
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
            float cx = tabLeft + tab.getWidth() * 0.5f;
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

    private static void openYouTubeSearch(View bar) {
        try {
            // 1) Raw captured top-bar Search listener (captured even when Morphe's Search tab is off).
            View.OnClickListener rawListener = capturedRawSearchListener;
            if (rawListener != null) {
                Log.i(TAG, "Opening Search via raw listener");
                rawListener.onClick(bar);
                return;
            }
            // 2) Walk the window for YouTube's visible native Search button.
            View root = bar.getRootView();
            if (root != null) {
                View searchBtn = findSearchButton(root, bar);
                if (searchBtn != null) {
                    Log.i(TAG, "Opening Search via toolbar Search button");
                    searchBtn.performClick();
                    return;
                }
            }
            // 3) Morphe's openSearchBarOnClickListener (handles active search bar + intent shortcut).
            View.OnClickListener wrapperListener = capturedSearchListener;
            if (wrapperListener != null) {
                Log.i(TAG, "Opening Search via Morphe search listener");
                wrapperListener.onClick(bar);
                return;
            }
            // 4) Direct YouTube shortcut intent (exact action used by Morphe).
            Log.i(TAG, "Opening Search via open.search intent");
            launchSearchIntent(bar.getContext(), "com.google.android.youtube.action.open.search");
        } catch (Throwable t) {
            Log.w(TAG, "Primary Search trigger failed, trying shortcut intent", t);
            try {
                launchSearchIntent(bar.getContext(), "com.google.android.youtube.action.open.search");
            } catch (Throwable t2) {
                try {
                    launchSearchIntent(bar.getContext(), Intent.ACTION_SEARCH);
                } catch (Throwable t3) {
                    Log.e(TAG, "Unable to open Search from detached circle", t3);
                }
            }
        }
    }

    private static void launchSearchIntent(Context ctx, String action) {
        Intent intent = new Intent(action);
        intent.setPackage(ctx.getPackageName());
        if (!(ctx instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        ctx.startActivity(intent);
    }

    private static View findSearchButton(View view, View exclude) {
        if (view == exclude) return null;
        if (view.isClickable() && view.isShown()) {
            CharSequence cd = view.getContentDescription();
            if (cd != null) {
                String s = cd.toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (s.equals("search") || s.equals("search youtube") || s.contains("search youtube")) {
                    return view;
                }
            }
            int id = view.getId();
            if (id != View.NO_ID) {
                try {
                    String name = view.getResources().getResourceEntryName(id);
                    if ("menu_search".equals(name) || "search_button".equals(name)
                            || "action_search".equals(name)) {
                        return view;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (view instanceof ViewGroup g) {
            for (int i = 0, c = g.getChildCount(); i < c; i++) {
                View found = findSearchButton(g.getChildAt(i), exclude);
                if (found != null) return found;
            }
        }
        return null;
    }

    public static boolean drawCapsule(Object drawableObj, Canvas canvas) {
        if (canvas == null || !(drawableObj instanceof Drawable drawable)
                || !(drawableObj instanceof CapsuleAccess access)) {
            return false;
        }
        if (recordingOwnBackdrop) {
            return true;
        }

        try {
            View hostView = access.patch_lg_getView();
            if (hostView == null) {
                return false;
            }

            Context context = hostView.getContext();
            LiquidGlassSettings.ensureLoaded(context);
            if (!LiquidGlassSettings.enabled) {
                return false;
            }

            GlassState state = getOrCreateState(drawableObj, hostView, access);
            if (state.isNavbar && !LiquidGlassSettings.isNavbarActive()) {
                return false;
            }
            if (state.isMiniplayer && !LiquidGlassSettings.isMiniplayerActive()) {
                return false;
            }
            if (!state.isNavbar && !state.isMiniplayer) {
                return false;
            }

            if (state.isNavbar) {
                activeBarRef = new WeakReference<>(hostView);
                activeBarState = state;
            } else {
                activeMiniRef = new WeakReference<>(hostView);
            }
            ensureViewObservers(hostView, state);

            Rect bounds = drawable.getBounds();
            if (bounds == null || bounds.isEmpty()) {
                return false;
            }
            access.patch_lg_prepareCapsule(bounds, SCRATCH_CAPSULE);
            if (SCRATCH_CAPSULE.width() <= 0f || SCRATCH_CAPSULE.height() <= 0f) {
                return true;
            }

            final float radius = LiquidGlassEngine.clamp(
                    access.patch_lg_getCornerRadius(SCRATCH_CAPSULE),
                    0f,
                    Math.min(SCRATCH_CAPSULE.width(), SCRATCH_CAPSULE.height()) * 0.5f
            );
            final int style = access.patch_lg_getStyle();
            final boolean overDarkPlayer = style == STYLE_DARK_PLAYER || access.patch_lg_isOverDarkPlayer();
            final boolean overVideo = access.patch_lg_isOverVideo();
            final boolean isDark = overDarkPlayer || overVideo || style == STYLE_DARK || isSystemDark(context);
            state.lastIsDark = isDark;

            if (overDarkPlayer && !overVideo) {
                int barColor = access.patch_lg_getDarkPlayerBarColor();
                access.patch_lg_drawDarkPlayerBar(canvas, bounds, barColor != 0 ? barColor : Color.BLACK);
            }

            final DisplayMetrics dm = hostView.getResources().getDisplayMetrics();
            final float density = dm.density;

            // Compute official Apple navbar layout: [mainCapsule] [gap] [searchCircle] (Image 2!).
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
                }
            } else if (state.isNavbar) {
                resetTabsAlignment(hostView);
                state.lastSearchCircle.setEmpty();
            }
            state.lastMainCapsule.set(SCRATCH_MAIN);

            final boolean hasIndicator = state.isNavbar && computeSpringIndicator(
                    access, state, hostView, SCRATCH_MAIN, radius, density);
            final float indRadius = hasIndicator
                    ? getIndicatorRadius(radius, SCRATCH_INDICATOR.height(), density)
                    : 0f;

            final int customTint = access.patch_lg_getTintColor();
            final float rimScale = Math.max(0f, access.patch_lg_getRimScale());
            final float opacityScale = Math.max(0f, access.patch_lg_getOpacityScale());
            final Drawable appBackground = access.patch_lg_getAppBackground();

            // Type 2 miniplayer sits directly over playing video surface.
            if (state.isMiniplayer && overVideo) {
                float glossScale = LiquidGlassSettings.glossPercent / 100f;
                FB_FILL.setColor(LiquidGlassEngine.withAlpha(0xFF0A0E14, 0.30f));
                canvas.drawRoundRect(SCRATCH_MAIN, radius, radius, FB_FILL);
                LiquidGlassEngine.drawGlassOverlayFinish(
                        canvas, SCRATCH_MAIN, radius, radius, true, false,
                        glossScale, Math.max(0.75f, rimScale), 1f, density
                );
                return true;
            }

            final boolean canUseShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && canvas.isHardwareAccelerated()
                    && !access.patch_lg_isExternalRecording();

            View source = (canUseShader && !overDarkPlayer) ? resolveBackdropSource(hostView) : null;
            boolean drawnByShader = false;
            if (canUseShader) {
                drawnByShader = renderShapeWithEngine(
                        state.surface, canvas, hostView, source, overDarkPlayer ? null : appBackground,
                        SCRATCH_MAIN, radius, hasIndicator ? SCRATCH_INDICATOR : null, indRadius,
                        isDark, overDarkPlayer, customTint, opacityScale, rimScale,
                        density, context, state
                );
            }

            if (!drawnByShader) {
                drawFallbackGlass(
                        canvas, SCRATCH_MAIN, radius,
                        overDarkPlayer ? null : appBackground,
                        hasIndicator ? SCRATCH_INDICATOR : null, indRadius,
                        isDark, overDarkPlayer, customTint, opacityScale, rimScale, density
                );
            }

            // Draw the detached circular Search Liquid Glass button (Image 2!).
            if (state.hasDetachedSearch) {
                drawDetachedSearchCircle(
                        canvas, hostView, source, appBackground, SCRATCH_SEARCH,
                        isDark, customTint, opacityScale, rimScale, density, context, state
                );
            }

            if (hasIndicator && (state.indStretch > 0.002f || !isSpringSettled(state))) {
                hostView.postInvalidateOnAnimation();
            }
            return true;
        } catch (Throwable t) {
            if (!errorLogged) {
                errorLogged = true;
                Log.e(TAG, "LiquidGlassNavBar draw error", t);
            }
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
            GlassState state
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
                    Math.max(0.85f, rimScale), density, context, state
            );
        }
        if (!ok) {
            drawFallbackGlass(canvas, circle, r, appBackground, null, 0f,
                    isDark, false, customTint, opacityScale, Math.max(0.85f, rimScale), density);
        }

        // Crisp vector magnifying glass icon matching Image 2.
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
            GlassState state
    ) {
        final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
        final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
        final float glossScale = LiquidGlassSettings.glossPercent / 100f;
        final float vibrance = LiquidGlassSettings.vibrancePercent / 100f;
        final float frostPx = LiquidGlassSettings.blurDp * density;
        final float shiftPx = (refractionScale <= 0.001f ? 0f : (4f + 16f * refractionScale)) * density;
        final float bandPx = Math.min(shape.height() * 0.48f, (16f + 10f * refractionScale) * density);
        final float dispPx = 3.4f * dispersionScale * density;
        final float shadowBlurPx = 11f * density;
        final float shadowOffsetY = 3.0f * density;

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
        PARAMS.shadowAlpha = state.isMiniplayer ? (isDark ? 0.20f : 0.10f) : (isDark ? 0.26f : 0.12f);
        PARAMS.shadowBlurPx = shadowBlurPx;
        PARAMS.shadowOffsetY = shadowOffsetY;
        PARAMS.dimAmount = 0f;
        PARAMS.alphaMul = 1f;
        PARAMS.indicator = indicator;
        PARAMS.indRadius = indRadius;
        PARAMS.indZoom = LiquidGlassSettings.bubbleZoom;
        PARAMS.stretchHint = state.indStretch;

        int pageBg = LiquidGlassEngine.resolvePageBackground(context, isDark);

        boolean ok = surface.render(
                canvas, shape, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                (source == null && appBackground == null) ? null : rec -> {
                    recordingOwnBackdrop = true;
                    try {
                        rec.drawColor(pageBg);
                        if (source != null) {
                            hostView.getLocationInWindow(BAR_LOC);
                            source.getLocationInWindow(SRC_LOC);
                            rec.translate(SRC_LOC[0] - BAR_LOC[0] - nodeLeft,
                                    SRC_LOC[1] - BAR_LOC[1] - nodeTop);
                            View excluded = resolveExcludedBranch(hostView, source);
                            drawSkippingBarAndSurfaces(rec, source, excluded);
                            return true;
                        }
                        if (appBackground != null) {
                            rec.translate(-nodeLeft, -nodeTop);
                            appBackground.draw(rec);
                            return true;
                        }
                        return false;
                    } finally {
                        recordingOwnBackdrop = false;
                    }
                }
        );

        if (ok && !state.loggedMode) {
            state.loggedMode = true;
            Log.d(TAG, "LiquidGlass AGSL ACTIVE! miniplayer=" + state.isMiniplayer
                    + " detachedSearch=" + state.hasDetachedSearch
                    + " source=" + (source != null ? source.getClass().getSimpleName() : "none"));
        }
        state.backdropDirty = false;
        return ok;
    }

    /**
     * Lifted floating magnifying squircle lens overlay drawn onto {@code rootView.getOverlay()}
     * so it breaks freely above and below the capsule while dragging across tabs (Image 1!).
     */
    private static final class FloatingLensOverlay extends Drawable {
        private WeakReference<View> barRef;
        private GlassState state;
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
            this.state = state;
        }

        void attach(View bar, GlassState state) {
            this.barRef = new WeakReference<>(bar);
            this.state = state;
        }

        @Override
        public void draw(Canvas canvas) {
            View bar = barRef.get();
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
            float lensH = baseH * (0.90f + 0.48f * lift); // breaks ~12-16dp above & below capsule!

            float cx = barOffX + LiquidGlassEngine.clamp(
                    lensCurrentX, main.left + lensW * 0.38f, main.right - lensW * 0.38f);
            float cy = barOffY + main.centerY();
            lensRect.set(cx - lensW * 0.5f, cy - lensH * 0.5f, cx + lensW * 0.5f, cy + lensH * 0.5f);
            float radius = lensH * 0.40f; // smooth squircle lens matching Image 1!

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
                lp.rimScale = 1.15f;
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

                View src = resolveBackdropSource(bar);
                int pageBg = LiquidGlassEngine.resolvePageBackground(bar.getContext(), isDark);
                lensSurface.render(canvas, lensRect, nl, nt, nw, nh, density, lp, rec -> {
                    recordingOwnBackdrop = true;
                    try {
                        rec.drawColor(pageBg);
                        int saveSrc = rec.save();
                        if (src != null) {
                            src.getLocationInWindow(srcLoc);
                            rec.translate(srcLoc[0] - rootLoc[0] - nl, srcLoc[1] - rootLoc[1] - nt);
                            drawSkippingBarAndSurfaces(rec, src, resolveExcludedBranch(bar, src));
                        }
                        rec.restoreToCount(saveSrc);
                        // Also capture the bar itself behind the lifted lens so tabs refract underneath!
                        int saveBar = rec.save();
                        rec.translate(barOffX - nl, barOffY - nt);
                        bar.draw(rec);
                        rec.restoreToCount(saveBar);
                        return true;
                    } catch (Throwable ignored) {
                        return false;
                    } finally {
                        recordingOwnBackdrop = false;
                    }
                });
            }

            // Thick curved top AND bottom specular glass caps (signature of Image 1!).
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

            // Magnified active tab icon + label floating inside the lifted crystal lens!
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
                } catch (Throwable ignored) {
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

    private static GlassState getOrCreateState(Object key, View hostView, CapsuleAccess access) {
        GlassState state = STATES.get(key);
        if (state == null) {
            String hostName = "";
            try {
                hostName = access.patch_lg_getHostClassName();
            } catch (Throwable ignored) {
            }
            boolean isNav = hostName != null && hostName.contains("YouTubeGlassNavigationBar");
            boolean isMini = hostName != null && hostName.contains("MinimalMiniplayerPatch");
            state = new GlassState(hostView, isNav, isMini);
            STATES.put(key, state);
        }
        return state;
    }

    private static void ensureViewObservers(View hostView, GlassState state) {
        if (state.listenerAttached) {
            return;
        }
        ViewTreeObserver vto = hostView.getViewTreeObserver();
        if (vto == null || !vto.isAlive()) {
            return;
        }
        state.listenerAttached = true;
        vto.addOnScrollChangedListener(() -> {
            View v = state.viewRef.get();
            if (v != null && v.isShown() && v.getVisibility() == View.VISIBLE) {
                state.backdropDirty = true;
                v.invalidate();
            }
        });
        vto.addOnPreDrawListener(() -> {
            try {
                View v = state.viewRef.get();
                if (v == null || !v.isAttachedToWindow() || !v.isShown() || v.getAlpha() <= 0f) {
                    return true;
                }
                v.getLocationInWindow(BAR_LOC);
                boolean moved = BAR_LOC[0] != state.lastBarWinX || BAR_LOC[1] != state.lastBarWinY;
                View src = blurSourceRef.get();
                int hash = src != null ? quickStateHash(src) : 0;
                if (moved || hash != state.lastSourceScrollHash) {
                    state.lastBarWinX = BAR_LOC[0];
                    state.lastBarWinY = BAR_LOC[1];
                    state.lastSourceScrollHash = hash;
                    state.backdropDirty = true;
                    v.invalidate();
                }
            } catch (Throwable ignored) {
            }
            return true;
        });
    }

    private static int quickStateHash(View root) {
        int h = root.getScrollX() * 31 + root.getScrollY();
        if (root instanceof ViewGroup group) {
            int count = Math.min(group.getChildCount(), 8);
            for (int i = 0; i < count; i++) {
                View c = group.getChildAt(i);
                if (c.getVisibility() == View.VISIBLE) {
                    h = h * 31 + c.getScrollY() + Math.round(c.getTranslationY());
                }
            }
        }
        return h;
    }

    private static View resolveBackdropSource(View hostView) {
        View cached = blurSourceRef.get();
        if (cached != null && cached.isAttachedToWindow()
                && cached.getWidth() > 0 && cached.getHeight() > 0
                && cached.getRootView() == hostView.getRootView()) {
            return cached;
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

    private static void drawSkippingBarAndSurfaces(Canvas canvas, View view, View excludedBranch) {
        if (view == excludedBranch || isAncestorOf(view, excludedBranch)) {
            if (!(view instanceof ViewGroup group)) return;
            int scrollX = group.getScrollX();
            int scrollY = group.getScrollY();
            int groupSave = canvas.save();
            Drawable bg = group.getBackground();
            if (bg != null) {
                canvas.translate(scrollX, scrollY);
                bg.draw(canvas);
                canvas.translate(-scrollX, -scrollY);
            }
            if (group.getClipToPadding()) {
                canvas.clipRect(scrollX + group.getPaddingLeft(), scrollY + group.getPaddingTop(),
                        scrollX + group.getWidth() - group.getPaddingRight(),
                        scrollY + group.getHeight() - group.getPaddingBottom());
            }
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child == excludedBranch || child instanceof SurfaceView || child instanceof TextureView) continue;
                drawChildSafe(canvas, group, child, excludedBranch);
            }
            canvas.restoreToCount(groupSave);
            return;
        }
        if (view instanceof ViewGroup group && holdsSurfaceView(group)) {
            int scrollX = group.getScrollX();
            int scrollY = group.getScrollY();
            int groupSave = canvas.save();
            Drawable bg = group.getBackground();
            if (bg != null) {
                canvas.translate(scrollX, scrollY);
                bg.draw(canvas);
                canvas.translate(-scrollX, -scrollY);
            }
            if (group.getClipToPadding()) {
                canvas.clipRect(scrollX + group.getPaddingLeft(), scrollY + group.getPaddingTop(),
                        scrollX + group.getWidth() - group.getPaddingRight(),
                        scrollY + group.getHeight() - group.getPaddingBottom());
            }
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child instanceof SurfaceView || child instanceof TextureView) continue;
                drawChildSafe(canvas, group, child, excludedBranch);
            }
            canvas.restoreToCount(groupSave);
            return;
        }
        if (view instanceof SurfaceView || view instanceof TextureView) return;
        view.draw(canvas);
    }

    private static void drawChildSafe(Canvas canvas, ViewGroup group, View child, View excludedBranch) {
        if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0f) return;
        int w = child.getWidth();
        int h = child.getHeight();
        if (w <= 0 || h <= 0) return;
        int save = canvas.save();
        canvas.translate(child.getLeft(), child.getTop());
        canvas.concat(child.getMatrix());
        if (group.getClipChildren()) canvas.clipRect(0, 0, w, h);
        if (child.getClipBounds(CLIP_BOUNDS)) canvas.clipRect(CLIP_BOUNDS);
        float alpha = child.getAlpha();
        if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, w, h, Math.round(255f * alpha));
        canvas.translate(-child.getScrollX(), -child.getScrollY());
        drawSkippingBarAndSurfaces(canvas, child, excludedBranch);
        canvas.restoreToCount(save);
    }

    private static boolean holdsSurfaceView(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child instanceof SurfaceView || child instanceof TextureView) return true;
            if (child instanceof ViewGroup cg && holdsSurfaceView(cg)) return true;
        }
        return false;
    }

    private static boolean isAncestorOf(View potentialAncestor, View target) {
        if (potentialAncestor == null || target == null) return false;
        ViewParent p = target.getParent();
        while (p instanceof View v) {
            if (v == potentialAncestor) return true;
            p = v.getParent();
        }
        return false;
    }

    private static boolean computeSpringIndicator(
            CapsuleAccess access,
            GlassState state,
            View pivotBar,
            RectF capsule,
            float capsuleRadius,
            float density
    ) {
        if (!LiquidGlassSettings.bubbleIndicator || draggingLens) {
            return false;
        }
        View tab = access.patch_lg_getSelectedTabView();
        if (tab == null || tab.getVisibility() != View.VISIBLE || tab.getWidth() <= 0) {
            return false;
        }

        // Convert tab center into pivotBar space so detached-search translation/scale stays aligned!
        float tabLeft = getLeftIn(tab, pivotBar);
        if (Float.isNaN(tabLeft)) return false;
        float tabW = tab.getWidth();
        if (tab.getParent() instanceof View parent) {
            tabW *= parent.getScaleX();
        }

        float inset = INDICATOR_INSET_DP * density;
        float maxWidth = INDICATOR_MAX_WIDTH_DP * density;
        float top = Math.max(capsule.top, access.patch_lg_getIndicatorTop(capsule));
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

    private static boolean isSystemDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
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
            } catch (Throwable ignored) {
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
