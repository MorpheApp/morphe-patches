/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5950
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class DisablePostHistoryPatch {

    private static final String LOG_EVENT_PATH = "/youtubei/v1/log_event";

    /**
     * Lowercase names of the headers that identify the account,
     * including the page id of a brand account.
     */
    private static final Set<String> ACCOUNT_HEADERS = Set.of(
            "authorization",
            "x-goog-pageid",
            "cookie"
    );

    /**
     * Injection point.
     * <p>
     * The app reports the community posts it shows and opens in its log events,
     * and the server adds the posts of log events sent with the account to the history.
     * Log events sent without the account are not added to the history.
     *
     * @return The headers to send.
     */
    @Nullable
    public static Map<String, String> removeAccountFromLogEvents(
            @Nullable String url,
            @Nullable Map<String, String> headers
    ) {
        if (!Settings.DISABLE_POST_HISTORY.get() || url == null || headers == null
                || !url.contains(LOG_EVENT_PATH)) {
            return headers;
        }

        try {
            Map<String, String> withoutAccount = new HashMap<>(headers.size());
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String name = entry.getKey();
                if (name == null || !ACCOUNT_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    withoutAccount.put(name, entry.getValue());
                }
            }
            return withoutAccount;
        } catch (Exception ex) {
            Logger.printException(() -> "removeAccountFromLogEvents failure", ex);
            return headers;
        }
    }
}
