/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import java.util.concurrent.TimeUnit;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class DisableAutoFeedRefreshPatch {

    private static final long DELAY_MILLIS = TimeUnit.DAYS.toMillis(365);

    /**
     * Injection point.
     *
     * @param expirationDelay Time from loading until the page is outdated. Pages without a delay,
     *                        such as the watch history, are loaded again every time they are shown,
     *                        and the app cannot show them again from the loaded content:
     *                        the history filter chips then show up twice.
     */
    public static long getFeedExpirationTime(long expirationTime, long expirationDelay) {
        if (Settings.DISABLE_AUTO_FEED_REFRESH.get() && expirationDelay > 0) {
            return expirationTime + DELAY_MILLIS;
        }

        return expirationTime;
    }

    /**
     * Injection point.
     */
    public static long getFeedRefreshTime(long refreshTime) {
        if (Settings.DISABLE_AUTO_FEED_REFRESH.get()) {
            return refreshTime + DELAY_MILLIS;
        }

        return refreshTime;
    }

    /**
     * Injection point.
     * <p>
     * Without the refresh, the Home button only scrolls the feed to the top.
     */
    public static boolean refreshFeedWithHomeButton(boolean original) {
        return original && !Settings.DISABLE_HOME_BUTTON_FEED_REFRESH.get();
    }
}
