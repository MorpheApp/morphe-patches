/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7343
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Editable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.TransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Positions the chapter title above the time or beside the fullscreen quick actions.
 * Relies on a hidden anchor view inserted into compatible bottom overlay layouts at patch time
 * so the native ConstraintLayout.LayoutParams type and compiled constraints are preserved.
 */
@SuppressWarnings("unused")
public final class MoveChapterTitlePatch {
    public enum LandscapePosition {
        PORTRAIT_ONLY, ABOVE_TIME, BESIDE_ACTIONS
    }

    enum Placement {
        ORIGINAL, ABOVE, ACTIONS, SWAP
    }

    static Placement placement(boolean enabled, boolean landscape, LandscapePosition position, boolean swap) {
        if (!enabled) return Placement.ORIGINAL;
        if (!landscape) return Placement.ABOVE;
        return switch (position) {
            case PORTRAIT_ONLY -> Placement.ORIGINAL;
            case ABOVE_TIME -> Placement.ABOVE;
            case BESIDE_ACTIONS -> swap ? Placement.SWAP : Placement.ACTIONS;
        };
    }

    public static final class SwapAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP.get()
                    && Settings.CHAPTER_TITLE_LANDSCAPE_POSITION.get() == LandscapePosition.BESIDE_ACTIONS;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP, Settings.CHAPTER_TITLE_LANDSCAPE_POSITION);
        }
    }

    /** Typography options apply only to the title actually beside the actions. */
    public static final class BesideTextAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return new SwapAvailability().isAvailable()
                    && !Settings.SWAP_CHAPTER_TITLE_QUICK_ACTIONS.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP,
                    Settings.CHAPTER_TITLE_LANDSCAPE_POSITION, Settings.SWAP_CHAPTER_TITLE_QUICK_ACTIONS);
        }
    }

    private static final int MAX_PARENT_DEPTH = 4;

    private static int anchorId;
    private static int chapterContainerId;
    private static int tapContainerId;
    private static int timestampsContainerId;
    private static int actionsId;
    private static int fullscreenButtonId;
    private static int captionLineId;
    private static boolean idsResolved;

    private static void resolveIdsIfNeeded() {
        if (idsResolved) {
            return;
        }
        anchorId = ResourceUtils.getIdentifier(ResourceType.ID, "morphe_chapter_title_anchor");
        chapterContainerId = ResourceUtils.getIdentifier(
                ResourceType.ID, "time_bar_chapter_title_container");
        tapContainerId = ResourceUtils.getIdentifier(
                ResourceType.ID, "time_bar_entry_point_tap_container");
        timestampsContainerId = ResourceUtils.getIdentifier(
                ResourceType.ID, "timestamps_container");
        actionsId = ResourceUtils.getIdentifier(ResourceType.ID, "quick_actions_element_container");
        fullscreenButtonId = ResourceUtils.getIdentifier(ResourceType.ID, "fullscreen_button");
        captionLineId = ResourceUtils.getIdentifier(ResourceType.ID, "subtitle_window_identifier");
        idsResolved = true;
    }

    static final class LayoutConfig {
        final int horizontalMargin;
        final int bottomMargin;
        final int chapterBottomPadding;
        final boolean clearLeadingDrawable;

        LayoutConfig(int horizontalMargin,
                     int bottomMargin,
                     int chapterBottomPadding,
                     boolean clearLeadingDrawable) {
            this.horizontalMargin = horizontalMargin;
            this.bottomMargin = bottomMargin;
            this.chapterBottomPadding = chapterBottomPadding;
            this.clearLeadingDrawable = clearLeadingDrawable;
        }
    }

    private MoveChapterTitlePatch() {
    }

    static LayoutConfig computeLayoutConfig(boolean isModernLayout,
                                            int timestampsLeftMargin,
                                            int timestampsMarginStart,
                                            int timestampsPaddingStart,
                                            int defaultMargin,
                                            int defaultBottomGap,
                                            int defaultClassicBottomPadding) {
        if (isModernLayout) {
            final int margin = timestampsLeftMargin > 0
                    ? timestampsLeftMargin
                    : (timestampsMarginStart > 0 ? timestampsMarginStart : defaultMargin);
            return new LayoutConfig(margin, defaultBottomGap, 0, false);
        }

        final int margin = timestampsPaddingStart > 0 ? timestampsPaddingStart : defaultMargin;
        return new LayoutConfig(margin, 0, defaultClassicBottomPadding, true);
    }

    /**
     * Injection point.
     */
    public static void moveChapterTitle(@Nullable View chapterTitleView) {
        if (!Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP.get() || chapterTitleView == null) {
            return;
        }

        try {
            resolveIdsIfNeeded();
            if (anchorId == 0 || chapterContainerId == 0 || timestampsContainerId == 0) {
                return;
            }

            View tapContainer = null;
            View chapterContainer = null;
            ViewParent current = chapterTitleView.getParent();
            for (int depth = 0; depth < MAX_PARENT_DEPTH && current instanceof View parentView; depth++) {
                final int id = parentView.getId();
                if (tapContainerId != 0 && id == tapContainerId) {
                    tapContainer = parentView;
                } else if (id == chapterContainerId) {
                    chapterContainer = parentView;
                    break;
                }
                current = parentView.getParent();
            }

            if (chapterContainer == null
                    || !(chapterContainer.getParent() instanceof ViewGroup bottomUiContainer)) {
                return;
            }

            View anchor = bottomUiContainer.findViewById(anchorId);
            View timestampsContainer = bottomUiContainer.findViewById(timestampsContainerId);
            if (anchor == null
                    || timestampsContainer == null
                    || timestampsContainer.getParent() != bottomUiContainer) {
                return;
            }

            ViewGroup.LayoutParams aboveParams = anchor.getLayoutParams();
            if (!(aboveParams instanceof ViewGroup.MarginLayoutParams aboveMargins)) {
                return;
            }

            // Consume the anchor once. Keep both sets of native constraints for rotations.
            bottomUiContainer.removeView(anchor);
            Controller controller = new Controller(bottomUiContainer, chapterContainer, chapterTitleView,
                    tapContainer, timestampsContainer, aboveMargins);
            chapterContainer.setTag(chapterContainerId, controller);
            bottomUiContainer.addOnAttachStateChangeListener(controller);
            if (bottomUiContainer.isAttachedToWindow()) controller.onViewAttachedToWindow(bottomUiContainer);
        } catch (Exception ex) {
            Logger.printException(() -> "moveChapterTitle failure", ex);
        }
    }

    /**
     * Injection point.
     * With these flags the app lays out the bottom of the player again after it is created,
     * which puts the moved title back into the time row and on top of the time.
     */
    public static boolean useFullscreenPivot(boolean original) {
        return original && !Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP.get();
    }

    /** The landscape flag is independent of the current device orientation. */
    public static boolean useLandscapeFullscreenPivot(boolean original) {
        return landscapePivot(original, Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP.get(),
                Settings.CHAPTER_TITLE_LANDSCAPE_POSITION.get());
    }

    static boolean landscapePivot(boolean original, boolean enabled, LandscapePosition position) {
        return original && placement(enabled, true, position, false) == Placement.ORIGINAL;
    }

    /** Apply overlay reservations to the native row even while its constraints are parked. */
    public static ViewGroup.LayoutParams timeRowParams(View container) {
        if (chapterContainerId != 0 && container.getTag(chapterContainerId) instanceof Controller controller) {
            return controller.original;
        }
        return container.getLayoutParams();
    }

    private static final class Controller implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener {
        final ViewGroup bottom;
        final View chapterContainer;
        final View chapterTitleView;
        final View tapContainer;
        final View timestampsContainer;
        final ViewGroup.LayoutParams original;
        final int originalMinHeight;
        final ViewGroup.MarginLayoutParams aboveMargins;
        final List<Runnable> restore = new ArrayList<>();
        @Nullable
        View raisedCaptions;
        float captionBaseline;
        int appliedOffset;
        int[] windows = new int[4];
        final int[] titleLocation = new int[2];
        final int[] captionsLocation = new int[2];
        ActionSlot slot;
        ActionSwap swap;

        Controller(ViewGroup bottom, View chapterContainer, View title, View tap, View timestamps,
                   ViewGroup.MarginLayoutParams above) {
            this.bottom = bottom;
            this.chapterContainer = chapterContainer;
            chapterTitleView = title;
            tapContainer = tap;
            timestampsContainer = timestamps;
            original = chapterContainer.getLayoutParams();
            originalMinHeight = chapterContainer.getMinimumHeight();
            aboveMargins = above;
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            bottom.getViewTreeObserver().addOnGlobalLayoutListener(this);
            onGlobalLayout();
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            bottom.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            restoreCaptions();
            clearSlot();
        }

        @Override
        public void onGlobalLayout() {
            try {
                placeTitle();
                raiseCaptions();
            } catch (Exception ex) {
                bottom.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                restoreCaptions();
                clearSlot();
                Logger.printException(() -> "Could not position chapter title", ex);
            }
        }

        private void placeTitle() {
            boolean landscape = bottom.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            Placement target = placement(Settings.MOVE_CHAPTER_TITLE_ABOVE_TIMESTAMP.get(),
                    landscape, Settings.CHAPTER_TITLE_LANDSCAPE_POSITION.get(),
                    Settings.SWAP_CHAPTER_TITLE_QUICK_ACTIONS.get());
            if (swap != null) {
                if (target == Placement.SWAP && swap.isActive(timestampsContainer)) {
                    swap.update(timestampsContainer, layoutConfig().horizontalMargin);
                    if (!timestampsContainer.isShown()) return;
                    swap.actionsWidth = requiredWidth(swap.actionsWidth,
                            ActionBounds.occupiedWidth(swap.actions), swap.actions.getWidth());
                    if (fitsTimeRow(swap.actionsWidth)) return;
                    // Let the controls regain their native width before considering another swap.
                    clearSlot();
                    return;
                }
                clearSlot();
            }
            View actions = null;
            if ((target == Placement.ACTIONS || target == Placement.SWAP)
                    && actionsId != 0 && chapterContainer.isShown()) {
                actions = slot != null && slot.actions.isAttachedToWindow()
                        ? slot.actions : bottom.getRootView().findViewById(actionsId);
            }
            if (actions != null && (!actions.isShown() || actions.getHeight() == 0)) actions = null;
            if (slot != null && (target != Placement.ACTIONS || slot.actions != actions
                    || slot.actions.getLayoutParams() != slot.margins)) {
                clearSlot();
            }

            if (target == Placement.ORIGINAL) {
                if (!restore.isEmpty()) {
                    restore.forEach(Runnable::run);
                    restore.clear();
                    chapterContainer.setLayoutParams(original);
                }
                return;
            }
            if (restore.isEmpty()) moveAbove();
            updateAboveMargin();
            View chip = tapContainer != null ? tapContainer : chapterTitleView;
            if (actions != null && target == Placement.SWAP) {
                // Include any intermediate wrapper YouTube uses for the title.
                while (chip.getParent() instanceof ViewGroup wrapper && wrapper != chapterContainer) {
                    chip = wrapper;
                }
                if (chapterContainer instanceof ViewGroup row && chip.getParent() == row
                        && actions.getParent() instanceof ViewGroup parent && chip.isShown()
                        && parent != row && !isAncestor(actions, bottom)) {
                    final int actionsWidth = ActionBounds.occupiedWidth(actions);
                    if (actionsWidth > 0 && fitsTimeRow(actionsWidth)) {
                        swap = new ActionSwap(actions, parent, chip, row, actionsWidth);
                        useTimeRow(true);
                        swap.install(layoutConfig().horizontalMargin);
                    }
                }
            } else if (actions != null) {
                if (slot == null) {
                    slot = ActionSlot.create(actions, chip, chapterTitleView);
                }
                if (slot != null) {
                    slot.update();
                    // Without the title the row stays where other views expect it.
                    useTimeRow(slot.isPlaced());
                }
            }
        }

        /** The app shows the captions directly above the time, which is where the title is. */
        private void raiseCaptions() {
            final boolean titleAbove = chapterContainer.getLayoutParams() == aboveMargins
                    && chapterTitleView.isShown() && chapterContainer.getHeight() > 0;
            View line = !titleAbove || captionLineId == 0 ? null : bottom.getRootView().findViewById(captionLineId);
            if (line == null || !(line.getParent() instanceof View window)
                    || !(window.getParent() instanceof ViewGroup captions) || !captions.isShown()) {
                restoreCaptions();
                return;
            }
            if (raisedCaptions != captions) restoreCaptions();
            float current = captions.getTranslationY();
            if (raisedCaptions == null || current != captionBaseline + appliedOffset) {
                captionBaseline = current;
                appliedOffset = 0;
                raisedCaptions = captions;
            }

            chapterContainer.getLocationInWindow(titleLocation);
            captions.getLocationInWindow(captionsLocation);
            final int titleTop = titleLocation[1] - captionsLocation[1] + appliedOffset;
            int count = captions.getChildCount();
            if (windows.length < count * 2) windows = new int[count * 2];
            int used = 0;
            for (int i = 0; i < count; i++) {
                View caption = captions.getChildAt(i);
                if (caption.getVisibility() != View.VISIBLE || caption.getHeight() == 0) continue;
                int top = caption.getTop() + Math.round(caption.getTranslationY());
                windows[used++] = top;
                windows[used++] = top + caption.getHeight();
            }
            appliedOffset = groupOffset(windows, used, titleTop, titleTop + chapterContainer.getHeight());
            float target = captionBaseline + appliedOffset;
            if (current != target) captions.setTranslationY(target);
        }

        private void restoreCaptions() {
            if (raisedCaptions == null) return;
            float current = raisedCaptions.getTranslationY();
            float target = restoredTranslation(current, captionBaseline, appliedOffset);
            if (current != target) raisedCaptions.setTranslationY(target);
            raisedCaptions = null;
            appliedOffset = 0;
        }

        private static boolean isAncestor(View ancestor, View view) {
            for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
                if (parent == ancestor) return true;
            }
            return false;
        }

        private void clearSlot() {
            if (swap == null && slot == null) return;
            if (swap != null) {
                swap.remove();
                swap = null;
            }
            if (slot != null) {
                slot.remove();
                slot = null;
            }
            useTimeRow(false);
        }

        /** Put the row next to the time, or above the time if the title is in the row. */
        private void useTimeRow(boolean timeRow) {
            ViewGroup.LayoutParams params = timeRow ? original : aboveMargins;
            if (chapterContainer.getLayoutParams() != params) {
                chapterContainer.setMinimumHeight(timeRow ? originalMinHeight : 0);
                chapterContainer.setLayoutParams(params);
            }
        }

        /** If the quick actions fit between the time and the buttons at the end of the time row. */
        private boolean fitsTimeRow(int actionsWidth) {
            View fullscreenButton = fullscreenButtonId == 0 ? null : bottom.findViewById(fullscreenButtonId);
            final int end = fullscreenButton != null && fullscreenButton.getVisibility() == View.VISIBLE
                    && fullscreenButton.getWidth() > 0 ? fullscreenButton.getLeft() : bottom.getWidth();
            final int reserved = original instanceof ViewGroup.MarginLayoutParams params
                    ? params.getMarginEnd() : 0;
            return fitsActions(end - reserved - timestampsContainer.getRight(), actionsWidth);
        }

        private LayoutConfig layoutConfig() {
            int leftMargin = 0;
            int marginStart = 0;
            if (timestampsContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins) {
                leftMargin = margins.leftMargin;
                marginStart = margins.getMarginStart();
            }
            return computeLayoutConfig(tapContainer != null, leftMargin, marginStart,
                    timestampsContainer.getPaddingStart(), Dim.dp16, Dim.dp2, Dim.dp2);
        }

        /** The app uses a different margin for the time in portrait and in landscape. */
        private void updateAboveMargin() {
            final int margin = layoutConfig().horizontalMargin;
            if (aboveMargins.leftMargin == margin && aboveMargins.rightMargin == margin) return;
            aboveMargins.setMarginStart(margin);
            aboveMargins.setMarginEnd(margin);
            aboveMargins.leftMargin = margin;
            aboveMargins.rightMargin = margin;
            if (chapterContainer.getLayoutParams() == aboveMargins) {
                chapterContainer.setLayoutParams(aboveMargins);
            }
        }

        private void savePadding(View view) {
            int start = view.getPaddingStart();
            int top = view.getPaddingTop();
            int end = view.getPaddingEnd();
            int bottomPadding = view.getPaddingBottom();
            restore.add(() -> view.setPaddingRelative(start, top, end, bottomPadding));
        }

        private void moveAbove() {
            LayoutConfig config = layoutConfig();

            // Span the full row width minus horizontal margins and hug the chip height.
            restore.add(() -> chapterContainer.setMinimumHeight(originalMinHeight));
            chapterContainer.setMinimumHeight(0);
            aboveMargins.width = 0;
            aboveMargins.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            aboveMargins.bottomMargin = config.bottomMargin;

            if (tapContainer != null) {
                ViewGroup.LayoutParams tapParams = tapContainer.getLayoutParams();
                if (tapParams != null) {
                    int height = tapParams.height;
                    restore.add(() -> {
                        tapParams.height = height;
                        tapContainer.setLayoutParams(tapParams);
                    });
                    tapParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    tapContainer.setLayoutParams(tapParams);
                }
                // Drop the horizontal spacer and top offset that assumed the chip shared the time row.
                savePadding(tapContainer);
                tapContainer.setPaddingRelative(
                        0,
                        0,
                        tapContainer.getPaddingEnd(),
                        tapContainer.getPaddingBottom()
                );
                // Exploder layouts put a bottom margin (e.g. 16dp) directly on the chapter/timeline TextViews.
                if (tapContainer instanceof ViewGroup tapGroup) {
                    for (int i = 0, count = tapGroup.getChildCount(); i < count; i++) {
                        View child = tapGroup.getChildAt(i);
                        if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams childMargins
                                && childMargins.bottomMargin != 0) {
                            int margin = childMargins.bottomMargin;
                            restore.add(() -> {
                                childMargins.bottomMargin = margin;
                                child.setLayoutParams(childMargins);
                            });
                            childMargins.bottomMargin = 0;
                            child.setLayoutParams(childMargins);
                        }
                    }
                }
            }

            if (chapterTitleView instanceof TextView chapterText) {
                if (chapterText.getMaxWidth() != Integer.MAX_VALUE) {
                    int maxWidth = chapterText.getMaxWidth();
                    int maxEms = chapterText.getMaxEms();
                    restore.add(() -> {
                        if (maxEms >= 0) chapterText.setMaxEms(maxEms);
                        else chapterText.setMaxWidth(maxWidth);
                    });
                    chapterText.setMaxWidth(Integer.MAX_VALUE);
                }
                if (config.clearLeadingDrawable) {
                    Drawable[] drawables = chapterText.getCompoundDrawablesRelative();
                    if (drawables[0] != null) {
                        restore.add(() -> chapterText.setCompoundDrawablesRelative(
                                drawables[0], drawables[1], drawables[2], drawables[3]));
                        chapterText.setCompoundDrawablesRelativeWithIntrinsicBounds(
                                null, drawables[1], drawables[2], drawables[3]
                        );
                    }
                    // Trim bottom padding because the classic timestamp container already has top whitespace.
                    savePadding(chapterText);
                    chapterText.setPaddingRelative(
                            0,
                            chapterText.getPaddingTop(),
                            chapterText.getPaddingEnd(),
                            config.chapterBottomPadding
                    );
                }
            }

            chapterContainer.setLayoutParams(aboveMargins);
        }
    }

    /**
     * Keep the native time-row container and its ID between the timestamp and fullscreen
     * controls. The quick actions inherit that space, including custom overlay reservations.
     * Keep the chip in a separate frame so it never receives a foreign LayoutParams type.
     */
    private static final class ActionSwap {
        final View actions;
        final ViewGroup parent;
        final View chip;
        final ViewGroup row;
        final FrameLayout titleHost;
        int actionsWidth;
        final int actionIndex;
        final int chipIndex;
        final ViewGroup.LayoutParams actionParams;
        final ViewGroup.LayoutParams chipParams;

        ActionSwap(View actions, ViewGroup parent, View chip, ViewGroup row, int actionsWidth) {
            this.actions = actions;
            this.parent = parent;
            this.chip = chip;
            this.row = row;
            this.actionsWidth = actionsWidth;
            titleHost = new FrameLayout(parent.getContext());
            titleHost.setId(View.generateViewId());
            actionIndex = parent.indexOfChild(actions);
            chipIndex = row.indexOfChild(chip);
            actionParams = actions.getLayoutParams();
            chipParams = chip.getLayoutParams();
        }

        void install(int titleMargin) {
            parent.removeView(actions);
            parent.addView(titleHost, actionIndex, actionParams);
            row.removeView(chip);
            FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL);
            titleParams.setMarginStart(titleMargin);
            titleHost.addView(chip, titleParams);
            row.addView(actions, chipIndex, new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        void update(View timestamps, int titleMargin) {
            // The app hides the time while seeking and shows the preview of the seekbar in its place.
            final float alpha = timestamps.getVisibility() == View.INVISIBLE ? 0 : 1;
            if (actions.getAlpha() != alpha) actions.setAlpha(alpha);

            // Start the title where the time starts.
            if (chip.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params
                    && params.getMarginStart() != titleMargin) {
                params.setMarginStart(titleMargin);
                chip.setLayoutParams(params);
            }

            // The native chapter anchor overlaps the timestamp. Both layouts use physical
            // left/right constraints. Keep the entire timestamp hit area clear as it resizes.
            if (actions.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                int inset = timestamps.getVisibility() == View.GONE ? 0
                        : timestampInset(timestamps.getRight(), row.getLeft());
                if (params.leftMargin != inset) {
                    params.leftMargin = inset;
                    actions.setLayoutParams(params);
                }
            }
        }

        /**
         * The title is hidden if the video has no chapters, but also while seeking and while the
         * player controls are hidden. The time is hidden as well then, and the seekbar must not move.
         */
        boolean isActive(View timestamps) {
            return actions.getParent() == row && chip.getParent() == titleHost
                    && titleHost.getParent() == parent
                    && ((actions.isShown() && chip.isShown()) || !timestamps.isShown());
        }

        void remove() {
            actions.setAlpha(1);
            if (actions.getParent() == row) row.removeView(actions);
            if (chip.getParent() == titleHost) titleHost.removeView(chip);
            if (titleHost.getParent() == parent) parent.removeView(titleHost);
            if (chip.getParent() == null) {
                row.addView(chip, Math.min(chipIndex, row.getChildCount()), chipParams);
            }
            if (actions.getParent() == null) {
                parent.addView(actions, Math.min(actionIndex, parent.getChildCount()), actionParams);
            }
        }
    }

    static float restoredTranslation(float current, float baseline, int offset) {
        return current == baseline + offset ? baseline : current;
    }

    // Raising one window can bring another into the title. Each change clears at least
    // one window permanently, so this terminates regardless of child order.
    static int groupOffset(int[] windows, int used, int titleTop, int titleBottom) {
        int offset = 0;
        int previous;
        do {
            previous = offset;
            for (int i = 0; i < used; i += 2) {
                offset = Math.min(offset, previous + captionOffset(windows[i] + previous,
                        windows[i + 1] + previous, titleTop, titleBottom));
            }
        } while (offset != previous);
        return offset;
    }

    // A hidden or compressed row cannot establish a smaller natural width.
    static int requiredWidth(int previous, int measured, int rowWidth) {
        return measured == 0 || rowWidth < previous ? Math.max(previous, measured) : measured;
    }

    /** Distance to move a caption so it ends where the title starts, or zero if they do not overlap. */
    static int captionOffset(int captionTop, int captionBottom, int titleTop, int titleBottom) {
        return captionTop < titleBottom && captionBottom > titleTop ? titleTop - captionBottom : 0;
    }

    /**
     * The quick actions shrink if the row is too narrow. With less than 3/4 of their width
     * the buttons are too close to each other to tap the right one.
     */
    static boolean fitsActions(int available, int actionsWidth) {
        return available * 4 >= actionsWidth * 3;
    }

    static int timestampInset(int timeRight, int rowLeft) {
        return Math.max(0, timeRight - rowLeft);
    }

    // Logical coordinates within the quick-actions row (start to end, including RTL).
    record ActionSpan(int start, int end) {}

    /**
     * Find space immediately after the leading action buttons. A trailing More videos
     * button limits that space; when hidden, the title can extend to the row's end.
     */
    @Nullable
    static ActionSpan actionGap(int rowWidth, int gap, int minimum, List<ActionSpan> controls) {
        if (controls.isEmpty() || rowWidth <= 0) return null;
        List<ActionSpan> sorted = new ArrayList<>(controls);
        sorted.sort(Comparator.comparingInt(ActionSpan::start));
        int end = 0;
        boolean seenControl = false;
        for (ActionSpan control : sorted) {
            int start = Math.max(0, control.start());
            int right = Math.min(rowWidth, control.end());
            if (right <= start) continue;
            if (seenControl && start - end - 2 * gap >= minimum) {
                return new ActionSpan(end + gap, start - gap);
            }
            end = Math.max(end, right);
            seenControl = true;
        }
        if (!seenControl || rowWidth - end - gap < minimum) return null;
        return new ActionSpan(end + gap, rowWidth);
    }

    /**
     * Choose a vertical interval in the action row. Match only the leading controls next to
     * the title, not trailing More videos. Full height remains inside the native row.
     */
    static ActionSpan chapterHeight(int rowHeight, boolean maximize, int titleStart,
                                    List<ActionSpan> horizontal, List<ActionSpan> vertical) {
        ActionSpan full = new ActionSpan(0, Math.max(0, rowHeight));
        if (maximize || horizontal.size() != vertical.size()) return full;
        int top = rowHeight;
        int bottom = 0;
        for (int i = 0; i < horizontal.size(); i++) {
            if (horizontal.get(i).end() > titleStart) continue;
            ActionSpan bounds = vertical.get(i);
            int start = Math.max(0, bounds.start());
            int end = Math.min(rowHeight, bounds.end());
            if (end <= start) continue;
            top = Math.min(top, start);
            bottom = Math.max(bottom, end);
        }
        // Unknown vertical bounds cannot safely determine a smaller interval.
        return bottom > top ? new ActionSpan(top, bottom) : full;
    }

    /**
     * Collect occupied intervals, not the bounds of the match-parent Litho wrapper.
     * If a virtual accessibility tree cannot be inspected, do not assume its space is empty.
     */
    private static final class ActionBounds {
        final View row;
        final int[] rowScreen = new int[2];
        final int[] location = new int[2];
        final List<ActionSpan> spans = new ArrayList<>();
        final List<ActionSpan> verticalSpans = new ArrayList<>();
        final boolean rtl;
        int remainingNodes = 128;

        ActionBounds(View row) {
            this.row = row;
            row.getLocationOnScreen(rowScreen);
            rtl = row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        }

        /** Width of all controls of the row, or zero if it is not known. */
        static int occupiedWidth(View row) {
            ActionBounds bounds = new ActionBounds(row);
            if (!bounds.collect(row)) return 0;
            int width = 0;
            for (ActionSpan span : bounds.spans) width += span.end() - span.start();
            return width;
        }

        void add(Rect bounds) {
            int left = Math.max(0, bounds.left - rowScreen[0]);
            int right = Math.min(row.getWidth(), bounds.right - rowScreen[0]);
            if (right <= left) return;
            spans.add(rtl ? new ActionSpan(row.getWidth() - right, row.getWidth() - left)
                          : new ActionSpan(left, right));
            verticalSpans.add(new ActionSpan(bounds.top - rowScreen[1], bounds.bottom - rowScreen[1]));
        }

        void add(View view) {
            Rect bounds = new Rect();
            if (!view.getLocalVisibleRect(bounds)) return;
            view.getLocationOnScreen(location);
            bounds.offset(location[0], location[1]);
            add(bounds);
        }

        boolean collect(View view) {
            if (!view.isShown() || view.getAlpha() == 0 || view.getWidth() == 0
                    || view.getHeight() == 0) return true;
            if (--remainingNodes < 0) return false;
            // A clickable container owns the whole hit area, not just its icon/thumbnail.
            // A leaf-only walk underestimates More videos and the overflow button.
            if (view.isClickable() || view.isLongClickable()) {
                add(view);
                return true;
            }
            int before = spans.size();
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    if (!collect(group.getChildAt(i))) return false;
                }
            }
            // Litho may draw buttons on a single host and expose them as virtual views.
            // Query that host only if the real view hierarchy did not already expose its controls.
            if (spans.size() == before && view.getAccessibilityNodeProvider() != null) {
                if (Build.VERSION.SDK_INT < 34 || !collectVirtual(view)) {
                    // A narrow opaque host is safe to reserve in full; a full-width one
                    // will leave no gap, so we fall back to the above-time layout.
                    add(view);
                }
            }
            if (spans.size() == before && !(view instanceof ViewGroup)) {
                add(view);
            }
            return true;
        }

        @android.annotation.TargetApi(34)
        boolean collectVirtual(View view) {
            int before = spans.size();
            try {
                AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
                if (info != null) {
                    info.setQueryFromAppProcessEnabled(view, true);
                    if (collectNode(info) && spans.size() > before) return true;
                }
            } catch (RuntimeException ex) {
                // Some hosts do not support direct queries.
                Logger.printInfo(() -> "Could not query the quick actions", ex);
            }
            spans.subList(before, spans.size()).clear();
            verticalSpans.subList(before, verticalSpans.size()).clear();
            return false;
        }

        boolean collectNode(AccessibilityNodeInfo info) {
            if (--remainingNodes < 0) return false;
            if (!info.isVisibleToUser()) return true;
            // Virtual clickable parents also own the full hit area even if they expose
            // smaller non-clickable image descendants.
            if (info.isClickable() || info.isLongClickable()) {
                Rect rect = new Rect();
                info.getBoundsInScreen(rect);
                add(rect);
                return true;
            }
            int before = spans.size();
            for (int i = 0; i < info.getChildCount(); i++) {
                AccessibilityNodeInfo child = info.getChild(i);
                if (child == null || !collectNode(child)) return false;
            }
            if (spans.size() == before && info.getChildCount() == 0) {
                Rect rect = new Rect();
                info.getBoundsInScreen(rect);
                add(rect);
            }
            return true;
        }
    }

    /**
     * Find the largest whole-pixel size that fits, without shrinking below the native size.
     * If the normal size does not fit, the TextView truncates rather than overlapping controls.
     */
    static int largestFittingTextSize(int normal, int maximum, IntPredicate fits) {
        if (maximum <= normal || !fits.test(normal)) return normal;
        int low = normal;
        int high = maximum;
        while (low < high) {
            int mid = low + (high - low + 1) / 2;
            if (fits.test(mid)) low = mid;
            else high = mid - 1;
        }
        return low;
    }

    /** Owns the optional typography changes only while the chip occupies a measured action gap. */
    private static final class BesideTextStyle implements TextWatcher {
        final TextView text;
        final boolean wrap;
        final boolean adaptive;
        final float originalSize;
        final int originalMaxWidth;
        final int originalMaxEms;
        final int originalMaxLines;
        final int originalMaxHeight;
        final int originalMinLines;
        final int originalMinHeight;
        final boolean originalHorizontalScroll;
        final TextUtils.TruncateAt originalEllipsize;
        final TransformationMethod originalTransformation;
        int lastWidth = -1;
        int lastHeight = -1;
        boolean dirty = true;

        BesideTextStyle(TextView text, boolean wrap, boolean adaptive) {
            this.text = text;
            this.wrap = wrap;
            this.adaptive = adaptive;
            originalSize = text.getTextSize();
            originalMaxWidth = text.getMaxWidth();
            originalMaxEms = text.getMaxEms();
            originalMaxLines = text.getMaxLines();
            originalMaxHeight = text.getMaxHeight();
            originalMinLines = text.getMinLines();
            originalMinHeight = text.getMinHeight();
            originalHorizontalScroll = Build.VERSION.SDK_INT >= 29
                    ? text.isHorizontallyScrollable() : originalMaxLines == 1;
            originalEllipsize = text.getEllipsize();
            originalTransformation = text.getTransformationMethod();
            if (wrap) {
                text.setSingleLine(false);
                if (!(originalTransformation instanceof android.text.method.SingleLineTransformationMethod)) {
                    text.setTransformationMethod(originalTransformation);
                }
            }
            text.setHorizontallyScrolling(false);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.addTextChangedListener(this);
        }

        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
            dirty = true;
            // Even a same-width chapter change must re-evaluate how much it can grow.
            text.requestLayout();
        }
        @Override public void afterTextChanged(Editable s) {}

        void update(View chip, int width, int height) {
            // The native chip can contain a separate arrow, padding and intermediate wrappers.
            // Reserve their measured dimensions in addition to the TextView's compound padding.
            int outerWidth = Math.max(0, chip.getMeasuredWidth() - text.getMeasuredWidth());
            int outerHeight = Math.max(0, chip.getMeasuredHeight() - text.getMeasuredHeight());
            int viewWidth = Math.max(1, width - outerWidth);
            int availableWidth = viewWidth - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
            int availableHeight = height - outerHeight
                    - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom();
            if (availableWidth <= 0 || availableHeight <= 0) return;
            if (!dirty && lastWidth == availableWidth && lastHeight == availableHeight) return;
            dirty = false;
            lastWidth = availableWidth;
            lastHeight = availableHeight;

            TextPaint paint = new TextPaint(text.getPaint());
            // Two lines are optional, and only when two normal-size lines fit vertically.
            paint.setTextSize(originalSize);
            int lines = wrap && layout("M\nM", paint, availableWidth, 2).getHeight() <= availableHeight
                    ? 2 : 1;
            if (text.getMaxLines() != lines) text.setMaxLines(lines);
            if (text.getMaxWidth() != viewWidth) text.setMaxWidth(viewWidth);

            float size = originalSize;
            CharSequence content = text.getText();
            if (text.getTransformationMethod() != null) {
                content = text.getTransformationMethod().getTransformation(content, text);
            }
            if (adaptive && content != null && content.length() != 0) {
                final CharSequence title = content;
                // A single glyph cannot occupy more than the available row height at a larger
                // normal font size. Use the measured height as the finite search ceiling.
                int normal = (int) Math.ceil(originalSize);
                int fitted = largestFittingTextSize(normal, Math.max(normal, availableHeight), candidate -> {
                    paint.setTextSize(candidate);
                    StaticLayout layout = layout(title, paint, availableWidth, lines);
                    if (layout.getHeight() > availableHeight || layout.getLineCount() > lines
                            || layout.getLineEnd(layout.getLineCount() - 1) < title.length()) return false;
                    for (int i = 0; i < layout.getLineCount(); i++) {
                        if (layout.getLineWidth(i) > availableWidth) return false;
                    }
                    return true;
                });
                if (fitted > normal) size = fitted;
            }
            if (text.getTextSize() != size) text.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        }

        private StaticLayout layout(CharSequence content, TextPaint paint, int width, int maxLines) {
            return StaticLayout.Builder.obtain(content, 0, content.length(), paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(text.getIncludeFontPadding())
                    .setLineSpacing(text.getLineSpacingExtra(), text.getLineSpacingMultiplier())
                    .setBreakStrategy(text.getBreakStrategy())
                    .setHyphenationFrequency(text.getHyphenationFrequency())
                    .setMaxLines(maxLines)
                    .build();
        }

        void restore() {
            text.removeTextChangedListener(this);
            if (wrap) {
                text.setSingleLine(originalMaxLines == 1 && originalHorizontalScroll);
                text.setTransformationMethod(originalTransformation);
            }
            if (originalMaxLines >= 0) text.setMaxLines(originalMaxLines);
            else text.setMaxHeight(originalMaxHeight);
            if (originalMinLines >= 0) text.setMinLines(originalMinLines);
            else text.setMinHeight(originalMinHeight);
            text.setHorizontallyScrolling(originalHorizontalScroll);
            text.setEllipsize(originalEllipsize);
            if (originalMaxEms >= 0) text.setMaxEms(originalMaxEms);
            else text.setMaxWidth(originalMaxWidth);
            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, originalSize);
        }
    }

    private static final class ActionSlot {
        final View actions;
        final View chip;
        final ViewGroup home;
        final int index;
        final ViewGroup.LayoutParams chipParams;
        final FrameLayout host;
        final FrameLayout slot;
        final ViewGroup.MarginLayoutParams margins;
        final int gap;
        final View title;
        BesideTextStyle textStyle;
        final int[] rowLocation = new int[2];
        final int[] hostLocation = new int[2];

        @Nullable
        static ActionSlot create(View actions, View chip, View title) {
            if (!(actions.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins)
                    || !(chip.getParent() instanceof ViewGroup home)
                    || actions.getWidth() == 0 || !chip.isShown()) return null;

            ViewParent parent = actions.getParent();
            while (parent instanceof ViewGroup group) {
                if (group instanceof FrameLayout host) {
                    return new ActionSlot(actions, chip, title, home, host, margins);
                }
                parent = group.getParent();
            }
            return null;
        }

        private ActionSlot(View actions, View chip, View title, ViewGroup home, FrameLayout host,
                           ViewGroup.MarginLayoutParams margins) {
            this.actions = actions;
            this.chip = chip;
            this.title = title;
            this.home = home;
            this.host = host;
            this.margins = margins;
            index = home.indexOfChild(chip);
            chipParams = chip.getLayoutParams();
            slot = new FrameLayout(host.getContext());
            gap = Dim.dp8;
        }

        boolean isPlaced() {
            return slot.getParent() != null;
        }

        void update() {
            if (chip.getVisibility() != View.VISIBLE) {
                remove();
                return;
            }
            ActionBounds bounds = new ActionBounds(actions);
            ActionSpan space = bounds.collect(actions)
                    ? actionGap(actions.getWidth(), gap, Dim.dp16 * 6, bounds.spans) : null;
            if (space == null) {
                // Never cover an unknown or crowded action row. Keep the title above time.
                remove();
                return;
            }

            actions.getLocationInWindow(rowLocation);
            host.getLocationInWindow(hostLocation);
            int start = rowLocation[0] - hostLocation[0];
            int width = space.end() - space.start();
            int x = bounds.rtl ? start + actions.getWidth() - space.end() : start + space.start();
            ActionSpan vertical = chapterHeight(actions.getHeight(),
                    Settings.MAXIMIZE_CHAPTER_TITLE_HEIGHT.get(), space.start(),
                    bounds.spans, bounds.verticalSpans);
            int y = rowLocation[1] - hostLocation[1] + vertical.start();
            int height = vertical.end() - vertical.start();
            if (x < 0 || x + width > host.getWidth()) {
                remove();
                return;
            }
            if (height <= 0 || y < 0 || y + height > host.getHeight()) {
                remove();
                return;
            }

            if (slot.getParent() == null) {
                host.addView(slot, new FrameLayout.LayoutParams(width, height));
                home.removeView(chip);
                slot.addView(chip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));
            }
            ViewGroup.LayoutParams params = slot.getLayoutParams();
            if (params.width != width || params.height != height) {
                params.width = width;
                params.height = height;
                slot.setLayoutParams(params);
            }
            slot.setVisibility(View.VISIBLE);
            slot.setX(x);
            slot.setY(y);
            boolean wrap = Settings.WRAP_CHAPTER_TITLE_BESIDE_ACTIONS.get();
            boolean adaptive = Settings.ADAPTIVE_CHAPTER_TITLE_SIZE.get();
            if (textStyle == null && title instanceof TextView text && (wrap || adaptive)) {
                textStyle = new BesideTextStyle(text, wrap, adaptive);
            }
            if (textStyle != null) textStyle.update(chip, width, height);
        }

        void remove() {
            if (textStyle != null) {
                textStyle.restore();
                textStyle = null;
            }
            if (slot.getParent() != null) {
                slot.removeView(chip);
                home.addView(chip, Math.min(index, home.getChildCount()), chipParams);
                host.removeView(slot);
            }
        }
    }
}

