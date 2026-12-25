/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.patches.LithoHostsPatch.LithoHostInterface;
import app.morphe.extension.shared.patches.RenderNextElementsPatch.PaintUnitsInterface;

/**
 * Reads the views that draw the elements of the app, which are rendered either with Litho
 * or with RenderNext. Both draw their texts on the views, so a text is not a child view.
 */
@SuppressWarnings("unused")
public final class ElementHostsPatch {

    /**
     * A text drawn by a view.
     *
     * @param bounds Where the text is drawn, relative to the view. A Litho component host
     *               draws its texts in the whole host, so the bounds are the host.
     * @param unit   The RenderNext text paint unit that draws the text, or null for a Litho component host.
     */
    public record DrawnText(CharSequence text, Rect bounds, @Nullable Object unit) {
    }

    /**
     * @return If the object is a view that draws the components of an element: a Litho component host,
     *         or a RenderNext view. RenderNext draws an element with a view group for each node, as Litho
     *         does with its hosts, and draws the texts and the images of the node as paint units.
     */
    public static boolean isElementHost(@Nullable Object object) {
        return LithoHostsPatch.isLithoHost(object) || RenderNextElementsPatch.isRenderNextView(object);
    }

    /**
     * @return The texts drawn by the view itself, not by its child views: the texts of
     *         a Litho component host, or of the paint units of a RenderNext view.
     *         Empty if the view draws no texts.
     */
    public static List<CharSequence> getTexts(@Nullable View view) {
        if (view instanceof LithoHostInterface host) {
            return LithoHostsPatch.getTexts(host);
        }
        return view instanceof PaintUnitsInterface paintUnits
                ? RenderNextElementsPatch.getTexts(paintUnits)
                : Collections.emptyList();
    }

    /**
     * @return The texts drawn by the view itself, not by its child views, and where they are drawn.
     *         Empty if the view draws no texts. See {@link #getTexts(View)}.
     */
    public static List<DrawnText> getDrawnTexts(@Nullable View view) {
        if (view instanceof LithoHostInterface host) {
            return LithoHostsPatch.getDrawnTexts(view, host);
        }
        return view instanceof PaintUnitsInterface paintUnits
                ? RenderNextElementsPatch.getDrawnTexts(view, paintUnits)
                : Collections.emptyList();
    }

    /**
     * @return Where the view itself draws its texts and images, not its child views, relative to the view.
     *         Empty if the view is not an element host, or if it's not known where it draws them.
     */
    public static List<Rect> getDrawnBounds(@Nullable View view) {
        if (view instanceof LithoHostInterface host) {
            return LithoHostsPatch.getDrawnBounds(view, host);
        }
        return view instanceof PaintUnitsInterface paintUnits
                ? RenderNextElementsPatch.getDrawnBounds(view, paintUnits)
                : Collections.emptyList();
    }

    /**
     * @return A hash of what the view and its child views draw: the texts, the paint units, the images that are loaded
     *         and the child views. It changes when something is drawn or no longer drawn, such as by Litho,
     *         which mounts the parts of an element while they enter the screen, without a layout.
     */
    public static int getDrawnContentHash(View view) {
        int hash = 31 * System.identityHashCode(view) + view.getVisibility();
        if (view instanceof LithoHostInterface host) {
            for (CharSequence text : LithoHostsPatch.getTexts(host)) {
                hash = 31 * hash + System.identityHashCode(text);
            }
        } else if (view instanceof PaintUnitsInterface paintUnits) {
            hash = 31 * hash + RenderNextElementsPatch.getDrawnUnitsHash(paintUnits);
        }
        if (view instanceof ViewGroup group && isElementHost(view)) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                hash = 31 * hash + getDrawnContentHash(group.getChildAt(i));
            }
        }
        return hash;
    }

    /**
     * @return Where a text is drawn with its background, such as the duration badge of a thumbnail,
     *         relative to the view. RenderNext draws the background of a text, and the icons on it,
     *         as other paint units, which contain the text. A Litho component host draws the text and
     *         its background in the whole host, so the bounds of the text are returned.
     */
    public static Rect getTextBackgroundBounds(View view, DrawnText text) {
        return RenderNextElementsPatch.isRenderNextView(view)
                ? RenderNextElementsPatch.getTextBackgroundBounds(view, text)
                : new Rect(text.bounds());
    }

    /**
     * @return If the outer bounds have the same left, top and right edges as the bounds, within the tolerance,
     *         and end at their bottom or below it, such as a card with a thumbnail at its top.
     */
    public static boolean coversBounds(Rect outer, Rect bounds, int tolerance) {
        return Math.abs(outer.left - bounds.left) <= tolerance
                && Math.abs(outer.top - bounds.top) <= tolerance
                && Math.abs(outer.right - bounds.right) <= tolerance
                && outer.bottom >= bounds.bottom - tolerance;
    }
}
