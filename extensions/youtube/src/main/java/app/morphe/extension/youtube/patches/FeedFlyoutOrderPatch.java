/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.patches.ButtonsOrder;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Orders the visible feed menu actions as one list without changing the app's adapter,
 * click listeners, or the lifetime of Morphe's asynchronous buttons.
 */
public final class FeedFlyoutOrderPatch {
    private FeedFlyoutOrderPatch() {}

    public static boolean isPatchIncluded() { return false; }

    private static final int PLACEHOLDER = ResourceUtils.getStringIdentifier("menu_offline_placeholder");
    public static final Map<String, String> discovered =
            loadActions();

    private static Map<String, String> loadActions() {
        Map<String, String> actions = ButtonsOrder.loadDiscovered(Settings.FEED_FLYOUT_ORDER_DISCOVERED);
        // Older builds persisted the temporary download status as an action.
        String placeholder = PLACEHOLDER == 0 ? "" : ResourceUtils.getString("menu_offline_placeholder");
        actions.entrySet().removeIf(e -> FeedMenuStatus.isLoading(e.getKey(), e.getValue(), placeholder));
        return actions;
    }

    public static final List<String> shown = new ArrayList<>();
    // A menu can be rebound asynchronously. At most one overlay may own its rows.
    private static final Set<LinearLayout> activeMenus =
            java.util.Collections.newSetFromMap(new WeakHashMap<>());
    private static final int TEXT_ID = ResourceUtils.getIdIdentifier("list_item_text");

    // Only a label fallback is locale-specific; native enum keys don't change with translation.
    static String labelKey(String prefix, String label) {
        return prefix + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(label.getBytes(StandardCharsets.UTF_8));
    }

    private record Item(String id, String label, View source, ViewGroup owner, boolean loading) {
        boolean isStillBound() {
            if (source.getParent() != owner || !source.isAttachedToWindow()
                    || !isVisibleRow(source, id.startsWith("native:")) || source.getHeight() <= 0) return false;
            // A native adapter may recycle a row. Never dispatch to a different action.
            return !id.startsWith("native:") || label.equals(rowLabel(source));
        }
    }

    private static String rowLabel(View row) {
        if (TEXT_ID != 0 && row.findViewById(TEXT_ID) instanceof TextView text) {
            return text.getText().toString();
        }
        if (row instanceof TextView text) return text.getText().toString();
        if (row instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                String label = rowLabel(group.getChildAt(i));
                if (!label.isEmpty()) return label;
            }
        }
        return "";
    }

    /** Tablet menus can hide a row by setting its layout height to zero instead of GONE. */
    private static boolean isVisibleRow(View row, boolean nativeRow) {
        if (row.getVisibility() != View.VISIBLE) return false;
        ViewGroup.LayoutParams params = row.getLayoutParams();
        // A zero-height unbound row is not evidence of filtering. Only skip rows
        // explicitly collapsed by the existing hide setting, with a matching label.
        return !nativeRow || params == null || params.height != 0
                || !LayoutComponentsFilter.shouldHideFeedFlyoutItem(rowLabel(row));
    }

    private static boolean coversVisibleRows(ViewGroup group, boolean nativeRows, Set<View> sources) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View row = group.getChildAt(i);
            if (isVisibleRow(row, nativeRows) && !sources.contains(row)) return false;
        }
        return true;
    }

    private static String nativeKey(String label, Map<String, String> labels) {
        String match = null;
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            if (label.equals(entry.getValue())) {
                if (match != null) return labelKey("native:text:", label);
                match = entry.getKey();
            }
        }
        return match == null ? labelKey("native:text:", label) : "native:" + match;
    }

    public static boolean hasOverlay(LinearLayout menu) {
        return activeMenus.contains(menu);
    }

    /** Called after the flyout rows have been laid out. The default order is untouched. */
    public static void apply(LinearLayout menu, ViewGroup nativeList,
                             @Nullable ViewGroup injectedList, @Nullable View divider,
                             Map<String, String> nativeLabels, Map<View, String> injectedLabels) {
        if (!isPatchIncluded() || !menu.isAttachedToWindow() || activeMenus.contains(menu)) return;
        try {
            List<Item> items = new ArrayList<>();
            if (injectedList != null) {
                for (int i = 0; i < injectedList.getChildCount(); i++) {
                    View row = injectedList.getChildAt(i);
                    if (!isVisibleRow(row, false)) continue;
                    String label = injectedLabels.get(row);
                    if (label == null || label.isEmpty()) label = rowLabel(row);
                    // The overlay hides the entire injected list. Skipping an unidentified
                    // visible row would remove access to that action, so keep the native layout.
                    if (label.isEmpty()) return;
                    items.add(new Item(labelKey("morphe:", label), label, row, injectedList, false));
                }
            }
            // Recycling off-screen rows would invalidate click targets. Leave those menus untouched.
            if (nativeList.canScrollVertically(-1) || nativeList.canScrollVertically(1)) return;
            if (nativeList instanceof AbsListView list && list.getCount() != list.getChildCount()) return;
            if (nativeList.getChildCount() == 0) return;
            String placeholder = PLACEHOLDER == 0 ? "" : nativeList.getResources().getString(PLACEHOLDER);
            for (int i = 0; i < nativeList.getChildCount(); i++) {
                View row = nativeList.getChildAt(i);
                if (!isVisibleRow(row, true)) continue;
                // A visible row that has not been laid out or identified cannot be safely
                // represented in the overlay. Preserve all original actions until it is ready.
                if (row.getHeight() <= 0) return;
                String label = rowLabel(row);
                if (label.isEmpty()) return;
                String id = nativeKey(label, nativeLabels);
                items.add(new Item(id, label, row, nativeList, FeedMenuStatus.isLoading(id, label, placeholder)));
            }
            Set<String> unique = new HashSet<>();
            for (Item item : items) {
                if (!unique.add(item.id()) || item.source().getHeight() <= 0) return;
            }
            List<String> original = new ArrayList<>();
            for (Item item : items) {
                // A null sort key keeps the status visible in its native slot without
                // exposing it as an action or consuming a saved Download position.
                original.add(item.loading() ? null : item.id());
                if (item.loading()) continue;
                ButtonsOrder.discover(Settings.FEED_FLYOUT_ORDER_DISCOVERED, discovered, item.id(), item.label());
            }
            List<Item> sorted = new ArrayList<>(items);
            List<String> order = ButtonsOrder.parseOrder(Settings.FEED_FLYOUT_ORDER);
            List<String> ids = ButtonsOrder.sort(sorted, original.toArray(new String[0]), order);
            shown.clear();
            shown.addAll(ids);
            if (items.size() < 2 || order.isEmpty() || sorted.equals(items)) return;

            // The overlay is a sibling of the menu, leaving the app's actual row layout intact.
            FrameLayout host = null;
            for (ViewParent p = menu.getParent(); p instanceof View view; p = view.getParent()) {
                if (view instanceof FrameLayout frame) { host = frame; break; }
            }
            if (host == null || host.getWidth() <= 0) return;
            int[] hostLocation = new int[2];
            host.getLocationOnScreen(hostLocation);
            int[] location = new int[2];
            int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
            for (Item item : items) {
                View row = item.source();
                row.getLocationOnScreen(location);
                left = Math.min(left, location[0] - hostLocation[0]);
                top = Math.min(top, location[1] - hostLocation[1]);
                right = Math.max(right, location[0] - hostLocation[0] + row.getWidth());
                bottom = Math.max(bottom, location[1] - hostLocation[1] + row.getHeight());
            }
            // The outer scroll view can clip the combined list even when every native
            // row is bound. Use its viewport for the overlay, keeping the full content
            // height inside it. Never relax the native recycling checks above.
            if (injectedList != null && injectedList.getParent() == nativeList.getParent()
                    && nativeList.getParent() instanceof ViewGroup content
                    && content.getParent() instanceof ScrollView viewport) {
                viewport.getLocationOnScreen(location);
                int viewportTop = location[1] - hostLocation[1];
                top = Math.max(top, viewportTop);
                bottom = Math.min(bottom, viewportTop + viewport.getHeight());
            }
            if (left < 0 || top < 0 || right > host.getWidth() || bottom > host.getHeight()
                    || right <= left || bottom <= top) return;
            final ScrollView overlay = new ScrollView(menu.getContext());
            overlay.setFillViewport(false);
            overlay.setVerticalScrollBarEnabled(false);
            overlay.setClickable(true);
            LinearLayout rows = new LinearLayout(menu.getContext());
            rows.setOrientation(LinearLayout.VERTICAL);
            overlay.addView(rows, new ScrollView.LayoutParams(-1, -2));
            for (Item item : sorted) rows.addView(new ActionRow(item), new LinearLayout.LayoutParams(-1, item.source().getHeight()));
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.TOP | Gravity.LEFT);
            params.leftMargin = left;
            params.topMargin = top;
            List<View> hidden = new ArrayList<>();
            hidden.add(nativeList);
            if (injectedList != null) hidden.add(injectedList);
            if (divider != null) hidden.add(divider);
            Map<View, Float> alphas = new LinkedHashMap<>();
            Map<View, Integer> accessibility = new LinkedHashMap<>();
            for (View view : hidden) {
                alphas.put(view, view.getAlpha());
                accessibility.put(view, view.getImportantForAccessibility());
            }
            final FrameLayout parent = host;
            final Runnable restore = () -> {
                for (View view : hidden) {
                    view.setAlpha(alphas.get(view));
                    view.setImportantForAccessibility(accessibility.get(view));
                }
                if (overlay.getParent() == parent) parent.removeView(overlay);
                activeMenus.remove(menu);
            };
            host.addView(overlay, params);
            activeMenus.add(menu);
            for (View view : hidden) {
                view.setAlpha(0f);
                view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            menu.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}
                @Override public void onViewDetachedFromWindow(View view) {
                    view.removeOnAttachStateChangeListener(this);
                    // Android is still iterating the child views, removing the overlay now crashes.
                    parent.post(restore);
                }
            });
            // A resource can change an injected item's enabled state or remove it. Restore the
            // unmodified menu on any structural change, rather than invoking a recycled target.
            final Set<View> originalSources = new HashSet<>();
            for (Item item : items) originalSources.add(item.source());
            // Validate before drawing. A new adapter binding must replace the old overlay
            // in the same traversal, without a frame of native ordering in between.
            ViewTreeObserver observer = menu.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (!overlay.isAttachedToWindow() || !menu.isAttachedToWindow()) {
                        if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                        return true;
                    }
                    if (!coversVisibleRows(nativeList, true, originalSources)
                            || (injectedList != null && !coversVisibleRows(injectedList, false, originalSources))
                            || nativeList.canScrollVertically(-1) || nativeList.canScrollVertically(1)
                            || (nativeList instanceof AbsListView list && list.getCount() != list.getChildCount())
                            || items.stream().anyMatch(item -> !item.isStillBound())) {
                        observer.removeOnPreDrawListener(this);
                        restore.run();
                        return false;
                    }
                    for (int i = 0; i < rows.getChildCount(); i++) ((ActionRow) rows.getChildAt(i)).sync();
                    return true;
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Could not order feed menu", ex);
        }
    }

    /** Draws the original bound row, and delegates its action to the original view. */
    private static final class ActionRow extends View {
        private final Item item;
        ActionRow(Item item) {
            super(item.source().getContext());
            this.item = item;
            setFocusable(true);
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setContentDescription(item.label());
            sync();
        }
        void sync() {
            setEnabled(!item.loading() && item.source().isEnabled());
        }
        @Override protected void onDraw(Canvas canvas) {
            if (!item.isStillBound()) return;
            View source = item.source();
            int save = canvas.save();
            canvas.scale((float) getWidth() / Math.max(1, source.getWidth()), (float) getHeight() / Math.max(1, source.getHeight()));
            source.draw(canvas);
            canvas.restoreToCount(save);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(Button.class.getName());
            info.setText(item.label());
        }
        @Override public boolean performClick() {
            if (item.loading() || !item.isStillBound() || !item.source().isEnabled()) return false;
            super.performClick();
            if (item.owner() instanceof AbsListView list) {
                int position = list.getPositionForView(item.source());
                return position >= 0 && list.performItemClick(item.source(), position, list.getItemIdAtPosition(position));
            }
            return item.source().performClick();
        }
    }
}
