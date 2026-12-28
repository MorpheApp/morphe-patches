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
import android.graphics.RecordingCanvas;
import android.os.Build;

import androidx.annotation.Nullable;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.Callback;
import app.morphe.extension.reddit.utils.ComposeUtils.ComposeCanvas;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.DrawBehind;
import app.morphe.extension.reddit.utils.ComposeUtils.LayoutCoordinates;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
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

    static final PostCardStyle STYLE = Settings.POST_CARD_STYLE.get();
    static final PostCardButtons BUTTONS = Settings.POST_CARD_BUTTONS.get();

    private static final float BOTTOM_PADDING_DP = 4f;
    private static final float BOTTOM_ALIGN_BIAS = 1f;
    private static final int COMPOSABLE_KEY = 0x50435344;
    private static final int MAX_BEFORE_PRUNE = 64;
    private static final int MAX_PARENT_DEPTH = 64;
    private static final long COLOR_SPACE_MASK = 0x3FL;
    private static final int DEFAULT_DARK_CARD_COLOR = 0xFF121212;
    private static final double DARK_LUMINANCE = 127.5;

    private static final int ROLE_TOP_FIRST = 1;
    private static final int ROLE_TOP = 2;
    private static final int ROLE_MEDIA = 3;
    private static final int ROLE_ACTIONS = 4;
    private static final int ROLE_TEXT = 5;

    private static final String[] MEDIA_PREFIXES = {
            "gallery_section_",
            "gallery_with_footer_section_",
            "feed_media_content_self_image_",
            "feed_media_content_video_",
            "feed_media_youtube_video_"
    };
    private static final String ACTIONS_PREFIX = "feed_post_score_action_bar_";
    private static final String SELF_PREFIX = "feed_media_content_self_";
    private static final String SELF_IMAGE_PREFIX = "feed_media_content_self_image_";

    private static final Set<String> PILL_TAGS = STYLE == PostCardStyle.REDDIT
            ? Set.of()
            : Set.of(
                    "actionBar_vote_button_group",
                    "voteButtonGroup",
                    "actionBar_comment_button",
                    "actionBar_repost_button",
                    "actionBar_share_button",
                    "actionBar_mod_button");

    private static final WeakIdentityMap<Object, CardState> CARD_STATES = new WeakIdentityMap<>();
    private static final WeakIdentityMap<Object, SectionPlan> SECTION_PLANS = new WeakIdentityMap<>();
    private static final WeakIdentityMap<LayoutCoordinates, CardState> ACTIONS_COORDS = new WeakIdentityMap<>();
    private static final WeakIdentityMap<LayoutCoordinates, PillState> PILL_COORDS = new WeakIdentityMap<>();

    private static long lastCardColor;
    private static boolean youtubeInRepost;

    private PostCardStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Called right before the card background modifier with the final color.
     */
    public static void observeCardColor(long color) {
        if (STYLE == PostCardStyle.REDDIT) {
            return;
        }
        lastCardColor = color;
    }

    /**
     * Injection point.
     */
    public static boolean insetMedia(boolean inset) {
        if (STYLE == PostCardStyle.REDDIT) {
            return inset;
        }
        return false;
    }

    /**
     * Injection point.
     */
    public static void beginYoutube(@Nullable Object section) {
        if (STYLE == PostCardStyle.REDDIT) {
            return;
        }
        try {
            SectionPlan plan = section != null ? SECTION_PLANS.get(section) : null;
            youtubeInRepost = plan != null && plan.state.repostInner;
        } catch (Exception ex) {
            Logger.printException(() -> "beginYoutube failure", ex);
            youtubeInRepost = false;
        }
    }

    /**
     * Injection point.
     */
    public static float youtubeInset(float inset) {
        return STYLE == PostCardStyle.REDDIT ? inset : 0f;
    }

    /**
     * Injection point. Reddit sizes YouTube videos from the window width,
     * so subtract card spacing and repost padding.
     */
    public static float youtubeWidthInset(float inset) {
        if (STYLE == PostCardStyle.REDDIT) {
            return inset;
        }
        return 2f * RoundedPostCardsPatch.getSpacingDp() + (youtubeInRepost ? inset : 0f);
    }

    /**
     * Injection point.
     */
    public static Object youtubeShape(Object modifier) {
        if (STYLE == PostCardStyle.REDDIT) {
            Object rounded = roundMedia(modifier);
            return rounded != null ? rounded : modifier;
        }
        return modifier;
    }

    /**
     * Injection point.
     */
    public static boolean beginCard(Object self, boolean own) {
        if (STYLE == PostCardStyle.REDDIT) {
            return own;
        }
        try {
            List<?> sections = ((FeedPostSection) self).patch_getSections();
            if (sections == null) {
                return own;
            }
            final int count = sections.size();
            final int mediaIndex = findEligibleMediaIndex(sections, count);
            if (mediaIndex < 0) {
                for (int i = 0; i < count; i++) {
                    Object section = sections.get(i);
                    if (section != null) {
                        SECTION_PLANS.remove(section);
                    }
                }
                return own;
            }

            String mediaKey = ((PostSection) sections.get(mediaIndex)).patch_getKey();
            if (mediaKey == null) {
                return own;
            }
            int textIndex = -1;
            if (mediaIndex + 1 < count) {
                Object next = sections.get(mediaIndex + 1);
                String nextKey = next != null ? ((PostSection) next).patch_getKey() : null;
                if (nextKey != null && isTextKey(nextKey)) {
                    textIndex = mediaIndex + 1;
                }
            }
            int actionsIndex = -1;
            final int afterMedia = textIndex >= 0 ? textIndex + 1 : mediaIndex + 1;
            if (afterMedia < count) {
                Object next = sections.get(afterMedia);
                String nextKey = next != null ? ((PostSection) next).patch_getKey() : null;
                if (nextKey != null && nextKey.startsWith(ACTIONS_PREFIX)) {
                    actionsIndex = afterMedia;
                }
            }

            final boolean hasText = textIndex >= 0;
            final boolean stripBelow = hasText || !mediaKey.startsWith(SELF_IMAGE_PREFIX);
            final boolean repostInner = actionsIndex < 0;
            CardState state = CARD_STATES.get(sections);
            if (state == null) {
                MutableState topState = (MutableState) ComposeUtils.newMutableState(0f);
                MutableState widthState = (MutableState) ComposeUtils.newMutableState(0f);
                MutableState heightState = (MutableState) ComposeUtils.newMutableState(0f);
                MutableState textHeightState = (MutableState) ComposeUtils.newMutableState(0f);
                MutableState actionsHeightState = (MutableState) ComposeUtils.newMutableState(0f);
                if (topState == null || widthState == null || heightState == null
                        || textHeightState == null || actionsHeightState == null) {
                    return own;
                }
                state = new CardState(
                        topState, widthState, heightState, textHeightState, actionsHeightState,
                        stripBelow, hasText, repostInner);
                CARD_STATES.put(sections, state);
            } else {
                state.stripBelow = stripBelow;
                state.hasText = hasText;
                state.repostInner = repostInner;
                if (!hasText && state.textHeight != 0f) {
                    state.textHeight = 0f;
                    state.textHeightState.patch_setValue(0f);
                }
            }
            state.updateColor(lastCardColor);

            for (int i = 0; i < count; i++) {
                Object section = sections.get(i);
                if (section == null) {
                    continue;
                }
                final int role;
                if (i == 0) {
                    role = ROLE_TOP_FIRST;
                } else if (i < mediaIndex) {
                    role = ROLE_TOP;
                } else if (i == mediaIndex) {
                    role = ROLE_MEDIA;
                } else if (i == textIndex) {
                    role = ROLE_TEXT;
                } else if (i == actionsIndex) {
                    role = ROLE_ACTIONS;
                } else {
                    SECTION_PLANS.remove(section);
                    continue;
                }
                SECTION_PLANS.put(section, new SectionPlan(state, role));
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "beginCard failure", ex);
            return own;
        }
    }

    private static int findEligibleMediaIndex(List<?> sections, int count) {
        int mediaCount = 0;
        int mediaIndex = -1;
        int textIndex = -1;
        int lastKeyedIndex = -1;
        boolean hasActions = false;
        boolean actionsFollowsMedia = false;

        for (int i = 0; i < count; i++) {
            Object section = sections.get(i);
            String key = section != null ? ((PostSection) section).patch_getKey() : null;
            if (key == null) {
                continue;
            }
            lastKeyedIndex = i;
            if (key.startsWith(ACTIONS_PREFIX)) {
                hasActions = true;
                if (mediaCount == 1
                        && (i == mediaIndex + 1 || (textIndex == mediaIndex + 1 && i == textIndex + 1))) {
                    actionsFollowsMedia = true;
                }
            }
            if (mediaCount == 1 && i == mediaIndex + 1 && isTextKey(key)) {
                textIndex = i;
            }
            if (isMediaKey(key)) {
                mediaCount++;
                mediaIndex = i;
            }
        }

        if (mediaCount != 1 || mediaIndex <= 0) {
            return -1;
        }
        // Style normal cards with an action bar after media (or media + text),
        // and repost inner cards without one.
        final int tailIndex = textIndex == mediaIndex + 1 ? textIndex : mediaIndex;
        final boolean repostInner = !hasActions && tailIndex == lastKeyedIndex;
        return (actionsFollowsMedia || repostInner) ? mediaIndex : -1;
    }

    /**
     * Injection point.
     */
    public static Object sectionModifier(Object modifier, @Nullable Object section) {
        if (STYLE == PostCardStyle.REDDIT || section == null) {
            return modifier;
        }
        try {
            SectionPlan plan = SECTION_PLANS.get(section);
            if (plan == null) {
                return modifier;
            }
            CardState state = plan.state;
            return switch (plan.role) {
                case ROLE_TOP_FIRST -> ((Modifier) modifier).patch_drawWithContent(
                        new DrawBehind("topBackground", scope -> drawTopBackground(scope, state)));
                case ROLE_MEDIA -> {
                    Object positioned = ((Modifier) modifier).patch_onGloballyPositioned(
                            new Callback<LayoutCoordinates>("mediaPositioned", coords -> onMediaPositioned(coords, state)));
                    yield ((Modifier) positioned).patch_drawWithContent(new MediaRecordDraw(state));
                }
                case ROLE_TEXT -> {
                    Object positioned = ((Modifier) modifier).patch_onGloballyPositioned(
                            new Callback<LayoutCoordinates>("textPositioned", coords -> onTextPositioned(coords, state)));
                    yield ((Modifier) positioned).patch_drawWithContent(
                            new DrawBehind("textBackground", scope -> drawBottomBackground(scope, state)));
                }
                case ROLE_ACTIONS -> {
                    if (state.stripBelow) {
                        Object positioned = ((Modifier) modifier).patch_onGloballyPositioned(
                                new Callback<LayoutCoordinates>("actionsPositioned", coords -> onActionsPositioned(coords, state)));
                        if (state.hasText) {
                            yield positioned;
                        }
                        yield ((Modifier) positioned).patch_drawWithContent(
                                new DrawBehind("bottomBackground", scope -> drawBottomBackground(scope, state)));
                    }
                    Object zeroH = ((Modifier) modifier).patch_requiredHeight(0f);
                    Object wrapped = ((Modifier) zeroH).patch_wrapContentHeight(BOTTOM_ALIGN_BIAS, true);
                    Object padded = ((Modifier) wrapped).patch_padding(0f, 0f, 0f, BOTTOM_PADDING_DP);
                    // Put onGloballyPositioned last so patch_getParent from pills reaches the registered inner coords.
                    yield ((Modifier) padded).patch_onGloballyPositioned(
                            new Callback<LayoutCoordinates>("actionsPositioned", coords -> onActionsPositioned(coords, state)));
                }
                default -> modifier;
            };
        } catch (Exception ex) {
            Logger.printException(() -> "sectionModifier failure", ex);
            return modifier;
        }
    }

    /**
     * Injection point.
     */
    public static void drawSection(Object section, Object context, Object composer, int flags) {
        if (STYLE == PostCardStyle.REDDIT) {
            ((PostSection) section).patch_draw(context, composer, flags);
            return;
        }
        Object dark = null;
        Object lambda = null;
        try {
            SectionPlan plan = SECTION_PLANS.get(section);
            if (plan != null && needsDarkColors(plan)) {
                dark = darkColors(composer);
                if (dark != null) {
                    lambda = newComposableLambda(
                            COMPOSABLE_KEY, false, new SectionContent(section, context));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawSection failure", ex);
            dark = null;
            lambda = null;
        }
        if (dark != null && lambda != null) {
            withColors(dark, null, null, null, lambda, composer, 24576, 14);
            return;
        }
        ((PostSection) section).patch_draw(context, composer, flags);
    }

    /**
     * Injection point.
     */
    public static Object tagModifier(Object modifier, @Nullable String tag) {
        if (STYLE == PostCardStyle.REDDIT || tag == null || !PILL_TAGS.contains(tag)) {
            return modifier;
        }
        try {
            PillState pill = new PillState();
            Object positioned = ((Modifier) modifier).patch_onGloballyPositioned(
                    new Callback<LayoutCoordinates>("pillPositioned", pill::onPositioned));
            return ((Modifier) positioned).patch_drawWithContent(
                    new DrawBehind("pillDraw", pill::drawGlass));
        } catch (Exception ex) {
            Logger.printException(() -> "tagModifier failure", ex);
            return modifier;
        }
    }

    private static boolean needsDarkColors(SectionPlan plan) {
        final int role = plan.role;
        if (role == ROLE_TOP_FIRST || role == ROLE_TOP) {
            return STYLE == PostCardStyle.FULL;
        }
        if (role == ROLE_TEXT) {
            return STYLE == PostCardStyle.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        }
        if (role == ROLE_ACTIONS) {
            if (STYLE == PostCardStyle.MATCH
                    && BUTTONS == PostCardButtons.CLEAR
                    && plan.state.stripBelow
                    && !plan.state.draw.isCardDark()) {
                return false;
            }
            return BUTTONS == PostCardButtons.CLEAR || BUTTONS == PostCardButtons.COLOR;
        }
        return false;
    }

    private static boolean isTextKey(String key) {
        return key.startsWith(SELF_PREFIX) && !key.startsWith(SELF_IMAGE_PREFIX);
    }

    private static boolean isMediaKey(String key) {
        for (String prefix : MEDIA_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static float readFloatState(MutableState state) {
        Object raw = state.patch_getValue();
        return raw instanceof Number number ? number.floatValue() : 0f;
    }

    private static boolean coordsAttachedSafe(@Nullable LayoutCoordinates coords) {
        if (coords == null) {
            return false;
        }
        try {
            return coords.patch_isAttached();
        } catch (Exception ex) {
            Logger.printException(() -> "coordsAttached failure", ex);
            return false;
        }
    }

    static boolean isDarkColor(int argb) {
        final int r = (argb >>> 16) & 0xFF;
        final int g = (argb >>> 8) & 0xFF;
        final int b = argb & 0xFF;
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) <= DARK_LUMINANCE;
    }

    private static void pruneDetached(WeakIdentityMap<LayoutCoordinates, ?> map) {
        if (map.size() <= MAX_BEFORE_PRUNE) {
            return;
        }
        map.pruneIf(key -> !coordsAttachedSafe(key));
    }

    private static void drawTopBackground(ContentDrawScope scope, CardState state) {
        // Reading these states subscribes the top section to media layout updates.
        final float mediaTop = readFloatState(state.mediaTopState);
        final float mediaW = readFloatState(state.mediaWidthState);
        final float mediaH = readFloatState(state.mediaHeightState);
        final long size = scope.patch_getSize();
        float w = unpackFirst(size);
        if (w <= 0f) {
            w = mediaW;
        }
        Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
        if (w > 0f && mediaTop > 0f) {
            state.draw.drawTitleBackground(canvas, w, mediaTop, mediaW, mediaH);
        }
    }

    private static void onMediaPositioned(LayoutCoordinates coords, CardState state) {
        state.setMediaCoords(coords);
        final long pos = coords.patch_positionInParent();
        final float top = unpackSecond(pos);
        final long size = coords.patch_getSize();
        final float w = (int) (size >>> 32);
        final float h = (int) size;
        if (Math.abs(top - state.mediaTop) >= 0.5f) {
            state.mediaTop = top;
            state.mediaTopState.patch_setValue(top);
        }
        if (Math.abs(w - state.mediaWidth) >= 0.5f) {
            state.mediaWidth = w;
            state.mediaWidthState.patch_setValue(w);
        }
        if (Math.abs(h - state.mediaHeight) >= 0.5f) {
            state.mediaHeight = h;
            state.mediaHeightState.patch_setValue(h);
        }
    }

    private static void onTextPositioned(LayoutCoordinates coords, CardState state) {
        final long size = coords.patch_getSize();
        final float w = (int) (size >>> 32);
        final float h = (int) size;
        if (w > 0f && h > 0f) {
            if (state.actionsWidth <= 0f) {
                state.actionsWidth = w;
            }
            if (Math.abs(h - state.textHeight) >= 0.5f) {
                state.textHeight = h;
                state.textHeightState.patch_setValue(h);
            }
        }
    }

    private static void onActionsPositioned(LayoutCoordinates coords, CardState state) {
        state.setActionsCoords(coords);
        if (state.stripBelow) {
            final long size = coords.patch_getSize();
            final float w = (int) (size >>> 32);
            final float h = (int) size;
            if (w > 0f && h > 0f) {
                state.actionsWidth = w;
                if (Math.abs(h - state.actionsHeight) >= 0.5f) {
                    state.actionsHeight = h;
                    state.actionsHeightState.patch_setValue(h);
                }
            }
        }
    }

    private static void drawBottomBackground(ContentDrawScope scope, CardState state) {
        // Subscribe to media height and strip heights so bottom blur updates if any resizes.
        readFloatState(state.mediaHeightState);
        final float textH = state.hasText ? readFloatState(state.textHeightState) : 0f;
        final float actionsH = state.hasText ? readFloatState(state.actionsHeightState) : 0f;
        final long size = scope.patch_getSize();
        final float w = unpackFirst(size);
        final float h = state.hasText ? (textH + actionsH) : unpackSecond(size);
        Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
        if (w > 0f && h > 0f) {
            state.draw.drawBottomBackground(canvas, w, h, state.hasText, textH);
        }
    }

    private static final class SectionPlan {
        final CardState state;
        final int role;

        SectionPlan(CardState state, int role) {
            this.state = state;
            this.role = role;
        }
    }

    private static final class CardState {
        final MutableState mediaTopState;
        final MutableState mediaWidthState;
        final MutableState mediaHeightState;
        final MutableState textHeightState;
        final MutableState actionsHeightState;
        final PostCardStyleDraw draw = new PostCardStyleDraw();
        boolean stripBelow;
        boolean hasText;
        boolean repostInner;
        float mediaTop;
        float mediaWidth;
        float mediaHeight;
        float textHeight;
        float actionsWidth;
        float actionsHeight;
        @Nullable
        WeakReference<LayoutCoordinates> mediaCoords;
        @Nullable
        WeakReference<LayoutCoordinates> actionsCoords;

        CardState(
                MutableState mediaTopState,
                MutableState mediaWidthState,
                MutableState mediaHeightState,
                MutableState textHeightState,
                MutableState actionsHeightState,
                boolean stripBelow,
                boolean hasText,
                boolean repostInner) {
            this.mediaTopState = mediaTopState;
            this.mediaWidthState = mediaWidthState;
            this.mediaHeightState = mediaHeightState;
            this.textHeightState = textHeightState;
            this.actionsHeightState = actionsHeightState;
            this.stripBelow = stripBelow;
            this.hasText = hasText;
            this.repostInner = repostInner;
            final boolean dark = Utils.isDarkModeEnabled();
            this.draw.setCardColor(dark ? DEFAULT_DARK_CARD_COLOR : Color.WHITE, dark);
        }

        void updateColor(long color) {
            if (color == 0L || (color & COLOR_SPACE_MASK) != 0L) {
                return;
            }
            int argb = (int) (color >>> 32);
            if ((argb >>> 24) == 0) {
                return;
            }
            argb |= 0xFF000000;
            draw.setCardColor(argb, isDarkColor(argb));
        }

        void setMediaCoords(LayoutCoordinates coords) {
            mediaCoords = new WeakReference<>(coords);
        }

        void setActionsCoords(LayoutCoordinates coords) {
            LayoutCoordinates old = actionsCoords != null ? actionsCoords.get() : null;
            if (old != null && old != coords) {
                ACTIONS_COORDS.remove(old);
            }
            actionsCoords = new WeakReference<>(coords);
            ACTIONS_COORDS.put(coords, this);
            pruneDetached(ACTIONS_COORDS);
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
            return kotlinUnit();
        }
    }

    private static final class MediaRecordDraw implements Function1<ContentDrawScope, Object> {
        private final CardState state;

        MediaRecordDraw(CardState state) {
            this.state = state;
        }

        @Override
        @Nullable
        public Object invoke(ContentDrawScope scope) {
            boolean drawn = false;
            try {
                final float mediaTop = readFloatState(state.mediaTopState);
                // Subscribe to strip heights so the bottom seam draws once known.
                final float textH = state.hasText ? readFloatState(state.textHeightState) : 0f;
                final float actionsH = state.stripBelow ? readFloatState(state.actionsHeightState) : 0f;
                final float stripH = textH + actionsH;
                final float stripW = state.stripBelow ? state.actionsWidth : 0f;
                ComposeCanvas cc = scope.patch_getCanvas();
                Canvas real = cc.patch_getNativeCanvas();
                final long size = scope.patch_getSize();
                final float wFloat = unpackFirst(size);
                final float hFloat = unpackSecond(size);
                final int w = (int) Math.ceil(wFloat);
                final int h = (int) Math.ceil(hFloat);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                        || !real.isHardwareAccelerated() || w <= 0 || h <= 0) {
                    drawn = true;
                    scope.patch_drawContent();
                    if (wFloat > 0f && hFloat > 0f) {
                        state.draw.drawMediaOverlay(
                                real, wFloat, hFloat, mediaTop, state.stripBelow, state.hasText, stripW, stripH);
                    }
                    return null;
                }

                RecordingCanvas rec = state.draw.beginMediaRecording(w, h);
                cc.patch_setNativeCanvas(rec);
                try {
                    drawn = true;
                    scope.patch_drawContent();
                } finally {
                    cc.patch_setNativeCanvas(real);
                    state.draw.endMediaRecording();
                }
                state.draw.drawMediaAndOverlay(
                        real, wFloat, hFloat, mediaTop, state.stripBelow, state.hasText, stripW, stripH);
            } catch (Exception ex) {
                Logger.printException(() -> "MediaRecordDraw failure", ex);
                if (!drawn) {
                    scope.patch_drawContent();
                }
            }
            return null;
        }
    }

    private static final class PillState {
        final PostCardStyleDraw.PillDraw drawState = new PostCardStyleDraw.PillDraw();
        @Nullable
        WeakReference<LayoutCoordinates> coordsRef;
        @Nullable
        WeakReference<CardState> cardRef;
        boolean lookupDone;
        boolean nested;

        void onPositioned(LayoutCoordinates coords) {
            LayoutCoordinates old = coordsRef != null ? coordsRef.get() : null;
            if (old != null && old != coords) {
                PILL_COORDS.remove(old);
                lookupDone = false;
                cardRef = null;
                nested = false;
            }
            coordsRef = new WeakReference<>(coords);
            PILL_COORDS.put(coords, this);
            pruneDetached(PILL_COORDS);
        }

        void drawGlass(ContentDrawScope scope) {
            LayoutCoordinates pillCoords = coordsRef != null ? coordsRef.get() : null;
            if (!coordsAttachedSafe(pillCoords)) {
                return;
            }
            CardState card = resolveCard(pillCoords);
            if (card == null || nested) {
                return;
            }
            final long size = scope.patch_getSize();
            final float w = unpackFirst(size);
            final float h = unpackSecond(size);
            if (w <= 0f || h <= 0f) {
                return;
            }
            final float textH = card.hasText ? readFloatState(card.textHeightState) : 0f;
            Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();
            float srcX = 0f;
            float srcY = 0f;
            boolean hasSrc = false;
            LayoutCoordinates refCoords = card.stripBelow
                    ? (card.actionsCoords != null ? card.actionsCoords.get() : null)
                    : (card.mediaCoords != null ? card.mediaCoords.get() : null);
            if (coordsAttachedSafe(refCoords)) {
                final long pos = refCoords.patch_localPositionOf(pillCoords, 0L);
                srcX = unpackFirst(pos);
                srcY = unpackSecond(pos);
                hasSrc = true;
            }
            card.draw.drawPillGlass(canvas, drawState, w, h, card.stripBelow, textH, srcX, srcY, hasSrc);
        }

        @Nullable
        private CardState resolveCard(LayoutCoordinates pillCoords) {
            if (lookupDone) {
                CardState cached = cardRef != null ? cardRef.get() : null;
                if (cached == null) {
                    return null;
                }
                LayoutCoordinates actionsCoords = cached.actionsCoords != null ? cached.actionsCoords.get() : null;
                if (coordsAttachedSafe(actionsCoords)) {
                    return cached;
                }
                lookupDone = false;
                cardRef = null;
                nested = false;
            }
            boolean isNested = false;
            CardState found = null;
            LayoutCoordinates cur = pillCoords.patch_getParent();
            int depth = 0;
            while (cur != null && depth < MAX_PARENT_DEPTH) {
                if (!isNested && PILL_COORDS.get(cur) != null) {
                    isNested = true;
                }
                CardState candidate = ACTIONS_COORDS.get(cur);
                if (candidate != null) {
                    found = candidate;
                    break;
                }
                cur = cur.patch_getParent();
                depth++;
            }
            nested = isNested;
            cardRef = found != null ? new WeakReference<>(found) : null;
            lookupDone = true;
            return found;
        }
    }

    private static final class WeakIdentityMap<K, V> {
        private final HashMap<IdentityWeakKey<K>, V> map = new HashMap<>();
        private final ReferenceQueue<K> queue = new ReferenceQueue<>();

        @Nullable
        V get(@Nullable K key) {
            drain();
            if (key == null) {
                return null;
            }
            return map.get(new IdentityWeakKey<>(key));
        }

        void put(@Nullable K key, V value) {
            drain();
            if (key == null) {
                return;
            }
            map.put(new IdentityWeakKey<>(key, queue), value);
        }

        void remove(@Nullable K key) {
            drain();
            if (key == null) {
                return;
            }
            map.remove(new IdentityWeakKey<>(key));
        }

        int size() {
            return map.size();
        }

        void pruneIf(Predicate<K> predicate) {
            drain();
            Iterator<Map.Entry<IdentityWeakKey<K>, V>> it = map.entrySet().iterator();
            while (it.hasNext()) {
                K ref = it.next().getKey().get();
                if (ref == null || predicate.test(ref)) {
                    it.remove();
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void drain() {
            IdentityWeakKey<K> ref;
            while ((ref = (IdentityWeakKey<K>) queue.poll()) != null) {
                map.remove(ref);
            }
        }
    }

    private static final class IdentityWeakKey<K> extends WeakReference<K> {
        private final int hash;

        IdentityWeakKey(K referent) {
            super(referent);
            this.hash = System.identityHashCode(referent);
        }

        IdentityWeakKey(K referent, ReferenceQueue<K> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof IdentityWeakKey<?> other)) {
                return false;
            }
            Object mine = get();
            return mine != null && mine == other.get();
        }
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object darkColors(Object composer) {
        return null; // Modified during patching.
    }

    private static void withColors(
            Object colors,
            @Nullable Object unused1,
            @Nullable Object unused2,
            @Nullable Object unused3,
            Object content,
            Object composer,
            int changed,
            int defaultFlags) {
        // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newComposableLambda(int key, boolean tracked, Object block) {
        return null; // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object kotlinUnit() {
        return null; // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object roundMedia(Object modifier) {
        return null; // Modified during patching.
    }
}
