/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Rect;
import android.support.v7.widget.RecyclerView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Logs what RenderNext draws for each element: the views of the element, with their element key paths,
 * and the texts and images that each view draws.
 * <p>
 * The filters only see the root component of a RenderNext element, so this shows the inner parts
 * of an element, which RenderNext text and image hooks can change.
 * <p>
 * Also logs the empty spaces of the feeds, drawn with Litho, RenderNext or native views.
 */
@SuppressWarnings("unused")
public final class RenderNextLoggingPatch {

    /**
     * Logcat ignores text past about 4000 bytes of each line.
     */
    private static final int MAX_LOG_LENGTH = 3000;

    /**
     * Last logged views of each root view, to log a root view again only once it draws something else.
     */
    private static final Map<View, String> loggedRootViews = new WeakHashMap<>();

    /**
     * Root views to log once the current layout pass is done.
     */
    private static final Set<View> pendingRootViews = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Smallest height of an empty space that is logged. Larger than the spacing between two items.
     */
    private static final int MIN_EMPTY_SPACE_DP = 48;

    /**
     * Time without a scroll or a layout until a list is checked, as the items that are loading are empty.
     */
    private static final long EMPTY_SPACE_CHECK_DELAY_MILLISECONDS = 1500;

    /**
     * Lists -> last logged empty spaces, to log them again only once they change.
     */
    private static final Map<ViewGroup, String> feedLists = new WeakHashMap<>();

    /**
     * Windows whose lists are checked.
     */
    private static final Set<View> checkedWindows = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Called on the main thread when the padding of a feed or browse list is set, and when a RenderNext element
     * is laid out. If debugging is on, logs the empty spaces of all lists of the window each time they stop,
     * whether the lists are drawn with Litho, RenderNext or native views.
     */
    static void checkEmptySpaces() {
        if (!Logger.isDebugEnabled()) {
            return;
        }
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return;
        }
        View window = activity.getWindow().getDecorView();
        if (!window.isAttachedToWindow() || !checkedWindows.add(window)) {
            return;
        }

        Runnable check = () -> {
            try {
                logEmptySpacesOfLists(window);
            } catch (Exception ex) {
                Logger.printException(() -> "logEmptySpacesOfLists failure", ex);
            }
        };
        Runnable schedule = () -> {
            window.removeCallbacks(check);
            window.postDelayed(check, EMPTY_SPACE_CHECK_DELAY_MILLISECONDS);
        };
        ViewTreeObserver observer = window.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(schedule::run);
        observer.addOnScrollChangedListener(schedule::run);
        schedule.run();
    }

    /**
     * Only the outermost lists are checked, as the items of a list can be lists.
     */
    private static void logEmptySpacesOfLists(View view) {
        if (!(view instanceof ViewGroup group) || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof RecyclerView && (view.canScrollVertically(1) || view.canScrollVertically(-1))) {
            logEmptySpaces(group);
            return;
        }
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            logEmptySpacesOfLists(group.getChildAt(i));
        }
    }

    private static void logEmptySpaces(ViewGroup list) {
        if (!list.isShown()) {
            return;
        }
        final float minHeight = MIN_EMPTY_SPACE_DP * list.getResources().getDisplayMetrics().density;

        // What is drawn is compared, and not the bounds of the items, as an item can also be higher than what it draws.
        List<Rect> drawnBounds = new ArrayList<>();
        addDrawnBounds(list, list, drawnBounds);
        drawnBounds.sort(Comparator.comparingInt((Rect bounds) -> bounds.top));

        // The positions change with each scroll, so they are not part of the empty spaces.
        StringBuilder emptySpaces = new StringBuilder();
        StringBuilder views = new StringBuilder();
        int previousBottom = Integer.MAX_VALUE;
        for (Rect bounds : drawnBounds) {
            if (previousBottom != Integer.MAX_VALUE && bounds.top - previousBottom >= minHeight) {
                emptySpaces.append(bounds.top - previousBottom).append(' ');
                appendItems(views, list, previousBottom, bounds.top);
            }
            previousBottom = previousBottom == Integer.MAX_VALUE
                    ? bounds.bottom
                    : Math.max(bounds.bottom, previousBottom);
        }

        String emptySpacesString = emptySpaces.toString();
        if (emptySpacesString.equals(feedLists.put(list, emptySpacesString)) || emptySpacesString.isEmpty()) {
            return;
        }
        log("Empty space in the feed, heights: " + emptySpacesString + "list: " + list.getClass().getName()
                + ' ' + list.getWidth() + 'x' + list.getHeight() + " padding: " + list.getPaddingTop()
                + ' ' + list.getPaddingBottom() + '\n' + views);
    }

    /**
     * Adds the items that are in the empty space, and the items next to it.
     */
    private static void appendItems(StringBuilder builder, ViewGroup list, int top, int bottom) {
        builder.append("Empty space: ").append(top).append('-').append(bottom).append('\n');
        for (int i = 0, count = list.getChildCount(); i < count; i++) {
            View item = list.getChildAt(i);
            if (item.getBottom() < top || item.getTop() > bottom) {
                continue;
            }
            builder.append("Item: ").append(i)
                    .append(" bounds: ").append(item.getLeft()).append(',').append(item.getTop())
                    .append('-').append(item.getRight()).append(',').append(item.getBottom())
                    .append(" measured height: ").append(item.getMeasuredHeight())
                    .append(" minimum height: ").append(item.getMinimumHeight());
            if (item.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                builder.append(" layout height: ").append(params.height)
                        .append(" margins: ").append(params.topMargin).append(' ').append(params.bottomMargin);
            }
            builder.append(" element: ").append(findElementIdentifier(item)).append('\n');
            appendView(builder, item, 1);
        }
    }

    @Nullable
    private static String findElementIdentifier(View view) {
        byte[] element = RenderNextElementsPatch.getRootViewElement(view);
        if (element != null) {
            return RenderNextElementsPatch.describeElement(element);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                String identifier = findElementIdentifier(group.getChildAt(i));
                if (identifier != null) {
                    return identifier;
                }
            }
        }
        return null;
    }

    /**
     * Adds the bounds in the list of each text and image that the view and its children draw. The other views
     * are not added, as they can draw nothing. An empty space is logged with all of its views.
     */
    private static void addDrawnBounds(ViewGroup list, View view, List<Rect> drawnBounds) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f
                || view.getWidth() == 0 || view.getHeight() == 0) {
            return;
        }
        if ((view instanceof ImageView image && image.getDrawable() != null)
                || (view instanceof TextView text && text.length() != 0)) {
            addBounds(list, view, new Rect(0, 0, view.getWidth(), view.getHeight()), drawnBounds);
            return;
        }
        for (Rect bounds : ElementHostsPatch.getDrawnBounds(view)) {
            addBounds(list, view, bounds, drawnBounds);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                addDrawnBounds(list, group.getChildAt(i), drawnBounds);
            }
        }
    }

    private static void addBounds(ViewGroup list, View view, Rect bounds, List<Rect> drawnBounds) {
        if (view != list) {
            list.offsetDescendantRectToMyCoords(view, bounds);
        }
        if (!bounds.isEmpty()) {
            drawnBounds.add(bounds);
        }
    }

    /**
     * Injection point.
     * A RenderNext view group has laid out its children.
     */
    public static void onRenderNextLayout(ViewGroup view) {
        if (!Logger.isDebugEnabled()) {
            return;
        }

        try {
            View rootView = RenderNextElementsPatch.getRootView(view);
            if (rootView == null || !pendingRootViews.add(rootView)) {
                return;
            }

            // The node views of the element are laid out after the root view.
            rootView.post(() -> {
                try {
                    pendingRootViews.remove(rootView);
                    checkEmptySpaces();
                    if (Settings.DEBUG_RENDER_NEXT.get()) {
                        logRootView(rootView);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "logRootView failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextLayout failure", ex);
        }
    }

    private static void logRootView(View rootView) {
        StringBuilder views = new StringBuilder();
        // A root view is laid out before its node views are added, and then draws nothing yet.
        if (!appendView(views, rootView, 0)) {
            return;
        }
        String viewsString = views.toString();
        if (viewsString.equals(loggedRootViews.get(rootView))) {
            return;
        }
        loggedRootViews.put(rootView, viewsString);

        // The buffer of the element is logged by Litho logging, with the same identifier.
        StringBuilder header = new StringBuilder("RenderNext element");
        byte[] element = RenderNextElementsPatch.getRootViewElement(rootView);
        ContextInterface context = element == null ? null : RenderNextElementsPatch.getElementContext(element);
        if (context != null) {
            header.append(" Identifier: ").append(context.patch_getIdentifier());
        }

        log(header + "\n" + viewsString);
    }

    /**
     * @return If the view or its children draw a text or an image.
     */
    private static boolean appendView(StringBuilder builder, View view, int depth) {
        String indent = "  ".repeat(depth);
        builder.append(indent).append(view.getClass().getSimpleName())
                .append(' ').append(view.getWidth()).append('x').append(view.getHeight());
        String keyPath = RenderNextElementsPatch.getElementKeyPath(view);
        if (keyPath != null) {
            builder.append(" Key path: ").append(keyPath);
        }
        if (view.getId() != View.NO_ID) {
            try {
                builder.append(" Id: ").append(view.getResources().getResourceEntryName(view.getId()));
            } catch (Resources.NotFoundException ex) {
                // An id set by the app that is not a resource, such as of the views of an element.
            }
        }
        if (view.getVisibility() != View.VISIBLE) {
            builder.append(" Hidden");
        }
        if (view.getAlpha() != 1f) {
            builder.append(" Alpha: ").append(view.getAlpha());
        }
        if (view.isClickable()) {
            builder.append(" Clickable");
        }
        if (view.isLongClickable()) {
            builder.append(" Long clickable");
        }
        builder.append('\n');

        boolean drawsContent = false;
        for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(view)) {
            builder.append(indent).append("  Text: '")
                    .append(text.text().toString().replace('\n', ' '))
                    .append("' ").append(text.bounds().toShortString()).append('\n');
            drawsContent = true;
        }
        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
            builder.append(indent).append("  Image:");
            List<String> icons = new ArrayList<>(RenderNextElementsPatch.getImageIcons(image.unit()));
            icons.addAll(RenderNextElementsPatch.getImageResourceNames(image.unit()));
            if (!icons.isEmpty()) {
                builder.append(' ').append(icons);
            }
            builder.append(' ').append(image.bounds().toShortString()).append('\n');
            drawsContent = true;
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                drawsContent |= appendView(builder, group.getChildAt(i), depth + 1);
            }
        }
        return drawsContent;
    }

    /**
     * Logs the text in parts, split at line ends, as long lines are clipped by logcat.
     */
    private static void log(String text) {
        int start = 0;
        final int length = text.length();
        while (start < length) {
            int end = Math.min(start + MAX_LOG_LENGTH, length);
            if (end < length) {
                int lineEnd = text.lastIndexOf('\n', end);
                if (lineEnd > start) {
                    end = lineEnd + 1;
                }
            }
            String part = text.substring(start, end);
            Logger.printDebug(() -> part);
            start = end;
        }
    }
}
