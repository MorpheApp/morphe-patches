/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.res.Resources;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Replaces Reddit's Lottie loading and refresh animations with Material 3 Expressive shapes.
 */
@SuppressWarnings("unused")
public final class LoadingStylePatch {

    private static final String PAGE_LOADER = "page_loader_animation";
    private static final String INLINE_LOADER = "inline_loader_animation";

    public enum LoadingStyle {
        REDDIT,
        EXPRESSIVE
    }

    private static final LoadingStyle STYLE =
            isPatchIncluded() ? Settings.LOADING_STYLE.get() : LoadingStyle.REDDIT;

    private LoadingStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Runs on a background thread; must not touch mutable static state.
     */
    public static InputStream openRawResource(Resources resources, int id) {
        if (STYLE == LoadingStyle.EXPRESSIVE) {
            try {
                String name = resources.getResourceEntryName(id);
                if (PAGE_LOADER.equals(name)) {
                    String json = LoadingAnimations.pageJson(ThemePatch.getLoadingColor());
                    return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
                }
                if (INLINE_LOADER.equals(name)) {
                    String json = LoadingAnimations.inlineJson();
                    return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ex) {
                Logger.printException(() -> "openRawResource failure", ex);
            }
        }
        return resources.openRawResource(id);
    }

    static LoadingStyle getPreviewLoadingStyle() {
        return isPatchIncluded() ? Settings.LOADING_STYLE.get() : LoadingStyle.REDDIT;
    }
}
