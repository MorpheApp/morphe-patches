/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5645
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class EnableShortsIncognitoScrollingPatch {

    /**
     * If the last Shorts request was made while incognito.
     */
    private static volatile boolean isIncognito;

    /**
     * Injection point.
     * <p>
     * The server answers Shorts requests flagged as incognito with a "Recommendations are off" page.
     * Incognito requests are not signed in, so without the flag the server
     * treats them as signed out requests with the incognito visitor ID.
     */
    public static boolean overrideIncognito(boolean isIncognito) {
        EnableShortsIncognitoScrollingPatch.isIncognito = isIncognito;
        return isIncognito && !Settings.ENABLE_SHORTS_INCOGNITO_SCROLLING.get();
    }

    /**
     * Injection point.
     * <p>
     * A soft refresh replaces the Shorts after the current Short with new ones.
     * While incognito, the new Shorts often arrive after the next Short is already shown,
     * so the pages show the videos of other Shorts and the overlay of the Short is missing.
     * Incognito has no watch history to refresh the recommendations with,
     * so the Shorts are only added at the end of the sequence.
     *
     * @return If the soft refresh is skipped.
     */
    public static boolean disableSoftRefresh() {
        if (isIncognito && Settings.ENABLE_SHORTS_INCOGNITO_SCROLLING.get()) {
            Logger.printDebug(() -> "Skipping Shorts soft refresh while incognito");
            return true;
        }
        return false;
    }
}
