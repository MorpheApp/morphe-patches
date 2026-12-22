/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.view.View;
import android.view.ViewGroup;

import java.util.Collections;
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
