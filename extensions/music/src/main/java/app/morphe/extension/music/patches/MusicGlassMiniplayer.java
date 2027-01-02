/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 * https://github.com/MorpheApp/morphe-patches/pull/5893
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.session.PlaybackState;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPlace;

/**
 * Draws the floating miniplayer of YouTube Music (9.39+) as a rounded, translucent glass card
 * ({@link GlassCapsuleDrawable}), with the page behind it blurred like the glass navigation bar.
 * <p>
 * This applies while the player is collapsed into the miniplayer, either at the bottom of the screen
 * or pinned at the top while the lyrics, comments, or queue sheets are open. The artwork is rounded
 * with corners that follow the card, or is round and spins while a song plays. The progress bar of
 * the player ends before the rounded corners. The background of the player around the card is faded
 * out, so the page shows around it. Everything is put back when the full player opens.
 */
@SuppressWarnings("unused")
public final class MusicGlassMiniplayer {

    private static final int MINI_PLAYER = getId("mini_player");
    private static final int PLAYER_PAGE = getId("player_page");
    private static final int MINIPLAYER_SCRIM = getId("mini_player_scrim");

    /**
     * The artwork (the player) and the artwork of the songs that can be swiped to.
     */
    private static final int[] ARTWORKS = {
            getId("watch_fragment_container"),
            getId("swipeable_mini_player_thumbnail_container")
    };

    private static final int[] BUTTONS = {
            getId("mini_player_previous_button"),
            getId("mini_player_play_pause_replay_button"),
            getId("mini_player_next_button")
    };

    /**
     * Added during patching to the class of the time bars, of which the miniplayer has one next to it
     * that has no id.
     */
    public interface TimeBar {
    }

    static final boolean ENABLED = GlassStyle.isShown(Settings.MINIPLAYER_GLASS) && MINI_PLAYER != 0;

    /**
     * Also used by the preview in the settings.
     */
    public static final LiquidGlassPlace LIQUID_GLASS = new LiquidGlassPlace(LiquidGlassPlace.Kind.MINIPLAYER);

    /**
     * The room between the end-most button icon and the end of the card.
     */
    private static final int BUTTONS_END_ROOM = Dim.dp(12);
    private static final int MIN_ARTWORK_RADIUS = Dim.dp(6);
    private static final int MAX_SCRIM_WIDTH = Dim.dp(32);
    private static final int TEXT_FADE_LENGTH = Dim.dp(16);
    private static final long SPIN_MILLISECONDS = 10_000;

    /**
     * The least corner radius of the card the miniplayer and the navigation bar are merged into.
     */
    private static final int MERGED_MIN_CORNER_RADIUS = Dim.dp(24);

    /**
     * Room between the ends of the progress bar and the ends of the merged card.
     */
    private static final int MERGED_PROGRESS_BAR_INSET = Dim.dp8;

    /**
     * How many parents of the merged miniplayer may draw it outside their bounds.
     */
    private static final int MAX_UNCLIPPED_PARENTS = 4;

    /**
     * The style of the glass, read again when the app comes back from the settings.
     * Also used by the card the miniplayer and the navigation bar are merged into.
     */
    static float opacityScale;
    static float rimScale;
    static float blurRadius;
    static boolean lightTint;
    static boolean albumTint;
    private static boolean spinningArtwork;
    private static boolean progressBarShown;
    private static int cornerRadius;
    private static int artworkPadding;
    private static boolean mergeNavigationBar;
    private static boolean normalInPanels;

    static {
        readSettings();
    }

    private static WeakReference<View> currentMiniplayer = new WeakReference<>(null);
    private static WeakReference<GlassCapsuleDrawable> currentGlass = new WeakReference<>(null);
    private static Drawable miniplayerBackground;
    private static boolean lookupPosted;

    /**
     * If the miniplayer was styled as collapsed in the last frame.
     */
    private static boolean styled;

    private static volatile boolean playing;

    /**
     * Outline and clip of the artworks before they were rounded.
     */
    private static final Map<View, ViewOutlineProvider> artworkOutlines = new WeakHashMap<>();
    private static final Map<View, Boolean> artworkClips = new WeakHashMap<>();
    private static final Map<View, Float> artworkElevations = new WeakHashMap<>();
    private static final Map<View, Float> artworkTranslationZs = new WeakHashMap<>();
    private static final Map<View, ObjectAnimator> spinAnimators = new WeakHashMap<>();
    private static final Map<Drawable, Integer> fadedBackgrounds = new WeakHashMap<>();
    private static final Map<View, float[]> hiddenScrims = new WeakHashMap<>();
    private static final Map<View, Boolean> fadingEdgeViews = new WeakHashMap<>();
    private static final Map<TextView, int[]> textStates = new WeakHashMap<>();
    private static WeakReference<View> styledTimeBar = new WeakReference<>(null);
    private static float timeBarOriginalScaleX = 1f;
    private static float timeBarOriginalTranslationX = 0f;
    private static float timeBarOriginalPivotX = 0f;
    private static final Map<View, Boolean> movedArtworks = new WeakHashMap<>();

    /**
     * How far the miniplayer is moved down to the merged navigation bar, 0 if it is not merged.
     */
    private static float mergedOffset;

    /**
     * Views moved down by {@link #mergedOffset}, with how far they were moved, on top of the
     * translation the app gives them.
     */
    private static final Map<View, Float> shiftedViews = new WeakHashMap<>();

    /**
     * Parents of the merged miniplayer that clipped their children before.
     */
    private static final Set<ViewGroup> unclippedParents = Collections.newSetFromMap(new WeakHashMap<>());

    private static WeakReference<View> currentPlayerPage = new WeakReference<>(null);
    private static final Rect playerClip = new Rect();
    private static final Rect miniplayerBounds = new Rect();
    private static final Rect lastMergedBounds = new Rect();
    private static final Rect mergedCapsuleBounds = new Rect();
    private static final int[] location = new int[2];
    private static final int[] miniplayerLocation = new int[2];

    private MusicGlassMiniplayer() {
    }

    private static int getId(String name) {
        return ResourceUtils.getIdentifier(ResourceType.ID, name);
    }

    private static boolean contains(int[] ids, int id) {
        if (id == 0) return false;
        for (int value : ids) {
            if (value == id) return true;
        }
        return false;
    }

    static void readSettings() {
        opacityScale = SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_OPACITY) / 50f;
        rimScale = SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_RIM) / 50f;
        blurRadius = Dim.dp(SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_BLUR));
        lightTint = Settings.MINIPLAYER_GLASS_LIGHT.get();
        albumTint = Settings.MINIPLAYER_GLASS_ALBUM_TINT.get();
        spinningArtwork = Settings.MINIPLAYER_GLASS_SPINNING_ARTWORK.get();
        progressBarShown = !Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.get();
        cornerRadius = Dim.dp(SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_CORNER_RADIUS));
        artworkPadding = Dim.dp(SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_ARTWORK_PADDING));
        mergeNavigationBar = Settings.MINIPLAYER_GLASS_MERGE_NAVIGATION_BAR.get();
        normalInPanels = Settings.MINIPLAYER_GLASS_NORMAL_IN_PANELS.get();
    }

    /**
     * @return The corner radius of a card with this height, at most half of it.
     */
    public static float getCornerRadius(float cornerRadius, float height) {
        return Math.min(cornerRadius, height / 2);
    }

    /**
     * @return The corner radius of the card the miniplayer and the navigation bar are merged into.
     */
    static float getMergedCornerRadius(float height) {
        return getCornerRadius(Math.max(cornerRadius, MERGED_MIN_CORNER_RADIUS), height);
    }

    /**
     * @return The corner radius of the artwork, so its corners follow the corners of the card.
     */
    public static float getArtworkRadius(float cardRadius, float padding) {
        return Math.max(MIN_ARTWORK_RADIUS, cardRadius - padding);
    }

    /**
     * @return If the miniplayer and the navigation bar are drawn as one glass card. Stays true while
     *         the player opens or closes, so the two separate glass cards never show in between.
     */
    static boolean isMergedDockEnabled() {
        return ENABLED && mergeNavigationBar && MusicGlassNavigationBar.isGlassActive();
    }

    /**
     * @return If the miniplayer is currently merged into the bottom dock.
     */
    static boolean isMergedDockActive() {
        if (!isMergedDockEnabled() || !styled) return false;
        View miniplayer = currentMiniplayer.get();
        return miniplayer != null && isAtBottom(miniplayer);
    }

    /**
     * @return How far the merged card reaches up to the miniplayer, from 0 (only the navigation bar)
     *         to 1, following the alpha of the miniplayer while the player opens or closes.
     */
    static float getMergedDockExpansion() {
        if (!isMergedDockEnabled() || !styled) return 0f;
        View miniplayer = currentMiniplayer.get();
        if (miniplayer == null || !miniplayer.isShown() || !isAtBottom(miniplayer)) return 0f;
        return Math.max(0f, Math.min(1f, miniplayer.getAlpha()));
    }

    /**
     * Sets {@code out} to the bounds of the miniplayer in the window.
     *
     * @return If the miniplayer is shown.
     */
    static boolean getMergedMiniplayerBoundsInWindow(Rect out) {
        View miniplayer = currentMiniplayer.get();
        if (miniplayer == null || !miniplayer.isShown() || miniplayer.getHeight() <= 0) {
            return false;
        }
        miniplayer.getLocationInWindow(miniplayerLocation);
        out.set(
                miniplayerLocation[0],
                miniplayerLocation[1],
                miniplayerLocation[0] + miniplayer.getWidth(),
                miniplayerLocation[1] + miniplayer.getHeight()
        );
        return true;
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        if (!ENABLED || !spinningArtwork || state == null) return;

        final boolean nowPlaying = state.getState() == PlaybackState.STATE_PLAYING;
        if (nowPlaying == playing) return;
        playing = nowPlaying;

        Utils.runOnMainThread(MusicGlassMiniplayer::updateSpinning);
    }

    /**
     * Called when the color of the album art changes, or the player is closed.
     */
    static void onAlbumColorChanged() {
        GlassCapsuleDrawable glass = currentGlass.get();
        if (glass != null) {
            Utils.runOnMainThread(() -> glass.setTintColor(getTintColor()));
        }
    }

    private static int getTintColor() {
        return albumTint ? MusicGlassNavigationBar.getAlbumColor() : 0;
    }

    /**
     * Looks for the miniplayer once the layout the anchor is in is inflated.
     */
    static void findMiniplayer(View anchor) {
        if (!ENABLED || lookupPosted) return;
        View miniplayer = currentMiniplayer.get();
        if (miniplayer != null && miniplayer.isAttachedToWindow()) return;

        lookupPosted = true;
        anchor.post(() -> {
            lookupPosted = false;
            try {
                View found = anchor.getRootView().findViewById(MINI_PLAYER);
                if (found != null) {
                    apply(found);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "findMiniplayer failure", ex);
            }
        });
    }

    /**
     * @return The bottom of the collapsed miniplayer in the coordinates of the player page,
     *         or {@link Integer#MAX_VALUE} if the player is not collapsed into a glass miniplayer
     *         at the bottom of the screen.
     */
    static int getCollapsedBottom(View playerPage) {
        if (!styled) return Integer.MAX_VALUE;
        View miniplayer = currentMiniplayer.get();
        if (miniplayer == null || !isAtBottom(miniplayer)) return Integer.MAX_VALUE;

        miniplayer.getLocationInWindow(miniplayerLocation);
        playerPage.getLocationInWindow(location);
        return miniplayerLocation[1] - location[1] + miniplayer.getHeight();
    }

    private static void apply(View miniplayer) {
        if (miniplayer == currentMiniplayer.get()) return;
        restore();
        currentMiniplayer = new WeakReference<>(miniplayer);
        miniplayerBackground = miniplayer.getBackground();

        CardHost host = new CardHost(miniplayer);
        GlassCapsuleDrawable glass = new GlassCapsuleDrawable(miniplayer, host, opacityScale, lightTint, rimScale);
        glass.setTintColor(getTintColor());
        currentGlass = new WeakReference<>(glass);
        miniplayer.setBackground(isMergedDockEnabled() ? null : glass);

        Logger.printDebug(() -> "Glass miniplayer applied");

        float[] lastPlayerPosition = {Float.NaN};

        // The page behind the card is blurred, so the glass is drawn again when the page scrolls.
        miniplayer.getViewTreeObserver().addOnScrollChangedListener(() -> {
            if (styled && currentMiniplayer.get() == miniplayer) {
                invalidateGlass(miniplayer);
            }
        });

        // The settings may have changed while the app was in the background or showed the settings.
        miniplayer.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
            if (!hasFocus || currentMiniplayer.get() != miniplayer) return;
            readSettings();
            glass.setStyle(opacityScale, lightTint, rimScale);
            glass.setTintColor(getTintColor());
            if (styled) {
                style(miniplayer, getPlayerPage(miniplayer));
            }
            invalidateGlass(miniplayer);
        });

        miniplayer.getViewTreeObserver().addOnPreDrawListener(() -> {
            if (currentMiniplayer.get() != miniplayer) return true;
            try {
                View playerPage = getPlayerPage(miniplayer);
                final boolean useNormalInPanel = normalInPanels && !isAtBottom(miniplayer);
                if (isCollapsed(miniplayer) && !useNormalInPanel) {
                    style(miniplayer, playerPage);
                } else {
                    restore();
                }

                if (useNormalInPanel) {
                    lastMergedBounds.setEmpty();
                    Drawable background = miniplayer.getBackground();
                    if (background == glass) {
                        miniplayer.setBackground(miniplayerBackground);
                    } else if (background != miniplayerBackground) {
                        miniplayerBackground = background;
                    }
                    MusicGlassNavigationBar.invalidateMergedDock();
                } else if (isMergedDockEnabled()) {
                    // The merged card is drawn by the navigation bar, and follows the miniplayer.
                    if (miniplayer.getBackground() != null) {
                        miniplayer.setBackground(null);
                    }
                    if (getMergedMiniplayerBoundsInWindow(miniplayerBounds)
                            && !lastMergedBounds.equals(miniplayerBounds)) {
                        lastMergedBounds.set(miniplayerBounds);
                        MusicGlassNavigationBar.invalidateMergedDock();
                    }
                } else {
                    lastMergedBounds.setEmpty();
                    if (miniplayer.getBackground() != glass) {
                        miniplayer.setBackground(glass);
                    }
                }

                fadePlayerBackground(miniplayer, playerPage);

                // The blurred page is drawn again while the player moves.
                final float playerPosition = playerPage == null
                        ? miniplayer.getTranslationY()
                        : playerPage.getTop() + playerPage.getTranslationY();
                if (playerPosition != lastPlayerPosition[0]) {
                    lastPlayerPosition[0] = playerPosition;
                    invalidateGlass(miniplayer);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Glass miniplayer pre draw failure", ex);
            }
            return true;
        });
    }

    /**
     * Draws the glass of the miniplayer again, or the merged card that holds it.
     */
    private static void invalidateGlass(View miniplayer) {
        if (isMergedDockEnabled()) {
            MusicGlassNavigationBar.invalidateMergedDock();
        } else {
            miniplayer.invalidate();
        }
    }

    @Nullable
    private static View getPlayerPage(View miniplayer) {
        View playerPage = currentPlayerPage.get();
        if (playerPage != null && playerPage.isAttachedToWindow()) return playerPage;

        for (ViewParent parent = miniplayer.getParent(); parent instanceof View view; parent = view.getParent()) {
            if (view.getId() == PLAYER_PAGE) {
                currentPlayerPage = new WeakReference<>(view);
                return view;
            }
        }
        return null;
    }

    /**
     * @return If the player is collapsed into the miniplayer (either at the bottom of the screen
     *         or pinned at the top while the lyrics, comments, or queue sheets are open).
     *         Keeping the miniplayer styled while pinned at the top prevents the artwork from
     *         reverting to its unscaled square layout and overflowing the top glass capsule.
     */
    private static boolean isCollapsed(View miniplayer) {
        return miniplayer.isShown() && miniplayer.getAlpha() >= 0.85f && miniplayer.getHeight() > 0;
    }

    /**
     * The background of the player is behind the card, and is faded out while the player is collapsed
     * at the bottom, so the page shows around the rounded corners. It is opaque again while the player opens.
     */
    private static void fadePlayerBackground(View miniplayer, @Nullable View playerPage) {
        if (playerPage == null) return;

        // The miniplayer fades out while the player opens, and the background fades in.
        final int alpha = miniplayer.isShown() && isAtBottom(miniplayer)
                ? Math.round((1 - Math.min(1, miniplayer.getAlpha())) * 255)
                : 255;

        for (ViewParent parent = miniplayer.getParent(); parent instanceof View view; parent = view.getParent()) {
            Drawable background = view.getBackground();
            if (background != null) {
                if (alpha == 255) {
                    Integer original = fadedBackgrounds.remove(background);
                    if (original != null) background.setAlpha(original);
                } else {
                    if (!fadedBackgrounds.containsKey(background)) {
                        // The drawable can be shared with other views.
                        background = background.mutate();
                        fadedBackgrounds.put(background, background.getAlpha());
                    }
                    background.setAlpha(alpha);
                }
            }
            if (view == playerPage) break;
        }

        // Without the glass navigation bar, the player is cut at the bottom of the card.
        if (!MusicGlassNavigationBar.isGlassActive()) {
            if (styled && isAtBottom(miniplayer)) {
                final int bottom = getCollapsedBottom(playerPage);
                Rect clip = playerPage.getClipBounds();
                if (clip == null || clip.bottom != bottom || clip.right != playerPage.getWidth()) {
                    playerClip.set(0, 0, playerPage.getWidth(), bottom);
                    playerPage.setClipBounds(playerClip);
                }
            } else if (playerPage.getClipBounds() != null) {
                playerPage.setClipBounds(null);
            }
        }
    }

    private static boolean isAtBottom(View miniplayer) {
        miniplayer.getLocationInWindow(miniplayerLocation);
        // Without the move down to the merged navigation bar.
        return miniplayerLocation[1] - getShift(miniplayer) > miniplayer.getRootView().getHeight() / 2f;
    }

    private static boolean isRtl(View view) {
        return ViewDirection.isRightToLeft(view);
    }

    /**
     * The merged miniplayer is moved down, partly out of the bounds of its parents.
     */
    private static void unclipParents(View miniplayer, @Nullable View playerPage) {
        int depth = 0;
        for (ViewParent parent = miniplayer.getParent();
             parent instanceof ViewGroup group && depth < MAX_UNCLIPPED_PARENTS;
             parent = group.getParent(), depth++) {
            if (group.getClipChildren()) {
                unclippedParents.add(group);
                group.setClipChildren(false);
            }
            if (group == playerPage) break;
        }
    }

    private static void restoreParentClipping() {
        for (ViewGroup group : unclippedParents) group.setClipChildren(true);
        unclippedParents.clear();
    }

    private static float getShift(View view) {
        Float shift = shiftedViews.get(view);
        return shift == null ? 0 : shift;
    }

    /**
     * Moves a view down by the offset, on top of the translation the app gives it.
     */
    private static void shiftDown(View view, float offset) {
        final float previous = getShift(view);
        if (previous == offset) return;
        view.setTranslationY(view.getTranslationY() - previous + offset);
        if (offset == 0) {
            shiftedViews.remove(view);
        } else {
            shiftedViews.put(view, offset);
        }
    }

    private static void restoreShiftedViews() {
        for (Map.Entry<View, Float> entry : shiftedViews.entrySet()) {
            View view = entry.getKey();
            view.setTranslationY(view.getTranslationY() - entry.getValue());
        }
        shiftedViews.clear();
        mergedOffset = 0;
    }

    /**
     * Styles the artwork, the buttons and the progress bar for the collapsed player.
     */
    private static void style(View miniplayer, @Nullable View playerPage) {
        styled = true;
        hideScrim(miniplayer);

        final boolean merged = isMergedDockActive();
        final int height = miniplayer.getHeight();
        final float cardRadius = merged ? getMergedCornerRadius(height) : getCornerRadius(cornerRadius, height);
        final float artworkRadius = getArtworkRadius(cardRadius, artworkPadding);
        final int horizontalInset = getHorizontalInset(miniplayer);
        final boolean rtl = isRtl(miniplayer);
        miniplayer.getLocationInWindow(miniplayerLocation);
        final int miniplayerCardLeft = miniplayerLocation[0] + horizontalInset;
        final int miniplayerCardRight = miniplayerLocation[0] + miniplayer.getWidth() - horizontalInset;
        int cardLeft = miniplayerCardLeft;
        int cardRight = miniplayerCardRight;

        // The merged miniplayer is moved down, so its bottom meets the top of the navigation bar capsule.
        // The merged card is as wide as the capsule, which follows the navigation bar width setting.
        float offset = 0;
        if (merged) {
            unclipParents(miniplayer, playerPage);
            if (MusicGlassNavigationBar.getMergedNavCapsuleBoundsInWindow(mergedCapsuleBounds)) {
                final float bottom = miniplayerLocation[1] - getShift(miniplayer) + height;
                offset = Math.max(0, mergedCapsuleBounds.top - bottom);
                cardLeft = mergedCapsuleBounds.left;
                cardRight = mergedCapsuleBounds.right;
            }
        } else {
            restoreParentClipping();
        }
        mergedOffset = offset;
        shiftDown(miniplayer, offset);

        // How far the start of the card is moved in from the start of the miniplayer card,
        // so the track text keeps its room from the artwork.
        final int textShift = rtl ? miniplayerCardRight - cardRight : cardLeft - miniplayerCardLeft;

        // The buttons stay away from the rounded end of the card (right in LTR, left in RTL).
        final float shift = getButtonsShift(miniplayer, rtl ? cardLeft : cardRight, rtl);
        int buttonEdge = Integer.MIN_VALUE;
        for (int id : BUTTONS) {
            View button = id == 0 ? null : miniplayer.findViewById(id);
            if (button == null) continue;
            if (Math.abs(button.getTranslationX() - shift) >= 0.5f) button.setTranslationX(shift);
            if (button.getVisibility() == View.VISIBLE && button.getWidth() > 0) {
                button.getLocationInWindow(location);
                final int edge = rtl ? location[0] + button.getWidth() : location[0];
                if (buttonEdge == Integer.MIN_VALUE || (rtl ? edge > buttonEdge : edge < buttonEdge)) {
                    buttonEdge = edge;
                }
            }
        }

        if (playerPage == null) {
            View root = miniplayer.getRootView();
            for (int id : ARTWORKS) {
                if (id != 0) styleArtwork(miniplayer, root.findViewById(id), cardLeft, cardRight,
                        artworkRadius, rtl);
            }
        }

        miniplayer.getLocationInWindow(miniplayerLocation);
        styleContents(playerPage != null ? playerPage : miniplayer, miniplayer, cardLeft, cardRight, textShift,
                artworkRadius, buttonEdge, rtl);

        updateSpinning();

        View timeBar = getTimeBar(miniplayer);
        if (timeBar != null) {
            shiftDown(timeBar, offset);
            fitTimeBar(timeBar, cardLeft, cardRight, merged ? MERGED_PROGRESS_BAR_INSET : cardRadius);
        }
    }

    /**
     * Aligns the end-most button with a fixed visible gap from the end of the glass card.
     *
     * @param cardEnd The end of the card in the window (right in LTR, left in RTL).
     */
    private static float getButtonsShift(View miniplayer, int cardEnd, boolean rtl) {
        View outerButton = null;
        float unshiftedOuterEnd = rtl ? Float.POSITIVE_INFINITY : Float.NEGATIVE_INFINITY;

        for (int id : BUTTONS) {
            View button = id == 0 ? null : miniplayer.findViewById(id);
            if (button == null || button.getVisibility() != View.VISIBLE || button.getWidth() <= 0) continue;

            button.getLocationInWindow(location);
            final float unshiftedLeft = location[0] - button.getTranslationX();
            final float unshiftedEnd = rtl ? unshiftedLeft : unshiftedLeft + button.getWidth();
            if (outerButton == null || (rtl ? unshiftedEnd < unshiftedOuterEnd : unshiftedEnd > unshiftedOuterEnd)) {
                outerButton = button;
                unshiftedOuterEnd = unshiftedEnd;
            }
        }

        if (outerButton == null) {
            final int miniplayerEnd = rtl ? miniplayerLocation[0] : miniplayerLocation[0] + miniplayer.getWidth();
            return cardEnd - miniplayerEnd + (rtl ? BUTTONS_END_ROOM : -BUTTONS_END_ROOM);
        }

        final float targetEndRoom = Math.max(0, BUTTONS_END_ROOM - getIconInset(outerButton, rtl));
        final float targetOuterEnd = rtl ? cardEnd + targetEndRoom : cardEnd - targetEndRoom;
        return targetOuterEnd - unshiftedOuterEnd;
    }

    /**
     * @return The room between the end of a button and the end of its icon.
     */
    private static float getIconInset(View button, boolean rtl) {
        final int endPadding = rtl ? button.getPaddingLeft() : button.getPaddingRight();
        if (!(button instanceof ImageView imageView) || imageView.getDrawable() == null) return endPadding;

        final int contentWidth = button.getWidth() - button.getPaddingLeft() - button.getPaddingRight();
        final int drawableWidth = imageView.getDrawable().getIntrinsicWidth();
        return drawableWidth > 0 && drawableWidth < contentWidth
                ? endPadding + (contentWidth - drawableWidth) / 2f
                : endPadding;
    }

    private static void styleArtwork(
            View miniplayer, @Nullable View artwork, int cardLeft, int cardRight, float artworkRadius, boolean rtl) {
        if (artwork == null || artwork.getWidth() <= 0) return;
        fitArtwork(miniplayer, artwork, cardLeft, cardRight, rtl);
        roundArtwork(artwork, artworkRadius, spinningArtwork);
        raiseArtworkAboveGlass(artwork);
    }

    /**
     * Styles artworks (including swipeable carousel thumbnails), keeps track text clear of the
     * shifted buttons with a soft end fade, and hides horizontal text-fade scrims.
     */
    private static void styleContents(
            View view, View miniplayer, int cardLeft, int cardRight, int textShift,
            float artworkRadius, int buttonEdge, boolean rtl) {
        final int id = view.getId();
        if (contains(ARTWORKS, id)) {
            styleArtwork(miniplayer, view, cardLeft, cardRight, artworkRadius, rtl);
            return;
        }
        if (contains(BUTTONS, id) || view instanceof TimeBar) return;

        if (!(view instanceof TextView) && view.isHorizontalFadingEdgeEnabled()) {
            fadingEdgeViews.put(view, Boolean.TRUE);
            view.setHorizontalFadingEdgeEnabled(false);
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                styleContents(group.getChildAt(i), miniplayer, cardLeft, cardRight, textShift,
                        artworkRadius, buttonEdge, rtl);
            }
            return;
        }

        final int width = view.getWidth();
        final int height = view.getHeight();
        if (width <= 0 || height <= 0) return;

        view.getLocationInWindow(location);
        final int miniHeight = miniplayer.getHeight();
        if (location[1] < miniplayerLocation[1] - Dim.dp(4)
                || location[1] + height > miniplayerLocation[1] + miniHeight + Dim.dp(4)) {
            return;
        }

        if (view instanceof TextView textView) {
            styleTrackText(textView, textShift, buttonEdge, rtl);
            return;
        }

        if (view.isClickable() || view.hasOnClickListeners()) return;

        if (view instanceof ImageView imageView && imageView.getDrawable() != null) {
            final int minSize = Math.round(miniHeight * 0.55f);
            final int maxSize = miniHeight + Dim.dp(8);
            final int screenWidth = miniplayer.getRootView().getWidth();
            if (width >= minSize && width <= maxSize
                    && height >= minSize && height <= maxSize
                    && Math.abs(width - height) <= Dim.dp(8)
                    && location[0] + width >= miniplayerLocation[0] - screenWidth
                    && location[0] <= miniplayerLocation[0] + miniplayer.getWidth() + screenWidth) {
                roundArtwork(imageView, artworkRadius, spinningArtwork);
                return;
            }
        }

        if (width <= MAX_SCRIM_WIDTH
                && height >= miniHeight / 2
                && width < height * 0.65f
                && location[0] + width > miniplayerLocation[0]
                && location[0] < miniplayerLocation[0] + miniplayer.getWidth()
                && (view.getBackground() != null || view.getForeground() != null || view.getClass() != View.class)) {
            hideScrimOverlay(view);
        }
    }

    /**
     * @param textShift How far the text is moved toward the end, to keep its room from the moved artwork.
     */
    private static void styleTrackText(TextView textView, int textShift, int buttonEdge, boolean rtl) {
        int[] state = textStates.get(textView);
        if (state == null) {
            state = new int[]{
                    textView.getPaddingLeft(),
                    textView.getPaddingTop(),
                    textView.getPaddingRight(),
                    textView.getPaddingBottom(),
                    textView.isHorizontalFadingEdgeEnabled() ? 1 : 0,
                    textView.getHorizontalFadingEdgeLength()
            };
            textStates.put(textView, state);
        }

        int left = rtl ? state[0] : Math.max(0, state[0] + textShift);
        int right = rtl ? Math.max(0, state[2] + textShift) : state[2];
        if (buttonEdge != Integer.MIN_VALUE) {
            if (rtl && location[0] + textView.getWidth() > buttonEdge) {
                left = Math.max(state[0], buttonEdge - (location[0] + state[0]) + Dim.dp(2));
            } else if (!rtl && location[0] < buttonEdge) {
                right = Math.max(state[2], (location[0] + textView.getWidth() - state[2]) - buttonEdge + Dim.dp(2));
            }
        }
        if (textView.getPaddingLeft() != left || textView.getPaddingRight() != right) {
            textView.setPadding(left, state[1], right, state[3]);
        }

        if (!textView.isHorizontalFadingEdgeEnabled()) textView.setHorizontalFadingEdgeEnabled(true);
        if (textView.getHorizontalFadingEdgeLength() != TEXT_FADE_LENGTH) {
            textView.setFadingEdgeLength(TEXT_FADE_LENGTH);
        }
    }

    /**
     * @return The room between the ends of the card and the ends of the miniplayer. Without margins of
     *         its own, the miniplayer is as wide as the screen and the card gets the room of the pages.
     */
    static int getHorizontalInset(View miniplayer) {
        final int roomOnSides = miniplayer.getRootView().getWidth() - miniplayer.getWidth();
        return roomOnSides < MusicGlassNavigationBar.MARGIN_HORIZONTAL ? MusicGlassNavigationBar.MARGIN_HORIZONTAL : 0;
    }

    @Nullable
    private static View getTimeBar(View miniplayer) {
        if (miniplayer.getParent() instanceof ViewGroup parent) {
            for (int i = 0, count = parent.getChildCount(); i < count; i++) {
                View child = parent.getChildAt(i);
                if (child instanceof TimeBar) return child;
            }
        }
        return null;
    }

    /**
     * The artwork is made as tall as the card without the padding, and is moved to the padding from the start
     * of the card (left in LTR, right in RTL). It is scaled around its middle, which it also spins around.
     * It is moved down with the merged miniplayer.
     */
    private static void fitArtwork(View miniplayer, View artwork, int cardLeft, int cardRight, boolean rtl) {
        final int width = artwork.getWidth();
        final float scale = Math.min(1, Math.max(Dim.dp(24), miniplayer.getHeight() - 2f * artworkPadding)
                / artwork.getHeight());

        // Where the start of the artwork is without the move, the scale and the spin.
        if (!(artwork.getParent() instanceof View parent)) return;
        parent.getLocationInWindow(location);
        final float unscaledLeft = location[0] + artwork.getLeft();

        final float targetScaledLeft = rtl
                ? cardRight - artworkPadding - width * scale
                : cardLeft + artworkPadding;
        final float currentScaledLeftWithoutTranslation = unscaledLeft + width * (1 - scale) / 2f;
        final float translation = targetScaledLeft - currentScaledLeftWithoutTranslation;

        shiftDown(artwork, mergedOffset);
        if (artwork.getScaleX() == scale && Math.abs(artwork.getTranslationX() - translation) < 0.5f) return;

        movedArtworks.put(artwork, true);
        artwork.setPivotX(width / 2f);
        artwork.setPivotY(artwork.getHeight() / 2f);
        artwork.setScaleX(scale);
        artwork.setScaleY(scale);
        artwork.setTranslationX(translation);
    }

    private static void raiseArtworkAboveGlass(View artwork) {
        if (!artworkElevations.containsKey(artwork)) {
            artworkElevations.put(artwork, artwork.getElevation());
            artworkTranslationZs.put(artwork, artwork.getTranslationZ());
        }

        final float cardElevation = currentMiniplayer.get() == null ? 0 : currentMiniplayer.get().getElevation();
        final float artworkElevation = Math.max(cardElevation + Dim.dp(1), Dim.dp(1));

        artwork.setElevation(artworkElevation);
        artwork.setTranslationZ(Dim.dp(1));
        artwork.bringToFront();
    }

    private static void restoreArtworkZ() {
        for (Map.Entry<View, Float> entry : artworkElevations.entrySet()) {
            View artwork = entry.getKey();
            artwork.setElevation(entry.getValue());
            Float translationZ = artworkTranslationZs.get(artwork);
            if (translationZ != null) {
                artwork.setTranslationZ(translationZ);
            }
        }
        artworkElevations.clear();
        artworkTranslationZs.clear();
    }

    private static void roundArtwork(View artwork, float radius, boolean round) {
        ViewOutlineProvider outline = artwork.getOutlineProvider();
        if (outline instanceof ArtworkOutline current) {
            if (current.radius == radius && current.round == round) {
                if (!artwork.getClipToOutline()) artwork.setClipToOutline(true);
                return;
            }
        } else {
            artworkOutlines.put(artwork, outline);
            artworkClips.put(artwork, artwork.getClipToOutline());
        }
        artwork.setOutlineProvider(new ArtworkOutline(radius, round));
        artwork.setClipToOutline(true);
    }

    private static void updateSpinning() {
        View miniplayer = currentMiniplayer.get();
        View artwork = miniplayer == null || ARTWORKS[0] == 0 ? null : miniplayer.getRootView().findViewById(ARTWORKS[0]);
        if (artwork == null) return;

        ObjectAnimator animator = spinAnimators.get(artwork);
        if (styled && spinningArtwork && playing) {
            if (animator == null) {
                animator = ObjectAnimator.ofFloat(artwork, View.ROTATION, 0, 360);
                animator.setDuration(SPIN_MILLISECONDS);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                spinAnimators.put(artwork, animator);
                animator.start();
            } else if (animator.isPaused()) {
                animator.resume();
            }
        } else if (animator != null) {
            if (styled && spinningArtwork) {
                // Paused songs keep the artwork where it stopped.
                animator.pause();
            } else {
                animator.cancel();
                spinAnimators.remove(artwork);
                artwork.setRotation(0);
            }
        }
    }

    /**
     * Fits the progress bar between the rounded corners of the card, or hides it. Scaling the bar
     * instead of clipping it keeps the whole duration across the inset width, so the bar starts
     * at 0% and finishes at 100% at the ends of the card.
     */
    private static void fitTimeBar(View timeBar, int cardLeft, int cardRight, float inset) {
        if (styledTimeBar.get() != timeBar) {
            styledTimeBar = new WeakReference<>(timeBar);
            timeBarOriginalScaleX = timeBar.getScaleX();
            timeBarOriginalTranslationX = timeBar.getTranslationX();
            timeBarOriginalPivotX = timeBar.getPivotX();
        }
        if (!progressBarShown) {
            restoreTimeBar(timeBar);
            if (timeBar.getClipBounds() == null || !timeBar.getClipBounds().isEmpty()) {
                timeBar.setClipBounds(new Rect());
            }
            return;
        }
        if (timeBar.getClipBounds() != null) timeBar.setClipBounds(null);

        final int width = timeBar.getWidth();
        final int left = Math.round(cardLeft + inset);
        final int right = Math.round(cardRight - inset);
        if (width <= 0 || right <= left) return;

        timeBar.getLocationInWindow(location);
        final float deltaX = left - location[0];
        if (Math.abs(deltaX) > 0.5f) {
            timeBar.setTranslationX(timeBar.getTranslationX() + deltaX);
        }
        if (timeBar.getPivotX() != 0f) timeBar.setPivotX(0f);
        final float scale = (right - left) / (float) width;
        if (Math.abs(timeBar.getScaleX() - scale) > 0.001f) timeBar.setScaleX(scale);
    }

    private static void restoreTimeBar(View timeBar) {
        timeBar.setScaleX(timeBarOriginalScaleX);
        timeBar.setPivotX(timeBarOriginalPivotX);
        timeBar.setTranslationX(timeBarOriginalTranslationX);
    }

    /**
     * Puts back the artwork, the buttons and the progress bar, such as when the player opens.
     */
    private static void restore() {
        if (!styled) return;
        styled = false;

        restoreParentClipping();

        for (Map.Entry<View, ViewOutlineProvider> entry : artworkOutlines.entrySet()) {
            View artwork = entry.getKey();
            artwork.setOutlineProvider(entry.getValue());
            artwork.setClipToOutline(Boolean.TRUE.equals(artworkClips.get(artwork)));
        }
        artworkOutlines.clear();
        artworkClips.clear();

        restoreArtworkZ();

        for (View artwork : movedArtworks.keySet()) {
            artwork.setScaleX(1);
            artwork.setScaleY(1);
            artwork.setTranslationX(0);
        }
        movedArtworks.clear();
        restoreShiftedViews();

        for (Map.Entry<View, float[]> entry : hiddenScrims.entrySet()) {
            View scrim = entry.getKey();
            float[] state = entry.getValue();
            scrim.setVisibility((int) state[0]);
            scrim.setAlpha(state[1]);
        }
        hiddenScrims.clear();

        for (View view : fadingEdgeViews.keySet()) view.setHorizontalFadingEdgeEnabled(true);
        fadingEdgeViews.clear();

        for (Map.Entry<TextView, int[]> entry : textStates.entrySet()) {
            TextView textView = entry.getKey();
            int[] state = entry.getValue();
            textView.setPadding(state[0], state[1], state[2], state[3]);
            textView.setHorizontalFadingEdgeEnabled(state[4] != 0);
            textView.setFadingEdgeLength(state[5]);
        }
        textStates.clear();

        updateSpinning();

        View miniplayer = currentMiniplayer.get();
        if (miniplayer != null) {
            for (int id : BUTTONS) {
                View button = id == 0 ? null : miniplayer.findViewById(id);
                if (button != null) button.setTranslationX(0);
            }
        }

        View timeBar = styledTimeBar.get();
        if (timeBar != null) {
            timeBar.setClipBounds(null);
            restoreTimeBar(timeBar);
        }

        lastMergedBounds.setEmpty();
        MusicGlassNavigationBar.invalidateMergedDock();
    }

    private static void hideScrim(View miniplayer) {
        if (MINIPLAYER_SCRIM == 0) return;
        View scrim = miniplayer.getRootView().findViewById(MINIPLAYER_SCRIM);
        if (scrim != null) hideScrimOverlay(scrim);
    }

    private static void hideScrimOverlay(View view) {
        if (!hiddenScrims.containsKey(view)) {
            hiddenScrims.put(view, new float[]{view.getVisibility(), view.getAlpha()});
        }
        if (view.getVisibility() != View.INVISIBLE) view.setVisibility(View.INVISIBLE);
        if (view.getAlpha() != 0f) view.setAlpha(0f);
    }

    /**
     * A square in the middle of the artwork with rounded corners, or a circle.
     */
    private static final class ArtworkOutline extends ViewOutlineProvider {
        final float radius;
        final boolean round;

        ArtworkOutline(float radius, boolean round) {
            this.radius = radius;
            this.round = round;
        }

        @Override
        public void getOutline(View view, Outline outline) {
            final int size = Math.min(view.getWidth(), view.getHeight());
            final int left = (view.getWidth() - size) / 2;
            final int top = (view.getHeight() - size) / 2;
            outline.setRoundRect(left, top, left + size, top + size, round ? size / 2f : Math.min(radius, size / 2f));
        }
    }

    /**
     * The card fills the miniplayer, without the room for the pages on its sides if it has none of its own.
     */
    private static final class CardHost implements GlassCapsuleDrawable.Host {
        private final View miniplayer;
        @Nullable
        private GlassBackdrop backdrop;

        CardHost(View miniplayer) {
            this.miniplayer = miniplayer;
        }

        @Override
        public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
            return LiquidGlassNavBar.draw(LIQUID_GLASS, drawable, this, canvas, capsule);
        }

        @Override
        public boolean canCopyBackdrop() {
            // At the top of the screen the card is over the background of the player, not over the page.
            return isAtBottom(miniplayer);
        }

        @Override
        public void getCapsule(Rect bounds, RectF capsule) {
            final int inset = getHorizontalInset(miniplayer);
            capsule.set(bounds.left + inset, bounds.top, bounds.right - inset, bounds.bottom);
        }

        @Nullable
        @Override
        public View getSelectedTabView() {
            return null;
        }

        @Override
        public float getCornerRadius(RectF capsule) {
            return MusicGlassMiniplayer.getCornerRadius(cornerRadius, capsule.height());
        }

        @Override
        public void drawBackdrop(Canvas canvas) {
            // Only blur the underlying browse page when the miniplayer is at the bottom of the screen.
            if (styled && isAtBottom(miniplayer)) {
                backdrop = MusicGlassNavigationBar.drawPageBehind(canvas, miniplayer, blurRadius, true, backdrop,
                        "GlassMiniplayer");
            }
        }
    }
}
