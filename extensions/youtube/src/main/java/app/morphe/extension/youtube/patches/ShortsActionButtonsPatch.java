/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;

/**
 * Adds buttons to the Shorts player: the clear screen of the Shorts player menu, and a download button.
 * <p>
 * The buttons are views on top of the overlay of the Short, placed below the menu button at the top right
 * of the Shorts header, or above the topmost action button if the header has no menu button.
 * Without labels, the action buttons are moved closer together.
 * <p>
 * Also hides the labels of the action buttons, other than the like and comment counts.
 */
@SuppressWarnings("unused")
public final class ShortsActionButtonsPatch {

    private static final String CLEAR_SCREEN_ICON = "gs_expand_content_vd_theme_24";

    private static final int ICON_SIZE_DP = 28;
    private static final int MIN_CELL_WIDTH_DP = 48;
    private static final int CELL_PADDING_DP = 6;
    /** Distance between the tops of the action buttons without labels. */
    private static final int LABELLESS_PITCH_DP = 50;
    private static final int LABEL_TEXT_SIZE_SP = 12;

    /** An action button ends this close to the right side of the overlay. */
    private static final int ACTION_BUTTON_END_DP = 48;
    private static final int MAX_ACTION_BUTTON_WIDTH_DP = 110;
    private static final int MIN_ACTION_BUTTON_HEIGHT_DP = 28;
    private static final int MAX_ACTION_BUTTON_HEIGHT_DP = 140;
    /** The action buttons are in the lower part of the Short. */
    private static final float ACTION_BUTTONS_MIN_TOP_FRACTION = 0.25f;
    /** Like, dislike, comment, share, remix and sound: other views at the right side are fewer. */
    private static final int MIN_ACTION_BUTTONS = 3;

    private static final long SCAN_INTERVAL_MILLISECONDS = 250;

    /** The menu button of the Shorts header is at the top right of the window. */
    private static final float HEADER_MAX_TOP_FRACTION = 0.2f;
    private static final int HEADER_BUTTON_END_DP = 40;
    private static final int MIN_HEADER_BUTTON_SIZE_DP = 24;
    private static final int MAX_HEADER_BUTTON_SIZE_DP = 80;
    /** Rows below the header, such as the feed filter chips shown while paused. */
    private static final float MIN_HEADER_ROW_WIDTH_FRACTION = 0.6f;
    private static final int MAX_HEADER_ROW_HEIGHT_DP = 80;
    private static final int MAX_HEADER_ROW_GAP_DP = 72;
    private static final int HEADER_GAP_DP = 4;

    /** Tag of the views of this patch, which are not buttons or rows of the app. */
    private static final Object OWN_VIEW_TAG = new Object();

    /** Menu button of the Shorts header that the buttons are placed below, found by the last scan. */
    private static WeakReference<View> headerButtonRef = new WeakReference<>(null);
    /** Rows right below the header, which the buttons are placed below while they are shown. */
    private static List<WeakReference<View>> headerRowRefs = new ArrayList<>();

    /** The Shorts fragment that started playback last, which the clear screen is turned on for. */
    private static WeakReference<Object> reelWatchFragmentRef = new WeakReference<>(null);

    /** Roots of the Shorts fragments with a listener. */
    private static final Map<View, Boolean> roots = new WeakHashMap<>();

    /** Columns of buttons, by the overlay of the Short they are in. */
    private static final Map<ViewGroup, Column> columns = new WeakHashMap<>();

    private static int overlayContainerId;

    private static final boolean HIDE_LABELS = Settings.SHORTS_HIDE_ACTION_BUTTON_LABELS.get();

    /** Labels that were hidden, to log each label once. */
    private static final Map<String, Boolean> hiddenLabels = Utils.createSizeRestrictedMap(20, true);

    private ShortsActionButtonsPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isClearScreenIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Turns on the clear screen of a Shorts fragment, the same as its item in the Shorts player menu.
     */
    @SuppressWarnings("unused")
    private static void enterClearScreen(Object fragment) {
        // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Called when a Litho text is created. Hides the labels of the Shorts action buttons.
     * The like and comment counts are kept.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            if (!HIDE_LABELS || text == null || text.length() == 0) {
                return text;
            }
            StringBuilder path = contextInterface.patch_getPathBuilder();
            if (!Utils.contains(path, "shorts_action_bar.e") && !Utils.contains(path, "reel_action_bar.e")) {
                return text;
            }
            for (int i = 0, length = text.length(); i < length; i++) {
                if (Character.isDigit(text.charAt(i))) {
                    return text;
                }
            }
            String label = text.toString();
            if (hiddenLabels.put(label, Boolean.TRUE) == null) {
                Logger.printDebug(() -> "Hiding Shorts action button label: " + label);
            }
            return "";
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return text;
    }

    private static boolean showClearScreenButton() {
        return isClearScreenIncluded() && Settings.SHORTS_CLEAR_SCREEN_BUTTON.get();
    }

    private static boolean showDownloadButton() {
        return ShortsDownloadButton.isPatchIncluded()
                && Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.get()
                && Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.isAvailable();
    }

    /**
     * Injection point. Called when a Shorts fragment starts playback.
     */
    public static void setReelWatchFragment(Object fragment) {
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
            if (!showClearScreenButton() && !showDownloadButton()) {
                return;
            }
            if (overlayContainerId == 0) {
                overlayContainerId = ResourceUtils.getIdIdentifier("reel_player_overlay_container");
                if (overlayContainerId == 0) {
                    Logger.printDebug(() -> "Shorts overlay container id not found");
                    return;
                }
            }

            roots.put(root, Boolean.TRUE);
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                private long lastScan;

                @Override
                public boolean onPreDraw() {
                    try {
                        final long now = System.currentTimeMillis();
                        final boolean scan = now - lastScan >= SCAN_INTERVAL_MILLISECONDS;
                        if (scan) {
                            lastScan = now;
                            attachColumns(root);
                            findHeader(root.getRootView());
                        }
                        for (Column column : columns.values()) {
                            column.update(scan);
                        }
                    } catch (Exception ex) {
                        Logger.printException(() -> "onPreDraw failure", ex);
                    }
                    return true;
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsViewCreated failure", ex);
        }
    }

    private static void attachColumns(ViewGroup root) {
        List<ViewGroup> overlays = new ArrayList<>();
        findOverlays(root, overlays);
        for (ViewGroup overlay : overlays) {
            if (!columns.containsKey(overlay)) {
                columns.put(overlay, new Column(overlay));
                Logger.printDebug(() -> "Shorts action buttons added to an overlay, overlays: " + columns.size());
            }
        }
    }

    private static void findOverlays(ViewGroup group, List<ViewGroup> overlays) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == overlayContainerId && child instanceof FrameLayout overlay) {
                overlays.add(overlay);
            } else if (child instanceof ViewGroup childGroup) {
                findOverlays(childGroup, overlays);
            }
        }
    }

    /**
     * Finds the menu button at the top right of the Shorts header, and the rows right below the header.
     */
    private static void findHeader(View window) {
        final int width = window.getWidth();
        final int height = window.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        Context context = window.getContext();
        View[] button = new View[1];
        int[] buttonBounds = new int[4];
        if (window instanceof ViewGroup group) {
            findHeaderButton(group, 0, 0, width, height, dp(context, HEADER_BUTTON_END_DP),
                    dp(context, MIN_HEADER_BUTTON_SIZE_DP), dp(context, MAX_HEADER_BUTTON_SIZE_DP),
                    button, buttonBounds);
        }
        headerButtonRef = new WeakReference<>(button[0]);

        List<View> rows = new ArrayList<>();
        if (button[0] != null && window instanceof ViewGroup group) {
            final int buttonBottom = buttonBounds[1] + buttonBounds[3];
            findHeaderRows(group, 0, 0, Math.round(width * MIN_HEADER_ROW_WIDTH_FRACTION),
                    dp(context, MAX_HEADER_ROW_HEIGHT_DP), buttonBottom - dp(context, 8),
                    buttonBottom + dp(context, MAX_HEADER_ROW_GAP_DP), rows);
        }
        List<WeakReference<View>> refs = new ArrayList<>(rows.size());
        for (View row : rows) {
            refs.add(new WeakReference<>(row));
        }
        headerRowRefs = refs;
    }

    private static void findHeaderButton(ViewGroup group, int offsetX, int offsetY, int width, int height,
                                         int buttonEnd, int minSize, int maxSize,
                                         View[] button, int[] buttonBounds) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getTag() == OWN_VIEW_TAG) {
                continue;
            }
            final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
            final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());
            final int childWidth = child.getWidth();
            final int childHeight = child.getHeight();
            if (top > height * HEADER_MAX_TOP_FRACTION || left >= width || top + childHeight <= 0) {
                continue;
            }

            if (top >= 0 && childWidth >= minSize && childWidth <= maxSize
                    && childHeight >= minSize && childHeight <= maxSize
                    && left + childWidth >= width - buttonEnd && left + childWidth <= width + buttonEnd
                    && (child.isClickable() || Utils.isNotEmpty(child.getContentDescription()))) {
                // The topmost, then the rightmost.
                if (button[0] == null || top < buttonBounds[1]
                        || (top == buttonBounds[1] && left > buttonBounds[0])) {
                    button[0] = child;
                    buttonBounds[0] = left;
                    buttonBounds[1] = top;
                    buttonBounds[2] = childWidth;
                    buttonBounds[3] = childHeight;
                }
                // Views inside a button are part of it.
                continue;
            }
            if (child instanceof ViewGroup childGroup) {
                findHeaderButton(childGroup, left - child.getScrollX(), top - child.getScrollY(),
                        width, height, buttonEnd, minSize, maxSize, button, buttonBounds);
            }
        }
    }

    private static void findHeaderRows(ViewGroup group, int offsetX, int offsetY, int minWidth, int maxHeight,
                                       int minTop, int maxTop, List<View> rows) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.01f
                    || child.getTag() == OWN_VIEW_TAG) {
                continue;
            }
            final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
            final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());
            final int childWidth = child.getWidth();
            final int childHeight = child.getHeight();
            if (top > maxTop) {
                continue;
            }
            if (top >= minTop && childWidth >= minWidth && childHeight > 0 && childHeight <= maxHeight) {
                rows.add(child);
                continue;
            }
            if (child instanceof ViewGroup childGroup) {
                findHeaderRows(childGroup, left - child.getScrollX(), top - child.getScrollY(),
                        minWidth, maxHeight, minTop, maxTop, rows);
            }
        }
    }

    /**
     * @return If the view is drawn in its window.
     */
    private static boolean isDrawn(View view) {
        if (!view.isAttachedToWindow() || !view.isShown()) {
            return false;
        }
        View current = view;
        while (current != null) {
            if (current.getAlpha() <= 0.01f) {
                return false;
            }
            ViewParent parent = current.getParent();
            current = parent instanceof View parentView ? parentView : null;
        }
        return true;
    }

    private static int dp(Context context, float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                context.getResources().getDisplayMetrics()));
    }

    private static void enterClearScreen() {
        Object fragment = reelWatchFragmentRef.get();
        if (fragment == null) {
            Logger.printDebug(() -> "No Shorts fragment for the clear screen");
            return;
        }
        Logger.printDebug(() -> "Turning on the clear screen");
        enterClearScreen(fragment);
    }

    private static void download() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) {
            return;
        }
        DownloadsPatch.downloadVideoWithoutAppButton(videoId);
    }

    private static final class Column {
        private final WeakReference<ViewGroup> overlayRef;
        private final LinearLayout layout;
        private final int actionButtonEnd;
        private final int maxActionButtonWidth;
        private final int minActionButtonHeight;
        private final int maxActionButtonHeight;
        private final int minCellWidth;
        private final int labelessPitch;
        private final int headerGap;

        /** Action buttons from top to bottom, found by the last scan. The last one is the sound button. */
        private List<WeakReference<View>> buttonRefs = new ArrayList<>();
        /**
         * Children of the parent of the action buttons with the buttons above the sound button,
         * from top to bottom. Without labels, they are moved down closer together.
         */
        private List<WeakReference<View>> cellRefs = new ArrayList<>();
        /** Tops of the cells and of the sound button in the overlay, as laid out by the app. */
        private int[] cellTops = new int[0];
        private int soundTop;
        /** Top and center of the topmost button in the overlay, as laid out by the app. */
        private int topButtonTop;
        private float centerX;
        /** Translations of the moved cells before they were moved, and the translations they were given. */
        private final Map<View, float[]> shifts = new WeakHashMap<>();

        Column(ViewGroup overlay) {
            Context context = overlay.getContext();
            overlayRef = new WeakReference<>(overlay);
            actionButtonEnd = dp(context, ACTION_BUTTON_END_DP);
            maxActionButtonWidth = dp(context, MAX_ACTION_BUTTON_WIDTH_DP);
            minActionButtonHeight = dp(context, MIN_ACTION_BUTTON_HEIGHT_DP);
            maxActionButtonHeight = dp(context, MAX_ACTION_BUTTON_HEIGHT_DP);
            minCellWidth = dp(context, MIN_CELL_WIDTH_DP);
            labelessPitch = dp(context, LABELLESS_PITCH_DP);

            layout = new LinearLayout(context);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setGravity(Gravity.CENTER_HORIZONTAL);
            layout.setVisibility(View.GONE);
            layout.setTag(OWN_VIEW_TAG);
            headerGap = dp(context, HEADER_GAP_DP);

            if (showClearScreenButton()) {
                layout.addView(createCell(context, CLEAR_SCREEN_ICON,
                        str("morphe_shorts_clear_screen_button_label"),
                        v -> enterClearScreen()));
            }
            if (showDownloadButton()) {
                layout.addView(createCell(context, ShortsDownloadButton.DOWNLOAD_ICON,
                        str("morphe_download"),
                        v -> download()));
            }

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.LEFT
            );
            overlay.addView(layout, params);
        }

        private View createCell(Context context, String iconName, String label, View.OnClickListener onClick) {
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setMinimumWidth(minCellWidth);
            final int padding = dp(context, CELL_PADDING_DP);
            cell.setPadding(0, padding, 0, HIDE_LABELS ? 0 : padding);
            if (HIDE_LABELS) {
                // The same distance as between the action buttons without labels.
                cell.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, labelessPitch));
            }
            cell.setContentDescription(label);
            cell.setOnClickListener(onClick);

            TypedValue background = new TypedValue();
            if (context.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, background, true)) {
                cell.setBackgroundResource(background.resourceId);
            }

            ImageView icon = new ImageView(context);
            Drawable drawable = ResourceUtils.getDrawable(iconName);
            if (drawable != null) {
                drawable = drawable.mutate();
                drawable.setTint(Color.WHITE);
                icon.setImageDrawable(drawable);
            }
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            final int iconSize = dp(context, ICON_SIZE_DP);
            cell.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

            if (HIDE_LABELS) {
                return cell;
            }

            TextView text = new TextView(context);
            text.setText(label);
            text.setTextColor(Color.WHITE);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SIZE_SP);
            text.setSingleLine(true);
            text.setGravity(Gravity.CENTER_HORIZONTAL);
            text.setShadowLayer(dp(context, 2), 0, dp(context, 1), 0x80000000);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            textParams.topMargin = dp(context, 2);
            cell.addView(text, textParams);
            return cell;
        }

        void update(boolean scan) {
            ViewGroup overlay = overlayRef.get();
            if (overlay == null || !overlay.isAttachedToWindow()) {
                return;
            }

            List<View> buttons = getButtons(overlay);
            if (scan || buttons.size() < MIN_ACTION_BUTTONS) {
                // The buttons are found where the app placed them.
                restore();
                buttons = findActionButtons(overlay);
                List<WeakReference<View>> refs = new ArrayList<>(buttons.size());
                for (View button : buttons) {
                    refs.add(new WeakReference<>(button));
                }
                buttonRefs = refs;
                findCells(overlay, buttons);
            }

            final int count = buttons.size();
            final float alpha = count < MIN_ACTION_BUTTONS ? 0 : getVisibleAlpha(overlay, buttons.get(count - 1));
            if (alpha <= 0.01f) {
                if (layout.getVisibility() != View.GONE) {
                    layout.setVisibility(View.GONE);
                }
                restore();
                return;
            }

            if (layout.getVisibility() != View.VISIBLE) {
                layout.setVisibility(View.VISIBLE);
            }
            if (layout.getAlpha() != alpha) {
                layout.setAlpha(alpha);
            }

            // Without labels, the buttons are moved down to the sound button, the same distance apart.
            // Moving them down keeps them inside the bounds of their parent, which cuts off what is above it.
            int top = topButtonTop;
            final int cellCount = cellRefs.size();
            if (HIDE_LABELS && cellCount > 0) {
                for (int i = 0; i < cellCount; i++) {
                    View cell = cellRefs.get(i).get();
                    if (cell == null) {
                        continue;
                    }
                    final int targetTop = soundTop - (cellCount - i) * labelessPitch;
                    final int move = Math.max(0, targetTop - cellTops[i]);
                    shift(cell, move);
                    if (i == 0) {
                        top = cellTops[0] + move;
                    }
                }
            }

            // Below the menu button of the header, or above the topmost button.
            float x = centerX - layout.getWidth() / 2f;
            float y = top - layout.getHeight();
            float[] headerPosition = getHeaderPosition(overlay);
            if (headerPosition != null) {
                x = headerPosition[0];
                y = headerPosition[1];
            }
            if (layout.getX() != x) {
                layout.setX(x);
            }
            if (layout.getY() != y) {
                layout.setY(y);
            }
        }

        /**
         * @return The position in the overlay below the menu button of the header and the rows below it,
         *         or null if there is no menu button.
         */
        @Nullable
        private float[] getHeaderPosition(ViewGroup overlay) {
            View button = headerButtonRef.get();
            if (button == null || !isDrawn(button)) {
                return null;
            }
            int[] overlayLocation = new int[2];
            overlay.getLocationInWindow(overlayLocation);
            int[] location = new int[2];
            button.getLocationInWindow(location);
            final float centerX = location[0] + button.getWidth() / 2f;
            int bottom = location[1] + button.getHeight();
            for (WeakReference<View> ref : headerRowRefs) {
                View row = ref.get();
                if (row != null && isDrawn(row)) {
                    row.getLocationInWindow(location);
                    bottom = Math.max(bottom, location[1] + row.getHeight());
                }
            }
            final float y = bottom + headerGap - overlayLocation[1];
            if (y < 0) {
                return null;
            }
            return new float[]{centerX - overlayLocation[0] - layout.getWidth() / 2f, y};
        }

        /**
         * @return The action buttons of the last scan, if they are all still in the overlay.
         */
        private List<View> getButtons(ViewGroup overlay) {
            List<View> buttons = new ArrayList<>(buttonRefs.size());
            for (WeakReference<View> ref : buttonRefs) {
                View button = ref.get();
                if (button == null || !isDescendant(overlay, button)) {
                    return new ArrayList<>();
                }
                buttons.add(button);
            }
            return buttons;
        }

        /**
         * Finds the children of the parent of all action buttons that hold the buttons above the sound button.
         * Without them, the buttons are not moved.
         */
        private void findCells(ViewGroup overlay, List<View> buttons) {
            cellRefs = new ArrayList<>();
            cellTops = new int[0];
            final int count = buttons.size();
            if (count < MIN_ACTION_BUTTONS) {
                return;
            }

            final int[] topPosition = getPositionInOverlay(overlay, buttons.get(0));
            topButtonTop = topPosition[1];
            centerX = topPosition[0] + buttons.get(0).getWidth() / 2f;
            if (!HIDE_LABELS) {
                return;
            }

            // Ancestors of the first button, from the button up to the overlay.
            List<View> chain = new ArrayList<>();
            View current = buttons.get(0);
            while (current != null && current != overlay) {
                chain.add(current);
                ViewParent parent = current.getParent();
                current = parent instanceof View parentView ? parentView : null;
            }
            int commonIndex = 0;
            for (int i = 1; i < count; i++) {
                View ancestor = buttons.get(i);
                while (ancestor != null && !chain.contains(ancestor)) {
                    ViewParent parent = ancestor.getParent();
                    ancestor = parent instanceof View parentView && parentView != overlay ? parentView : null;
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
                    ViewParent parent = cell.getParent();
                    cell = parent instanceof View parentView ? parentView : null;
                }
                if (cell == null || cells.contains(cell)) {
                    // Two buttons in one child cannot be moved apart.
                    return;
                }
                cells.add(cell);
            }

            soundTop = getPositionInOverlay(overlay, cells.get(count - 1))[1];
            int[] tops = new int[count - 1];
            List<WeakReference<View>> refs = new ArrayList<>(count - 1);
            for (int i = 0; i < count - 1; i++) {
                View cell = cells.get(i);
                tops[i] = getPositionInOverlay(overlay, cell)[1];
                refs.add(new WeakReference<>(cell));
            }
            cellTops = tops;
            cellRefs = refs;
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
        private List<View> findActionButtons(ViewGroup overlay) {
            List<View> buttons = new ArrayList<>();
            final int overlayWidth = overlay.getWidth();
            final int overlayHeight = overlay.getHeight();
            if (overlayWidth <= 0 || overlayHeight <= 0) {
                return buttons;
            }
            collectActionButtons(overlay, 0, 0, overlayWidth, overlayHeight, buttons);
            if (buttons.size() < MIN_ACTION_BUTTONS) {
                buttons.clear();
                return buttons;
            }
            List<int[]> tops = new ArrayList<>();
            for (View button : buttons) {
                tops.add(new int[]{getPositionInOverlay(overlay, button)[1]});
            }
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < buttons.size(); i++) {
                order.add(i);
            }
            order.sort((a, b) -> Integer.compare(tops.get(a)[0], tops.get(b)[0]));
            List<View> sorted = new ArrayList<>(buttons.size());
            for (int index : order) {
                sorted.add(buttons.get(index));
            }
            return sorted;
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
                final int width = child.getWidth();
                final int height = child.getHeight();

                if (isActionButton(child, left, top, width, height, overlayWidth, overlayHeight)) {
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

        private boolean isActionButton(View view, int left, int top, int width, int height,
                                       int overlayWidth, int overlayHeight) {
            if (width <= 0 || width > maxActionButtonWidth
                    || height < minActionButtonHeight || height > maxActionButtonHeight) {
                return false;
            }
            if (left + width < overlayWidth - actionButtonEnd || left < overlayWidth / 2) {
                return false;
            }
            if (top < overlayHeight * ACTION_BUTTONS_MIN_TOP_FRACTION || top + height > overlayHeight) {
                return false;
            }
            return view.isClickable() || Utils.isNotEmpty(view.getContentDescription());
        }

        private static boolean isDescendant(View overlay, View view) {
            ViewParent parent = view.getParent();
            while (parent instanceof View parentView) {
                if (parentView == overlay) {
                    return true;
                }
                parent = parentView.getParent();
            }
            return false;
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
                ViewParent parent = current.getParent();
                current = parent instanceof View parentView ? parentView : null;
            }
            return current == overlay ? alpha : 0;
        }

        private static int[] getPositionInOverlay(ViewGroup overlay, View view) {
            float x = 0;
            float y = 0;
            View current = view;
            while (current != null && current != overlay) {
                x += current.getLeft() + current.getTranslationX();
                y += current.getTop() + current.getTranslationY();
                ViewParent parent = current.getParent();
                if (parent instanceof View parentView) {
                    x -= parentView.getScrollX();
                    y -= parentView.getScrollY();
                    current = parentView;
                } else {
                    current = null;
                }
            }
            return new int[]{Math.round(x), Math.round(y)};
        }
    }
}
