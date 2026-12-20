/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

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
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.patches.FeedHookPatch.ScrollableState;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.WindowTouchInterceptor;
import kotlin.jvm.functions.Function1;

/**
 * Shows feed posts as rounded cards, optionally with the upcoming posts of home feeds
 * stacked as a deck above the bottom bar.
 * <p>
 * Function1 implementations must not be created during class init, because the settings
 * load this class and Function1 is obfuscated in Reddit 2026.10.0.
 */
@SuppressWarnings("unused")
public final class RoundedPostCardsPatch {

    /**
     * Compose Modifier. Interface added during patching.
     */
    public interface CardModifier {
        Object patch_onGloballyPositioned(Function1<?, ?> callback);

        /**
         * Lets the content be taller than the space it gets, and aligns it to the top.
         */
        Object patch_unboundedHeight(float heightDp);

        /**
         * @param onTouchEvent Gets the MotionEvent and returns if it is consumed.
         */
        Object patch_pointerInteropFilter(Function1<?, ?> onTouchEvent);
    }

    /**
     * Compose LayoutCoordinates. Interface added during patching.
     * Offsets and sizes are two packed values.
     */
    public interface LayoutCoordinates {
        @Nullable
        LayoutCoordinates patch_getParent();

        long patch_localPositionOf(LayoutCoordinates child, long relativeToChild);

        boolean patch_isAttached();

        long patch_getSize();
    }

    /**
     * Compose GraphicsLayerScope. Interface added during patching.
     */
    public interface GraphicsLayerScope {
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
    private static final int CORNER_DP = ENABLED
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_CORNER) : 0;
    private static final int SPACING_DP = ENABLED
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_SPACING) : 0;
    private static final int STACK_CARDS = STACKED
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_COUNT) : 0;
    private static final float STACK_DIM = STACKED
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_DIM_AMOUNT) / 100f : 0;
    private static final int STACK_BLUR_DP = STACKED && isStackBlurSupported()
            ? SeekBarPreference.clampToRange(Settings.FEED_CARDS_STACK_BLUR_AMOUNT) : 0;

    /**
     * Feed types with the stacked cards. Other feeds, such as subreddits, show plain cards.
     */
    private static final Set<String> STACK_FEED_TYPES = Set.of("HOME", "POPULAR", "LATEST", "NEWS", "FOLLOWING");
    /**
     * Feed of the post detail page. It can be shown over a home feed, and keeps that feed's stacked cards.
     */
    private static final String POST_DETAIL_FEED_TYPE = "PDP";

    private static final float DENSITY = Resources.getSystem().getDisplayMetrics().density;

    private static final float CARD_ELEVATION_DP = 6;
    /**
     * Light cards are darkened by this factor.
     */
    private static final float LIGHT_CARD_FACTOR = 0.95f;
    /**
     * Dark cards are moved this much towards white.
     */
    private static final float DARK_CARD_LIFT = 0.09f;
    private static final double DARK_LUMINANCE = 0.5;
    /**
     * Bits of a Compose Color long that hold the color space. sRGB is 0.
     */
    private static final long COLOR_SPACE_MASK = 0x3F;

    /**
     * Scroll distance over which a card that leaves the top shrinks and fades.
     */
    private static final float EXIT_DISTANCE_DP = 160;
    private static final float EXIT_MIN_SCALE = 0.94f;
    private static final float EXIT_MIN_ALPHA = 0.55f;
    /**
     * Visible height of each card in the stack.
     */
    private static final float STACK_PEEK_DP = 58;
    /**
     * Space between the bottom of the stack and the bottom of the window, for the bottom bar.
     */
    private static final float STACK_BOTTOM_INSET_DP = 88;
    /**
     * Height the feed list gets in addition to the screen height, so the posts below the
     * screen are laid out and can be placed in the stack.
     */
    private static final float EXTRA_LIST_HEIGHT_DP = 2500;
    /**
     * Smallest changes written to the states, to not redraw for changes that cannot be seen.
     */
    private static final float MIN_PROGRESS_CHANGE = 0.002f;
    private static final float MIN_SHIFT_CHANGE_PX = 0.5f;

    private static final float SHADOW_BLUR_DP = 10;
    private static final float SHADOW_OFFSET_DP = 3;
    private static final float SHADOW_SIDE_INSET_DP = 2;
    private static final int SHADOW_ALPHA_LIGHT = 70;
    private static final int SHADOW_ALPHA_DARK = 170;

    private static final long SCROLL_DURATION_MS = 350;

    private static final Paint SHADOW_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path SHADOW_PATH = new Path();
    private static final RectF SHADOW_RECT = new RectF();

    /**
     * Blur effects by radius in pixels.
     */
    private static final Object[] BLUR_EFFECTS = new Object[Math.round(STACK_BLUR_DP * DENSITY) + 1];

    /**
     * Cards and feed lists on screen, by their layout coordinates.
     */
    private static final Map<LayoutCoordinates, StackedCard> cards = new IdentityHashMap<>();
    private static final Map<LayoutCoordinates, FeedList> lists = new IdentityHashMap<>();

    private static final Set<Window> tapWindows = Collections.newSetFromMap(new WeakHashMap<>());

    static {
        SHADOW_PAINT.setColor(Color.BLACK);
        SHADOW_PAINT.setMaskFilter(new BlurMaskFilter(SHADOW_BLUR_DP * DENSITY, BlurMaskFilter.Blur.NORMAL));
    }

    @Nullable
    private static Object cardShape;
    /**
     * If the posts being composed belong to a feed with stacked cards.
     */
    private static boolean isStackFeed;
    /**
     * If the feed list being composed has stacked cards.
     */
    private static boolean isStackFeedList;
    private static boolean isDarkTheme;
    private static float lastRootWidth;
    /**
     * Card in the stack that got the last touch down, if the touch can still be a tap.
     */
    @Nullable
    private static StackedCard touchedCard;
    @Nullable
    private static ValueAnimator scrollAnimator;

    private RoundedPostCardsPatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static boolean isTrackingFeeds() {
        return STACKED;
    }

    /**
     * Compose blur effects need Android 12.
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    public static boolean isStackBlurSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newBlurEffect(float radius) {
        return null; // Modified during patching.
    }

    private static Object getShape() {
        if (cardShape == null) {
            cardShape = ComposeUtils.newRoundedCornerShape(CORNER_DP);
        }
        return cardShape;
    }

    // region Cards.

    /**
     * Injection point.
     *
     * @param modifier Modifier of the post unit, before its background is added.
     */
    public static Object getOuterModifier(Object modifier) {
        if (!ENABLED) {
            return modifier;
        }

        try {
            Object outer = modifier;
            if (SPACING_DP > 0) {
                outer = ((Modifier) outer).patch_padding(SPACING_DP, SPACING_DP / 2f,
                        SPACING_DP, SPACING_DP / 2f);
            }

            if (!STACKED || !isStackFeed) {
                return ((Modifier) outer).patch_graphicsLayer(CardElevationBlock.INSTANCE);
            }

            final StackedCard card = new StackedCard();
            // The position is measured outside the graphics layer, so the layer transform does not change it.
            outer = ((CardModifier) outer).patch_onGloballyPositioned(card);
            outer = ((Modifier) outer).patch_graphicsLayer(new StackLayerBlock(card));
            outer = ((Modifier) outer).patch_drawWithContent(new StackCardDraw(card));
            if (STACK_BLUR_DP > 0) {
                outer = ((Modifier) outer).patch_graphicsLayer(new StackBlurBlock(card));
            }
            return ((CardModifier) outer).patch_pointerInteropFilter(new StackCardTouch(card));
        } catch (Exception ex) {
            Logger.printException(() -> "getOuterModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     *
     * @param shape Background shape of the post unit.
     */
    public static Object getCardShape(Object shape) {
        if (!ENABLED || CORNER_DP == 0) {
            return shape;
        }

        try {
            return getShape();
        } catch (Exception ex) {
            Logger.printException(() -> "getCardShape failure", ex);
            return shape;
        }
    }

    /**
     * Injection point.
     *
     * @param color Background color of the post unit, as a Compose Color.
     */
    public static long getCardColor(long color) {
        if (!ENABLED || (color & COLOR_SPACE_MASK) != 0) {
            return color;
        }

        final int argb = (int) (color >>> 32);
        final int alpha = Color.alpha(argb);
        if (alpha == 0) {
            return color;
        }

        int red = Color.red(argb);
        int green = Color.green(argb);
        int blue = Color.blue(argb);
        final double luminance = (0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255.0;
        isDarkTheme = luminance <= DARK_LUMINANCE;
        if (isDarkTheme) {
            // Pure black cards of the AMOLED theme stay black instead of becoming gray.
            if (red != 0 || green != 0 || blue != 0) {
                red = Math.round(red + (255 - red) * DARK_CARD_LIFT);
                green = Math.round(green + (255 - green) * DARK_CARD_LIFT);
                blue = Math.round(blue + (255 - blue) * DARK_CARD_LIFT);
            }
        } else {
            red = Math.round(red * LIGHT_CARD_FACTOR);
            green = Math.round(green * LIGHT_CARD_FACTOR);
            blue = Math.round(blue * LIGHT_CARD_FACTOR);
        }
        return toComposeColor(Color.argb(alpha, red, green, blue));
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the post unit with its background.
     */
    public static Object clipCard(Object modifier) {
        if (!ENABLED || CORNER_DP == 0) {
            return modifier;
        }

        try {
            return ((Modifier) modifier).patch_clip(getShape());
        } catch (Exception ex) {
            Logger.printException(() -> "clipCard failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static boolean hideDivider() {
        return ENABLED;
    }

    /**
     * Injection point. Called before the LazyColumn of a feed is composed.
     */
    public static void setFeedListType(@Nullable Enum<?> feedType) {
        if (!STACKED) {
            return;
        }

        try {
            isStackFeedList = feedType != null && STACK_FEED_TYPES.contains(feedType.name());
            if (feedType == null || !POST_DETAIL_FEED_TYPE.equals(feedType.name())) {
                isStackFeed = isStackFeedList;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setFeedListType failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the LazyColumn of a feed.
     */
    public static Object getFeedListModifier(Object modifier) {
        if (!isStackFeedList) {
            return modifier;
        }

        try {
            final float screenHeightDp = Resources.getSystem().getDisplayMetrics().heightPixels / DENSITY;
            Object list = ((CardModifier) modifier).patch_unboundedHeight(screenHeightDp + EXTRA_LIST_HEIGHT_DP);
            return ((CardModifier) list).patch_onGloballyPositioned(new FeedList());
        } catch (Exception ex) {
            Logger.printException(() -> "getFeedListModifier failure", ex);
            return modifier;
        }
    }

    private static long toComposeColor(@ColorInt int color) {
        // Compose stores an sRGB color in the upper 32 bits.
        return (long) color << 32;
    }

    private static void setFloat(MutableState state, float value) {
        state.patch_setValue(value);
    }

    private static float getFloat(MutableState state) {
        return (Float) state.patch_getValue();
    }

    /**
     * Shadow of a plain card.
     */
    private static final class CardElevationBlock implements Function1<GraphicsLayerScope, Object> {
        private static final CardElevationBlock INSTANCE = new CardElevationBlock();

        @Override
        public Object invoke(GraphicsLayerScope scope) {
            try {
                scope.patch_setShadowElevation(CARD_ELEVATION_DP * DENSITY);
                scope.patch_setShape(getShape());
                scope.patch_setClip(false);
            } catch (Exception ex) {
                Logger.printException(() -> "CardElevationBlock failure", ex);
            }
            return null;
        }
    }

    // endregion

    // region Stacked cards.

    private static LayoutCoordinates findRoot(LayoutCoordinates coordinates) {
        LayoutCoordinates root = coordinates;
        LayoutCoordinates parent;
        while ((parent = root.patch_getParent()) != null) {
            root = parent;
        }
        return root;
    }

    /**
     * A card of a feed with stacked cards. Gets the position of the card in the window.
     * The states are read by the graphics layer and draw blocks, so changing them redraws the card.
     */
    private static final class StackedCard implements Function1<LayoutCoordinates, Object> {
        /**
         * How far the card has left the top of the window, from 0 to 1.
         */
        final MutableState exitState = newFloatState(0);
        /**
         * Vertical offset that moves the card into the stack.
         */
        final MutableState shiftState = newFloatState(0);
        /**
         * 1 if the card is shown, 0 if it is below the stack.
         */
        final MutableState visibleState = newFloatState(1);
        /**
         * 1 if the card is in the stack and has a shadow on its top edge.
         */
        final MutableState shadowState = newFloatState(0);
        /**
         * How deep the card is in the stack, from 0 to 1.
         */
        final MutableState depthState = newFloatState(0);

        @Nullable
        LayoutCoordinates coordinates;
        @Nullable
        LayoutCoordinates root;
        boolean hasPosition;
        float left;
        float top;
        boolean isInStack;

        private float lastExit;
        private float lastShift;
        private float lastVisible = 1;
        private float lastShadow;
        private float lastDepth;

        private static MutableState newFloatState(float value) {
            return (MutableState) ComposeUtils.newMutableState(value);
        }

        @Override
        public Object invoke(LayoutCoordinates newCoordinates) {
            try {
                if (coordinates != null && coordinates != newCoordinates && cards.get(coordinates) == this) {
                    cards.remove(coordinates);
                }
                coordinates = newCoordinates;
                cards.put(newCoordinates, this);
                if (root == null) {
                    root = findRoot(newCoordinates);
                }

                final long position = root.patch_localPositionOf(newCoordinates, 0);
                left = unpackFirst(position);
                top = unpackSecond(position);
                hasPosition = true;

                float exit = -top / (EXIT_DISTANCE_DP * DENSITY);
                exit = Math.max(0, Math.min(1, exit));
                if (Math.abs(exit - lastExit) >= MIN_PROGRESS_CHANGE) {
                    lastExit = exit;
                    setFloat(exitState, exit);
                }

                final long rootSize = root.patch_getSize();
                layOutStack(root, (int) (rootSize >>> 32), (int) rootSize);
            } catch (Exception ex) {
                Logger.printException(() -> "StackedCard failure", ex);
            }
            return null;
        }

        void setStackPosition(float shift, float visible, float shadow, float depth) {
            if (Math.abs(shift - lastShift) >= MIN_SHIFT_CHANGE_PX) {
                lastShift = shift;
                setFloat(shiftState, shift);
            }
            if (visible != lastVisible) {
                lastVisible = visible;
                setFloat(visibleState, visible);
            }
            if (shadow != lastShadow) {
                lastShadow = shadow;
                setFloat(shadowState, shadow);
            }
            if (depth != lastDepth) {
                lastDepth = depth;
                setFloat(depthState, depth);
            }
        }

        void removeFromStack() {
            setStackPosition(0, 1, 0, 0);
            isInStack = false;
        }
    }

    /**
     * Places the cards below the top of the stack into the stack.
     */
    private static void layOutStack(LayoutCoordinates root, float rootWidth, float rootHeight) {
        if (rootWidth <= 0 || rootHeight <= 0) {
            return;
        }
        lastRootWidth = rootWidth;

        final float peek = STACK_PEEK_DP * DENSITY;
        final float stackHeight = STACK_CARDS * peek;
        final float stackTop = rootHeight - STACK_BOTTOM_INSET_DP * DENSITY - stackHeight;

        List<StackedCard> stackCards = findCardsOnScreen(root, rootWidth);
        Collections.sort(stackCards, (a, b) -> Float.compare(a.top, b.top));

        int rank = 0;
        // How far the first card below the stack top is from the stack top.
        float firstDistance = 0;
        for (StackedCard card : stackCards) {
            if (card.top <= stackTop) {
                card.removeFromStack();
                continue;
            }

            if (rank == 0) {
                firstDistance = card.top - stackTop;
            }

            final float position;
            final float visible;
            if (rank == STACK_CARDS) {
                // The next card rises from below the screen at scroll speed into the bottom slot.
                position = Math.min(rootHeight, stackTop + stackHeight + firstDistance);
                visible = 1;
            } else {
                position = stackTop + Math.min(firstDistance, peek) + rank * peek;
                visible = rank < STACK_CARDS ? 1 : 0;
            }

            final boolean inStack = rank <= STACK_CARDS
                    && (rank > 0 || firstDistance > peek)
                    && position > stackTop + 1
                    && position < rootHeight;
            final float depth = Math.max(0, Math.min(1, (position - stackTop) / stackHeight));
            card.setStackPosition(position - card.top, visible, inStack ? 1 : 0, depth);
            card.isInStack = inStack;
            rank++;
        }
    }

    /**
     * @return The cards with the root, that are horizontally on screen. Cards of other feed pages are removed from the stack.
     */
    private static List<StackedCard> findCardsOnScreen(LayoutCoordinates root, float rootWidth) {
        List<StackedCard> onScreen = new ArrayList<>();
        final float halfWidth = rootWidth / 2;

        Iterator<StackedCard> iterator = cards.values().iterator();
        while (iterator.hasNext()) {
            StackedCard card = iterator.next();
            if (card.coordinates == null || !card.coordinates.patch_isAttached()) {
                iterator.remove();
                continue;
            }
            if (card.root != root) {
                if (card.root == null || !card.root.patch_isAttached()) {
                    iterator.remove();
                }
                continue;
            }

            if (card.hasPosition && card.left > -halfWidth && card.left < halfWidth) {
                onScreen.add(card);
            } else {
                card.removeFromStack();
            }
        }

        return onScreen;
    }

    /**
     * Moves the card into the stack, and shrinks and fades it when it leaves the top.
     */
    private static final class StackLayerBlock implements Function1<GraphicsLayerScope, Object> {
        private final StackedCard card;

        StackLayerBlock(StackedCard card) {
            this.card = card;
        }

        @Override
        public Object invoke(GraphicsLayerScope scope) {
            try {
                final float exit = getFloat(card.exitState);
                final float scale = 1 - (1 - EXIT_MIN_SCALE) * exit;
                scope.patch_setScaleX(scale);
                scope.patch_setScaleY(scale);
                scope.patch_setAlpha((1 - (1 - EXIT_MIN_ALPHA) * exit) * getFloat(card.visibleState));
                scope.patch_setTranslationY(getFloat(card.shiftState));
                scope.patch_setShadowElevation(CARD_ELEVATION_DP * DENSITY);
                scope.patch_setShape(getShape());
                scope.patch_setClip(false);
            } catch (Exception ex) {
                Logger.printException(() -> "StackLayerBlock failure", ex);
            }
            return null;
        }
    }

    /**
     * Blurs the content of a card in the stack, more the deeper it is.
     */
    private static final class StackBlurBlock implements Function1<GraphicsLayerScope, Object> {
        private final StackedCard card;

        StackBlurBlock(StackedCard card) {
            this.card = card;
        }

        @Override
        public Object invoke(GraphicsLayerScope scope) {
            try {
                scope.patch_setShape(getShape());
                scope.patch_setClip(true);
                scope.patch_setRenderEffect(getBlurEffect(getFloat(card.depthState)));
            } catch (Exception ex) {
                Logger.printException(() -> "StackBlurBlock failure", ex);
            }
            return null;
        }
    }

    @Nullable
    private static Object getBlurEffect(float depth) {
        final int radius = Math.min(Math.round(STACK_BLUR_DP * DENSITY * depth), BLUR_EFFECTS.length - 1);
        if (radius <= 0) {
            return null;
        }

        Object effect = BLUR_EFFECTS[radius];
        if (effect == null) {
            effect = newBlurEffect(radius);
            BLUR_EFFECTS[radius] = effect;
        }
        return effect;
    }

    /**
     * Draws the shadow on the top edge of a card in the stack, and dims the card the deeper it is.
     */
    private static final class StackCardDraw implements Function1<ContentDrawScope, Object> {
        private final StackedCard card;

        StackCardDraw(StackedCard card) {
            this.card = card;
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            try {
                if (getFloat(card.shadowState) > 0) {
                    drawTopShadow(scope);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "StackCardDraw shadow failure", ex);
            }

            scope.patch_drawContent();

            try {
                if (STACK_DIM > 0) {
                    // The depth is read even if it is 0, so the card is drawn again when it changes.
                    final float depth = getFloat(card.depthState);
                    if (depth > 0) {
                        final int dimRgb = isDarkTheme ? Color.BLACK : Color.WHITE;
                        final int dimColor = ColorUtils.setAlphaComponent(dimRgb, Math.round(255 * STACK_DIM * depth));
                        final float radius = CORNER_DP * DENSITY;
                        scope.patch_drawRoundRect(toComposeColor(dimColor), 0,
                                scope.patch_getSize(), ComposeUtils.pack(radius, radius));
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "StackCardDraw dim failure", ex);
            }
            return null;
        }
    }

    private static void drawTopShadow(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float height = unpackSecond(size);
        final float inset = SHADOW_SIDE_INSET_DP * DENSITY;
        if (width <= inset * 2 || height <= 0) {
            return;
        }

        final Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
        final float radius = CORNER_DP * DENSITY;
        final float blur = SHADOW_BLUR_DP * DENSITY;
        final float offset = SHADOW_OFFSET_DP * DENSITY;
        SHADOW_PAINT.setAlpha(isDarkTheme ? SHADOW_ALPHA_DARK : SHADOW_ALPHA_LIGHT);

        final int saveCount = canvas.save();
        // Only the shadow above the card is drawn, not the part behind or below it.
        canvas.clipRect(-2 * blur, -3 * blur, width + 2 * blur, radius + blur);
        SHADOW_PATH.reset();
        SHADOW_RECT.set(0, 0, width, height);
        SHADOW_PATH.addRoundRect(SHADOW_RECT, radius, radius, Path.Direction.CW);
        canvas.clipOutPath(SHADOW_PATH);
        SHADOW_RECT.set(inset, -offset, width - inset, 2 * radius + blur);
        canvas.drawRoundRect(SHADOW_RECT, radius, radius, SHADOW_PAINT);
        canvas.restoreToCount(saveCount);
    }

    // endregion

    // region Tap a stacked card to scroll to it.

    /**
     * Gets the position of a feed list in the window.
     */
    private static final class FeedList implements Function1<LayoutCoordinates, Object> {
        @Nullable
        LayoutCoordinates coordinates;
        @Nullable
        LayoutCoordinates root;
        boolean hasPosition;
        float left;
        float top;

        @Override
        public Object invoke(LayoutCoordinates newCoordinates) {
            try {
                if (coordinates != null && coordinates != newCoordinates && lists.get(coordinates) == this) {
                    lists.remove(coordinates);
                }
                coordinates = newCoordinates;
                lists.put(newCoordinates, this);
                if (root == null) {
                    root = findRoot(newCoordinates);
                }

                final long position = root.patch_localPositionOf(newCoordinates, 0);
                left = unpackFirst(position);
                top = unpackSecond(position);
                hasPosition = true;
            } catch (Exception ex) {
                Logger.printException(() -> "FeedList failure", ex);
            }
            return null;
        }
    }

    /**
     * @return The feed list with the root that is horizontally on screen, or any list with the root if none is.
     */
    @Nullable
    private static FeedList findList(LayoutCoordinates root) {
        FeedList onScreen = null;
        FeedList other = null;
        final float halfWidth = lastRootWidth / 2;

        Iterator<FeedList> iterator = lists.values().iterator();
        while (iterator.hasNext()) {
            FeedList list = iterator.next();
            if (list.coordinates == null || !list.coordinates.patch_isAttached()
                    || list.root == null || !list.root.patch_isAttached()) {
                iterator.remove();
                continue;
            }
            if (list.root != root || !list.hasPosition) {
                continue;
            }

            if (lastRootWidth <= 0 || (list.left > -halfWidth && list.left < halfWidth)) {
                onScreen = list;
            } else {
                other = list;
            }
        }

        return onScreen != null ? onScreen : other;
    }

    /**
     * Notes which stacked card a touch starts on. Never consumes the touch,
     * so views drawn over the stack, such as a floating navigation bar, still get it.
     */
    private static final class StackCardTouch implements Function1<MotionEvent, Object> {
        private final StackedCard card;

        StackCardTouch(StackedCard card) {
            this.card = card;
        }

        @Override
        public Object invoke(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && card.isInStack) {
                touchedCard = card;
            }
            return Boolean.FALSE;
        }
    }

    /**
     * Turns a short tap on a stacked card into a scroll to that card, instead of opening the post.
     */
    private static final class StackTapHandler implements WindowTouchInterceptor.TouchHandler {
        private final int touchSlop;
        private float downX;
        private float downY;
        private long downTime;

        StackTapHandler(Activity activity) {
            touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        }

        private boolean isBeyondTouchSlop(MotionEvent event) {
            return Math.hypot(event.getX() - downX, event.getY() - downY) > touchSlop;
        }

        @Override
        public boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
            try {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        cancelScroll();
                        // Set by StackCardTouch while the views get this event.
                        touchedCard = null;
                        downX = event.getX();
                        downY = event.getY();
                        downTime = event.getEventTime();
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        if (touchedCard != null && isBeyondTouchSlop(event)) {
                            touchedCard = null;
                        }
                    }
                    case MotionEvent.ACTION_UP -> {
                        final StackedCard card = touchedCard;
                        touchedCard = null;
                        if (card == null || isBeyondTouchSlop(event)
                                || event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout()) {
                            return false;
                        }

                        // Cancel the touch of the views, so the post does not open.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        source.dispatchToViews(cancel);
                        cancel.recycle();

                        scrollToCard(card);
                        return true;
                    }
                    default -> touchedCard = null;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onWindowTouchEvent failure", ex);
                touchedCard = null;
            }
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static void onMainActivityResumed(Activity activity) {
        if (!STACKED) {
            return;
        }

        try {
            Window window = activity.getWindow();
            if (tapWindows.add(window)) {
                WindowTouchInterceptor.install(window, new StackTapHandler(activity), null);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityResumed failure", ex);
        }
    }

    private static void scrollToCard(StackedCard card) {
        if (card.coordinates == null || !card.coordinates.patch_isAttached() || card.root == null) {
            return;
        }
        FeedList list = findList(card.root);
        if (list == null || !(FeedHookPatch.findOnScreenFeedState() instanceof ScrollableState state)) {
            return;
        }
        final float distance = card.top - list.top;
        if (distance <= 0) {
            return;
        }

        ValueAnimator animator = ValueAnimator.ofFloat(0, distance);
        animator.setDuration(SCROLL_DURATION_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(new ScrollUpdater(state));
        scrollAnimator = animator;
        animator.start();
    }

    private static void cancelScroll() {
        if (scrollAnimator != null) {
            scrollAnimator.cancel();
            scrollAnimator = null;
        }
    }

    /**
     * Scrolls the feed by the change of the animated distance.
     */
    private static final class ScrollUpdater implements ValueAnimator.AnimatorUpdateListener {
        private final ScrollableState state;
        private float scrolled;

        ScrollUpdater(ScrollableState state) {
            this.state = state;
        }

        @Override
        public void onAnimationUpdate(ValueAnimator animation) {
            try {
                final float value = (Float) animation.getAnimatedValue();
                final float delta = value - scrolled;
                scrolled = value;
                if (delta != 0) {
                    state.patch_dispatchRawDelta(delta);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onAnimationUpdate failure", ex);
                animation.cancel();
            }
        }
    }

    // endregion
}
