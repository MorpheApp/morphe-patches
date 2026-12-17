/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;
import static app.morphe.extension.shared.StringRef.str;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.reddit.patches.HideViewedPostsPatch.ViewedPosts;
import app.morphe.extension.reddit.patches.QuickButtonsPatch.QuickButton;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/**
 * Adds card-like left and right swipe gestures to feed posts.
 * <p>
 * Function1 implementations must not be created during class init, because the settings
 * load this class and Function1 is obfuscated in Reddit 2026.10.0.
 */
@SuppressWarnings("unused")
public final class SwipePostsPatch {

    public enum SwipeAction {
        NONE(0, null, null, null),
        SAVE(0xFF2E7D32, "icon_save_fill", "morphe_swipe_posts_label_save",
                QuickButton.SAVE.getMenuLabelNames()),
        HIDE(0xFF546E7A, "icon_hide_fill", "morphe_swipe_posts_label_hide",
                QuickButton.HIDE.getMenuLabelNames()),
        VIEWED(0xFF00897B, "icon_show_fill", "morphe_swipe_posts_label_viewed",
                QuickButton.HIDE.getMenuLabelNames()),
        FOLLOW(0xFF3949AB, "icon_notifications_fill", "morphe_swipe_posts_label_follow",
                QuickButton.FOLLOW.getMenuLabelNames()),
        SHOW_FEWER(0xFFB26A00, "icon_downvote_fill", "morphe_swipe_posts_label_show_fewer",
                new String[]{"recommended_context_post_show_fewer"}),
        REPORT(0xFFC62828, "icon_report_fill", "morphe_swipe_posts_label_report",
                new String[]{"label_report_post", "action_report"}),
        MENU(0xFF455A64, "icon_overflow_horizontal_fill", "morphe_swipe_posts_label_menu",
                null);

        @ColorInt
        final int color;
        @Nullable
        final String iconName;
        @Nullable
        final String labelResName;
        @Nullable
        final String[] menuLabelNames;

        SwipeAction(@ColorInt int color, @Nullable String iconName,
                    @Nullable String labelResName, @Nullable String[] menuLabelNames) {
            this.color = color;
            this.iconName = iconName;
            this.labelResName = labelResName;
            this.menuLabelNames = menuLabelNames;
        }
    }

    public static final class SwipePostsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !HomeFeedTabsPatch.isPatchIncluded()
                    || Settings.DISABLE_HOME_FEED_SWIPE.get()
                    || !HomeFeedTabsPatch.showHomeFeedTabs();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.DISABLE_MODERN_HOME,
                    Settings.HOME_FEED_TABS,
                    Settings.DISABLE_HOME_FEED_SWIPE
            );
        }
    }

    /**
     * Compose Modifier. Interface added during patching.
     */
    public interface SwipeModifier {
        Object patch_swipeGraphicsLayer(Function1<?, ?> block);

        Object patch_swipeRequiredHeight(float heightDp);

        Object patch_swipeDraggable(Object state, Object onStarted, Object onStopped);
    }

    /**
     * Compose GraphicsLayerScope. Interface added during patching.
     */
    public interface SwipeLayerScope {
        void patch_setSwipeTranslationX(float translationX);

        void patch_setSwipeRotationZ(float rotationZ);
    }

    /**
     * Compose Offset (boxed). Interface added during patching.
     */
    public interface SwipeOffset {
        long patch_getPackedValue();
    }

    /**
     * Drag start or stop callback. The patch adds Compose's Function3 interface to it.
     */
    public static final class DragCallback {
        private final Card card;
        private final boolean start;

        DragCallback(Card card, boolean start) {
            this.card = card;
            this.start = start;
        }

        public void onCall(@Nullable Object value) {
            try {
                if (start) {
                    card.onDragStarted(value);
                } else {
                    card.onDragStopped(value);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "DragCallback failure", ex);
            }
        }
    }

    private static final float THRESHOLD_FRACTION = 0.35f;
    private static final float MAX_ROTATION_DEG = 4f;
    private static final float FLICK_VELOCITY_DP = 1000f;
    private static final float FLICK_MIN_OFFSET_DP = 48f;
    private static final float HIDE_OFFSCREEN_FACTOR = 1.2f;
    private static final long ANIM_DURATION_MS = 220L;

    private static final float ICON_CENTER_EDGE_DP = 44f;
    private static final float ICON_SIZE_DP = 28f;
    private static final float ICON_SCALE_BELOW = 0.85f;
    private static final float ICON_SCALE_ABOVE = 1.1f;
    private static final float VERTICAL_CLAMP_DP = 40f;
    private static final float LABEL_MARGIN_DP = 12f;
    private static final float LABEL_GAP_DP = 4f;
    private static final float TEXT_SIZE_SP = 13f;
    private static final float MIN_BACKDROP_ALPHA = 0.45f;
    private static final int MAX_ALPHA = 255;

    private static final int POST_HIDDEN_FROM_FEED_FLAG = 0x8;
    private static final long PENDING_TIMEOUT_MS = 10_000L;
    private static final int MAX_LOCALLY_REMOVED_IDS = 64;
    private static final String POST_ID_PREFIX = "t3_";

    private static final float DENSITY = Resources.getSystem().getDisplayMetrics().density;
    private static final DecelerateInterpolator DECELERATE = new DecelerateInterpolator();
    private static final Paint BG_PAINT = createBgPaint();
    private static final Paint TEXT_PAINT = createTextPaint();

    private static final Map<Object, Card> cards = new WeakHashMap<>();
    private static final Map<SwipeAction, Drawable> iconCache = new EnumMap<>(SwipeAction.class);
    private static final Map<SwipeAction, String> labelCache = new EnumMap<>(SwipeAction.class);
    private static final Set<String> locallyRemovedIds = ConcurrentHashMap.newKeySet();

    @Nullable
    private static Card activeCard;
    private static volatile long hidePendingTime;
    private static volatile long viewedPendingTime;

    private SwipePostsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isEnabled() {
        return Settings.SWIPE_POSTS.get() && Settings.SWIPE_POSTS.isAvailable();
    }

    private static Paint createBgPaint() {
        Paint paint = new Paint();
        paint.setStyle(Paint.Style.FILL);
        return paint;
    }

    private static Paint createTextPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP, Resources.getSystem().getDisplayMetrics()));
        return paint;
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newDraggableState(Function1<Float, Object> onDelta) {
        return null; // Modified during patching.
    }

    /**
     * Injection point. Wraps a feed post card's clickable modifier with swipe handling.
     */
    @Nullable
    public static Object swipeModifier(@Nullable Object modifier, @Nullable Object longClick) {
        if (modifier == null || longClick == null || !isEnabled()) {
            return modifier;
        }

        try {
            Card card = cards.get(longClick);
            if (card == null) {
                card = createCard(longClick);
                if (card == null) {
                    return modifier;
                }
                cards.put(longClick, card);
            }
            if (!card.actionRunning && card.collapse < 1f) {
                card.setCollapse(1f);
                card.setOffset(0f);
            }
            Object wrapped = modifier;
            final float collapse = readFloatState(card.collapseState, 1f);
            if (collapse < 1f && card.height > 0f) {
                Object sized = ((SwipeModifier) wrapped).patch_swipeRequiredHeight(
                        card.height * collapse / DENSITY);
                if (sized != null) {
                    wrapped = sized;
                }
            }
            Object drawn = ((Modifier) wrapped).patch_drawWithContent(card.backdrop);
            if (drawn == null) {
                return modifier;
            }
            Object dragged = ((SwipeModifier) drawn).patch_swipeDraggable(
                    card.dragState, card.onStarted, card.onStopped);
            if (dragged == null) {
                return modifier;
            }
            Object layered = ((SwipeModifier) dragged).patch_swipeGraphicsLayer(card.layer);
            return layered != null ? layered : modifier;
        } catch (Exception ex) {
            Logger.printException(() -> "swipeModifier failure", ex);
            return modifier;
        }
    }

    @Nullable
    private static Card createCard(Object longClick) {
        Object offsetRaw = ComposeUtils.newMutableState(0f);
        Object collapseRaw = ComposeUtils.newMutableState(1f);
        if (!(offsetRaw instanceof MutableState offsetState)
                || !(collapseRaw instanceof MutableState collapseState)) {
            return null;
        }
        Card card = new Card(longClick, offsetState, collapseState);
        Object dragState = newDraggableState(new DeltaCallback(card));
        if (dragState == null) {
            return null;
        }
        card.dragState = dragState;
        card.onStarted = new DragCallback(card, true);
        card.onStopped = new DragCallback(card, false);
        return card;
    }

    /**
     * Injection point. Clears the server-hide flag when a "Mark as viewed" swipe runs.
     */
    public static int getPostHiddenMask(@Nullable String linkId, int mask) {
        if (!isViewedPending()) {
            return mask;
        }

        try {
            String normalized = normalizePostId(linkId);
            if (normalized != null && !normalized.isEmpty()) {
                if (locallyRemovedIds.size() >= MAX_LOCALLY_REMOVED_IDS) {
                    locallyRemovedIds.clear();
                }
                locallyRemovedIds.add(normalized);
            }
            return mask & ~POST_HIDDEN_FROM_FEED_FLAG;
        } catch (Exception ex) {
            Logger.printException(() -> "getPostHiddenMask failure", ex);
            return mask;
        }
    }

    /**
     * Injection point. Keeps Hide in the post menu while a Hide or Mark as viewed swipe is running.
     */
    public static boolean isHideReplaced(boolean original) {
        return original && !isHidePending();
    }

    /**
     * Injection point. Drops the "Post hidden" placeholder row for locally removed posts.
     */
    public static void addFeedElement(@Nullable ArrayList<Object> list, @Nullable Object element) {
        if (list == null) {
            return;
        }
        try {
            if (!locallyRemovedIds.isEmpty()
                    && element instanceof HideViewedPostsPatch.FeedElement feedElement) {
                String normalized = normalizePostId(feedElement.getLinkId());
                if (normalized != null && locallyRemovedIds.remove(normalized)) {
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addFeedElement failure", ex);
        }
        list.add(element);
    }

    private static void markHidePending() {
        hidePendingTime = SystemClock.elapsedRealtime();
    }

    private static void clearHidePending() {
        hidePendingTime = 0;
    }

    private static void markViewedPending() {
        final long now = SystemClock.elapsedRealtime();
        hidePendingTime = now;
        viewedPendingTime = now;
    }

    private static void clearViewedPending() {
        hidePendingTime = 0;
        viewedPendingTime = 0;
    }

    private static boolean isHidePending() {
        final long start = hidePendingTime;
        return start != 0 && SystemClock.elapsedRealtime() - start <= PENDING_TIMEOUT_MS;
    }

    private static boolean isViewedPending() {
        final long start = viewedPendingTime;
        return start != 0 && SystemClock.elapsedRealtime() - start <= PENDING_TIMEOUT_MS;
    }

    @Nullable
    private static String normalizePostId(@Nullable String linkId) {
        if (linkId == null) {
            return null;
        }
        return linkId.startsWith(POST_ID_PREFIX) ? linkId.substring(POST_ID_PREFIX.length()) : linkId;
    }

    private static boolean isViewedActionAvailable() {
        return HideViewedPostsPatch.isPatchIncluded()
                && Settings.HIDE_VIEWED_POSTS.get() != ViewedPosts.OFF;
    }

    private static void recordOpened(@Nullable String linkId) {
        if (linkId != null && HideViewedPostsPatch.isPatchIncluded()) {
            HideViewedPostsPatch.onPostOpened(linkId);
        }
    }

    private static void performHaptic() {
        try {
            Activity activity = RedditActivityHook.getFrontActivity();
            Window window = activity != null ? activity.getWindow() : null;
            View decor = window != null ? window.getDecorView() : null;
            if (decor != null) {
                decor.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "performHaptic failure", ex);
        }
    }

    private static float extractOffsetY(@Nullable Object boxedOffset) {
        if (boxedOffset instanceof SwipeOffset offset) {
            return unpackSecond(offset.patch_getPackedValue());
        }
        return Float.NaN;
    }

    @Nullable
    private static Drawable getActionIcon(SwipeAction action) {
        if (iconCache.containsKey(action)) {
            return iconCache.get(action);
        }
        Context context = Utils.getContext();
        if (action.iconName == null || context == null) {
            return null;
        }
        Drawable tinted = null;
        final int resId = ResourceUtils.getDrawableIdentifier(action.iconName);
        if (resId != 0) {
            Drawable raw = context.getDrawable(resId);
            if (raw != null) {
                tinted = raw.mutate();
                tinted.setTint(Color.WHITE);
            }
        }
        iconCache.put(action, tinted);
        return tinted;
    }

    private static String getActionLabel(SwipeAction action) {
        String cached = labelCache.get(action);
        if (cached != null) {
            return cached;
        }
        if (action.labelResName == null) {
            return "";
        }
        String label = str(action.labelResName);
        labelCache.put(action, label);
        return label;
    }

    private static float readFloatState(MutableState state, float fallback) {
        Object raw = state.patch_getValue();
        return raw instanceof Number number ? number.floatValue() : fallback;
    }

    private static final class DeltaCallback implements Function1<Float, Object> {
        private final Card card;

        DeltaCallback(Card card) {
            this.card = card;
        }

        @Override
        @Nullable
        public Object invoke(Float delta) {
            try {
                if (delta != null) {
                    card.onDelta(delta);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "DeltaCallback failure", ex);
            }
            return null;
        }
    }

    private static final class CardLayerBlock implements Function1<SwipeLayerScope, Object> {
        private final Card card;

        CardLayerBlock(Card card) {
            this.card = card;
        }

        @Override
        @Nullable
        public Object invoke(SwipeLayerScope scope) {
            if (scope == null) {
                return null;
            }
            try {
                final float x = readFloatState(card.offsetState, 0f);
                scope.patch_setSwipeTranslationX(x);
                float rot = 0f;
                if (x != 0f && card.width > 0f) {
                    rot = MAX_ROTATION_DEG * x / card.width;
                    if (rot > MAX_ROTATION_DEG) {
                        rot = MAX_ROTATION_DEG;
                    } else if (rot < -MAX_ROTATION_DEG) {
                        rot = -MAX_ROTATION_DEG;
                    }
                }
                scope.patch_setSwipeRotationZ(rot);
            } catch (Exception ex) {
                Logger.printException(() -> "CardLayerBlock failure", ex);
            }
            return null;
        }
    }

    private static final class CardBackdrop implements Function1<ContentDrawScope, Object> {
        private final Card card;

        CardBackdrop(Card card) {
            this.card = card;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            if (scope == null) {
                return null;
            }
            try {
                final float x = readFloatState(card.offsetState, 0f);
                final long size = scope.patch_getSize();
                final float w = unpackFirst(size);
                final float h = unpackSecond(size);
                card.width = w;
                if (card.collapse >= 1f) {
                    card.height = h;
                }
                if (x != 0f && w > 0f && h > 0f) {
                    Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
                    if (canvas != null) {
                        drawBackdrop(canvas, card, x, w, h);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "CardBackdrop failure", ex);
            } finally {
                try {
                    scope.patch_drawContent();
                } catch (Exception ex) {
                    Logger.printException(() -> "CardBackdrop drawContent failure", ex);
                }
            }
            return null;
        }
    }

    private static void drawBackdrop(Canvas canvas, Card card, float x, float w, float h) {
        SwipeAction action = x > 0f ? card.rightAction : card.leftAction;
        if (action == null || action == SwipeAction.NONE) {
            return;
        }
        final float threshold = w * THRESHOLD_FRACTION;
        final float progress = threshold > 0f ? Math.min(1f, Math.abs(x) / threshold) : 0f;
        final float alphaFrac = MIN_BACKDROP_ALPHA + (1f - MIN_BACKDROP_ALPHA) * progress;
        BG_PAINT.setColor(action.color);
        BG_PAINT.setAlpha(Math.round(MAX_ALPHA * alphaFrac));
        canvas.drawRect(0f, 0f, w, h, BG_PAINT);

        final int saveCount = canvas.save();
        try {
            if (x > 0f) {
                canvas.clipRect(0f, 0f, Math.min(x, w), h);
            } else {
                canvas.clipRect(Math.max(0f, w + x), 0f, w, h);
            }
            final float edgeOffset = ICON_CENTER_EDGE_DP * DENSITY;
            final float iconCx = x > 0f ? edgeOffset : w - edgeOffset;
            final float clamp = Math.min(VERTICAL_CLAMP_DP * DENSITY, h * 0.5f);
            final float rawY = Float.isNaN(card.fingerY) ? h * 0.5f : card.fingerY;
            final float cy = Math.max(clamp, Math.min(h - clamp, rawY));
            final float scale = Math.abs(x) >= threshold ? ICON_SCALE_ABOVE : ICON_SCALE_BELOW;
            final float halfIcon = ICON_SIZE_DP * DENSITY * scale * 0.5f;

            Drawable icon = getActionIcon(action);
            if (icon != null) {
                icon.setBounds(
                        Math.round(iconCx - halfIcon),
                        Math.round(cy - halfIcon),
                        Math.round(iconCx + halfIcon),
                        Math.round(cy + halfIcon));
                icon.draw(canvas);
            }

            String label = getActionLabel(action);
            if (!label.isEmpty()) {
                final float margin = LABEL_MARGIN_DP * DENSITY;
                final float halfText = TEXT_PAINT.measureText(label) * 0.5f;
                float textCx = iconCx;
                if (textCx - halfText < margin) {
                    textCx = Math.min(w * 0.5f, margin + halfText);
                } else if (textCx + halfText > w - margin) {
                    textCx = Math.max(w * 0.5f, w - margin - halfText);
                }
                final float baseline = cy + halfIcon + LABEL_GAP_DP * DENSITY - TEXT_PAINT.ascent();
                canvas.drawText(label, textCx, baseline, TEXT_PAINT);
            }
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private static final class Card {
        final WeakReference<Object> longClickRef;
        final MutableState offsetState;
        final MutableState collapseState;
        final Function1<ContentDrawScope, Object> backdrop;
        final Function1<SwipeLayerScope, Object> layer;
        @Nullable
        Object dragState;
        @Nullable
        Object onStarted;
        @Nullable
        Object onStopped;
        float offset;
        float collapse = 1f;
        float width;
        float height;
        float fingerY = Float.NaN;
        boolean crossedThreshold;
        boolean actionRunning;
        SwipeAction rightAction = SwipeAction.NONE;
        SwipeAction leftAction = SwipeAction.NONE;
        @Nullable
        ValueAnimator animator;
        @Nullable
        ValueAnimator collapseAnimator;

        Card(Object longClick, MutableState offsetState, MutableState collapseState) {
            this.longClickRef = new WeakReference<>(longClick);
            this.offsetState = offsetState;
            this.collapseState = collapseState;
            this.backdrop = new CardBackdrop(this);
            this.layer = new CardLayerBlock(this);
        }

        void onDragStarted(@Nullable Object boxedOffset) {
            if (actionRunning) {
                return;
            }
            cancelAnimator(false);
            fingerY = extractOffsetY(boxedOffset);
            rightAction = Settings.SWIPE_POSTS_RIGHT.get();
            leftAction = Settings.SWIPE_POSTS_LEFT.get();
            if (activeCard != null && activeCard != this
                    && (activeCard.offset != 0f || activeCard.collapse < 1f)) {
                Card prev = activeCard;
                prev.actionRunning = false;
                if (prev.collapse < 1f) {
                    prev.animateCollapseTo(1f, null);
                }
                prev.animateTo(0f);
            }
            activeCard = this;
            final float threshold = width * THRESHOLD_FRACTION;
            crossedThreshold = threshold > 0f && Math.abs(offset) >= threshold;
        }

        void onDelta(float delta) {
            if (actionRunning) {
                return;
            }
            float next = offset + delta;
            if (next > 0f && rightAction == SwipeAction.NONE) {
                next = 0f;
            } else if (next < 0f && leftAction == SwipeAction.NONE) {
                next = 0f;
            }
            setOffset(next);
            final float threshold = width * THRESHOLD_FRACTION;
            if (threshold > 0f) {
                final boolean past = Math.abs(next) >= threshold;
                if (past != crossedThreshold) {
                    crossedThreshold = past;
                    performHaptic();
                }
            }
        }

        void onDragStopped(@Nullable Object boxedVelocity) {
            if (actionRunning) {
                return;
            }
            if (offset == 0f || width <= 0f) {
                animateTo(0f);
                return;
            }
            SwipeAction action = offset > 0f ? rightAction : leftAction;
            if (action == null || action == SwipeAction.NONE) {
                animateTo(0f);
                return;
            }
            final float absOffset = Math.abs(offset);
            final float threshold = width * THRESHOLD_FRACTION;
            final float vel = boxedVelocity instanceof Number number ? number.floatValue() : 0f;
            final boolean sameSign = (vel > 0f && offset > 0f) || (vel < 0f && offset < 0f);
            final boolean flick = sameSign
                    && Math.abs(vel) > FLICK_VELOCITY_DP * DENSITY
                    && absOffset >= FLICK_MIN_OFFSET_DP * DENSITY;
            if (absOffset < threshold && !flick) {
                animateTo(0f);
                return;
            }
            Object longClick = longClickRef.get();
            if (!(longClick instanceof Function0<?> openMenu)) {
                animateTo(0f);
                return;
            }
            triggerAction(openMenu, action);
        }

        private void triggerAction(Function0<?> openMenu, SwipeAction action) {
            if (action == SwipeAction.MENU) {
                animateTo(0f);
                try {
                    openMenu.invoke();
                } catch (Exception ex) {
                    Logger.printException(() -> "triggerAction menu failure", ex);
                }
                return;
            }
            if (action == SwipeAction.VIEWED) {
                if (!isViewedActionAvailable()) {
                    animateTo(0f);
                    Utils.showToastShort(str("morphe_swipe_posts_viewed_needs_hide"));
                    return;
                }
                actionRunning = true;
                final float offscreen = offset > 0f
                        ? width * HIDE_OFFSCREEN_FACTOR : -width * HIDE_OFFSCREEN_FACTOR;
                animateTo(offscreen, () -> animateCollapseTo(0f, () -> runViewedAction(openMenu)));
                return;
            }
            if (action == SwipeAction.HIDE) {
                actionRunning = true;
                animateTo(offset > 0f
                        ? width * HIDE_OFFSCREEN_FACTOR : -width * HIDE_OFFSCREEN_FACTOR);
                markHidePending();
                final boolean started = QuickButtonsPatch.runFeedPostMenuItem(
                        openMenu, action.menuLabelNames, (done, linkId) -> {
                            clearHidePending();
                            actionRunning = false;
                            if (done) {
                                recordOpened(linkId);
                                if (activeCard == Card.this) {
                                    activeCard = null;
                                }
                            } else {
                                animateTo(0f);
                            }
                        });
                if (!started) {
                    clearHidePending();
                    actionRunning = false;
                    animateTo(0f);
                }
                return;
            }
            animateTo(0f);
            if (action.menuLabelNames != null) {
                QuickButtonsPatch.runFeedPostMenuItem(openMenu, action.menuLabelNames, (done, linkId) -> {
                    if (done) {
                        recordOpened(linkId);
                    }
                });
            }
        }

        private void runViewedAction(Function0<?> openMenu) {
            markViewedPending();
            final boolean started = QuickButtonsPatch.runFeedPostMenuItem(
                    openMenu, SwipeAction.VIEWED.menuLabelNames, (done, linkId) -> {
                        clearViewedPending();
                        if (done) {
                            // Leave actionRunning true so a recomposition before removal does not restore height.
                            recordOpened(linkId);
                            if (activeCard == Card.this) {
                                activeCard = null;
                            }
                        } else {
                            restoreFromViewed();
                        }
                    });
            if (!started) {
                clearViewedPending();
                restoreFromViewed();
            }
        }

        private void restoreFromViewed() {
            int[] pending = {2};
            Runnable finish = () -> {
                if (--pending[0] == 0) {
                    actionRunning = false;
                }
            };
            animateCollapseTo(1f, finish);
            animateTo(0f, finish);
        }

        private void setOffset(float value) {
            offset = value;
            offsetState.patch_setValue(value);
            if (value == 0f && activeCard == this) {
                activeCard = null;
            }
        }

        private void setCollapse(float value) {
            collapse = value;
            collapseState.patch_setValue(value);
        }

        private void cancelAnimator(boolean isCollapse) {
            ValueAnimator anim = isCollapse ? collapseAnimator : animator;
            if (anim != null) {
                if (isCollapse) {
                    collapseAnimator = null;
                } else {
                    animator = null;
                }
                anim.cancel();
            }
        }

        private void animateTo(float target) {
            animateTo(target, null);
        }

        private void animateTo(float target, @Nullable Runnable onEnd) {
            crossedThreshold = false;
            runFloatAnim(false, offset, target, onEnd);
        }

        private void animateCollapseTo(float target, @Nullable Runnable onEnd) {
            runFloatAnim(true, collapse, target, onEnd);
        }

        private void runFloatAnim(boolean isCollapse, float from, float to, @Nullable Runnable onEnd) {
            cancelAnimator(isCollapse);
            if (from == to) {
                if (!isCollapse && to == 0f && activeCard == this) {
                    activeCard = null;
                }
                if (onEnd != null) {
                    onEnd.run();
                }
                return;
            }
            if (!ValueAnimator.areAnimatorsEnabled()) {
                if (isCollapse) {
                    setCollapse(to);
                } else {
                    setOffset(to);
                }
                if (onEnd != null) {
                    onEnd.run();
                }
                return;
            }
            ValueAnimator anim = ValueAnimator.ofFloat(from, to);
            anim.setDuration(ANIM_DURATION_MS);
            anim.setInterpolator(DECELERATE);
            anim.addUpdateListener(a -> {
                final float val = (Float) a.getAnimatedValue();
                if (isCollapse) {
                    setCollapse(val);
                } else {
                    setOffset(val);
                }
            });
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(Animator animation) {
                    cancelled = true;
                    if (isCollapse && collapseAnimator == animation) {
                        collapseAnimator = null;
                    } else if (!isCollapse && animator == animation) {
                        animator = null;
                    }
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    if (isCollapse && collapseAnimator == animation) {
                        collapseAnimator = null;
                    } else if (!isCollapse && animator == animation) {
                        animator = null;
                    }
                    if (!cancelled && onEnd != null) {
                        onEnd.run();
                    }
                }
            });
            if (isCollapse) {
                collapseAnimator = anim;
            } else {
                animator = anim;
            }
            anim.start();
        }
    }
}
