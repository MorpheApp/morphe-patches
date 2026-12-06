/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4595
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import app.morphe.extension.shared.requests.Requester;

/**
 * Requests to the InnerTube API of the YouTube and YouTube Music websites.
 */
public final class WebRequests {

    private static final String WEB_REMIX_CLIENT_NAME = "WEB_REMIX";
    private static final String WEB_REMIX_CLIENT_VERSION_MAJOR = "1";
    private static final String WEB_REMIX_CLIENT_VERSION = "1.20260914.01.00";

    /** Limits a search to the Songs tab. */
    public static final String SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA==";

    /** Limits a search to the Albums tab. */
    public static final String ALBUMS_FILTER = "EgWKAQIYAWoKEAkQAxAEEAkQBQ==";

    /** Limits a search to the Artists tab. */
    public static final String ARTISTS_FILTER = "EgWKAQIgAWoKEAkQAxAEEAkQBQ==";

    /**
     * Google servers only compress the response for a user agent with "gzip", and the response
     * is indented unless pretty printing is turned off. A search is then about 13 KB instead of 680 KB.
     */
    private static final String USER_AGENT = "Mozilla/5.0 (gzip)";
    private static final String NO_PRETTY_PRINT_QUERY = "prettyPrint=false";

    private static final long DAY_MILLISECONDS = 86_400_000L;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 8_000;

    private WebRequests() {
    }

    /**
     * @return Client version from yesterday, old ones can get refused at any time.
     */
    private static String currentWebClientVersion(String major) {
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return major + "." + format.format(new Date(System.currentTimeMillis() - DAY_MILLISECONDS)) + ".01.00";
    }

    public static JSONObject requestWebRemix(String url, JSONObject body) throws Exception {
        return requestWeb(url, body, WEB_REMIX_CLIENT_NAME, WEB_REMIX_CLIENT_VERSION_MAJOR, WEB_REMIX_CLIENT_VERSION);
    }

    public static JSONObject requestWeb(String url, JSONObject body, String clientName,
                                        String versionMajor, String fixedVersion) throws Exception {
        if (!url.contains(NO_PRETTY_PRINT_QUERY)) {
            url += (url.contains("?") ? "&" : "?") + NO_PRETTY_PRINT_QUERY;
        }
        String country = Requester.getAppLocale().getCountry();
        int status = 0;
        // Fixed version is for devices with a wrong date, those get rejected.
        for (String version : new String[]{currentWebClientVersion(versionMajor), fixedVersion}) {
            byte[] payload = body
                    .put("context", new JSONObject()
                            .put("client", new JSONObject()
                                    .put("clientName", clientName)
                                    .put("clientVersion", version)
                                    .put("hl", "en")
                                    .put("gl", country.isEmpty() ? "US" : country)))
                    .toString()
                    .getBytes(StandardCharsets.UTF_8);

            HttpURLConnection connection = Requester.openConnection(url);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }

            status = connection.getResponseCode();
            if (status == Requester.HTTP_STATUS_CODE_SUCCESS) {
                return Requester.parseJSONObjectAndDisconnect(connection);
            }
            connection.disconnect();
            if (status != Requester.HTTP_STATUS_CODE_BAD_REQUEST) break;
        }
        throw new IOException("Request failed with status: " + status);
    }

    /**
     * Adds every object named {@code name} in a response to {@code out}, depth first.
     */
    public static void collectRenderers(Object node, String name, List<JSONObject> out) {
        if (node instanceof JSONObject object) {
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.opt(key);
                if (name.equals(key) && value instanceof JSONObject renderer) out.add(renderer);
                collectRenderers(value, name, out);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                collectRenderers(array.opt(i), name, out);
            }
        }
    }
}
