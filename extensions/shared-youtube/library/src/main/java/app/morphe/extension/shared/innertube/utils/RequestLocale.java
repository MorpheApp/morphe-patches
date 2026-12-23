/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Language and country of the client of an InnerTube request.
 */
public final class RequestLocale {

    private RequestLocale() {
    }

    /**
     * A request fails with an empty language or country, but not without them.
     */
    public static void put(JSONObject client, Locale locale) throws JSONException {
        String language = locale.getLanguage();
        if (!language.isEmpty()) {
            client.put("hl", language);
        }
        String country = locale.getCountry();
        if (!country.isEmpty()) {
            client.put("gl", country);
        }
    }
}
