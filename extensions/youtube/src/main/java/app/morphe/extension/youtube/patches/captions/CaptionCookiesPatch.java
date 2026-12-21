/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/341
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class CaptionCookiesPatch {
    private static final boolean SET_CAPTION_COOKIES = CaptionsActive.captions() && Settings.SET_CAPTION_COOKIES.get();
    private static final String CAPTION_COOKIES = SET_CAPTION_COOKIES ? Settings.CAPTION_COOKIES.get() : "";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";

    /** Injection point, evaluated for the URL of this native request builder. */
    @Nullable
    public static String getCookiesForRequest(@Nullable String url) {
        if (!SET_CAPTION_COOKIES || CAPTION_COOKIES.isEmpty() || AuthUtils.isIncognito()) return null;
        var destination = AutoTranslateCaptionsPatch.timedTextUri(url);
        return destination != null && destination.getRawFragment() == null ? CAPTION_COOKIES : null;
    }

    /**
     * Injection point.
     */
    public static String getUserAgent() {
        return USER_AGENT;
    }
}
