/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.support.v7.widget.RecyclerView;
import android.util.Pair;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.VideoEffectsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.LithoFilterPatch.LithoLogging;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.youtube.patches.AddToQueuePatch;
import app.morphe.extension.youtube.patches.FeedFlyoutOrderPatch;
import app.morphe.extension.youtube.patches.FeedVideoActionsPatch;
import app.morphe.extension.youtube.patches.LocalQueuePatch;
import app.morphe.extension.youtube.patches.LoopCountPatch;
import app.morphe.extension.youtube.patches.MarkAsWatchedPatch;
import app.morphe.extension.youtube.patches.OpenChannelFromFeedMenuPatch;
import app.morphe.extension.youtube.patches.PictureinPictureButtonPatch;
import app.morphe.extension.youtube.patches.PlaylistCleanupPatch;
import app.morphe.extension.youtube.patches.PostImageDownloadPatch;
import app.morphe.extension.youtube.patches.PostTranslatePatch;
import app.morphe.extension.youtube.patches.SaveToWatchLaterPatch;
import app.morphe.extension.youtube.patches.ShortsAutoplayPatch;
import app.morphe.extension.youtube.patches.VideoDelayPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CopyTranscriptPatch;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchPatch;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter;
import app.morphe.extension.youtube.patches.components.PlayerFlyoutMenuComponentsFilter;
import app.morphe.extension.youtube.patches.dearrow.DeArrowTitleIcon;
import app.morphe.extension.youtube.patches.ghostplay.GhostPlayPatch;
import app.morphe.extension.youtube.patches.onthego.OnTheGoPatch;
import app.morphe.extension.youtube.patches.playback.speed.ShortsPlaybackSpeedFlyoutPatch;
import app.morphe.extension.youtube.patches.queue.PlaylistCardSource;
import app.morphe.extension.youtube.patches.queue.QueueFlyoutActions;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.videoplayer.CopyVideoLinkButton;
import app.morphe.extension.youtube.videoplayer.ExportDownloadButton;
import app.morphe.extension.youtube.videoplayer.LoopCountFlyoutButton;
import app.morphe.extension.youtube.videoplayer.PictureinPictureButton;
import app.morphe.extension.youtube.videoplayer.SaveToWatchLaterButton;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;
import app.morphe.extension.youtube.videoplayer.VideoDelayDialogButton;
import app.morphe.extension.youtube.videoplayer.VideoEffectFlyoutButton;
import app.morphe.extension.youtube.whitelist.ChannelWhitelist;

@SuppressWarnings("unused")
public final class FlyoutUtils {

    public interface ProtocolBufferFieldInterface {
        byte[] patch_getBuffer();
    }

    public interface FlyoutMenuVideoIdInterface {
        String patch_getVideoId();
    }

    public record FlyoutMenuInfo(
            LinearLayout menuContainer,
            int adjustedIndex,
            @Nullable PopupWindow popupWindow
    ) {}

    /**
     * Data a flyout button needs before it can be used. Until it is loaded, the button is disabled
     * and shows a loading text instead of its own.
     *
     * @param resource Loads in the background.
     * @param onLoaded Called on the main thread once the resource is loaded, with the text view of the button.
     *                 Returns if the button can be used.
     */
    public record FlyoutButtonResource(
            Future<?> resource,
            Predicate<TextView> onLoaded
    ) {}

    /**
     * Holds the injected items.
     * <p>
     * If the app list is a RecyclerView, the list is moved into this view below the injected items
     * and this view takes its place, so the injected items and the app items scroll together
     * as one list, such as in landscape where the menu does not fit.
     * <p>
     * Otherwise this view is placed above the app list and scrolls the injected items on its own
     * when they do not all fit. Its height is then limited by the space that the menu can use
     * in the window, which depends on the orientation and the window size, such as in split
     * screen, minus the space of the other items of the menu, so the whole menu fits.
     * <p>
     * If the user set an order for the items, the app list is hidden inside this view,
     * and {@link FeedFlyoutOrderPatch} shows its rows between the injected items.
     */
    private static final class InjectedItemsScrollView extends ScrollView {
        /**
         * Maximum part of the window that the injected items can use, so the app items stay visible.
         */
        private static final float MAX_WINDOW_HEIGHT_RATIO = 0.5f;
        /**
         * Minimum height in items, so a part of the next item is visible when the items scroll.
         */
        private static final float MIN_VISIBLE_ITEMS = 1.5f;

        private final LinearLayout itemsContainer;
        private final ViewGroup menuContainer;
        /**
         * Popup window of the menu, or null if the menu is a bottom sheet.
         */
        @Nullable
        private final PopupWindow popupWindow;
        /**
         * Width that the app gave to the menu before the items were injected, or 0 if it's not known.
         */
        private final int appMenuWidth;
        /**
         * App list that scrolls together with the injected items, or null if the injected items scroll on their own.
         */
        @Nullable
        private final ViewGroup appList;
        /**
         * If the rows of the app list are shown between the injected items, instead of the list.
         */
        private final boolean hidesAppList;
        /**
         * Divider between the injected items and the app list, or null if it's not added yet.
         */
        @Nullable
        private View divider;
        /**
         * If ScrollView is deciding to take over a touch.
         */
        private boolean interceptingTouch;

        private InjectedItemsScrollView(Context context, ViewGroup menuContainer,
                                        @Nullable PopupWindow popupWindow, @Nullable ViewGroup appList,
                                        boolean hidesAppList) {
            super(context);
            this.menuContainer = menuContainer;
            this.popupWindow = popupWindow;
            this.appList = appList;
            this.hidesAppList = hidesAppList;
            appMenuWidth = menuContainer.getWidth();

            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);

            itemsContainer = new LinearLayout(context);
            itemsContainer.setOrientation(LinearLayout.VERTICAL);

            if (appList == null) {
                addView(itemsContainer, new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                ));

                // The bottom sheet follows only one nested scrolling child, which must stay the app list.
                setNestedScrollingEnabled(false);
                return;
            }

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            if (hidesAppList) {
                // Before the items, so the rows of the app are measured before the views that show them.
                content.addView(new HiddenListLayout(context, appList), new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                ));
            }
            content.addView(itemsContainer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            if (!hidesAppList) {
                content.addView(appList, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                ));
            }
            addView(content, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            // The bottom sheet follows the first nested scrolling view it finds, which is now this view,
            // and the app list scrolls inside this view with nested scrolling.
            setNestedScrollingEnabled(true);
        }

        /**
         * The app list cannot show all its items at once, as it only lays out the items that fit.
         * It's limited to the height of this view and scrolls its items itself, while the injected
         * items above it scroll with this view. The nested scrolling methods make both scroll as one list.
         */
        @Override
        protected void measureChildWithMargins(View child, int parentWidthMeasureSpec, int widthUsed,
                                               int parentHeightMeasureSpec, int heightUsed) {
            if (appList == null || MeasureSpec.getMode(parentHeightMeasureSpec) == MeasureSpec.UNSPECIFIED
                    || !(child instanceof ViewGroup content)) {
                super.measureChildWithMargins(child, parentWidthMeasureSpec, widthUsed,
                        parentHeightMeasureSpec, heightUsed);
                return;
            }

            final int contentWidthMeasureSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                    getPaddingLeft() + getPaddingRight() + widthUsed, child.getLayoutParams().width);
            final int childWidthMeasureSpec = MeasureSpec.makeMeasureSpec(
                    MeasureSpec.getSize(contentWidthMeasureSpec), MeasureSpec.EXACTLY);
            final int unspecifiedHeightMeasureSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);

            int headerHeight = 0;
            for (int i = 0, count = content.getChildCount(); i < count; i++) {
                View contentChild = content.getChildAt(i);
                if (contentChild != appList && contentChild.getVisibility() != GONE) {
                    contentChild.measure(childWidthMeasureSpec, getChildMeasureSpec(
                            unspecifiedHeightMeasureSpec, 0, contentChild.getLayoutParams().height));
                    headerHeight += contentChild.getMeasuredHeight() + getVerticalMargins(contentChild);
                }
            }

            final int listMaxHeight = MeasureSpec.getSize(parentHeightMeasureSpec)
                    - getPaddingTop() - getPaddingBottom() - heightUsed;
            child.measure(contentWidthMeasureSpec, MeasureSpec.makeMeasureSpec(
                    headerHeight + Math.max(listMaxHeight, 0), MeasureSpec.AT_MOST));
        }

        /**
         * Scrolling down, the injected items scroll out before the app list scrolls.
         */
        @Override
        public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
            // The bottom sheet expands first, as it does with the app list.
            // This is not the touch scroll of this view, so the override below is skipped.
            super.dispatchNestedPreScroll(dx, dy, consumed, null);

            final int remainingY = dy - consumed[1];
            if (remainingY > 0) {
                final int oldScrollY = getScrollY();
                scrollBy(0, remainingY);
                consumed[1] += getScrollY() - oldScrollY;
            }
        }

        /**
         * A fling of the app list scrolls the injected items if they are partly shown,
         * or shows them if the list is at its top.
         */
        @Override
        public boolean onNestedPreFling(View target, float velocityX, float velocityY) {
            if ((velocityY > 0 && canScrollVertically(1))
                    || (velocityY < 0 && canScrollVertically(-1) && !target.canScrollVertically(-1))) {
                fling((int) velocityY);
                return true;
            }
            return super.onNestedPreFling(target, velocityX, velocityY);
        }

        /**
         * Called by the touch scroll of this view, when the drag starts on the injected items.
         * Scrolling up, the app list scrolls back to its top before the injected items are shown again.
         */
        @Override
        public boolean dispatchNestedPreScroll(int dx, int dy, @Nullable int[] consumed, @Nullable int[] offsetInWindow) {
            if (appList != null && dy < 0 && appList.canScrollVertically(-1)) {
                appList.scrollBy(0, dy);
                if (consumed != null) {
                    consumed[0] = 0;
                    consumed[1] = dy;
                }
                if (offsetInWindow != null) {
                    offsetInWindow[0] = 0;
                    offsetInWindow[1] = 0;
                }
                return true;
            }
            return super.dispatchNestedPreScroll(dx, dy, consumed, offsetInWindow);
        }

        /**
         * Scroll that the app list did not consume. The app list can report that it can still scroll
         * when it cannot, as it estimates its scroll range, so the rest must never be given back to it.
         */
        @Override
        public void onNestedScroll(View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed) {
            final int oldScrollY = getScrollY();
            scrollBy(0, dyUnconsumed);
            final int scrolledY = getScrollY() - oldScrollY;
            // This is not the touch scroll of this view, so the override below is skipped.
            super.dispatchNestedScroll(0, scrolledY, 0, dyUnconsumed - scrolledY, null);
        }

        /**
         * Called by the touch scroll of this view, when the drag starts on the injected items.
         * Scrolling down, once the injected items are scrolled out, a drag that started
         * on the injected items scrolls the app list.
         */
        @Override
        public boolean dispatchNestedScroll(int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed,
                                            @Nullable int[] offsetInWindow) {
            if (appList != null && dyUnconsumed > 0 && appList.canScrollVertically(1)) {
                appList.scrollBy(0, dyUnconsumed);
                dyConsumed += dyUnconsumed;
                dyUnconsumed = 0;
            }
            return super.dispatchNestedScroll(dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, offsetInWindow);
        }

        /**
         * Adds the view above the item of the menu at the index. If that item is the app list,
         * the list is moved into this view, which takes its place.
         *
         * @param dragHandleHeight Height of the bottom sheet drag handle, that the injected items must clear.
         */
        static InjectedItemsScrollView addToMenu(Context context, FlyoutMenuInfo menuInfo, int dragHandleHeight) {
            LinearLayout menuContainer = menuInfo.menuContainer();
            final int index = menuInfo.adjustedIndex();

            if (menuContainer.getChildAt(index) instanceof RecyclerView appList) {
                return replaceAppList(context, menuInfo, appList, dragHandleHeight, false);
            }

            InjectedItemsScrollView injectedItems = new InjectedItemsScrollView(
                    context, menuContainer, menuInfo.popupWindow(), null, false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            params.topMargin = dragHandleHeight;
            menuContainer.addView(injectedItems, index, params);
            return injectedItems;
        }

        /**
         * Moves the app list, which is the item of the menu at the index, into a new view that takes its place.
         */
        static InjectedItemsScrollView replaceAppList(Context context, FlyoutMenuInfo menuInfo, ViewGroup appList,
                                                      int dragHandleHeight, boolean hidesAppList) {
            LinearLayout menuContainer = menuInfo.menuContainer();
            final int index = menuInfo.adjustedIndex();
            ViewGroup.LayoutParams appListParams = appList.getLayoutParams();
            menuContainer.removeViewAt(index);

            InjectedItemsScrollView injectedItems = new InjectedItemsScrollView(
                    context, menuContainer, menuInfo.popupWindow(), appList, hidesAppList);
            ((MarginLayoutParams) injectedItems.itemsContainer.getLayoutParams()).topMargin = dragHandleHeight;
            menuContainer.addView(injectedItems, index, appListParams);
            return injectedItems;
        }

        /**
         * Adds the divider that separates the injected items from the app list.
         */
        void addDivider(View view) {
            ViewGroup dividerParent = appList == null ? menuContainer : (ViewGroup) itemsContainer.getParent();
            View itemsView = appList == null ? this : itemsContainer;
            dividerParent.addView(view, dividerParent.indexOfChild(itemsView) + 1);
            divider = view;
        }

        /**
         * Removes the injected item that holds the view. Once no item is left,
         * this view is removed from the menu and the app list is put back in its place.
         */
        void removeItem(View view) {
            while (view.getParent() instanceof View parent && parent != itemsContainer) {
                view = parent;
            }
            Utils.hideViewByRemovingFromParentUnderCondition(true, view);
            if (hidesAppList || itemsContainer.getChildCount() > 0) {
                return;
            }

            if (divider != null) {
                Utils.hideViewByRemovingFromParentUnderCondition(true, divider);
            }
            final int index = menuContainer.indexOfChild(this);
            ViewGroup.LayoutParams params = getLayoutParams();
            menuContainer.removeView(this);

            if (appList != null) {
                ((ViewGroup) appList.getParent()).removeView(appList);
                menuContainer.addView(appList, index, params);
            }
        }

        /**
         * The visible frame of a popup window is not limited to the screen, so the visible frame
         * of the window of the app is used, which excludes the system bars and the keyboard,
         * and is the window of the app in split screen.
         *
         * @return The height of the window that the menu can use.
         */
        private int getWindowHeight() {
            Activity activity = Utils.getActivity();
            View frameView = activity == null ? this : activity.getWindow().getDecorView();
            Rect visibleFrame = new Rect();
            frameView.getWindowVisibleDisplayFrame(visibleFrame);
            return visibleFrame.height() > 0 ? visibleFrame.height() : Dim.getScreenHeight();
        }

        /**
         * @return The height of the other items of the menu as measured in the last layout,
         *         with the paddings of the menu and the margins of the injected items.
         */
        private int getOtherItemsHeight() {
            int height = menuContainer.getPaddingTop() + menuContainer.getPaddingBottom()
                    + getVerticalMargins(this);
            for (int i = 0, count = menuContainer.getChildCount(); i < count; i++) {
                View child = menuContainer.getChildAt(i);
                if (child != this && child.getVisibility() != GONE) {
                    height += child.getMeasuredHeight() + getVerticalMargins(child);
                }
            }
            return height;
        }

        /**
         * The list of the app is measured after the injected items, and is shrunk to the space they leave,
         * so the items after the injected items are measured without a height limit.
         *
         * @return The height of the items of the menu after the injected items.
         */
        private int getFollowingItemsHeight(int widthMeasureSpec) {
            final int childWidthMeasureSpec = MeasureSpec.makeMeasureSpec(
                    MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY);
            final int childHeightMeasureSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int height = 0;
            for (int i = menuContainer.indexOfChild(this) + 1, count = menuContainer.getChildCount(); i < count; i++) {
                View child = menuContainer.getChildAt(i);
                if (child.getVisibility() != GONE) {
                    child.measure(childWidthMeasureSpec, childHeightMeasureSpec);
                    height += child.getMeasuredHeight() + getVerticalMargins(child);
                }
            }
            return height;
        }

        private static int getVerticalMargins(View view) {
            return view.getLayoutParams() instanceof MarginLayoutParams margins
                    ? margins.topMargin + margins.bottomMargin
                    : 0;
                    }

        /**
         * @return The height of a part of the second item, so the items can be seen to scroll.
         */
        private int getMinHeight() {
            View firstItem = itemsContainer.getChildAt(0);
            return firstItem == null ? 0 : (int) (firstItem.getMeasuredHeight() * MIN_VISIBLE_ITEMS);
        }

        /**
         * @return The maximum height: the space left in the window by the other items of the menu,
         *         up to a part of the window, and at least a part of the second item so the items
         *         can be seen to scroll. The menu is taller than the window only if the other items
         *         take almost all the space.
         */
        private int getMaxHeight() {
            final int windowHeight = getWindowHeight();
            final int maxHeight = Math.min(windowHeight - getOtherItemsHeight(),
                    (int) (windowHeight * MAX_WINDOW_HEIGHT_RATIO));
            return Math.max(maxHeight, getMinHeight());
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // The menu can measure its items again with their measured height as a fixed height,
            // to give all the items the same width, so the measured height is kept.
            if (getLayoutParams() != null && getLayoutParams().height >= 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }

            if (popupWindow != null) {
                // A popup window is as wide as the widest item of the menu, up to most of the window width,
                // so the injected items are not made wider than the width that the app gave to the menu,
                // and their long texts wrap as in the items of the app.
                // The injected items take all of that width, otherwise the menu is made narrower
                // than the app chose for its items, and their texts are cut.
                final int paddings = menuContainer.getPaddingLeft() + menuContainer.getPaddingRight();
                final int menuWidth = Math.max(menuContainer.getMinimumWidth(), appMenuWidth) - paddings;
                if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST
                        && menuWidth > 0 && menuWidth < MeasureSpec.getSize(widthMeasureSpec)) {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(menuWidth,
                            appMenuWidth > 0 ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST);
                }
            }

            // With the app list inside, this view uses the space that the menu gives to the list.
            if (appList != null) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }

            // The items are measured for the first time when the scroll view is measured, and the menu
            // may not measure the scroll view again, so the items are measured before its height is chosen.
            // Otherwise, the minimum height is zero, and the height depends on the space left by the
            // other items, which can be less than one item.
            if (itemsContainer.getMeasuredHeight() == 0) {
                measureChild(itemsContainer, widthMeasureSpec, heightMeasureSpec);
            }

            // The height given by a bottom sheet is ignored, as the bottom sheet can be measured
            // before the injected items are added, and it's resized afterward.
            int maxHeight = getMaxHeight();

            // A popup window keeps the space that the app chose for the menu when it was shown,
            // before the injected items were added, so the injected items use the space left
            // by the other items, and the items of the app are not cut.
            if (popupWindow != null && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
                final int menuSpace = MeasureSpec.getSize(heightMeasureSpec)
                        - getFollowingItemsHeight(widthMeasureSpec);
                maxHeight = Math.min(maxHeight, Math.max(menuSpace, getMinHeight()));
            }

            if (maxHeight > 0) {
                heightMeasureSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }

        /**
         * ScrollView ignores a drag if its content fits, and the bottom sheet leaves the drag to this view.
         * The drag must still start a nested scroll, so dragging the injected items moves the bottom sheet.
         */
        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (appList == null) {
                return super.onInterceptTouchEvent(ev);
            }
            interceptingTouch = true;
            try {
                return super.onInterceptTouchEvent(ev);
            } finally {
                interceptingTouch = false;
            }
        }

        @Override
        public boolean canScrollVertically(int direction) {
            return interceptingTouch || super.canScrollVertically(direction);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            // Without this the bottom sheet takes a vertical drag over and moves itself
            // instead of letting the injected items scroll. With the app list inside,
            // the bottom sheet follows this view as it follows the app list.
            if (appList == null && ev.getActionMasked() == MotionEvent.ACTION_DOWN &&
                    (canScrollVertically(1)
                            || canScrollVertically(-1))) {
                ViewParent parent = getParent();
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(true);
                }
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    /**
     * Holds the app list while its rows are shown elsewhere. The list has all its rows, also the rows
     * that do not fit in the menu, but takes no space.
     */
    @SuppressLint("ViewConstructor")
    private static final class HiddenListLayout extends FrameLayout {

        private HiddenListLayout(Context context, ViewGroup appList) {
            super(context);
            setVisibility(INVISIBLE);
            addView(appList, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // A ListView only measures its first row if the height is not specified.
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Integer.MAX_VALUE >> 2, MeasureSpec.AT_MOST));
            setMeasuredDimension(getMeasuredWidth(), 0);
        }
    }

    /**
     * Playlist pages use the playlist id with this prefix as their browse id.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    private static final byte[] PLAYLIST_ID_PREFIX_BYTES =
            getAsciiBytes("playlist?list=");
    /**
     * Thumbnail urls of a video. Some thumbnails are webp images, such as the
     * thumbnails of videos saved from the recommended downloads, or are localized (vi_lc).
     */
    private static final List<byte[]> THUMBNAIL_VIDEO_ID_PREFIXES_BYTES = List.of(
            getAsciiBytes(".ytimg.com/vi/"),
            getAsciiBytes(".ytimg.com/vi_webp/"),
            getAsciiBytes(".ytimg.com/vi_lc/")
    );
    /**
     * The icon names of the Save to playlist item, by preference.
     * The item uses the icon of a playlist or of a bookmark, depending on the app version.
     */
    private static final String[] SAVE_TO_PLAYLIST_ICON_NAMES = {"PLAYLIST_ADD", "ADD_TO_PLAYLIST", "BOOKMARK", "SAVE"};
    private static final Pattern SAVE_TO_PLAYLIST_BUTTON_PATTERN =
            Pattern.compile(String.join("|", SAVE_TO_PLAYLIST_ICON_NAMES));
    private static final Pattern APP_SAVE_BUTTON_PATTERN =
            Pattern.compile("WATCH_LATER|" + SAVE_TO_PLAYLIST_BUTTON_PATTERN.pattern());
    /**
     * Icon names of the download items, such as download, resume, or remove from downloads.
     */
    private static final String APP_DOWNLOAD_BUTTON_PREFIX = "OFFLINE";
    private static final List<byte[]> SHORTS_VIDEO_ELEMENT_BYTES = List.of(
            getAsciiBytes("history-shorts-shelf-item"),
            getAsciiBytes("shorts-shelf-item")
    );
    /**
     * Menus of the videos in the list of the watch page.
     */
    private static final byte[] WATCH_RELATED_MENU_BYTES = getAsciiBytes("watch-related-menu-button");
    /**
     * Command of the Save to playlist item. The server leaves the save items out of the menus
     * of the videos in the watch page of a video for kids, and of the Shorts in the feed.
     */
    private static final byte[] ADD_TO_PLAYLIST_COMMAND_BYTES = getAsciiBytes("add_to_playlist");
    private static final List<byte[]> HORIZONTAL_SHELF_HISTORY_BYTES = List.of(
            getAsciiBytes("horizontal_shelf.e"),
            getAsciiBytes("FEhistory")
    );

    private static final int SECONDARY_CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "list_item_secondary_container");
    // 20.21 has no container, and its secondary views are direct children of the item.
    private static final List<Integer> SECONDARY_VIEW_IDS = List.of(
            SECONDARY_CONTAINER_ID,
            ResourceUtils.getIdentifier(ResourceType.ID, "list_item_text_secondary"),
            ResourceUtils.getIdentifier(ResourceType.ID, "list_item_text_secondary_separator"),
            ResourceUtils.getIdentifier(ResourceType.ID, "list_item_icon_secondary")
    );
    private static final int ITEM_TEXT_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "list_item_text");
    /**
     * Texts of a card that can be a title, and not only a symbol or a single digit.
     */
    private static final Pattern CARD_TEXT_PATTERN = Pattern.compile("\\p{L}|\\p{Nd}{2}");
    private static final StringRef LOADING_BUTTON_TEXT = StringRef.sfc("morphe_loading");

    private static final List<WeakReference<TextView>> customItemTextRefs = new ArrayList<>();

    private static String currentButtonName = "";
    private static int currentButtonIndex;
    private static final List<Pair<String, Integer>> visibleFlyoutButtons = new ArrayList<>();
    /**
     * Text of the visible flyout buttons, by their name, to find the views of the buttons in the menu.
     */
    private static final Map<String, String> visibleFlyoutButtonTexts = new HashMap<>();
    /**
     * Name of the visible flyout buttons, by their text, to find the buttons of the views in the menu.
     */
    private static final Map<String, String> visibleFlyoutButtonNames = new HashMap<>();
    /**
     * If the app menu has a save item, also if the item is hidden by a Morphe setting.
     */
    private static boolean flyoutHasAppSaveButton;
    /**
     * Injected save item. The app menu can bind its items after the injected items are added.
     */
    private static WeakReference<View> injectedSaveButtonRef = new WeakReference<>(null);
    /**
     * If the app menu has a download item, also if the item is hidden by a Morphe setting.
     */
    private static boolean flyoutHasAppDownloadButton;
    /**
     * Injected download item, removed like the injected save item.
     */
    private static WeakReference<View> injectedDownloadButtonRef = new WeakReference<>(null);

    private static WeakReference<View> senderViewRef = new WeakReference<>(null);


    /**
     * If the elements were added to the open menu. Menus opened on top of it, or opened before it closes,
     * only get the elements of nested menus.
     */
    private static boolean flyoutElementsAdded;
    /**
     * The menu that the elements were last added to.
     */
    private static WeakReference<Object> flyoutElementsPanelRef = new WeakReference<>(null);
    private static Dialog flyoutDialog;
    private static PopupWindow flyoutPopupWindow;
    private static String flyoutVideoId = "";
    private static String flyoutPlaylistId = "";
    /**
     * The buffer of the open menu, if the menu has one.
     */
    @Nullable
    private static byte[] flyoutBuffer;

    private static boolean isMyTabHistoryFlyout;
    private static boolean isShortFlyout;
    /**
     * Menu of a video in the watch page of a video for kids, or of a Short in the feed, which has no save item.
     * The server data is used, as a save item hidden by a Morphe setting can be left out before the app binds it.
     */
    private static boolean isVideoFlyoutWithoutSaveItem;
    /**
     * If the open menu is the menu of the Shorts player, which has another layout
     * and only gets the items that apply to the playing Short.
     */
    private static boolean isShortsPlayerFlyout;

    /**
     * Items of the menu of the Shorts player, to tell it apart from the other
     * bottom sheets opened in the Shorts player, such as the share sheet.
     */
    private static final List<String> SHORTS_PLAYER_MENU_BUTTONS = List.of(
            "ALIGN_LEFT", // Description.
            "NERD_STATS", // Stats for nerds.
            "FLAG",       // Report.
            "FEEDBACK"    // Send feedback.
    );
    /**
     * Channel of the video of the open menu. It loads in the background, so the menu never waits for it.
     */
    @Nullable
    private static ChannelIdRequest flyoutChannelIdRequest;

    public static byte[] getAsciiBytes(String string) {
        return string.getBytes(StandardCharsets.US_ASCII);
    }

    public static String getFlyoutVideoId() {
        return flyoutVideoId;
    }

    @Nullable
    private static PlaylistCardSource.Selection nativeQueuePlaylistSource;

    public static String getNativeQueuePlaylistId() {
        return nativeQueuePlaylistSource == null ? "" : nativeQueuePlaylistSource.playlistId();
    }

    public static boolean isNativeQueuePlaylistMenu() {
        return nativeQueuePlaylistSource != null && nativeQueuePlaylistSource.playlist();
    }

    public static void setNativeQueuePlaylistId(String playlistId) {
        if (AddToQueuePatch.isPatchIncluded() && AddToQueuePatch.isNativeQueueEnabled()) {
            nativeQueuePlaylistSource = new PlaylistCardSource.Selection(playlistId,
                    !playlistId.isEmpty() || isNativeQueuePlaylistMenu());
        }
    }

    /**
     * @return If the open menu is of a Short in the feed or on a channel, and not of the Shorts player.
     */
    public static boolean isShortsFeedMenu() {
        // The buffer is cleared when the menu closes, but the Shorts flag is not.
        return isShortFlyout && flyoutBuffer != null && !ShortsPlayerState.isOpen();
    }

    public static String getFlyoutPlaylistId() {
        return flyoutPlaylistId;
    }

    /**
     * Unlike {@link #getFlyoutPlaylistId()}, this also finds the short ids of newer playlists and Watch later.
     * The menu of a playlist has its link and its browse id, and only an id that is in both is returned,
     * so the end of the id is certain.
     *
     * @return The playlist of the menu of a playlist, or empty if the menu is not the menu of a playlist.
     */
    public static String getFlyoutPlaylistIdOfMenu() {
        byte[] buffer = flyoutBuffer;
        if (buffer == null) {
            return "";
        }
        final int index = byteIndexOf(buffer, PLAYLIST_ID_PREFIX_BYTES);
        if (index < 0) {
            return "";
        }

        final int start = index + PLAYLIST_ID_PREFIX_BYTES.length;
        int end = start;
        while (end < buffer.length && BaseVideoInformation.isIdCharacter(buffer[end])) {
            end++;
        }
        // The link can be followed by a length byte that looks like part of the id.
        for (int candidateEnd = end; candidateEnd > start + 1; candidateEnd--) {
            String candidate = new String(buffer, start, candidateEnd - start, StandardCharsets.US_ASCII);
            byte[] browseId = getAsciiBytes(PLAYLIST_BROWSE_ID_PREFIX + candidate);
            int browseIndex = byteIndexOf(buffer, browseId);
            while (browseIndex >= 0) {
                final int after = browseIndex + browseId.length;
                if (after >= buffer.length || !BaseVideoInformation.isIdCharacter(buffer[after])) {
                    return candidate;
                }
                browseIndex = byteIndexOf(buffer, browseId, browseIndex + 1);
            }
        }
        return "";
    }

    /**
     * Some menus, such as the menus of the downloads list, have no description to find
     * the video by. Their buffer is of a single video, so its first thumbnail is of that video.
     *
     * @return The video of the first thumbnail of the open menu, or an empty string if there is none.
     */
    public static String getFlyoutThumbnailVideoId() {
        byte[] buffer = flyoutBuffer;
        if (buffer == null) {
            return "";
        }

        int videoIdStart = -1;
        for (byte[] prefix : THUMBNAIL_VIDEO_ID_PREFIXES_BYTES) {
            final int index = byteIndexOf(buffer, prefix);
            if (index >= 0 && (videoIdStart < 0 || index + prefix.length < videoIdStart)) {
                videoIdStart = index + prefix.length;
            }
        }
        if (videoIdStart < 0 || videoIdStart + VideoInformation.VIDEO_ID_LENGTH > buffer.length) {
            return "";
        }
        return new String(buffer, videoIdStart, VideoInformation.VIDEO_ID_LENGTH, StandardCharsets.US_ASCII);
    }

    public static boolean hasVisibleFlyoutButton(String buttonName) {
        for (Pair<String, Integer> button : visibleFlyoutButtons) {
            if (button.first.equals(buttonName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The channel request of the video of the open menu, or null if the menu has no video,
     *         such as the player settings.
     */
    @Nullable
    public static ChannelIdRequest getFlyoutChannelIdRequest() {
        // The menus of the full history list are not litho elements, and the menu
        // of the Shorts player belongs to the playing Short, so their request starts here.
        if (flyoutChannelIdRequest == null) {
            String videoId = isShortsPlayerFlyout && flyoutVideoId.isEmpty()
                    ? VideoInformation.getVideoId()
                    : flyoutVideoId;
            if (!videoId.isEmpty()) {
                flyoutChannelIdRequest = ChannelIdRequest.fetchRequestIfNeeded(videoId);
            }
        }
        return flyoutChannelIdRequest;
    }

    /**
     * @return The channel name of the video of the open menu, or an empty string if it is not loaded yet.
     */
    public static String getFlyoutChannelName() {
        if (flyoutChannelIdRequest != null && flyoutChannelIdRequest.fetchIsDone()) {
            // The request is done, so this does not wait.
            Pair<String, String> channelInfo = flyoutChannelIdRequest.getChannelInfo();
            if (channelInfo != null) {
                return channelInfo.first;
            }
        }
        return "";
    }

    /**
     * Injection point.
     */
    public static void setBottomSheetFlyout(Dialog dialog) {
        if (dialog == null) {
            return;
        }
        FeedVideoActionsPatch.onFlyoutCreated();
        if (OnTheGoPatch.isPatchIncluded()) {
            OnTheGoPatch.onFlyoutCreated();
        }
        flyoutDialog = dialog;

        Window window = dialog.getWindow();
        if (window != null) {
            addFlyoutElementsWhenShown(dialog, window.getDecorView());
        }
    }

    /**
     * Injection point.
     */
    public static void setPopupWindowFlyout(PopupWindow popupWindow) {
        if (popupWindow == null) {
            return;
        }
        FeedVideoActionsPatch.onFlyoutCreated();
        if (OnTheGoPatch.isPatchIncluded()) {
            OnTheGoPatch.onFlyoutCreated();
        }
        flyoutPopupWindow = popupWindow;
        if (GlassMenusPatch.isPatchIncluded()) {
            GlassMenusPatch.onPopupWindow(popupWindow);
        }

        // The app can set the content view after this call, in the same method that shows the popup.
        Utils.runOnMainThreadDelayed(() -> {
            View contentView = popupWindow.getContentView();
            if (contentView != null) {
                addFlyoutElementsWhenShown(popupWindow, contentView);
            }
        }, 0);
    }

    /**
     * Adds a draw listener to the window of a Litho list while the list is in a window,
     * as the app does with its own draw listener of the list.
     * The app creates a list for every feed, page and menu while it is open,
     * so a listener kept after the list leaves its window keeps the list in memory.
     */
    public static void addListDrawListener(RecyclerView list, ViewTreeObserver.OnDrawListener listener) {
        WindowListeners.addWhileAttached(list,
                observer -> observer.addOnDrawListener(listener),
                observer -> observer.removeOnDrawListener(listener));
    }

    public static void dismissFlyout() {
        if (flyoutDialog != null) {
            flyoutDialog.dismiss();
            flyoutDialog = null;
        }
        if (flyoutPopupWindow != null) {
            flyoutPopupWindow.dismiss();
            flyoutPopupWindow = null;
        }
    }

    /**
     * The menu is not shown yet when it is created. The show and dismiss listeners of the menu
     * are used by the app, while a view can have any number of attach listeners.
     *
     * @param flyoutView View that is attached to the window while the menu is open.
     */
    private static void addFlyoutElementsWhenShown(Object flyoutPanel, View flyoutView) {
        Runnable addElements = () -> {
            if (!flyoutElementsAdded) {
                flyoutElementsAdded = true;
                flyoutElementsPanelRef = new WeakReference<>(flyoutPanel);
                addFlyoutElements(flyoutPanel);
                onFlyoutListBound(flyoutPanel);
            } else if (flyoutElementsPanelRef.get() != flyoutPanel) {
                // The menu of the additional player settings is shown before the player settings menu closes,
                // so the state of the player settings menu is not reset.
                flyoutElementsPanelRef = new WeakReference<>(flyoutPanel);
                addNestedFlyoutElements(flyoutPanel);
            }
        };

        flyoutView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View view) {
                // After the current layout pass, that binds the items of the menu.
                view.post(addElements);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View view) {
                view.removeOnAttachStateChangeListener(this);
                // A dialog is still showing while its window is removed.
                Utils.runOnMainThreadDelayed(() -> {
                    if ((flyoutDialog == null || !flyoutDialog.isShowing())
                            && (flyoutPopupWindow == null || !flyoutPopupWindow.isShowing())) {
                        resetFlyoutIds();
                    }
                }, 0);
            }
        });

        // The app can show the menu before this call.
        if (flyoutView.isAttachedToWindow()) {
            flyoutView.post(addElements);
        }
    }

    private static void resetFlyoutIds() {
        flyoutElementsAdded = false;
        visibleFlyoutButtons.clear();
        visibleFlyoutButtonTexts.clear();
        visibleFlyoutButtonNames.clear();
        flyoutHasAppSaveButton = false;
        injectedSaveButtonRef = new WeakReference<>(null);
        flyoutHasAppDownloadButton = false;
        injectedDownloadButtonRef = new WeakReference<>(null);
        currentButtonIndex = 0;
        flyoutVideoId = "";
        flyoutPlaylistId = "";
        nativeQueuePlaylistSource = null;
        flyoutBuffer = null;
        isVideoFlyoutWithoutSaveItem = false;
        if (flyoutChannelIdRequest != null) {
            // The buttons waiting for the channel are gone with the menu.
            flyoutChannelIdRequest.cancelIfNotDone();
            flyoutChannelIdRequest = null;
        }
        isShortsPlayerFlyout = false;
        // Moving the list of the player menu binds its items again, after the field was reset.
        // Otherwise, the next menu is treated as the player menu.
        PlayerFlyoutMenuComponentsFilter.resetTopFlyoutMenuVisible();
    }

    /**
     * @return If the open menu is of a video in a list, such as a feed, and not of the video player,
     *         the Shorts player or a playlist.
     */
    private static boolean isFeedVideoFlyout() {
        return !flyoutVideoId.isEmpty() && flyoutPlaylistId.isEmpty() && !isShortsPlayerFlyout
                && !PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible();
    }

    private static void addFlyoutElements(Object flyoutPanel) {
        int nextButtonIndex = 0;

        // The items of the menu that is closing are gone, and their typeface is copied
        // onto whatever this call adds instead.
        customItemTextRefs.clear();

        isShortsPlayerFlyout = isShortsPlayerMenu();

        FlyoutMenuInfo sortableMenu = FeedFlyoutOrderPatch.isPatchIncluded() && isFeedVideoFlyout()
                ? getFlyoutMenuInfo(flyoutPanel)
                : null;
        ViewGroup sortableList = sortableMenu == null ? null : getAppList(sortableMenu);
        final boolean sortItems = sortableList != null && FeedFlyoutOrderPatch.isOrderSet();
        if (sortItems) {
            InjectedItemsScrollView.replaceAppList(sortableList.getContext(), sortableMenu, sortableList,
                    getDragHandleHeight(sortableMenu.menuContainer()), true);
        }

        if (isShortsPlayerFlyout) {
            nextButtonIndex = addShortsPlayerFlyoutButtons(flyoutPanel, nextButtonIndex);
        } else {
            nextButtonIndex = addVideoFlyoutButtons(flyoutPanel, nextButtonIndex);
        }
        // Menus opened without an element, such as the player settings menu, do not set the sender.
        // Otherwise, they get the items of the post the previous menu was opened from.
        senderViewRef = new WeakReference<>(null);

        if (nextButtonIndex > 0 && !sortItems) {
            addFlyoutMenuItem(flyoutPanel, null, null, null, null, nextButtonIndex, true, null, null, true);
        }

        if (sortableList != null) {
            InjectedItemsScrollView injectedItems = getInjectedItems(sortableMenu.menuContainer());
            LinearLayout itemsContainer = injectedItems == null ? null : injectedItems.itemsContainer;
            if (sortItems) {
                FeedFlyoutOrderPatch.showInOrder(itemsContainer, sortableList);
            } else {
                FeedFlyoutOrderPatch.discover(itemsContainer, sortableList);
            }
        }

        // Reset 'topFlyoutMenuVisible' field, once the buttons have been injected into the player's
        // overlay settings, to prevent them from also being added into nested menus.
        PlayerFlyoutMenuComponentsFilter.resetTopFlyoutMenuVisible();
    }

    /**
     * @return The list with the items of the app, before any item is added, or null if the menu has no list.
     */
    @Nullable
    private static ViewGroup getAppList(FlyoutMenuInfo menuInfo) {
        View view = menuInfo.menuContainer().getChildAt(menuInfo.adjustedIndex());
        if (view instanceof RecyclerView || view instanceof AbsListView) {
            return (ViewGroup) view;
        }
        Logger.printDebug(() -> "Menu has no list: " + view);
        return null;
    }

    /**
     * Adds the elements of a menu opened on top of another menu, or opened before another menu closes.
     * The state of the flyout is still the state of the other menu, so only elements that do not use it are added.
     */
    private static void addNestedFlyoutElements(Object flyoutPanel) {
        Logger.printDebug(() -> "Adding the elements of a nested menu");
        int nextButtonIndex = 0;

        // The items of the other menu are not in this menu.
        customItemTextRefs.clear();

        if (LoopCountPatch.isPatchIncluded()) {
            nextButtonIndex = LoopCountFlyoutButton.addFlyoutButton(flyoutPanel, nextButtonIndex, "", false);
        }

        if (nextButtonIndex > 0) {
            addFlyoutMenuItem(flyoutPanel, null, null, null, null, nextButtonIndex, true, null, null, true);
        }
    }

    /**
     * @return If the menu is the menu of the Shorts player, and not another bottom sheet
     *         opened in the Shorts player, such as the share sheet or the menu of a comment.
     */
    private static boolean isShortsPlayerMenu() {
        if (!ShortsPlayerState.isOpen()
                || isShortFlyout
                // Menus opened inside a panel, such as the menu of a comment.
                || EngagementPanel.getLastOpenedShortsPanelId() != null) {
            return false;
        }
        for (Pair<String, Integer> button : visibleFlyoutButtons) {
            if (SHORTS_PLAYER_MENU_BUTTONS.contains(button.first)) {
                return true;
            }
        }
        return false;
    }

    private static int addShortsPlayerFlyoutButtons(Object flyoutPanel, int nextButtonIndex) {
        if (ShortsPlaybackSpeedFlyoutPatch.isPatchIncluded()
                && ShortsPlaybackSpeedFlyoutPatch.showFlyoutButton()) {
            nextButtonIndex = ShortsPlaybackSpeedFlyoutPatch.addFlyoutButton(flyoutPanel, nextButtonIndex);
        }

        if (ShortsAutoplayPatch.isPatchIncluded()) {
            nextButtonIndex = ShortsAutoplayPatch.addFlyoutButton(flyoutPanel, nextButtonIndex);
        }

        String flyoutVideoId = getFlyoutVideoId();
        String shortVideoId = flyoutVideoId.isEmpty() ? VideoInformation.getVideoId() : flyoutVideoId;

        if (CopyVideoLinkButton.isPatchIncluded()) {
            nextButtonIndex = CopyVideoLinkButton.addFlyoutButton(flyoutPanel, nextButtonIndex, flyoutVideoId);
        }

        if (CopyTranscriptPatch.isPatchIncluded()) {
            nextButtonIndex = CopyTranscriptPatch.addFlyoutButton(flyoutPanel, nextButtonIndex, shortVideoId);
        }

        if (ShortsDownloadButton.isPatchIncluded()) {
            nextButtonIndex = ShortsDownloadButton.addFlyoutButton(flyoutPanel, nextButtonIndex, shortVideoId, true, null);
        }

        nextButtonIndex = AiSListSubmitDialog.addFlyoutButton(flyoutPanel, nextButtonIndex, shortVideoId);

        return ChannelWhitelist.addFlyoutButtons(flyoutPanel, nextButtonIndex, false);
    }

    private static int addVideoFlyoutButtons(Object flyoutPanel, int nextButtonIndex) {
        String flyoutVideoId = getFlyoutVideoId();

        // Only added to the menus of posts with images.
        if (PostImageDownloadPatch.ENABLED) {
            nextButtonIndex = PostImageDownloadPatch.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    senderViewRef.get()
            );
        }

        // Only added to the menus of posts with a text.
        if (PostTranslatePatch.ENABLED) {
            nextButtonIndex = PostTranslatePatch.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    senderViewRef.get(),
                    flyoutBuffer,
                    flyoutVideoId
            );
        }

        // region to show the following buttons only for specific flyout menus.
        String allButtonsVideoId;
        if (!flyoutVideoId.isEmpty()) {
            allButtonsVideoId = flyoutVideoId;
        } else if (PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible()) {
            allButtonsVideoId = VideoInformation.getVideoId();
        } else {
            allButtonsVideoId = "";
        }

        if (!allButtonsVideoId.isEmpty()) {
            if (!(isMyTabHistoryFlyout && LocalQueuePatch.isEnabled())) {
                nextButtonIndex = AddToQueuePatch.addFlyoutButton(
                        flyoutPanel,
                        nextButtonIndex,
                        allButtonsVideoId
                );
            }

            nextButtonIndex = AiSListSubmitDialog.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    allButtonsVideoId
            );

            // Not in the menu of the video player, where it would only restart the video
            // that is already in the watch history.
            if (GhostPlayPatch.isPatchIncluded() && !flyoutVideoId.isEmpty()) {
                nextButtonIndex = GhostPlayPatch.addFlyoutButton(
                        flyoutPanel,
                        nextButtonIndex,
                        flyoutVideoId
                );
            }

            // Not in the menu of the video player either: the video that is playing is added to the
            // watch history by the app itself.
            if (MarkAsWatchedPatch.isPatchIncluded() && !flyoutVideoId.isEmpty()) {
                nextButtonIndex = MarkAsWatchedPatch.addFlyoutButton(
                        flyoutPanel,
                        nextButtonIndex,
                        flyoutVideoId
                );
            }

            // Not in the menu of the video player, which shows the channel below the video.
            if (OpenChannelFromFeedMenuPatch.isPatchIncluded() && !flyoutVideoId.isEmpty()) {
                nextButtonIndex = OpenChannelFromFeedMenuPatch.addFlyoutButton(flyoutPanel, nextButtonIndex);
            }

            nextButtonIndex = ChannelWhitelist.addFlyoutButtons(flyoutPanel, nextButtonIndex, isMyTabHistoryFlyout);
        } else if (PlaylistCleanupPatch.isPatchIncluded()) {
            nextButtonIndex = PlaylistCleanupPatch.addFlyoutButton(flyoutPanel, nextButtonIndex);
        }

        // Check the patch first. Loading the button classes runs their static
        // initializer, which counts the overlay button even if the patch is excluded.
        if (PictureinPictureButtonPatch.isPatchIncluded()) {
            nextButtonIndex = PictureinPictureButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible(),
                    isShortFlyout
            );
        }

        if (SaveToWatchLaterPatch.isPatchIncluded()) {
            nextButtonIndex = SaveToWatchLaterButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    flyoutVideoId,
                    isVideoFlyoutWithoutSaveItem,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible()
            );
        }

        if (isShortFlyout && CopyTranscriptPatch.isPatchIncluded()) {
            nextButtonIndex = CopyTranscriptPatch.addFlyoutButton(flyoutPanel, nextButtonIndex, flyoutVideoId);
        }

        // The menus of Shorts in the feed have no download option,
        // and the menus of some videos have none, such as videos only Premium members can download.
        if (ShortsDownloadButton.isPatchIncluded()) {
            nextButtonIndex = ShortsDownloadButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    flyoutVideoId,
                    isShortFlyout,
                    flyoutBuffer
            );
        }

        if (ExportDownloadButton.isPatchIncluded()) {
            nextButtonIndex = ExportDownloadButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    allButtonsVideoId
            );
        }

        // Only added to the video player menu, if the menu has no On-the-go item.
        if (OnTheGoPatch.isPatchIncluded()) {
            nextButtonIndex = OnTheGoPatch.addFlyoutButton(flyoutPanel, nextButtonIndex);
        }

        if (VideoDelayPatch.isPatchIncluded()) {
            nextButtonIndex = VideoDelayDialogButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible()
            );
        }

        if (VideoEffectsPatch.isPatchIncluded()) {
            nextButtonIndex = VideoEffectFlyoutButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible()
            );
        }

        if (LoopCountPatch.isPatchIncluded()) {
            nextButtonIndex = LoopCountFlyoutButton.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    flyoutVideoId,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible()
            );
        }

        if (TranscriptSearchPatch.isPatchIncluded()) {
            nextButtonIndex = TranscriptSearchPatch.addFlyoutButton(
                    flyoutPanel,
                    nextButtonIndex,
                    PlayerFlyoutMenuComponentsFilter.getTopFlyoutMenuVisible(),
                    isShortFlyout
            );
        }

        return nextButtonIndex;
    }

    /**
     * Applies the changes that are only possible once the menu list has bound its items.
     * Idempotent, so it can run on every layout pass and reapply itself after the app
     * binds the list again.
     */
    private static void onFlyoutListBound(Object flyoutPanel) {
        try {
            FlyoutMenuInfo menuInfo = getFlyoutMenuInfo(flyoutPanel);
            if (menuInfo == null) {
                return;
            }

            // The items are inside the list, which is the last view of the menu container.
            LinearLayout menuContainer = menuInfo.menuContainer();
            View lastChild = menuContainer.getChildAt(menuContainer.getChildCount() - 1);
            if (lastChild instanceof InjectedItemsScrollView injectedItems && injectedItems.appList != null) {
                lastChild = injectedItems.appList;
            }
            if (!(lastChild instanceof ViewGroup itemList) || itemList.getChildCount() == 0) {
                return;
            }

            copyListItemTypeface(itemList);
            AddToQueuePatch.onListBound(itemList);
        } catch (Exception ex) {
            Logger.printException(() -> "onFlyoutListBound failure", ex);
        }
    }

    /**
     * The app applies its own font weight to the menu items after they are bound,
     * so the custom item only matches them by taking the typeface of a bound item.
     */
    private static void copyListItemTypeface(ViewGroup itemList) {
        if (customItemTextRefs.isEmpty() || ITEM_TEXT_ID == 0) {
            return;
        }

        if (itemList.getChildAt(0).findViewById(ITEM_TEXT_ID) instanceof TextView itemText) {
            Typeface itemTypeface = itemText.getTypeface();

            for (WeakReference<TextView> customItemTextRef : customItemTextRefs) {
                TextView customItemText = customItemTextRef.get();
                // setTypeface always requests a layout, so only call it when the font really differs.
                if (customItemText != null && customItemText.getTypeface() != itemTypeface) {
                    customItemText.setTypeface(itemTypeface);
                }
            }
        }
    }

    /**
     * @return The height of the bottom sheet drag handle, or zero if the menu has no handle.
     * The handle is drawn over the top of the menu instead of being laid out in it,
     * so the first item has to be pushed down by its height.
     */
    private static int getDragHandleHeight(ViewGroup menuContainer) {
        for (int i = 0, count = menuContainer.getChildCount(); i < count; i++) {
            // The handle is an ImageView, or a plain View on older app versions.
            View child = menuContainer.getChildAt(i);
            if (!(child instanceof ViewGroup)) {
                return child.getHeight();
            }
        }

        return 0;
    }

    public static int addFlyoutButton(
            Object flyoutPanel,
            Drawable icon,
            String text,
            View.OnClickListener clickListener,
            int index
    ) {
        return addFlyoutMenuItem(flyoutPanel, icon, null, text, clickListener, index, false, null, null, true);
    }

    /**
     * Adds an item that the menus of feed videos can have, which the user can sort and hide.
     *
     * @param id Identifies the item in the settings, also after the language or the text changes: the name of
     *           the string with the name of the item, or the name of the button of the app that the item replaces.
     */
    public static int addFlyoutButton(
            Object flyoutPanel,
            Drawable icon,
            String id,
            String text,
            View.OnClickListener clickListener,
            int index
    ) {
        return addFlyoutMenuItem(flyoutPanel, icon, id, text, clickListener, index, false, null, null, true);
    }

    /**
     * Adds a save or download item, which is removed if the app menu binds its own item afterward.
     *
     * @param isDownload If the item is a download item, otherwise it is a save item.
     */
    public static int addFlyoutSaveButton(
            Object flyoutPanel,
            Drawable icon,
            String id,
            String text,
            View.OnClickListener clickListener,
            int index,
            boolean isDownload
    ) {
        final int nextIndex = addFlyoutButton(flyoutPanel, icon, id, text, clickListener, index);
        // The index stays the same if the item is hidden.
        if (nextIndex > index && !customItemTextRefs.isEmpty()) {
            WeakReference<View> injectedRef = new WeakReference<>(customItemTextRefs.get(customItemTextRefs.size() - 1).get());
            if (isDownload) {
                injectedDownloadButtonRef = injectedRef;
            } else {
                injectedSaveButtonRef = injectedRef;
            }
        }
        return nextIndex;
    }

    /**
     * @return If the app menu has its own item to save the video. The name of the item does not depend on the language.
     */
    public static boolean hasAppSaveButton() {
        return flyoutHasAppSaveButton;
    }

    /**
     * @return If the app menu has its own item to download the video, or to manage its download.
     */
    public static boolean hasAppDownloadButton() {
        return flyoutHasAppDownloadButton;
    }

    /**
     * Removes an injected save or download item, once the app menu has bound its own item.
     */
    private static void removeInjectedItem(@Nullable View view) {
        if (view == null) {
            return;
        }

        ViewParent parent = view.getParent();
        while (parent != null && !(parent instanceof InjectedItemsScrollView)) {
            parent = parent.getParent();
        }
        if (parent instanceof InjectedItemsScrollView injectedItems) {
            injectedItems.removeItem(view);
            if (flyoutPopupWindow != null && flyoutPopupWindow.isShowing()) {
                flyoutPopupWindow.update();
            }
        }
    }

    /**
     * @param buttonResource Data the button needs. The button is disabled until it is loaded.
     */
    public static int addFlyoutButton(
            Object flyoutPanel,
            Drawable icon,
            String id,
            String text,
            View.OnClickListener clickListener,
            int index,
            FlyoutButtonResource buttonResource
    ) {
        return addFlyoutMenuItem(flyoutPanel, icon, id, text, clickListener, index, false, buttonResource, null, true);
    }

    /**
     * Adds a button with a view at its end, such as controls that change a value without closing the menu.
     *
     * @param endView View shown at the end of the button, in place of the secondary text and icon of the app items.
     *                If the button is not enabled, the end view must disable its own controls.
     * @param enabled If the button can be used.
     */
    public static int addFlyoutButton(
            Object flyoutPanel,
            @Nullable Drawable icon,
            String text,
            View.OnClickListener clickListener,
            int index,
            View endView,
            boolean enabled
    ) {
        return addFlyoutMenuItem(flyoutPanel, icon, null, text, clickListener, index, false, null, endView, enabled);
    }

    private static int addFlyoutMenuItem(
            Object flyoutPanel,
            @Nullable Drawable icon,
            @Nullable String id,
            @Nullable String text,
            @Nullable View.OnClickListener clickListener,
            int index,
            boolean isDivider,
            @Nullable FlyoutButtonResource buttonResource,
            @Nullable View endView,
            boolean enabled
    ) {
        try {
            if (id != null && isFeedVideoFlyout()
                    && LayoutComponentsFilter.shouldHideInjectedFeedFlyoutItem(getFlyoutItemName(id, text))) {
                return index;
            }

            FlyoutMenuInfo menuInfo = getFlyoutMenuInfo(flyoutPanel);
            if (menuInfo == null) {
                return -1;
            }

            Context context = Utils.getActivity();
            if (context == null) {
                return -1;
            }

            LinearLayout menuContainer = menuInfo.menuContainer();
            InjectedItemsScrollView currentInjectedItems = getInjectedItems(menuContainer);

            if (isDivider) {
                if (currentInjectedItems == null) {
                    return -1;
                }

                currentInjectedItems.addDivider(createFlyoutDivider(context));
            } else {
                if (currentInjectedItems == null) {
                    // The injected items end up under the drag handle, so they have to clear it.
                    currentInjectedItems = InjectedItemsScrollView.addToMenu(
                            context, menuInfo, getDragHandleHeight(menuContainer));
                }

                View item = addFlyoutButton(
                        context,
                        currentInjectedItems.itemsContainer,
                        icon,
                        text,
                        clickListener,
                        buttonResource,
                        endView,
                        enabled
                );
                item.setTag(id);
                currentInjectedItems.itemsContainer.addView(item);
            }

            PopupWindow popupWindow = menuInfo.popupWindow();
            if (popupWindow != null) {
                popupWindow.update();
            }

            return index + 1;
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutMenuItem failure", ex);
        }

        return -1;
    }

    /**
     * @return The view with the injected items, or null if no item was added to the menu.
     */
    @Nullable
    private static InjectedItemsScrollView getInjectedItems(LinearLayout menuContainer) {
        for (int i = 0, count = menuContainer.getChildCount(); i < count; i++) {
            if (menuContainer.getChildAt(i) instanceof InjectedItemsScrollView injectedItems) {
                return injectedItems;
            }
        }
        return null;
    }

    /**
     * @param id   The id of an item of the menus of feed videos.
     * @param text The text of the item in the menu.
     * @return The name of the item in the settings, without a changing part such as the size of the queue.
     */
    public static String getFlyoutItemName(String id, String text) {
        return id.startsWith("morphe_") ? str(id) : text;
    }

    /**
     * Injection point.
     * <p>
     * The server gives the save button of a Short either as an action button, which the Shorts filter hides,
     * or as an item of the menu of the Shorts player.
     *
     * @param buttonText The text of the item.
     * @return The text of the item, or null for the app to leave the item out of the menu.
     */
    @Nullable
    public static CharSequence hideShortsSaveButton(@Nullable Enum<?> buttonEnum, @Nullable CharSequence buttonText) {
        if (buttonEnum == null || buttonText == null || !Settings.HIDE_SHORTS_SAVE_BUTTON.get()
                || !ShortsPlayerState.isOpen()
                // Menus opened inside a panel, such as the menu of a comment.
                || EngagementPanel.getLastOpenedShortsPanelId() != null) {
            return buttonText;
        }

        String name = buttonEnum.name();
        if (!SAVE_TO_PLAYLIST_BUTTON_PATTERN.matcher(name).find()) {
            return buttonText;
        }

        Logger.printDebug(() -> "Hiding save item of the Shorts player menu: " + name);
        return null;
    }

    /**
     * Injection point.
     */
    public static void setCurrentButtonInfo(@Nullable Enum<?> buttonEnum, @Nullable Object buttonInfo) {
        // The popup menus give the text view of the button.
        setCurrentButtonInfo(buttonEnum, buttonInfo,
                buttonInfo instanceof TextView textView ? textView.getText() : null);
    }

    /**
     * Injection point.
     *
     * @param buttonText The text of the button, if it's known.
     */
    public static void setCurrentButtonInfo(@Nullable Enum<?> buttonEnum, @Nullable Object buttonInfo,
                                            @Nullable CharSequence buttonText) {
        // Before the checks below, as a save or download item hidden by a Morphe setting
        // must not be replaced by the injected one.
        if (buttonEnum != null) {
            String name = buttonEnum.name();
            if (!flyoutHasAppSaveButton && APP_SAVE_BUTTON_PATTERN.matcher(name).find() && !name.contains("REMOVE")) {
                flyoutHasAppSaveButton = true;
                removeInjectedItem(injectedSaveButtonRef.get());
                injectedSaveButtonRef = new WeakReference<>(null);
            } else if (!flyoutHasAppDownloadButton && isAppDownloadButton(name)) {
                flyoutHasAppDownloadButton = true;
                removeInjectedItem(injectedDownloadButtonRef.get());
                injectedDownloadButtonRef = new WeakReference<>(null);
            }
        }

        // The menu creates no row for an item without a text, such as an item hidden by a Morphe setting.
        // It is not counted, so the index of every button matches its row.
        // The popup menus always give the text, and keep the rows they hide.
        if (buttonEnum == null || buttonText == null) {
            return;
        }

        if (buttonInfo instanceof CharSequence charSequence && charSequence.toString().isEmpty()) {
            return;
        }

        if (buttonInfo instanceof View view && view.getVisibility() == View.GONE) {
            return;
        }

        currentButtonName = buttonEnum.name();
        Logger.printDebug(() ->
                "Current renderized flyout button {" +
                        "Name:" + currentButtonName + "; " +
                        "Index: " + currentButtonIndex +
                        "}"
        );
        currentButtonIndex++;

        visibleFlyoutButtons.add(new Pair<>(currentButtonName, currentButtonIndex));
        if (Utils.isNotEmpty(buttonText)) {
            visibleFlyoutButtonTexts.putIfAbsent(currentButtonName, buttonText.toString());
            visibleFlyoutButtonNames.putIfAbsent(buttonText.toString(), currentButtonName);
        }
    }

    /**
     * @return The text of the visible flyout button, or null if it's not known.
     */
    @Nullable
    public static String getVisibleFlyoutButtonText(String buttonName) {
        return visibleFlyoutButtonTexts.get(buttonName);
    }

    /**
     * @return The name of the visible flyout button, or null if it's not known.
     */
    @Nullable
    public static String getVisibleFlyoutButtonName(String buttonText) {
        return visibleFlyoutButtonNames.get(buttonText);
    }

    /**
     * @return If the button is a download item of the app, which has a different name for each state of the download.
     */
    public static boolean isAppDownloadButton(String buttonName) {
        return buttonName.startsWith(APP_DOWNLOAD_BUTTON_PREFIX);
    }

    public static List<Pair<String, Integer>> getVisibleFlyoutButtons() {
        return visibleFlyoutButtons;
    }

    public static String getCurrentButtonName() {
        return currentButtonName;
    }

    public static void resetCurrentButtonIndex() {
        currentButtonIndex = 0;
    }

    @Nullable
    private static FlyoutMenuInfo getFlyoutMenuInfo(Object flyoutPanel) {
        LinearLayout menuContainer = null;
        PopupWindow popupWindow = null;
        int adjustedIndex = 0;

        if (flyoutPanel instanceof PopupWindow checkedPopupWindow) {
            popupWindow = checkedPopupWindow;
            menuContainer = getPopupMenuContainer(checkedPopupWindow.getContentView());
        } else if (flyoutPanel instanceof Dialog checkedDialog) {
            Window window = checkedDialog.getWindow();
            if (window != null) {
                View decorView = window.getDecorView();
                final int containerId = ResourceUtils.getIdentifier(ResourceType.ID, "container");
                if (containerId != 0) {
                    View container = decorView.findViewById(containerId);
                    if (container instanceof FrameLayout frameLayout) {
                        if (frameLayout.getChildAt(0) instanceof ViewGroup coordinator &&
                                coordinator.getChildAt(1) instanceof ViewGroup nestedFrame) {
                            View menuRoot = nestedFrame.getChildAt(0);
                            if (menuRoot instanceof ViewGroup group &&
                                    group.getChildAt(0) instanceof LinearLayout linearLayout) {
                                menuContainer = linearLayout;
                                // Skip an index to inject the button after the bottom sheet handle,
                                // unless the handle is after the list, as in the menu of the additional
                                // player settings. The handle is drawn over the top of the menu either way.
                                final int childCount = linearLayout.getChildCount();
                                if (childCount < 2 || !(linearLayout.getChildAt(0) instanceof ViewGroup)
                                        || linearLayout.getChildAt(childCount - 1) instanceof ViewGroup) {
                                    adjustedIndex += 1;
                                }
                            }
                        }
                    }
                }
            }
        }

        if (menuContainer == null) {
            return isShortsPlayerFlyout
                    ? getShortsPlayerMenuInfo(flyoutPanel, popupWindow)
                    : null;
        }

        return new FlyoutMenuInfo(menuContainer, adjustedIndex, popupWindow);
    }

    /**
     * The menu container of the Shorts player menu is the vertical layout that holds the list of the menu.
     * The items are injected above the list, so after the bottom sheet handle.
     */
    @Nullable
    private static FlyoutMenuInfo getShortsPlayerMenuInfo(Object flyoutPanel, @Nullable PopupWindow popupWindow) {
        View root = getFlyoutRootView(flyoutPanel);
        if (root instanceof ViewGroup rootGroup) {
            View child = Utils.getChildView(rootGroup, true,
                    view -> view instanceof RecyclerView || view instanceof AbsListView);
            ViewParent parent = child == null ? null : child.getParent();
            while (parent instanceof ViewGroup parentGroup && child != root) {
                // The list can be inside the injected items scroll view, below the injected items.
                if (parentGroup instanceof LinearLayout linearLayout
                        && linearLayout.getOrientation() == LinearLayout.VERTICAL
                        && !(linearLayout.getParent() instanceof InjectedItemsScrollView)) {
                    return new FlyoutMenuInfo(linearLayout, linearLayout.indexOfChild(child), popupWindow);
                }
                child = parentGroup;
                parent = parentGroup.getParent();
            }
        }

        Logger.printDebug(() -> "Shorts player menu container not found");
        return null;
    }

    /**
     * The menu container of a popup menu is the first LinearLayout found by following the first child
     * of the content view. Depending on the app version, the device and A/B tests, the content view is:
     * the container itself, a view that places the container next to its anchor (also wrapped
     * in a frame on phones), or a frame that sizes the popup window to the container.
     *
     * @return The menu container, or null if the content view is not a popup menu.
     */
    @Nullable
    private static LinearLayout getPopupMenuContainer(@Nullable View contentView) {
        View view = contentView;
        // The deepest container is in a frame, inside the view that places it.
        for (int depth = 0; depth < 3 && view != null; depth++) {
            if (view instanceof LinearLayout linearLayout) {
                return linearLayout;
            }
            view = view instanceof ViewGroup viewGroup ? viewGroup.getChildAt(0) : null;
        }
        return null;
    }

    @Nullable
    private static View getFlyoutRootView(Object flyoutPanel) {
        if (flyoutPanel instanceof PopupWindow popupWindow) {
            return popupWindow.getContentView();
        }
        if (flyoutPanel instanceof Dialog dialog) {
            Window window = dialog.getWindow();
            return window == null ? null : window.getDecorView();
        }
        return null;
    }

    @SuppressLint("ResourceType")
    private static View addFlyoutButton(
            Context context,
            ViewGroup parent,
            @Nullable Drawable icon,
            String text,
            View.OnClickListener clickListener,
            @Nullable FlyoutButtonResource buttonResource,
            @Nullable View endView,
            boolean enabled
    ) {
        // Inflating the same layout the app uses for its own items keeps the row height,
        // paddings, font and icon size identical to them.
        // 20.21 has no modern layout and uses the older one for its own items.
        // Its multi line variant wraps long texts instead of cutting them.
        int layoutId = ResourceUtils.getIdentifier(
                ResourceType.LAYOUT, "modern_bottom_sheet_enableable_list_item");
        if (layoutId == 0) {
            layoutId = ResourceUtils.getIdentifier(
                    ResourceType.LAYOUT, "bottom_sheet_enableable_multi_line_list_item");
        }
        if (layoutId == 0) {
            layoutId = ResourceUtils.getIdentifier(
                    ResourceType.LAYOUT, "bottom_sheet_enableable_list_item");
        }

        View customButton = LayoutInflater.from(context).inflate(layoutId, parent, false);

        TextView textView = customButton.findViewById(ITEM_TEXT_ID);
        if (textView != null) {
            textView.setText(text);
            customItemTextRefs.add(new WeakReference<>(textView));
        }

        ImageView iconView = customButton.findViewById(
                ResourceUtils.getIdentifier(ResourceType.ID, "list_item_icon_primary"));
        if (iconView != null && icon != null) {
            iconView.setImageDrawable(icon);
            // The layout tints the icon with ytIconInactive, but the menu items themselves
            // are drawn with the text color.
            iconView.setImageTintList(ColorStateList.valueOf(textView != null
                    ? textView.getCurrentTextColor()
                    : ThemeUtils.getAppForegroundColor()));
        }

        // The layout reserves space for a secondary text and icon this item does not have.
        for (int secondaryViewId : SECONDARY_VIEW_IDS) {
            View secondaryView = customButton.findViewById(secondaryViewId);
            if (secondaryView != null) {
                secondaryView.setVisibility(View.GONE);
            }
        }

        final int ripple = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
        if (ripple != 0) {
            customButton.setForeground(context.getDrawable(ripple));
        }

        customButton.setOnClickListener(clickListener);

        if (endView != null) {
            addFlyoutButtonEndView(customButton, endView);
        }

        if (!enabled) {
            CustomDialog.setEnabled(customButton, false);
        }

        if (buttonResource != null) {
            Future<?> resource = buttonResource.resource();
            if (resource.isDone()) {
                setFlyoutButtonLoaded(customButton, textView, text, buttonResource);
            } else {
                // The button is shown right away, so the menu does not change its size while the user taps it,
                // and the resource is waited for in the background.
                CustomDialog.setEnabled(customButton, false);
                if (textView != null) {
                    // The loading text can take fewer lines than the button text, so it replaces the button text
                    // only once the button is laid out, and keeps the height of the button text.
                    textView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            textView.getViewTreeObserver().removeOnPreDrawListener(this);
                            if (resource.isDone()) {
                                // Loaded before the first draw, so the button is drawn ready to use.
                                setFlyoutButtonLoaded(customButton, textView, text, buttonResource);
                            } else {
                                textView.setMinHeight(textView.getHeight());
                                textView.setText(LOADING_BUTTON_TEXT.toString());
                            }
                            return false; // Skips the frame drawn before this change.
                        }
                    });
                }
                Utils.runOnBackgroundThread(() -> {
                    try {
                        resource.get();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (CancellationException ex) {
                        return; // The menu was closed.
                    } catch (ExecutionException ex) {
                        // The button reads the failure from the resource itself.
                    }
                    Utils.runOnMainThread(() -> setFlyoutButtonLoaded(customButton, textView, text, buttonResource));
                });
            }
        }

        return customButton;
    }

    private static void addFlyoutButtonEndView(View button, View endView) {
        // The secondary container is at the end of the item, and the item text ends before it.
        if (button.findViewById(SECONDARY_CONTAINER_ID) instanceof ViewGroup secondaryContainer) {
            for (int i = 0, count = secondaryContainer.getChildCount(); i < count; i++) {
                secondaryContainer.getChildAt(i).setVisibility(View.GONE);
            }
            secondaryContainer.setVisibility(View.VISIBLE);
            secondaryContainer.addView(endView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_VERTICAL
            ));
        } else {
            // 20.21 has no container. The button is still usable with its click listener.
            Logger.printDebug(() -> "Flyout button has no place for its end view");
        }
    }

    /**
     * Shows the button text again and enables the button if its resource can be used.
     * Can run more than once for the same button.
     */
    private static void setFlyoutButtonLoaded(
            View button,
            @Nullable TextView textView,
            String text,
            FlyoutButtonResource buttonResource
    ) {
        if (textView != null) {
            textView.setText(text);
        }
        CustomDialog.setEnabled(button, buttonResource.onLoaded().test(textView));
    }

    /**
     * Enables or disables a menu item that was added with an end view, after it was added.
     */
    public static void setFlyoutButtonWithEndViewEnabled(View endView, boolean enabled) {
        // The end view is in the secondary container of the menu item.
        if (endView.getParent() instanceof View secondaryContainer
                && secondaryContainer.getId() == SECONDARY_CONTAINER_ID
                && secondaryContainer.getParent() instanceof View button) {
            CustomDialog.setEnabled(button, enabled);
        }
    }

    public static View createFlyoutDivider(Context context) {
        int height = ResourceUtils.getDimensionPixelSize("line_separator_height");
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                height > 0 ? height : Dim.dp1
        );

        // A plain View measures to the full available width and stretches the whole menu
        // when the menu is not measured with a fixed width. An empty ViewGroup measures to zero.
        LinearLayout divider = new LinearLayout(context);
        divider.setLayoutParams(dividerParams);
        // Same 20% of the foreground the app draws its own separators with.
        divider.setBackgroundColor(Utils.withAlpha(ThemeUtils.getAppForegroundColor(), 0x33));

        return divider;
    }

    /**
     * Injection point.
     */
    public static void extractFlyoutIdFromMap(Map<?, ?> map) {
        try {
            View senderView = (View) map.get("com.google.android.libraries.youtube.rendering.elements.sender_view");
            senderViewRef = new WeakReference<>(senderView);
            extractFlyoutId(map.get("com.google.android.libraries.youtube.innertube.endpoint.tag"), senderView);
            FeedVideoActionsPatch.onFlyoutSender(senderView);
        } catch (Exception ex) {
            Logger.printException(() -> "extractFlyoutIdFromMap failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void extractFlyoutIdFromObject(@Nullable Object bufferObject) {
        try {
            // The menu has no sender, so do not use the sender of the previous menu.
            senderViewRef = new WeakReference<>(null);
            extractFlyoutId(bufferObject, null);
        } catch (Exception ex) {
            Logger.printException(() -> "extractFlyoutIdFromObject failure", ex);
        }
    }

    private static void extractFlyoutId(@Nullable Object bufferObject, @Nullable View senderView) {
        Logger.printDebug(() -> "Flyout buffer class: " + ((bufferObject == null)
                ? null : bufferObject.getClass()));

        byte[] buffer = getFlyoutBuffer(bufferObject, senderView);
        flyoutBuffer = buffer;
        FlyoutVideoParser.Result bufferVideo = FlyoutVideoParser.parse(buffer);
        // Set before the queue reads the source. A Short has no duration badge,
        // so the queue would otherwise treat its card as a playlist.
        isShortFlyout = bufferVideo.isShort()
                || byteIndexesOf(buffer, SHORTS_VIDEO_ELEMENT_BYTES).size() == 1;
        isVideoFlyoutWithoutSaveItem = buffer != null
                && (isShortFlyout || byteIndexOf(buffer, WATCH_RELATED_MENU_BYTES) >= 0)
                && byteIndexOf(buffer, ADD_TO_PLAYLIST_COMMAND_BYTES) < 0;
        isMyTabHistoryFlyout = false;
        if (AddToQueuePatch.isPatchIncluded() && AddToQueuePatch.isNativeQueueEnabled()) {
            Object playlistSource = bufferObject == null && buffer != null
                    ? (ProtocolBufferFieldInterface) () -> buffer
                    : bufferObject;
            nativeQueuePlaylistSource = QueueFlyoutActions.playlistSource(playlistSource, senderView);
            if (!bufferVideo.videoId().isEmpty() && getNativeQueuePlaylistId().isEmpty()) {
                // The queue treats every card without a duration as a playlist, such as a live stream.
                nativeQueuePlaylistSource = null;
            }
        }

        if (bufferObject instanceof FlyoutMenuVideoIdInterface videoIdInterface) {
            String videoId = videoIdInterface.patch_getVideoId();
            if (videoId != null) {
                // An empty typed ID must clear the previous menu's video as well.
                flyoutVideoId = videoId;
                flyoutPlaylistId = "";
                flyoutChannelIdRequest = null;
            }
            return;
        }

        if (buffer == null) {
            return;
        }

        // A menu that never opened does not reset the ids when it closes.
        flyoutVideoId = "";
        flyoutPlaylistId = "";
        flyoutChannelIdRequest = null;

        if (Settings.DEBUG_LITHO.get() == LithoLogging.PATH_AND_BUFFER) {
            Logger.printDebug(() -> "Flyout buffer: " + new BufferAsciiStrings(buffer).getStrings());
        }

        List<Integer> horizontalShelfHistoryBytesIndexes = byteIndexesOf(buffer, HORIZONTAL_SHELF_HISTORY_BYTES);
        isMyTabHistoryFlyout = horizontalShelfHistoryBytesIndexes.size() == HORIZONTAL_SHELF_HISTORY_BYTES.size()
                && horizontalShelfHistoryBytesIndexes.get(0) <= 30;

        setFlyoutPlaylistId(buffer);

        if (bufferVideo.isNotVideo() || isNativeQueuePlaylistMenu()) {
            return;
        }
        if (!bufferVideo.videoId().isEmpty()) {
            setFlyoutVideoId(bufferVideo.videoId());
        } else if (senderView != null && getFlyoutPlaylistIdOfMenu().isEmpty()) {
            findFlyoutVideoIdOfSender(buffer, senderView);
        }
    }

    /**
     * @return The buffer of the menu, or the element of the tapped card if the menu was opened without a buffer.
     */
    @Nullable
    private static byte[] getFlyoutBuffer(@Nullable Object bufferObject, @Nullable View senderView) {
        if (bufferObject instanceof FlyoutMenuVideoIdInterface) {
            return null;
        }
        byte[] buffer = bufferObject instanceof ProtocolBufferFieldInterface bufferInterface
                ? bufferInterface.patch_getBuffer()
                : null;
        return buffer == null && senderView != null ? findRenderNextElement(senderView) : buffer;
    }

    /**
     * @return The element of the closest RenderNext root view around the view, or null if there is none.
     */
    @Nullable
    private static byte[] findRenderNextElement(View senderView) {
        View view = senderView;
        while (view != null && !isResultsList(view)) {
            byte[] element = RenderNextElementsPatch.getRootViewElement(view);
            if (element != null) {
                return element;
            }
            view = ViewParents.parentOf(view);
        }
        return null;
    }

    /**
     * @return If the view is the list of the feed, which is around all cards.
     */
    private static boolean isResultsList(Object view) {
        return view.toString().contains("results");
    }

    /**
     * Finds the video of a menu whose buffer is of many videos, such as a shelf,
     * by the description, the element or the texts of the tapped card.
     */
    private static void findFlyoutVideoIdOfSender(byte[] buffer, View senderView) {
        // Long pressing an item, such as a Short in the Shorts tab of a channel, sends the flyout
        // from the item itself, which has the description. The item is still pressed, unlike
        // a button of the item that opens the flyout when released.
        ViewParent parent = senderView instanceof ViewGroup senderViewGroup
                && senderView.isPressed()
                && (senderView.getContentDescription() != null || RenderNextElementsPatch.isRenderNextView(senderView))
                ? senderViewGroup
                : senderView.getParent();
        boolean cardTextsSearched = false;

        for (; parent != null && !isResultsList(parent); parent = parent.getParent()) {
            if (!(parent instanceof ViewGroup group)) {
                continue;
            }
            CharSequence description = group.getContentDescription();
            Logger.printDebug(() -> "Flyout sender parent: " + group + " description: " + description);

            if (description != null) {
                setFlyoutVideoId(FlyoutVideoParser.findVideoIdOfDescription(buffer, description.toString()));
                continue;
            }
            if (!flyoutVideoId.isEmpty() || !isRenderNextCard(group)) {
                continue;
            }

            // RenderNext keeps the accessibility label in its native code.
            FlyoutVideoParser.Result cardVideo = FlyoutVideoParser.parse(RenderNextElementsPatch.getRootViewElement(group));
            if (cardVideo.isNotVideo()) {
                return;
            }
            isShortFlyout |= cardVideo.isShort();
            setFlyoutVideoId(cardVideo.videoId().isEmpty()
                    ? FlyoutVideoParser.findVideoIdOfDescription(buffer, cardVideo.accessibilityText())
                    : cardVideo.videoId());

            // Only the texts of the innermost card are of the tapped video.
            // The views around it can show other cards, such as a row of a grid.
            if (flyoutVideoId.isEmpty() && !cardTextsSearched) {
                cardTextsSearched = true;
                setFlyoutVideoId(findVideoIdOfCardTexts(buffer, group));
            }
            if (!flyoutVideoId.isEmpty()) {
                return;
            }
        }
    }

    /**
     * @param videoId The video of the open menu. Ignored if empty.
     */
    private static void setFlyoutVideoId(String videoId) {
        if (videoId.isEmpty()) {
            return;
        }
        flyoutVideoId = videoId;
        Logger.printDebug(() -> "Flyout Video ID found: " + videoId);
        // Since not every element (especially in shelf) in feed have
        // a channelId, we'll use YT API to safely retrieve it.
        // The request is never waited for here, so the menu opens right away.
        flyoutChannelIdRequest = ChannelIdRequest.fetchRequestIfNeeded(videoId);
    }

    /**
     * @return If the group is a RenderNext view that draws a whole card: the root view of an element
     *         that is not a shelf, or a card of a row of cards.
     */
    private static boolean isRenderNextCard(ViewGroup group) {
        if (!RenderNextElementsPatch.isRenderNextView(group) || FeedVideoCardsPatch.hasHorizontalList(group)) {
            return false;
        }
        if (!(group.getParent() instanceof ViewGroup parent)
                || !RenderNextElementsPatch.isRenderNextView(parent)
                || FeedVideoCardsPatch.hasHorizontalList(parent)) {
            return true;
        }
        // A card of a row with 2 to 4 columns, and not a part of a card such as its menu button.
        if (group.getWidth() < parent.getWidth() / 4
                || group.getWidth() > parent.getWidth() / 2
                || group.getHeight() <= parent.getHeight() / 2) {
            return false;
        }
        List<String> titles = new ArrayList<>();
        collectCardTexts(group, titles, new ArrayList<>(), new ArrayList<>());
        return !titles.isEmpty();
    }

    private static String findVideoIdOfCardTexts(byte[] buffer, ViewGroup card) {
        List<String> titles = new ArrayList<>();
        List<String> metadata = new ArrayList<>();
        List<String> cardTexts = new ArrayList<>();
        collectCardTexts(card, titles, metadata, cardTexts);
        for (String title : titles) {
            String videoId = FlyoutVideoParser.findVideoIdOfTitle(buffer, title, cardTexts);
            if (!videoId.isEmpty()) {
                return videoId;
            }
        }
        for (String text : metadata) {
            String videoId = FlyoutVideoParser.findVideoIdOfText(buffer, text);
            if (!videoId.isEmpty()) {
                return videoId;
            }
        }
        return "";
    }

    /**
     * @param titles   Receives the texts that can be the title, in the order they are drawn.
     * @param metadata Receives the texts with a delimiter, such as the channel and the view count.
     * @param allTexts Receives all texts, including the duration.
     */
    private static void collectCardTexts(View view, List<String> titles, List<String> metadata,
                                         List<String> allTexts) {
        for (CharSequence text : ElementHostsPatch.getTexts(view)) {
            if (text == null) {
                continue;
            }
            // The titles of the video are known without the DeArrow icon.
            String cardText = DeArrowTitleIcon.removeIcon(text).toString().trim();
            allTexts.add(cardText);
            if (FeedVideoCardsPatch.isVideoBadgeText(cardText) || !CARD_TEXT_PATTERN.matcher(cardText).find()) {
                continue;
            }
            final boolean hasDelimiter = cardText.indexOf('•') >= 0 || cardText.indexOf('·') >= 0;
            (hasDelimiter ? metadata : titles).add(cardText);
        }
        for (View child : FeedVideoCardsPatch.getCardChildren(view)) {
            collectCardTexts(child, titles, metadata, allTexts);
        }
    }

    @SuppressWarnings("ExtractMethodRecommender")
    private static void setFlyoutPlaylistId(byte[] flyoutBuffer) {
        final int index = byteIndexOf(flyoutBuffer, PLAYLIST_ID_PREFIX_BYTES);

        if (index >= 0) {
            final int playlistIdStart = index + PLAYLIST_ID_PREFIX_BYTES.length;

            int playlistIdEnd = playlistIdStart;
            while (playlistIdEnd < flyoutBuffer.length) {
                if (!BaseVideoInformation.isIdCharacter(flyoutBuffer[playlistIdEnd])) {
                    break;
                }
                playlistIdEnd++;
            }
            // "playlist?list=" always ends with a character extraneous to the
            // playlist ID, so verify that the current index of being
            // searched bytes does not belong to this element.
            final int playlistLength = playlistIdEnd - playlistIdStart - 1;

            if (playlistLength >= 18) {
                flyoutPlaylistId = new String(
                        flyoutBuffer,
                        playlistIdStart,
                        playlistLength,
                        StandardCharsets.US_ASCII
                );
                Logger.printDebug(() -> "Flyout Playlist ID found: " +
                        flyoutPlaylistId
                );
            }
        }
    }

    public static int byteIndexOf(byte[] haystack, byte[] needle) {
        return byteIndexOf(haystack, needle, 0);
    }

    public static int byteIndexOf(byte[] haystack, byte[] needle, int startIndex) {
        if (needle == null) {
            return -1;
        }
        List<Integer> indices = byteIndexesOf(haystack, Collections.singletonList(needle), startIndex);
        return indices.isEmpty() ? -1 : indices.get(0);
    }

    public static List<Integer> byteIndexesOf(byte[] haystack, List<byte[]> needles) {
        return byteIndexesOf(haystack, needles, 0);
    }

    public static List<Integer> byteIndexesOf(byte[] haystack, List<byte[]> needles, int startIndex) {
        List<Integer> indices = new ArrayList<>();
        if (haystack == null || needles == null || needles.isEmpty()) {
            return indices;
        }

        final int start = Math.max(0, startIndex);
        final int haystackLen = haystack.length;
        final int numNeedles = needles.size();

        boolean[] found = new boolean[numNeedles];
        int foundCount = 0;

        for (int i = start; i < haystackLen; i++) {
            if (foundCount == numNeedles) {
                break;
            }

            for (int k = 0; k < numNeedles; k++) {
                if (found[k]) {
                    continue;
                }

                byte[] needle = needles.get(k);
                if (needle == null || needle.length == 0) {
                    continue;
                }

                final int needleLen = needle.length;
                if (i + needleLen > haystackLen) {
                    continue;
                }

                boolean match = true;
                for (int j = 0; j < needleLen; j++) {
                    if (haystack[i + j] != needle[j]) {
                        match = false;
                        break;
                    }
                }

                if (match) {
                    indices.add(i);
                    found[k] = true;
                    foundCount++;
                }
            }
        }
        return indices;
    }
}
