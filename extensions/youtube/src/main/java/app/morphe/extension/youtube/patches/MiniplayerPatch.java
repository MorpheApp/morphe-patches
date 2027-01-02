/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.CLASSIC;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.DEFAULT;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.DISABLED;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MINIMAL_BAR_2;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_1;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_2;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_3;
import static app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType.MODERN_4;

import android.app.Activity;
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
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.glass.GlassStyle;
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
        MINIMAL_BAR_2(null, 4),
        /**
         * The whole video with a footer below it, and buttons in the footer or in the corners of the video.
         * Built on Modern 4 as well.
         *
         * @see ClassicMiniplayerLayout
         */
        CLASSIC(null, 4);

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
     * Floating miniplayer controller. Methods are added during patching.
     */
    public interface MiniplayerCornerController {
        /**
         * @return The rect the miniplayer has now.
         */
        Rect patch_getMiniplayerRect();

        /**
         * @return The rect the miniplayer moves to at the end of its animation,
         *         or the rect it has now if it is not moving.
         */
        Rect patch_getMiniplayerDestinationRect();

        /**
         * @param corner Index of the corner: top left, top right, bottom left or bottom right.
         * @return A new rect of the miniplayer at the corner.
         */
        Rect patch_getCornerRect(int corner);
    }

    /**
     * Corners in the order of the enum YouTube uses.
     */
    private static final int CORNER_TOP_LEFT = 0;
    private static final int CORNER_TOP_RIGHT = 1;
    private static final int CORNER_BOTTOM_LEFT = 2;
    private static final int CORNER_BOTTOM_RIGHT = 3;

    /**
     * How far ahead in seconds a fling is projected, to choose the side and height to snap to.
     */
    private static final float FLING_PROJECTION_SECONDS = 0.2f;

    private static final int MINIPLAYER_SIZE;
    private static boolean offScreenMiniplayerButtonPressed = false;
    private static int miniplayerOffscreenState = 0;
    private static float flingVelocityX;
    private static float flingVelocityY;
    /**
     * The corners when the layout or the bottom bar last changed.
     */
    @Nullable
    private static MiniplayerCorners lastCorners;

    /**
     * Size of the area the miniplayer was last laid out in, which the system bars and the navigation bar also change.
     */
    private static int lastAreaWidth;
    private static int lastAreaHeight;
    /**
     * Smallest side of the window when the area last changed. The default width of the miniplayer
     * depends on the smallest side, which a rotation does not change.
     */
    private static int lastWindowSmallestWidthDp;
    /**
     * If the window has a new smallest side since the area last changed.
     */
    private static boolean windowSizeChanged;
    /**
     * The last default width the app calculated. The user can set another width.
     */
    private static int defaultMiniplayerWidth;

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
            CURRENT_TYPE == MINIMAL_BAR || CURRENT_TYPE == MINIMAL_BAR_2 || CURRENT_TYPE == CLASSIC;

    private static final boolean DRAG_AND_DROP_ENABLED = CURRENT_TYPE.isModern()
            && (MINIMAL_BAR_SELECTED || !Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP.get());

    private static final boolean HIDE_OVERLAY_BUTTONS_ENABLED =
            Settings.MINIPLAYER_HIDE_OVERLAY_BUTTONS.get()
                    && Settings.MINIPLAYER_HIDE_OVERLAY_BUTTONS.isAvailable();

    /**
     * 21.29+ has no modern 3 of its own, and shows modern 4 for it.
     */
    private static final boolean RESTORE_MODERN_3_CONTROLS =
            VersionCheckPatch.IS_21_29_OR_GREATER && CURRENT_TYPE == MODERN_3;

    /**
     * The modern 3 of older versions keeps its buttons, and shows them only after a tap.
     */
    private static final boolean HIDE_ACTION_BUTTON = HIDE_OVERLAY_BUTTONS_ENABLED
            && (CURRENT_TYPE == MODERN_4 || RESTORE_MODERN_3_CONTROLS);

    private static final boolean MINIPLAYER_ROUNDED_CORNERS_ENABLED =
            CURRENT_TYPE.isModern() && !Settings.MINIPLAYER_DISABLE_ROUNDED_CORNERS.get()
                    && !(MINIMAL_BAR_SELECTED && Settings.MINIPLAYER_DOCKED.get());

    private static final boolean MINIPLAYER_HORIZONTAL_DRAG_ENABLED = DRAG_AND_DROP_ENABLED
            && (MINIMAL_BAR_SELECTED || !Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG.get());

    private static final boolean SNAP_TO_SIDES_ENABLED = DRAG_AND_DROP_ENABLED
            && !MINIMAL_BAR_SELECTED && Settings.MINIPLAYER_SNAP_TO_SIDES.get();

    private static final boolean DISABLE_MOVING_ON_SCROLL = CURRENT_TYPE.isModern()
            && !MINIMAL_BAR_SELECTED && Settings.MINIPLAYER_DISABLE_AUTO_MOVE_ON_SCROLL.get();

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

        return type.isModern() && type != MINIMAL_BAR && type != MINIMAL_BAR_2 && type != CLASSIC;
    }

    /**
     * The corners of a floating miniplayer and the rect it has now.
     */
    private static final class MiniplayerCorners {
        final Rect current;
        final Rect topLeft;
        final Rect topRight;
        final Rect bottomLeft;
        final Rect bottomRight;

        MiniplayerCorners(MiniplayerCornerController controller) {
            current = controller.patch_getMiniplayerRect();
            topLeft = controller.patch_getCornerRect(CORNER_TOP_LEFT);
            topRight = controller.patch_getCornerRect(CORNER_TOP_RIGHT);
            bottomLeft = controller.patch_getCornerRect(CORNER_BOTTOM_LEFT);
            bottomRight = controller.patch_getCornerRect(CORNER_BOTTOM_RIGHT);
        }

        /**
         * @return If the miniplayer is docked or is not shown. A docked miniplayer
         *         has the same rect at every corner.
         */
        boolean isDockedOrHidden() {
            if (current.isEmpty() || topLeft.equals(topRight) || bottomLeft.equals(bottomRight)) {
                return true;
            }
            final int screenWidth = Utils.getContext().getResources().getDisplayMetrics().widthPixels;
            return current.right <= 0 || current.left >= screenWidth;
        }

        /**
         * The middle between the two sides, which is not the middle of the
         * screen if the insets are not the same on both sides.
         */
        boolean isLeftSide(int centerX) {
            return centerX < (topLeft.right + topRight.left) / 2;
        }

        /**
         * @return The top limited to between the top and bottom corners of the side.
         */
        int clampTop(boolean leftSide, int top) {
            final int topCornerTop = (leftSide ? topLeft : topRight).top;
            final int bottomCornerTop = (leftSide ? bottomLeft : bottomRight).top;
            return Utils.clamp(top, Math.min(topCornerTop, bottomCornerTop), Math.max(topCornerTop, bottomCornerTop));
        }
    }

    /**
     * Injection point.
     * Called when a fling of the miniplayer starts.
     */
    public static void setFlingVelocity(float velocityX, float velocityY) {
        if (SNAP_TO_SIDES_ENABLED) {
            flingVelocityX = velocityX;
            flingVelocityY = velocityY;
        }
    }

    /**
     * Injection point.
     * Called when a fling of the miniplayer ends, which may not snap the miniplayer.
     */
    public static void clearFlingVelocity() {
        flingVelocityX = 0;
        flingVelocityY = 0;
    }

    /**
     * Injection point.
     * Moves the miniplayer to the nearest side at the height it was dropped,
     * instead of to the nearest corner.
     *
     * @param target The rect of the corner the miniplayer is about to move to.
     */
    public static void snapToSide(MiniplayerCornerController controller, Rect target) {
        if (!SNAP_TO_SIDES_ENABLED) return;

        try {
            final float velocityX = flingVelocityX;
            final float velocityY = flingVelocityY;
            clearFlingVelocity();

            MiniplayerCorners corners = new MiniplayerCorners(controller);
            if (corners.isDockedOrHidden()) return;

            Rect current = corners.current;
            final boolean leftSide = corners.isLeftSide(
                    current.centerX() + Math.round(velocityX * FLING_PROJECTION_SECONDS));
            final int top = corners.clampTop(leftSide,
                    current.top + Math.round(velocityY * FLING_PROJECTION_SECONDS));

            target.set(leftSide ? corners.topLeft : corners.topRight);
            target.offsetTo(target.left, top);
        } catch (Exception ex) {
            Logger.printException(() -> "snapToSide failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onDefaultWidthCalculated(int width) {
        defaultMiniplayerWidth = width;
    }

    /**
     * Injection point.
     * Called before the miniplayer is laid out in an area that can have a new size.
     */
    public static void onMiniplayerLayout(int areaWidth, int areaHeight) {
        try {
            windowSizeChanged = false;
            if (lastAreaWidth == areaWidth && lastAreaHeight == areaHeight) return;

            Activity activity = Utils.getActivity();
            if (activity == null) return;
            final int smallestWidthDp = activity.getResources().getConfiguration().smallestScreenWidthDp;
            windowSizeChanged = lastWindowSmallestWidthDp != smallestWidthDp;

            final int previousWidth = lastAreaWidth;
            final int previousHeight = lastAreaHeight;
            final boolean changed = windowSizeChanged;
            Logger.printDebug(() -> "Miniplayer area changed from: " + previousWidth + "x" + previousHeight
                    + " to: " + areaWidth + "x" + areaHeight + " smallest side of the window: "
                    + smallestWidthDp + "dp changed: " + changed + " default width: " + defaultMiniplayerWidth);

            lastAreaWidth = areaWidth;
            lastAreaHeight = areaHeight;
            lastWindowSmallestWidthDp = smallestWidthDp;
        } catch (Exception ex) {
            Logger.printException(() -> "onMiniplayerLayout failure", ex);
        }
    }

    /**
     * Injection point.
     * The app calculates the default width again only if the miniplayer does not fit in the area.
     */
    public static int getMiniplayerWidthToFit(int width) {
        if (windowSizeChanged && width == defaultMiniplayerWidth) {
            Logger.printDebug(() -> "Calculating the default miniplayer width again: " + width);
            return Integer.MAX_VALUE;
        }

        return width;
    }

    /**
     * Injection point.
     * Keeps the miniplayer at its height when the layout changes, such as when scrolling.
     *
     * @param bounds The new rect of the miniplayer.
     */
    public static void keepPositionOnLayout(MiniplayerCornerController controller, Rect bounds) {
        if (!DISABLE_MOVING_ON_SCROLL) return;

        try {
            keepPosition(controller, bounds, false);
        } catch (Exception ex) {
            Logger.printException(() -> "keepPositionOnLayout failure", ex);
        }
    }

    /**
     * Injection point.
     * Keeps the miniplayer at its position when the bottom bar changes, such as when scrolling.
     *
     * @param target The rect the miniplayer is about to move to.
     */
    public static void keepPositionOnBottomBarChange(MiniplayerCornerController controller, Rect target) {
        if (!DISABLE_MOVING_ON_SCROLL) return;

        try {
            keepPosition(controller, target, true);
        } catch (Exception ex) {
            Logger.printException(() -> "keepPositionOnBottomBarChange failure", ex);
        }
    }

    private static void keepPosition(MiniplayerCornerController controller, Rect bounds,
                                     boolean keepHorizontalPosition) {
        // Kept also during the transitions, which place the miniplayer at its corner.
        MiniplayerCorners corners = new MiniplayerCorners(controller);
        MiniplayerCorners previousCorners = lastCorners;
        lastCorners = corners;

        // Fullscreen, picture in picture and the transitions also change the layout.
        if (PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MINIMIZED) return;
        if (corners.isDockedOrHidden()) return;

        final int width = bounds.width();
        // A different width is a rotation, a split screen or a size change, and not a scroll.
        if (width != corners.current.width()) return;

        // Where the miniplayer is going, and not where the animation started by the previous
        // change of the bottom bar has moved it so far, which also overshoots the corner.
        // A miniplayer moved above the keyboard is where it was before, as the corners of the
        // previous change do not know about the keyboard.
        Rect destination = MinimalMiniplayerPatch.getRestingBounds(
                controller.patch_getMiniplayerDestinationRect());
        final int left = keepHorizontalPosition
                ? Utils.clamp(destination.left,
                        Math.min(corners.topLeft.left, corners.topRight.left),
                        Math.max(corners.topLeft.left, corners.topRight.left))
                : bounds.left;
        final boolean leftSide = corners.isLeftSide(
                keepHorizontalPosition ? destination.centerX() : bounds.centerX());
        // A miniplayer at the bottom corner stays at the bottom corner when the navigation bar
        // hides or shows, as it does without this setting.
        final boolean atBottomCorner = previousCorners != null
                && destination.top == (leftSide ? previousCorners.bottomLeft : previousCorners.bottomRight).top;
        final int top = atBottomCorner
                ? (leftSide ? corners.bottomLeft : corners.bottomRight).top
                : corners.clampTop(leftSide, destination.top);

        bounds.offsetTo(left, top);
    }

    public static final class MiniPlayerDisableResumingAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !PlaybackSessionPatch.isPatchIncluded() || !Settings.MINIPLAYER_RESTORE_SESSION.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_RESTORE_SESSION);
        }
    }

    /**
     * The miniplayer can be moved around and is not docked.
     */
    public static final class MiniplayerMovableAvailability implements Setting.Availability {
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
     * The miniplayer can be dragged.
     */
    public static final class MiniplayerDragAndDropEnabledAvailability implements Setting.Availability {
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
     * Horizontal drag playback needs the horizontal drag.
     */
    public static final class MiniplayerHorizontalDragPlaybackAvailability implements Setting.Availability {
        private static final Setting.Availability MODERN = new MiniplayerHorizontalDragOptionsAvailability();

        @Override
        public boolean isAvailable() {
            // The default miniplayer can also be dragged off screen.
            return Settings.MINIPLAYER_TYPE.get() == DEFAULT || MODERN.isAvailable();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return MODERN.getParentSettings();
        }
    }

    /**
     * Horizontal repositioning needs the horizontal drag.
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

    /**
     * One of the given miniplayer types is used.
     */
    private abstract static class MiniplayerTypeAvailability implements Setting.Availability {
        private final Set<MiniplayerType> types;

        MiniplayerTypeAvailability(MiniplayerType... types) {
            this.types = Set.of(types);
        }

        @Override
        public boolean isAvailable() {
            return types.contains(Settings.MINIPLAYER_TYPE.get());
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE);
        }
    }

    public static final class MiniplayerHideOverlayButtonsAvailability extends MiniplayerTypeAvailability {
        public MiniplayerHideOverlayButtonsAvailability() {
            super(MODERN_3, MODERN_4);
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.MINIPLAYER_TYPE,
                    Settings.MINIPLAYER_DISABLE_DRAG_AND_DROP
            );
        }
    }

    public static final class MiniplayerMinimalBarAvailability extends MiniplayerTypeAvailability {
        public MiniplayerMinimalBarAvailability() {
            super(MINIMAL_BAR, MINIMAL_BAR_2, CLASSIC);
        }
    }

    /**
     * The glass look of the minimal bar follows the glass navigation bar. A bar with a footer has no glass.
     */
    public static final class MiniplayerGlassAvailability extends MiniplayerTypeAvailability {
        private static final Setting.Availability FOOTER = new MiniplayerFooterAvailability();

        public MiniplayerGlassAvailability() {
            super(MINIMAL_BAR, MINIMAL_BAR_2);
        }

        @Override
        public boolean isAvailable() {
            return super.isAvailable() && !FOOTER.isAvailable()
                    && GlassStyle.isShown(Settings.NAVIGATION_BAR_GLASS);
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.GLASS_STYLE, Settings.MINIPLAYER_TYPE, Settings.MINIPLAYER_FOOTER,
                    Settings.NAVIGATION_BAR_GLASS);
        }
    }

    public static final class MiniplayerClassicAvailability extends MiniplayerTypeAvailability {
        public MiniplayerClassicAvailability() {
            super(CLASSIC);
        }
    }

    /**
     * The miniplayer has a footer below the video.
     */
    public static final class MiniplayerFooterAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            MiniplayerType type = Settings.MINIPLAYER_TYPE.get();
            return type == CLASSIC || (type == MINIMAL_BAR_2 && Settings.MINIPLAYER_FOOTER.get());
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_TYPE, Settings.MINIPLAYER_FOOTER);
        }
    }

    public static final class MiniplayerMinimalBar2Availability extends MiniplayerTypeAvailability {
        public MiniplayerMinimalBar2Availability() {
            super(MINIMAL_BAR_2);
        }
    }

    public static final class MiniplayerAnyModernAvailability extends MiniplayerTypeAvailability {
        public MiniplayerAnyModernAvailability() {
            super(MODERN_1, MODERN_2, MODERN_3, MODERN_4);
        }
    }

    public static final class MiniplayerOverlayOpacityAvailability extends MiniplayerTypeAvailability {
        public MiniplayerOverlayOpacityAvailability() {
            super(MODERN_1);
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

    private static boolean getModernOverride(String name, boolean original) {
        if (CURRENT_TYPE == DEFAULT) {
            return original;
        }

        final boolean modern = CURRENT_TYPE.isModern();
        if (modern != original) {
            Logger.printVerbose(() -> name + ": " + modern + " (app: " + original + ")");
        }
        return modern;
    }

    /**
     * Injection point.
     */
    public static boolean getModernMiniplayerOverride(boolean original) {
        return getModernOverride("getModernMiniplayerOverride", original);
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
        return getModernOverride("getModernFeatureFlagsActiveOverride", original);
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
        // The default miniplayer can also be dragged off screen.
        return (CURRENT_TYPE == DEFAULT || MINIPLAYER_HORIZONTAL_DRAG_ENABLED)
                && !Settings.MINIPLAYER_DISABLE_HORIZONTAL_DRAG_PLAYBACK.get();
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
     * changes for other reasons, and the black frame shows then. This happens when the player
     * shrinks while scrolling the watch page, or when the home is laid out again after
     * minimizing the player.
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
        GlassPlayerControlsPatch.setLiquidGlass(view, true);
    }

    /**
     * Injection point.
     */
    public static void hideMiniplayerActionButton(View view) {
        MinimalMiniplayerPatch.setModernOverlayButton(view);
        GlassPlayerControlsPatch.setLiquidGlass(view, true);
        if (showRestoredMiniplayerActionButton()) {
            RestoredMiniplayerControls.bind(view);
        }

        Utils.hideViewByRemovingFromParentUnderCondition(HIDE_ACTION_BUTTON, view);
        if (RESTORE_MODERN_3_CONTROLS && !HIDE_ACTION_BUTTON) {
            try {
                Modern3MiniplayerControls.bind(view);
            } catch (Exception ex) {
                Logger.printException(() -> "hideMiniplayerActionButton failure", ex);
            }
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
        return !MINIMAL_BAR_SELECTED && !HIDE_ACTION_BUTTON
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
