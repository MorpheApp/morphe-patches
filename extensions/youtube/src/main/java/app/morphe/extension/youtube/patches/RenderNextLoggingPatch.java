/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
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
     * Feed and browse lists -> last logged empty spaces, to log them again only once they change.
     */
    private static final Map<ViewGroup, String> feedLists = new WeakHashMap<>();

    /**
     * Called on the main thread when the padding of a feed or browse list is set.
     * If debugging is on, logs the empty spaces of the list each time it stops.
     */
    static void onFeedListPaddingSet(View view) {
        if (!Logger.isDebugEnabled() || !(view instanceof ViewGroup list) || feedLists.containsKey(list)) {
            return;
        }
        feedLists.put(list, "");

        Runnable check = () -> {
            try {
                logEmptySpaces(list);
            } catch (Exception ex) {
                Logger.printException(() -> "logEmptySpaces failure", ex);
            }
        };
        Runnable schedule = () -> {
            list.removeCallbacks(check);
            list.postDelayed(check, EMPTY_SPACE_CHECK_DELAY_MILLISECONDS);
        };
        list.addOnLayoutChangeListener((v, left, top, right, bottom,
                                        oldLeft, oldTop, oldRight, oldBottom) -> schedule.run());
        ViewTreeObserver.OnScrollChangedListener onScroll = schedule::run;
        View.OnAttachStateChangeListener onAttach = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnScrollChangedListener(onScroll);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnScrollChangedListener(onScroll);
                v.removeCallbacks(check);
            }
        };
        list.addOnAttachStateChangeListener(onAttach);
        if (list.isAttachedToWindow()) {
            onAttach.onViewAttachedToWindow(list);
        }
    }

    private static void logEmptySpaces(ViewGroup list) {
        if (!list.isShown()) {
            return;
        }
        final float minHeight = MIN_EMPTY_SPACE_DP * list.getResources().getDisplayMetrics().density;

        List<View> items = new ArrayList<>();
        for (int i = 0, count = list.getChildCount(); i < count; i++) {
            items.add(list.getChildAt(i));
        }
        // The order of the child views is not always the order they are shown in.
        items.sort(Comparator.comparingInt(View::getTop));

        // The positions change with each scroll, so they are not part of the empty spaces.
        StringBuilder emptySpaces = new StringBuilder();
        StringBuilder itemsString = new StringBuilder();
        int previousBottom = items.isEmpty() ? 0 : items.get(0).getTop();
        for (View item : items) {
            final int gap = item.getTop() - previousBottom;
            if (gap >= minHeight) {
                emptySpaces.append("No item: ").append(gap).append('\n');
                itemsString.append("  No item: ").append(gap).append('\n');
            }
            previousBottom = Math.max(item.getBottom(), previousBottom);

            final boolean empty = item.getHeight() >= minHeight && !showsContent(item);
            if (empty) {
                appendView(emptySpaces, item, 0);
            }
            itemsString.append("  ").append(item.getClass().getSimpleName())
                    .append(' ').append(item.getTop()).append('-').append(item.getBottom())
                    .append(empty ? " Empty\n" : "\n");
        }

        String emptySpacesString = emptySpaces.toString();
        if (emptySpacesString.equals(feedLists.put(list, emptySpacesString)) || emptySpacesString.isEmpty()) {
            return;
        }
        log("Empty space in the feed\n" + emptySpacesString + "Items of the feed:\n" + itemsString);
    }

    /**
     * @return If the view or its children show a text, an image or a view that is not known.
     */
    private static boolean showsContent(View view) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f
                || view.getWidth() == 0 || view.getHeight() == 0) {
            return false;
        }
        if (view instanceof ImageView image) {
            return image.getDrawable() != null;
        }
        if (view instanceof TextView text) {
            return text.length() != 0;
        }
        if (!ElementHostsPatch.getDrawnTexts(view).isEmpty()
                || !RenderNextElementsPatch.getDrawnImages(view).isEmpty()) {
            return true;
        }
        if (!(view instanceof ViewGroup group)) {
            // A plain view is a spacing or a background, and other views, such as of a video, draw something.
            return view.getClass() != View.class;
        }
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            if (showsContent(group.getChildAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     * A RenderNext view group has laid out its children.
     */
    public static void onRenderNextLayout(ViewGroup view) {
        if (!Settings.DEBUG_RENDER_NEXT.get()) {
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
                    logRootView(rootView);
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
            List<String> icons = RenderNextElementsPatch.getImageIcons(image.unit());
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
