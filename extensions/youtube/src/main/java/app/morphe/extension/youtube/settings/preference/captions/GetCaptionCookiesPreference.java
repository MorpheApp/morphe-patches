/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3447
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public class GetCaptionCookiesPreference extends Preference implements Preference.OnPreferenceClickListener {
    {
        setSelectable(true);
        setOnPreferenceClickListener(this);
    }

    private boolean loading;

    @Override
    public boolean isEnabled() {
        return !loading && super.isEnabled();
    }

    @Override
    public CharSequence getSummary() {
        return loading ? str("morphe_get_caption_cookies_loading") : super.getSummary();
    }

    private final List<String> COOKIES_HEADER_KEYS = Arrays.asList(
            "YSC",
            "VISITOR_INFO1_LIVE",
            "VISITOR_PRIVACY_METADATA",
            "__Secure-ROLLOUT_TOKEN"
    );
    private final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
    private final String YOUTUBE_SERVICE_WORKER_URL =
            "https://www.youtube.com/sw.js";
    private final String YOUTUBE_URL =
            "https://www.youtube.com/";

    public GetCaptionCookiesPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public GetCaptionCookiesPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public GetCaptionCookiesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public GetCaptionCookiesPreference(Context context) {
        super(context);
    }

    @Override
    public boolean onPreferenceClick(Preference preference) {
        if (!isEnabled() || !Settings.SET_CAPTION_COOKIES.get()) return true;
        loading = true;
        notifyChanged();
        String previous = Settings.CAPTION_COOKIES.get();
        Utils.runOnBackgroundThread(() -> {
            String newValue = fetchCookieString();
            Utils.runOnMainThread(() -> finishFetch(newValue, previous));
        });
        return true;
    }

    private void finishFetch(String newValue, String previous) {
        loading = false;
        notifyChanged();
        if (!Settings.SET_CAPTION_COOKIES.get() || !previous.equals(Settings.CAPTION_COOKIES.get())) return;
        if (Utils.isNotEmpty(newValue)) {
            String cookieString = Settings.CAPTION_COOKIES.get();
            if (!newValue.equals(cookieString)) {
                Logger.printDebug(() -> "Loaded new caption cookies");

                Settings.CAPTION_COOKIES.save(newValue);
                AbstractPreferenceFragment.setRestartNeeded();

                Utils.showSnackbarShort(str("morphe_get_caption_cookies_success"));
            } else {
                Utils.showSnackbarShort(str("morphe_get_caption_cookies_duplicate"));
            }
        } else {
            Utils.showSnackbarShort(str("morphe_get_caption_cookies_failed"));
        }
    }

    private String fetchCookieString() {
        List<String> setCookies = null;

        try {
            final long start = System.currentTimeMillis();
            final int connectionTimeoutMillis = 5000;
            HttpURLConnection connection = Requester.openConnection(YOUTUBE_SERVICE_WORKER_URL);
            try {
                connection.setRequestMethod("GET");
                connection.setRequestProperty("User-Agent", USER_AGENT);
                connection.setRequestProperty("Referer", YOUTUBE_URL);
                connection.setRequestProperty("Accept", "*/*");
                connection.setRequestProperty("Accept-Language", "en-US, en;q=0.9");
                connection.setInstanceFollowRedirects(true);
                connection.setConnectTimeout(connectionTimeoutMillis);
                connection.setReadTimeout(connectionTimeoutMillis);
                if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    setCookies = connection.getHeaderFields().get("Set-Cookie");
                }
            } finally {
                connection.disconnect();
            }
            Logger.printDebug(() -> "Fetch took " + (System.currentTimeMillis() - start) + "ms");
            return parseSetCookieToCookieString(setCookies);
        } catch (IOException | RuntimeException ex) {
            Logger.printException(() -> "Could not fetch cookie string", ex);
        }

        return "";
    }

    private String parseSetCookieToCookieString(List<String> setCookies) {
        if (setCookies != null && !setCookies.isEmpty()) {
            StringBuilder sb = new StringBuilder();

            for (String setCookie : setCookies) {
                String entry = setCookie.split(";")[0].trim();
                int equalIndex = entry.indexOf("=");

                if (equalIndex > 0) {
                    String key = entry.substring(0, equalIndex).trim();

                    if (COOKIES_HEADER_KEYS.contains(key)) {
                        if (Utils.isNotEmpty(sb)) {
                            sb.append("; ");
                        }
                        sb.append(entry);
                    }
                }
            }

            return sb.toString();
        }
        return "";
    }
}
