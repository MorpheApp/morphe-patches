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

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/** Text toggle aligned with a channel's native sort chips. */
public final class UnwatchedChannelButton {
    private static final String BUTTON_TAG = "morphe_unwatched_channel_button";
    private static final int MAX_SEARCH_ATTEMPTS = 20;
    private static final long SEARCH_INTERVAL_MS = 50;
    private static final int MAX_CHIP_LABEL_LENGTH = 80;
    private static int searchId;
    private static final Map<ViewGroup, Binding> bindings = new WeakHashMap<>();
    private static final int[] NATIVE_BAR_IDS = {
            ResourceUtils.getIdentifier(ResourceType.ID, "filter_bar"),
            ResourceUtils.getIdentifier(ResourceType.ID, "chip_bar_container"),
            ResourceUtils.getIdentifier(ResourceType.ID, "chip_cloud_container")
    };

    private UnwatchedChannelButton() {
    }

    /** Older channel tabs use a native chip bar rather than a Litho chip-bar element. */
    public static void onListCreated(View list) {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get() || !Settings.UNWATCHED_VIDEOS_CHANNELS.get()) return;
        WeakReference<View> listRef = new WeakReference<>(list);
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            View view = listRef.get();
            if (view == null || !view.isShown() || hasSortBar()
                    || WatchedVideoFilter.getCurrentScreen(null) != WatchedVideoFilter.Screen.CHANNEL) return;
            try {
                Activity activity = Utils.getActivity();
                if (activity == null || !(activity.getWindow().getDecorView() instanceof FrameLayout root)) return;
                for (int id : NATIVE_BAR_IDS) {
                    if (id == 0 || !(view.findViewById(id) instanceof ViewGroup container)) continue;
                    ViewGroup row = Utils.getChildView(container, true, candidate ->
                            (candidate instanceof RecyclerView || candidate instanceof HorizontalScrollView)
                                    && isBarSize(candidate));
                    if (row == null && isBarSize(container)) row = container;
                    if (row != null) {
                        bind(root, row);
                        return;
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "UnwatchedChannelButton native bar lookup failure", ex);
            }
        };
        View.OnAttachStateChangeListener attachListener = new View.OnAttachStateChangeListener() {
            @Nullable
            private ViewTreeObserver observer;

            @Override
            public void onViewAttachedToWindow(View view) {
                observer = view.getViewTreeObserver();
                observer.addOnGlobalLayoutListener(listener);
                view.post(listener::onGlobalLayout);
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(listener);
                observer = null;
            }
        };
        list.addOnAttachStateChangeListener(attachListener);
        if (list.isAttachedToWindow()) {
            attachListener.onViewAttachedToWindow(list);
        }
    }

    private static boolean isBarSize(View view) {
        return view.isShown() && view.getHeight() > 0 && view.getHeight() <= Dim.dp(96)
                && view.getWidth() > 2 * view.getHeight();
    }

    private static void bind(FrameLayout root, ViewGroup row) {
        if (hasSortBar()) return;
        Binding previous = bindings.get(row);
        String channelId = WatchedVideoFilter.getCurrentChannelId();
        if (previous == null || !previous.channelId.equals(channelId)) {
            if (previous != null) previous.remove();
            bindings.put(row, new Binding(root, row, channelId));
            UnwatchedVideosButton.refresh();
        }
    }

    /** Native labels are read from the bar, so locating it does not depend on the UI language. */
    public static void onFilterBarLoaded(byte[] buffer) {
        if (!Settings.UNWATCHED_VIDEOS_BUTTON.get() || !Settings.UNWATCHED_VIDEOS_CHANNELS.get()) return;
        try {
            var nodes = ProtoNode.parse(buffer);
            if (nodes == null) return;
            Set<String> labels = new HashSet<>();
            for (ProtoNode node : ProtoNode.textNodes(nodes)) {
                String text = node.getText();
                if (!text.isEmpty() && text.length() <= MAX_CHIP_LABEL_LENGTH
                        && !text.contains("|") && !text.contains("http") && !text.contains(".eml")) {
                    labels.add(text);
                }
            }
            if (!labels.isEmpty()) {
                Utils.runOnMainThread(() -> findBar(labels, ++searchId, MAX_SEARCH_ATTEMPTS));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "UnwatchedChannelButton.onFilterBarLoaded failure", ex);
        }
    }

    private static void findBar(Set<String> labels, int id, int attempts) {
        if (id != searchId || WatchedVideoFilter.getCurrentChannelId().isEmpty()) return;
        try {
            Activity activity = Utils.getActivity();
            if (activity == null || !(activity.getWindow().getDecorView() instanceof FrameLayout root)) return;
            View chip = Utils.getChildView(root, true, view -> view.isShown()
                    && !BUTTON_TAG.equals(view.getTag())
                    && ((view.isClickable() && labels.contains(String.valueOf(view.getContentDescription())))
                    || (view instanceof TextView text && labels.contains(text.getText().toString()))));
            ViewGroup bar = null;
            if (chip != null) {
                for (ViewParent parent = chip.getParent(); parent != null; parent = parent.getParent()) {
                    if (parent instanceof RecyclerView || parent instanceof HorizontalScrollView) {
                        ViewGroup candidate = (ViewGroup) parent;
                        if (isBarSize(candidate)) {
                            bar = candidate;
                            break;
                        }
                    }
                }
            }
            if (bar != null) {
                bind(root, bar);
            } else if (attempts > 1) {
                Utils.runOnMainThreadDelayed(() -> findBar(labels, id, attempts - 1), SEARCH_INTERVAL_MS);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "UnwatchedChannelButton.findBar failure", ex);
        }
    }

    public static boolean hasSortBar() {
        for (Binding binding : bindings.values()) {
            if (binding.isCurrent()) return true;
        }
        return false;
    }

    public static void refresh() {
        for (Binding binding : bindings.values()) binding.update();
    }

    private static final class Binding {
        final WeakReference<FrameLayout> root;
        final WeakReference<ViewGroup> bar;
        final WeakReference<TextView> button;
        final String channelId;
        final int originalPaddingEnd;
        final View.OnAttachStateChangeListener attachListener;
        final Rect visible = new Rect();
        final int[] rootLocation = new int[2];
        final int[] barLocation = new int[2];
        final ViewTreeObserver.OnPreDrawListener follower = () -> {
            update();
            return true;
        };

        Binding(FrameLayout rootView, ViewGroup barView, String id) {
            root = new WeakReference<>(rootView);
            bar = new WeakReference<>(barView);
            channelId = id;
            originalPaddingEnd = barView.getPaddingEnd();
            TextView text = new TextView(rootView.getContext());
            button = new WeakReference<>(text);
            text.setTag(BUTTON_TAG);
            text.setText(str("morphe_unwatched_videos_chip"));
            text.setTextSize(14);
            text.setSingleLine(true);
            text.setGravity(Gravity.CENTER);
            text.setPadding(Dim.dp12, 0, Dim.dp12, 0);
            text.setClickable(true);
            text.setFocusable(true);
            text.setOnClickListener(view -> {
                ViewGroup row = bar.get();
                if (row != null) UnwatchedVideosButton.toggle(row);
            });
            rootView.addView(text, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    Dim.dp(34), Gravity.TOP | Gravity.START));
            rootView.getViewTreeObserver().addOnPreDrawListener(follower);
            attachListener = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                    UnwatchedVideosButton.refresh();
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    text.setVisibility(View.GONE);
                    barView.setPaddingRelative(barView.getPaddingStart(), barView.getPaddingTop(),
                            originalPaddingEnd, barView.getPaddingBottom());
                }
            };
            barView.addOnAttachStateChangeListener(attachListener);
            update();
        }

        boolean isCurrent() {
            ViewGroup row = bar.get();
            FrameLayout parent = root.get();
            return row != null && parent != null && parent.getWindowVisibility() == View.VISIBLE
                    && row.isAttachedToWindow() && row.isShown()
                    && channelId.equals(WatchedVideoFilter.getCurrentChannelId())
                    && WatchedVideoFilter.getCurrentScreen(null) == WatchedVideoFilter.Screen.CHANNEL;
        }

        void update() {
            TextView text = button.get();
            FrameLayout parent = root.get();
            ViewGroup row = bar.get();
            if (text == null || parent == null || row == null) {
                remove();
                return;
            }
            final boolean show = isCurrent() && Settings.UNWATCHED_VIDEOS_CHANNELS.get()
                    && row.getGlobalVisibleRect(visible) && visible.height() >= text.getHeight();
            text.setVisibility(show ? View.VISIBLE : View.GONE);
            if (!show) return;
            final boolean active = Settings.HIDE_WATCHED_VIDEOS.get();
            if (text.getBackground() == null || text.isSelected() != active) {
                text.setSelected(active);
                final int foreground = ThemeUtils.getAppForegroundColor();
                final int background = ThemeUtils.getAppBackgroundColor();
                GradientDrawable shape = new GradientDrawable();
                shape.setCornerRadius(Dim.dp8);
                shape.setColor(active ? foreground : background);
                shape.setStroke(Dim.dp1, foreground);
                text.setBackground(shape);
                text.setTextColor(active ? background : foreground);
                text.setContentDescription(str(active ? "morphe_unwatched_videos_show_all"
                        : "morphe_unwatched_videos_show_unwatched"));
            }
            row.getLocationInWindow(barLocation);
            parent.getLocationInWindow(rootLocation);
            final int width = text.getWidth();
            text.setX(barLocation[0] - rootLocation[0] + (row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                    ? Dim.dp8 : row.getWidth() - width - Dim.dp8));
            text.setY(barLocation[1] - rootLocation[1] + (row.getHeight() - text.getHeight()) / 2f);
            final int padding = originalPaddingEnd + width + Dim.dp(16);
            if (width > 0 && row.getPaddingEnd() != padding) {
                row.setPaddingRelative(row.getPaddingStart(), row.getPaddingTop(), padding, row.getPaddingBottom());
            }
        }

        void remove() {
            FrameLayout parent = root.get();
            TextView text = button.get();
            ViewGroup row = bar.get();
            if (parent != null) {
                parent.getViewTreeObserver().removeOnPreDrawListener(follower);
                if (text != null) parent.removeView(text);
            }
            if (row != null) {
                row.removeOnAttachStateChangeListener(attachListener);
                row.setPaddingRelative(row.getPaddingStart(), row.getPaddingTop(),
                        originalPaddingEnd, row.getPaddingBottom());
            }
        }
    }
}
