/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;

import androidx.annotation.Nullable;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.Callback;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.DrawBehind;
import app.morphe.extension.reddit.utils.ComposeUtils.LayoutCoordinates;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.reddit.utils.RenderNodeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * Restyles feed posts with a picture, gallery or video so the media blends into the title
 * and the action buttons float over it as glass.
 * <p>
 * Function1 and Function2 implementations must not be lambdas, because the extension shrinker
 * removes the invoke method of lambda classes as it is only called by app code.
 */
@SuppressWarnings("unused")
public final class PostCardStylePatch {

    public enum PostCardStyle {
        REDDIT,
        FADE,
        MATCH,
        FULL
    }

    public enum PostCardButtons {
        FROSTED,
        CLEAR,
        COLOR
    }

    public static final class ButtonsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.POST_CARD_STYLE.get() != PostCardStyle.REDDIT;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.POST_CARD_STYLE);
        }
    }

    /**
     * FeedPostSection. Interface added during patching.
     */
    public interface FeedPostSection {
        // Method is added during patching.
        @Nullable
        List<?> patch_getSections();
    }

    /**
     * Section item inside a FeedPostSection. Interface added during patching.
     */
    public interface PostSection {
        // Methods are added during patching.
        @Nullable
        String patch_getKey();

        void patch_draw(Object context, Object composer, int flags);
    }

    private static final PostCardStyle STYLE = Settings.POST_CARD_STYLE.get();
    private static final PostCardButtons BUTTONS = Settings.POST_CARD_BUTTONS.get();
    /**
     * The setting is ignored without the patch, because "Full width feed media" also uses this.
     */
    private static final boolean ENABLED = isPatchIncluded() && STYLE != PostCardStyle.REDDIT;

    private static final float ACTIONS_BOTTOM_PADDING_DP = 4;
    private static final float BOTTOM_ALIGN_BIAS = 1;
    private static final int COMPOSABLE_KEY = 0x50435344;
    private static final int MAX_PARENT_DEPTH = 64;
    private static final float MIN_LAYOUT_CHANGE_PX = 0.5f;
    /**
     * Bits of a Compose Color long that hold the color space. sRGB is 0.
     */
    private static final long COLOR_SPACE_MASK = 0x3F;
    private static final int DEFAULT_DARK_CARD_COLOR = 0xFF121212;

    private static final int ROLE_TOP_FIRST = 1;
    private static final int ROLE_TOP = 2;
    private static final int ROLE_MEDIA = 3;
    private static final int ROLE_TEXT = 4;
    private static final int ROLE_ACTIONS = 5;

    private static final String SELF_PREFIX = "feed_media_content_self_";
    private static final String SELF_IMAGE_PREFIX = "feed_media_content_self_image_";
    private static final String[] MEDIA_PREFIXES = {
            "gallery_section_",
            "gallery_with_footer_section_",
            SELF_IMAGE_PREFIX,
            "feed_media_content_video_",
            "feed_media_youtube_video_"
    };
    private static final String ACTIONS_PREFIX = "feed_post_score_action_bar_";

    private static final String ACTION_BAR_TAG_PREFIX = "actionBar_";
    /**
     * Test tags of the buttons without {@link #ACTION_BAR_TAG_PREFIX}. The full tags must not be
     * used here, because fingerprints of other patches search for them and also find this class.
     */
    private static final Set<String> ACTION_BAR_TAGS = Set.of(
            "vote_button_group",
            "comment_button",
            "repost_button",
            "share_button",
            "mod_button");
    private static final String VOTE_BUTTONS_TAG = "voteButtonGroup";

    /**
     * Cards by the section list of the post.
     */
    private static final WeakIdentityMap<List<?>, CardState> CARD_STATES = new WeakIdentityMap<>();
    private static final WeakIdentityMap<Object, SectionPlan> SECTION_PLANS = new WeakIdentityMap<>();
    /**
     * Used to find the card of a button, and buttons inside other buttons.
     */
    private static final WeakIdentityMap<LayoutCoordinates, CardState> ACTIONS_COORDINATES = new WeakIdentityMap<>();
    private static final WeakIdentityMap<LayoutCoordinates, PillState> PILL_COORDINATES = new WeakIdentityMap<>();

    private static long lastCardColor;
    private static boolean isYouTubeInRepost;

    private PostCardStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static boolean isEnabled() {
        return ENABLED;
    }

    // region Media size.

    /**
     * @return Space at both sides of the media, in pixels. Reddit sizes media for the screen width.
     */
    static int getMediaInset() {
        return Math.round(2 * RoundedPostCardsPatch.getSpacingDp() * ComposeUtils.getDensity());
    }

    /**
     * @param repostPadding Padding at both sides of a repost, in pixels.
     */
    static int getYouTubeInset(int repostPadding) {
        return getMediaInset() + (isYouTubeInRepost ? repostPadding : 0);
    }

    /**
     * Injection point.
     */
    public static void beginYouTube(Object section) {
        if (!ENABLED) return;

        try {
            SectionPlan plan = SECTION_PLANS.get(section);
            isYouTubeInRepost = plan != null && plan.card.isRepost;
        } catch (Exception ex) {
            Logger.printException(() -> "beginYouTube failure", ex);
        }
    }

    // endregion

    // region Post sections.

    /**
     * Injection point.
     * <p>
     * Called right before the background of a post is added, with its final color.
     */
    public static void observeCardColor(long color) {
        lastCardColor = color;
    }

    /**
     * Injection point.
     *
     * @param original If Reddit puts each section into its own box, which {@link #sectionModifier} needs.
     */
    public static boolean beginCard(Object post, boolean original) {
        if (!ENABLED) return original;

        try {
            List<?> sections = ((FeedPostSection) post).patch_getSections();
            return (sections != null && planSections(sections)) || original;
        } catch (Exception ex) {
            Logger.printException(() -> "beginCard failure", ex);
            return original;
        }
    }

    /**
     * Styles posts with one media section, which is followed by the action bar or by text and the
     * action bar. The post inside a repost has no action bar, and the media or text must be last.
     *
     * @return If the post is styled.
     */
    private static boolean planSections(List<?> sections) {
        final int count = sections.size();
        int mediaIndex = -1;
        int mediaCount = 0;
        int lastIndex = -1;
        boolean hasActions = false;
        for (int i = 0; i < count; i++) {
            String key = getSectionKey(sections, i);
            if (key == null) continue;

            lastIndex = i;
            if (isMediaKey(key)) {
                mediaIndex = i;
                mediaCount++;
            } else if (key.startsWith(ACTIONS_PREFIX)) {
                hasActions = true;
            }
        }

        boolean styled = false;
        int textIndex = -1;
        int actionsIndex = -1;
        if (mediaCount == 1 && mediaIndex > 0) {
            int nextIndex = mediaIndex + 1;
            String key = getSectionKey(sections, nextIndex);
            if (key != null && key.startsWith(SELF_PREFIX)) {
                textIndex = nextIndex;
                nextIndex++;
                key = getSectionKey(sections, nextIndex);
            }
            if (key != null && key.startsWith(ACTIONS_PREFIX)) {
                actionsIndex = nextIndex;
            }
            styled = actionsIndex >= 0 || (!hasActions && lastIndex == nextIndex - 1);
        }

        CardState card = null;
        if (styled) {
            card = CARD_STATES.get(sections);
            if (card == null) {
                card = new CardState();
                CARD_STATES.put(sections, card);
            }
            card.hasText = textIndex >= 0;
            //noinspection DataFlowIssue
            card.hasBottomArea = card.hasText
                    || !getSectionKey(sections, mediaIndex).startsWith(SELF_IMAGE_PREFIX);
            card.isRepost = actionsIndex < 0;
            card.setColor(lastCardColor);
        }

        for (int i = 0; i < count; i++) {
            Object section = sections.get(i);
            if (section == null) continue;

            final int role;
            if (!styled) {
                role = 0;
            } else if (i < mediaIndex) {
                role = i == 0 ? ROLE_TOP_FIRST : ROLE_TOP;
            } else if (i == mediaIndex) {
                role = ROLE_MEDIA;
            } else if (i == textIndex) {
                role = ROLE_TEXT;
            } else if (i == actionsIndex) {
                role = ROLE_ACTIONS;
            } else {
                role = 0;
            }

            if (role == 0) {
                SECTION_PLANS.remove(section);
            } else {
                SECTION_PLANS.put(section, new SectionPlan(card, role));
            }
        }
        return styled;
    }

    /**
     * @return Key of the section, or null if there is no section at this index or it has no key.
     */
    @Nullable
    private static String getSectionKey(List<?> sections, int index) {
        Object section = index < sections.size() ? sections.get(index) : null;
        return section != null ? ((PostSection) section).patch_getKey() : null;
    }

    private static boolean isMediaKey(String key) {
        for (String prefix : MEDIA_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     */
    public static Object sectionModifier(Object modifier, Object section) {
        if (!ENABLED) return modifier;

        try {
            SectionPlan plan = SECTION_PLANS.get(section);
            if (plan == null) return modifier;

            CardState card = plan.card;
            return switch (plan.role) {
                case ROLE_TOP_FIRST -> drawBehind(modifier, "titleBackground", card::drawTitleBackground);
                case ROLE_MEDIA -> ((Modifier) onPositioned(modifier, "mediaPositioned", card::onMediaPositioned))
                        .patch_drawWithContent(new MediaDraw(card));
                case ROLE_TEXT -> drawBehind(
                        onPositioned(modifier, "textPositioned", card::onTextPositioned),
                        "textBackground", card::drawBottomBackground);
                case ROLE_ACTIONS -> {
                    if (card.hasBottomArea) {
                        Object positioned = onPositioned(modifier, "actionsPositioned", card::onActionsPositioned);
                        // The background of the text also fills the area of the buttons.
                        yield card.hasText
                                ? positioned
                                : drawBehind(positioned, "actionsBackground", card::drawBottomBackground);
                    }
                    // Without a height the buttons are placed over the bottom of the media.
                    Object floating = ((Modifier) modifier).patch_requiredHeight(0);
                    floating = ((Modifier) floating).patch_wrapContentHeight(BOTTOM_ALIGN_BIAS, true);
                    floating = ((Modifier) floating).patch_padding(0, 0, 0, ACTIONS_BOTTOM_PADDING_DP);
                    // Must be last, so these coordinates are a parent of the coordinates of the buttons.
                    yield onPositioned(floating, "actionsPositioned", card::onActionsPositioned);
                }
                default -> modifier;
            };
        } catch (Exception ex) {
            Logger.printException(() -> "sectionModifier failure", ex);
            return modifier;
        }
    }

    private static Object drawBehind(Object modifier, String name, Consumer<ContentDrawScope> draw) {
        return ((Modifier) modifier).patch_drawWithContent(new DrawBehind(name, draw));
    }

    private static Object onPositioned(Object modifier, String name, Consumer<LayoutCoordinates> action) {
        return ((Modifier) modifier).patch_onGloballyPositioned(new Callback<>(name, action));
    }

    /**
     * Injection point.
     */
    public static void drawSection(Object section, Object context, Object composer, int flags) {
        if (ENABLED) {
            Object darkColors = null;
            Object content = null;
            try {
                SectionPlan plan = SECTION_PLANS.get(section);
                if (plan != null && needsDarkColors(plan)) {
                    content = newComposableLambda(COMPOSABLE_KEY, false, new SectionContent(section, context));
                    darkColors = getDarkColors(composer);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "drawSection failure", ex);
            }
            if (darkColors != null) {
                // No flags, because the content is a new object each time. With flags that say it
                // is unchanged, Compose can skip it and keep showing the old votes and title.
                withColors(darkColors, null, null, null, content, composer, 0, WITH_COLORS_DEFAULTS);
                return;
            }
        }

        ((PostSection) section).patch_draw(context, composer, flags);
    }

    /**
     * @return If the texts and icons of the section must be light, also with the light theme.
     */
    private static boolean needsDarkColors(SectionPlan plan) {
        return switch (plan.role) {
            case ROLE_TOP_FIRST, ROLE_TOP -> STYLE == PostCardStyle.FULL;
            // Without blur the text is on the card color.
            case ROLE_TEXT -> STYLE == PostCardStyle.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
            case ROLE_ACTIONS -> BUTTONS == PostCardButtons.COLOR
                    // Clear buttons below the media show the light card color with the match style.
                    || (BUTTONS == PostCardButtons.CLEAR && !(STYLE == PostCardStyle.MATCH
                            && plan.card.hasBottomArea && !plan.card.draw.isCardDark()));
            default -> false;
        };
    }

    // endregion

    // region Buttons.

    /**
     * Injection point.
     */
    public static Object tagModifier(Object modifier, @Nullable String tag) {
        if (!ENABLED || tag == null || !isButtonTag(tag)) return modifier;

        try {
            PillState pill = new PillState();
            return drawBehind(onPositioned(modifier, "buttonPositioned", pill::onPositioned),
                    "buttonGlass", pill::draw);
        } catch (Exception ex) {
            Logger.printException(() -> "tagModifier failure", ex);
            return modifier;
        }
    }

    private static boolean isButtonTag(String tag) {
        return tag.startsWith(ACTION_BAR_TAG_PREFIX)
                ? ACTION_BAR_TAGS.contains(tag.substring(ACTION_BAR_TAG_PREFIX.length()))
                : tag.equals(VOTE_BUTTONS_TAG);
    }

    private static final class PillState {
        private final PostCardStyleDraw.Pill pill = new PostCardStyleDraw.Pill();
        private WeakReference<LayoutCoordinates> coordinates = new WeakReference<>(null);
        /**
         * Buttons of the card. The card itself is not kept, because a vote replaces its state, and
         * Compose does not always create the other buttons again.
         */
        private WeakReference<LayoutCoordinates> actionsCoordinates = new WeakReference<>(null);
        private boolean isOutsideCard;

        void onPositioned(LayoutCoordinates newCoordinates) {
            LayoutCoordinates oldCoordinates = coordinates.get();
            if (oldCoordinates != newCoordinates) {
                PILL_COORDINATES.remove(oldCoordinates);
                coordinates = new WeakReference<>(newCoordinates);
                isOutsideCard = false;
            }
            PILL_COORDINATES.put(newCoordinates, this);
        }

        void draw(ContentDrawScope scope) {
            LayoutCoordinates pillCoordinates = coordinates.get();
            if (!isAttached(pillCoordinates)) return;

            CardState card = getCard(pillCoordinates);
            if (card == null) return;

            LayoutCoordinates area = (card.hasBottomArea ? card.actionsCoordinates : card.mediaCoordinates).get();
            final boolean hasPosition = isAttached(area);
            float x = 0;
            float y = 0;
            if (hasPosition) {
                final long position = area.patch_localPositionOf(pillCoordinates, 0);
                x = unpackFirst(position);
                y = unpackSecond(position);
                if (card.hasText) {
                    // The area below the media starts with the text.
                    y += card.textHeight.read();
                }
            }

            final long size = scope.patch_getSize();
            card.draw.drawPill(scope.patch_getCanvas().patch_getNativeCanvas(), pill,
                    unpackFirst(size), unpackSecond(size), card.hasBottomArea, hasPosition, x, y);
        }

        /**
         * @return Card with this button, or null if the button is not in a styled card or is
         *         inside another button.
         */
        @Nullable
        private CardState getCard(LayoutCoordinates pillCoordinates) {
            if (isOutsideCard) return null;

            LayoutCoordinates known = actionsCoordinates.get();
            if (isAttached(known)) {
                CardState card = ACTIONS_COORDINATES.get(known);
                if (card != null) return card;
            }

            LayoutCoordinates parent = pillCoordinates.patch_getParent();
            for (int i = 0; parent != null && i < MAX_PARENT_DEPTH; i++) {
                if (PILL_COORDINATES.get(parent) != null) break;

                CardState card = ACTIONS_COORDINATES.get(parent);
                if (card != null) {
                    actionsCoordinates = new WeakReference<>(parent);
                    return card;
                }
                parent = parent.patch_getParent();
            }
            isOutsideCard = true;
            return null;
        }
    }

    private static boolean isAttached(@Nullable LayoutCoordinates coordinates) {
        return coordinates != null && coordinates.patch_isAttached();
    }

    // endregion

    // region Cards.

    private record SectionPlan(CardState card, int role) {
    }

    /**
     * Layout value that redraws the sections that read it when it changes.
     */
    private static final class LayoutValue {
        private final MutableState state = (MutableState) Objects.requireNonNull(ComposeUtils.newMutableState(0f));
        private float value;

        float read() {
            return (Float) state.patch_getValue();
        }

        void set(float newValue) {
            if (Math.abs(newValue - value) >= MIN_LAYOUT_CHANGE_PX) {
                value = newValue;
                state.patch_setValue(newValue);
            }
        }
    }

    /**
     * State of a styled post. The coordinates are weak references, because strong references would
     * keep the section list of the post, which is the weak key of this state.
     */
    private static final class CardState {
        final PostCardStyleDraw draw = new PostCardStyleDraw(STYLE, BUTTONS);

        final LayoutValue mediaTop = new LayoutValue();
        final LayoutValue mediaWidth = new LayoutValue();
        final LayoutValue mediaHeight = new LayoutValue();
        final LayoutValue textHeight = new LayoutValue();
        final LayoutValue actionsHeight = new LayoutValue();
        float bottomAreaWidth;

        WeakReference<LayoutCoordinates> mediaCoordinates = new WeakReference<>(null);
        WeakReference<LayoutCoordinates> actionsCoordinates = new WeakReference<>(null);

        boolean hasText;
        /**
         * If the buttons are below the media. Otherwise, they float over the media.
         */
        boolean hasBottomArea;
        boolean isRepost;

        CardState() {
            draw.setCardColor(Utils.isDarkModeEnabled() ? DEFAULT_DARK_CARD_COLOR : Color.WHITE);
        }

        /**
         * @param color Compose color.
         */
        void setColor(long color) {
            final int argb = (int) (color >>> 32);
            if ((color & COLOR_SPACE_MASK) == 0 && Color.alpha(argb) != 0) {
                draw.setCardColor(argb | 0xFF000000);
            }
        }

        void onMediaPositioned(LayoutCoordinates coordinates) {
            if (mediaCoordinates.get() != coordinates) {
                mediaCoordinates = new WeakReference<>(coordinates);
            }
            final long size = coordinates.patch_getSize();
            mediaTop.set(unpackSecond(coordinates.patch_positionInParent()));
            mediaWidth.set(getWidth(size));
            mediaHeight.set(getHeight(size));
        }

        void onTextPositioned(LayoutCoordinates coordinates) {
            setBottomSectionSize(coordinates, textHeight);
        }

        void onActionsPositioned(LayoutCoordinates coordinates) {
            LayoutCoordinates oldCoordinates = actionsCoordinates.get();
            if (oldCoordinates != coordinates) {
                ACTIONS_COORDINATES.remove(oldCoordinates);
                actionsCoordinates = new WeakReference<>(coordinates);
            }
            ACTIONS_COORDINATES.put(coordinates, this);

            if (hasBottomArea) {
                setBottomSectionSize(coordinates, actionsHeight);
            }
        }

        private void setBottomSectionSize(LayoutCoordinates coordinates, LayoutValue height) {
            final long size = coordinates.patch_getSize();
            if (getWidth(size) > 0 && getHeight(size) > 0) {
                bottomAreaWidth = getWidth(size);
                height.set(getHeight(size));
            }
        }

        private static int getWidth(long intSize) {
            return (int) (intSize >>> 32);
        }

        private static int getHeight(long intSize) {
            return (int) intSize;
        }

        void drawTitleBackground(ContentDrawScope scope) {
            final float width = unpackFirst(scope.patch_getSize());
            final float mediaWidth = this.mediaWidth.read();
            draw.drawTitleBackground(scope.patch_getCanvas().patch_getNativeCanvas(),
                    width > 0 ? width : mediaWidth, mediaTop.read(), mediaWidth, mediaHeight.read());
        }

        /**
         * Draws the background of all sections below the media, from the first one of them.
         */
        void drawBottomBackground(ContentDrawScope scope) {
            // The blurred media also depends on the size of the media.
            mediaHeight.read();

            final long size = scope.patch_getSize();
            final float text = hasText ? textHeight.read() : 0;
            draw.drawBottomBackground(scope.patch_getCanvas().patch_getNativeCanvas(), unpackFirst(size),
                    hasText ? text + actionsHeight.read() : unpackSecond(size), hasText, text);
        }

        void drawMediaOverlay(ContentDrawScope scope) {
            Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
            final long size = scope.patch_getSize();
            float bottomHeight = 0;
            if (hasBottomArea) {
                bottomHeight = actionsHeight.read() + (hasText ? textHeight.read() : 0);
            }
            draw.drawMediaOverlay(canvas, unpackFirst(size), unpackSecond(size), mediaTop.read(),
                    hasText, bottomAreaWidth, bottomHeight);
        }
    }

    /**
     * Records the media, so it can also be drawn blurred, and draws over its edges.
     */
    private static final class MediaDraw implements Function1<ContentDrawScope, Object> {
        private final CardState card;

        MediaDraw(CardState card) {
            this.card = card;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (RenderNodeUtils.drawContentInto(scope, card.draw.getMediaNode())) {
                    card.draw.onMediaChanged();
                }
            } else {
                scope.patch_drawContent();
            }

            try {
                card.drawMediaOverlay(scope);
            } catch (Exception ex) {
                Logger.printException(() -> "drawMediaOverlay failure", ex);
            }
            return null;
        }
    }

    private static final class SectionContent implements Function2<Object, Object, Object> {
        private final Object section;
        private final Object context;

        SectionContent(Object section, Object context) {
            this.section = section;
            this.context = context;
        }

        @Override
        @Nullable
        public Object invoke(Object composer, Object changed) {
            ((PostSection) section).patch_draw(context, composer, 0);
            return null;
        }
    }

    // endregion

    /**
     * Map with weak keys that are compared by identity, because different sections and lists of the
     * app can be equal. Only used by the main thread. Changes nothing and allocates nothing if an
     * entry is added again, as this is done for each scrolled frame.
     */
    private static final class WeakIdentityMap<K, V> {
        private static final class WeakKey extends WeakReference<Object> {
            private final int hash;

            WeakKey(Object key, ReferenceQueue<Object> queue) {
                super(key, queue);
                hash = System.identityHashCode(key);
            }

            @Override
            public int hashCode() {
                return hash;
            }

            // Uses the identity equals of the super class, since put() never adds a key twice.
        }

        /**
         * Finds the weak key of an object.
         */
        private static final class LookupKey {
            @Nullable
            private Object key;

            @Override
            public int hashCode() {
                return System.identityHashCode(key);
            }

            @Override
            public boolean equals(@Nullable Object other) {
                return other instanceof WeakKey weakKey && weakKey.get() == key;
            }
        }

        private final Map<Object, V> map = new HashMap<>();
        private final ReferenceQueue<Object> collectedKeys = new ReferenceQueue<>();
        private final LookupKey lookupKey = new LookupKey();

        @Nullable
        V get(K key) {
            lookupKey.key = key;
            V value = map.get(lookupKey);
            lookupKey.key = null;
            return value;
        }

        void put(K key, V value) {
            if (get(key) == value) return;

            for (Object collected = collectedKeys.poll(); collected != null; collected = collectedKeys.poll()) {
                map.remove(collected);
            }
            remove(key);
            map.put(new WeakKey(key, collectedKeys), value);
        }

        void remove(@Nullable K key) {
            if (key == null) return;

            lookupKey.key = key;
            map.remove(lookupKey);
            lookupKey.key = null;
        }
    }

    // region Reddit methods.

    /**
     * Parameters 1 to 3 of {@link #withColors} use their default value.
     */
    private static final int WITH_COLORS_DEFAULTS = 0b1110;

    /**
     * @return Colors of the dark theme.
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object getDarkColors(Object composer) {
        return null; // Modified during patching.
    }

    /**
     * Draws a composable with other theme colors.
     */
    private static void withColors(Object colors, @Nullable Object unused1, @Nullable Object unused2,
                                   @Nullable Object unused3, Object content, Object composer,
                                   int changed, int defaults) {
        // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newComposableLambda(int key, boolean tracked, Object block) {
        return null; // Modified during patching.
    }

    // endregion
}
