/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;
import static app.morphe.extension.shared.StringRef.str;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        NONE(Color.TRANSPARENT, "", ""),
        SAVE(0xFF2E7D32, "icon_save_fill", "morphe_swipe_posts_label_save",
                QuickButton.SAVE.getMenuLabelNames()),
        HIDE(0xFF546E7A, "icon_hide_fill", "morphe_swipe_posts_label_hide",
                QuickButton.HIDE.getMenuLabelNames()),
        /**
         * Runs the Hide menu item, but changed to only remove the post from the feed.
         */
        VIEWED(0xFF00897B, "icon_show_fill", "morphe_swipe_posts_label_viewed",
                QuickButton.HIDE.getMenuLabelNames()),
        FOLLOW(0xFF3949AB, "icon_notifications_fill", "morphe_swipe_posts_label_follow",
                QuickButton.FOLLOW.getMenuLabelNames()),
        SHOW_FEWER(0xFFB26A00, "icon_downvote_fill", "morphe_swipe_posts_label_show_fewer",
                "recommended_context_post_show_fewer"),
        REPORT(0xFFC62828, "icon_report_fill", "morphe_swipe_posts_label_report",
                "label_report_post", "action_report"),
        /**
         * Shows the menu.
         */
        MENU(0xFF455A64, "icon_overflow_horizontal_fill", "morphe_swipe_posts_label_menu");

        @ColorInt
        private final int color;
        /**
         * Drawable of the app.
         */
        private final String iconName;
        private final String labelName;
        /**
         * Strings of the app that the menu item can have.
         */
        private final String[] menuLabelNames;

        SwipeAction(@ColorInt int color, String iconName, String labelName, String... menuLabelNames) {
            this.color = color;
            this.iconName = iconName;
            this.labelName = labelName;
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
        Object patch_requiredHeight(float heightDp);

        /**
         * Horizontal Modifier.draggable().
         */
        Object patch_draggable(Object state, Object onStarted, Object onStopped);
    }

    /**
     * Compose GraphicsLayerScope. Interface added during patching.
     */
    public interface SwipeLayerScope {
        void patch_setTranslationX(float translationX);

        void patch_setRotationZ(float rotationZ);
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

        /**
         * Called by the method added during patching.
         *
         * @param value Start offset, or the velocity if the drag stopped.
         */
        public void onCall(Object value) {
            try {
                if (start) {
                    card.onDragStarted((SwipeOffset) value);
                } else {
                    card.onDragStopped((Float) value);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "DragCallback failure", ex);
            }
        }
    }

    /**
     * Part of the card width to drag before releasing the card runs the action.
     */
    private static final float THRESHOLD_FRACTION = 0.35f;
    private static final float MAX_ROTATION_DEGREES = 4f;
    private static final float FLICK_VELOCITY_DP = 1000f;
    private static final float FLICK_MIN_OFFSET_DP = 48f;
    /**
     * Card widths to move a card so it is off screen, including its rotated corners.
     */
    private static final float OFF_SCREEN_FACTOR = 1.2f;
    private static final long ANIMATION_DURATION_MILLISECONDS = 220;

    private static final float ICON_CENTER_EDGE_DP = 44f;
    private static final float ICON_SIZE_DP = 28f;
    private static final float ICON_SCALE_BELOW_THRESHOLD = 0.85f;
    private static final float ICON_SCALE_ABOVE_THRESHOLD = 1.1f;
    private static final float ICON_MIN_VERTICAL_MARGIN_DP = 40f;
    private static final float LABEL_MARGIN_DP = 12f;
    private static final float LABEL_GAP_DP = 4f;
    private static final float LABEL_SIZE_SP = 13f;
    private static final float MIN_BACKDROP_ALPHA = 0.45f;

    /**
     * Bit of the PostHidden default arguments mask that makes Reddit also hide the post on the server.
     */
    private static final int HIDDEN_FROM_FEED_DEFAULT_FLAG = 0x8;

    private static final DecelerateInterpolator INTERPOLATOR = new DecelerateInterpolator();
    private static final Paint BACKDROP_PAINT = new Paint();
    private static final Paint LABEL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        LABEL_PAINT.setColor(Color.WHITE);
        LABEL_PAINT.setTypeface(Typeface.DEFAULT_BOLD);
        LABEL_PAINT.setTextAlign(Paint.Align.CENTER);
        LABEL_PAINT.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, LABEL_SIZE_SP, Resources.getSystem().getDisplayMetrics()));
    }

    /**
     * Cards by the long click of the post. Cards must not strongly reference the long click.
     */
    private static final Map<Function0<?>, Card> cards = new WeakHashMap<>();
    private static final Map<SwipeAction, Drawable> icons = new EnumMap<>(SwipeAction.class);

    /**
     * Posts marked as viewed, until their "Post hidden" row is dropped.
     */
    private static final Set<String> removedPostIds = ConcurrentHashMap.newKeySet();

    /**
     * The action that waits for the post menu. Only one runs at a time,
     * so it cannot change or run on the menu of another post.
     */
    @Nullable
    private static volatile SwipeAction pendingAction;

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

    @SuppressWarnings("SameReturnValue")
    private static Object newDraggableState(Function1<Float, Object> onDelta) {
        return null; // Modified during patching.
    }

    /**
     * Injection point. Adds the swipe to the modifier of a feed post.
     *
     * @param longClick Opens the post menu. Null if the post has no menu.
     */
    public static Object swipeModifier(Object modifier, @Nullable Function0<?> longClick) {
        if (longClick == null || !isEnabled()) {
            return modifier;
        }

        try {
            Card card = cards.get(longClick);
            if (card == null) {
                card = new Card(longClick);
                cards.put(longClick, card);
            }

            Object wrapped = modifier;
            final float heightFraction = card.heightFraction.readState();
            if (heightFraction < 1f && card.height > 0f) {
                wrapped = ((SwipeModifier) wrapped).patch_requiredHeight(
                        card.height * heightFraction / getDensity());
            }
            wrapped = ((Modifier) wrapped).patch_drawWithContent(card.backdrop);
            wrapped = ((SwipeModifier) wrapped).patch_draggable(card.dragState, card.onStarted, card.onStopped);
            return ((Modifier) wrapped).patch_graphicsLayer(card.layer);
        } catch (Exception ex) {
            Logger.printException(() -> "swipeModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point. Only removes the post from the feed, if a post is being marked as viewed.
     *
     * @param mask Default arguments mask of the PostHidden constructor.
     */
    public static int getPostHiddenMask(String linkId, int mask) {
        if (pendingAction != SwipeAction.VIEWED) {
            return mask;
        }

        try {
            removedPostIds.add(HideViewedPostsPatch.getFullId(linkId));
            return mask & ~HIDDEN_FROM_FEED_DEFAULT_FLAG;
        } catch (Exception ex) {
            Logger.printException(() -> "getPostHiddenMask failure", ex);
            return mask;
        }
    }

    /**
     * Injection point. Keeps Hide in the post menu if a swipe needs it.
     *
     * @param original If Reddit replaces Hide in the feed post menu with recommendation options.
     */
    public static boolean isHideReplaced(boolean original) {
        SwipeAction action = pendingAction;
        return original && action != SwipeAction.HIDE && action != SwipeAction.VIEWED;
    }

    /**
     * Injection point. Keeps Hide in the post menu of recommended posts if a swipe needs it.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    @Nullable
    public static Enum<?> getPostMenuType(@Nullable Enum<?> original) {
        SwipeAction action = pendingAction;
        if (original == null || (action != SwipeAction.HIDE && action != SwipeAction.VIEWED)) {
            return original;
        }

        try {
            if ("POST_RECOMMENDED".equals(original.name())) {
                return Enum.valueOf((Class) original.getDeclaringClass(), "POST_DEFAULT");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getPostMenuType failure", ex);
        }
        return original;
    }

    /**
     * Injection point. Keeps Hide in the post menu of own posts if a swipe needs it.
     *
     * @param original If Reddit skips Hide because the post is the user's own.
     */
    public static boolean isOwnPostHideBlocked(boolean original) {
        SwipeAction action = pendingAction;
        return original && action != SwipeAction.HIDE && action != SwipeAction.VIEWED;
    }

    /**
     * Injection point. Drops the "Post hidden" row of posts marked as viewed.
     */
    public static void addFeedElement(ArrayList<Object> elements, Object element) {
        try {
            if (!removedPostIds.isEmpty()) {
                String postId = HideViewedPostsPatch.getPostId(element);
                if (postId != null && removedPostIds.remove(postId)) {
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addFeedElement failure", ex);
        }
        elements.add(element);
    }

    private static boolean isHideViewedPostsEnabled() {
        return HideViewedPostsPatch.isPatchIncluded()
                && Settings.HIDE_VIEWED_POSTS.get() != ViewedPosts.OFF;
    }

    private static void performHapticFeedback() {
        Activity activity = RedditActivityHook.getFrontActivity();
        if (activity != null) {
            activity.getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        }
    }

    private static Drawable getIcon(SwipeAction action) {
        return icons.computeIfAbsent(action, key -> {
            Drawable icon = ResourceUtils.getDrawableOrThrow(key.iconName).mutate();
            icon.setTint(Color.WHITE);
            return icon;
        });
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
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
                card.onDelta(delta);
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
            try {
                final float x = card.offset.readState();
                scope.patch_setTranslationX(x);
                scope.patch_setRotationZ(card.width > 0f
                        ? MAX_ROTATION_DEGREES * clamp(x / card.width, -1f, 1f)
                        : 0f);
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
            try {
                final float x = card.offset.readState();
                final long size = scope.patch_getSize();
                final float width = unpackFirst(size);
                final float height = unpackSecond(size);
                card.width = width;
                if (card.heightFraction.value >= 1f) {
                    card.height = height;
                }
                SwipeAction action = card.getAction(x);
                if (action != SwipeAction.NONE) {
                    drawBackdrop(scope.patch_getCanvas().patch_getNativeCanvas(), action,
                            x, card.fingerY, width, height);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "CardBackdrop failure", ex);
            }
            scope.patch_drawContent();
            return null;
        }
    }

    private static void drawBackdrop(Canvas canvas, SwipeAction action,
                                     float x, float fingerY, float width, float height) {
        final float density = getDensity();
        final float threshold = width * THRESHOLD_FRACTION;
        final float progress = Math.min(1f, Math.abs(x) / threshold);
        BACKDROP_PAINT.setColor(action.color);
        BACKDROP_PAINT.setAlpha(Math.round(255 * (MIN_BACKDROP_ALPHA + (1f - MIN_BACKDROP_ALPHA) * progress)));
        canvas.drawRect(0f, 0f, width, height, BACKDROP_PAINT);

        final int saveCount = canvas.save();
        try {
            // Show the icon and label only where the card moved away.
            if (x > 0f) {
                canvas.clipRect(0f, 0f, Math.min(x, width), height);
            } else {
                canvas.clipRect(Math.max(0f, width + x), 0f, width, height);
            }

            final float iconEdge = ICON_CENTER_EDGE_DP * density;
            final float iconX = x > 0f ? iconEdge : width - iconEdge;
            final float verticalMargin = Math.min(ICON_MIN_VERTICAL_MARGIN_DP * density, height / 2);
            final float iconY = clamp(fingerY, verticalMargin, height - verticalMargin);
            final float halfIcon = ICON_SIZE_DP * density / 2
                    * (progress >= 1f ? ICON_SCALE_ABOVE_THRESHOLD : ICON_SCALE_BELOW_THRESHOLD);

            Drawable icon = getIcon(action);
            icon.setBounds(
                    Math.round(iconX - halfIcon),
                    Math.round(iconY - halfIcon),
                    Math.round(iconX + halfIcon),
                    Math.round(iconY + halfIcon));
            icon.draw(canvas);

            String label = str(action.labelName);
            final float labelEdge = LABEL_MARGIN_DP * density + LABEL_PAINT.measureText(label) / 2;
            final float labelX = x > 0f
                    ? Math.max(iconX, Math.min(width / 2, labelEdge))
                    : Math.min(iconX, Math.max(width / 2, width - labelEdge));
            canvas.drawText(label, labelX,
                    iconY + halfIcon + LABEL_GAP_DP * density - LABEL_PAINT.ascent(), LABEL_PAINT);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    /**
     * Float in a Compose state, so what reads the state updates when the value changes.
     */
    private static final class AnimatedFloat {
        private final MutableState state;
        float value;
        @Nullable
        private ValueAnimator animator;

        AnimatedFloat(float value) {
            this.value = value;
            state = (MutableState) Objects.requireNonNull(ComposeUtils.newMutableState(value));
        }

        float readState() {
            return (Float) state.patch_getValue();
        }

        void set(float value) {
            this.value = value;
            state.patch_setValue(value);
        }

        /**
         * Stops the animation without running its end action.
         */
        void cancelAnimation() {
            ValueAnimator canceled = animator;
            animator = null;
            if (canceled != null) {
                canceled.cancel();
            }
        }

        void animateTo(float target) {
            animateTo(target, () -> {
            });
        }

        void animateTo(float target, Runnable onEnd) {
            cancelAnimation();
            if (value == target) {
                onEnd.run();
                return;
            }

            ValueAnimator started = ValueAnimator.ofFloat(value, target);
            started.setDuration(ANIMATION_DURATION_MILLISECONDS);
            started.setInterpolator(INTERPOLATOR);
            started.addUpdateListener(animation -> set((Float) animation.getAnimatedValue()));
            started.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    // Also called if the animation is canceled.
                    if (animator == animation) {
                        animator = null;
                        onEnd.run();
                    }
                }
            });
            animator = started;
            started.start();
        }
    }

    private static final class Card {
        private final WeakReference<Function0<?>> longClickRef;
        final AnimatedFloat offset = new AnimatedFloat(0f);
        /**
         * Goes to zero after the card is swiped away, so the posts below slide up.
         */
        final AnimatedFloat heightFraction = new AnimatedFloat(1f);
        final Function1<ContentDrawScope, Object> backdrop = new CardBackdrop(this);
        final Function1<SwipeLayerScope, Object> layer = new CardLayerBlock(this);
        final Object dragState = newDraggableState(new DeltaCallback(this));
        final DragCallback onStarted = new DragCallback(this, true);
        final DragCallback onStopped = new DragCallback(this, false);

        float width;
        float height;
        float fingerY;
        private boolean passedThreshold;
        /**
         * If the card is swiped away, and cannot be dragged.
         */
        private boolean swipedAway;
        private SwipeAction rightAction = SwipeAction.NONE;
        private SwipeAction leftAction = SwipeAction.NONE;

        Card(Function0<?> longClick) {
            longClickRef = new WeakReference<>(longClick);
        }

        SwipeAction getAction(float x) {
            if (x == 0f) return SwipeAction.NONE;
            return x > 0f ? rightAction : leftAction;
        }

        private boolean isPastThreshold() {
            return Math.abs(offset.value) >= width * THRESHOLD_FRACTION;
        }

        void onDragStarted(SwipeOffset start) {
            if (swipedAway) return;

            offset.cancelAnimation();
            fingerY = unpackSecond(start.patch_getPackedValue());
            rightAction = Settings.SWIPE_POSTS_RIGHT.get();
            leftAction = Settings.SWIPE_POSTS_LEFT.get();
            passedThreshold = isPastThreshold();
        }

        void onDelta(float delta) {
            if (swipedAway) return;

            final float x = offset.value + delta;
            offset.set(getAction(x) == SwipeAction.NONE ? 0f : x);

            final boolean pastThreshold = isPastThreshold();
            if (pastThreshold != passedThreshold) {
                passedThreshold = pastThreshold;
                performHapticFeedback();
            }
        }

        void onDragStopped(float velocity) {
            if (swipedAway) return;

            final float x = offset.value;
            final float density = getDensity();
            final boolean isFlick = velocity * x > 0f
                    && Math.abs(velocity) > FLICK_VELOCITY_DP * density
                    && Math.abs(x) >= FLICK_MIN_OFFSET_DP * density;
            SwipeAction action = isFlick || isPastThreshold() ? getAction(x) : SwipeAction.NONE;
            Function0<?> openMenu = longClickRef.get();

            if (openMenu == null || action == SwipeAction.NONE) {
                offset.animateTo(0f);
            } else {
                runAction(action, openMenu);
            }
        }

        private void runAction(SwipeAction action, Function0<?> openMenu) {
            switch (action) {
                case HIDE -> {
                    swipeAway(() -> {
                    });
                    runMenuItem(action, openMenu, () -> swipedAway = false, this::restore);
                }
                case VIEWED -> {
                    if (isHideViewedPostsEnabled()) {
                        // The card stays swiped away, as Reddit removes it without a "Post hidden" row.
                        swipeAway(() -> heightFraction.animateTo(0f, () ->
                                runMenuItem(action, openMenu, () -> {
                                }, this::restore)));
                    } else {
                        offset.animateTo(0f);
                        Utils.showToastShort(str("morphe_swipe_posts_viewed_needs_hide"));
                    }
                }
                case MENU -> {
                    offset.animateTo(0f);
                    openMenu.invoke();
                }
                default -> {
                    offset.animateTo(0f);
                    runMenuItem(action, openMenu, () -> {
                    }, () -> {
                    });
                }
            }
        }

        private void swipeAway(Runnable onEnd) {
            swipedAway = true;
            offset.animateTo(Math.copySign(width * OFF_SCREEN_FACTOR, offset.value), onEnd);
        }

        private void restore() {
            swipedAway = false;
            heightFraction.animateTo(1f);
            offset.animateTo(0f);
        }

        private static void runMenuItem(SwipeAction action, Function0<?> openMenu,
                                        Runnable onDone, Runnable onFailed) {
            if (pendingAction != null) {
                Logger.printDebug(() -> "Another swipe is still running, ignoring: " + action);
                onFailed.run();
                return;
            }

            pendingAction = action;
            QuickButtonsPatch.runFeedPostMenuItem(openMenu, action.menuLabelNames, (done, linkId) -> {
                pendingAction = null;
                if (!done) {
                    onFailed.run();
                    Utils.showToastShort(str("morphe_swipe_posts_action_unavailable"));
                    return;
                }
                if (isHideViewedPostsEnabled()) {
                    HideViewedPostsPatch.onPostOpened(linkId);
                }
                onDone.run();
            });
        }
    }
}
