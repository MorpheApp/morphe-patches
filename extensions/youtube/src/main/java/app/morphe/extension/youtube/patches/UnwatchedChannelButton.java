/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.support.v7.widget.RecyclerView;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen;
import app.morphe.extension.youtube.settings.Settings;

/**
 * "Unwatched" chip at the end of the sort chips of the Videos tab of a channel, such as "Latest" and "Popular".
 * <p>
 * The chip bar is a Litho view that can not have other views added, so the chip is drawn over the content
 * of the page, below the player and the miniplayer, and follows the chip bar before every frame.
 * The end padding of the chip bar is increased so its last chips can scroll out from under the chip.
 */
public final class UnwatchedChannelButton {

    private static final String CHIP_TAG = "morphe_unwatched_channel_chip";

    private static final int CHIP_BAR_SEARCH_MAX_ATTEMPTS = 20;
    private static final long CHIP_BAR_SEARCH_INTERVAL_MS = 50;

    private static final int CHIP_BAR_MAX_HEIGHT = Dim.dp(96);

    /**
     * Holds the shown pages. The player is drawn over it.
     */
    private static final int PAGE_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "pane_fragment_container");

    private static final ByteArrayFilterGroup channelChipBarElement = new ByteArrayFilterGroup(
            null,
            "channels_chip_bar.e"
    );

    /**
     * Native chip bars of the channel tabs of older app versions, which have no Litho chip bar.
     */
    private static final int[] NATIVE_CHIP_BAR_IDS = {
            ResourceUtils.getIdentifier(ResourceType.ID, "filter_bar"),
            ResourceUtils.getIdentifier(ResourceType.ID, "chip_bar_container"),
            ResourceUtils.getIdentifier(ResourceType.ID, "chip_cloud_container")
    };

    /**
     * Chips by their chip bar, also of the channel pages in the back stack. Only used on the main thread.
     */
    private static final Map<ViewGroup, Chip> chips = new WeakHashMap<>();

    private static int chipBarSearchId;

    private UnwatchedChannelButton() {
    }

    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isEnabled() {
        return Settings.UNWATCHED_VIDEOS_BUTTON.get() && Settings.UNWATCHED_VIDEOS_CHANNELS.get();
    }

    /**
     * Injection point.
     * Called when an element is loaded. The chip bar view of a channel filter bar element
     * is found by the labels of its chips, so it does not depend on the language.
     */
    @SuppressWarnings("unused")
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!isEnabled() || WatchedVideoFilter.getCurrentChannelId().isEmpty()
                || !channelChipBarElement.check(bytes).isFiltered()) {
            return bytes;
        }

        try {
            List<String> labels = LayoutComponentsFilter.getChannelChipLabels(bytes);
            if (labels.isEmpty()) {
                Logger.printDebug(() -> "Channel filter bar has no chip labels");
            } else {
                Utils.runOnMainThread(() -> findChipBar(labels, ++chipBarSearchId, CHIP_BAR_SEARCH_MAX_ATTEMPTS));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }

        return bytes;
    }

    /**
     * The chip bar view is created after its element is loaded, so it is searched for a few times.
     */
    private static void findChipBar(List<String> labels, int searchId, int attemptsLeft) {
        if (searchId != chipBarSearchId || WatchedVideoFilter.getCurrentChannelId().isEmpty()) {
            return;
        }

        try {
            FrameLayout root = getContentRoot();
            if (root == null) {
                return;
            }

            View chip = Utils.getChildView(root, true, view -> view.isShown()
                    && !CHIP_TAG.equals(view.getTag())
                    && ((view.isClickable() && labels.contains(String.valueOf(view.getContentDescription())))
                    || (view instanceof TextView text && labels.contains(text.getText().toString()))));
            ViewGroup chipBar = chip == null ? null : findScrollingAncestor(chip);
            if (chipBar != null) {
                addChip(root, chipBar);
            } else if (attemptsLeft > 1) {
                Utils.runOnMainThreadDelayed(() -> findChipBar(labels, searchId, attemptsLeft - 1),
                        CHIP_BAR_SEARCH_INTERVAL_MS);
            } else {
                Logger.printDebug(() -> "Channel chip bar not found: " + labels);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "findChipBar failure", ex);
        }
    }

    @Nullable
    private static ViewGroup findScrollingAncestor(View chip) {
        for (ViewParent parent = chip.getParent(); parent != null; parent = parent.getParent()) {
            if ((parent instanceof RecyclerView || parent instanceof HorizontalScrollView)
                    && isChipBarSize((View) parent)) {
                return (ViewGroup) parent;
            }
        }
        return null;
    }

    /**
     * Called when a section list is created. Older app versions show the chips of the channel tabs
     * in a native chip bar of the list, which is found when the list is laid out.
     */
    public static void onSectionListCreated(View list) {
        if (!isEnabled()) {
            return;
        }

        WeakReference<View> listRef = new WeakReference<>(list);
        ViewTreeObserver.OnGlobalLayoutListener layoutListener = () -> {
            View listView = listRef.get();
            if (listView != null) {
                findNativeChipBar(listView);
            }
        };

        View.OnAttachStateChangeListener attachListener = new View.OnAttachStateChangeListener() {
            @Nullable
            private ViewTreeObserver observer;

            @Override
            public void onViewAttachedToWindow(@NonNull View view) {
                observer = view.getViewTreeObserver();
                observer.addOnGlobalLayoutListener(layoutListener);
                view.post(layoutListener::onGlobalLayout);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View view) {
                if (observer != null && observer.isAlive()) {
                    observer.removeOnGlobalLayoutListener(layoutListener);
                }
                observer = null;
            }
        };
        list.addOnAttachStateChangeListener(attachListener);
        if (list.isAttachedToWindow()) {
            attachListener.onViewAttachedToWindow(list);
        }
    }

    private static void findNativeChipBar(View list) {
        if (!list.isShown() || isChipShown()
                || WatchedVideoFilter.getCurrentScreen(null) != Screen.CHANNEL) {
            return;
        }

        try {
            FrameLayout root = getContentRoot();
            if (root == null) {
                return;
            }

            for (int id : NATIVE_CHIP_BAR_IDS) {
                if (id == 0 || !(list.findViewById(id) instanceof ViewGroup container)) {
                    continue;
                }

                ViewGroup chipBar = Utils.getChildView(container, true, view ->
                        (view instanceof RecyclerView || view instanceof HorizontalScrollView)
                                && isChipBarSize(view));
                if (chipBar == null && isChipBarSize(container)) {
                    chipBar = container;
                }
                if (chipBar != null) {
                    addChip(root, chipBar);
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "findNativeChipBar failure", ex);
        }
    }

    private static boolean isChipBarSize(View view) {
        final int height = view.getHeight();
        return view.isShown() && height > 0 && height <= CHIP_BAR_MAX_HEIGHT && view.getWidth() > 2 * height;
    }

    @Nullable
    private static FrameLayout getContentRoot() {
        Activity activity = Utils.getActivity();
        return activity != null && activity.getWindow().getDecorView() instanceof FrameLayout root
                ? root
                : null;
    }

    private static void addChip(FrameLayout root, ViewGroup chipBar) {
        if (isChipShown()) {
            return;
        }

        String channelId = WatchedVideoFilter.getCurrentChannelId();
        Chip previous = chips.get(chipBar);
        if (previous != null && previous.channelId.equals(channelId)) {
            return;
        }

        ViewParent page = chipBar.getParent();
        while (page != null && !(page instanceof FrameLayout layout && layout.getId() == PAGE_CONTAINER_ID)) {
            page = page.getParent();
        }
        if (page == null) {
            Logger.printDebug(() -> "Page container of the channel chip bar not found");
            return;
        }

        if (previous != null) {
            previous.remove();
        }
        chips.put(chipBar, new Chip(root, (FrameLayout) page, chipBar, channelId));
        // Hides the toolbar button.
        UnwatchedVideosButton.refresh();
    }

    /**
     * @return If the chip of the channel page on screen is visible.
     */
    public static boolean isChipShown() {
        for (Chip chip : chips.values()) {
            if (chip.isCurrent()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Updates the chips after the shown screen or the setting changed.
     */
    static void refresh() {
        for (Chip chip : chips.values()) {
            chip.update();
        }
    }

    private static final class Chip {
        final String channelId;
        /** Has the listener of the frames, as it is attached for as long as the window. */
        final WeakReference<FrameLayout> rootRef;
        final WeakReference<FrameLayout> pageRef;
        final WeakReference<ViewGroup> chipBarRef;
        final WeakReference<TextView> chipRef;
        final int originalPaddingEnd;

        final Rect visibleBounds = new Rect();
        final int[] pageLocation = new int[2];
        final int[] chipBarLocation = new int[2];

        final ViewTreeObserver.OnPreDrawListener follower = () -> {
            update();
            return true;
        };

        final View.OnAttachStateChangeListener chipBarAttachListener;

        Chip(FrameLayout root, FrameLayout page, ViewGroup chipBar, String channelId) {
            this.channelId = channelId;
            rootRef = new WeakReference<>(root);
            pageRef = new WeakReference<>(page);
            chipBarRef = new WeakReference<>(chipBar);
            originalPaddingEnd = chipBar.getPaddingEnd();

            TextView chip = new TextView(page.getContext());
            chipRef = new WeakReference<>(chip);
            chip.setTag(CHIP_TAG);
            chip.setText(str("morphe_unwatched_videos_chip"));
            chip.setTextSize(14);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Dim.dp12, 0, Dim.dp12, 0);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(view -> {
                ViewGroup bar = chipBarRef.get();
                if (bar != null) {
                    // The list of the videos is found from the chip bar, which is in it.
                    UnwatchedVideosButton.toggle(bar);
                }
            });
            page.addView(chip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    Dim.dp(34), Gravity.TOP | Gravity.START));
            root.getViewTreeObserver().addOnPreDrawListener(follower);

            chipBarAttachListener = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View view) {
                    UnwatchedVideosButton.refresh();
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View view) {
                    // The chip and the chip bar are not kept here, as the chip bar is the key of the chips,
                    // which would otherwise never be removed.
                    TextView shownChip = chipRef.get();
                    if (shownChip != null) {
                        shownChip.setVisibility(View.GONE);
                    }
                    setChipBarPaddingEnd((ViewGroup) view, originalPaddingEnd);
                }
            };
            chipBar.addOnAttachStateChangeListener(chipBarAttachListener);

            update();
        }

        /**
         * @return If the chip bar is of the channel page that is shown.
         */
        boolean isCurrent() {
            FrameLayout root = rootRef.get();
            ViewGroup chipBar = chipBarRef.get();
            return root != null && chipBar != null
                    && root.getWindowVisibility() == View.VISIBLE
                    && chipBar.isAttachedToWindow() && chipBar.isShown()
                    && channelId.equals(WatchedVideoFilter.getCurrentChannelId())
                    && WatchedVideoFilter.getCurrentScreen(null) == Screen.CHANNEL;
        }

        void update() {
            FrameLayout page = pageRef.get();
            ViewGroup chipBar = chipBarRef.get();
            TextView chip = chipRef.get();
            if (page == null || chipBar == null || chip == null) {
                remove();
                return;
            }

            // Hidden while the chip bar is scrolled out of view, such as under the toolbar.
            final boolean show = Settings.UNWATCHED_VIDEOS_CHANNELS.get() && isCurrent()
                    && chipBar.getGlobalVisibleRect(visibleBounds) && visibleBounds.height() >= chip.getHeight();
            chip.setVisibility(show ? View.VISIBLE : View.GONE);
            if (!show) {
                return;
            }

            final boolean active = Settings.HIDE_WATCHED_VIDEOS.get();
            if (chip.getBackground() == null || chip.isSelected() != active) {
                updateStyle(chip, active);
            }

            chipBar.getLocationInWindow(chipBarLocation);
            page.getLocationInWindow(pageLocation);
            final int width = chip.getWidth();
            final int x = ViewDirection.isRightToLeft(chipBar)
                    ? Dim.dp8
                    : chipBar.getWidth() - width - Dim.dp8;
            chip.setX(chipBarLocation[0] - pageLocation[0] + x);
            chip.setY(chipBarLocation[1] - pageLocation[1] + (chipBar.getHeight() - chip.getHeight()) / 2f);

            if (width > 0) {
                setChipBarPaddingEnd(chipBar, originalPaddingEnd + width + Dim.dp16);
            }
        }

        private static void updateStyle(TextView chip, boolean active) {
            final int foregroundColor = ThemeUtils.getAppForegroundColor();
            final int backgroundColor = ThemeUtils.getAppBackgroundColor();

            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(Dim.dp8);
            background.setColor(active ? foregroundColor : backgroundColor);
            background.setStroke(Dim.dp1, foregroundColor);

            chip.setSelected(active);
            chip.setBackground(background);
            chip.setTextColor(active ? backgroundColor : foregroundColor);
            chip.setContentDescription(str(active
                    ? "morphe_unwatched_videos_show_all"
                    : "morphe_unwatched_videos_show_unwatched"));
        }

        private static void setChipBarPaddingEnd(ViewGroup chipBar, int paddingEnd) {
            if (chipBar.getPaddingEnd() != paddingEnd) {
                chipBar.setPaddingRelative(chipBar.getPaddingStart(), chipBar.getPaddingTop(),
                        paddingEnd, chipBar.getPaddingBottom());
            }
        }

        void remove() {
            FrameLayout root = rootRef.get();
            if (root != null) {
                root.getViewTreeObserver().removeOnPreDrawListener(follower);
            }

            FrameLayout page = pageRef.get();
            TextView chip = chipRef.get();
            if (page != null && chip != null) {
                page.removeView(chip);
            }

            ViewGroup chipBar = chipBarRef.get();
            if (chipBar != null) {
                chipBar.removeOnAttachStateChangeListener(chipBarAttachListener);
                setChipBarPaddingEnd(chipBar, originalPaddingEnd);
            }
        }
    }
}
