/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.support.v7.widget.RecyclerView;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.facebook.litho.ComponentHost;
import com.facebook.litho.TextContent;
import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.innertube.PlaylistEdit;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.youtube.patches.queue.NativePlaylistQueuePatch;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistItemsRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;

/**
 * Feed video actions.
 * <p>
 * Feed videos are drawn by Litho, so a video has no view of its own. The root
 * {@link ComponentHost} of a full width video is recognized by its shape:
 * a 16:9 thumbnail at the top, and the menu button below it at the end side
 * (on the right, or on the left in right to left languages).
 * <ul>
 *   <li>Tap and hold anywhere on the video: clicks the menu button of the video.</li>
 *   <li>Native queue button: taps add last, holds play next; its setting can swap those actions.</li>
 *   <li>Watch later button: drawn over the thumbnail, with a check mark if the video is
 *       in Watch later. Tapping it saves the video to Watch later or removes it, and tapping and holding
 *       it opens the Save to playlist panel. All run the command of the app directly, so they do not
 *       depend on the menu of the video.</li>
 * </ul>
 * The content description of the menu button is localized and contains the title of its
 * video. The texts of the video are removed from it, and the remaining pattern is learned
 * the first time the menu of a video is opened. Until then, only videos with a duration or
 * a live badge are used, because posts with an image have the same shape.
 */
@SuppressWarnings("unused")
public final class FeedVideoActionsPatch {

    /** Playlist pages use the playlist id with this prefix as browse id. */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";
    /** Tag of the root view of a fragment, set by the AndroidX fragment library. */
    private static final int FRAGMENT_VIEW_TAG = ResourceUtils.getIdIdentifier("fragment_container_view_tag");

    private static final boolean LONG_PRESS_MENU = isPatchIncluded() && Settings.FEED_LONG_PRESS_MENU.get();
    private static final boolean WATCH_LATER_BUTTON = isPatchIncluded() && Settings.FEED_WATCH_LATER_BUTTON.get();
    /** Also used by FeedVideoCardsPatch, which checks the cards only if a feature needs them. */
    public static final boolean QUEUE_BUTTON_ENABLED = Settings.NATIVE_QUEUE_THUMBNAIL_BUTTON.get()
            && AddToQueuePatch.isPatchIncluded() && NativePlaylistQueuePatch.isPatchIncluded();
    private static final boolean CARD_ACTIONS_ENABLED = LONG_PRESS_MENU || WATCH_LATER_BUTTON || QUEUE_BUTTON_ENABLED;
    private static final boolean ENABLED = CARD_ACTIONS_ENABLED || FeedThumbnailScrubPatch.ENABLED;

    private static boolean isQueueButtonEnabled() {
        return QUEUE_BUTTON_ENABLED && AddToQueuePatch.isNativeQueueEnabled();
    }

    private static final boolean USE_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !SpoofAppVersionPatch.isSpoofingToLessThan("20.31.00");

    /**
     * A video must be as wide as a video of a grid of up to three columns, such as the feed in landscape.
     * Shelves are not changed.
     */
    private static final float MIN_WIDTH_OF_SCREEN = 0.3f;
    private static final float THUMBNAIL_RATIO = 9f / 16f;
    private static final int MIN_WIDTH_DP = 240;
    /** Minimum height of the video details below the thumbnail. */
    private static final int MIN_DETAILS_HEIGHT_DP = 40;
    /** Allowed overlap of the video details and the thumbnail. */
    private static final int THUMBNAIL_OVERLAP_DP = 8;
    private static final int MENU_BUTTON_MIN_DP = 20;
    /** The cards of a shelf that scrolls horizontally, such as the news shelf, have a menu button of 18 dp. */
    private static final int SHELF_MENU_BUTTON_MIN_DP = 16;
    private static final int MENU_BUTTON_MAX_DP = 72;
    /**
     * The menu button is in the end part of the video: the right part, or the left part
     * in right to left languages, where the channel avatar is in the right part.
     */
    private static final float MENU_BUTTON_MIN_CENTER_X = 0.8f;

    private static final int BADGE_SIZE_DP = 34;
    private static final int BADGE_ICON_DP = 20;
    private static final int BADGE_MARGIN_DP = 10;
    /** Same as the duration badge of the thumbnail, so their right edges line up. */
    public static final int BADGE_RIGHT_MARGIN_DP = 8;
    private static final int BADGE_TOUCH_SLOP_DP = 8;
    /** Width of the mute and captions buttons of the inline player, at the top right of the thumbnail. */
    private static final int INLINE_PLAYER_BUTTON_DP = 40;
    private static final int BADGE_COLOR = 0xA6000000;
    private static final int BADGE_ALPHA = 0xB3;
    private static final int BADGE_PRESSED_ALPHA = 0xFF;
    private static final int BADGE_ICON_COLOR = 0xFFFFFFFF;

    /** Space between the duration badge and the bottom of the thumbnail. */
    private static final int DURATION_BOTTOM_MARGIN_DP = 8;
    /** The menu button of a video is at most this far below the thumbnail. */
    private static final int MAX_MENU_BUTTON_BELOW_THUMBNAIL_DP = 64;

    /** Movement of the video on the screen that cancels a long press. */
    private static final int HOST_MOVE_TOLERANCE_DP = 2;

    /** Video texts shorter than this are not removed from the menu button description. */
    private static final int MIN_VIDEO_TEXT_LENGTH = 3;
    /** Separates the language from the learned pattern, which has only letters and spaces. */
    private static final char LANGUAGE_SEPARATOR = '|';
    /** Length of the fixed start or end a description must share with the learned one. */
    private static final int MIN_SHARED_LENGTH = 6;

    /** Duration of a video, such as 4:05 or 1:02:33. */
    private static final Pattern DURATION_PATTERN = Pattern.compile("^\\d{1,2}([:.]\\d{2}){1,2}$");
    /** A short badge in capital letters, such as the live badge. */
    private static final Pattern BADGE_PATTERN = Pattern.compile("^\\p{Lu}{2,12}$");
    private static final Pattern NOT_LETTERS_PATTERN = Pattern.compile("[^\\p{L}]+");
    private static final Pattern LETTERS_PATTERN = Pattern.compile("\\p{L}{2,}");

    /**
     * The videos saved from this device are known right away, so
     * the playlist is only loaded again for the changes from other devices.
     */
    private static final long SAVED_VIDEOS_REFRESH_INTERVAL_MS = 30 * 60 * 1000;

    private static final StringRef VIDEO_ID_NOT_FOUND = StringRef.sfc("morphe_queue_manager_check_failed_video_id");

    private static final int GESTURE_NONE = 0;
    /** Waiting for a long press, a thumbnail scrub, or both, as told by longPressPending and scrubState. */
    private static final int GESTURE_PENDING = 1;
    private static final int GESTURE_BADGE = 2;
    private static final int GESTURE_CONSUMED = 3;
    private static final int GESTURE_SCRUBBING = 4;

    private static final int SCRUB_NONE = 0;
    private static final int SCRUB_PENDING = 1;
    private static final int SCRUB_ARMED = 2;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /** Root hosts that currently show a video. Used only on the main thread. */
    private static final Map<ComponentHost, VideoCard> cards = new WeakHashMap<>();

    private static WeakReference<ComponentHost> gestureHostRef = new WeakReference<>(null);
    private static WeakReference<ViewParent> disallowInterceptParentRef = new WeakReference<>(null);
    private static int gestureMode = GESTURE_NONE;
    private static boolean longPressPending;
    private static int scrubState = SCRUB_NONE;
    @Nullable
    private static ThumbnailButtonContainer.ThumbnailButton gestureButton;
    private static float downX, downY;
    private static float lastX, lastY;
    private static float downRawX, downRawY;
    /** Position of the video on the screen when touched, to notice that the feed has moved. */
    private static final int[] downLocation = new int[2];
    private static final int[] currentLocation = new int[2];

    /** Longer than a normal long press, so resting a finger before scrolling does not open it. */
    private static final long LONG_PRESS_TIMEOUT_MS = ViewConfiguration.getLongPressTimeout() * 5L / 4;
    private static boolean dispatchingCancel;

    private static final Runnable longPressRunnable = FeedVideoActionsPatch::onLongPressTimeout;
    private static final Runnable scrubArmRunnable = FeedVideoActionsPatch::onScrubArmTimeout;
    /** Shorter than a normal long press, but longer than any tap. */
    private static final long BADGE_LONG_PRESS_TIMEOUT_MS = 300;
    private static final Runnable badgeLongPressRunnable = FeedVideoActionsPatch::onBadgeLongPressTimeout;

    /** Sender of the last menu, which is learned once the menu really opens for a video. */
    private static WeakReference<View> lastSenderRef = new WeakReference<>(null);

    @Nullable
    private static Drawable clockIcon;
    @Nullable
    private static Drawable checkIcon;
    @Nullable
    private static Drawable queueIcon;

    /**
     * The videos of the Watch later playlist, with the id of their entry in the playlist if it's known.
     */
    private static final Map<String, String> savedVideos = new ConcurrentHashMap<>();
    /** Used only on the main thread. */
    private static long savedVideosFetchTime;
    /** Used only on the main thread. */
    private static boolean savedVideosFetching;
    /**
     * Headers of the account that the saved videos were loaded for. Used only on the main thread.
     */
    @Nullable
    private static Map<String, String> savedVideosRequestHeader;
    /**
     * Number of changes of the saved videos, to not replace a change with an older list of the videos.
     */
    private static final AtomicInteger savedVideosChanges = new AtomicInteger();
    /** If the saved videos of the account are loaded. Used only on the main thread. */
    private static boolean savedVideosLoaded;
    /**
     * Videos of the feed cards with a save button, whose saved state is set when the saved videos are loaded,
     * with the key of their entity. Used only on the main thread.
     */
    private static final Map<String, String> pendingSaveButtons = new HashMap<>();
    /**
     * Videos whose saved state is set on the save button of their feed cards. The app keeps the state for the
     * app session, and changes it itself when the video is saved or removed. Used only on the main thread.
     */
    private static final Set<String> saveButtonVideos = new HashSet<>();

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * The page of the view, and not the page that was opened last, decides it,
     * as the related videos below the player are shown on top of the page they were opened from.
     */
    private static boolean isOnPlaylistPage(View view) {
        for (View current = view; current != null;
             current = current.getParent() instanceof View parent ? parent : null) {
            if (current.getTag(FRAGMENT_VIEW_TAG) instanceof NavigationBar.BrowsePage page) {
                String browseId = page.patch_getBrowseId();
                return browseId != null && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX);
            }
        }
        return false;
    }

    private static final class VideoCard {
        WeakReference<View> menuButtonRef = new WeakReference<>(null);
        final ThumbnailButtonContainer buttons = new ThumbnailButtonContainer();
        /** Top of the thumbnail in the host, or -1 if it is not known. */
        int thumbnailTop = -1;
        /**
         * Space between the end of the button and the edge of the host, without the margin of the button,
         * such as of the cards of the "Feed card layout" patch, whose thumbnail is inside the card.
         */
        int thumbnailInset;

        @Nullable
        View getMenuButton() {
            View menuButton = menuButtonRef.get();
            return menuButton != null && menuButton.isAttachedToWindow() ? menuButton : null;
        }
    }

    /** Owns the thumbnail overlay and places its buttons in local coordinates. */
    private static final class ThumbnailButtonContainer extends Drawable
            implements Drawable.Callback, View.OnAttachStateChangeListener {
        final ThumbnailButton watchLater = new ThumbnailButton(false);
        final ThumbnailButton queueButton = new ThumbnailButton(true);
        final ThumbnailButton[] children = {watchLater, queueButton};
        WeakReference<ComponentHost> hostRef = new WeakReference<>(null);
        @Nullable
        String videoId;
        boolean added;
        WeakReference<View> ownerRef = new WeakReference<>(null);
        final int[] hostLocation = new int[2];
        final int[] ownerLocation = new int[2];
        /**
         * Offset of the buttons while the card plays inline, where the mute and captions buttons of the inline
         * player are at the top right: the top left corner, or at the left of the buttons of the player
         * if the like counts are at the top left.
         */
        int inlineOffsetX;
        int inlineOffsetY;

        ThumbnailButtonContainer() {
            watchLater.setCallback(this);
            queueButton.setCallback(this);
        }

        void place(ComponentHost host, @Nullable View side, int thumbnailTop, int thumbnailInset) {
            if (isOnPlaylistPage(host)) {
                remove();
                return;
            }
            final int size = dp(host, BADGE_SIZE_DP);
            int top = thumbnailTop + dp(host, BADGE_MARGIN_DP);
            int right = host.getWidth() - thumbnailInset - dp(host, BADGE_RIGHT_MARGIN_DP);
            View owner = side == null ? host : side;
            if (side != null) {
                // The image, including its overlay, moves with the native swipe-to-remove row.
                top = dp(host, BADGE_MARGIN_DP);
                right = side.getWidth() - dp(host, BADGE_RIGHT_MARGIN_DP);
            }
            final boolean showWatchLater = watchLater.isShown();
            int visibleButtonCount = 0;
            for (ThumbnailButton button : children) {
                if (button.isShown()) {
                    visibleButtonCount++;
                }
            }
            if (visibleButtonCount == 0) {
                remove();
                return;
            }
            final int gap = dp(host, BADGE_MARGIN_DP);
            final int buttonSpan = visibleButtonCount * size + (visibleButtonCount - 1) * gap;
            final int thumbnailHeight = side == null
                    ? Math.round(host.getWidth() * THUMBNAIL_RATIO) : side.getHeight();
            final boolean horizontal = visibleButtonCount > 1
                    && thumbnailHeight < buttonSpan + 2 * dp(host, BADGE_MARGIN_DP);
            final int width = horizontal ? buttonSpan : size;
            final int height = horizontal ? size : buttonSpan;
            if (ownerRef.get() != owner) {
                remove();
                ownerRef = new WeakReference<>(owner);
                owner.addOnAttachStateChangeListener(this);
            }
            setBounds(right - width, top, right, top + height);
            if (FeedEngagementCountsPatch.isAtTopLeft(host)) {
                inlineOffsetX = -dp(host, INLINE_PLAYER_BUTTON_DP) - gap;
                inlineOffsetY = 0;
            } else {
                final int left = (side == null ? thumbnailInset : 0) + dp(host, BADGE_RIGHT_MARGIN_DP);
                inlineOffsetX = left - (right - width);
                inlineOffsetY = 0;
            }
            watchLater.setBounds(0, 0, size, size);
            final int queueLeft = showWatchLater && horizontal ? size + gap : 0;
            final int queueTop = showWatchLater && !horizontal ? size + gap : 0;
            queueButton.setBounds(queueLeft, queueTop, queueLeft + size, queueTop + size);
            hostRef = new WeakReference<>(host);
            if (!added) {
                owner.getOverlay().add(this);
                added = true;
            }
        }

        void remove() {
            View owner = ownerRef.get();
            if (owner != null) {
                owner.getOverlay().remove(this);
                owner.removeOnAttachStateChangeListener(this);
            }
            added = false;
            ownerRef.clear();
            watchLater.setPressed(false);
            queueButton.setPressed(false);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            view.getOverlay().remove(this);
            added = false;
            watchLater.setPressed(false);
            queueButton.setPressed(false);
            if (gestureHostRef.get() == hostRef.get()) {
                resetGesture();
            }
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            try {
                ComponentHost host = hostRef.get();
                // A pooled image must not carry a button belonging to its previous card.
                for (View current = view; current != null;
                     current = current.getParent() instanceof View parent ? parent : null) {
                    if (current == host) {
                        FeedVideoCardsPatch.requestUpdate(host);
                        return;
                    }
                }
                remove();
            } catch (Exception ex) {
                Logger.printException(() -> "onViewAttachedToWindow failure", ex);
            }
        }

        @Nullable
        ThumbnailButton hitButton(ComponentHost host, float x, float y) {
            View owner = ownerRef.get();
            if (!added || owner == null || !owner.isShown() || FeedVideoCardsPatch.isPlaylistCard(host)) {
                return null;
            }
            if (owner != host) {
                host.getLocationOnScreen(hostLocation);
                owner.getLocationOnScreen(ownerLocation);
                x += hostLocation[0] - ownerLocation[0];
                y += hostLocation[1] - ownerLocation[1];
            }
            Rect bounds = getBounds();
            final boolean inline = FeedVideoCardsPatch.isCardPlayingInline(host);
            x -= bounds.left + (inline ? inlineOffsetX : 0);
            y -= bounds.top + (inline ? inlineOffsetY : 0);
            final int slop = dp(host, BADGE_TOUCH_SLOP_DP);
            for (ThumbnailButton button : children) {
                Rect buttonBounds = button.getBounds();
                if (button.isShown() && x >= buttonBounds.left - slop && x <= buttonBounds.right + slop
                        && y >= buttonBounds.top - slop && y <= buttonBounds.bottom + slop) {
                    return button;
                }
            }
            return null;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (GlassThumbnailBadgesPatch.isDrawingCopy()) {
                return;
            }
            ComponentHost host = hostRef.get();
            if (host != null && FeedVideoCardsPatch.isPlaylistCard(host)) {
                // The card is a playlist or a mix.
                return;
            }
            Rect bounds = getBounds();
            // The inline player is below the list and shows through the thumbnail, so the buttons stay
            // over it, away from its mute button.
            final boolean inline = host != null && FeedVideoCardsPatch.isCardPlayingInline(host);
            final int saveCount = canvas.save();
            final int originX = bounds.left + (inline ? inlineOffsetX : 0);
            final int originY = bounds.top + (inline ? inlineOffsetY : 0);
            canvas.translate(originX, originY);
            View owner = ownerRef.get();
            if (watchLater.isShown()) {
                watchLater.draw(canvas, owner, originX, originY);
            }
            if (queueButton.isShown()) {
                queueButton.draw(canvas, owner, originX, originY);
            }
            canvas.restoreToCount(saveCount);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }

        /**
         * Round dark button with an icon of the app, like on the desktop site: the queue icon,
         * or the clock icon of Watch later, which is a check mark if the video is in Watch later.
         */
        private final class ThumbnailButton extends Drawable {
            private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final GlassThumbnailBadgesPatch.Glass glass = new GlassThumbnailBadgesPatch.Glass();
            private final float[] glassRadii = new float[8];
            private final RectF glassBounds = new RectF();
            private boolean pressed;
            final boolean isQueue;

            ThumbnailButton(boolean isQueue) {
                this.isQueue = isQueue;
                backgroundPaint.setColor(BADGE_COLOR);
            }

            boolean isShown() {
                return isQueue ? isQueueButtonEnabled() : WATCH_LATER_BUTTON;
            }

            void setPressed(boolean pressed) {
                if (this.pressed != pressed) {
                    this.pressed = pressed;
                    invalidateSelf();
                }
            }

            @Override
            public void draw(@NonNull Canvas canvas) {
                draw(canvas, null, 0, 0);
            }

            /**
             * @param owner   The view whose overlay the buttons are drawn on, or null if not glass.
             * @param originX Where the canvas starts, relative to the owner.
             */
            void draw(Canvas canvas, @Nullable View owner, int originX, int originY) {
                Rect bounds = getBounds();
                final float radius = bounds.width() / 2f;
                glassBounds.set(bounds);
                Arrays.fill(glassRadii, radius);
                if (owner != null && glass.draw(canvas, owner, glassBounds, glassRadii, originX, originY, 255)) {
                    if (pressed) {
                        backgroundPaint.setColor(GlassThumbnailBadgesPatch.PRESSED_COLOR);
                        canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, backgroundPaint);
                        backgroundPaint.setColor(BADGE_COLOR);
                    }
                } else {
                    backgroundPaint.setAlpha(pressed ? BADGE_PRESSED_ALPHA : BADGE_ALPHA);
                    canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, backgroundPaint);
                }

                Drawable icon = isQueue ? getQueueIcon()
                        : getWatchLaterIcon(videoId != null && savedVideos.containsKey(videoId));
                if (icon != null) {
                    final int iconSize = bounds.width() * BADGE_ICON_DP / BADGE_SIZE_DP;
                    final int left = bounds.centerX() - iconSize / 2;
                    final int top = bounds.centerY() - iconSize / 2;
                    icon.setBounds(left, top, left + iconSize, top + iconSize);
                    icon.draw(canvas);
                }
            }

            @Override
            public void setAlpha(int alpha) {
            }

            @Override
            public void setColorFilter(@Nullable ColorFilter colorFilter) {
            }

            @Deprecated
            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        }
    }

    @Nullable
    private static Drawable getQueueIcon() {
        if (queueIcon == null) {
            queueIcon = loadBadgeIcon(USE_EXPERIMENTAL_ICONS
                    ? "yt_outline_experimental_queue_vd_theme_24" : "yt_outline_list_view_black_24");
        }
        return queueIcon;
    }

    @Nullable
    private static Drawable getWatchLaterIcon(boolean saved) {
        if (saved) {
            if (checkIcon == null) {
                checkIcon = loadBadgeIcon(USE_EXPERIMENTAL_ICONS
                        ? "yt_outline_experimental_check_vd_theme_24" : "yt_outline_check_black_24");
            }
            return checkIcon;
        }
        if (clockIcon == null) {
            clockIcon = loadBadgeIcon(USE_EXPERIMENTAL_ICONS
                    ? "yt_outline_experimental_clock_vd_theme_24" : "yt_outline_clock_black_24");
        }
        return clockIcon;
    }

    @Nullable
    private static Drawable loadBadgeIcon(String name) {
        Drawable icon = ResourceUtils.getDrawable(name);
        if (icon != null) {
            icon = icon.mutate();
            icon.setColorFilter(new PorterDuffColorFilter(BADGE_ICON_COLOR, PorterDuff.Mode.SRC_IN));
        }
        return icon;
    }

    private static int dp(View view, int dp) {
        return Math.round(dp * view.getResources().getDisplayMetrics().density);
    }

    @Nullable
    private static ComponentHost findRootHost(View view) {
        ComponentHost root = null;
        ViewParent parent = view instanceof ComponentHost ? (ViewParent) view : view.getParent();
        while (parent instanceof ComponentHost host) {
            root = host;
            parent = host.getParent();
        }
        return root;
    }

    private static boolean isVideoShaped(ComponentHost host) {
        final int width = host.getWidth();
        final int screenWidth = host.getResources().getDisplayMetrics().widthPixels;
        return width >= dp(host, MIN_WIDTH_DP)
                && width >= screenWidth * MIN_WIDTH_OF_SCREEN
                && host.getHeight() >= width * THUMBNAIL_RATIO + dp(host, MIN_DETAILS_HEIGHT_DP);
    }

    /**
     * @return If the view is where the menu button of a video is:
     *         small, below the thumbnail and at the end side.
     */
    private static boolean isMenuButtonShaped(ComponentHost root, View view, Rect rect) {
        return isMenuButtonShaped(root, view, rect, null);
    }

    private static boolean isMenuButtonShaped(ComponentHost root, View view, Rect rect, @Nullable Rect sideThumbnail) {
        rect.set(0, 0, view.getWidth(), view.getHeight());
        root.offsetDescendantRectToMyCoords(view, rect);

        final boolean shelfCard = root.getParent() instanceof View list
                && (list.canScrollHorizontally(1) || list.canScrollHorizontally(-1));
        final int min = dp(root, shelfCard ? SHELF_MENU_BUTTON_MIN_DP : MENU_BUTTON_MIN_DP);
        final int max = dp(root, MENU_BUTTON_MAX_DP);
        final int width = root.getWidth();
        // The channel avatar has the same size, at the start side.
        final boolean atEndSide = ViewDirection.isRightToLeft(root)
                ? rect.centerX() <= width * (1 - MENU_BUTTON_MIN_CENTER_X)
                : rect.centerX() >= width * MENU_BUTTON_MIN_CENTER_X;
        if (rect.width() < min || rect.width() > max || rect.height() < min || rect.height() > max || !atEndSide) {
            return false;
        }
        if (sideThumbnail == null) {
            return rect.top >= width * THUMBNAIL_RATIO - dp(root, THUMBNAIL_OVERLAP_DP);
        }
        return rect.centerY() >= sideThumbnail.top && rect.centerY() <= sideThumbnail.bottom
                && (ViewDirection.isRightToLeft(root)
                ? rect.right <= sideThumbnail.left : rect.left >= sideThumbnail.right);
    }

    /**
     * Posts are shaped like videos when they have an image, and their buttons below the image
     * are not the menu. Only videos show a duration (or a live badge) on the thumbnail.
     */
    private static boolean hasVideoBadge(ComponentHost root) {
        final int thumbnailBottom = Math.round(root.getWidth() * THUMBNAIL_RATIO) + dp(root, THUMBNAIL_OVERLAP_DP);
        return hasVideoBadge(root, root, thumbnailBottom, new Rect());
    }

    private static boolean hasVideoBadge(ComponentHost root, View view, int thumbnailBottom, Rect rect) {
        List<CharSequence> texts = getTexts(view);
        if (texts != null && !texts.isEmpty()) {
            setRectInRoot(root, view, rect);
            final boolean inThumbnail = rect.bottom <= thumbnailBottom;

            for (CharSequence text : texts) {
                if (text == null) {
                    continue;
                }
                String item = text.toString().trim();
                if (DURATION_PATTERN.matcher(item).matches()
                        || (inThumbnail && BADGE_PATTERN.matcher(item).matches())) {
                    return true;
                }
            }
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE
                        && hasVideoBadge(root, child, thumbnailBottom, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return The texts drawn by the view itself, or null if it draws none.
     */
    @Nullable
    private static List<CharSequence> getTexts(View view) {
        if (view instanceof ComponentHost host) {
            TextContent textContent = host.getTextContent();
            return textContent == null ? null : textContent.getTextItems();
        }
        if (view instanceof TextView textView) {
            return List.of(textView.getText());
        }
        return null;
    }

    private static void setRectInRoot(ComponentHost root, View view, Rect rect) {
        rect.set(0, 0, view.getWidth(), view.getHeight());
        if (view != root) {
            root.offsetDescendantRectToMyCoords(view, rect);
        }
    }

    /**
     * @return The bottom of the lowest duration badge in the host, or -1 if none is shown.
     */
    private static int findDurationBottom(ComponentHost root, View view, Rect rect) {
        int bottom = -1;
        List<CharSequence> texts = getTexts(view);
        if (texts != null) {
            for (CharSequence text : texts) {
                if (text != null && DURATION_PATTERN.matcher(text.toString().trim()).matches()) {
                    setRectInRoot(root, view, rect);
                    bottom = rect.bottom;
                    break;
                }
            }
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE) {
                    bottom = Math.max(bottom, findDurationBottom(root, child, rect));
                }
            }
        }
        return bottom;
    }

    /**
     * @return If the host shows a text above the position, such as the header
     *         and the text of a post above its video.
     */
    private static boolean hasTextAbove(ComponentHost root, View view, int y, Rect rect) {
        List<CharSequence> texts = getTexts(view);
        if (texts != null) {
            for (CharSequence text : texts) {
                if (text != null && LETTERS_PATTERN.matcher(text).find()) {
                    setRectInRoot(root, view, rect);
                    if (rect.bottom <= y) {
                        return true;
                    }
                    break;
                }
            }
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && hasTextAbove(root, child, y, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The thumbnail of a video card is at the top, but the video of a post is below the
     * header and the text of the post. The duration badge is at the bottom of the thumbnail.
     * Thumbnails can be square, such as of music, so a thumbnail is at the top of the card
     * unless a text is shown above it.
     *
     * <p>
     * The thumbnail of the cards of the "Feed card layout" patch is narrower than the host,
     * and its duration can be drawn by the host of the whole thumbnail, so it is found
     * the same way as for the view count badge.
     *
     * @param inset Set to the space between the end of the button and the edge of the host,
     *              without the margin of the button.
     * @return The top of the thumbnail in the host, or -1 if it is not known.
     */
    private static int findThumbnailTop(ComponentHost host, View menuButton, int[] inset) {
        final int width = host.getWidth();
        inset[0] = 0;
        FeedViewCountPatch.ThumbnailFrame frame = FeedViewCountPatch.findThumbnailFrame(host);
        Rect thumbnail = frame.thumbnail();
        if (thumbnail != null && thumbnail.top >= 0 && thumbnail.width() < width
                && thumbnail.width() > width * 3 / 4) {
            Rect duration = frame.duration();
            // The end of the button lines up with the end of the duration badge.
            inset[0] = duration != null && !FeedViewCountPatch.isRtl(host)
                    && duration.right <= thumbnail.right && duration.right > thumbnail.centerX()
                    ? width - duration.right - dp(host, BADGE_RIGHT_MARGIN_DP)
                    : width - thumbnail.right;
            return thumbnail.top;
        }

        final int thumbnailHeight = Math.round(width * THUMBNAIL_RATIO);
        Rect rect = new Rect();
        final int durationBottom = findDurationBottom(host, host, rect);
        if (durationBottom >= 0) {
            final int top = durationBottom + dp(host, DURATION_BOTTOM_MARGIN_DP) - thumbnailHeight;
            return top > 0 && hasTextAbove(host, host, top, rect) ? top : 0;
        }

        // Live videos have no duration. The thumbnail is above the menu button,
        // and at most as tall as it is wide.
        setRectInRoot(host, menuButton, rect);
        final int highestTop = rect.top - width - dp(host, MAX_MENU_BUTTON_BELOW_THUMBNAIL_DP);
        return highestTop > 0 && hasTextAbove(host, host, highestTop, rect) ? -1 : 0;
    }

    /**
     * @return The language of the app, which the description of the menu button is in.
     */
    private static String getLanguage(View view) {
        LocaleList locales = view.getResources().getConfiguration().getLocales();
        return (locales.isEmpty() ? Locale.getDefault() : locales.get(0)).toLanguageTag();
    }

    /**
     * The pattern is learned in the language of the app, so a pattern of another language,
     * such as after the language of the app is changed, is not used until it is learned again.
     *
     * @return The learned pattern of the menu button description, or an empty string if it is
     *         not learned in the language of the app.
     */
    private static String getLearnedPattern(View view) {
        String learned = Settings.FEED_MENU_BUTTON_DESCRIPTION.get();
        final int separator = learned.indexOf(LANGUAGE_SEPARATOR);
        if (separator < 0 || !learned.substring(0, separator).equals(getLanguage(view))) {
            return "";
        }
        return learned.substring(separator + 1);
    }

    /**
     * The description of the menu button contains the title of its video, such as
     * "Action menu: [title]", so it differs on every video. The texts of the video are
     * removed from it, and what remains is the same on every video.
     */
    private static String getDescriptionPattern(CharSequence description, List<String> videoTexts) {
        String pattern = description.toString();
        for (String text : videoTexts) {
            if (pattern.contains(text)) {
                pattern = pattern.replace(text, " ");
            }
        }
        return NOT_LETTERS_PATTERN.matcher(pattern).replaceAll(" ").trim();
    }

    /**
     * If a text of the video is not drawn by Litho, it is still in the description.
     * The fixed part of the description is then at its start or at its end.
     * The case is ignored, as the layouts can use another case for the same words,
     * such as "Action menu" and "action menu for [title]", and the pattern can be
     * learned on another layout.
     */
    private static boolean isSamePattern(String pattern, String learned) {
        if (pattern.isEmpty() || learned.isEmpty()) {
            return false;
        }
        pattern = pattern.toLowerCase(Locale.ROOT);
        learned = learned.toLowerCase(Locale.ROOT);
        if (pattern.equals(learned)) {
            return true;
        }
        final int length = Math.min(pattern.length(), learned.length());
        if (length < MIN_SHARED_LENGTH) {
            return false;
        }
        int prefix = 0;
        while (prefix < length && pattern.charAt(prefix) == learned.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < length && pattern.charAt(pattern.length() - 1 - suffix)
                == learned.charAt(learned.length() - 1 - suffix)) {
            suffix++;
        }
        return prefix >= MIN_SHARED_LENGTH || suffix >= MIN_SHARED_LENGTH;
    }

    /**
     * @return The texts drawn on the video, longest first so a title is removed before its words.
     */
    private static List<String> collectVideoTexts(ComponentHost root) {
        List<String> texts = new ArrayList<>();
        collectVideoTexts(root, texts);
        texts.sort((a, b) -> b.length() - a.length());
        return texts;
    }

    private static void collectVideoTexts(ComponentHost host, List<String> texts) {
        TextContent textContent = host.getTextContent();
        if (textContent != null) {
            for (CharSequence text : textContent.getTextItems()) {
                if (text != null) {
                    String item = text.toString().trim();
                    if (item.length() >= MIN_VIDEO_TEXT_LENGTH && !texts.contains(item)) {
                        texts.add(item);
                    }
                }
            }
        }
        for (int i = 0, count = host.getChildCount(); i < count; i++) {
            if (host.getChildAt(i) instanceof ComponentHost child) {
                collectVideoTexts(child, texts);
            }
        }
    }

    /**
     * Once the pattern of the menu button description is learned, only a button with that
     * pattern is used, so other buttons of the right shape, such as the comment button
     * of posts, never are.
     */
    @Nullable
    private static View findMenuButton(ComponentHost root, String learned) {
        return findMenuButton(root, learned, null);
    }

    @Nullable
    private static View findMenuButton(ComponentHost root, String learned, @Nullable Rect sideThumbnail) {
        List<String> videoTexts = learned.isEmpty() ? List.of() : collectVideoTexts(root);
        View[] bestMatch = new View[1];
        if (findMenuButton(root, root, learned, videoTexts, new Rect(), bestMatch, sideThumbnail)) {
            return bestMatch[0];
        }
        return learned.isEmpty() ? bestMatch[0] : null;
    }

    /**
     * @return If a button with the learned pattern was found,
     *         otherwise the topmost button of the right shape is kept.
     */
    private static boolean findMenuButton(ComponentHost root, ViewGroup group, String learned,
                                          List<String> videoTexts, Rect rect, View[] bestMatch, @Nullable Rect sideThumbnail) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (child.isClickable() && isMenuButtonShaped(root, child, rect, sideThumbnail)) {
                if (!learned.isEmpty()) {
                    CharSequence description = child.getContentDescription();
                    if (Utils.isNotEmpty(description)
                            && isSamePattern(getDescriptionPattern(description, videoTexts), learned)) {
                        bestMatch[0] = child;
                        return true;
                    }
                } else if (bestMatch[0] == null) {
                    bestMatch[0] = child;
                }
            }
            // The buttons of a list in the card, such as the cards of a shelf, are of its items.
            if (child instanceof ViewGroup childGroup && !(child instanceof RecyclerView)
                    && !FeedVideoCardsPatch.isHorizontalList(child)
                    && findMenuButton(root, childGroup, learned, videoTexts, rect, bestMatch, sideThumbnail)) {
                return true;
            }
        }
        return false;
    }

    private record SideCard(View thumbnail, View menuButton) {
    }

    @Nullable
    private static SideCard findSideCard(ComponentHost root) {
        if (root.getWidth() < dp(root, MIN_WIDTH_DP) || FeedVideoCardsPatch.hasHorizontalList(root)
                || FeedVideoCardsPatch.isInDialog(root)) {
            return null;
        }
        return findSideCard(root, root, getLearnedPattern(root), new Rect(), new Rect());
    }

    @Nullable
    private static SideCard findSideCard(ComponentHost root, ViewGroup group, String learned,
                                         Rect bounds, Rect rect) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (child instanceof ImageView && child.getHeight() >= dp(root, FeedEngagementCountsPatch.MIN_THUMBNAIL_HEIGHT_DP)
                    && child.getHeight() >= dp(root, BADGE_SIZE_DP + 2 * BADGE_MARGIN_DP)) {
                setRectInRoot(root, child, bounds);
                // The thumbnail can be wider than half of the card, so it is known by the duration
                // or live badge on it, and the menu button beside it.
                if (hasSideVideoBadge(root, root, bounds, rect)) {
                    View menu = findMenuButton(root, learned, bounds);
                    if (menu != null) {
                        return new SideCard(child, menu);
                    }
                }
            }
            if (child instanceof ViewGroup children) {
                SideCard card = findSideCard(root, children, learned, bounds, rect);
                if (card != null) {
                    return card;
                }
            }
        }
        return null;
    }

    private static boolean hasSideVideoBadge(ComponentHost root, View view, Rect thumbnail, Rect rect) {
        List<CharSequence> texts = getTexts(view);
        if (texts != null) {
            setRectInRoot(root, view, rect);
            if (Rect.intersects(thumbnail, rect)) {
                for (CharSequence text : texts) {
                    if (text != null && FeedVideoCardsPatch.isVideoBadgeText(text.toString().trim())) {
                        return true;
                    }
                }
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && hasSideVideoBadge(root, child, thumbnail, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static VideoCard updateCard(ComponentHost host) {
        VideoCard card = cards.get(host);
        View menuButton = null;
        View sideThumbnail = null;
        // Posts with many images are shaped like a video, and show their images in a list that scrolls sideways.
        if (isVideoShaped(host) && !FeedVideoCardsPatch.hasHorizontalList(host)) {
            String learned = getLearnedPattern(host);
            menuButton = findMenuButton(host, learned);
            // Until the menu button is learned, buttons are found only by their shape,
            // which posts with an image also have, so only videos with a badge are used.
            if (menuButton != null && learned.isEmpty() && !hasVideoBadge(host)) {
                menuButton = null;
            }
        }
        if (menuButton == null) {
            SideCard side = findSideCard(host);
            if (side != null) {
                menuButton = side.menuButton();
                sideThumbnail = side.thumbnail();
            }
        }

        if (menuButton == null) {
            if (card != null) {
                // Litho mounts only the part of a card that is shown, so the menu button below
                // the thumbnail, such as of the classic layout, is not mounted while only the
                // thumbnail is shown, as when the card leaves the screen. The button is kept
                // until the card is fully shown and still has no menu button.
                if (card.buttons.added && isVideoShaped(host) && FeedVideoCardsPatch.scheduleScrollCheck(host)) {
                    return card;
                }
                card.buttons.remove();
                cards.remove(host);
            }
            return null;
        }

        if (card == null) {
            card = new VideoCard();
            cards.put(host, card);
        }
        final boolean sameMenuButton = card.menuButtonRef.get() == menuButton;
        card.menuButtonRef = new WeakReference<>(menuButton);
        if (WATCH_LATER_BUTTON || QUEUE_BUTTON_ENABLED) {
            final int[] thumbnailInset = new int[1];
            final int thumbnailTop = sideThumbnail == null
                    ? findThumbnailTop(host, menuButton, thumbnailInset) : 0;
            // Litho mounts only the part of a card that is shown, so the duration badge
            // may not be mounted. The thumbnail of the same video does not move.
            if (thumbnailTop >= 0 || !sameMenuButton) {
                card.thumbnailTop = thumbnailTop;
                card.thumbnailInset = thumbnailInset[0];
            }
            if (card.thumbnailTop >= 0) {
                card.buttons.place(host, sideThumbnail, card.thumbnailTop, card.thumbnailInset);
                final String videoId = findCardVideoId(host);
                if (!TextUtils.equals(card.buttons.videoId, videoId)) {
                    card.buttons.videoId = videoId;
                    card.buttons.invalidateSelf();
                }
                if (WATCH_LATER_BUTTON && card.buttons.added) {
                    fetchSavedVideosIfNeeded();
                }
            } else {
                card.buttons.remove();
            }
        }
        return card;
    }

    /**
     * Called when {@link FeedVideoCardsPatch} checks a card, which happens after a host is
     * laid out, and again while the list scrolls and the card is partly shown. Litho mounts
     * only the part of a card that is shown, so the menu button of a card that enters from
     * the top of the list may not be found when it is laid out, and the card may not be laid
     * out again once it is shown.
     *
     * @param videoId    The video of the card, or null if the card is not a known video.
     * @param textsDrawn If the texts of the card are drawn. Litho mounts only the part of a card that is shown,
     *                   so a card that enters from the bottom of the list shows its thumbnail before its texts.
     */
    public static void onCardLaidOut(ComponentHost host, @Nullable String videoId, boolean textsDrawn) {
        if (!ENABLED) {
            return;
        }
        try {
            if (FeedThumbnailScrubPatch.ENABLED) {
                FeedThumbnailScrubPatch.onCardRebound(host, videoId);
            }
            if (!CARD_ACTIONS_ENABLED) {
                return;
            }
            // Litho reuses the host for other content, such as another video or a row of Shorts,
            // which is known by its description before its texts are drawn.
            VideoCard card = cards.get(host);
            if (card != null && card.buttons.added) {
                String shownVideoId = FeedVideoCardsPatch.findVideoIdByDescription(host, false);
                if (shownVideoId != null && !shownVideoId.equals(card.buttons.videoId)) {
                    card.buttons.remove();
                    cards.remove(host);
                }
            }
            if (!textsDrawn) {
                // The button is found once the texts are drawn.
                return;
            }
            if (updateCard(host) == null && videoId != null) {
                FeedVideoCardsPatch.scheduleScrollCheck(host);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCardLaidOut failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @return If the touch was handled and must not be given to the children.
     */
    public static boolean onComponentHostTouch(ComponentHost host, MotionEvent event) {
        if (!ENABLED || dispatchingCancel || host.getParent() instanceof ComponentHost) {
            return false;
        }
        try {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                return onTouchDown(host, event);
            }
            if (gestureHostRef.get() != host || gestureMode == GESTURE_NONE) {
                return false;
            }

            final boolean gestureEnded = action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL;

            // A second finger is a zoom or a scroll, never a long press or a scrub.
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                if (gestureMode == GESTURE_PENDING) {
                    resetGesture();
                    return false;
                }
                if (gestureMode == GESTURE_SCRUBBING) {
                    resetGesture();
                    return true;
                }
            }
            switch (gestureMode) {
                case GESTURE_BADGE -> {
                    VideoCard card = cards.get(host);
                    if (action == MotionEvent.ACTION_MOVE && (card == null || hasMoved(host, event)
                            || card.buttons.hitButton(host, event.getX(), event.getY()) != gestureButton)) {
                        // Leaving the button cancels the tap and the long press.
                        if (gestureButton != null) {
                            gestureButton.setPressed(false);
                        }
                        gestureMode = GESTURE_CONSUMED;
                        handler.removeCallbacks(badgeLongPressRunnable);
                        return true;
                    }
                    if (gestureEnded) {
                        if (card != null) {
                            if (gestureButton != null) {
                                gestureButton.setPressed(false);
                            }
                            // Runs the tapped thumbnail action.
                            if (action == MotionEvent.ACTION_UP && !hasMoved(host, event)
                                    && card.buttons.hitButton(host, event.getX(), event.getY()) == gestureButton) {
                                vibrate(host, false);
                                runThumbnailAction(host, false);
                            }
                        }
                        resetGesture();
                    }
                    return true;
                }
                case GESTURE_PENDING -> {
                    if (gestureEnded) {
                        final boolean wasArmed = scrubState == SCRUB_ARMED;
                        resetGesture();
                        return wasArmed;
                    }
                    if (action == MotionEvent.ACTION_MOVE) {
                        lastX = event.getX();
                        lastY = event.getY();
                        if (longPressPending && hasMoved(host, event)) {
                            longPressPending = false;
                            handler.removeCallbacks(longPressRunnable);
                        }
                        if (scrubState != SCRUB_NONE) {
                            final float touchSlop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
                            FeedThumbnailStoryboard.MoveDecision decision = FeedThumbnailStoryboard.evaluateMove(
                                    scrubState == SCRUB_ARMED,
                                    event.getX() - downX,
                                    event.getY() - downY,
                                    event.getRawX() - downRawX,
                                    event.getRawY() - downRawY,
                                    touchSlop,
                                    hasHostMoved(host)
                            );
                            if (decision == FeedThumbnailStoryboard.MoveDecision.START_SCRUB) {
                                longPressPending = false;
                                handler.removeCallbacks(longPressRunnable);
                                handler.removeCallbacks(scrubArmRunnable);
                                scrubState = SCRUB_NONE;
                                gestureMode = GESTURE_SCRUBBING;
                                ViewParent parent = host.getParent();
                                if (parent != null) {
                                    parent.requestDisallowInterceptTouchEvent(true);
                                    disallowInterceptParentRef = new WeakReference<>(parent);
                                }
                                cancelChildrenTouch(host);
                                FeedThumbnailScrubPatch.startScrubbing(event.getX(), event.getY());
                                return true;
                            }
                            if (decision == FeedThumbnailStoryboard.MoveDecision.DISARM_PASS_THROUGH) {
                                scrubState = SCRUB_NONE;
                                handler.removeCallbacks(scrubArmRunnable);
                                FeedThumbnailScrubPatch.cleanup();
                            }
                        }
                        if (!longPressPending && scrubState == SCRUB_NONE) {
                            resetGesture();
                        }
                        if (scrubState == SCRUB_ARMED) {
                            FeedThumbnailScrubPatch.updateArmedPreview(event.getX(), event.getY());
                            return true;
                        }
                    }
                    return scrubState == SCRUB_ARMED;
                }
                case GESTURE_SCRUBBING -> {
                    if (action == MotionEvent.ACTION_MOVE) {
                        FeedThumbnailScrubPatch.updateScrubbing(event.getX(), event.getY());
                    } else if (action == MotionEvent.ACTION_UP) {
                        FeedThumbnailScrubPatch.finishScrubbing(event.getX(), event.getY());
                        resetGesture();
                    } else if (action == MotionEvent.ACTION_CANCEL) {
                        resetGesture();
                    }
                    return true;
                }
                case GESTURE_CONSUMED -> {
                    if (gestureEnded) {
                        resetGesture();
                    }
                    return true;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onComponentHostTouch failure", ex);
            resetGesture();
        }
        return false;
    }

    private static boolean onTouchDown(ComponentHost host, MotionEvent event) {
        resetGesture();

        VideoCard card = null;
        if (CARD_ACTIONS_ENABLED) {
            card = cards.get(host);
            if (card == null || card.getMenuButton() == null) {
                // The host may show another video since its last layout.
                card = updateCard(host);
            }
        }

        final float touchX = event.getX();
        final float touchY = event.getY();
        final float rawX = event.getRawX();
        final float rawY = event.getRawY();

        if (card != null) {
            ThumbnailButtonContainer.ThumbnailButton button = card.buttons.hitButton(host, touchX, touchY);
            if (button != null) {
                gestureHostRef = new WeakReference<>(host);
                downX = touchX;
                downY = touchY;
                downRawX = rawX;
                downRawY = rawY;
                host.getLocationOnScreen(downLocation);
                gestureMode = GESTURE_BADGE;
                gestureButton = button;
                button.setPressed(true);
                // Tapping and holding the button runs its other action.
                handler.postDelayed(badgeLongPressRunnable, BADGE_LONG_PRESS_TIMEOUT_MS);
                return true;
            }
        }

        final boolean trackScrub = FeedThumbnailScrubPatch.ENABLED
                && FeedThumbnailScrubPatch.prepareTouchDown(host, touchX, touchY, rawX);
        // Holding on a scrubbable thumbnail arms thumbnail scrub instead of the 3-dot video menu;
        // holding on the title or details below the thumbnail still opens the menu.
        final boolean trackLongPress = !trackScrub && LONG_PRESS_MENU && card != null && card.getMenuButton() != null;
        if (!trackLongPress && !trackScrub) {
            return false;
        }

        gestureHostRef = new WeakReference<>(host);
        downX = touchX;
        downY = touchY;
        lastX = touchX;
        lastY = touchY;
        downRawX = rawX;
        downRawY = rawY;
        host.getLocationOnScreen(downLocation);
        gestureMode = GESTURE_PENDING;

        if (trackLongPress) {
            longPressPending = true;
            handler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS);
        }
        if (trackScrub) {
            scrubState = SCRUB_PENDING;
            handler.postDelayed(scrubArmRunnable, FeedThumbnailStoryboard.HOLD_TO_ARM_DELAY_MS);
        }
        return false;
    }

    /**
     * Movement much smaller than a scroll already cancels the long press,
     * both of the finger and of the feed below the finger.
     */
    private static boolean hasMoved(ComponentHost host, MotionEvent event) {
        final float tolerance = ViewConfiguration.get(host.getContext()).getScaledTouchSlop() / 2f;
        return Math.abs(event.getX() - downX) > tolerance
                || Math.abs(event.getY() - downY) > tolerance
                || Math.abs(event.getRawX() - downRawX) > tolerance
                || Math.abs(event.getRawY() - downRawY) > tolerance
                || hasHostMoved(host);
    }

    private static boolean hasHostMoved(ComponentHost host) {
        host.getLocationOnScreen(currentLocation);
        final int tolerance = dp(host, HOST_MOVE_TOLERANCE_DP);
        return Math.abs(currentLocation[0] - downLocation[0]) > tolerance
                || Math.abs(currentLocation[1] - downLocation[1]) > tolerance;
    }

    static void onScrubHostInvalidated() {
        resetGesture();
    }

    private static void resetGesture() {
        handler.removeCallbacks(longPressRunnable);
        handler.removeCallbacks(scrubArmRunnable);
        handler.removeCallbacks(badgeLongPressRunnable);
        ViewParent claimedParent = disallowInterceptParentRef.get();
        if (claimedParent != null) {
            claimedParent.requestDisallowInterceptTouchEvent(false);
            disallowInterceptParentRef = new WeakReference<>(null);
        }
        if (FeedThumbnailScrubPatch.ENABLED) {
            FeedThumbnailScrubPatch.cleanup();
        }
        gestureMode = GESTURE_NONE;
        longPressPending = false;
        scrubState = SCRUB_NONE;
        if (gestureButton != null) {
            gestureButton.setPressed(false);
        }
        gestureButton = null;
        gestureHostRef = new WeakReference<>(null);
    }

    private static void onScrubArmTimeout() {
        try {
            ComponentHost host = gestureHostRef.get();
            if (host == null || gestureMode != GESTURE_PENDING || scrubState != SCRUB_PENDING) {
                return;
            }
            if (hasHostMoved(host) || !FeedThumbnailScrubPatch.canArmPreparedHost(host)) {
                scrubState = SCRUB_NONE;
                FeedThumbnailScrubPatch.cleanup();
                if (!longPressPending) {
                    resetGesture();
                }
                return;
            }
            scrubState = SCRUB_ARMED;
            cancelChildrenTouch(host);
            FeedThumbnailScrubPatch.showArmedPreview(lastX, lastY);
        } catch (Exception ex) {
            Logger.printException(() -> "onScrubArmTimeout failure", ex);
            resetGesture();
        }
    }

    private static void onLongPressTimeout() {
        try {
            ComponentHost host = gestureHostRef.get();
            if (host == null || gestureMode != GESTURE_PENDING || !longPressPending) {
                return;
            }
            VideoCard card = cards.get(host);
            View menuButton = card == null ? null : card.getMenuButton();
            // The feed can still move without new touch events, such as after a fling.
            if (menuButton == null || hasHostMoved(host)) {
                resetGesture();
                return;
            }

            // Disarm thumbnail scrub before consuming the gesture for the 3-dot menu.
            longPressPending = false;
            scrubState = SCRUB_NONE;
            handler.removeCallbacks(scrubArmRunnable);
            if (FeedThumbnailScrubPatch.ENABLED) {
                FeedThumbnailScrubPatch.cleanup();
            }

            // The rest of the gesture is not given to the children,
            // so lifting the finger does not open the video.
            gestureMode = GESTURE_CONSUMED;
            cancelChildrenTouch(host);

            host.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            menuButton.performClick();
        } catch (Exception ex) {
            Logger.printException(() -> "onLongPressTimeout failure", ex);
            resetGesture();
        }
    }

    /**
     * Removes the pressed state of the children, and their own pending clicks.
     */
    private static void cancelChildrenTouch(ComponentHost host) {
        final long now = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0);
        dispatchingCancel = true;
        try {
            host.dispatchTouchEvent(cancel);
        } finally {
            dispatchingCancel = false;
            cancel.recycle();
        }
    }

    private static void onBadgeLongPressTimeout() {
        try {
            ComponentHost host = gestureHostRef.get();
            if (host == null || gestureMode != GESTURE_BADGE) {
                return;
            }
            VideoCard card = cards.get(host);
            // The rest of the gesture is consumed, so lifting the finger does not also run the tap action.
            gestureMode = GESTURE_CONSUMED;
            if (card == null) {
                return;
            }
            if (gestureButton != null) {
                gestureButton.setPressed(false);
            }
            if (hasHostMoved(host) || card.buttons.hitButton(host, downX, downY) != gestureButton) {
                return;
            }
            vibrate(host, true);
            runThumbnailAction(host, true);
        } catch (Exception ex) {
            Logger.printException(() -> "onBadgeLongPressTimeout failure", ex);
            resetGesture();
        }
    }

    /**
     * The Litho host can have haptic feedback turned off, so the vibrator is used when possible.
     */
    private static void vibrate(View view, boolean longPress) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Vibrator vibrator = view.getContext().getSystemService(Vibrator.class);
                if (vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(VibrationEffect.createPredefined(longPress
                            ? VibrationEffect.EFFECT_HEAVY_CLICK
                            : VibrationEffect.EFFECT_CLICK));
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Vibrator not available: " + ex);
        }
        view.performHapticFeedback(longPress
                        ? HapticFeedbackConstants.LONG_PRESS
                        : HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
    }

    /**
     * @return The video of the card, or null if it is not known.
     */
    @Nullable
    private static String findCardVideoId(ComponentHost host) {
        String cardVideoId = FeedVideoCardsPatch.findVideoId(host);
        // The texts of a card that is not fully shown may not be drawn.
        return VideoInformation.isVideoId(cardVideoId)
                ? cardVideoId
                : FeedVideoCardsPatch.findVideoIdByDescription(host, false);
    }

    /**
     * @return The playlist that the Watch later button saves to, which can be redirected by a setting.
     */
    private static String getSavedVideosPlaylistId() {
        return SaveToWatchLaterPatch.isPatchIncluded()
                ? SaveToWatchLaterPatch.getWatchLaterPlaylistId()
                : SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID;
    }

    /**
     * Loads the saved videos, if they are not loaded yet or the account has changed.
     */
    private static void fetchSavedVideosIfNeeded() {
        if (savedVideosFetching || AuthUtils.isNotLoggedIn()) {
            return;
        }
        final Map<String, String> requestHeader = AuthUtils.getRequestHeader();
        final long now = System.currentTimeMillis();
        if (savedVideosFetchTime != 0 && requestHeader.equals(savedVideosRequestHeader)
                && now - savedVideosFetchTime < SAVED_VIDEOS_REFRESH_INTERVAL_MS) {
            return;
        }

        if (!requestHeader.equals(savedVideosRequestHeader)) {
            // The saved state is of the videos of the previous account.
            savedVideosLoaded = false;
            saveButtonVideos.clear();
        }
        savedVideosFetching = true;
        savedVideosFetchTime = now;
        savedVideosRequestHeader = requestHeader;
        final int changes = savedVideosChanges.get();
        final String playlistId = getSavedVideosPlaylistId();
        Utils.runOnBackgroundThread(() -> {
            final Map<String, String> videos = GetPlaylistItemsRequest.fetchVideoIds(playlistId, requestHeader);
            Utils.runOnMainThread(() -> {
                savedVideosFetching = false;
                if (changes != savedVideosChanges.get()) {
                    savedVideosFetchTime = 0; // The list may not have the change, so it's loaded again.
                } else if (videos != null) {
                    savedVideos.clear();
                    savedVideos.putAll(videos);
                    savedVideosLoaded = true;
                    updateWatchLaterBadges();
                    for (Map.Entry<String, String> entry : pendingSaveButtons.entrySet()) {
                        setSaveButtonState(entry.getKey(), entry.getValue());
                    }
                    pendingSaveButtons.clear();
                }
            });
        });
    }

    /**
     * Called by {@link FeedCardLayoutPatch} when it adds a save button to a feed card.
     *
     * @param entityKey Key of the entity of the playlists that the video is saved to, which the button shows.
     */
    public static void onCardSaveButton(String videoId, String entityKey) {
        if (AuthUtils.isNotLoggedIn()) {
            return;
        }
        Utils.runOnMainThread(() -> {
            try {
                if (saveButtonVideos.contains(videoId)) {
                    return;
                }
                fetchSavedVideosIfNeeded();
                if (savedVideosLoaded) {
                    setSaveButtonState(videoId, entityKey);
                } else {
                    pendingSaveButtons.put(videoId, entityKey);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onCardSaveButton failure", ex);
            }
        });
    }

    /**
     * The app knows the playlists of a video only after it's saved in the app session,
     * so a saved video gets the Watch later playlist, the same as the app does when the video is saved.
     */
    private static void setSaveButtonState(String videoId, String entityKey) {
        saveButtonVideos.add(videoId);
        if (!savedVideos.containsKey(videoId)) {
            return;
        }

        Logger.printDebug(() -> "Showing the save button of a saved video: " + videoId);
        var command = saveButtonStateCommand(entityKey,
                PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action.ADD);
        if (!CommandRouterPatch.executeCommand(command.toByteArray(), new HashMap<>())) {
            // Set again when the card is shown.
            saveButtonVideos.remove(videoId);
        }
    }

    /**
     * @return The command that adds or removes Watch later in the playlists of a video,
     *         which the save buttons of the video show.
     */
    private static PlaylistQueueRenderer.NavigationEndpoint saveButtonStateCommand(
            String entityKey, PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action action) {
        return PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                .setSaveToPlaylistListEntityUpdateCommand(
                        PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.newBuilder()
                                .setSaveToPlaylistListEntityKey(entityKey)
                                .setPlaylistId(SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID)
                                .setAction(action))
                .build();
    }

    private static void updateWatchLaterBadges() {
        for (VideoCard card : cards.values()) {
            card.buttons.watchLater.invalidateSelf();
        }
    }

    /**
     * Called by {@link SaveToWatchLaterPatch} when the app edits a playlist, such as with the items of its menus.
     *
     * @param playlistId Playlist of the request, before it's redirected to the playlist of the setting.
     */
    public static void onPlaylistEdit(String playlistId, List<MessageLite> actions) {
        if (!WATCH_LATER_BUTTON) {
            return;
        }
        try {
            final String savedPlaylistId = getSavedVideosPlaylistId();
            final boolean isSavedPlaylist = savedPlaylistId.equals(playlistId);
            final boolean isWatchLater = SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID.equals(playlistId);
            if (!isSavedPlaylist && !isWatchLater) {
                return;
            }

            boolean unknownVideoRemoved = false;
            for (MessageLite message : actions) {
                PlaylistEdit.PlaylistEditAction action = PlaylistEdit.PlaylistEditAction.parseFrom(message.toByteArray());
                switch (action.getAction()) {
                    // Additions to Watch later are redirected to the playlist of the setting.
                    case ACTION_ADD_VIDEO -> savedVideos.putIfAbsent(action.getAddedVideoId(), "");
                    case ACTION_REMOVE_VIDEO -> {
                        // The entry of a video saved after the videos were loaded is not known.
                        if (isSavedPlaylist && !savedVideos.values().remove(action.getSetVideoId())) {
                            unknownVideoRemoved = true;
                        }
                    }
                    case ACTION_REMOVE_VIDEO_BY_VIDEO_ID -> {
                        if (isSavedPlaylist) {
                            savedVideos.remove(action.getRemovedVideoId());
                        }
                    }
                    default -> {
                        continue;
                    }
                }
                savedVideosChanges.incrementAndGet();
            }

            final boolean loadSavedVideos = unknownVideoRemoved;
            Utils.runOnMainThread(() -> {
                if (loadSavedVideos) {
                    savedVideosFetchTime = 0;
                }
                updateWatchLaterBadges();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaylistEdit failure", ex);
        }
    }

    private static void runThumbnailAction(ComponentHost host, boolean longPress) {
        if (gestureButton == null) {
            return;
        }
        if (!gestureButton.isQueue) {
            runVideoCommand(host, longPress);
            return;
        }
        final String videoId = findCardVideoId(host);
        if (videoId == null) {
            Logger.printDebug(() -> "Video of the card not found");
            Utils.showSnackbarShort(VIDEO_ID_NOT_FOUND.toString());
            return;
        }
        // Tapping adds the video to the end of the queue, and tapping and holding plays it next.
        final boolean playLast = longPress == Settings.NATIVE_QUEUE_THUMBNAIL_SWAP_ACTIONS.get();
        NativePlaylistQueuePatch.addThumbnailVideo(videoId, playLast);
    }

    /**
     * Runs the command of the app that its own menu items run, with the video of the card.
     *
     * @param saveToPlaylist If the Save to playlist panel is opened.
     *                       Otherwise, the video is saved to Watch later, or removed if it's saved.
     */
    private static void runVideoCommand(ComponentHost host, boolean saveToPlaylist) {
        final String videoId = findCardVideoId(host);
        if (videoId == null) {
            Logger.printDebug(() -> "Video of the card not found");
            Utils.showSnackbarShort(VIDEO_ID_NOT_FOUND.toString());
            return;
        }

        final boolean saved = savedVideos.containsKey(videoId);
        Logger.printDebug(() -> (saveToPlaylist ? "Opening Save to playlist: "
                : saved ? "Removing from Watch later: " : "Saving to Watch later: ") + videoId);
        var command = PlaylistQueueRenderer.NavigationEndpoint.newBuilder();
        // The save buttons of the video, such as on the feed cards, are updated the same as by the menu items.
        String entityKey = FeedCardLayoutPatch.videoEntityKey(videoId,
                FeedCardLayoutPatch.SAVE_TO_PLAYLIST_LIST_ENTITY_TYPE);
        if (saveToPlaylist) {
            command.setAddToPlaylistEndpoint(PlaylistQueueRenderer.AddToPlaylistEndpoint.newBuilder()
                    .setVideoId(videoId));
        } else if (saved) {
            command.setPlaylistEditEndpoint(PlaylistQueueRenderer.PlaylistEditEndpoint.newBuilder()
                    .setPlaylistId(getSavedVideosPlaylistId())
                    .addActions(PlaylistQueueRenderer.PlaylistEditAction.newBuilder()
                            .setAction(PlaylistEdit.PlaylistEditActionType.ACTION_REMOVE_VIDEO_BY_VIDEO_ID_VALUE)
                            .setRemovedVideoId(videoId))
                    .addClientActions(saveButtonStateCommand(entityKey,
                            PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action.REMOVE)));
        } else {
            command.setPlaylistEditEndpoint(PlaylistQueueRenderer.PlaylistEditEndpoint.newBuilder()
                    .setPlaylistId(SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID)
                    .addActions(PlaylistQueueRenderer.PlaylistEditAction.newBuilder()
                            .setAction(PlaylistEdit.PlaylistEditActionType.ACTION_ADD_VIDEO_VALUE)
                            .setAddedVideoId(videoId))
                    .addClientActions(saveButtonStateCommand(entityKey,
                            PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action.ADD)));
        }
        if (!CommandRouterPatch.executeCommand(command.build().toByteArray(), new HashMap<>())) {
            Logger.printDebug(() -> "No command router of a shown activity");
            return;
        }

        if (!saveToPlaylist) {
            // Updated right away. The command does not tell if it worked, but the app shows its own message.
            if (saved) {
                savedVideos.remove(videoId);
            } else {
                savedVideos.put(videoId, "");
            }
            savedVideosChanges.incrementAndGet();
            updateWatchLaterBadges();
        }
    }

    /**
     * Called by {@link FlyoutUtils} when a feed button is clicked, after the ids are found.
     * Not every such button opens a menu, such as the comment button of posts.
     */
    public static void onFlyoutSender(@Nullable View sender) {
        if (ENABLED && sender != null) {
            lastSenderRef = new WeakReference<>(sender);
        }
    }

    /**
     * Called by {@link FlyoutUtils} when a feed menu is created.
     * Saves the localized description of the menu button, so the menu button of other videos
     * is found by it. Only a sender that opened a menu with a video id is the menu button.
     */
    public static void onFlyoutCreated() {
        if (!ENABLED) {
            return;
        }
        try {
            View sender = lastSenderRef.get();
            lastSenderRef = new WeakReference<>(null);
            if (sender == null || FlyoutUtils.getFlyoutVideoId().isEmpty()) {
                return;
            }

            CharSequence description = sender.getContentDescription();
            if (Utils.isEmpty(description)) {
                return;
            }
            ComponentHost root = findRootHost(sender);
            if (root == null || !isVideoShaped(root) || !isMenuButtonShaped(root, sender, new Rect())) {
                return;
            }

            String pattern = getDescriptionPattern(description, collectVideoTexts(root));
            if (pattern.isEmpty()) {
                return;
            }
            String learned = getLanguage(root) + LANGUAGE_SEPARATOR + pattern;
            if (!learned.equals(Settings.FEED_MENU_BUTTON_DESCRIPTION.get())) {
                Logger.printDebug(() -> "Learned feed menu button pattern: " + learned
                        + " (description: " + description + ")");
                Settings.FEED_MENU_BUTTON_DESCRIPTION.save(learned);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFlyoutCreated failure", ex);
        }
    }
}
