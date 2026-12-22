/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6807
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.settings.Settings;

/** Marks only text that is both a video title in the model and part of a feed component. */
@SuppressWarnings("unused")
public final class FeedTitlePatch {
    private static final boolean ENABLED = Settings.SHOW_FULL_FEED_TITLES.get();
    private static final int MAX_TITLES = 512;
    private static final Object TITLE_MARK = new Object();

    private FeedTitlePatch() {
    }

    private static final class Cards {
        static final String[] TEMPLATES = {
                "video_lockup_with_attachment.e", "lockup.e", "lockup_css.e",
                "video_with_context.e", "home_video_with_context.e",
                "compact_video.e", "grid_video_wrapper.e",
                "metadata.e", "video_metadata.e", "metadata_content.e", "lockup_metadata_ue.e",
                "horizontal_shelf.e", "horizontal_shelf_slots.e",
                "shorts_video_cell.e", "shorts_lockup.e", "shorts_shelf.e"
        };
        static final ByteArrayFilterGroup templates = new ByteArrayFilterGroup(null, TEMPLATES);
        static final Set<String> titles = Collections.newSetFromMap(
                Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_TITLES)));
    }

    /** Injection point. The same bytes are passed on to the remaining element hooks. */
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!ENABLED) return bytes;

        try {
            if (Cards.templates.check(bytes).isFiltered()) {
                FeedTitleModels.collect(Element.parseFrom(bytes), Cards.titles);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }
        return bytes;
    }

    private static boolean isCard(@Nullable ContextInterface context) {
        if (context == null) return false;

        String identifier = context.patch_getIdentifier();
        StringBuilder path = context.patch_getPathBuilder();
        for (String template : Cards.TEMPLATES) {
            if ((identifier != null && identifier.startsWith(template))
                    || (path != null && path.indexOf(template) >= 0)) {
                return true;
            }
        }
        return false;
    }

    /** Injection point for Litho and RenderNext. The marker has no effect on appearance. */
    @Nullable
    public static CharSequence onLithoTextLoaded(@Nullable ContextInterface context,
                                                 @Nullable CharSequence text) {
        if (!ENABLED || text == null || text.length() == 0) return text;

        try {
            // Litho texts can pass through more than one text hook.
            if (isFeedTitle(text) || !Cards.titles.contains(text.toString()) || !isCard(context)) {
                return text;
            }
            SpannableString marked = new SpannableString(text);
            marked.setSpan(TITLE_MARK, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return marked;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return text;
        }
    }

    /** Never expand subtitles, comments or the watch page title. */
    private static boolean isFeedTitle(@Nullable CharSequence text) {
        return text instanceof Spanned spans && spans.getSpanStart(TITLE_MARK) >= 0;
    }

    /**
     * Injection point for Litho and RenderNext layouts.
     */
    public static int getMaxLines(@Nullable CharSequence text, int maxLines) {
        if (!ENABLED) return maxLines;
        return isFeedTitle(text) ? Integer.MAX_VALUE : maxLines;
    }

    /**
     * Injection point for RenderNext layouts.
     */
    @Nullable
    public static TextUtils.TruncateAt getEllipsize(@Nullable CharSequence text, @Nullable TextUtils.TruncateAt ellipsize) {
        if (!ENABLED) return ellipsize;
        return isFeedTitle(text) ? null : ellipsize;
    }

    /**
     * Injection point for the titles of the compact videos and the playlist panel, which do not use Litho.
     */
    public static void onVideoTitleBound(@Nullable TextView view, @Nullable String videoId) {
        if (!ENABLED || view == null) return;

        try {
            // The views are reused, so only change them once.
            if (view.getMaxLines() != Integer.MAX_VALUE) {
                view.setSingleLine(false);
                view.setMaxLines(Integer.MAX_VALUE);
            }
            if (view.getEllipsize() != null) {
                view.setEllipsize(null);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTitleBound failure", ex);
        }
    }
}
