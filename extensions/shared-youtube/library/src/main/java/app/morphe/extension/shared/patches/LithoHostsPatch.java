/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6842
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.patches.ElementHostsPatch.DrawnText;

/**
 * Reads the component hosts, the view groups that Litho draws the elements with.
 * What does not depend on the engine is in {@link ElementHostsPatch}.
 */
@SuppressWarnings("unused")
public final class LithoHostsPatch {

    /**
     * Interface added to the Litho component host class during patching.
     */
    public interface LithoHostInterface {
        /**
         * @return The text content of the host, a {@link TextContentInterface}.
         */
        @Nullable
        Object patch_getTextContent();
    }

    /**
     * Interface added to the Litho text content interface during patching,
     * so every Litho text content has it, such as the Litho text drawables.
     */
    public interface TextContentInterface {
        /**
         * @return The texts drawn by the content.
         */
        List<CharSequence> patch_getTextItems();
    }

    /**
     * @return The texts of a Litho text content, such as a Litho text drawable,
     *         or null if the object is not a Litho text content.
     */
    @Nullable
    private static List<CharSequence> getTextItems(@Nullable Object textContent) {
        return textContent instanceof TextContentInterface content
                ? content.patch_getTextItems()
                : null;
    }

    /**
     * @return If the object is a Litho component host, the view group that Litho mounts the
     *         views and drawables of its components in.
     */
    public static boolean isLithoHost(@Nullable Object object) {
        return object instanceof LithoHostInterface;
    }

    /**
     * @return The texts drawn by a Litho component host, see {@link ElementHostsPatch#getTexts(View)}.
     */
    static List<CharSequence> getTexts(LithoHostInterface host) {
        List<CharSequence> texts = getTextItems(host.patch_getTextContent());
        return texts != null ? texts : Collections.emptyList();
    }

    /**
     * @return The texts drawn by a Litho component host and their bounds, which are the whole host,
     *         see {@link ElementHostsPatch#getDrawnTexts(View)}.
     */
    static List<DrawnText> getDrawnTexts(View view, LithoHostInterface host) {
        List<CharSequence> texts = getTexts(host);
        List<DrawnText> drawnTexts = new ArrayList<>(texts.size());
        for (CharSequence text : texts) {
            if (text != null) {
                drawnTexts.add(new DrawnText(text, new Rect(0, 0, view.getWidth(), view.getHeight()), null));
            }
        }
        return drawnTexts;
    }

    /**
     * A text is drawn in the whole host, so if the host also has child views its bounds do not show where the text is.
     * The images are child views.
     *
     * @return Where a Litho component host draws its texts, see {@link ElementHostsPatch#getDrawnBounds(View)}.
     */
    static List<Rect> getDrawnBounds(View view, LithoHostInterface host) {
        return getTexts(host).isEmpty() || (view instanceof ViewGroup group && group.getChildCount() != 0)
                ? Collections.emptyList()
                : Collections.singletonList(new Rect(0, 0, view.getWidth(), view.getHeight()));
    }
}
