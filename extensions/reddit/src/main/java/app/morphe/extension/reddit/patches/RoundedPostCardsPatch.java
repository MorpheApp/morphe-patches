/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.res.Resources;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ComposeCanvas;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import kotlin.jvm.functions.Function1;

@SuppressWarnings("unused")
public final class RoundedPostCardsPatch {

    /**
     * Feed list composable owner holding the FeedType field.
     */
    public interface FeedListOwner {
        // Method is added during patching.
        @Nullable
        Object patch_getFeedType();
    }

    /**
     * Compose Modifier additions for rounded post cards and stacked deck transforms.
     */
    public interface CardModifier {
        // Methods are added during patching.
        Object patch_graphicsLayer(Function1<?, ?> block);

        Object patch_onGloballyPositioned(Function1<?, ?> callback);

        Object patch_wrapContentHeight(Object align, boolean unbounded);

        Object patch_requiredHeight(float heightDp);

        Object patch_then(Object other);
    }

    /**
     * Compose LazyListState of a feed. Interface added during patching.
     */
    public interface ListState {
        // Method is added during patching.
        float patch_scrollBy(float delta);
    }

    /**
     * Compose LayoutCoordinates.
     */
    public interface LayoutCoordinates {
        // Methods are added during patching.
        @Nullable
        Object patch_getParentCoords();

        long patch_localPositionOf(Object child, long relativeToLocal);

        boolean patch_isAttached();

        long patch_getSize();
    }

    /**
     * Compose GraphicsLayerScope.
     */
    public interface GraphicsLayerScope {
        // Methods are added during patching.
        void patch_setScaleX(float scaleX);

        void patch_setScaleY(float scaleY);

        void patch_setAlpha(float alpha);

        void patch_setTranslationY(float translationY);

        void patch_setShadowElevation(float shadowElevation);

        void patch_setShape(Object shape);

        void patch_setClip(boolean clip);

        void patch_setRenderEffect(@Nullable Object effect);
    }

    private static final boolean ENABLED = Settings.FEED_CARDS.get();
    private static final boolean STACKED = ENABLED && Settings.FEED_CARDS_STACKED.get();
    private static final float DIM_MAX = STACKED
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_DIM_AMOUNT) / 100f
            : 0f;
    private static final int BLUR_DP = (STACKED && Build.VERSION.SDK_INT >= 31)
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_BLUR_AMOUNT)
            : 0;
    private static final int DECK_CARDS =
            STACKED ? Math.max(1, Math.min(5, SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_COUNT))) : 3;
    private static final int CORNER_DP =
            ENABLED ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_CORNER) : 0;
    private static final int SPACING_DP =
            ENABLED ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_SPACING) : 0;

    private static final int SHADOW_DP = 6;
    private static final int TRAVEL_DP = 160;
    private static final float MIN_SCALE = 0.94f;
    private static final float MIN_ALPHA = 0.55f;
    private static final int PEEK_DP = 58;
    private static final int BOTTOM_INSET_DP = 88;
    private static final int EXTRA_DP = 2500;
    private static final float DENSITY = Resources.getSystem().getDisplayMetrics().density;
    private static final float SHADOW_BLUR_DP = 10f;
    private static final float SHADOW_OFFSET_DP = 3f;
    private static final float SHADOW_SIDE_INSET_DP = 2f;
    private static final int SHADOW_ALPHA_LIGHT = 70;
    private static final int SHADOW_ALPHA_DARK = 170;
    private static final double LUMINANCE_THRESHOLD = 0.5;
    private static final float LIGHT_CARD_FACTOR = 0.95f;
    private static final float DARK_CARD_LIFT = 0.09f;
    private static final float PROGRESS_EPSILON = 0.002f;
    private static final float SHIFT_EPSILON_PX = 0.5f;
    private static final long SCROLL_DURATION_MS = 350L;
    private static final int MAX_BLUR_SLIDER_DP = 8;

    private static final Paint SHADOW_PAINT = createShadowPaint();
    private static final Paint DIM_PAINT = createDimPaint();
    private static final Path SHADOW_PATH = new Path();
    private static final RectF SHADOW_RECT = new RectF();
    private static final Object[] BLUR_CACHE =
            new Object[Math.max(1, Math.round(MAX_BLUR_SLIDER_DP * DENSITY)) + 1];
    private static final CardElevationBlock CARD_ELEVATION_BLOCK = new CardElevationBlock();
    private static final IdentityHashMap<Object, PositionCallback> LIVE = new IdentityHashMap<>();
    private static final IdentityHashMap<Object, ListPositionCallback> LISTS = new IdentityHashMap<>();
    private static final Map<Window, Boolean> WRAPPED_WINDOWS = new WeakHashMap<>();
    private static final Set<String> DECK_FEEDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("HOME", "POPULAR", "LATEST", "NEWS", "FOLLOWING")));

    private static volatile Object cachedShape;
    private static volatile boolean deckFeed;
    private static volatile boolean listDeck;
    private static volatile boolean darkCards;
    private static float lastRootW;
    @Nullable
    private static PositionCallback touchedCard;
    @Nullable
    private static PendingTap pending;
    @Nullable
    private static ValueAnimator scrollAnimator;

    private RoundedPostCardsPatch() {
    }

    private static Paint createShadowPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.BLACK);
        paint.setMaskFilter(new BlurMaskFilter(SHADOW_BLUR_DP * DENSITY, BlurMaskFilter.Blur.NORMAL));
        return paint;
    }

    private static Paint createDimPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.FILL);
        return paint;
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean isEnabled() {
        return ENABLED;
    }

    static boolean isTrackingFeeds() {
        return STACKED;
    }

    /**
     * Injection point.
     */
    public static void onMainActivityResumed(@Nullable Activity activity) {
        if (activity == null || !STACKED) {
            return;
        }
        try {
            installWindowCallback(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityResumed failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object outerModifier(@Nullable Object modifier) {
        if (!ENABLED || modifier == null) {
            return modifier;
        }
        try {
            Object current = modifier;
            if (SPACING_DP > 0) {
                final float horizontal = (float) SPACING_DP;
                final float vertical = horizontal / 2f;
                Object padded = ((ComposeUtils.Modifier) current)
                        .patch_padding(horizontal, vertical, horizontal, vertical);
                if (padded == null) {
                    return modifier;
                }
                current = padded;
            }
            if (!STACKED || !deckFeed) {
                Object elevated = ((CardModifier) current).patch_graphicsLayer(CARD_ELEVATION_BLOCK);
                return elevated != null ? elevated : current;
            }
            Object progressState = ComposeUtils.newMutableState(0f);
            Object shiftState = ComposeUtils.newMutableState(0f);
            Object visibleState = ComposeUtils.newMutableState(1f);
            Object shadowState = ComposeUtils.newMutableState(0f);
            Object depthState = ComposeUtils.newMutableState(0f);
            if (progressState == null
                    || shiftState == null
                    || visibleState == null
                    || shadowState == null
                    || depthState == null) {
                return modifier;
            }
            PositionCallback cb =
                    new PositionCallback(progressState, shiftState, visibleState, shadowState, depthState);
            // Measure outside the graphics layer so the layer's own transform does not affect top.
            Object positioned = ((CardModifier) current).patch_onGloballyPositioned(cb);
            if (positioned == null) {
                return modifier;
            }
            Object layered = ((CardModifier) positioned).patch_graphicsLayer(
                    new StackLayerBlock(progressState, shiftState, visibleState));
            if (layered == null) {
                return modifier;
            }
            Object shadowed = ((ComposeUtils.Modifier) layered).patch_drawWithContent(
                    new CardShadowDraw(shadowState, depthState));
            Object result = shadowed != null ? shadowed : layered;
            if (BLUR_DP > 0) {
                Object blurred = ((CardModifier) result).patch_graphicsLayer(
                        new StackBlurBlock(depthState));
                if (blurred != null) {
                    result = blurred;
                }
            }
            return touchFilter(result, new CardTouch(cb));
        } catch (Exception ex) {
            Logger.printException(() -> "outerModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static Object cardShape(Object rect) {
        if (!ENABLED || CORNER_DP <= 0) {
            return rect;
        }
        try {
            Object shape = getShape();
            return shape != null ? shape : rect;
        } catch (Exception ex) {
            Logger.printException(() -> "cardShape failure", ex);
            return rect;
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object clipCard(@Nullable Object modifier) {
        if (!ENABLED || modifier == null || CORNER_DP <= 0) {
            return modifier;
        }
        try {
            Object shape = getShape();
            if (shape == null) {
                return modifier;
            }
            Object clipped = ((ComposeUtils.Modifier) modifier).patch_clip(shape);
            return clipped != null ? clipped : modifier;
        } catch (Exception ex) {
            Logger.printException(() -> "clipCard failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static long cardColor(long color) {
        if (!ENABLED || (color & 0x3FL) != 0L) {
            return color;
        }
        try {
            final int argb = (int) (color >>> 32);
            final int a = (argb >>> 24) & 0xFF;
            if (a == 0) {
                return color;
            }
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            final double luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
            darkCards = luminance <= LUMINANCE_THRESHOLD;
            if (luminance > LUMINANCE_THRESHOLD) {
                r = Math.round(r * LIGHT_CARD_FACTOR);
                g = Math.round(g * LIGHT_CARD_FACTOR);
                b = Math.round(b * LIGHT_CARD_FACTOR);
            } else {
                r = Math.round(r + (255 - r) * DARK_CARD_LIFT);
                g = Math.round(g + (255 - g) * DARK_CARD_LIFT);
                b = Math.round(b + (255 - b) * DARK_CARD_LIFT);
            }
            final int out = (a << 24) | (r << 16) | (g << 8) | b;
            return ((long) out) << 32;
        } catch (Exception ex) {
            Logger.printException(() -> "cardColor failure", ex);
            return color;
        }
    }

    /**
     * Injection point.
     */
    public static boolean hideDivider() {
        return ENABLED;
    }

    /**
     * Injection point.
     */
    public static int arrangementGivenMask(int mask) {
        return mask & ~0x10;
    }

    /**
     * Injection point.
     */
    public static float feedSpacingDp(@Nullable Object owner) {
        if (!STACKED) {
            deckFeed = false;
            listDeck = false;
            return 0f;
        }
        try {
            Object feedType = owner != null ? ((FeedListOwner) owner).patch_getFeedType() : null;
            if (feedType instanceof Enum<?> feedEnum) {
                String name = feedEnum.name();
                final boolean isDeck = DECK_FEEDS.contains(name);
                listDeck = isDeck;
                if (!"PDP".equals(name)) {
                    deckFeed = isDeck;
                }
            } else {
                listDeck = false;
                deckFeed = false;
            }
            return 0f;
        } catch (Exception ex) {
            Logger.printException(() -> "feedSpacingDp failure", ex);
            deckFeed = false;
            listDeck = false;
            return 0f;
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object feedListModifier(@Nullable Object modifier) {
        if (!listDeck || modifier == null) {
            return modifier;
        }
        try {
            Object align = newBiasVertical(-1f);
            if (align == null) {
                return modifier;
            }
            // Extend LazyColumn max height past the screen so off-screen deck cards stay composed.
            Object wrapped = ((CardModifier) modifier).patch_wrapContentHeight(align, true);
            if (wrapped == null) {
                return modifier;
            }
            final float screenHeightDp = Resources.getSystem().getDisplayMetrics().heightPixels / DENSITY;
            Object sized = ((CardModifier) wrapped).patch_requiredHeight(screenHeightDp + EXTRA_DP);
            if (sized == null) {
                return modifier;
            }
            Object positioned = ((CardModifier) sized).patch_onGloballyPositioned(new ListPositionCallback());
            return positioned != null ? positioned : sized;
        } catch (Exception ex) {
            Logger.printException(() -> "feedListModifier failure", ex);
            return modifier;
        }
    }

    @Nullable
    private static Object getShape() {
        if (CORNER_DP <= 0) {
            return null;
        }
        Object shape = cachedShape;
        if (shape == null) {
            shape = newRoundedCornerShape((float) CORNER_DP);
            if (shape != null) {
                cachedShape = shape;
            }
        }
        return shape;
    }

    /**
     * Tracks a card's root coordinates and updates its scroll progress and stacked deck position.
     */
    private static final class PositionCallback implements Function1<Object, Object> {
        private final Object progressState;
        private final Object shiftState;
        private final Object visibleState;
        private final Object shadowState;
        private final Object depthState;
        private Object root;
        private Object coords;
        private float topPx;
        private float leftPx;
        private boolean hasPos;
        private float lastProgress;
        private float lastShift;
        private float lastVisible = 1f;
        private float lastShadow;
        private float lastDepth;
        private float stripTop = Float.NaN;

        PositionCallback(
                Object progressState,
                Object shiftState,
                Object visibleState,
                Object shadowState,
                Object depthState) {
            this.progressState = progressState;
            this.shiftState = shiftState;
            this.visibleState = visibleState;
            this.shadowState = shadowState;
            this.depthState = depthState;
        }

        @Override
        public Object invoke(@Nullable Object rawCoords) {
            if (rawCoords == null) {
                return null;
            }
            try {
                LayoutCoordinates coords = (LayoutCoordinates) rawCoords;
                if (this.coords != null && this.coords != coords && LIVE.get(this.coords) == this) {
                    LIVE.remove(this.coords);
                }
                this.coords = coords;
                LIVE.put(coords, this);
                if (root == null) {
                    root = findRootCoords(coords);
                }
                final long rSize = ((LayoutCoordinates) root).patch_getSize();
                final float rootW = (float) (int) (rSize >>> 32);
                final float rootH = (float) (int) (rSize & 0xFFFFFFFFL);
                final long pos = ((LayoutCoordinates) root).patch_localPositionOf(coords, 0L);
                leftPx = ComposeUtils.unpackFirst(pos);
                topPx = ComposeUtils.unpackSecond(pos);
                hasPos = true;
                updateProgress();
                relayout(root, rootW, rootH);
            } catch (Exception ex) {
                Logger.printException(() -> "PositionCallback failure", ex);
            }
            return null;
        }

        private void updateProgress() {
            final float travel = TRAVEL_DP * DENSITY;
            float progress = travel > 0f ? -topPx / travel : 0f;
            if (!(progress > 0f)) {
                progress = 0f;
            } else if (progress > 1f) {
                progress = 1f;
            }
            if (Math.abs(progress - lastProgress) >= PROGRESS_EPSILON) {
                lastProgress = progress;
                ((MutableState) progressState).patch_setValue(Float.valueOf(progress));
            }
        }

        void writeDeck(float shift, float visible, float shadow, float depth) {
            if (Math.abs(shift - lastShift) >= SHIFT_EPSILON_PX) {
                lastShift = shift;
                ((MutableState) shiftState).patch_setValue(Float.valueOf(shift));
            }
            if (visible != lastVisible) {
                lastVisible = visible;
                ((MutableState) visibleState).patch_setValue(Float.valueOf(visible));
            }
            if (shadow != lastShadow) {
                lastShadow = shadow;
                ((MutableState) shadowState).patch_setValue(Float.valueOf(shadow));
            }
            if (depth != lastDepth) {
                lastDepth = depth;
                ((MutableState) depthState).patch_setValue(Float.valueOf(depth));
            }
        }

        void clearStripZone() {
            stripTop = Float.NaN;
        }
    }

    private static Object findRootCoords(Object coords) {
        Object curr = coords;
        while (true) {
            Object parent = ((LayoutCoordinates) curr).patch_getParentCoords();
            if (parent == null) {
                return curr;
            }
            curr = parent;
        }
    }

    private static void relayout(Object root, float rootW, float rootH) {
        if (rootH <= 0f || rootW <= 0f) {
            return;
        }
        lastRootW = rootW;
        final float peek = PEEK_DP * DENSITY;
        final float deckTop = rootH - BOTTOM_INSET_DP * DENSITY - DECK_CARDS * peek;
        List<PositionCallback> candidates = collectCandidates(root, rootW);
        Collections.sort(candidates, (a, b) -> Float.compare(a.topPx, b.topPx));
        int rank = 0;
        float d0 = 0f;
        for (int i = 0; i < candidates.size(); i++) {
            PositionCallback cb = candidates.get(i);
            if (cb.topPx <= deckTop) {
                cb.writeDeck(0f, 1f, 0f, 0f);
                cb.clearStripZone();
            } else {
                if (rank == 0) {
                    d0 = cb.topPx - deckTop;
                }
                final float display;
                final float visible;
                if (rank == DECK_CARDS) {
                    // The next card rises from below the screen at scroll speed into the bottom slot.
                    final float slot = deckTop + DECK_CARDS * peek;
                    display = Math.min(rootH, slot + d0);
                    visible = 1f;
                } else {
                    display = deckTop + Math.min(d0, peek) + rank * peek;
                    visible = rank < DECK_CARDS ? 1f : 0f;
                }
                final boolean isStrip =
                        rank <= DECK_CARDS
                                && (rank > 0 || d0 > peek)
                                && display > deckTop + 1f
                                && display < rootH;
                final float shadow = isStrip ? 1f : 0f;
                final float stackSpan = DECK_CARDS * peek;
                float depth = stackSpan > 0f ? (display - deckTop) / stackSpan : 0f;
                if (depth < 0f) {
                    depth = 0f;
                } else if (depth > 1f) {
                    depth = 1f;
                }
                cb.writeDeck(display - cb.topPx, visible, shadow, depth);
                if (isStrip) {
                    cb.stripTop = display;
                } else {
                    cb.clearStripZone();
                }
                rank++;
            }
        }
    }

    private static List<PositionCallback> collectCandidates(Object root, float rootW) {
        List<PositionCallback> candidates = new ArrayList<>();
        final float halfW = rootW * 0.5f;
        Iterator<Map.Entry<Object, PositionCallback>> it = LIVE.entrySet().iterator();
        while (it.hasNext()) {
            PositionCallback cb = it.next().getValue();
            if (cb.coords == null || !isAttachedSafe(cb.coords)) {
                it.remove();
                continue;
            }
            if (cb.root != root) {
                if (!isAttachedSafe(cb.root)) {
                    it.remove();
                }
                continue;
            }
            if (cb.hasPos && cb.leftPx > -halfW && cb.leftPx < halfW) {
                candidates.add(cb);
            } else {
                cb.writeDeck(0f, 1f, 0f, 0f);
                cb.clearStripZone();
            }
        }
        return candidates;
    }

    private static boolean isAttachedSafe(@Nullable Object coords) {
        if (coords == null) {
            return false;
        }
        try {
            return ((LayoutCoordinates) coords).patch_isAttached();
        } catch (Exception ex) {
            Logger.printException(() -> "isAttachedSafe failure", ex);
            return false;
        }
    }

    /**
     * Applies scale, alpha, translation, and shadow elevation to a card's graphics layer.
     */
    private static final class StackLayerBlock implements Function1<Object, Object> {
        private final Object progressState;
        private final Object shiftState;
        private final Object visibleState;

        StackLayerBlock(
                Object progressState,
                Object shiftState,
                Object visibleState) {
            this.progressState = progressState;
            this.shiftState = shiftState;
            this.visibleState = visibleState;
        }

        @Override
        public Object invoke(@Nullable Object rawScope) {
            if (rawScope == null) {
                return null;
            }
            try {
                GraphicsLayerScope scope = (GraphicsLayerScope) rawScope;
                // Reading states inside the layer block subscribes the draw phase to scroll updates.
                final float p = readFloatState(progressState, 0f);
                final float shift = readFloatState(shiftState, 0f);
                final float visible = readFloatState(visibleState, 1f);
                final float scale = 1f - (1f - MIN_SCALE) * p;
                final float alpha = (1f - (1f - MIN_ALPHA) * p) * visible;
                scope.patch_setScaleX(scale);
                scope.patch_setScaleY(scale);
                scope.patch_setAlpha(alpha);
                scope.patch_setTranslationY(shift);
                scope.patch_setShadowElevation(SHADOW_DP * DENSITY);
                Object shape = getShape();
                if (shape != null) {
                    scope.patch_setShape(shape);
                }
                scope.patch_setClip(false);
            } catch (Exception ex) {
                Logger.printException(() -> "StackLayerBlock failure", ex);
            }
            return null;
        }
    }

    /**
     * Applies a shape-clipped blur effect to a stacked card's inner graphics layer.
     */
    private static final class StackBlurBlock implements Function1<Object, Object> {
        private final Object depthState;

        StackBlurBlock(Object depthState) {
            this.depthState = depthState;
        }

        @Override
        public Object invoke(@Nullable Object rawScope) {
            if (rawScope == null) {
                return null;
            }
            try {
                GraphicsLayerScope scope = (GraphicsLayerScope) rawScope;
                final float depth = readFloatState(depthState, 0f);
                Object shape = getShape();
                if (shape != null) {
                    scope.patch_setShape(shape);
                }
                scope.patch_setClip(true);
                scope.patch_setRenderEffect(blurFor(depth));
            } catch (Exception ex) {
                Logger.printException(() -> "StackBlurBlock failure", ex);
            }
            return null;
        }
    }

    /**
     * Applies elevation shadow to plain rounded cards without stack transforms.
     */
    private static final class CardElevationBlock implements Function1<Object, Object> {
        @Override
        public Object invoke(@Nullable Object rawScope) {
            if (rawScope == null) {
                return null;
            }
            try {
                GraphicsLayerScope scope = (GraphicsLayerScope) rawScope;
                scope.patch_setShadowElevation(SHADOW_DP * DENSITY);
                Object shape = getShape();
                if (shape != null) {
                    scope.patch_setShape(shape);
                }
                scope.patch_setClip(false);
            } catch (Exception ex) {
                Logger.printException(() -> "CardElevationBlock failure", ex);
            }
            return null;
        }
    }

    /**
     * Draws a soft top-edge shadow behind stacked deck cards before drawing card content.
     */
    private static final class CardShadowDraw implements Function1<Object, Object> {
        private final Object shadowState;
        private final Object depthState;

        CardShadowDraw(Object shadowState, Object depthState) {
            this.shadowState = shadowState;
            this.depthState = depthState;
        }

        @Override
        public Object invoke(@Nullable Object rawScope) {
            if (rawScope == null) {
                return null;
            }
            ContentDrawScope scope = null;
            float depth = 0f;
            try {
                scope = (ContentDrawScope) rawScope;
                if (DIM_MAX > 0f) {
                    // Reading depth inside the draw block subscribes it to depth changes.
                    depth = readFloatState(depthState, 0f);
                }
                if (readFloatState(shadowState, 0f) > 0f) {
                    final long size = scope.patch_getSize();
                    final float w = ComposeUtils.unpackFirst(size);
                    final float h = ComposeUtils.unpackSecond(size);
                    final float inset = SHADOW_SIDE_INSET_DP * DENSITY;
                    if (w > inset * 2f && h > 0f) {
                        ComposeCanvas composeC = scope.patch_getCanvas();
                        Canvas c = composeC != null ? composeC.patch_getNativeCanvas() : null;
                        if (c != null) {
                            final float r = CORNER_DP * DENSITY;
                            final float blur = SHADOW_BLUR_DP * DENSITY;
                            final float offset = SHADOW_OFFSET_DP * DENSITY;
                            SHADOW_PAINT.setAlpha(darkCards ? SHADOW_ALPHA_DARK : SHADOW_ALPHA_LIGHT);
                            final int saveCount = c.save();
                            try {
                                c.clipRect(-2f * blur, -3f * blur, w + 2f * blur, r + blur);
                                SHADOW_PATH.reset();
                                SHADOW_RECT.set(0f, 0f, w, h);
                                SHADOW_PATH.addRoundRect(SHADOW_RECT, r, r, Path.Direction.CW);
                                c.clipOutPath(SHADOW_PATH);
                                SHADOW_RECT.set(inset, -offset, w - inset, 2f * r + blur);
                                c.drawRoundRect(SHADOW_RECT, r, r, SHADOW_PAINT);
                            } finally {
                                c.restoreToCount(saveCount);
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "CardShadowDraw failure", ex);
            } finally {
                if (scope != null) {
                    scope.patch_drawContent();
                    if (DIM_MAX > 0f && depth > 0f) {
                        drawCardDim(scope, depth);
                    }
                }
            }
            return null;
        }
    }

    private static void drawCardDim(ContentDrawScope scope, float depth) {
        try {
            final long size = scope.patch_getSize();
            final float w = ComposeUtils.unpackFirst(size);
            final float h = ComposeUtils.unpackSecond(size);
            if (w <= 0f || h <= 0f) {
                return;
            }
            ComposeCanvas composeC = scope.patch_getCanvas();
            Canvas c = composeC != null ? composeC.patch_getNativeCanvas() : null;
            if (c == null) {
                return;
            }
            final float r = CORNER_DP * DENSITY;
            DIM_PAINT.setColor(darkCards ? Color.BLACK : Color.WHITE);
            DIM_PAINT.setAlpha(Math.round(255 * DIM_MAX * depth));
            SHADOW_RECT.set(0f, 0f, w, h);
            c.drawRoundRect(SHADOW_RECT, r, r, DIM_PAINT);
        } catch (Exception ex) {
            Logger.printException(() -> "drawCardDim failure", ex);
        }
    }

    @Nullable
    private static Object blurFor(float depth) {
        if (!(depth > 0f)) {
            return null;
        }
        try {
            int r = Math.round(BLUR_DP * DENSITY * depth);
            if (r <= 0) {
                return null;
            }
            if (r >= BLUR_CACHE.length) {
                r = BLUR_CACHE.length - 1;
            }
            Object effect = BLUR_CACHE[r];
            if (effect == null) {
                effect = newBlurEffect((float) r, (float) r);
                if (effect != null) {
                    BLUR_CACHE[r] = effect;
                }
            }
            return effect;
        } catch (Exception ex) {
            Logger.printException(() -> "blurFor failure", ex);
            return null;
        }
    }

    /**
     * BlurEffect(radiusX, radiusY, TileMode.Clamp).
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newBlurEffect(float radiusX, float radiusY) {
        return null; // Modified during patching.
    }

    private static float readFloatState(Object state, float fallback) {
        Object raw = ((MutableState) state).patch_getValue();
        return raw instanceof Number number ? number.floatValue() : fallback;
    }

    /**
     * RoundedCornerShape(radius, radius, radius, radius, 0).
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object newRoundedCornerShape(float radius) {
        return null; // Modified during patching.
    }

    /**
     * BiasAlignment.Vertical(bias).
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object newBiasVertical(float bias) {
        return null; // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newTouchFilter(Function1<?, ?> handler) {
        return null; // Modified during patching.
    }

    private static Object touchFilter(Object modifier, Function1<?, ?> fn) {
        try {
            Object elem = newTouchFilter(fn);
            if (elem == null) {
                return modifier;
            }
            Object out = ((CardModifier) modifier).patch_then(elem);
            return out != null ? out : modifier;
        } catch (Exception ex) {
            Logger.printException(() -> "touchFilter failure", ex);
            return modifier;
        }
    }

    private static final class CardTouch implements Function1<Object, Object> {
        private final PositionCallback cb;

        CardTouch(PositionCallback cb) {
            this.cb = cb;
        }

        @Override
        public Object invoke(@Nullable Object rawEvent) {
            try {
                if (rawEvent instanceof MotionEvent ev
                        && ev.getActionMasked() == MotionEvent.ACTION_DOWN
                        && !Float.isNaN(cb.stripTop)) {
                    touchedCard = cb;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "CardTouch failure", ex);
            }
            return Boolean.FALSE;
        }
    }

    private static final class ListPositionCallback implements Function1<Object, Object> {
        private Object root;
        private Object coords;
        private float leftPx;
        private float topPx;
        private boolean hasPos;

        @Override
        public Object invoke(@Nullable Object rawCoords) {
            if (rawCoords == null) {
                return null;
            }
            try {
                LayoutCoordinates coords = (LayoutCoordinates) rawCoords;
                if (this.coords != null && this.coords != coords && LISTS.get(this.coords) == this) {
                    LISTS.remove(this.coords);
                }
                this.coords = coords;
                LISTS.put(coords, this);
                pruneDetachedLists();
                if (root == null) {
                    root = findRootCoords(coords);
                }
                final long pos = ((LayoutCoordinates) root).patch_localPositionOf(coords, 0L);
                leftPx = ComposeUtils.unpackFirst(pos);
                topPx = ComposeUtils.unpackSecond(pos);
                hasPos = true;
            } catch (Exception ex) {
                Logger.printException(() -> "ListPositionCallback failure", ex);
            }
            return null;
        }
    }

    private static void pruneDetachedLists() {
        Iterator<Map.Entry<Object, ListPositionCallback>> it = LISTS.entrySet().iterator();
        while (it.hasNext()) {
            ListPositionCallback cb = it.next().getValue();
            if (cb.coords == null
                    || !isAttachedSafe(cb.coords)
                    || (cb.root != null && !isAttachedSafe(cb.root))) {
                it.remove();
            }
        }
    }

    @Nullable
    private static ListPositionCallback findListForRoot(@Nullable Object root) {
        if (root == null) {
            return null;
        }
        ListPositionCallback preferred = null;
        ListPositionCallback fallback = null;
        final float halfW = lastRootW * 0.5f;
        Iterator<Map.Entry<Object, ListPositionCallback>> it = LISTS.entrySet().iterator();
        while (it.hasNext()) {
            ListPositionCallback cb = it.next().getValue();
            if (cb.coords == null || !isAttachedSafe(cb.coords)) {
                it.remove();
                continue;
            }
            if (cb.root != root) {
                if (!isAttachedSafe(cb.root)) {
                    it.remove();
                }
                continue;
            }
            if (cb.hasPos) {
                if (lastRootW <= 0f || (cb.leftPx > -halfW && cb.leftPx < halfW)) {
                    preferred = cb;
                } else {
                    fallback = cb;
                }
            }
        }
        return preferred != null ? preferred : fallback;
    }

    private static final class PendingTap {
        final PositionCallback cb;
        final float downX;
        final float downY;
        final long downTime;

        PendingTap(PositionCallback cb, float downX, float downY, long downTime) {
            this.cb = cb;
            this.downX = downX;
            this.downY = downY;
            this.downTime = downTime;
        }
    }

    private static void installWindowCallback(Activity activity) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        synchronized (WRAPPED_WINDOWS) {
            if (WRAPPED_WINDOWS.containsKey(window)) {
                return;
            }
            Window.Callback orig = window.getCallback();
            if (orig == null) {
                return;
            }
            if (Proxy.isProxyClass(orig.getClass())
                    && Proxy.getInvocationHandler(orig) instanceof StackWindowCallbackHandler) {
                WRAPPED_WINDOWS.put(window, Boolean.TRUE);
                return;
            }
            Window.Callback proxy = (Window.Callback) Proxy.newProxyInstance(
                    Window.Callback.class.getClassLoader(),
                    new Class<?>[] {Window.Callback.class},
                    new StackWindowCallbackHandler(window, orig));
            window.setCallback(proxy);
            WRAPPED_WINDOWS.put(window, Boolean.TRUE);
        }
    }

    private static final class StackWindowCallbackHandler implements InvocationHandler {
        private final WeakReference<Window> windowRef;
        private final Window.Callback orig;

        StackWindowCallbackHandler(Window window, Window.Callback orig) {
            this.windowRef = new WeakReference<>(window);
            this.orig = orig;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("equals".equals(name) && args != null && args.length == 1) {
                return proxy == args[0];
            }
            if ("hashCode".equals(name) && (args == null || args.length == 0)) {
                return System.identityHashCode(proxy);
            }
            if ("dispatchTouchEvent".equals(name)
                    && args != null
                    && args.length == 1
                    && args[0] instanceof MotionEvent touchEv) {
                if (touchEv.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    final boolean singlePointer = touchEv.getPointerCount() == 1;
                    final float downX = touchEv.getX();
                    final float downY = touchEv.getY();
                    final long downTime = touchEv.getEventTime();
                    try {
                        cancelScrollAnimator();
                        pending = null;
                        touchedCard = null;
                    } catch (Exception ex) {
                        Logger.printException(() -> "dispatchTouchEvent reset failure", ex);
                        pending = null;
                        touchedCard = null;
                    }
                    final boolean handled = orig.dispatchTouchEvent(touchEv);
                    try {
                        PositionCallback hit = touchedCard;
                        touchedCard = null;
                        if (singlePointer && hit != null) {
                            pending = new PendingTap(hit, downX, downY, downTime);
                        }
                    } catch (Exception ex) {
                        Logger.printException(() -> "dispatchTouchEvent down failure", ex);
                        pending = null;
                        touchedCard = null;
                    }
                    return handled;
                }
                PendingTap tapToScroll = handleWindowTouch(windowRef.get(), touchEv);
                if (tapToScroll != null) {
                    // Replace UP with CANCEL so the card does not open after triggering a stack scroll.
                    MotionEvent cancel = MotionEvent.obtain(touchEv);
                    try {
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        orig.dispatchTouchEvent(cancel);
                    } finally {
                        cancel.recycle();
                    }
                    try {
                        startScrollToCard(tapToScroll.cb);
                    } catch (Exception ex) {
                        Logger.printException(() -> "startScrollToCard failure", ex);
                    }
                    return Boolean.TRUE;
                }
            }
            try {
                return method.invoke(orig, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
        }
    }

    @Nullable
    private static PendingTap handleWindowTouch(@Nullable Window window, MotionEvent ev) {
        try {
            final int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                if (pending != null) {
                    final float dx = ev.getX() - pending.downX;
                    final float dy = ev.getY() - pending.downY;
                    if (Math.hypot(dx, dy) > touchSlop(window)) {
                        pending = null;
                    }
                }
                return null;
            }
            if (action == MotionEvent.ACTION_UP) {
                PendingTap tap = pending;
                pending = null;
                if (tap != null) {
                    final long elapsed = ev.getEventTime() - tap.downTime;
                    final float dx = ev.getX() - tap.downX;
                    final float dy = ev.getY() - tap.downY;
                    if (elapsed < ViewConfiguration.getLongPressTimeout()
                            && Math.hypot(dx, dy) <= touchSlop(window)) {
                        return tap;
                    }
                }
                return null;
            }
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                pending = null;
                touchedCard = null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "handleWindowTouch failure", ex);
            pending = null;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static int touchSlop(@Nullable Window window) {
        View decor = window != null ? window.getDecorView() : null;
        return decor != null
                ? ViewConfiguration.get(decor.getContext()).getScaledTouchSlop()
                : ViewConfiguration.getTouchSlop();
    }

    private static void startScrollToCard(@Nullable PositionCallback card) {
        if (card == null || card.coords == null || !isAttachedSafe(card.coords)) {
            return;
        }
        ListPositionCallback list = findListForRoot(card.root);
        if (list == null) {
            return;
        }
        Object state = FeedHookPatch.findOnScreenFeedState();
        if (!(state instanceof ListState listState)) {
            return;
        }
        final float delta = card.topPx - list.topPx;
        if (delta <= 0f) {
            return;
        }
        cancelScrollAnimator();
        ValueAnimator animator = ValueAnimator.ofFloat(0f, delta);
        animator.setDuration(SCROLL_DURATION_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        float[] lastValue = new float[1];
        animator.addUpdateListener(anim -> {
            final float value = (Float) anim.getAnimatedValue();
            final float step = value - lastValue[0];
            lastValue[0] = value;
            if (step != 0f) {
                try {
                    listState.patch_scrollBy(step);
                } catch (Exception ex) {
                    Logger.printException(() -> "scrollBy failure", ex);
                    anim.cancel();
                }
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (scrollAnimator == animation) {
                    scrollAnimator = null;
                }
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                if (scrollAnimator == animation) {
                    scrollAnimator = null;
                }
            }
        });
        scrollAnimator = animator;
        animator.start();
    }

    private static void cancelScrollAnimator() {
        ValueAnimator anim = scrollAnimator;
        if (anim != null) {
            scrollAnimator = null;
            anim.cancel();
        }
    }
}
