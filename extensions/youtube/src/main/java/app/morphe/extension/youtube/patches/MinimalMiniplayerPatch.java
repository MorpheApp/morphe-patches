/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2911
 * https://github.com/MorpheApp/morphe-patches/pull/2928
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.CLASSIC;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR_2;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.getCurrentMiniplayerType;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AnimatedVectorDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.MediaNotificationControlsPatch;
import app.morphe.extension.shared.patches.MediaSessionPatch;
import app.morphe.extension.shared.patches.VideoFormat;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.ViewAnimations;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.patches.originaltitles.RestoreOriginalTitlesPatch;
import app.morphe.extension.youtube.patches.playback.PlaybackSessionPatch;
import app.morphe.extension.youtube.patches.playback.RestoredMiniplayerLabel;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.videoplayer.PlayPauseIcons;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;

/**
 * Rebuilds the legacy 'Minimal' miniplayer, which YouTube dropped the code for in 21.29.
 * <p>
 * Its layout {@code floaty_bar_controls} is still inflated as the miniplayer container, so the
 * player is reshaped into a bar and those original views are unhidden and driven from here.
 */
@SuppressWarnings("unused")
public final class MinimalMiniplayerPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface MiniplayerBoundsController {
        // Method is added during patching.
        void patch_setBounds(Rect bounds);
    }

    private static final int MODERN_MINIPLAYER_OVERLAY_ACTION_BUTTON = ResourceUtils.getIdentifier(
            ResourceType.ID, "modern_miniplayer_overlay_action_button");
    private static final int MODERN_MINIPLAYER_CLOSE = ResourceUtils.getIdentifier(
            ResourceType.ID, "modern_miniplayer_close");
    private static final int MODERN_MINIPLAYER_EXPAND = ResourceUtils.getIdentifier(
            ResourceType.ID, "modern_miniplayer_expand");
    private static final String ACCESSIBILITY_MINIPLAYER_VIEW_STRING = ResourceUtils.getString(
            "accessibility_miniplayer_view");

    // Not read from the settings a second time, or a type changed mid-session would leave
    // this and the type the rest of the class reads disagreeing.
    private static final boolean CLASSIC_SELECTED = getCurrentMiniplayerType() == CLASSIC;
    /**
     * Type 2 and Classic have their contents over the player, and type 1 beside the video.
     */
    private static final boolean OVER_PLAYER = CLASSIC_SELECTED || getCurrentMiniplayerType() == MINIMAL_BAR_2;
    private static final boolean ENABLED = getCurrentMiniplayerType() == MINIMAL_BAR || OVER_PLAYER;
    /**
     * The whole video is shown, with the title and the controls in a footer below it.
     */
    private static final boolean FOOTER = CLASSIC_SELECTED || (getCurrentMiniplayerType() == MINIMAL_BAR_2
            && Settings.MINIPLAYER_FOOTER.get());
    private static final boolean DRAG_CORNERS = FOOTER && Settings.MINIPLAYER_DRAG_CORNERS.get();
    private static final int CORNER_RADIUS = Dim.dp32;
    /**
     * Fingers closer together than this are measured as this far apart.
     */
    private static final int PINCH_MIN_SPAN = Dim.dp48;
    private static final boolean HIDE_TITLE =
            getCurrentMiniplayerType() == MINIMAL_BAR_2
                    && Settings.MINIPLAYER_HIDE_TITLE.get();

    private static final boolean DOCKED = ENABLED && Settings.MINIPLAYER_DOCKED.get();

    /**
     * Drawn as translucent glass with rounded corners, like the glass navigation bar.
     */
    private static final boolean GLASS = ENABLED && !FOOTER && GlassStyle.isShown(Settings.MINIPLAYER_GLASS)
            && YouTubeGlassNavigationBar.isEnabled();

    /**
     * A docked bar sits against the edges, so it has no rounded corners.
     */
    private static final int GLASS_CORNER_RADIUS = DOCKED ? 0 : Dim.dp16;

    /**
     * Room around the video of type 1, so it sits inside the rounded glass with corners that follow it.
     * Type 2 has the video as the background of the glass.
     */
    private static final int GLASS_VIDEO_PADDING = GLASS && !DOCKED
            && getCurrentMiniplayerType() == MINIMAL_BAR ? Dim.dp6 : 0;

    /**
     * The opacity of the glass navigation bar, so the bar and the navigation bar look the same.
     */
    private static final float GLASS_OPACITY_SCALE =
            SeekBarPreference.clampToRange(Settings.NAVIGATION_BAR_GLASS_OPACITY) / 50f;

    private static final float GLASS_BLUR_RADIUS = Dim.dp20;

    /**
     * In landscape the glass bar is as wide as the capsule of the glass navigation bar, at least this wide,
     * or this wide at most without the capsule, instead of spanning the whole screen.
     */
    private static final int GLASS_LANDSCAPE_MIN_WIDTH = Dim.dp(360);
    private static final int GLASS_LANDSCAPE_MAX_WIDTH = Dim.dp(480);

    /**
     * YouTube's own {@code floaty_bar_height}.
     */
    private static final int BAR_HEIGHT = Dim.dp(56);

    /**
     * Detached from the edges, so the rounded corners the miniplayer already has are visible.
     * A docked bar has no rounded corners, and sits against the edges.
     */
    private static final int BAR_MARGIN = DOCKED
            ? 0
            // The same room to the sides of the screen as the glass navigation bar.
            : GLASS ? YouTubeGlassNavigationBar.MARGIN_HORIZONTAL : Dim.dp8;

    /**
     * Type 2 draws the bar on the video, which is dimmed but never light, so the app colors
     * cannot be used. These are what YouTube puts on its own player overlays.
     */
    private static final int OVERLAY_SCRIM_COLOR = Color.argb(80, 0, 0, 0);
    private static final int OVERLAY_BUTTON_COLOR = Color.argb(80, 255, 255, 255);
    private static final int OVERLAY_DARK_BUTTON_COLOR = Color.argb(120, 0, 0, 0);
    private static final int OVERLAY_TEXT_SHADOW_COLOR = Color.argb(180, 0, 0, 0);
    private static final int OVERLAY_PRIMARY_COLOR = Color.WHITE;
    private static final int OVERLAY_SECONDARY_COLOR = Color.argb(180, 255, 255, 255);

    /**
     * Derived from the height, so the thumbnail keeps 16:9 through every frame of the morph.
     */
    private static int videoWidthFor(int height) {
        return Math.round(height * 16f / 9f);
    }
    private static int videoFormatWidth = 0;
    private static int videoFormatHeight = 0;

    private static final long TICK_MILLIS = 500;

    /**
     * Content description YouTube puts on the action button while the video is playing.
     */
    private static final int PAUSE_DESCRIPTION = ResourceUtils.
            getStringIdentifier("accessibility_pause");

    private static final long MORPH_MILLIS = 220;

    /**
     * How far the player slides towards the bar before the contents of the bar start to fade in on it.
     */
    private static final float SLIDE_CONTENTS_FADE_START = 0.5f;

    /**
     * Reused, because the bounds hooks run for every frame of a drag.
     */
    private static final Rect originalBounds = new Rect();
    private static final Rect barBounds = new Rect();

    /**
     * The last bounds YouTube itself asked for, used to keep the bar at the resting position.
     */
    private static final Rect lastBounds = new Rect();

    /**
     * The bounds the player is actually using, ours or YouTube's.
     */
    private static final Rect currentBounds = new Rect();

    private static final Rect clipBounds = new Rect();
    private static final Rect dockedBounds = new Rect();
    private static final Rect barSpan = new Rect();
    private static final int[] windowLocation = new int[2];

    private static final Rect morphFrom = new Rect();
    private static final Rect morphTo = new Rect();
    private static final Rect morphCurrent = new Rect();

    private static WeakReference<ViewGroup> controlsRef = new WeakReference<>(null);
    private static WeakReference<View> barContainerRef = new WeakReference<>(null);
    private static WeakReference<TextView> titleRef = new WeakReference<>(null);
    private static WeakReference<TextView> subtitleRef = new WeakReference<>(null);
    private static WeakReference<ImageView> playPauseRef = new WeakReference<>(null);
    private static WeakReference<View> modernActionButtonRef = new WeakReference<>(null);
    private static WeakReference<View> modernCloseButtonRef = new WeakReference<>(null);
    private static WeakReference<View> modernExpandButtonRef = new WeakReference<>(null);
    private static WeakReference<View> watchPlayerRef = new WeakReference<>(null);
    private static WeakReference<View> skipAdRef = new WeakReference<>(null);
    private static WeakReference<View> navigationBarRef = new WeakReference<>(null);
    private static WeakReference<MiniplayerBoundsController> boundsControllerRef = new WeakReference<>(null);
    private static WeakReference<ClassicMiniplayerLayout> classicRef = new WeakReference<>(null);

    /**
     * The width of the player with a footer that was set with a gesture, or zero for the width of the setting.
     * Kept until the player is expanded.
     */
    private static int resizedWidth;

    private static boolean listenersInstalled;
    private static boolean ticking;
    private static boolean playing;
    private static boolean restoreBadgeShown;
    private static boolean morphing;
    private static float contentAlpha = 1f;

    /**
     * Whether the bar container is currently moved in front of the player, and what it has to
     * go back to. Putting it back matters more than moving it: left in front it also takes the
     * taps meant for the expanded player.
     */
    private static boolean barDrawsOverPlayer;
    @Nullable
    private static Drawable originalBarBackground;
    private static int barIndexInParent;

    /**
     * A copy of the bar background of type 1, drawn behind the video while the player slides, see {@link #SLIDE_FILL}.
     */
    @Nullable
    private static Drawable barFill;

    /**
     * The part of the player the video of type 1 is drawn in while the player slides,
     * and the radius of its corners.
     */
    private static final Rect slideClipBounds = new Rect();
    private static float slideVideoCornerRadius;
    private static boolean slideClipped;

    /**
     * Whether the player slides between the expanded player and the bar. A video that opens slides the
     * player in as well, from wherever YouTube starts it, such as the thumbnail that was tapped.
     */
    private static boolean barSlide;
    @Nullable
    private static PlayerType lastPlayerType;

    /**
     * The height of the player while it is expanded, where a drag down starts from.
     */
    private static int expandedPlayerHeight;

    /**
     * Whether the contents of the bar are shown while the player slides, faded in as far as the drag has come.
     * Kept once the player is minimized, until the bar takes the contents over.
     */
    private static boolean slideContentShown;
    /**
     * How far the player has slid towards the bar.
     */
    private static float slideContentAlpha;
    /**
     * How far the buttons and the texts of the bar are faded in, from halfway of the slide.
     */
    private static float slideControlsAlpha;

    /**
     * Whether the controls were given the size of the bar for the slide, and the size and padding they had before.
     */
    private static boolean controlsResized;
    private static int controlsOriginalWidth;
    private static int controlsOriginalHeight;
    private static int controlsOriginalPaddingTop;
    private static int controlsOriginalPaddingBottom;

    /**
     * The alpha the morph fades the contents in from, more than none when the slide already faded them in partly.
     */
    private static float morphFadeFrom;

    /**
     * Set while pushing bounds of our own, which come back through the hook that reads them.
     */
    private static boolean applyingBounds;
    private static ValueAnimator morphAnimator;

    /**
     * Whether the player currently holds the bar shape. The player type cannot answer this,
     * it already reports the new state by the time the change is delivered.
     */
    private static boolean barShapeApplied;

    /**
     * Whether the bar was dragged to the top of the screen. Kept while the player stays
     * minimized, so a change of the window keeps it there, and dropped once it is expanded.
     */
    private static boolean barAtTop;

    /**
     * The height the snackbars and the other bottom messages take, which YouTube moves its own
     * miniplayer up by.
     */
    private static int bottomUiHeight;

    /**
     * The last title and channel shown, kept while a new video has not loaded its own yet.
     */
    private static String videoTitle = "";

    /**
     * The glass the bar container is drawn with, and the background the container had before it,
     * or before {@link #SLIDE_FILL}.
     */
    private static WeakReference<GlassCapsuleDrawable> glassRef = new WeakReference<>(null);
    private static WeakReference<View> glassContainerRef = new WeakReference<>(null);
    @Nullable
    private static Drawable glassOriginalBackground;

    /**
     * The page behind the bar is blurred, so the glass is drawn again when the page scrolls.
     * A single listener serves the current container, and it's added once to the window of the container.
     */
    private static final ViewTreeObserver.OnScrollChangedListener glassScrollListener = () -> {
        View container = glassContainerRef.get();
        if (container != null && inBarMode() && container.getBackground() instanceof GlassCapsuleDrawable) {
            container.invalidate();
        }
    };
    private static WeakReference<ViewTreeObserver> glassScrollObserverRef = new WeakReference<>(null);

    @Nullable
    private static GlassBackdrop glassBackdrop;
    private static boolean recordingBackdrop;
    private static boolean backdropFailed;
    private static final List<View> viewsBehind = new ArrayList<>();
    private static final int[] glassPlayerLocation = new int[2];
    private static final int[] glassContainerLocation = new int[2];
    private static final Rect lastGlassBounds = new Rect();
    private static float lastGlassCornerRadius = Float.NaN;
    private static final int[] navigationCapsuleSpan = new int[2];
    private static final int[] seekbarLocation = new int[2];

    /**
     * The player the video was rounded on, and the outline it had before.
     */
    private static WeakReference<View> roundedPlayerRef = new WeakReference<>(null);
    @Nullable
    private static ViewOutlineProvider playerOutline;
    private static boolean playerClipToOutline;
    private static final Rect videoOutlineBounds = new Rect();
    private static float videoOutlineRadius;
    private static String channelName = "";

    /**
     * The title last set to the title view. The view can show another text, as its title is
     * replaced by {@link RestoreOriginalTitlesPatch} if enabled (original or DeArrow title),
     * so it is set only when it changes.
     */
    @Nullable
    private static String shownTitle;

    /**
     * Black for the footer and beside a video that is not 16:9. The miniplayer has no background of its own,
     * and the page would show through there. It is drawn over the player, so the video is left out.
     */
    private static final Drawable FOOTER_BACKGROUND = new TranslucentDrawable() {
        private final Rect video = new Rect();

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            fitVideoAboveFooter(bounds, video);
            canvas.save();
            canvas.clipRect(bounds);
            canvas.clipOutRect(video);
            canvas.drawColor(Color.BLACK);
            canvas.restore();
        }
    };

    /**
     * The whole video above the footer, also if it is square or in portrait.
     */
    private static void fitVideoAboveFooter(Rect player, Rect video) {
        final float ratio = videoFormatWidth > 0 && videoFormatHeight > 0
                ? (float) videoFormatWidth / videoFormatHeight
                : 16f / 9;
        final int availableHeight = Math.max(0, player.height() - BAR_HEIGHT);
        final int width = Math.min(player.width(), Math.round(availableHeight * ratio));
        final int height = Math.min(availableHeight, Math.round(width / ratio));
        final int left = player.left + (player.width() - width) / 2;
        final int top = player.top + (availableHeight - height) / 2;
        video.set(left, top, left + width, top + height);
    }

    /**
     * Shows the contents of type 2 in a footer below the video. The controls are as high as the player,
     * so they still get the touches on the video.
     */
    private static void layOutFooter(ViewGroup controls, @Nullable View playPause, @Nullable View close) {
        controls.setBackground(FOOTER_BACKGROUND);
        alignFooterButton(controls, playPause);
        alignFooterButton(controls, close);

        ViewGroup.LayoutParams params = controls.getLayoutParams();
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        controls.setLayoutParams(params);

        // The texts are aligned to the top, so they are moved down to the footer.
        final int footerPaddingTop = controls.getPaddingTop();
        controls.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            final int paddingTop = footerPaddingTop + Math.max(0, bottom - top - BAR_HEIGHT);
            if (view.getPaddingTop() == paddingTop) return;
            view.setPadding(view.getPaddingLeft(), paddingTop, view.getPaddingRight(), view.getPaddingBottom());
            // A layout requested during a layout can be lost.
            view.post(view::requestLayout);
        });
    }

    /**
     * The buttons are centered in the whole height of the controls, whatever the padding is.
     */
    private static void alignFooterButton(ViewGroup controls, @Nullable View button) {
        // The button can be in a wrapper.
        View child = button;
        while (child != null && child.getParent() != controls) {
            child = ViewParents.parentOf(child);
        }
        if (child != null && child.getLayoutParams() instanceof RelativeLayout.LayoutParams params) {
            params.removeRule(RelativeLayout.CENTER_VERTICAL);
            params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            params.bottomMargin = Dim.dp4;
            child.setLayoutParams(params);
        }
    }

    /**
     * Injection point.
     * <p>
     * Some accounts do not create the class that looks up and shows the legacy bar layout, which the bar needs.
     */
    public static boolean skipLegacyControls(boolean original) {
        return original && !ENABLED;
    }

    /**
     * Injection point.
     * <p>
     * The legacy bar layout, looked up by YouTube itself and then left unused.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void setLegacyControls(ViewGroup controlsLayout) {
        if (!ENABLED) return;

        try {
            // Already set up. The footer changes the layout, which is only done once.
            if (FOOTER && controlsRef.get() == controlsLayout) return;

            controlsRef = new WeakReference<>(controlsLayout);
            barContainerRef = new WeakReference<>(ViewParents.parentOf(controlsLayout));

            watchPlayerRef = new WeakReference<>(null);
            skipAdRef = new WeakReference<>(null);
            navigationBarRef = new WeakReference<>(null);

            // A new watch page brings its own views, so what the last ones were left in
            // does not carry over.
            barDrawsOverPlayer = false;
            originalBarBackground = null;
            slideContentShown = false;
            controlsResized = false;

            TextView title = Utils.getChildViewByResourceName(controlsLayout, "floaty_title");
            titleRef = new WeakReference<>(title);
            shownTitle = null;

            TextView subtitle = Utils.getChildViewByResourceName(controlsLayout, "floaty_subtitle_text");
            if (title != null && HIDE_TITLE) {
                title.setVisibility(View.GONE);
            }
            
            subtitleRef = new WeakReference<>(subtitle);
            restoreBadgeShown = false;

            ImageView playPause = Utils.getChildViewByResourceName(controlsLayout, "floaty_play_pause_button");
            playPauseRef = new WeakReference<>(playPause);
            if (playPause != null) {
                playPause.setOnClickListener(v ->
                        clickModernButton(modernActionButtonRef, "play/pause"));
                holdTouch(playPause);
                styleButton(playPause);
                // The morph YouTube animates its own play button with is a 48dp drawable and
                // the plain icons are 24dp, so both are scaled into the same box.
                playPause.setScaleType(ImageView.ScaleType.FIT_CENTER);
                playPause.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
            }

            ImageView close = Utils.getChildViewByResourceName(controlsLayout, "floaty_close_button");
            if (close != null) {
                close.setOnClickListener(v -> closeBar());
                holdTouch(close);
                setIcon(close, "morphe_player_close",
                        "yt_outline_experimental_x_vd_theme_24", "yt_outline_x_black_24");
                styleButton(close);
            }

            View subtitleBar = Utils.getChildViewByResourceName(controlsLayout, "floaty_subtitle_bar");
            if (subtitleBar != null) {
                subtitleBar.setVisibility(HIDE_TITLE ? View.GONE : View.VISIBLE);
            }

            if (getCurrentMiniplayerType() == MINIMAL_BAR) {
                startAfterVideo(title);
                startAfterVideo(subtitleBar);

                // Taken again for each new layout, as the theme may have changed.
                // The glass bar has no fill, see updateSlide().
                barFill = null;
                View barContainer = barContainerRef.get();
                Drawable barBackground = barContainer != null ? barContainer.getBackground() : null;
                if (!GLASS && barBackground != null && barBackground.getConstantState() != null) {
                    barFill = barBackground.getConstantState().newDrawable();
                }
            } else {
                // The contents sit on the video rather than beside it, so it is dimmed, and
                // they take the overlay colors. The buttons alone have a backdrop of their own.
                // The glass dims the video itself, with the rounded corners the scrim does not have.
                controlsLayout.setBackgroundColor(HIDE_TITLE || GLASS ? Color.TRANSPARENT : OVERLAY_SCRIM_COLOR);
                setOverlayTextColor(title, OVERLAY_PRIMARY_COLOR);
                setOverlayTextColor(subtitle, OVERLAY_SECONDARY_COLOR);
                setIconColor(playPause);
                setIconColor(close);
            }

            if (FOOTER && !CLASSIC_SELECTED) {
                layOutFooter(controlsLayout, playPause, close);
            }

            // Nothing drives this anymore and it would only draw an empty track.
            View progressBar = Utils.getChildViewByResourceName(controlsLayout, "progress_bar");
            if (progressBar != null) {
                progressBar.setVisibility(View.GONE);
            }

            // YouTube reads a gesture against the shape of its own miniplayer, which the bar is not,
            // so the bar answers for itself: a tap expands, a drag moves the bar between the bottom
            // and the top of the screen, or expands if set so, and a drag down from the bottom closes it.
            final int slop = Dim.dp20;

            controlsLayout.setClickable(true);
            controlsLayout.setContentDescription(ACCESSIBILITY_MINIPLAYER_VIEW_STRING);
            controlsLayout.setOnClickListener(v -> {
                if (clickModernExpandButton()) return;

                ViewGroup controls = controlsRef.get();
                if (controls != null && controls.getParent() instanceof View floatyBar) {
                    floatyBar.performClick();
                }
            });

            final int touchSlop = ViewConfiguration.get(controlsLayout.getContext()).getScaledTouchSlop();
            View.OnTouchListener gesture = new View.OnTouchListener() {
                final MiniplayerFooterWidth.CornerDrag corner = new MiniplayerFooterWidth.CornerDrag();
                final MiniplayerFooterWidth.Pinch pinch = new MiniplayerFooterWidth.Pinch();
                final int[] controlsLocation = new int[2];
                float downX;
                float downY;
                boolean ignoreGesture;

                @Override
                public boolean onTouch(View view, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            keepTouchFromParent(view);
                            ignoreGesture = !isPlayerMinimized();
                            downX = event.getRawX();
                            downY = event.getRawY();
                            corner.reset();
                            pinch.reset();
                            if (!ignoreGesture) {
                                beginCornerDrag();
                                setButtonPressed(view, true);
                            }
                            return true;

                        case MotionEvent.ACTION_POINTER_DOWN:
                            if (FOOTER) {
                                if (!ignoreGesture) {
                                    pinch.begin(span(event), PINCH_MIN_SPAN, currentBounds.width());
                                }
                                // Neither a tap nor a swipe once the fingers are lifted.
                                ignoreGesture = true;
                                setButtonPressed(view, false);
                            }
                            return true;

                        case MotionEvent.ACTION_POINTER_UP:
                            pinch.reset();
                            return true;

                        case MotionEvent.ACTION_CANCEL:
                            pinch.reset();
                            setButtonPressed(view, false);
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            if (!FOOTER || !isPlayerMinimized()) return true;

                            final float movedX = event.getRawX() - downX;
                            final float movedY = event.getRawY() - downY;
                            if (event.getPointerCount() > 1) {
                                resize(pinch.width(span(event)));
                            } else if (!ignoreGesture) {
                                resize(corner.width(movedX, movedY, touchSlop));
                            }
                            if (Math.abs(movedX) > slop || Math.abs(movedY) > slop) {
                                setButtonPressed(view, false);
                            }
                            return true;

                        case MotionEvent.ACTION_UP:
                            setButtonPressed(view, false);
                            if (ignoreGesture || !isPlayerMinimized()) return true;
                            if (corner.width(event.getRawX() - downX, event.getRawY() - downY, touchSlop) > 0) {
                                return true;
                            }

                            final float draggedUp = downY - event.getRawY();

                            if (-draggedUp > slop && !barAtTop) {
                                closeBar();
                            } else if (draggedUp > slop && Settings.MINIPLAYER_SWIPE_UP_EXPAND.get()) {
                                // Goes through the click, so accessibility services see it.
                                controlsLayout.performClick();
                            } else if (Math.abs(draggedUp) > slop) {
                                // Already at the top, a drag up has nowhere to go. Nor while the bar
                                // is animating, which can be the bar leaving before it is closed.
                                final boolean toTop = draggedUp > 0;
                                if (toTop == barAtTop || morphing || !barShapeApplied
                                        || boundsControllerRef.get() == null || lastBounds.isEmpty()) {
                                    return true;
                                }

                                barAtTop = toTop;
                                barBoundsFor(lastBounds, toTop);
                                morphFrom.set(currentBounds);
                                morphTo.set(barBounds);
                                runMorph(false, () -> {});
                            } else if (Math.abs(event.getRawX() - downX) < slop && view.isEnabled()) {
                                // Goes through the click, so accessibility services see it.
                                view.performClick();
                            }
                            return true;

                        default:
                            // Held for the whole gesture, the watch layout reads the moves as a pan.
                            return true;
                    }
                }

                private void beginCornerDrag() {
                    if (!DRAG_CORNERS || morphing || !barShapeApplied) return;

                    controlsLayout.getLocationOnScreen(controlsLocation);
                    final float y = downY - controlsLocation[1];
                    // Both the corners of the video and the lower corners of the footer.
                    final int videoHeight = controlsLayout.getHeight() - BAR_HEIGHT;
                    corner.begin(downX - controlsLocation[0], y, controlsLayout.getWidth(),
                            y < videoHeight ? videoHeight : controlsLayout.getHeight(),
                            CORNER_RADIUS, currentBounds.width());
                }

                private void resize(int width) {
                    if (width > 0 && width != resizedWidth && !morphing && barShapeApplied) {
                        resizedWidth = width;
                        reapplyBarBounds();
                    }
                }

                private float span(MotionEvent event) {
                    return (float) Math.hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0));
                }

                /**
                 * The buttons do not get the touches themselves, which would show them as pressed.
                 */
                private void setButtonPressed(View view, boolean pressed) {
                    if (view != controlsLayout) {
                        view.setPressed(pressed && view.isEnabled());
                    }
                }
            };
            controlsLayout.setOnTouchListener(gesture);
            if (FOOTER) {
                // A pinch or a swipe can also start on a button.
                controlsLayout.setMotionEventSplittingEnabled(false);
                if (CLASSIC_SELECTED) {
                    // The constructor of the app that this is called from still looks up the original views.
                    controlsLayout.post(() -> showClassicLayout(controlsLayout, gesture));
                } else {
                    if (playPause != null) playPause.setOnTouchListener(gesture);
                    if (close != null) close.setOnTouchListener(gesture);
                }
            }

            // While the player slides, the watch layout drags it along with a finger put down anywhere on the
            // page, not only on the bar, until the finger is lifted. The bar container spans the whole page then,
            // in front of the player, so it takes the touch and does nothing with it, as the bar does.
            // The bar and its buttons take a touch on them first, see holdTouch(). Decided once per touch,
            // as the player is minimized while the finger is still down.
            if (controlsLayout.getParent() instanceof View barContainer) {
                barContainer.setOnTouchListener(new View.OnTouchListener() {
                    boolean held;

                    @Override
                    public boolean onTouch(View view, MotionEvent event) {
                        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                            held = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
                            if (!held && view.isClickable()) {
                                // A clickable view takes the touch even when this lets it through. Before 21.39
                                // YouTube leaves the container over the expanded page, with the size the bar
                                // gave it, and once the page has shown a panel the container is in front of
                                // the description, the buttons and the comments. The bar expands through
                                // performClick(), which does not need it.
                                view.setClickable(false);
                            }
                            if (held) {
                                keepTouchFromParent(view);
                            }
                        }

                        return held;
                    }
                });
            }

            listenToWindowLayout(controlsLayout);

            if (!listenersInstalled) {
                listenersInstalled = true;
                lastPlayerType = PlayerType.getCurrent();

                PlayerType.getOnChange().addObserver((PlayerType type) -> {
                    final boolean minimized = type == PlayerType.WATCH_WHILE_MINIMIZED;

                    // Taken in the order the type changes, before the change is handled on the main thread.
                    if (type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED) {
                        barSlide = lastPlayerType == PlayerType.WATCH_WHILE_MAXIMIZED
                                || lastPlayerType == PlayerType.WATCH_WHILE_MINIMIZED;
                    }
                    lastPlayerType = type;

                    Utils.runOnMainThreadNowOrLater(() -> {
                        // The type is also changed from other threads, so a change can arrive here after
                        // a newer one, and would undo the bar of a minimized player. The newer one is handled
                        // on its own.
                        if (type != PlayerType.getCurrent()) return;

                        if (FOOTER && type.isMaximizedOrFullscreen()) resizedWidth = 0;
                        startTicking(minimized);

                        if (minimized) {
                            refreshContents();

                            // YouTube shows its progress bar under the bar at once, so it fades in
                            // on its own. The contents follow the drag or the morph instead.
                            View timeBar = findInWindow("floaty_bar_time_bar_view");
                            if (timeBar != null) {
                                timeBar.animate().cancel();
                                timeBar.setAlpha(0f);
                                timeBar.animate()
                                        .alpha(1f)
                                        .setDuration(MORPH_MILLIS)
                                        .setInterpolator(new LinearInterpolator());
                            }

                            // Animates whatever shape the player was left in into the bar. A slow
                            // collapse settles the bounds while the player still reports itself as
                            // sliding, so nothing else sets them again.
                            try {
                                cancelMorph();

                                if (!lastBounds.isEmpty()) {
                                    MiniplayerBoundsController controller = boundsControllerRef.get();
                                    if (controller == null) {
                                        Logger.printDebug(() -> "No miniplayer bounds controller");
                                    } else {
                                        morphFrom.set(currentBounds.isEmpty() ? lastBounds : currentBounds);
                                        barBoundsFor(lastBounds, barAtTop);
                                        morphTo.set(barBounds);
                                        barShapeApplied = true;
                                        showControls(true);

                                        // After a slide the contents are already partly faded in, so the morph
                                        // goes on from there, or they would vanish for a moment. The bar lays
                                        // them out itself.
                                        final boolean afterSlide = slideContentShown;
                                        slideContentShown = false;
                                        ViewGroup controls = controlsRef.get();
                                        if (afterSlide && controls != null) {
                                            resetSlideControls(controls);

                                            // Type 2 faded the container in, with what dims the video.
                                            View container = barContainerRef.get();
                                            if (OVER_PLAYER && container != null) {
                                                container.setAlpha(1f);
                                            }
                                        }

                                        // The slide can end in the bar. The contents are then already faded in,
                                        // otherwise the morph fades them in, even with no shape left to animate.
                                        if (afterSlide && morphFrom.equals(morphTo)) {
                                            setBounds(controller, morphTo);
                                            updateVideoClip();
                                            setContentAlpha(1f);
                                        } else {
                                            morphFadeFrom = afterSlide ? slideControlsAlpha : 0f;
                                            setContentAlpha(morphFadeFrom);
                                            runMorph(true, () -> setContentAlpha(1f));
                                        }
                                    }
                                }
                            } catch (Exception ex) {
                                morphing = false;
                                Logger.printException(() -> "Apply bar shape failure", ex);
                            }
                        } else {
                            barShapeApplied = false;
                            // Still needed while the player grows from the top.
                            if (type != PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED) {
                                barAtTop = false;
                            }

                            // A dismissal is the bar sliding itself away, anything else grows the
                            // player back and has to be uncovered, or it stays clipped.
                            if (type != PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED) {
                                cancelMorph();
                            }

                            if (!morphing) {
                                // Done here as well, YouTube does not always run its own pass in time.
                                showControls(false);
                            }
                        }

                        updateVideoClip();
                    });
                });
            }

            final boolean minimized = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED;

            updateVideoClip();
            startTicking(minimized);
            refreshContents();
            showControls(minimized);
            if (minimized && !morphing) {
                setContentAlpha(1f);
            }

            // A player that starts minimized, such as a session continued on startup, asks for its
            // bounds before this layout exists, which is the only way to the window. Without the
            // navigation bar the bar rests where YouTube rests its own miniplayer, above it with a
            // margin. Placed again once the layout is in the window.
            if (minimized && barShapeApplied) {
                controlsLayout.post(MinimalMiniplayerPatch::reapplyBarBounds);
            }

            Logger.printDebug(() -> "Legacy miniplayer controls attached");
        } catch (Exception ex) {
            Logger.printException(() -> "setLegacyControls failure", ex);
        }
    }

    /**
     * Shows the Classic layout instead of the original contents of the bar layout, which stay attached
     * as YouTube still uses them.
     */
    private static void showClassicLayout(ViewGroup controls, View.OnTouchListener gesture) {
        // A newer watch page has its own layout.
        if (controlsRef.get() != controls) return;

        try {
            ClassicMiniplayerLayout classic =
                    new ClassicMiniplayerLayout(controls.getContext(), BAR_HEIGHT, gesture);
            classic.playPause.setOnClickListener(v -> clickModernButton(modernActionButtonRef, "play/pause"));
            classic.close.setOnClickListener(v -> closeBar());
            classic.next.setOnClickListener(v -> clickQueueButton(true));
            classic.previous.setOnClickListener(v -> clickQueueButton(false));
            setIcon(classic.close, "morphe_player_close",
                    "yt_outline_experimental_x_vd_theme_24", "yt_outline_x_black_24");
            setIcon(classic.next, "morphe_player_next",
                    "yt_fill_experimental_skip_next_vd_theme_24", "quantum_ic_skip_next_white_24");
            setIcon(classic.previous, "morphe_player_previous",
                    "yt_fill_experimental_skip_previous_vd_theme_24", "quantum_ic_skip_previous_white_24");
            RestoreOriginalTitlesPatch.restorePlayerTitle(classic.title);

            for (int i = 0, count = controls.getChildCount(); i < count; i++) {
                View child = controls.getChildAt(i);
                child.setVisibility(View.GONE);
                // YouTube can show them again.
                child.setAlpha(0f);
                child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }

            controls.setBackground(FOOTER_BACKGROUND);
            controls.setPadding(0, 0, 0, 0);
            controls.addView(classic, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            ViewGroup.LayoutParams params = controls.getLayoutParams();
            params.height = ViewGroup.LayoutParams.MATCH_PARENT;
            controls.setLayoutParams(params);

            classicRef = new WeakReference<>(classic);
            titleRef = new WeakReference<>(classic.title);
            subtitleRef = new WeakReference<>(classic.subtitle);
            playPauseRef = new WeakReference<>(classic.playPause);
            shownTitle = null;
            restoreBadgeShown = false;
            refreshContents();
            updateClassicControls();
        } catch (Exception ex) {
            Logger.printException(() -> "showClassicLayout failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * YouTube hides the bar container once it has faded it out, while the player slides with the contents
     * of the bar, and with the glass or the fill drawn as its background.
     */
    public static boolean showBarContainer(View view, boolean show) {
        return show || (ENABLED && (slideClipped || slideContentShown) && view == barContainerRef.get());
    }

    /**
     * Injection point.
     * <p>
     * YouTube unconditionally hides the legacy bar contents.
     */
    public static int getLegacyControlsVisibility(int original) {
        if (!ENABLED) return original;

        // YouTube also fades the bar container out while the player slides, and the glass or the fill
        // is drawn as its background.
        View container = barContainerRef.get();
        GlassCapsuleDrawable glass = glassRef.get();
        if (container != null && (container.getBackground() == SLIDE_FILL
                || (glass != null && container.getBackground() == glass))) {
            container.setAlpha(1f);
        }

        // Any other shape and these would sit across the whole screen.
        if (inBarMode()) {
            // YouTube sets its own alpha on these right before, which the morph owns while it
            // runs. Left alone, the contents are drawn fully opaque for a frame.
            setContentAlpha(morphing ? contentAlpha : 1f);

            return View.VISIBLE;
        }

        // Moved to the player, see updateSlideContent().
        if (slideContentShown) {
            ViewGroup controls = controlsRef.get();
            if (controls != null && container != null) {
                setSlideAlpha(container, controls);
            }

            return View.VISIBLE;
        }

        return original;
    }

    /**
     * Injection point.
     * <p>
     * Called for every miniplayer bounds change, including each frame of a drag.
     */
    public static Rect getMiniplayerBounds(int left, int top, int right, int bottom) {
        originalBounds.set(left, top, right, bottom);

        if (!ENABLED) {
            return originalBounds;
        }

        return getMinimalBarBounds(originalBounds);
    }

    /**
     * Injection point.
     * <p>
     * The argument belongs to YouTube and is never modified in place.
     */
    public static Rect getMinimalBarBounds(Rect original) {
        try {
            if (!ENABLED) {
                // Keeps a miniplayer other than the bar above the keyboard and the system
                // navigation buttons, which YouTube rests it behind when the layout that holds it
                // is not shrunk to leave them out.
                if (applyingBounds) {
                    // Ours, already moved.
                    return original;
                }

                if (PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MINIMIZED) {
                    // Growing into the full player, which is laid out behind them on purpose.
                    restingBounds.setEmpty();
                    return original;
                }

                View playerLayout = otherPlayerLayout();
                if (playerLayout != null) {
                    listenToWindowLayout(playerLayout);
                }

                restingBounds.set(original);
                return aboveWindowBottom(original, playerLayout);
            }

            if (applyingBounds) {
                // Ours, YouTube is only being told where the player is. Recording it as the
                // resting bounds would leave the next collapse with nothing to animate.
                currentBounds.set(original);
                return original;
            }

            if (morphing) {
                // YouTube settles its own corner miniplayer after reporting minimized, which is
                // after the morph began. Let through, that shape is drawn for a frame.
                return currentBounds;
            }

            // YouTube lays the miniplayer out again with the bounds the offscreen handler got back,
            // which are already the bar. Taken as where YouTube rests the player, the margin would be
            // taken off again while the navigation bar is away, and the bar would stop above the bottom.
            if (barShapeApplied && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED
                    && original.equals(currentBounds)) {
                return original;
            }

            // Prevents the video from anchoring into one of the display corners by spanning the
            // bounds to full display width, making the transition to miniplayer smoother.
            updateBarSpan();
            dockedBounds.set(barSpan.left, original.top, barSpan.right, original.bottom);
            lastBounds.set(dockedBounds);
            PlayerType getCurrent = PlayerType.getCurrent();
            if (getCurrent == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED) {
                barBoundsFor(dockedBounds, false);

                // The player follows the drag all the way to the bar.
                final int maxDragTop = barBounds.top > 0 ? barBounds.top : dockedBounds.top;
                final float progress = maxDragTop > 0
                        ? Math.min(1.0f, Math.max(0.0f, (float) original.top / maxDragTop))
                        : 1.0f;

                // YouTube slides from where it rests at the bottom, which is what the progress
                // is measured against, but a bar moved to the top grows from there.
                if (barAtTop) {
                    barBoundsFor(dockedBounds, true);
                }

                final int currentLeft = interpolate(dockedBounds.left, barBounds.left, progress);
                final int currentTop = interpolate(dockedBounds.top, barBounds.top, progress);
                final int currentRight = interpolate(dockedBounds.right, barBounds.right, progress);
                final int currentBottom = interpolate(dockedBounds.bottom, barBounds.bottom, progress);

                currentBounds.set(new Rect(currentLeft, currentTop, currentRight, currentBottom));

                return currentBounds;
            }
            
            // While the player is up, this is only asked when the window changes, such as the
            // keyboard closing or a rotation. What YouTube gets back is where the next collapse
            // ends, so it is the bar for the new window, as it would be had nothing changed.
            final boolean minimized = getCurrent == PlayerType.WATCH_WHILE_MINIMIZED;
            if (minimized || getCurrent.isMaximizedOrFullscreen()) {
                barBoundsFor(dockedBounds, barAtTop);
                currentBounds.set(barBounds);
                if (minimized) {
                    barShapeApplied = true;
                } else {
                    // Also asked while the window is measured for a rotation, before the layout
                    // that holds the player has its new size, which places the bar for the old
                    // window. It is placed again once the layout has it.
                    Utils.runOnMainThread(MinimalMiniplayerPatch::reapplyBarBounds);
                }
                return barBounds;
            }

            currentBounds.set(dockedBounds);
            return dockedBounds;
        } catch (Exception ex) {
            Logger.printException(() -> "getMinimalBarBounds failure", ex);
        }

        return original;
    }

    /**
     * @param atTop Whether the bar rests at the top of the layout instead of the bottom.
     */
    @SuppressWarnings("deprecation")
    private static void barBoundsFor(Rect resting, boolean atTop) {
        View playerLayout = barPlayerLayout();

        // A floating miniplayer keeps a margin to the navigation bar, a docked bar sits against it.
        int dockedBottom = resting.bottom;

        View navigationBar = navigationBarRef.get();
        if (navigationBar == null) {
            navigationBar = findInWindow("bottom_bar_container");
            if (navigationBar != null) {
                navigationBarRef = new WeakReference<>(navigationBar);
                navigationBar.removeOnLayoutChangeListener(navigationBarLayoutListener);
                navigationBar.addOnLayoutChangeListener(navigationBarLayoutListener);
            }
        }

        // A rail beside the content says nothing about where the bar ends, nor does a navigation bar that
        // has no height yet, whose place is still the top of the window.
        if (navigationBar != null && navigationBar.isShown() && navigationBar.getHeight() > 0
                && navigationBar.getWidth() >= navigationBar.getHeight()) {
            navigationBar.getLocationInWindow(windowLocation);

            // Where it rests, not where it is. YouTube slides it away while the feed scrolls, and
            // a position taken mid-slide leaves the bar underneath it once it comes back.
            final int top = windowLocation[1] - Math.round(navigationBar.getTranslationY());

            // The bounds are relative to the layout that holds the player, not to the window. That
            // layout can start below the status bar, which would otherwise move the bar down by its
            // height and put it under the navigation bar.
            int origin = 0;
            if (playerLayout != null) {
                playerLayout.getLocationInWindow(windowLocation);
                origin = windowLocation[1];
            }

            // Docked against it even when YouTube rests lower. After a recreated activity its
            // resting bounds are still the ones from before the system insets moved everything up.
            dockedBottom = top - origin;
        } else if (playerLayout != null) {
            // Without the navigation bar, such as when it is hidden or a rail beside the content,
            // the bar sits against the bottom of the layout, above the system navigation buttons.
            // YouTube rests its own miniplayer higher, with a margin of its own.
            dockedBottom = playerLayout.getHeight();

            WindowInsets insets = playerLayout.getRootWindowInsets();
            if (insets != null) {
                final int navigationInset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                        : insets.getStableInsetBottom();
                playerLayout.getLocationInWindow(windowLocation);
                dockedBottom = Math.min(dockedBottom, playerLayout.getRootView().getHeight()
                        - navigationInset - windowLocation[1]);
            }
        }

        // Above a snackbar, the margin it keeps above itself is the one between them.
        // A keyboard covers the snackbar, so above the keyboard the bar only keeps its own margin.
        WindowInsets insets = playerLayout == null ? null : playerLayout.getRootWindowInsets();
        final boolean keyboardShown = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && insets != null && insets.isVisible(WindowInsets.Type.ime());
        final int bottom = Math.min(dockedBottom, windowBottomFor(playerLayout))
                - (keyboardShown ? BAR_MARGIN : Math.max(BAR_MARGIN, bottomUiHeight));

        updateBarSpan();
        barBounds.set(barSpan.left + BAR_MARGIN, bottom - BAR_HEIGHT,
                barSpan.right - BAR_MARGIN, bottom);

        if (FOOTER) {
            final int availableHeight = Math.max(0, bottom - barSpan.top - BAR_MARGIN - BAR_HEIGHT);
            final int width = MiniplayerFooterWidth.resolve(barBounds.width(), availableHeight,
                    Dim.getMetrics().density, Settings.MINIPLAYER_FOOTER_WIDTH.get(), resizedWidth);
            final int videoHeight = Math.min(availableHeight, Math.round(width * 9f / 16));
            barBounds.left += (barBounds.width() - width) / 2;
            barBounds.right = barBounds.left + width;
            barBounds.top -= videoHeight;
        } else if (GLASS && !DOCKED) {
            fitLandscapeWidth(playerLayout);
        }

        if (atTop) {
            // Below the status bar and the display cutout.
            barBounds.offsetTo(barBounds.left, barSpan.top + BAR_MARGIN);
        }
    }

    /**
     * Where a bar can span, relative to the layout that holds the player: the sides, and the top
     * edge a bar moved up rests below. Not the display metrics, which measure the whole display.
     * In landscape the window leaves out the display cutout, such as a front camera hole, and the
     * system navigation buttons can sit beside the content, so a bar as wide as the display is cut
     * off there. The window also differs from the display in split screen and on foldables.
     */
    @SuppressWarnings("deprecation")
    private static void updateBarSpan() {
        barSpan.set(0, 0, Dim.getMetrics().widthPixels, 0);

        try {
            View watchPlayer = watchPlayer();
            if (watchPlayer == null || !(watchPlayer.getParent() instanceof View parent)) return;

            final int parentWidth = parent.getWidth();
            View root = parent.getRootView();
            WindowInsets insets = parent.getRootWindowInsets();
            if (parentWidth <= 0 || root == null || insets == null) return;

            int insetLeft;
            int insetTop;
            int insetRight;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets systemInsets = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetLeft = systemInsets.left;
                insetTop = systemInsets.top;
                insetRight = systemInsets.right;
            } else {
                insetLeft = insets.getSystemWindowInsetLeft();
                insetTop = insets.getSystemWindowInsetTop();
                insetRight = insets.getSystemWindowInsetRight();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        insetLeft = Math.max(insetLeft, cutout.getSafeInsetLeft());
                        insetTop = Math.max(insetTop, cutout.getSafeInsetTop());
                        insetRight = Math.max(insetRight, cutout.getSafeInsetRight());
                    }
                }
            }

            // The insets are relative to the window, the bounds to the layout that holds the player.
            parent.getLocationInWindow(windowLocation);
            final int left = Math.max(0, insetLeft - windowLocation[0]);
            final int right = Math.min(parentWidth, root.getWidth() - insetRight - windowLocation[0]);

            if (right - left > 2 * BAR_MARGIN) {
                barSpan.set(left, Math.max(0, insetTop - windowLocation[1]), right, 0);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateBarSpan failure", ex);
        }
    }

    /**
     * The lowest a miniplayer can rest in the layout that holds it, above the keyboard and the
     * system navigation buttons. That layout is no longer shrunk to leave them out when the
     * Navigation bar patch removes the keyboard margin of the page, or draws the window behind
     * the system navigation buttons for the translucent navigation bar, and YouTube then rests
     * the player behind them. Measured against them directly, so nothing changes when the layout
     * already ends above them.
     * <p>
     * The keyboard is always measured where the window insets have it. With the feature flags of
     * the translucent navigation bar left to the account, YouTube shrinks that layout by the
     * keyboard height less the system navigation buttons, so it still ends behind the keyboard.
     *
     * @param playerLayout The layout that holds the player, which the bounds are relative to.
     */
    @SuppressWarnings("deprecation")
    private static int windowBottomFor(@Nullable View playerLayout) {
        if (playerLayout == null) return Integer.MAX_VALUE;

        final boolean keyboardMarginRemoved = NavigationBarPatch.isKeyboardMarginRemoved();
        // Also if the account got the translucent navigation bar. While the bar is hidden on scroll,
        // YouTube keeps no room for it, and would rest the player behind the system navigation buttons.
        final boolean translucentNavigationBar = NavigationBarPatch.isNavigationBarCoveringSystemButtons();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                && !keyboardMarginRemoved && !translucentNavigationBar) {
            return Integer.MAX_VALUE;
        }

        WindowInsets insets = playerLayout.getRootWindowInsets();
        if (insets == null) return Integer.MAX_VALUE;

        final int insetBottom;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insetBottom = insets.getInsets(WindowInsets.Type.ime()
                    | (translucentNavigationBar ? WindowInsets.Type.navigationBars() : 0)).bottom;
        } else {
            // The translucent navigation bar is only used from Android 12, so this is the keyboard.
            insetBottom = insets.getSystemWindowInsetBottom();
        }
        if (insetBottom <= 0) return Integer.MAX_VALUE;

        // The insets are relative to the window, the bounds to the layout that holds the player.
        playerLayout.getLocationInWindow(windowLocation);

        return playerLayout.getRootView().getHeight() - insetBottom - windowLocation[1];
    }

    /**
     * Injection point.
     * <p>
     * The rect the video is scaled into, which for a bar is a cropped slice.
     */
    public static void applyVideoRect(Rect videoRect) {
        try {
            if (!ENABLED) {
                return;
            }

            if (FOOTER && currentBounds.height() > BAR_HEIGHT && currentBounds.width() > 0) {
                fitVideoAboveFooter(currentBounds, videoRect);

                ViewGroup controls = controlsRef.get();
                if (controls != null) {
                    // The next video can have another aspect ratio.
                    controls.postInvalidate();
                }
                return;
            }

            if (getCurrentMiniplayerType() == MINIMAL_BAR) {
                // Always at the left edge. In a right-to-left layout YouTube mirrors the rect
                // itself, which already puts the video at the end of the bar.
                videoRect.set(currentBounds);
                final int padding = videoPadding(currentBounds.height());
                videoRect.inset(padding, padding);
                videoRect.right = videoRect.left + videoWidthFor(videoRect.height());
            } else {
                // Type 2 spans the bar with the video. YouTube fits anything that is not 16:9
                // inside the bar instead, and the miniplayer has no background of its own, so
                // the feed shows through beside it. The overflow is clipped away again.
                final float currentVideoRatio = (videoFormatWidth > 0 && videoFormatHeight > 0)
                        ? (float) videoFormatWidth / videoFormatHeight
                        : 16f / 9f;

                final float barWidth = currentBounds.width();
                final float barHeight = currentBounds.height();
                final float barAspectRatio = barWidth / barHeight;

                videoRect.set(currentBounds);

                if (currentVideoRatio > barAspectRatio) {
                    final float scale = barHeight / (barWidth / currentVideoRatio);
                    final int overflowX = Math.round(barWidth * (scale - 1f)) / 2;
                    videoRect.left -= overflowX;
                    videoRect.right += overflowX;
                } else {
                    final float scale = barWidth / (barHeight * currentVideoRatio);
                    final int overflowY = Math.round(barHeight * (scale - 1f)) / 2;
                    videoRect.top -= overflowY;
                    videoRect.bottom += overflowY;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyVideoRect failure", ex);
        }
    }

    private static boolean inBarMode() {
        return morphing || barShapeApplied;
    }

    /**
     * Injection point.
     * <p>
     * Called with the height a snackbar takes for every frame it slides, and when it is gone.
     * YouTube moves its own miniplayer up by it, and the bar is moved the same way.
     */
    public static void setBottomUiHeight(int height) {
        if (!ENABLED || bottomUiHeight == height) return;

        try {
            bottomUiHeight = height;
            if (barShapeApplied) {
                reapplyBarBounds();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setBottomUiHeight failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * YouTube has put the children of the watch layout back in its own order, with the player in front
     * of the bar of type 2.
     */
    public static void onWatchLayoutChildrenOrdered() {
        if (!OVER_PLAYER) return;

        try {
            // Not looked up here, the order is only changed once the player has been found.
            View watchPlayer = watchPlayerRef.get();
            if (watchPlayer != null) {
                updateSlide(watchPlayer);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchLayoutChildrenOrdered failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void setBoundsController(MiniplayerBoundsController controller) {
        // Also kept for the other miniplayer types, to move them above the keyboard.
        boundsControllerRef = new WeakReference<>(controller);
    }

    private static void setBounds(MiniplayerBoundsController controller, Rect bounds) {
        applyingBounds = true;
        try {
            controller.patch_setBounds(bounds);
        } finally {
            applyingBounds = false;
        }

        currentBounds.set(bounds);
    }

    private static void runMorph(boolean fadeInContent, Runnable onEnd) {
        morphing = true;

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(MORPH_MILLIS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(value -> {
            MiniplayerBoundsController controller = boundsControllerRef.get();
            if (controller == null) {
                cancelMorph();
                return;
            }

            final float fraction = (float) value.getAnimatedValue();
            morphCurrent.set(
                    interpolate(morphFrom.left, morphTo.left, fraction),
                    interpolate(morphFrom.top, morphTo.top, fraction),
                    interpolate(morphFrom.right, morphTo.right, fraction),
                    interpolate(morphFrom.bottom, morphTo.bottom, fraction)
            );

            setBounds(controller, morphCurrent);
            updateVideoClip();

            if (fadeInContent) {
                // The text would otherwise sit on top of the video, still wide at this point.
                setContentAlpha(morphFadeFrom + (1f - morphFadeFrom) * Math.max(0f, (fraction - 0.4f) / 0.6f));
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                morphing = false;
                morphAnimator = null;
                currentBounds.set(morphTo);
                updateVideoClip();
                onEnd.run();
                morphFadeFrom = 0f;

                // The navigation bar can move or appear while the bar morphs in, such as on startup.
                if (barShapeApplied && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED) {
                    reapplyBarBounds();
                }
            }
        });

        morphAnimator = animator;
        animator.start();
    }

    private static void cancelMorph() {
        barClosing = false;
        ValueAnimator animator = morphAnimator;
        morphAnimator = null;
        morphing = false;
        morphFadeFrom = 0f;

        if (animator != null) {
            // Cancelling would otherwise report the morph as finished.
            animator.removeAllListeners();
            animator.cancel();
        }
    }

    private static int interpolate(int from, int to, float fraction) {
        return Math.round(from + (to - from) * fraction);
    }

    private static void setContentAlpha(float alpha) {
        contentAlpha = alpha;

        ViewGroup controls = controlsRef.get();
        if (controls != null) {
            controls.setAlpha(alpha);
        }
    }

    /**
     * Called from {@link MiniplayerPatch} for each modern overlay button that is created.
     */
    static void setModernOverlayButton(View button) {
        try {
            final int id = button.getId();
            if (id == MODERN_MINIPLAYER_EXPAND) {
                // Kept in place, it is the only handle on expanding the player.
                modernExpandButtonRef = new WeakReference<>(button);
                return;
            }
            if (!ENABLED) return;

            if (id == MODERN_MINIPLAYER_OVERLAY_ACTION_BUTTON) {
                modernActionButtonRef = new WeakReference<>(button);
            } else if (id == MODERN_MINIPLAYER_CLOSE) {
                modernCloseButtonRef = new WeakReference<>(button);
            } else {
                return;
            }

            // The bar has its own buttons, and these would otherwise draw over the video box.
            // Clicks are still forwarded to them after they leave the hierarchy.
            Utils.hideViewByRemovingFromParentUnderCondition(true, button);
        } catch (Exception ex) {
            Logger.printException(() -> "setModernOverlayButton failure", ex);
        }
    }

    /**
     * If the bar is leaving the screen before the player is closed. Accessed only on the main thread.
     */
    private static boolean barClosing;

    /**
     * The close button hides the miniplayer outright, so the bar sees itself out first.
     */
    private static void closeBar() {
        if (!barShapeApplied || boundsControllerRef.get() == null) {
            clickModernButton(modernCloseButtonRef, "close");
            return;
        }

        cancelMorph();
        morphFrom.set(currentBounds);
        morphTo.set(currentBounds);
        // Clear of the screen, not one bar height down. That only reaches the navigation bar,
        // which the bar then sits behind until YouTube is done closing after the click below.
        // A bar moved to the top leaves through the top, the nearest edge.
        morphTo.offset(0, barAtTop
                ? -currentBounds.bottom
                : Dim.getScreenHeight() - currentBounds.top);

        barClosing = true;
        runMorph(false, () -> {
            barClosing = false;
            clickModernButton(modernCloseButtonRef, "close");
        });
    }

    static boolean isBarClosing() {
        return barClosing;
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void holdTouch(View button) {
        button.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                keepTouchFromParent(view);
            }

            return !isPlayerMinimized();
        });
    }

    /**
     * The contents fade in while the player is still sliding down to the bar, and acting on a touch
     * then, such as expanding the player, leaves the player stopped halfway with the app no longer
     * answering touches. Until the player is minimized the bar and its buttons take the touch and do
     * nothing with it, and keep it from the watch layout as well, which would otherwise drag the player
     * along with the finger behind the bar.
     */
    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isPlayerMinimized() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED;
    }

    /**
     * Otherwise the watch layout intercepts the gesture and acts on it as well.
     * The watch layout ends its own tracking of the gesture when asked to keep out of it.
     */
    private static void keepTouchFromParent(View view) {
        ViewParent parent = view.getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    /**
     * Expands any modern miniplayer, even if its expand button is hidden.
     *
     * @return If the expand button exists and handles clicks.
     */
    public static boolean clickModernExpandButton() {
        return clickModernButton(modernExpandButtonRef, "expand");
    }

    private static boolean clickModernButton(WeakReference<View> buttonRef, String description) {
        View button = buttonRef.get();
        if (button == null) {
            Logger.printDebug(() -> "No modern miniplayer button for: " + description);
            return false;
        }

        return button.performClick();
    }

    /**
     * For the views outside the bar layout, which the bar only reaches through the window.
     */
    @Nullable
    private static View findInWindow(String name) {
        ViewGroup controls = controlsRef.get();
        if (controls == null) return null;

        return Utils.getChildViewByResourceName(controls.getRootView(), name);
    }

    /**
     * Without the translucent navigation bar, a recreated activity lays the navigation bar out
     * before the system insets move it up, and a bar placed against that stays underneath it.
     */
    private static final View.OnLayoutChangeListener navigationBarLayoutListener =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (top != oldTop || bottom != oldBottom) {
                    // Not from inside the layout pass the change is reported from.
                    Utils.runOnMainThread(MinimalMiniplayerPatch::reapplyBarBounds);
                }
            };

    /**
     * The player changes size for every frame of a slide without asking for its bounds.
     */
    private static final View.OnLayoutChangeListener watchPlayerLayoutListener =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                    updateSlide(view);

    /**
     * The window bottom the miniplayer was last placed against.
     */
    private static int lastWindowBottom = Integer.MAX_VALUE;

    private static WeakReference<ViewTreeObserver> windowObserverRef = new WeakReference<>(null);

    /**
     * The bounds YouTube last gave a miniplayer other than the bar, while minimized.
     */
    private static final Rect restingBounds = new Rect();

    /**
     * The bounds a miniplayer other than the bar was last moved to above the keyboard,
     * or empty if it was not moved.
     */
    private static final Rect liftedBounds = new Rect();

    private static WeakReference<View> otherWatchPlayerRef = new WeakReference<>(null);

    /**
     * YouTube asks for the bounds when the navigation bar goes away for the keyboard, which is
     * before the keyboard is reported as shown, and does not ask again once it is. The bar also
     * follows the navigation bar of the app, whose own layout can change without the window bottom changing.
     */
    private static final ViewTreeObserver.OnGlobalLayoutListener windowLayoutListener = () -> {
        // The bar also follows the navigation bar of the app, which can be laid out, shown, or
        // moved after the bar was placed, such as on startup. The window bottom alone does not
        // change then, so the bar is placed again for every layout change.
        if (ENABLED) {
            // Not from inside the layout pass the change is reported from.
            Utils.runOnMainThread(MinimalMiniplayerPatch::reapplyBarBounds);
            return;
        }

        final int windowBottom = windowBottomFor(otherPlayerLayout());
        if (windowBottom == lastWindowBottom) return;
        lastWindowBottom = windowBottom;

        Utils.runOnMainThread(() -> {
            if (restingBounds.isEmpty() || PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MINIMIZED) {
                return;
            }

            MiniplayerBoundsController controller = boundsControllerRef.get();
            if (controller == null) return;

            applyingBounds = true;
            try {
                controller.patch_setBounds(aboveWindowBottom(new Rect(restingBounds), otherPlayerLayout()));
            } finally {
                applyingBounds = false;
            }
        });
    };

    private static void listenToWindowLayout(View view) {
        ViewTreeObserver observer = view.getViewTreeObserver();
        if (observer == windowObserverRef.get()) return;
        windowObserverRef = new WeakReference<>(observer);

        observer.removeOnGlobalLayoutListener(windowLayoutListener);
        observer.addOnGlobalLayoutListener(windowLayoutListener);
    }

    /**
     * A new rect when moved, as YouTube can keep the one it gets back.
     */
    private static Rect aboveWindowBottom(Rect bounds, @Nullable View playerLayout) {
        // The margin YouTube itself keeps around its floating miniplayer.
        final int lowestBottom = windowBottomFor(playerLayout) - BAR_MARGIN;
        if (bounds.bottom <= lowestBottom) {
            liftedBounds.setEmpty();
            return bounds;
        }

        Rect moved = new Rect(bounds);
        moved.offset(0, lowestBottom - bounds.bottom);
        liftedBounds.set(moved);
        return moved;
    }

    /**
     * @return The bounds YouTube gave a miniplayer other than the bar, if the bounds are where it was
     *         moved to above the keyboard, otherwise the bounds.
     */
    public static Rect getRestingBounds(Rect bounds) {
        return !restingBounds.isEmpty() && bounds.equals(liftedBounds) ? restingBounds : bounds;
    }

    @Nullable
    private static View barPlayerLayout() {
        View watchPlayer = watchPlayer();
        return watchPlayer == null ? null : ViewParents.parentOf(watchPlayer);
    }

    /**
     * The other miniplayer types have no bar layout to reach the window through.
     */
    @Nullable
    private static View otherPlayerLayout() {
        View watchPlayer = otherWatchPlayerRef.get();
        // A recreated activity brings its own.
        if (watchPlayer == null || !watchPlayer.isAttachedToWindow()) {
            Activity activity = Utils.getActivity();
            if (activity == null) return null;

            watchPlayer = Utils.getChildViewByResourceName(activity.getWindow().getDecorView(), "watch_player");
            if (watchPlayer == null) return null;

            otherWatchPlayerRef = new WeakReference<>(watchPlayer);
        }

        return ViewParents.parentOf(watchPlayer);
    }

    private static void reapplyBarBounds() {
        if (morphing || lastBounds.isEmpty()) return;
        
        // While the player is up the bar is where the next collapse ends. The keyboard closing
        // under it moves the navigation bar only after YouTube asked where that is.
        if (!barShapeApplied && !PlayerType.getCurrent().isMaximizedOrFullscreen()) return;

        MiniplayerBoundsController controller = boundsControllerRef.get();
        if (controller == null) return;

        barBoundsFor(lastBounds, barAtTop);
        if (barBounds.equals(currentBounds)) return;

        setBounds(controller, barBounds);
        updateVideoClip();
    }

    private static void startTicking(boolean start) {
        if (ticking == start) return;
        ticking = start;

        if (start) {
            tick();
        }
    }

    /**
     * Nothing announces a new video to the bar, so its contents are kept in step by polling.
     */
    private static void tick() {
        if (!ticking) return;

        updateText();
        updateVideoClip();
        updateClassicControls();

        Utils.runOnMainThreadDelayed(MinimalMiniplayerPatch::tick, TICK_MILLIS);
    }

    private static void updateClassicControls() {
        ClassicMiniplayerLayout classic = classicRef.get();
        if (classic == null) return;

        try {
            if (classic.showsQueueButtons()) {
                final long actions = mediaSessionSkipActions();
                classic.setQueueButtonsAvailable(
                        (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0 || playerQueueButton(true) != null,
                        (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0 || playerQueueButton(false) != null);
            }
            classic.setProgress(VideoInformation.getVideoTime(), VideoInformation.getVideoLength());
        } catch (Exception ex) {
            Logger.printException(() -> "updateClassicControls failure", ex);
        }
    }

    /**
     * Next and Previous of the expanded player, which can be detached while the player is minimized.
     *
     * @return The button, or null if it cannot be used.
     */
    @Nullable
    private static View playerQueueButton(boolean next) {
        String name = next ? "player_control_next_button" : "player_control_previous_button";
        View controls = findInWindow("controls_button_group_layout");
        View button = controls == null ? null : Utils.getChildViewByResourceName(controls, name);
        if (button == null) {
            button = findInWindow(name);
        }
        return button != null && button.getVisibility() == View.VISIBLE && button.isEnabled()
                && button.hasOnClickListeners() ? button : null;
    }

    /**
     * @return The {@link PlaybackState} actions of the media session of the app, or zero if its skip actions
     *         seek instead of changing the video.
     */
    private static long mediaSessionSkipActions() {
        if (MediaNotificationControlsPatch.seekInsteadOfSkip()) return 0;

        MediaController controller = MediaSessionPatch.getController();
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        return state == null ? 0 : state.getActions();
    }

    private static void clickQueueButton(boolean next) {
        // The buttons of the player do not always exist while it is minimized, so they are only used
        // if the media session cannot skip.
        final long actions = mediaSessionSkipActions();
        if (next && (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) {
            MediaSessionPatch.skipToNext();
        } else if (!next && (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) {
            MediaSessionPatch.skipToPrevious();
        } else {
            View button = playerQueueButton(next);
            if (button != null) {
                button.performClick();
            }
        }
    }

    /**
     * Injection point.
     * <p>
     * Called by YouTube whenever it changes the miniplayer action button icon.
     */
    public static void setPlaybackIcon(int contentDescriptionId) {
        if (!ENABLED) return;

        final boolean isPlaying = contentDescriptionId == PAUSE_DESCRIPTION;
        if (playing == isPlaying) return;

        playing = isPlaying;
        updatePlayPauseIcon(true);
    }

    /**
     * The video is drawn over the start of the bar, so the text begins after it.
     */
    private static void startAfterVideo(View view) {
        if (view == null) return;

        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams marginParams) {
            marginParams.setMarginStart(GLASS_VIDEO_PADDING
                    + videoWidthFor(BAR_HEIGHT - 2 * GLASS_VIDEO_PADDING));
            view.setLayoutParams(marginParams);
        }
    }

    /**
     * The player draws outside the bar, so it is clipped down to the box the video belongs in.
     * The box is taken from the shape the player currently has.
     */
    private static void updateVideoClip() {
        View watchPlayer = watchPlayer();
        if (watchPlayer == null) return;

        // Also updates the glass and the order of type 2, which follow whether the player slides.
        updateSlide(watchPlayer);

        final int height = currentBounds.height();
        final int width = currentBounds.width();
        final float cornerRadius = glassCornerRadius(height);

        if (getCurrentMiniplayerType() == MINIMAL_BAR) {
            final int padding = videoPadding(height);
            final int videoWidth = videoWidthFor(height - 2 * padding);

            // Only a bar is far wider than the video it holds. Going by the state instead would
            // uncover the video for as long as the player still holds the bar shape. Ads are
            // uncovered as well, their skip button is part of the overlay this hides.
            boolean uncover = !inBarMode() || height <= 0 || width <= videoWidth + 2 * padding;
            if (!uncover) {
                View skipAd = skipAdRef.get();
                if (skipAd == null) {
                    skipAd = findInWindow("modern_miniplayer_skip_ad_button");
                    if (skipAd != null) {
                        skipAdRef = new WeakReference<>(skipAd);
                    }
                }

                uncover = skipAd != null && skipAd.isShown();
            }

            if (uncover) {
                watchPlayer.setClipBounds(slideClipped ? slideClipBounds : null);
                roundVideo(watchPlayer, slideClipped ? slideClipBounds : null, slideVideoCornerRadius);
                return;
            }

            clipBounds.set(padding, padding, padding + videoWidth, height - padding);
            if (ViewDirection.isRightToLeft(watchPlayer)) {
                clipBounds.offset(width - videoWidth - 2 * padding, 0);
            }

            // The corners of the video follow the corners of the glass.
            watchPlayer.setClipBounds(clipBounds);
            roundVideo(watchPlayer, clipBounds, cornerRadius - padding);
            return;
        } else {
            // Type 2 keeps the video as the background of the bar, and YouTube lays it out at
            // the full bar width in 16:9, far taller than the bar. Uncut it hangs over the
            // feed and the navigation bar.
            if (!inBarMode() || height <= 0) {
                watchPlayer.setClipBounds(null);
                // Rounded to the glass while the contents are shown on the sliding player, see updateSlide().
                if (!slideContentShown) {
                    roundVideo(watchPlayer, null, 0);
                }
                return;
            }

            clipBounds.set(0, 0, width, height);
        }

        watchPlayer.setClipBounds(clipBounds);
        roundVideo(watchPlayer, clipBounds, cornerRadius);
    }

    /**
     * Called from {@link MiniplayerPatch}.
     */
    static boolean isGlass() {
        return GLASS;
    }

    /**
     * The room the video of type 1 has in the glass bar while the player slides. It grows as far as the player
     * is dragged towards the bar, as the contents fade in, so the video does not shrink at once when the player
     * becomes the bar.
     */
    private static int slideVideoPadding(int width, int height) {
        final float fadeStartHeight = width * 9 / 16f;
        return GLASS_VIDEO_PADDING > 0 && fadeStartHeight > BAR_HEIGHT
                ? Math.round(GLASS_VIDEO_PADDING * Math.min(1f,
                        Math.max(0f, (fadeStartHeight - height) / (fadeStartHeight - BAR_HEIGHT))))
                : 0;
    }

    /**
     * The room around the video of type 1, only while the player holds the bar shape.
     */
    private static int videoPadding(int height) {
        return GLASS_VIDEO_PADDING > 0 && inBarMode() && height > 4 * GLASS_VIDEO_PADDING
                ? GLASS_VIDEO_PADDING
                : 0;
    }

    private static float glassCornerRadius(float height) {
        return GLASS ? Math.min(GLASS_CORNER_RADIUS, height / 2) : 0;
    }

    private static final ViewOutlineProvider VIDEO_OUTLINE = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(videoOutlineBounds, videoOutlineRadius);
        }
    };

    /**
     * Rounds the corners of the video to the corners of the glass, or puts back the outline the player had.
     *
     * @param clip The part of the player the video is drawn in, or null to put back the outline.
     */
    private static void roundVideo(View watchPlayer, @Nullable Rect clip, float radius) {
        if (!GLASS) return;

        View rounded = roundedPlayerRef.get();
        // YouTube gives the player an outline of its own when it changes state, such as when it is minimized
        // after a slide the video was rounded in. That outline is the one to put back, and the video is
        // rounded again over it.
        if (rounded != null && (rounded.getOutlineProvider() != VIDEO_OUTLINE || !rounded.getClipToOutline())) {
            roundedPlayerRef = new WeakReference<>(null);
            playerOutline = null;
            rounded = null;
        }

        if (clip == null || clip.isEmpty() || radius <= 0) {
            if (rounded != null) {
                rounded.setOutlineProvider(playerOutline);
                rounded.setClipToOutline(playerClipToOutline);
                roundedPlayerRef = new WeakReference<>(null);
                playerOutline = null;
            }
            return;
        }

        if (rounded != watchPlayer) {
            if (rounded != null) {
                // A new watch page brings its own player.
                roundVideo(rounded, null, 0);
            }

            playerOutline = watchPlayer.getOutlineProvider();
            playerClipToOutline = watchPlayer.getClipToOutline();
            roundedPlayerRef = new WeakReference<>(watchPlayer);
            videoOutlineBounds.set(clip);
            videoOutlineRadius = radius;
            watchPlayer.setOutlineProvider(VIDEO_OUTLINE);
            watchPlayer.setClipToOutline(true);
            return;
        }

        if (!videoOutlineBounds.equals(clip) || videoOutlineRadius != radius) {
            videoOutlineBounds.set(clip);
            videoOutlineRadius = radius;
            watchPlayer.invalidateOutline();
        }
    }

    /**
     * A bar across a landscape screen is too wide, so the glass bar is as wide as the capsule of the
     * glass navigation bar and above it, at least {@link #GLASS_LANDSCAPE_MIN_WIDTH} wide.
     * Without the capsule, such as with a navigation rail, it is at most {@link #GLASS_LANDSCAPE_MAX_WIDTH} wide.
     */
    private static void fitLandscapeWidth(@Nullable View playerLayout) {
        View root = playerLayout != null ? playerLayout.getRootView() : null;
        final int screenWidth = root != null ? root.getWidth() : Dim.getMetrics().widthPixels;
        final int screenHeight = root != null ? root.getHeight() : Dim.getMetrics().heightPixels;
        if (screenWidth <= screenHeight) return;

        int width = GLASS_LANDSCAPE_MAX_WIDTH;
        int center = barBounds.centerX();
        if (YouTubeGlassNavigationBar.getCapsuleSpanInWindow(navigationCapsuleSpan)) {
            // The bounds are relative to the layout that holds the player, not to the window.
            int origin = 0;
            if (playerLayout != null) {
                playerLayout.getLocationInWindow(windowLocation);
                origin = windowLocation[0];
            }
            width = Math.max(GLASS_LANDSCAPE_MIN_WIDTH, navigationCapsuleSpan[1] - navigationCapsuleSpan[0]);
            center = (navigationCapsuleSpan[0] + navigationCapsuleSpan[1]) / 2 - origin;
        }

        if (width >= barBounds.width()) return;

        final int left = Math.max(barBounds.left, Math.min(barBounds.right - width, center - width / 2));
        barBounds.left = left;
        barBounds.right = left + width;
    }

    /**
     * Injection point.
     * <p>
     * Called at the start of each frame the progress bar draws. Under the glass bar, the progress bar runs
     * along its bottom edge, and is cut where the rounded corners of the glass begin, so it only covers
     * the straight part of the edge. The clip is only for this draw of the progress bar.
     */
    public static void clipSeekbar(View seekbar, Canvas canvas) {
        if (!GLASS || !inBarMode()) return;

        try {
            View player = watchPlayerRef.get();
            if (player == null || player.getWidth() <= 0 || !player.isAttachedToWindow()) return;

            final float radius = glassCornerRadius(player.getHeight());
            if (radius <= 0) return;

            player.getLocationInWindow(glassPlayerLocation);
            seekbar.getLocationInWindow(seekbarLocation);
            // The straight bottom edge of the glass, in the progress bar.
            final float left = glassPlayerLocation[0] + radius - seekbarLocation[0];
            final float right = glassPlayerLocation[0] + player.getWidth() - radius - seekbarLocation[0];
            canvas.clipRect(left, -seekbar.getHeight(), Math.max(left, right), 2f * seekbar.getHeight());
        } catch (Exception ex) {
            Logger.printException(() -> "clipSeekbar failure", ex);
        }
    }

    private static GlassCapsuleDrawable glassFor(View container) {
        GlassCapsuleDrawable glass = glassRef.get();
        if (glass != null && glassContainerRef.get() == container) return glass;

        glass = new GlassCapsuleDrawable(container, GLASS_HOST, GLASS_OPACITY_SCALE);
        glassRef = new WeakReference<>(glass);
        glassContainerRef = new WeakReference<>(container);
        glassOriginalBackground = null;
        lastGlassBounds.setEmpty();
        lastGlassCornerRadius = Float.NaN;

        // A new glass is made for every new container, and again for the same container once the old
        // glass is garbage collected, so the listener is moved instead of added again. A view that is not
        // attached has a temporary observer, whose listeners are merged into the observer of the window
        // when it's attached, so the listener is also removed from the new observer before it's added.
        ViewTreeObserver observer = container.getViewTreeObserver();
        ViewTreeObserver previousObserver = glassScrollObserverRef.get();
        if (observer != previousObserver) {
            if (previousObserver != null && previousObserver.isAlive()) {
                previousObserver.removeOnScrollChangedListener(glassScrollListener);
            }
            observer.removeOnScrollChangedListener(glassScrollListener);
            observer.addOnScrollChangedListener(glassScrollListener);
            glassScrollObserverRef = new WeakReference<>(observer);
        }

        Logger.printDebug(() -> "Glass miniplayer applied");
        return glass;
    }

    /**
     * Type 1 is drawn as glass while the player holds the bar shape or slides with the video beside the glass,
     * and has the background of the app otherwise. Type 2 gets the glass when its container is moved in
     * front of the player.
     */
    private static void updateGlass() {
        if (!GLASS) return;

        View container = barContainerRef.get();
        if (container == null) return;

        GlassCapsuleDrawable glass = glassFor(container);
        Drawable background = container.getBackground();
        if (getCurrentMiniplayerType() == MINIMAL_BAR) {
            if (inBarMode() || slideClipped) {
                if (background != glass) {
                    glassOriginalBackground = background;
                    container.setBackground(glass);
                }
            } else if (background == glass) {
                container.setBackground(glassOriginalBackground);
                glassOriginalBackground = null;
            }
        }

        if (container.getBackground() == glass) {
            // The theme may have changed, and the glass follows the player while it moves.
            glass.updateStyle();
            if (hasGlassGeometryChanged(container)) {
                container.invalidate();
            }
        } else {
            lastGlassBounds.setEmpty();
            lastGlassCornerRadius = Float.NaN;
        }
    }

    private static boolean hasGlassGeometryChanged(View container) {
        View player = watchPlayer();
        final int left;
        final int top;
        final int width;
        final int height;
        if (player == null || player.getWidth() <= 0 || player.getHeight() <= 0) {
            left = 0;
            top = 0;
            width = container.getWidth();
            height = container.getHeight();
        } else {
            player.getLocationInWindow(glassPlayerLocation);
            container.getLocationInWindow(glassContainerLocation);
            left = glassPlayerLocation[0] - glassContainerLocation[0];
            top = glassPlayerLocation[1] - glassContainerLocation[1];
            width = player.getWidth();
            height = player.getHeight();
        }
        final float cornerRadius = glassCornerRadius(height) * slideCornerFraction();
        if (lastGlassBounds.left == left && lastGlassBounds.top == top
                && lastGlassBounds.width() == width && lastGlassBounds.height() == height
                && Float.compare(lastGlassCornerRadius, cornerRadius) == 0) {
            return false;
        }
        lastGlassBounds.set(left, top, left + width, top + height);
        lastGlassCornerRadius = cornerRadius;
        return true;
    }

    /**
     * The glass is the bar, which is where the player is in the bar container.
     */
    private static final GlassCapsuleDrawable.Host GLASS_HOST = new GlassCapsuleDrawable.Host() {
        @Override
        public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
            return LiquidGlassNavBar.draw(LiquidGlassSettings.MINIPLAYER, drawable, this, canvas, capsule);
        }

        @Override
        public void getCapsule(Rect bounds, RectF capsule) {
            View container = glassContainerRef.get();
            View player = watchPlayer();
            if (container == null || player == null || player.getWidth() <= 0 || player.getHeight() <= 0) {
                capsule.set(bounds);
                return;
            }

            player.getLocationInWindow(glassPlayerLocation);
            container.getLocationInWindow(glassContainerLocation);
            final float left = bounds.left + glassPlayerLocation[0] - glassContainerLocation[0];
            final float top = bounds.top + glassPlayerLocation[1] - glassContainerLocation[1];
            capsule.set(left, top, left + player.getWidth(), top + player.getHeight());
            if (!capsule.intersect(bounds.left, bounds.top, bounds.right, bounds.bottom)) {
                capsule.setEmpty();
            }
        }

        @Nullable
        @Override
        public View getSelectedTabView() {
            return null;
        }

        @Override
        public boolean isOverVideo() {
            return OVER_PLAYER;
        }

        @Override
        public float getCornerRadius(RectF capsule) {
            return glassCornerRadius(capsule.height()) * slideCornerFraction();
        }

        /**
         * The page behind type 1 is blurred, on Android 12 and later like the glass navigation bar.
         * Otherwise, the page is covered by the background of the app, or the sharp page would show through.
         */
        @Override
        public void drawBackdrop(Canvas canvas) {
            View container = glassContainerRef.get();
            if (container == null || getCurrentMiniplayerType() != MINIMAL_BAR) return;

            final int background = ThemeUtils.getAppBackgroundColor();
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || backdropFailed
                    || recordingBackdrop || !canvas.isHardwareAccelerated()) {
                canvas.drawColor(background);
                return;
            }

            recordingBackdrop = true;
            try {
                // The video of the player is drawn over the glass.
                GlassBackdrop.collectViewsBehind(container, watchPlayer(), viewsBehind);
                if (glassBackdrop == null) {
                    glassBackdrop = new GlassBackdrop("GlassMinimalMiniplayer", GLASS_BLUR_RADIUS);
                }
                glassBackdrop.draw(canvas, container, viewsBehind, background, null);
            } catch (Exception ex) {
                backdropFailed = true;
                Logger.printException(() -> "Glass miniplayer backdrop failure", ex);
                canvas.drawColor(background);
            } finally {
                viewsBehind.clear();
                recordingBackdrop = false;
            }
        }
    };

    /**
     * The fill of type 1 without the glass, drawn as the background of the bar container where the player is
     * while it slides. The player is clipped to the video meanwhile, so the fill shows beside the video, under
     * the contents of the bar, as in the bar.
     */
    private static final Drawable SLIDE_FILL = new TranslucentDrawable() {
        @Override
        public void draw(@NonNull Canvas canvas) {
            Drawable fill = barFill;
            View container = barContainerRef.get();
            View player = watchPlayerRef.get();
            if (fill == null || container == null || player == null) return;

            player.getLocationInWindow(glassPlayerLocation);
            container.getLocationInWindow(glassContainerLocation);
            final int left = glassPlayerLocation[0] - glassContainerLocation[0];
            final int top = glassPlayerLocation[1] - glassContainerLocation[1];
            fill.setBounds(left, top, left + player.getWidth(), top + player.getHeight());
            fill.draw(canvas);
        }
    };

    /**
     * Called for every frame of a slide, and whenever the clip of the video is updated.
     * <p>
     * Type 1 holds the video at the start of the bar. While sliding, YouTube paints the player black beside
     * the video whatever the theme is, so the player is clipped to the video, and the glass or the fill of
     * the bar is drawn beside it, where the player is, with the video rounded to the corners of the glass.
     * Once the player stops sliding, {@link #updateVideoClip()} sets the clip of the bar, or removes the clip.
     * <p>
     * Type 2 holds the whole video and draws the bar on it, so the bar is moved in front of the player.
     * <p>
     * Taken from the view and not the bounds, which only say where the slide ends. YouTube
     * moves the player and the video towards there together, so the video stays 16:9.
     */
    private static void updateSlide(View watchPlayer) {
        final int width = watchPlayer.getWidth();
        final int height = watchPlayer.getHeight();
        final boolean sliding = barSlide
                && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED
                && height > 0;

        if (OVER_PLAYER) {
            if (PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED && height > 0) {
                expandedPlayerHeight = height;
            }

            updateSlideContent(watchPlayer, sliding && !FOOTER);
            if (slideContentShown && sliding) {
                // The corners of the video follow the corners of the glass, which round as it fades in.
                clipBounds.set(0, 0, width, height);
                roundVideo(watchPlayer, clipBounds, glassCornerRadius(height) * slideCornerFraction());
            }

            // Type 2 draws the bar on the video, and the player holds a SurfaceView that punches
            // a hole through whatever was drawn before it, so the bar has to come after the player
            // in the watch layout. Elevation is no use, this layout draws its children through
            // its own drawChild and does not order them by it.
            // The bar is also moved in front while the player slides with the contents of the bar.
            // The order is put back when the bar goes away. It also decides who gets a touch first,
            // and a bar left in front swallows the taps that should reach the expanded player.
            // Not from showControls(), which YouTube bypasses when it puts the bar up itself.
            // Called for every bounds change, tick and frame of a slide, and only checks the order once it is set.
            final boolean over = inBarMode() || slideContentShown;
            View barContainer = barContainerRef.get();
            // YouTube can move the player in front of the bar again while the bar is up, which then stays
            // hidden behind the video, also for the next videos. So the order is checked, not only remembered.
            final boolean behindPlayer = over && barDrawsOverPlayer && barContainer != null
                    && barContainer.getParent() instanceof ViewGroup parent
                    && parent.indexOfChild(barContainer) < parent.indexOfChild(watchPlayer);
            if (barDrawsOverPlayer != over || behindPlayer) {
                if (barContainer != null && barContainer.getParent() instanceof ViewGroup parent) {
                    if (over) {
                        if (!barDrawsOverPlayer) {
                            barIndexInParent = parent.indexOfChild(barContainer);

                            originalBarBackground = barContainer.getBackground();
                            // The video is the background, the controls on top of it already dim it.
                            // The glass is drawn over the video instead, and dims it itself.
                            barContainer.setBackground(GLASS ? glassFor(barContainer) : null);
                        }
                        parent.bringChildToFront(barContainer);
                    } else {
                        barContainer.setBackground(originalBarBackground);
                        originalBarBackground = null;

                        final int childCount = parent.getChildCount();
                        if (parent.indexOfChild(barContainer) == childCount - 1) {
                            // Moving everything the bar jumped over back to the front, in order,
                            // leaves the bar itself at the index it started from.
                            for (int i = barIndexInParent; i < childCount - 1; i++) {
                                parent.bringChildToFront(parent.getChildAt(barIndexInParent));
                            }
                        }
                    }
                }

                barDrawsOverPlayer = over;
            }

            updateGlass();
            return;
        }

        if (!GLASS && barFill == null) return;

        final int videoWidth = videoWidthFor(height);
        final boolean besideVideo = sliding && width > videoWidth;

        slideClipped = besideVideo;
        if (besideVideo) {
            final int padding = slideVideoPadding(width, height);
            final int paddedVideoWidth = videoWidthFor(height - 2 * padding);
            if (ViewDirection.isRightToLeft(watchPlayer)) {
                slideClipBounds.set(width - paddedVideoWidth - padding, padding, width - padding, height - padding);
            } else {
                slideClipBounds.set(padding, padding, padding + paddedVideoWidth, height - padding);
            }
            slideVideoCornerRadius = glassCornerRadius(height) - padding;
            watchPlayer.setClipBounds(slideClipBounds);
            roundVideo(watchPlayer, slideClipBounds, slideVideoCornerRadius);
        }

        if (GLASS) {
            updateGlass();
        } else {
            View container = barContainerRef.get();
            if (container != null) {
                Drawable background = container.getBackground();
                if (besideVideo) {
                    if (background != SLIDE_FILL) {
                        glassOriginalBackground = background;
                        container.setBackground(SLIDE_FILL);
                    }
                    // The fill follows the player while it moves.
                    container.invalidate();
                } else if (background == SLIDE_FILL) {
                    container.setBackground(glassOriginalBackground);
                    glassOriginalBackground = null;
                }
            }
        }

        updateSlideContent(watchPlayer, besideVideo);
    }

    /**
     * While the player slides, the contents of the bar are shown on the player, and fade in as far as the
     * player is dragged towards the bar, so they are already there when the player becomes the bar. The bar
     * container spans the whole page meanwhile, so the controls are given the size of the bar and moved to
     * where the player is. YouTube no longer lays out the container once it has faded it out, so the controls
     * are laid out here.
     * <p>
     * Type 1 shows them beside the video, from when the video starts to get narrower than the player.
     * Type 2 shows them on the whole video, from the start of the drag.
     *
     * @param sliding Whether the player slides, with the video beside the bar for type 1.
     */
    private static void updateSlideContent(View watchPlayer, boolean sliding) {
        ViewGroup controls = controlsRef.get();
        View container = barContainerRef.get();
        if (controls == null || container == null) return;

        if (!sliding) {
            if (!slideContentShown) return;

            resetSlideControls(controls);

            // Kept for the bar, which fades the contents in the rest of the way once the player is minimized.
            if (PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED) return;

            slideContentShown = false;
            if (!inBarMode()) {
                showControls(false);
            }
            return;
        }

        ViewGroup.LayoutParams params = controls.getLayoutParams();
        if (params == null) return;

        if (!slideContentShown) {
            slideContentShown = true;
            refreshContents();
            showControls(true);
        }

        final int width = watchPlayer.getWidth();
        final int height = watchPlayer.getHeight();
        final int controlsWidth;
        final int controlsHeight;
        final float fadeStartHeight;
        if (OVER_PLAYER) {
            // The scrim of the contents covers the whole video, as in the bar, and the contents keep the height
            // of the bar in the middle of it.
            controlsWidth = width;
            controlsHeight = Math.max(BAR_HEIGHT, height);
            fadeStartHeight = expandedPlayerHeight > 0 ? expandedPlayerHeight : width * 9 / 16f;
        } else {
            // The text begins where the video ends, as in the bar. The video is drawn with the room it has
            // in the bar, so the text ends up where the bar has it once the player becomes the bar.
            final int textStart = GLASS_VIDEO_PADDING + videoWidthFor(BAR_HEIGHT - 2 * GLASS_VIDEO_PADDING);
            final int padding = slideVideoPadding(width, height);
            final int videoEnd = padding + videoWidthFor(height - 2 * padding);
            controlsWidth = width - Math.max(0, videoEnd - textStart);
            controlsHeight = BAR_HEIGHT;
            fadeStartHeight = width * 9 / 16f;
        }

        // A drag finds the container already over the whole page. When the bar is tapped YouTube lays it out
        // over the page only some frames into the slide, and until then the glass and the contents are cut
        // to the place of the bar, which the player leaves. So the container is laid out over the page here.
        if (container.getParent() instanceof View parent && parent.getWidth() > 0 && parent.getHeight() > 0
                && (container.getLeft() != 0 || container.getTop() != 0
                || container.getWidth() != parent.getWidth() || container.getHeight() != parent.getHeight())) {
            container.measure(View.MeasureSpec.makeMeasureSpec(parent.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(parent.getHeight(), View.MeasureSpec.EXACTLY));
            container.layout(0, 0, parent.getWidth(), parent.getHeight());
        }

        if (!controlsResized) {
            controlsResized = true;
            controlsOriginalWidth = params.width;
            controlsOriginalHeight = params.height;
            controlsOriginalPaddingTop = controls.getPaddingTop();
            controlsOriginalPaddingBottom = controls.getPaddingBottom();
        }
        // Kept for when the container is measured, without asking for a layout on every frame.
        params.width = controlsWidth;
        params.height = controlsHeight;
        final int extraHeight = controlsHeight - BAR_HEIGHT;
        final int paddingTop = controlsOriginalPaddingTop + extraHeight / 2;
        final int paddingBottom = controlsOriginalPaddingBottom + extraHeight - extraHeight / 2;
        if (controls.getPaddingTop() != paddingTop || controls.getPaddingBottom() != paddingBottom) {
            controls.setPadding(controls.getPaddingLeft(), paddingTop, controls.getPaddingRight(), paddingBottom);
        }
        if (controls.getWidth() != controlsWidth || controls.getHeight() != controlsHeight
                || controls.isLayoutRequested()) {
            controls.measure(View.MeasureSpec.makeMeasureSpec(controlsWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(controlsHeight, View.MeasureSpec.EXACTLY));
            controls.layout(controls.getLeft(), controls.getTop(),
                    controls.getLeft() + controlsWidth, controls.getTop() + controlsHeight);
        }

        container.getLocationInWindow(glassContainerLocation);
        watchPlayer.getLocationInWindow(glassPlayerLocation);
        final float playerLeft = glassPlayerLocation[0] - glassContainerLocation[0];
        final float playerTop = glassPlayerLocation[1] - glassContainerLocation[1];

        // The controls end where the player does, and sit in the middle of it.
        controls.setTranslationX(ViewDirection.isRightToLeft(controls)
                ? playerLeft - controls.getLeft()
                : playerLeft + width - controls.getRight());
        controls.setTranslationY(playerTop + (height - controlsHeight) / 2f - controls.getTop());

        slideContentAlpha = fadeStartHeight > BAR_HEIGHT
                ? Math.min(1f, Math.max(0f, (fadeStartHeight - height) / (fadeStartHeight - BAR_HEIGHT)))
                : 1f;
        slideControlsAlpha = Math.max(0f,
                (slideContentAlpha - SLIDE_CONTENTS_FADE_START) / (1f - SLIDE_CONTENTS_FADE_START));
        setSlideAlpha(container, controls);
    }

    /**
     * Type 1 fades in the contents alone, the glass or the fill beside the video is there from the start.
     * Type 2 fades in the whole bar on the video, with the glass or the scrim of the contents that dims it.
     * The buttons and the texts fade in from halfway of the slide, with both types.
     */
    private static void setSlideAlpha(View container, ViewGroup controls) {
        final boolean overVideo = OVER_PLAYER;
        container.setAlpha(overVideo ? slideContentAlpha : 1f);
        // The controls of type 2 are drawn with the alpha of the container as well.
        controls.setAlpha(overVideo && slideContentAlpha > 0f
                ? slideControlsAlpha / slideContentAlpha
                : slideControlsAlpha);
    }

    /**
     * The glass of type 2 rounds its corners as it fades in on the sliding player, which has square corners.
     */
    private static float slideCornerFraction() {
        return slideContentShown && !inBarMode() && OVER_PLAYER
                ? slideContentAlpha
                : 1f;
    }

    /**
     * Gives the controls back the size, the padding and the place the bar lays them out with.
     */
    private static void resetSlideControls(ViewGroup controls) {
        controls.setTranslationX(0f);
        controls.setTranslationY(0f);

        ViewGroup.LayoutParams params = controls.getLayoutParams();
        if (controlsResized && params != null) {
            controlsResized = false;
            params.width = controlsOriginalWidth;
            params.height = controlsOriginalHeight;
            controls.setPadding(controls.getPaddingLeft(), controlsOriginalPaddingTop,
                    controls.getPaddingRight(), controlsOriginalPaddingBottom);
            controls.setLayoutParams(params);
        }
    }

    @Nullable
    private static View watchPlayer() {
        View watchPlayer = watchPlayerRef.get();
        if (watchPlayer != null) return watchPlayer;

        if (controlsRef.get() == null) return null;

        watchPlayer = findInWindow("watch_player");
        if (watchPlayer == null) {
            Logger.printDebug(() -> "Could not find the player view");
            return null;
        }

        watchPlayerRef = new WeakReference<>(watchPlayer);

        watchPlayer.removeOnLayoutChangeListener(watchPlayerLayoutListener);
        watchPlayer.addOnLayoutChangeListener(watchPlayerLayoutListener);

        return watchPlayer;
    }

    private static void showControls(boolean show) {
        ViewGroup controls = controlsRef.get();
        if (controls == null) return;

        controls.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private static void refreshContents() {
        updateText();
        updatePlayPauseIcon(false);
    }

    private static void updateText() {
        String title = VideoInformation.getMiniplayerVideoName();
        if (!title.isEmpty()) {
            videoTitle = title;
        }

        String channel = VideoInformation.getMiniplayerChannelName();
        if (!channel.isEmpty()) {
            channelName = channel;
        }

        TextView titleView = titleRef.get();
        if (titleView != null && !videoTitle.equals(shownTitle)) {
            shownTitle = videoTitle;
            setText(titleView, videoTitle);
        }

        TextView subtitle = subtitleRef.get();
        boolean restored = PlaybackSessionPatch.showRestoredMiniplayer(PlayerType.getCurrent());
        if (subtitle != null && restored != restoreBadgeShown) {
            restoreBadgeShown = restored;
            if (subtitle.getParent() instanceof View bar && HIDE_TITLE) {
                bar.setVisibility(restored ? View.VISIBLE : View.GONE);
            }
            RestoredMiniplayerLabel.setBadge(subtitle, restored);
            updatePlayPauseIcon(false);
        }
        if (setText(subtitle, restored ? RestoredMiniplayerLabel.resumeLabel() : channelName)) {
            subtitle.setVisibility(View.VISIBLE);
        }
    }

    private static boolean setText(TextView view, String text) {
        if (view == null) return false;

        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }

        return true;
    }

    public static void refreshPlaybackButton() {
        if (ENABLED) updatePlayPauseIcon(false);
    }

    /**
     * @param morph Whether the state changed while the bar was up, which is the only time
     *              animating the icon makes sense.
     */
    private static void updatePlayPauseIcon(boolean morph) {
        ImageView playPause = playPauseRef.get();
        if (playPause == null) return;
        PlayerType type = PlayerType.getCurrent();
        boolean forcePlay = PlaybackSessionPatch.showRestoredMiniplayer(type)
                && PlaybackSessionPatch.restoredWatchAwaitingPlayback();
        boolean showPause = playing && !forcePlay;
        if (PlaybackSessionPatch.showMiniplayerPlaybackControls(type)) playPause.setVisibility(View.VISIBLE);
        playPause.setContentDescription(StringRef.str(showPause ? "accessibility_pause" : "accessibility_play"));

        if (morph && !forcePlay) {
            // The app ships the drawable its own player uses to morph between the two icons.
            String name = showPause
                    ? "player_play_pause_vector_transition"
                    : "player_pause_play_vector_transition";

            Drawable drawable = getDrawable(playPause, name + "_delhi", name);
            if (drawable instanceof AnimatedVectorDrawable iconMorph) {
                // A player icon style swaps its own icons instead, and starts that on its first draw.
                if (showPause) {
                    PlayPauseIcons.setPlayToPause(playPause, iconMorph);
                } else {
                    PlayPauseIcons.setPauseToPlay(playPause, iconMorph);
                }
                if (playPause.getDrawable() == iconMorph) {
                    iconMorph.start();
                }

                return;
            }
        }

        if (showPause) {
            setIcon(playPause, PlayPauseIcons.PAUSE,
                    "yt_fill_experimental_pause_vd_theme_24", "yt_fill_pause_vd_theme_24");
        } else {
            setIcon(playPause, PlayPauseIcons.PLAY,
                    "yt_fill_experimental_play_vd_theme_24", "yt_fill_play_arrow_vd_theme_24");
        }
    }

    /**
     * The touch feedback YouTube puts on these buttons is rectangular, which a round button
     * cannot use, so the background is replaced rather than kept.
     */
    private static void styleButton(View button) {
        final boolean overVideo = OVER_PLAYER;

        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        // Beside the video this follows the theme, so a custom app color carries into the bar.
        // On the video it is a translucent scrim instead, which the video shows through.
        // Without text the video is not dimmed, and a light circle is lost on a light video.
        // On the glass it is a translucent shade of the text color, which the glass shows through.
        final int appForeground = ThemeUtils.getAppForegroundColor();
        circle.setColor(overVideo
                ? (HIDE_TITLE ? OVERLAY_DARK_BUTTON_COLOR : OVERLAY_BUTTON_COLOR)
                : GLASS
                ? Utils.withAlpha(appForeground, 28)
                : Utils.adjustColorBrightness(ThemeUtils.getAppBackgroundColor(), 0.9f, 1.25f));

        // 48dp is the touch target, 40dp the button, which also keeps the circles apart.
        Drawable inset = new InsetDrawable(circle, Dim.dp4);
        Drawable ripple = new InsetDrawable(new ShapeDrawable(new OvalShape()), Dim.dp4);

        final int foreground = overVideo
                ? OVERLAY_PRIMARY_COLOR
                : ThemeUtils.getAppForegroundColor();
        RippleDrawable background = new RippleDrawable(
                ColorStateList.valueOf(Utils.withAlpha(foreground, 60)),
                inset,
                ripple);
        // Layers nest their padding, which would inset the mask a second time and draw the
        // ripple smaller than the circle it belongs to.
        background.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);

        // On the video of the glass bar, the circle is drawn over the blurred video, as the player buttons.
        button.setBackground(overVideo && GLASS
                ? GlassPlayerControlsPatch.toGlass(background, GlassPlayerControlsPatch.Surface.MINIPLAYER_BUTTONS)
                : background);
        GlassPlayerControlsPatch.setLiquidGlass(button, false);

        ViewAnimations.applyPressEffect(button);
    }

    private static void setOverlayTextColor(@Nullable TextView view, int color) {
        if (view != null) {
            view.setTextColor(color);
            // The dimming alone is too light for white text on a light video.
            view.setShadowLayer(Dim.dp4, 0, 0, OVERLAY_TEXT_SHADOW_COLOR);
        }
    }

    /**
     * The bar layout tints its icons with the app text color, which is dark in a light theme.
     */
    private static void setIconColor(@Nullable ImageView view) {
        if (view != null) {
            view.setImageTintList(ColorStateList.valueOf(OVERLAY_PRIMARY_COLOR));
        }
    }

    /**
     * The bar layout still points at the thin icon set, so the bold one is used when the app has it.
     * A player icon style other than the app's own replaces both.
     */
    private static void setIcon(ImageView view, String styleBaseName, String boldName, String legacyName) {
        Drawable drawable = PlayerIcons.styledDrawable(styleBaseName);
        if (drawable == null) {
            drawable = getDrawable(view, boldName, legacyName);
        }
        if (drawable != null) {
            view.setImageDrawable(drawable);
        }
    }

    /**
     * From the context of the view it goes on. Some are filled with a YouTube theme attribute,
     * and the extension context has no theme once an app language is set.
     */
    @Nullable
    private static Drawable getDrawable(View view, String name, String fallbackName) {
        int identifier = ResourceUtils.getDrawableIdentifier(name);
        if (identifier == 0) {
            identifier = ResourceUtils.getDrawableIdentifier(fallbackName);
        }

        if (identifier == 0) {
            Logger.printException(() -> "Could not find drawable: " + fallbackName);
            return null;
        }

        return view.getContext().getDrawable(identifier);
    }

    /**
     * Injection point.
     * Records the encoded video size.
     */
    public static List<VideoFormat.FormatInterface> setVideoAspectRatio(String videoId, List<VideoFormat.FormatInterface> adaptiveFormats) {
        if (ShortsPlayerState.isOpen()) {
            Logger.printDebug(() -> "Ignoring shorts video aspect ratio, videoId: " + videoId);
            return adaptiveFormats;
        }

        for (VideoFormat.FormatInterface format : adaptiveFormats) {
            String mimeType = format.patch_getMimeType();
            if (mimeType != null && mimeType.contains("video")) {
                videoFormatWidth = format.patch_getWidth();
                videoFormatHeight = format.patch_getHeight();
            }
        }
        return adaptiveFormats;
    }
}
