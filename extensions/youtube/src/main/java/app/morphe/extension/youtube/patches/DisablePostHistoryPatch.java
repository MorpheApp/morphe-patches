/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5950
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class DisablePostHistoryPatch {

    private static final String LOG_EVENT_PATH = "/youtubei/v1/log_event";

    /**
     * Headers that identify the account, including the page ID of a brand account.
     */
    private static final String[] ACCOUNT_HEADERS = {
            "Authorization",
            "X-Goog-PageId",
            "Cookie"
    };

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
            Map<String, String> withoutAccount = new HashMap<>(headers);
            withoutAccount.keySet().removeIf(DisablePostHistoryPatch::isAccountHeader);
            return withoutAccount;
        } catch (Exception ex) {
            Logger.printException(() -> "removeAccountFromLogEvents failure", ex);
            return headers;
        }
    }

    private static boolean isAccountHeader(@Nullable String name) {
        for (String accountHeader : ACCOUNT_HEADERS) {
            if (accountHeader.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
