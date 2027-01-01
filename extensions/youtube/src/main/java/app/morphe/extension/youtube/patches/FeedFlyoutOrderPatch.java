/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7338
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ButtonsOrder;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;

/**
 * Shows the items of the app and the items of Morphe in the menus of feed videos as one list,
 * in the order set by the user.
 */
public final class FeedFlyoutOrderPatch {

    /**
     * Order of the items, as their ids. Empty to keep the items of Morphe above the items of the app.
     */
    private static final List<String> ORDER = ButtonsOrder.parseOrder(Settings.FEED_FLYOUT_ORDER);

    /**
     * Items seen in the menus, as id and label, in the order they were seen. Synchronized on itself.
     */
    public static final Map<String, String> discoveredItems =
            ButtonsOrder.loadDiscovered(Settings.FEED_FLYOUT_ORDER_DISCOVERED);

    /**
     * Ids of the items of the last menu, in their order.
     */
    public static volatile List<String> shownItems = Collections.emptyList();

    private FeedFlyoutOrderPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the menus are shown in the order of the user.
     */
    public static boolean isOrderSet() {
        return isPatchIncluded() && !ORDER.isEmpty();
    }

    /**
     * An item of the menu.
     *
     * @param row  The row of the item, in the list of the app or in the items of Morphe.
     * @param id   The id of the item, or null if it's not known. The item then keeps its position.
     * @param text The text of the item.
     */
    private record Item(View row, @Nullable String id, String text) {
    }

    /**
     * Saves the items of a menu that keeps its order, so the order setting can list them.
     *
     * @param injectedRows Rows of the items of Morphe, or null if the menu has none.
     * @param appList      List of the app.
     */
    public static void discover(@Nullable ViewGroup injectedRows, ViewGroup appList) {
        List<Item> items = new ArrayList<>();
        if (injectedRows != null) {
            for (int i = 0, count = injectedRows.getChildCount(); i < count; i++) {
                items.add(getInjectedItem(injectedRows.getChildAt(i)));
            }
        }
        items.addAll(getAppItems(appList));
        sort(items);
    }

    /**
     * Sorts the items into the order of the user, and saves them so the order setting can list them.
     */
    private static void sort(List<Item> items) {
        String[] ids = new String[items.size()];
        for (int i = 0; i < ids.length; i++) {
            Item item = items.get(i);
            ids[i] = item.id;
            if (item.id != null) {
                ButtonsOrder.discover(Settings.FEED_FLYOUT_ORDER_DISCOVERED, discoveredItems,
                        item.id, FlyoutUtils.getFlyoutItemName(item.id, item.text));
            }
        }
        shownItems = ButtonsOrder.sort(items, ids, ORDER);
    }

    private static Item getInjectedItem(View row) {
        return new Item(row, (String) row.getTag(), getText(row));
    }

    /**
     * @return The items with a visible row in the list, from top to bottom.
     */
    private static List<Item> getAppItems(ViewGroup appList) {
        List<Item> items = new ArrayList<>();
        for (int i = 0, count = appList.getChildCount(); i < count; i++) {
            View row = appList.getChildAt(i);
            // The row of an item hidden by a setting can be visible without a height.
            if (row.getVisibility() == View.VISIBLE && row.getHeight() > 0) {
                String text = getText(row);
                items.add(new Item(row, getAppItemId(text), text));
            }
        }
        items.sort(Comparator.comparingInt(item -> item.row.getTop()));

        // A replaced row fades out below the new row. It is the last view of the list until then.
        for (int i = items.size() - 1; i > 0; i--) {
            if (items.get(i).row.getTop() == items.get(i - 1).row.getTop()) {
                items.remove(i);
            }
        }
        return items;
    }

    /**
     * The download item of the app has another name for each state of the download, and also while the state
     * is loading, and Morphe adds its own download item to the menus that have none. All of them have the same
     * place in the order.
     */
    @Nullable
    private static String getAppItemId(String text) {
        String name = FlyoutUtils.getVisibleFlyoutButtonName(text);
        return name != null && FlyoutUtils.isAppDownloadButton(name) ? ShortsDownloadButton.ITEM_ID : name;
    }

    private static String getText(View row) {
        // The rows have hidden text views for texts that most items do not have.
        View textView = row instanceof ViewGroup group
                ? Utils.getChildView(group, true, view -> view instanceof TextView text
                        && text.getVisibility() == View.VISIBLE && text.length() > 0)
                : row;
        return textView instanceof TextView text ? text.getText().toString() : "";
    }

    /**
     * Shows the rows of the list of the app between the rows of Morphe.
     *
     * @param injectedRows Has the rows of the items of Morphe, and receives the rows of the app.
     * @param appList      The list of the app, which is not visible but has all its rows.
     */
    public static void showInOrder(LinearLayout injectedRows, ViewGroup appList) {
        OrderedRows rows = new OrderedRows(injectedRows, appList);
        rows.update();
        WindowListeners.addWhileAttached(injectedRows,
                observer -> observer.addOnPreDrawListener(rows),
                observer -> observer.removeOnPreDrawListener(rows));
    }

    /**
     * The app can bind the rows of its list again while the menu is open, such as the row of the download item
     * once the state of the download is loaded, so the rows are checked before each frame is drawn.
     */
    private static final class OrderedRows implements ViewTreeObserver.OnPreDrawListener {

        private final LinearLayout container;
        private final ViewGroup appList;
        private final List<View> injectedRows = new ArrayList<>();
        private final List<AppRow> appRows = new ArrayList<>();
        /**
         * Items of the app that are shown, or null before the first update.
         */
        @Nullable
        private List<Item> appItems;
        /**
         * If the last frame was not drawn. A frame is always drawn after it.
         */
        private boolean skippedFrame;

        OrderedRows(LinearLayout container, ViewGroup appList) {
            this.container = container;
            this.appList = appList;
            for (int i = 0, count = container.getChildCount(); i < count; i++) {
                injectedRows.add(container.getChildAt(i));
            }
        }

        @Override
        public boolean onPreDraw() {
            // Rows that were just added are not laid out yet.
            skippedFrame = update() && !skippedFrame;
            return !skippedFrame;
        }

        /**
         * @return If the rows changed.
         */
        boolean update() {
            try {
                List<Item> newAppItems = getAppItems(appList);
                if (newAppItems.equals(appItems)) {
                    for (AppRow row : appRows) {
                        row.update();
                    }
                    return false;
                }
                appItems = newAppItems;
                addRows();
                return true;
            } catch (Exception ex) {
                Logger.printException(() -> "update failure", ex);
                return false;
            }
        }

        private void addRows() {
            List<Item> items = new ArrayList<>();
            for (View row : injectedRows) {
                // The item is removed if the app binds its own item with the same action.
                if (row.getParent() == container) {
                    items.add(getInjectedItem(row));
                }
            }
            items.addAll(appItems);
            sort(items);

            // The rows of unchanged items are kept, so they keep the touch and the accessibility focus.
            appRows.removeIf(row -> {
                if (appItems.contains(row.item)) {
                    return false;
                }
                container.removeView(row);
                return true;
            });
            for (int i = 0, count = items.size(); i < count; i++) {
                Item item = items.get(i);
                View view = appItems.contains(item) ? getAppRow(item) : item.row;
                if (container.getChildAt(i) != view) {
                    container.removeView(view);
                    container.addView(view, i);
                }
            }
        }

        private AppRow getAppRow(Item item) {
            for (AppRow row : appRows) {
                if (row.item.equals(item)) {
                    return row;
                }
            }
            AppRow row = new AppRow(container.getContext(), item, appList);
            appRows.add(row);
            return row;
        }
    }

    /**
     * Shows a row of the list of the app at another place, and clicks the row if it's clicked.
     */
    @SuppressLint("ViewConstructor")
    private static final class AppRow extends View {

        private final Item item;
        private final View row;
        private final ViewGroup appList;

        AppRow(Context context, Item item, ViewGroup appList) {
            super(context);
            this.item = item;
            row = item.row;
            this.appList = appList;
            setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            CharSequence description = row.getContentDescription();
            setContentDescription(description == null ? item.text : description);

            // The same as the items of Morphe.
            final int ripple = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
            if (ripple != 0) {
                setForeground(context.getDrawable(ripple));
            }
            setOnClickListener(view -> clickRow());
            update();
        }

        private void clickRow() {
            // The list handles the click of the rows that have no listener.
            if (!row.callOnClick() && appList instanceof AbsListView list) {
                final int position = list.getPositionForView(row);
                if (position != AdapterView.INVALID_POSITION && list.getAdapter().isEnabled(position)) {
                    list.performItemClick(row, position, list.getItemIdAtPosition(position));
                }
            }
        }

        /**
         * Shows changes of the row, such as an icon that is loaded later.
         */
        void update() {
            setEnabled(row.isEnabled());
            if (row.isDirty()) {
                invalidate();
            }
            if (row.getMeasuredHeight() != getMeasuredHeight()) {
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // Not wider than the row, so the row does not make a popup menu wider.
            setMeasuredDimension(resolveSize(row.getMeasuredWidth(), widthMeasureSpec), row.getMeasuredHeight());
        }

        @Override
        protected void onDraw(Canvas canvas) {
            row.draw(canvas);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }
    }
}
