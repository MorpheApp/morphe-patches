/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.DEFAULT;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.DISABLED;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR_2;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_1;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_2;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_3;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_4;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.playback.PlaybackSessionPatch;
import app.morphe.extension.youtube.patches.playback.RestoredMiniplayerControls;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings({"unused", "SpellCheckingInspection"})
public final class MiniplayerPatch {

    /**
     * Mini player type. Null fields indicates to use the original un-patched value.
     */
    public enum MiniplayerType {
        /**
         * Disabled. When swiped down the miniplayer is immediately closed.
         */
        DISABLED(false, null),
        /** Unmodified type, and same as un-patched. */
        DEFAULT(null, null),
        MINIMAL(false, null),
        TABLET(true, null),
        MODERN_1(null, 1),
        MODERN_2(null, 2),
        MODERN_3(null, 3),
        /**
         * Works and is functional with 20.03+
         */
        MODERN_4(null, 4),
        /**
         * Half broken miniplayer, and in 20.02 and earlier is declared as type 4.
         */
        MODERN_5(null, 5),
        /**
         * Modern 4, reshaped into the classic minimal bar.
         *
         * @see MinimalMiniplayerPatch
         */
        MINIMAL_BAR(null, 4),
        /**
         * Same bar, but drawn on the video instead of beside it.
         *
         * @see MinimalMiniplayerPatch
         */
        MINIMAL_BAR_2(null, 4);

        /**
         * Legacy tablet hook value.
         */
        @Nullable
        final Boolean legacyTabletOverride;

        /**
         * Modern player type used by YT.
         */
        @Nullable
        final Integer modernPlayerType;

        MiniplayerType(@Nullable Boolean legacyTabletOverride, @Nullable Integer modernPlayerType) {
            this.legacyTabletOverride = legacyTabletOverride;
            this.modernPlayerType = modernPlayerType;
        }

        public boolean isModern() {
            return modernPlayerType != null;
        }
    }

    /**
     * How far ahead (in seconds) to project a fling velocity when choosing the snap target.
     */
    private static final float SIDE_SNAP_PROJECTION_SECONDS = 0.20f;
    private static final int MINIPLAYER_SIZE;
    private static boolean offScreenMiniplayerButtonPressed = false;
    private static int miniplayerOffscreenState = 0;
    private static float sideSnapVelocityX;
    private static float sideSnapVelocityY;

    static {
        // YT appears to use the device screen dip width, plus an unknown fixed horizontal padding size.
        DisplayMetrics displayMetrics = Utils.getContext().getResources().getDisplayMetrics();
        final int deviceDipWidth = (int) (displayMetrics.widthPixels / displayMetrics.density);

        // YT seems to use a minimum height to calculate the minimum miniplayer width based on the video.
        // 170 seems to be the smallest that can be used and using less makes no difference.
        final int WIDTH_DIP_MIN = 170; // Seems to be the smallest that works.
        final int HORIZONTAL_PADDING_DIP = 15; // Estimated padding.
        // Round down to the nearest 5 pixels, to keep any error messages easier to read.
        final int estimatedWidthDipMax = 5 * ((deviceDipWidth - HORIZONTAL_PADDING_DIP) / 5);
        // On some ultra-low-end devices the pixel width and density are the same number,
        // which causes the estimate to always give a value of 1.
        // Fix this by using a fixed size twice the minimum width.
        final int WIDTH_DIP_MAX = estimatedWidthDipMax <= WIDTH_DIP_MIN
                ? 2 * WIDTH_DIP_MIN
                : estimatedWidthDipMax;
        Logger.printDebug(() -> "Screen dip width: " + deviceDipWidth + " maxWidth: " + WIDTH_DIP_MAX);

        int dipWidth = Settings.MINIPLAYER_WIDTH_DIP.get();

        if (dipWidth < WIDTH_DIP_MIN || dipWidth > WIDTH_DIP_MAX) {
            Utils.showSnackbarLong(str("morphe_miniplayer_width_dip_invalid_toast",
                    WIDTH_DIP_MIN, WIDTH_DIP_MAX));

            // Instead of resetting, clamp the size at the bounds.
            dipWidth = Math.max(WIDTH_DIP_MIN, Math.min(dipWidth, WIDTH_DIP_MAX));
            Settings.MINIPLAYER_WIDTH_DIP.save(dipWidth);
        }

        MINIPLAYER_SIZE = dipWidth;
    }

    private static final MiniplayerType CURRENT_TYPE = Settings.MINIPLAYER_TYPE.get();

    public static MiniplayerType getCurrentMiniplayerType() {
        return CURRENT_TYPE;
    }

    /**
     * Cannot turn off double tap with modern 2 or 3 with later targets,
     * as forcing it off breakings tapping the miniplayer.
     */
    private static final boolean DOUBLE_TAP_ACTION_ENABLED = true;

    /**
     * The minimal bar is docked and answers for its own gestures, so everything about dragging
     * the miniplayer is left at its untouched value no matter what the settings still hold.
     */
    private static final boolean MINIMAL_BAR_SELECTED =
            CURRENT_TYPE == MINIMAL_BAR || CURRENT_TYPE == MINIMAL_BAR_2;

    private static final boolean DRAG_AND_DROP_ENABLED = CURRENT_TYPE.isModern()
            && (MINIMAL_BAR_SELECTED || !Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get());

    private static final boolean HIDE_OVERLAY_BUTTONS_ENABLED =
            Settings.MINIPLAYER_HIDE_OVERLAY_BUTTONS.get()
                    && Settings.MINIPLAYER_HIDE_OVERLAY_BUTTONS.isAvailable();

    private static final boolean MINIPLAYER_ROUNDED_CORNERS_ENABLED =
            CURRENT_TYPE.isModern() && !Settings.MINIPLAYER_DISABLE_ROUNDED_CORNERS.get()
                    && !(MINIMAL_BAR_SELECTED && Settings.MINIPLAYER_DOCKED.get());

    private static final boolean MINIPLAYER_HORIZONTAL_DRAG_ENABLED = DRAG_AND_DROP_ENABLED
            && (MINIMAL_BAR_SELECTED || !Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG.get());

    /**
     * Keyed by the content description string name, as resolving the ids here can give 0 for
     * all of them on some installs, and duplicate keys make the map crash the app at launch.
     */
    private static final Map<String, String> MINIMAL_PLAYER_DRAWABLES = Map.of(
            "accessibility_pause", "yt_fill_pause_vd_theme_24",
            "accessibility_play", "yt_fill_play_arrow_vd_theme_24",
            "accessibility_replay", "yt_outline_replay_arrow_vd_theme_24"
    );

    private static final int OPACITY_LEVEL =
            (SeekBarPreference.clampToRange(Settings.MINIPLAYER_OPACITY) * 255) / 100;

    private static final int MODERN_OVERLAY_ACTION_BUTTON_ID =
            ResourceUtils.getIdIdentifier("modern_miniplayer_overlay_action_button");

    /**
     * Everything about dragging the miniplayer around, which a docked bar does not do.
     */
    private static boolean isDraggableMiniplayer() {
        MiniplayerType type = Settings.MINIPLAYER_TYPE.get();

        return type.isModern() && type != MINIMAL_BAR && type != MINIMAL_BAR_2;
    }

    /**
     * Floating types can be dragged and repositioned. Docked bars and disabled/minimal
     * players answer their own gestures and do not use the floating miniplayer controller.
     */
    private static boolean isFloatingMiniplayerType(MiniplayerType type) {
        return type != DISABLED && type != MINIMAL
                && type != MINIMAL_BAR && type != MINIMAL_BAR_2;
    }

    public static void setSideSnapFlingVelocity(float vx, float vy) {
        sideSnapVelocityX = vx;
        sideSnapVelocityY = vy;
    }

    public static void clearSideSnapFlingVelocity() {
        sideSnapVelocityX = 0f;
        sideSnapVelocityY = 0f;
    }

    /**
     * Keeps the dropped vertical position and snaps only to the left or right edge.
     * Called with the fresh corner rect that the stock snap animation is about to use.
     */
    public static void adjustSideSnapTarget(
            Rect target,
            Rect current,
            Rect topLeft,
            Rect topRight,
            Rect bottomLeft,
            Rect bottomRight
    ) {
        final float vx = sideSnapVelocityX;
        final float vy = sideSnapVelocityY;
        clearSideSnapFlingVelocity();

        Logger.printDebug(() -> "SideSnap: enabled=" + Settings.MINIPLAYER_SNAP_TO_SIDES.get()
                + " type=" + Settings.MINIPLAYER_TYPE.get()
                + " dragDisabled=" + Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get()
                + " vx=" + vx + " vy=" + vy
                + " current=" + current + " target=" + target
                + " corners=" + topLeft + "," + topRight + "," + bottomLeft + "," + bottomRight);

        if (!Settings.MINIPLAYER_SNAP_TO_SIDES.get()
                || Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get()) {
            return;
        }

        if (target == null || !isFloatingRectOnScreen(current, topLeft, topRight, bottomLeft, bottomRight)) {
            return;
        }

        int dx = Math.round(vx * SIDE_SNAP_PROJECTION_SECONDS);
        int dy = Math.round(vy * SIDE_SNAP_PROJECTION_SECONDS);

        // The midpoint between the two side positions, not necessarily the physical
        // screen center when insets are asymmetric.
        int sideCenter = (topLeft.right + topRight.left) / 2;
        boolean leftSide = (current.centerX() + dx) < sideCenter;

        Rect anchor = leftSide ? topLeft : topRight;
        Rect bottom = leftSide ? bottomLeft : bottomRight;
        int targetTop = clampVerticalTop(current.top + dy, anchor.top, bottom.top);

        target.set(anchor);
        target.top = targetTop;
        target.bottom = targetTop + anchor.height();
    }

    /**
     * Keeps the active floating miniplayer at its vertical position (and horizontal position on
     * bottom-UI / inset updates) when scroll-driven chrome changes recalculate bounds.
     */
    public static void keepMiniplayerPositionOnResize(
            Rect newRect,
            Rect current,
            Rect topLeft,
            Rect topRight,
            Rect bottomLeft,
            Rect bottomRight,
            boolean preserveHorizontalSide
    ) {
        if (!Settings.MINIPLAYER_DISABLE_AUTO_MOVE_ON_SCROLL.get()
                || CURRENT_TYPE == DISABLED
                || CURRENT_TYPE == MINIMAL
                || MINIMAL_BAR_SELECTED
                // Protects fullscreen, PiP, and transition layout updates from being clamped.
                || PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MINIMIZED) {
            return;
        }
        if (newRect == null || !isFloatingRectOnScreen(current, topLeft, topRight, bottomLeft, bottomRight)) {
            return;
        }

        int width = newRect.width();
        int height = newRect.height();
        // Width changes indicate rotation, split-screen, or resize toggle rather than scrolling.
        if (width <= 0 || height <= 0 || width != current.width()) {
            return;
        }

        int sideCenter = (topLeft.right + topRight.left) / 2;
        boolean leftSide = (preserveHorizontalSide ? current.centerX() : newRect.centerX()) < sideCenter;
        Rect anchor = leftSide ? topLeft : topRight;
        Rect bottom = leftSide ? bottomLeft : bottomRight;

        int minLeft = Math.min(topLeft.left, topRight.left);
        int maxLeft = Math.max(topLeft.left, topRight.left);
        int preservedLeft = preserveHorizontalSide
                ? Math.max(minLeft, Math.min(current.left, maxLeft))
                : newRect.left;
        int preservedTop = clampVerticalTop(current.top, anchor.top, bottom.top);
        newRect.set(preservedLeft, preservedTop, preservedLeft + width, preservedTop + height);
    }

    private static boolean isFloatingRectOnScreen(
            Rect current,
            Rect topLeft,
            Rect topRight,
            Rect bottomLeft,
            Rect bottomRight
    ) {
        if (current == null || topLeft == null || topRight == null
                || bottomLeft == null || bottomRight == null
                || current.width() <= 0 || current.height() <= 0) {
            return false;
        }
        // Docked mode returns the same rect for every corner.
        if (topLeft.equals(topRight) || bottomLeft.equals(bottomRight)) {
            return false;
        }
        int screenWidth = Utils.getContext().getResources().getDisplayMetrics().widthPixels;
        return current.right > 0 && current.left < screenWidth;
    }

    private static int clampVerticalTop(int targetTop, int topCornerTop, int bottomCornerTop) {
        int minTop = Math.min(topCornerTop, bottomCornerTop);
        int maxTop = Math.max(topCornerTop, bottomCornerTop);
        return Math.max(minTop, Math.min(targetTop, maxTop));
    }

    public static final class MiniplayerDragAndDropAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isDraggableMiniplayer();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    /**
     * Side snapping applies only to floating miniplayers. Docked bar types answer their own
     * gestures, and the stock snap method is only called when drag and drop is enabled.
     */
    public static final class MiniplayerSnapToSidesAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isFloatingMiniplayerType(Settings.MINIPLAYER_TYPE.get())
                    && !Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.MINIPLAYER_TYPE,
                    Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP
            );
        }
    }

    /**
     * Auto-move prevention applies only to floating miniplayer types, not disabled or docked bar types.
     */
    public static final class MiniplayerDisableAutoMoveOnScrollAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isFloatingMiniplayerType(Settings.MINIPLAYER_TYPE.get());
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    public static final class MiniplayerHorizontalDragAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isDraggableMiniplayer()
                    && !Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.MINIPLAYER_TYPE,
                    Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP
            );
        }
    }

    /**
     * Horizontal drag playback and horizontal repositioning both need the horizontal drag.
     */
    public static final class MiniplayerHorizontalDragOptionsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isDraggableMiniplayer()
                    && !Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get()
                    && !Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.MINIPLAYER_TYPE,
                    Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP,
                    Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG
            );
        }
    }


    public static final class MiniplayerHideOverlayButtonsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return type == MODERN_4 || type == MODERN_3;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.MINIPLAYER_TYPE,
                    Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP
            );
        }
    }

    public static final class MiniplayerMinimalBarAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return type == MINIMAL_BAR || type == MINIMAL_BAR_2;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    /**
     * The glass look of the minimal bar follows the glass navigation bar.
     */
    public static final class MiniplayerGlassAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return (type == MINIMAL_BAR || type == MINIMAL_BAR_2)
                    && Settings.NAVIGATION_BAR_GLASS.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE, Settings.NAVIGATION_BAR_GLASS);
        }
    }

    public static final class MiniplayerMinimalBar2Availability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.MINIPLAYER_TYPE.get() == MINIMAL_BAR_2;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    public static final class MiniplayerAnyModernAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return type == MODERN_1 || type == MODERN_2 || type == MODERN_3 || type == MODERN_4;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    public static final class MiniplayerOverlayOpacityAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return type == MODERN_1;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    /**
     * Injection point.
     */
    public static boolean disableResumingStartupMiniPlayer() {
        if (PlaybackSessionPatch.isPatchIncluded() && Settings.MINIPLAYER_RESTORE_SESSION.get()) {
            return PlaybackSessionPatch.suppressNativeResume();
        }
        return Settings.MINIPLAYER_DISABLE_RESUMING.get();
    }

    /**
     * Injection point.
     * <p>
     * Enables a handler that immediately closes the miniplayer when the video is minimized,
     * effectively disabling the miniplayer.
     */
    public static boolean getMiniplayerOnCloseHandler(boolean original) {
        return CURRENT_TYPE == DEFAULT
                ? original
                : CURRENT_TYPE == DISABLED;
    }

    /**
     * Injection point.
     */
    public static boolean getLegacyTabletMiniplayerOverride(boolean original) {
        Boolean isTablet = CURRENT_TYPE.legacyTabletOverride;
        return isTablet == null
                ? original
                : isTablet;
    }

    /**
     * Injection point.
     */
    public static boolean getModernMiniplayerOverride(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        final boolean modern = CURRENT_TYPE.isModern();
        if (modern != original) {
            Logger.printVerbose(() -> "getModernMiniplayerOverride: " + modern + " (app: " + original + ")");
        }
        return modern;
    }

    /**
     * Injection point.
     */
    public static int getModernMiniplayerOverrideType(int original) {
        if (CURRENT_TYPE == MINIMAL) {
            // In newer app targets the minimal player can show the wrong icon if modern 4 is allowed.
            // Forcing to modern 1 seems to work.
            return Objects.requireNonNull(MODERN_1.modernPlayerType);
        }

        Integer modernValue = CURRENT_TYPE.modernPlayerType;
        if (modernValue == null) {
            return original;
        }

        if (modernValue != original) {
            Logger.printVerbose(() -> "getModernMiniplayerOverrideType: " + modernValue + " (app: " + original + ")");
        }
        return modernValue;
    }

    /**
     * Injection point.
     */
    public static void adjustMiniplayerOpacity(View view) {
        if (CURRENT_TYPE == MODERN_1) {
            if (view instanceof ImageView imageView) {
                imageView.setImageAlpha(OPACITY_LEVEL);
            } else {
                Logger.printException(() -> "Unknown miniplayer overlay view: " + view);
            }
        }
    }

    /**
     * Injection point.
     */
    public static boolean getModernFeatureFlagsActiveOverride(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        final boolean modern = CURRENT_TYPE.isModern();
        if (modern != original) {
            Logger.printVerbose(() -> "getModernFeatureFlagsActiveOverride: " + modern + " (app: " + original + ")");
        }
        return modern;
    }

    /**
     * Injection point.
     */
    public static boolean getMiniplayerDoubleTapAction(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        return DOUBLE_TAP_ACTION_ENABLED;
    }

    /**
     * Injection point.
     */
    public static boolean getMiniplayerDragAndDrop(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        return DRAG_AND_DROP_ENABLED;
    }

    /**
     * Injection point.
     */
    public static boolean getMiniplayerDragAndDrop(int actionMasked) {
        return !DRAG_AND_DROP_ENABLED && actionMasked == 2;
    }

    /**
     * Injection point.
     */
    public static boolean getRoundedCorners(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        return roundedCornersEnabled();
    }

    /**
     * Injection point.
     */
    public static boolean getRoundedCorners() {
        return !roundedCornersEnabled();
    }

    /**
     * The glass minimal bar rounds the bar and the video itself, to the corners of the glass.
     */
    private static boolean roundedCornersEnabled() {
        return MINIPLAYER_ROUNDED_CORNERS_ENABLED
                && !(MINIMAL_BAR_SELECTED && MinimalMiniplayerPatch.isGlass());
    }

    /**
     * Injection point.
     */
    public static boolean getHorizontalDrag() {
        return !MINIPLAYER_HORIZONTAL_DRAG_ENABLED;
    }

    /**
     * Injection point.
     */
    public static boolean getHorizontalDrag(boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        return MINIPLAYER_HORIZONTAL_DRAG_ENABLED;
    }

    /**
     * Injection point.
     */
    public static boolean pausePlaybackWithHorizontalDrag() {
        return MINIPLAYER_HORIZONTAL_DRAG_ENABLED && !Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG_PLAYBACK.get();
    }

    /**
     * Injection point.
     * Check if the button to show the miniplayer from offscreen is pressed and skip
     * the code to change the miniplayer param offsets to prevent repositioning.
     */
    public static void enableOffScreenMiniplayerButtonPressed(MotionEvent motionEvent) {
        if (!Settings.MINIPLAYER_DISABLE_HORIZONTAL_REPOSITION.get()) {
            return;
        }

        if (miniplayerOffscreenState > 0 &&
                motionEvent.getAction() == MotionEvent.ACTION_UP &&
                motionEvent.getEventTime() - motionEvent.getDownTime() < 200) {
            offScreenMiniplayerButtonPressed = true;

            Utils.runOnMainThreadDelayed(
                    () -> offScreenMiniplayerButtonPressed = false,
                    1000
            );
        }
    }

    /**
     * Injection point.
     * Forcefully set the current params of miniplayer rect to the device offscreen offsets, only when the miniplayer is set
     * offscreen, in order to prevent miniplayer from being shown itself during the user's navigation across the app.
     */
    public static Rect blockOffscreenMiniplayerHorizontalReposition(Rect currentRect, Rect previousRect) {
        if (MINIMAL_BAR_SELECTED || !Settings.MINIPLAYER_DISABLE_HORIZONTAL_REPOSITION.get()) {
            miniplayerOffscreenState = 0;
            return currentRect;
        }

        // Retrieve `displayMetrics` at runtime to ensure correct calculations for foldable devices.
        DisplayMetrics displayMetrics = Utils.getContext().getResources().getDisplayMetrics();
        int screenWidth = displayMetrics.widthPixels;
        int screenHeight = displayMetrics.heightPixels;

        if (!offScreenMiniplayerButtonPressed) {
            int previousRectTop = previousRect.top;
            int previousRectLeft = previousRect.left;
            int originalWidth = currentRect.width();

            if (previousRectLeft != screenWidth || currentRect.left >= screenWidth) {
                // Offscreen params is forcefully set on the right side.
                if (previousRectLeft < 0 && previousRect.right == 0 && currentRect.right > 0) {
                    currentRect.left = -originalWidth;
                    currentRect.right = 0;
                    miniplayerOffscreenState = 1;
                }
            } else {
                // Offscreen params is forcefully set on the left side.
                currentRect.left = screenWidth;
                currentRect.right = screenWidth + originalWidth;
                miniplayerOffscreenState = 2;
            }

            // Offscreen params is forcefully set to preserve the vertical position.
            if (miniplayerOffscreenState > 0 && currentRect.top != previousRectTop) {
                currentRect.top = previousRectTop;
                currentRect.bottom = previousRect.bottom;
            }
        } else {
            if (miniplayerOffscreenState > 0) {
                // Button to show the miniplayer from its offscreen position is pressed.
                // Move the offscreen miniplayer of 5 pixels to the center of screen, in order to allow the
                // miniplayer animator to perform the transition to show it again.
                int originalWidth = currentRect.width();
                final int horizontalJumpPos = Dim.dp(5);

                if (miniplayerOffscreenState == 1) {
                    currentRect.left = horizontalJumpPos;
                    currentRect.right = horizontalJumpPos + originalWidth;
                } else if (miniplayerOffscreenState == 2) {
                    currentRect.left = screenWidth - horizontalJumpPos;
                    currentRect.right = (screenWidth - horizontalJumpPos) + originalWidth;
                }

                miniplayerOffscreenState = 0;
            }
        }

        return currentRect;
    }

    /**
     * Injection point.
     */
    public static boolean getMaximizeAnimation(boolean original) {
        // This must be forced on if horizontal drag is enabled,
        // otherwise the UI has visual glitches when maximizing the miniplayer.
        if (MINIPLAYER_HORIZONTAL_DRAG_ENABLED) {
            return true;
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static boolean getMaximizeAnimation() {
        return MINIPLAYER_HORIZONTAL_DRAG_ENABLED;
    }

    /**
     * Injection point.
     *
     * @return The orientation the list is laid out in.
     */
    public static int getListOrientation(View list) {
        return list.getResources().getConfiguration().orientation;
    }

    /**
     * Injection point.
     * <p>
     * After an orientation change, YouTube detaches and attaches a list again the next time its
     * size changes, and the list is empty for a frame until its items are laid out again.
     * Exiting fullscreen brings the list back with the size and orientation it had before,
     * so nothing has to be rebuilt. Left pending, the list is rebuilt the next time its size
     * changes for other reasons, such as when the player shrinks while scrolling the watch page,
     * or when the home is laid out again after minimizing the player, and the black frame
     * shows then.
     *
     * @param rebuildPending  If the list is rebuilt the next time its size changes.
     * @param sizeOrientation The orientation the current size of the list was laid out in,
     *                        or 0 if not known yet.
     */
    public static boolean getListRebuildPending(View list, boolean rebuildPending, int sizeOrientation) {
        if (rebuildPending && sizeOrientation == getListOrientation(list)) {
            Logger.printDebug(() -> "Skipping rebuild of list with unchanged size and orientation");
            return false;
        }

        return rebuildPending;
    }

    /**
     * Injection point.
     */
    public static int getMiniplayerDefaultSize(int original) {
        if (CURRENT_TYPE.isModern()) {
            return MINIPLAYER_SIZE;
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static boolean allowBoldIcons(boolean original) {
        if (CURRENT_TYPE == MINIMAL) {
            // Minimal player does not have the correct pause/play icon (it's too large).
            // Use the non-bold icons instead.
            return false;
        }

        return original;
    }

    /**
     * Injection point.
     * <p>
     * Fixes the fullscreen button tint when the minimal miniplayer type is selected.
     * The minimal type applies a theme where {@code ytOverlayButtonPrimary} resolves to gray
     * instead of white, making the fullscreen button appear gray.
     */
    public static void fixMinimalMiniplayerFullscreenButtonTint(View view) {
        if (CURRENT_TYPE != MINIMAL) return;

        if (view instanceof ImageView imageView) {
            imageView.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        }
    }

    /**
     * Injection point.
     */
    public static void hideMiniplayerExpandClose(View view) {
        MinimalMiniplayerPatch.setModernOverlayButton(view);
        Utils.hideViewByRemovingFromParentUnderCondition(HIDE_OVERLAY_BUTTONS_ENABLED, view);
    }

    /**
     * Injection point.
     */
    public static void hideMiniplayerActionButton(View view) {
        MinimalMiniplayerPatch.setModernOverlayButton(view);
        if (showRestoredMiniplayerActionButton()) {
            RestoredMiniplayerControls.bind(view);
        }

        if (CURRENT_TYPE == MODERN_4) {
            Utils.hideViewByRemovingFromParentUnderCondition(HIDE_OVERLAY_BUTTONS_ENABLED, view);
        }
    }

    /** Injection point for the freshly inflated floating miniplayer overlay. */
    public static void bindRestoredMiniplayerOverlay(View overlay) {
        if (!showRestoredMiniplayerActionButton()) return;

        try {
            View action = overlay.findViewById(MODERN_OVERLAY_ACTION_BUTTON_ID);
            if (action != null) RestoredMiniplayerControls.bind(action);
        } catch (Exception ex) {
            Logger.printException(() -> "bindRestoredMiniplayerOverlay failure", ex);
        }
    }

    private static boolean showRestoredMiniplayerActionButton() {
        return !MINIMAL_BAR_SELECTED && !(CURRENT_TYPE == MODERN_4 && HIDE_OVERLAY_BUTTONS_ENABLED)
                && PlaybackSessionPatch.isPatchIncluded() && Settings.MINIPLAYER_RESTORE_SESSION.get();
    }

    /**
     * Injection point.
     */
    public static void overrideMiniplayerActionButtonDrawable(ImageView view, int contentDescriptionId) {
        if (!VersionCheckPatch.IS_21_17_OR_GREATER || CURRENT_TYPE != MINIMAL) {
            return;
        }

        try {
            String drawableName = MINIMAL_PLAYER_DRAWABLES.get(
                    view.getResources().getResourceEntryName(contentDescriptionId));
            if (drawableName != null) {
                Drawable drawable = ResourceUtils.getDrawable(drawableName);
                if (drawable != null) {
                    view.setImageDrawable(drawable);
                }
            }
        } catch (Resources.NotFoundException ex) {
            Logger.printDebug(() -> "overrideMiniplayerActionButtonDrawable failure", ex);
        }
    }
}
