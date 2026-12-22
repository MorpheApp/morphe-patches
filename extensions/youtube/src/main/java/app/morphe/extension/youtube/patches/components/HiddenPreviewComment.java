/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6840
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Outline;
import android.graphics.Rect;
import android.support.v7.widget.RecyclerView;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.ui.Dim;

/**
 * Removes the empty space that the hidden preview comment leaves below the title of the comments button.
 * <p>
 * The comments button is a carousel, whose pages all have the same height and are below their title.
 * The button is as high as its title while it shows the comments page, which has nothing to show,
 * and grows as the carousel scrolls to another page. The carousel can then only be scrolled by its title,
 * so the horizontal swipes of the title are given to the carousel.
 */
final class HiddenPreviewComment {

    private static final int WATCH_LIST_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_list");

    /**
     * Levels of views from an item of the watch page to the list of the pages of the carousel.
     */
    private static final int MAX_DEPTH = 6;

    private static final int CARD_CORNER_RADIUS = Dim.dp12;

    /**
     * Item of the watch page -> the carousel it shows. Used only on the main thread.
     */
    private static final Map<ViewGroup, Carousel> carousels = new WeakHashMap<>();

    private static final Map<ViewTreeObserver, Boolean> treeObservers = new WeakHashMap<>();

    private static WeakReference<ViewGroup> watchListRef = new WeakReference<>(null);

    /**
     * If a carousel was parsed, and the watch page that shows it was not found since then.
     */
    private static boolean findWatchList;

    private HiddenPreviewComment() {
    }

    /**
     * Called on any thread when the titles of a carousel were marked, before the carousel is shown.
     */
    static void onCarouselParsed() {
        Utils.runOnMainThread(() -> {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                return;
            }
            findWatchList = true;
            ViewTreeObserver observer = activity.getWindow().getDecorView().getViewTreeObserver();
            if (observer.isAlive() && treeObservers.put(observer, Boolean.TRUE) == null) {
                observer.addOnPreDrawListener(HiddenPreviewComment::onPreDraw);
            }
        });
    }

    /**
     * RenderNext can add and move the views of an element without a layout, so the items are checked before each frame.
     *
     * @return If the frame is drawn. It is not when a carousel was just found, as it is still laid out in its full height.
     */
    private static boolean onPreDraw() {
        try {
            ViewGroup watchList = watchListRef.get();
            if (watchList == null || !watchList.isAttachedToWindow()) {
                Activity activity = findWatchList ? Utils.getActivity() : null;
                if (activity == null || !(activity.findViewById(WATCH_LIST_ID) instanceof ViewGroup found)) {
                    return true;
                }
                watchList = found;
                watchListRef = new WeakReference<>(found);
                findWatchList = false;
            }
            if (!watchList.isShown()) {
                return true;
            }

            boolean draw = true;
            for (int i = 0, count = watchList.getChildCount(); i < count; i++) {
                if (watchList.getChildAt(i) instanceof ViewGroup item && ElementHostsPatch.isElementHost(item)) {
                    draw &= !updateItem(watchList, item);
                }
            }
            return draw;
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
            return true;
        }
    }

    /**
     * @return If a carousel was found in the item, and the item must be laid out before it is drawn.
     */
    private static boolean updateItem(ViewGroup watchList, ViewGroup item) {
        Carousel carousel = carousels.get(item);
        RecyclerView pages = findPages(item, 0);
        Title title = pages == null ? null : findTitle(item, 0);
        if (title == null) {
            // The item now shows another element.
            if (carousel != null) {
                carousels.remove(item);
                carousel.release();
                watchList.requestLayout();
            }
            return false;
        }

        ViewGroup card = findCommonParent(pages, title.view);
        if (card == null || card == item) {
            return false;
        }
        final boolean found = carousel == null || carousel.pages != pages || carousel.card != card;
        if (found) {
            if (carousel != null) {
                carousel.release();
            }
            carousel = new Carousel(item, card, pages);
            carousels.put(item, carousel);
        }
        if (!carousel.update(title.emptyPage)) {
            return false;
        }
        watchList.requestLayout();
        return found;
    }

    /**
     * RenderNext handles the touches of its views itself, without their touch listeners.
     *
     * @param view The root view of an element, or a view inside it.
     * @return If the touch is used to scroll the pages, and RenderNext must not handle it.
     */
    static boolean onRenderNextTouch(ViewGroup view, MotionEvent event) {
        // Most views are not a carousel, and there is none if the setting is off.
        Carousel carousel = carousels.isEmpty() ? null : carousels.get(view);
        return carousel != null && carousel.onTouch(view, event);
    }

    @Nullable
    private static RecyclerView findPages(ViewGroup group, int depth) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child instanceof RecyclerView list) {
                return list;
            }
            if (child instanceof ViewGroup childGroup && depth < MAX_DEPTH) {
                RecyclerView list = findPages(childGroup, depth + 1);
                if (list != null) {
                    return list;
                }
            }
        }
        return null;
    }

    private record Title(View view, boolean emptyPage) {
    }

    @Nullable
    private static Title findTitle(View view, int depth) {
        if (view instanceof RecyclerView) {
            return null;
        }
        for (CharSequence text : ElementHostsPatch.getTexts(view)) {
            String string = text.toString();
            if (string.endsWith(CommentsElements.CAROUSEL_TITLE_MARKER)) {
                return new Title(view, string.endsWith(CommentsElements.EMPTY_PAGE_TITLE_MARKER));
            }
        }
        if (view instanceof ViewGroup group && depth < MAX_DEPTH) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                Title title = findTitle(group.getChildAt(i), depth + 1);
                if (title != null) {
                    return title;
                }
            }
        }
        return null;
    }

    /**
     * @return The closest view that draws or holds the title, and holds the pages.
     */
    @Nullable
    private static ViewGroup findCommonParent(View pages, View title) {
        List<Object> titleParents = new ArrayList<>(MAX_DEPTH);
        titleParents.add(title);
        for (ViewParent parent = title.getParent(); parent != null && titleParents.size() <= MAX_DEPTH;
             parent = parent.getParent()) {
            titleParents.add(parent);
        }
        for (ViewParent parent = pages.getParent(); parent != null; parent = parent.getParent()) {
            if (titleParents.contains(parent)) {
                return parent instanceof ViewGroup group ? group : null;
            }
        }
        return null;
    }

    private static final class Carousel extends ViewOutlineProvider implements View.OnTouchListener {
        final ViewGroup item;
        final ViewGroup card;
        final RecyclerView pages;
        final int touchSlop;
        final int originalBottomMargin;
        final boolean originalClipToOutline;
        final ViewOutlineProvider originalOutlineProvider;
        final Rect pagesBounds = new Rect();
        /**
         * Index of the comments page, or -1 while it is not known.
         */
        int emptyPageIndex = -1;
        /**
         * Height of the pages that is not shown.
         */
        int hiddenHeight;
        float touchDownX, touchDownY;
        /**
         * If the touch started on the title. The pages handle the touches that start on them.
         */
        boolean titleTouched;
        boolean swiping;
        boolean cancelling;

        @SuppressLint("ClickableViewAccessibility")
        Carousel(ViewGroup item, ViewGroup card, RecyclerView pages) {
            this.item = item;
            this.card = card;
            this.pages = pages;
            touchSlop = ViewConfiguration.get(card.getContext()).getScaledTouchSlop();
            originalBottomMargin = item.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params
                    ? params.bottomMargin : 0;
            originalClipToOutline = card.getClipToOutline();
            originalOutlineProvider = card.getOutlineProvider();
            if (LithoHostsPatch.isLithoHost(card)) {
                card.setOnTouchListener(this);
            }
        }

        /**
         * @param emptyPageTitle If the title is of the comments page.
         * @return If the height of the item changed, and the watch page must be laid out again.
         */
        boolean update(boolean emptyPageTitle) {
            final int pageWidth = pages.getWidth();
            if (pageWidth == 0) {
                return false;
            }
            final float page = (float) pages.computeHorizontalScrollOffset() / pageWidth;
            final int closestPage = Math.round(page);
            if (emptyPageTitle && page == closestPage) {
                emptyPageIndex = closestPage;
            }
            final float hiddenPart = emptyPageIndex < 0 ? 0 : Math.max(0, 1 - Math.abs(page - emptyPageIndex));
            final int newHiddenHeight = Math.round(pages.getHeight() * hiddenPart);
            if (newHiddenHeight == hiddenHeight) {
                return false;
            }
            setHiddenHeight(newHiddenHeight);
            return true;
        }

        private void setHiddenHeight(int height) {
            hiddenHeight = height;
            // The next items are laid out over the hidden part.
            if (item.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                params.bottomMargin = originalBottomMargin - height;
            }
            if (height == 0) {
                card.setOutlineProvider(originalOutlineProvider);
                card.setClipToOutline(originalClipToOutline);
            } else {
                card.setOutlineProvider(this);
                card.setClipToOutline(true);
                card.invalidateOutline();
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        void release() {
            setHiddenHeight(0);
            if (LithoHostsPatch.isLithoHost(card)) {
                card.setOnTouchListener(null);
            }
        }

        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() - hiddenHeight, CARD_CORNER_RADIUS);
        }

        /**
         * @param view The card, or its item for RenderNext.
         */
        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View view, MotionEvent event) {
            if (cancelling) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.getX();
                    touchDownY = event.getY();
                    updatePagesBounds(view);
                    titleTouched = touchDownY < pagesBounds.top;
                    swiping = false;
                }
                case MotionEvent.ACTION_MOVE -> {
                    final float distanceX = Math.abs(event.getX() - touchDownX);
                    if (titleTouched && !swiping && distanceX > touchSlop
                            && distanceX > Math.abs(event.getY() - touchDownY)) {
                        swiping = true;
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        // The swipe is not a tap of the button.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        cancelling = true;
                        view.dispatchTouchEvent(cancel);
                        cancelling = false;
                        cancel.recycle();

                        MotionEvent down = MotionEvent.obtain(event.getDownTime(), event.getDownTime(),
                                MotionEvent.ACTION_DOWN, touchDownX, touchDownY, event.getMetaState());
                        swipePages(view, down);
                        down.recycle();
                    }
                }
            }
            if (!swiping) {
                return false;
            }
            MotionEvent swipe = MotionEvent.obtain(event);
            swipePages(view, swipe);
            swipe.recycle();
            return true;
        }

        private void updatePagesBounds(View view) {
            pagesBounds.set(0, 0, pages.getWidth(), pages.getHeight());
            ((ViewGroup) view).offsetDescendantRectToMyCoords(pages, pagesBounds);
        }

        /**
         * Gives the event of the title to the pages, as if the touch started at half their height.
         */
        private void swipePages(View view, MotionEvent event) {
            updatePagesBounds(view);
            event.offsetLocation(-pagesBounds.left, pages.getHeight() / 2f - touchDownY);
            pages.dispatchTouchEvent(event);
        }
    }
}
