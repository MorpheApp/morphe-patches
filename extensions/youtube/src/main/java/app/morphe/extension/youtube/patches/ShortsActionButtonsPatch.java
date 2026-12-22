/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.airbnb.lottie.LottieAnimationView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.components.ShortsFilter;
import app.morphe.extension.youtube.patches.utils.requests.VideoDetailsRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;

/**
 * Adds buttons to the Shorts player: the clear screen of the Shorts player menu, and a download button.
 * Below them, right above the like button, the view count of the Short with a play icon.
 * <p>
 * The buttons are views on top of the overlay of the Short, placed above the topmost action button (like)
 * and styled like the action buttons. When all action buttons are hidden, they are placed where the
 * action buttons would be, at the bottom of the footer with the channel and title.
 * <p>
 * When {@link ShortsFilter#isHideShortsActionButtonLabelsEnabled()} is enabled, the added buttons omit their labels
 * and the built-in action buttons are moved closer together.
 */
@SuppressWarnings("unused")
public final class ShortsActionButtonsPatch {

    /**
     * The Shorts watch fragment. Its method is added during patching.
     */
    public interface ReelWatchFragment {
        /**
         * Turns on the clear screen, the same as its item in the Shorts player menu.
         */
        void patch_enterClearScreen();

        /**
         * @return If the clear screen is on, which hides the action buttons.
         */
        boolean patch_isClearScreenActive();
    }

    /**
     * The button downloads with the Downloads patch, so it needs that patch and a download mode that can download.
     */
    public static final class DownloadActionButtonAvailability implements Setting.Availability {
        private final Setting.Availability downloadMode =
                Settings.DOWNLOAD_MODE.availability(DownloadMode.EXTERNAL, DownloadMode.IN_APP, DownloadMode.EXPORT);

        @Override
        public boolean isAvailable() {
            return isPatchIncluded() && ShortsDownloadButton.isPatchIncluded() && downloadMode.isAvailable();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.DOWNLOAD_MODE);
        }
    }

    /**
     * A button added above the action buttons, styled like them.
     *
     * @param iconName Name of the drawable resource, a 24dp icon. It is tinted white.
     * @param labelKey Key of the string resource of the label, which is also the content description.
     */
    private record ActionButton(String iconName, String labelKey, BooleanSupplier isShown, Runnable onClick) {
    }

    /**
     * The added buttons, from top to bottom. To add a button, add it here and add its setting in the patch,
     * in the same order.
     */
    private static final List<ActionButton> BUTTONS = Arrays.asList(
            new ActionButton(
                    // The icon of the clear screen item of the Shorts player menu.
                    "yt_outline_experimental_player_full_enter_alt_vd_theme_24",
                    "morphe_shorts_clear_screen_button_label",
                    () -> isClearScreenIncluded() && Settings.SHORTS_CLEAR_SCREEN_BUTTON.get(),
                    ShortsActionButtonsPatch::enterClearScreen
            ),
            new ActionButton(
                    // The action buttons have icons of this style in all supported versions.
                    "yt_outline_experimental_download_vd_theme_24",
                    "morphe_download",
                    () -> Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.get()
                            && Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.isAvailable(),
                    ShortsActionButtonsPatch::download
            )
    );

    /**
     * Size of the icons until the action buttons are found, and while all are hidden. The icons are then as
     * large as theirs, which are 24dp or 32dp depending on the app version and the style of the like button.
     */
    private static final int ICON_SIZE = dp(24);
    private static final int MIN_CELL_WIDTH = dp(48);
    /** Width of the cells while all action buttons are hidden, the width of the action buttons. */
    private static final int HIDDEN_ACTION_BUTTONS_CELL_WIDTH = dp(64);
    private static final int LABEL_TOP_MARGIN = dp(4);
    private static final int LABEL_TEXT_SIZE_SP = 12;
    private static final int LABEL_SHADOW_RADIUS = dp(2);
    private static final int LABEL_SHADOW_DY = dp(1);
    private static final int LABEL_SHADOW_COLOR = 0x80000000;
    /** Space between the icon and label of an action button and those of the next action button. */
    private static final int BUTTON_GAP = dp(8);

    /** An action button ends this close to the right side of the overlay. */
    private static final int ACTION_BUTTON_END = dp(48);
    private static final int MAX_ACTION_BUTTON_WIDTH = dp(110);
    private static final int MIN_ACTION_BUTTON_HEIGHT = dp(28);
    private static final int MAX_ACTION_BUTTON_HEIGHT = dp(140);
    /** The action buttons are in the lower part of the Short. */
    private static final float ACTION_BUTTONS_MIN_TOP_FRACTION = 0.25f;
    /**
     * Like, dislike, comment, share, remix and sound: other views on the right side are fewer.
     * Fewer action buttons, such as when the others are hidden, are only found in the footer.
     */
    private static final int MIN_ACTION_BUTTONS = 3;
    /** Element key of the RenderNext view that draws the icon of an action button that can be animated (like). */
    private static final String ANIMATED_ICON_KEY = "reel_action_button.leading_asset_animated_asset";

    /** The action buttons are also found again after each layout, when the app adds or replaces them. */
    private static final long SCAN_INTERVAL_MILLISECONDS = 250;

    /** Views with an alpha this low are not visible. */
    private static final float MIN_VISIBLE_ALPHA = 0.01f;

    /** Icon of the view count. It is in all supported versions, like the icons of the added buttons. */
    private static final String VIEW_COUNT_ICON = "yt_outline_experimental_play_vd_theme_24";
    private static final String VIEW_COUNT_LOADING = "";
    private static final String VIEW_COUNT_UNAVAILABLE = "unavailable";

    /**
     * Formatted view counts by video id, or one of the two values above.
     * Used only on the main thread.
     */
    private static final Map<String, String> viewCounts = Utils.createSizeRestrictedMap(100);

    /**
     * The Short that played last, and the column whose overlay was shown in full first while it played,
     * which the view count of the Short is shown in. Used only on the main thread.
     */
    private static String playingVideoId = "";
    private static WeakReference<Column> playingColumnRef = new WeakReference<>(null);

    private static final int OVERLAY_CONTAINER_ID = ResourceUtils.getIdIdentifier("reel_player_overlay_container");
    /** The bottom of the overlay with the channel, title and action buttons of the Short. */
    private static final int FOOTER_CONTAINER_ID = ResourceUtils.getIdIdentifier("reel_player_footer_container");

    private static final boolean HIDE_LABELS = ShortsFilter.isHideShortsActionButtonLabelsEnabled();

    /** The Shorts fragment that started playback last, which the clear screen is turned on for. */
    private static WeakReference<ReelWatchFragment> reelWatchFragmentRef = new WeakReference<>(null);

    /** Roots of the Shorts fragments with a listener. */
    private static final Map<View, Boolean> roots = new WeakHashMap<>();

    private ShortsActionButtonsPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isClearScreenIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isAnyButtonShown() {
        if (!isPatchIncluded()) {
            return false;
        }
        for (ActionButton button : BUTTONS) {
            if (button.isShown().getAsBoolean()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isViewCountShown() {
        return isPatchIncluded() && Settings.SHORTS_VIEW_COUNT.get();
    }

    /**
     * Called for each frame, so the count is fetched and formatted only once.
     *
     * @return The formatted view count of the video, {@link #VIEW_COUNT_LOADING} while it is fetched,
     *         or {@link #VIEW_COUNT_UNAVAILABLE} if it could not be fetched.
     */
    private static String getViewCount(String videoId, Runnable onFetched) {
        String viewCount = viewCounts.get(videoId);
        if (viewCount != null) {
            return viewCount;
        }
        viewCounts.put(videoId, VIEW_COUNT_LOADING);
        VideoDetailsRequest.fetch(List.of(videoId), () -> false, isComplete -> {
            if (isComplete) {
                Utils.runOnMainThread(() -> {
                    VideoDetailsRequest.VideoDetails details = VideoDetailsRequest.get(videoId);
                    viewCounts.put(videoId, details == null || details.viewCount < 0
                            ? VIEW_COUNT_UNAVAILABLE
                            : ReturnYouTubeDislike.formatLikeCount(details.viewCount));
                    onFetched.run();
                });
            }
        });
        return VIEW_COUNT_LOADING;
    }

    /**
     * @return If the clear screen of the Shorts fragment that started playback last is on.
     */
    private static boolean isClearScreenActive() {
        if (!isClearScreenIncluded()) {
            return false;
        }
        ReelWatchFragment fragment = reelWatchFragmentRef.get();
        return fragment != null && fragment.patch_isClearScreenActive();
    }

    /**
     * Injection point. Called when a Shorts fragment starts playback.
     */
    public static void setReelWatchFragment(ReelWatchFragment fragment) {
        reelWatchFragmentRef = new WeakReference<>(fragment);
    }

    /**
     * Injection point. Called when the view of the Shorts fragment is created.
     */
    public static void onShortsViewCreated(View view) {
        try {
            if (!(view instanceof ViewGroup root) || roots.containsKey(root)) {
                return;
            }
            if (!HIDE_LABELS && !isAnyButtonShown() && !isViewCountShown()) {
                return;
            }

            roots.put(root, Boolean.TRUE);
            root.addOnAttachStateChangeListener(new RootListener(root));
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsViewCreated failure", ex);
        }
    }

    /**
     * Updates the buttons of the Shorts in the view of a Shorts fragment before each frame is drawn,
     * so they move together with the action buttons.
     * <p>
     * The draw listeners are on the observer of the window, so they are only added while the root is attached.
     */
    private static final class RootListener implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;
        /** Columns of buttons, by the overlay of the Short they are in. */
        private final Map<ViewGroup, Column> columns = new WeakHashMap<>();
        private long lastScan;
        private boolean laidOut;

        RootListener(ViewGroup root) {
            this.root = root;
            if (root.isAttachedToWindow()) {
                onViewAttachedToWindow(root);
            }
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnPreDrawListener(this);
            laidOut = true;
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.removeOnGlobalLayoutListener(this);
            observer.removeOnPreDrawListener(this);
        }

        @Override
        public void onGlobalLayout() {
            laidOut = true;
        }

        @Override
        public boolean onPreDraw() {
            try {
                final long now = System.currentTimeMillis();
                final boolean scan = laidOut || now - lastScan >= SCAN_INTERVAL_MILLISECONDS;
                if (scan) {
                    laidOut = false;
                    lastScan = now;
                    attachColumns();
                }
                final boolean clearScreen = isClearScreenActive();
                for (Column column : columns.values()) {
                    column.update(scan, clearScreen);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void attachColumns() {
            List<ViewGroup> overlays = new ArrayList<>();
            findOverlays(root, overlays);
            for (ViewGroup overlay : overlays) {
                if (!columns.containsKey(overlay)) {
                    columns.put(overlay, new Column(overlay));
                    Logger.printDebug(() -> "Shorts action buttons added to an overlay, overlays: " + columns.size());
                }
            }
        }
    }

    private static void findOverlays(ViewGroup group, List<ViewGroup> overlays) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == OVERLAY_CONTAINER_ID && child instanceof FrameLayout overlay) {
                overlays.add(overlay);
            } else if (child instanceof ViewGroup childGroup) {
                findOverlays(childGroup, overlays);
            }
        }
    }

    @Nullable
    private static View findFooter(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == FOOTER_CONTAINER_ID) {
                return child;
            }
            if (child instanceof ViewGroup childGroup) {
                View footer = findFooter(childGroup);
                if (footer != null) {
                    return footer;
                }
            }
        }
        return null;
    }

    private static boolean isButton(View view) {
        return view.isClickable() || Utils.isNotEmpty(view.getContentDescription());
    }

    @Nullable
    private static View getParentView(View view) {
        return view.getParent() instanceof View parent ? parent : null;
    }

    /**
     * @return The first view in the view that shows an image, or the view itself if it has none.
     *         If the image view extends past its parent, then its parent.
     *         See {@link #getIconBounds(View)} for where the icon is in it.
     */
    private static View findIcon(View view) {
        View image = findImage(view);
        // The app can draw the image of an icon past the edges of its parent, which has the size of the icon.
        if (image != view && !(image instanceof LottieAnimationView)
                && image.getParent() instanceof View parent && extendsPastParent(image, parent)) {
            return parent;
        }
        return image;
    }

    /**
     * @return The first view in the view that shows an image, or the view itself if it has none.
     *         An image view, or a RenderNext view that draws an image itself, as RenderNext has no image views.
     */
    private static View findImage(View view) {
        if (isImage(view)) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View image = findImage(group.getChildAt(i));
                if (isImage(image)) {
                    return image;
                }
            }
        }
        return view;
    }

    private static boolean isImage(View view) {
        return view instanceof ImageView || getDrawnIconBounds(view) != null;
    }

    /**
     * @return Where the first icon a RenderNext view draws itself is drawn, relative to the view,
     *         or null if it draws none or the icon has no bounds in this app version.
     */
    @Nullable
    private static RectF getDrawnIconBounds(View view) {
        for (Object unit : RenderNextElementsPatch.getDrawnUnits(view)) {
            RectF bounds = getIconBounds(view, unit);
            if (bounds != null) {
                return bounds;
            }
        }
        return null;
    }

    /**
     * @return Where the paint unit of a RenderNext view draws an icon, relative to the view,
     *         or null if it draws no image or animation, or has no bounds in this app version.
     */
    @Nullable
    private static RectF getIconBounds(View view, Object unit) {
        final boolean isAnimation = RenderNextElementsPatch.isAnimation(unit);
        if ((!isAnimation && !(unit instanceof RenderNextElementsPatch.ImagePaintUnitInterface))
                || !RenderNextElementsPatch.hasBounds(unit)) {
            return null;
        }
        RectF bounds = new RectF(RenderNextElementsPatch.getBounds(view, unit));
        if (isAnimation) {
            setAnimatedIconBounds(bounds);
        }
        return bounds.isEmpty() ? null : bounds;
    }

    /**
     * @return Where the icon is drawn in its view, see {@link #findIcon(View)}. The whole view,
     *         unless it is an animation, or a RenderNext view, which draws the icon in a part of it,
     *         such as above the label.
     */
    private static RectF getIconBounds(View icon) {
        RectF bounds = getDrawnIconBounds(icon);
        if (bounds == null) {
            bounds = new RectF(0, 0, icon.getWidth(), icon.getHeight());
            if (icon instanceof LottieAnimationView) {
                setAnimatedIconBounds(bounds);
            }
        }
        return bounds;
    }

    /**
     * Changes the bounds of an animation to the bounds of the icon it replaces, such as when a Short is liked.
     * The app draws the animation twice as large as the icon and centered on it.
     */
    private static void setAnimatedIconBounds(RectF animation) {
        animation.inset(animation.width() / 4, animation.height() / 4);
    }

    private static boolean extendsPastParent(View view, View parent) {
        return view.getLeft() < 0 || view.getTop() < 0
                || view.getRight() > parent.getWidth() || view.getBottom() > parent.getHeight();
    }

    private static void enterClearScreen() {
        ReelWatchFragment fragment = reelWatchFragmentRef.get();
        if (fragment == null) {
            Logger.printDebug(() -> "No Shorts fragment for the clear screen");
            return;
        }
        Logger.printDebug(() -> "Turning on the clear screen");
        fragment.patch_enterClearScreen();
    }

    private static void download() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) {
            Logger.printDebug(() -> "No video id to download");
            return;
        }
        DownloadsPatch.downloadVideoWithoutAppButton(videoId);
    }

    private static final class Column {
        private final WeakReference<ViewGroup> overlayRef;
        /** The added buttons, or null if no button is shown. */
        @Nullable
        private final LinearLayout layout;

        /** Action buttons from top to bottom, found by the last scan. The last one is the sound button. */
        private List<WeakReference<View>> buttonRefs = new ArrayList<>();
        /** Icon of the topmost action button, which the added buttons are placed above. */
        private WeakReference<View> topIconRef = new WeakReference<>(null);
        /**
         * The RenderNext view that draws all action buttons itself, if they have no views of their own,
         * as RenderNext only makes views for some nodes of an element, depending on the Short.
         */
        private WeakReference<View> drawnButtonsRef = new WeakReference<>(null);
        /** The footer of the overlay found by the last scan, which the added buttons are placed in without action buttons. */
        private WeakReference<View> footerRef = new WeakReference<>(null);
        /**
         * Children of the parent of the action buttons with the buttons above the sound button,
         * from top to bottom. Without labels, they are moved down closer together.
         */
        private List<WeakReference<View>> cellRefs = new ArrayList<>();
        /** How far each cell is moved down. */
        private int[] cellMoves = new int[0];
        /**
         * Distance between the tops of the icons of the closest action buttons, or 0 if unknown.
         * The added buttons are the same distance apart.
         */
        private int pitch;
        /** Translations of the moved cells before they were moved, and the translations they were given. */
        private final Map<View, float[]> shifts = new WeakHashMap<>();

        /** The view count, the bottommost cell of the layout, or null if it is not shown. */
        @Nullable
        private final ViewGroup viewCountCell;
        @Nullable
        private final TextView viewCountLabel;
        /**
         * The Short the overlay showed when it was last shown in full while the Short played,
         * or null if not known. The view count is of this Short.
         */
        @Nullable
        private String viewCountVideoId;
        /** The action buttons when {@link #viewCountVideoId} was set. If they change, the overlay shows another Short. */
        private int viewCountButtonsKey;
        private final Rect visibleRect = new Rect();

        Column(ViewGroup overlay) {
            overlayRef = new WeakReference<>(overlay);
            Context context = overlay.getContext();
            if (isViewCountShown()) {
                // Not a button. The label is the count, so it is shown even if the labels are hidden.
                // While the count is fetched it is as high as a line of text, so the buttons above do not move.
                viewCountLabel = createLabel(context, VIEW_COUNT_LOADING);
                viewCountCell = createCell(context, VIEW_COUNT_ICON, viewCountLabel);
            } else {
                viewCountLabel = null;
                viewCountCell = null;
            }
            layout = createLayout(context, viewCountCell);
            if (layout != null) {
                overlay.addView(layout, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.START
                ));
            }
        }

        @Nullable
        private static LinearLayout createLayout(Context context, @Nullable View viewCountCell) {
            if (!isPatchIncluded()) {
                return null;
            }
            LinearLayout layout = new LinearLayout(context);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setGravity(Gravity.CENTER_HORIZONTAL);
            // Invisible and not gone, so the size is known before it is shown.
            layout.setVisibility(View.INVISIBLE);

            for (ActionButton button : BUTTONS) {
                if (button.isShown().getAsBoolean()) {
                    layout.addView(createButtonCell(context, button));
                }
            }
            if (viewCountCell != null) {
                layout.addView(viewCountCell);
            }
            return layout.getChildCount() == 0 ? null : layout;
        }

        /**
         * @return The button: its icon, and its label unless the labels are hidden. It has a ripple when clicked.
         */
        private static LinearLayout createButtonCell(Context context, ActionButton button) {
            final String label = str(button.labelKey());
            LinearLayout cell = createCell(context, button.iconName(), HIDE_LABELS ? null : createLabel(context, label));
            cell.setContentDescription(label);
            cell.setOnClickListener(v -> button.onClick().run());

            TypedValue background = new TypedValue();
            if (context.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, background, true)) {
                cell.setBackgroundResource(background.resourceId);
            }
            return cell;
        }

        /**
         * @return A cell with the icon, and the label below it.
         */
        private static LinearLayout createCell(Context context, String iconName, @Nullable TextView label) {
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            // The icon at the top, the same as the action buttons that are the same distance apart.
            cell.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            cell.setMinimumWidth(MIN_CELL_WIDTH);
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            cell.addView(createIcon(context, iconName), new LinearLayout.LayoutParams(ICON_SIZE, ICON_SIZE));

            if (label != null) {
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );
                labelParams.topMargin = LABEL_TOP_MARGIN;
                labelParams.bottomMargin = BUTTON_GAP;
                cell.addView(label, labelParams);
            }
            return cell;
        }

        private static ImageView createIcon(Context context, String iconName) {
            ImageView icon = new ImageView(context);
            Drawable drawable = ResourceUtils.getDrawable(iconName);
            if (drawable != null) {
                drawable = drawable.mutate();
                drawable.setTint(Color.WHITE);
                icon.setImageDrawable(drawable);
            }
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            return icon;
        }

        /**
         * @return A label in the style of the labels of the action buttons.
         */
        private static TextView createLabel(Context context, String label) {
            TextView text = new TextView(context);
            text.setText(label);
            text.setTextColor(Color.WHITE);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SIZE_SP);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setMaxLines(2);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setGravity(Gravity.CENTER_HORIZONTAL);
            text.setShadowLayer(LABEL_SHADOW_RADIUS, 0, LABEL_SHADOW_DY, LABEL_SHADOW_COLOR);
            return text;
        }

        /**
         * @param clearScreen If the clear screen is on, which hides the action buttons and so the added buttons.
         */
        void update(boolean scan, boolean clearScreen) {
            ViewGroup overlay = overlayRef.get();
            if (overlay == null || !overlay.isAttachedToWindow()) {
                return;
            }

            List<View> buttons = getButtons(overlay);
            View footer = footerRef.get();
            if (scan || buttons == null || (buttons.isEmpty() && (footer == null || isOutside(overlay, footer)))) {
                // The buttons are found where the app placed them.
                restore();
                footer = findFooter(overlay);
                footerRef = new WeakReference<>(footer);
                List<View> found = findActionButtons(overlay, footer);
                // If no buttons are found, such as while the app animates them, the last ones are kept.
                if (!found.isEmpty() || buttons == null) {
                    buttons = found;
                }
                setButtons(overlay, buttons);
                drawnButtonsRef = new WeakReference<>(buttons.isEmpty() ? findDrawnButtons(overlay, footer) : null);
            }
            View drawnButtons = drawnButtonsRef.get();
            List<RectF> drawnIcons = drawnButtons == null || isOutside(overlay, drawnButtons)
                    ? List.of()
                    : getDrawnIcons(overlay, drawnButtons);

            for (int i = 0, count = cellRefs.size(); i < count; i++) {
                View cell = cellRefs.get(i).get();
                if (cell != null) {
                    shift(cell, cellMoves[i]);
                }
            }

            if (layout == null) {
                return;
            }
            if (viewCountCell != null && viewCountLabel != null) {
                updateViewCount(viewCountCell, viewCountLabel, overlay,
                        drawnIcons.isEmpty() ? buttons : List.of(drawnButtons), footer);
            }
            if (clearScreen) {
                hideLayout();
                return;
            }
            if (!drawnIcons.isEmpty()) {
                RectF topIcon = drawnIcons.get(0);
                // The action buttons end at the side of the overlay, with their icons in the center.
                showAbove(layout, topIcon, Math.round(2 * (overlay.getWidth() - topIcon.centerX())),
                        getPitch(drawnIcons), getVisibleAlpha(overlay, drawnButtons));
                return;
            }
            if (buttons.isEmpty()) {
                if (footer == null || !ShortsFilter.areAllShortsActionButtonsHidden()) {
                    hideLayout();
                    return;
                }
                // Where the action buttons would be: at the side, ending at the bottom of the footer
                // above the seekbar, the same as the bottommost action button.
                setCellSizes(layout, HIDDEN_ACTION_BUTTONS_CELL_WIDTH, 0, ICON_SIZE);
                final float y = Math.round(getPositionInOverlay(overlay, footer)[1]
                        + footer.getHeight() - layout.getHeight());
                show(layout, overlay.getWidth() - layout.getWidth(), y, getVisibleAlpha(overlay, footer));
                return;
            }

            View topButton = buttons.get(0);
            View topIcon = topIconRef.get();
            if (topIcon == null) {
                hideLayout();
                return;
            }
            showAbove(layout, getIconInOverlay(overlay, topIcon), topButton.getWidth(), pitch,
                    getVisibleAlpha(overlay, topButton));
        }

        /**
         * Shows the layout above the icon of the topmost action button, where it is drawn now.
         */
        private void showAbove(LinearLayout layout, RectF iconBounds, int buttonWidth, int pitch, float alpha) {
            // Cells as wide as the action buttons, so the labels end the same distance from the side,
            // and at least as high as the distance between them while still growing for wrapped labels.
            setCellSizes(layout, Math.max(MIN_CELL_WIDTH, buttonWidth), Math.max(0, pitch),
                    iconBounds.height() > 0 ? Math.round(iconBounds.height()) : ICON_SIZE);

            final float x = Math.round(iconBounds.centerX() - layout.getWidth() / 2f);
            final float y = Math.round(iconBounds.top - (pitch > 0 || !HIDE_LABELS ? 0 : BUTTON_GAP) - layout.getHeight());
            show(layout, x, y, alpha);
        }

        /**
         * Shows the view count of the Short of the overlay.
         * <p>
         * The Shorts player keeps the overlays of the Shorts next to the one shown, and reuses them for other Shorts.
         * The Short of an overlay is known while it is shown in full, as the Short that plays.
         * It stays known while the overlay shows the same action buttons.
         */
        private void updateViewCount(View cell, TextView label, ViewGroup overlay,
                                     List<View> buttons, @Nullable View footer) {
            final int key = getButtonsKey(buttons, footer);
            boolean known = false;
            // The id is empty until a starting video is known. The last Short is then still of its overlay.
            String videoId = VideoInformation.isShortsPlayerInFront() ? VideoInformation.getLoadedVideoId() : "";
            if (!videoId.isEmpty()) {
                if (!videoId.equals(playingVideoId)) {
                    playingVideoId = videoId;
                    playingColumnRef = new WeakReference<>(null);
                    // Try a failed request again each time the Short starts.
                    viewCounts.remove(videoId, VIEW_COUNT_UNAVAILABLE);
                }
                if (isShownInFull(overlay) && isPlayingColumnFree()) {
                    playingColumnRef = new WeakReference<>(this);
                    viewCountVideoId = videoId;
                    viewCountButtonsKey = key;
                    known = true;
                }
            }
            if (!known && key != viewCountButtonsKey) {
                viewCountVideoId = null;
            }

            String count = viewCountVideoId == null
                    ? VIEW_COUNT_LOADING
                    : getViewCount(viewCountVideoId, overlay::invalidate);
            if (count.equals(VIEW_COUNT_UNAVAILABLE)) {
                cell.setVisibility(View.GONE);
                return;
            }
            cell.setVisibility(View.VISIBLE);
            if (!count.contentEquals(label.getText())) {
                label.setText(count);
                cell.setContentDescription(count);
            }
        }

        /**
         * @return If the Short that plays can be of this overlay: it is not of another overlay that is still kept.
         *         A Short that played on while its overlay was scrolled away, until the next Short loads,
         *         is of that overlay.
         */
        private boolean isPlayingColumnFree() {
            Column column = playingColumnRef.get();
            if (column == null || column == this) {
                return true;
            }
            ViewGroup overlay = column.overlayRef.get();
            return overlay == null || !overlay.isAttachedToWindow();
        }

        /**
         * @return If no part of the overlay is off the screen, such as while it is scrolled to another Short.
         */
        private boolean isShownInFull(ViewGroup overlay) {
            return overlay.getGlobalVisibleRect(visibleRect)
                    && visibleRect.width() >= overlay.getWidth() && visibleRect.height() >= overlay.getHeight();
        }

        /**
         * @return A hash of the action buttons and their descriptions or texts, which tell the like and comment
         *         counts of the Short.
         */
        private static int getButtonsKey(List<View> buttons, @Nullable View footer) {
            int key = System.identityHashCode(footer);
            for (View button : buttons) {
                CharSequence description = button.getContentDescription();
                key = 31 * key + System.identityHashCode(button);
                // A RenderNext view that draws all action buttons has no description, but draws the counts.
                key = 31 * key + (description == null
                        ? ElementHostsPatch.getTexts(button).toString()
                        : description.toString()).hashCode();
            }
            return key;
        }

        private static void setCellSizes(LinearLayout layout, int cellWidth, int minCellHeight, int iconSize) {
            for (int i = 0, count = layout.getChildCount(); i < count; i++) {
                ViewGroup cell = (ViewGroup) layout.getChildAt(i);
                if (cell.getMinimumHeight() != minCellHeight) {
                    cell.setMinimumHeight(minCellHeight);
                }
                ViewGroup.LayoutParams params = cell.getLayoutParams();
                if (params.width != cellWidth || params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    params.width = cellWidth;
                    params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    cell.setLayoutParams(params);
                }
                View icon = cell.getChildAt(0);
                ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
                if (iconParams.width != iconSize || iconParams.height != iconSize) {
                    iconParams.width = iconSize;
                    iconParams.height = iconSize;
                    icon.setLayoutParams(iconParams);
                }
            }
        }

        private void show(LinearLayout layout, float x, float y, float alpha) {
            if (alpha <= MIN_VISIBLE_ALPHA || !layout.isLaidOut() || y < 0) {
                hideLayout();
                return;
            }
            if (layout.getX() != x) {
                layout.setX(x);
            }
            if (layout.getY() != y) {
                layout.setY(y);
            }
            if (layout.getAlpha() != alpha) {
                layout.setAlpha(alpha);
            }
            if (layout.getVisibility() != View.VISIBLE) {
                layout.setVisibility(View.VISIBLE);
            }
        }

        private void hideLayout() {
            if (layout != null && layout.getVisibility() != View.INVISIBLE) {
                layout.setVisibility(View.INVISIBLE);
            }
        }

        /**
         * @return The action buttons of the last scan, or null if any is no longer in the overlay
         *         or the icon of the topmost one was replaced.
         */
        @Nullable
        private List<View> getButtons(ViewGroup overlay) {
            List<View> buttons = new ArrayList<>(buttonRefs.size());
            for (WeakReference<View> ref : buttonRefs) {
                View button = ref.get();
                if (button == null || isOutside(overlay, button)) {
                    return null;
                }
                buttons.add(button);
            }
            if (!buttons.isEmpty()) {
                // The app replaces the icon of the like button when it is liked or unliked.
                View topButton = buttons.get(0);
                View topIcon = topIconRef.get();
                if (topIcon == null || (topIcon != topButton && isOutside(topButton, topIcon))) {
                    return null;
                }
            }
            return buttons;
        }

        private void setButtons(ViewGroup overlay, List<View> buttons) {
            List<WeakReference<View>> refs = new ArrayList<>(buttons.size());
            for (View button : buttons) {
                refs.add(new WeakReference<>(button));
            }
            buttonRefs = refs;
            topIconRef = new WeakReference<>(buttons.isEmpty() ? null : findIcon(buttons.get(0)));
            findCells(overlay, buttons);

            List<RectF> icons = new ArrayList<>(buttons.size());
            for (int i = 0, count = buttons.size(); i < count; i++) {
                RectF icon = getIconInOverlay(overlay, findIcon(buttons.get(i)));
                icon.offset(0, i < cellMoves.length ? cellMoves[i] : 0);
                icons.add(icon);
            }
            pitch = getPitch(icons);
        }

        /**
         * @param icons Icons of the action buttons, from top to bottom.
         * @return Distance between the centers of the closest icons, or 0 if unknown.
         */
        private static int getPitch(List<RectF> icons) {
            int pitch = 0;
            for (int i = 1, count = icons.size(); i < count; i++) {
                final int distance = Math.round(icons.get(i).centerY() - icons.get(i - 1).centerY());
                if (distance >= ICON_SIZE && (pitch == 0 || distance < pitch)) {
                    pitch = distance;
                }
            }
            return pitch;
        }

        /**
         * @return The RenderNext view that draws the most icons of action buttons itself, or null if none is found.
         */
        @Nullable
        private static View findDrawnButtons(ViewGroup overlay, @Nullable View footer) {
            View[] found = {null};
            int[] foundIcons = {0};
            findDrawnButtons(overlay, overlay, found, foundIcons);
            return foundIcons[0] >= MIN_ACTION_BUTTONS
                    || (found[0] != null && isInFooter(footer, List.of(found[0])))
                    ? found[0]
                    : null;
        }

        private static void findDrawnButtons(ViewGroup overlay, ViewGroup group, View[] found, int[] foundIcons) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) {
                    continue;
                }
                final int icons = getDrawnIcons(overlay, child).size();
                if (icons > foundIcons[0]) {
                    found[0] = child;
                    foundIcons[0] = icons;
                }
                if (child instanceof ViewGroup childGroup) {
                    findDrawnButtons(overlay, childGroup, found, foundIcons);
                }
            }
        }

        /**
         * @return Where the RenderNext view draws the icons of action buttons itself in the overlay,
         *         from top to bottom. Empty if it draws none or is not a RenderNext view.
         */
        private static List<RectF> getDrawnIcons(ViewGroup overlay, View view) {
            List<RectF> icons = new ArrayList<>();
            List<Object> units = RenderNextElementsPatch.getDrawnUnits(view);
            if (units.isEmpty()) {
                return icons;
            }
            float[] position = getPositionInOverlay(overlay, view);
            for (Object unit : units) {
                RectF icon = getIconBounds(view, unit);
                if (icon == null || (RenderNextElementsPatch.isAnimation(unit) && !isAnimatedIcon(view))) {
                    continue;
                }
                icon.offset(position[0], position[1]);
                if (icon.left >= overlay.getWidth() - MAX_ACTION_BUTTON_WIDTH
                        && icon.right <= overlay.getWidth()
                        && icon.height() <= MAX_ACTION_BUTTON_HEIGHT
                        && icon.top >= overlay.getHeight() * ACTION_BUTTONS_MIN_TOP_FRACTION
                        && icon.bottom <= overlay.getHeight()) {
                    icons.add(icon);
                }
            }
            icons.sort(Comparator.comparingDouble(icon -> icon.top));
            return icons;
        }

        /**
         * @return If the RenderNext view draws the animated icon of an action button. Other animations
         *         are not icons, such as the hearts that rise from the like button of some Shorts.
         */
        private static boolean isAnimatedIcon(View view) {
            String keyPath = RenderNextElementsPatch.getElementKeyPath(view);
            return keyPath != null && keyPath.startsWith(ANIMATED_ICON_KEY);
        }

        /**
         * Without labels, finds the children of the parent of all action buttons that hold the buttons
         * above the sound button, and how far they are moved down.
         * Without them, the buttons are not moved.
         */
        private void findCells(ViewGroup overlay, List<View> buttons) {
            cellRefs = new ArrayList<>();
            cellMoves = new int[0];
            final int count = buttons.size();
            if (!HIDE_LABELS || count < MIN_ACTION_BUTTONS) {
                return;
            }

            // Ancestors of the first button, from the button up to the overlay.
            View topButton = buttons.get(0);
            List<View> chain = new ArrayList<>();
            for (View current = topButton; current != null && current != overlay; current = getParentView(current)) {
                chain.add(current);
            }
            int commonIndex = 0;
            for (int i = 1; i < count; i++) {
                View ancestor = buttons.get(i);
                while (ancestor != null && !chain.contains(ancestor)) {
                    View parent = getParentView(ancestor);
                    ancestor = parent != overlay ? parent : null;
                }
                if (ancestor == null) {
                    return;
                }
                commonIndex = Math.max(commonIndex, chain.indexOf(ancestor));
            }
            View container = chain.get(commonIndex);
            if (buttons.contains(container)) {
                return;
            }

            List<View> cells = new ArrayList<>(count);
            for (View button : buttons) {
                View cell = button;
                while (cell != null && cell.getParent() != container) {
                    cell = getParentView(cell);
                }
                if (cell == null || cells.contains(cell)) {
                    // Two buttons in one child cannot be moved apart.
                    return;
                }
                cells.add(cell);
            }

            // The icon and label of a button are centered in it, so they end as far above its bottom
            // as the icon starts below its top. Moved down from the sound button up,
            // the icons and labels are the same distance apart.
            // Of some Shorts the button is only the icon, and the count is another element of the cell below it.
            int[] moves = new int[count - 1];
            int nextTop = getContentTop(overlay, buttons.get(count - 1));
            for (int i = count - 2; i >= 0; i--) {
                View button = buttons.get(i);
                final int buttonTop = Math.round(getPositionInOverlay(overlay, button)[1]);
                RectF icon = getIconInOverlay(overlay, findIcon(button));
                final int top = Math.round(icon.top);
                final int bottom = Math.max(getTextsBottom(overlay, cells.get(i)), Math.max(Math.round(icon.bottom),
                        buttonTop + button.getHeight() - (top - buttonTop)));
                moves[i] = Math.max(0, nextTop - BUTTON_GAP - bottom);
                nextTop = top + moves[i];
            }

            List<WeakReference<View>> refs = new ArrayList<>(count - 1);
            for (int i = 0; i < count - 1; i++) {
                refs.add(new WeakReference<>(cells.get(i)));
            }
            cellRefs = refs;
            cellMoves = moves;
        }

        /**
         * @return The top of the icon of the button in the overlay.
         */
        private static int getContentTop(ViewGroup overlay, View button) {
            return Math.round(getIconInOverlay(overlay, findIcon(button)).top);
        }

        /**
         * @return The bottom in the overlay of the bottommost text that is drawn in the view, or 0 if it has none.
         */
        private static int getTextsBottom(ViewGroup overlay, View view) {
            int bottom = 0;
            if (view.getVisibility() != View.VISIBLE) {
                return bottom;
            }
            for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(view)) {
                if (!text.text().toString().isBlank()) {
                    bottom = Math.max(bottom,
                            Math.round(getPositionInOverlay(overlay, view)[1]) + text.bounds().bottom);
                }
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    bottom = Math.max(bottom, getTextsBottom(overlay, group.getChildAt(i)));
                }
            }
            return bottom;
        }

        /**
         * @return Where the icon is drawn in the overlay now, see {@link #findIcon(View)}.
         */
        private static RectF getIconInOverlay(ViewGroup overlay, View icon) {
            float[] position = getPositionInOverlay(overlay, icon);
            RectF bounds = getIconBounds(icon);
            bounds.offset(position[0], position[1]);
            return bounds;
        }

        private void shift(View cell, float move) {
            final float translation = cell.getTranslationY();
            float[] shift = shifts.get(cell);
            if (shift == null) {
                shift = new float[]{translation, Float.NaN};
                shifts.put(cell, shift);
            } else if (translation != shift[1]) {
                // The app changed the translation.
                shift[0] = translation;
            }
            final float target = shift[0] + move;
            if (translation != target) {
                cell.setTranslationY(target);
            }
            shift[1] = target;
        }

        /**
         * Puts the action buttons back where the app placed them.
         */
        private void restore() {
            if (shifts.isEmpty()) {
                return;
            }
            for (Map.Entry<View, float[]> entry : shifts.entrySet()) {
                View cell = entry.getKey();
                float[] shift = entry.getValue();
                if (cell.getTranslationY() == shift[1]) {
                    cell.setTranslationY(shift[0]);
                }
            }
            shifts.clear();
        }

        /**
         * @return The action buttons from top to bottom, or an empty list if they are not found.
         */
        private List<View> findActionButtons(ViewGroup overlay, @Nullable View footer) {
            List<View> buttons = new ArrayList<>();
            final int overlayWidth = overlay.getWidth();
            final int overlayHeight = overlay.getHeight();
            if (overlayWidth <= 0 || overlayHeight <= 0) {
                return buttons;
            }
            collectActionButtons(overlay, 0, 0, overlayWidth, overlayHeight, buttons);
            if (buttons.size() < MIN_ACTION_BUTTONS && !isInFooter(footer, buttons)) {
                buttons.clear();
                return buttons;
            }
            buttons.sort(Comparator.comparingDouble(button -> getPositionInOverlay(overlay, button)[1]));
            return buttons;
        }

        private void collectActionButtons(ViewGroup group, int offsetX, int offsetY,
                                          int overlayWidth, int overlayHeight, List<View> buttons) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child == layout || child.getVisibility() != View.VISIBLE) {
                    continue;
                }
                final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
                final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());

                if (isActionButton(child, left, top, overlayWidth, overlayHeight)) {
                    buttons.add(child);
                    // Views inside a button are part of it.
                    continue;
                }
                if (child instanceof ViewGroup childGroup) {
                    collectActionButtons(childGroup,
                            left - child.getScrollX(), top - child.getScrollY(),
                            overlayWidth, overlayHeight, buttons);
                }
            }
        }

        private static boolean isActionButton(View view, int left, int top, int overlayWidth, int overlayHeight) {
            final int width = view.getWidth();
            final int height = view.getHeight();
            return width > 0 && width <= MAX_ACTION_BUTTON_WIDTH
                    && height >= MIN_ACTION_BUTTON_HEIGHT && height <= MAX_ACTION_BUTTON_HEIGHT
                    && left + width >= overlayWidth - ACTION_BUTTON_END && left >= overlayWidth / 2
                    && top >= overlayHeight * ACTION_BUTTONS_MIN_TOP_FRACTION && top + height <= overlayHeight
                    && isButton(view);
        }

        private static boolean isInFooter(@Nullable View footer, List<View> buttons) {
            if (footer == null || buttons.isEmpty()) {
                return false;
            }
            for (View button : buttons) {
                if (isOutside(footer, button)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean isOutside(View ancestor, View view) {
            for (View parent = getParentView(view); parent != null; parent = getParentView(parent)) {
                if (parent == ancestor) {
                    return false;
                }
            }
            return true;
        }

        /**
         * @return The alpha the view is drawn with in the overlay, or 0 if it is not drawn.
         */
        private static float getVisibleAlpha(ViewGroup overlay, View view) {
            float alpha = 1;
            View current = view;
            while (current != null && current != overlay) {
                if (current.getVisibility() != View.VISIBLE) {
                    return 0;
                }
                alpha *= current.getAlpha();
                current = getParentView(current);
            }
            return current == overlay ? alpha : 0;
        }

        /**
         * @return The position of the view in the overlay, as it is drawn now.
         */
        private static float[] getPositionInOverlay(ViewGroup overlay, View view) {
            float x = 0;
            float y = 0;
            View current = view;
            while (current != null && current != overlay) {
                x += current.getLeft() + current.getTranslationX();
                y += current.getTop() + current.getTranslationY();
                View parent = getParentView(current);
                if (parent != null) {
                    x -= parent.getScrollX();
                    y -= parent.getScrollY();
                }
                current = parent;
            }
            return new float[]{x, y};
        }
    }
}
