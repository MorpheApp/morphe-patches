/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3877
 * https://github.com/MorpheApp/morphe-patches/pull/4313
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Machine translation with DeepL, using an API key of the user.
 */
public final class DeepLClient {

    private static final String API_FREE_URL = "https://api-free.deepl.com/v2/translate";
    private static final String API_PRO_URL = "https://api.deepl.com/v2/translate";

    /** Keys of the free plan end with this, and only work with {@link #API_FREE_URL}. */
    private static final String FREE_API_KEY_SUFFIX = ":fx";

    private DeepLClient() {
    }

    /**
     * Translates lines. Always call off the main thread.
     *
     * @param targetLanguage Language code such as {@code uk} or {@code zh-TW}.
     * @return Translated lines, in the order they were given.
     * @throws TextTranslator.TranslationHttpException If DeepL answers with an error.
     */
    public static List<String> translate(List<String> lines, String targetLanguage, String apiKey)
            throws Exception {
        return translate(lines, targetLanguage, apiKey, null);
    }

    /**
     * Translates lines written in a known language. Always call off the main thread.
     *
     * @param sourceLanguage Language code of the lines, or null to let DeepL detect it.
     * @see #translate(List, String, String)
     */
    public static List<String> translate(List<String> lines, String targetLanguage, String apiKey,
                                         @Nullable String sourceLanguage) throws Exception {
        JSONArray translations = request(lines, targetLanguage, apiKey, sourceLanguage);
        List<String> result = new ArrayList<>(translations.length());
        for (int i = 0, length = translations.length(); i < length; i++) {
            result.add(translations.getJSONObject(i).optString("text", ""));
        }
        return result;
    }

    /**
     * Translates texts in one request, and reports the language each was written in.
     * Always call off the main thread.
     *
     * @param texts          At most 50 texts, the limit of a DeepL request.
     * @param targetLanguage Language code such as {@code uk} or {@code zh-TW}.
     * @return The translations, in the order the texts were given.
     * @throws TextTranslator.TranslationHttpException If DeepL answers with an error.
     */
    public static List<TextTranslator.Translation> translateTexts(List<String> texts, String targetLanguage,
                                                                  String apiKey) throws Exception {
        JSONArray translations = request(texts, targetLanguage, apiKey, null);
        List<TextTranslator.Translation> result = new ArrayList<>(translations.length());
        for (int i = 0, length = translations.length(); i < length; i++) {
            JSONObject translation = translations.getJSONObject(i);
            // An upper case code such as EN, without the region.
            String detected = translation.optString("detected_source_language");
            result.add(new TextTranslator.Translation(translation.getString("text"),
                    detected.isEmpty() ? null : detected));
        }
        return result;
    }

    private static JSONArray request(List<String> texts, String targetLanguage, String apiKey,
                                     @Nullable String sourceLanguage) throws Exception {
        JSONArray textArray = new JSONArray();
        for (String text : texts) {
            textArray.put(text);
        }
        JSONObject body = new JSONObject();
        body.put("text", textArray);
        String target = toDeepLLanguage(targetLanguage);
        body.put("target_lang", target);
        if (sourceLanguage != null && !sourceLanguage.isEmpty()) {
            // A source language has no variant. Declaring the target language as the source asks
            // for the text back unchanged, so DeepL detects the language then.
            String source = withoutVariant(toDeepLLanguage(sourceLanguage));
            if (!source.equals(withoutVariant(target))) {
                body.put("source_lang", source);
            }
        }

        String url = apiKey.endsWith(FREE_API_KEY_SUFFIX) ? API_FREE_URL : API_PRO_URL;
        String response = TextTranslator.post(url, "application/json; charset=utf-8",
                body.toString(), "Authorization", "DeepL-Auth-Key " + apiKey, "DeepL");
        return new JSONObject(response).getJSONArray("translations");
    }

    private static String withoutVariant(String deepLLanguage) {
        final int hyphen = deepLLanguage.indexOf('-');
        return hyphen > 0 ? deepLLanguage.substring(0, hyphen) : deepLLanguage;
    }

    /**
     * @return The DeepL target language. DeepL refuses the codes without a variant for English,
     *         Portuguese and Chinese, and uses its own codes for the variants.
     */
    private static String toDeepLLanguage(String language) {
        String clean = language.trim().toUpperCase(Locale.ROOT);
        if (clean.equals("EN") || clean.startsWith("EN-")) {
            return "EN-US";
        }
        switch (clean) {
            case "PT", "PT-BR" -> {
                return "PT-BR";
            }
            case "PT-PT" -> {
                return "PT-PT";
            }
            case "ZH", "ZH-CN", "ZH-HANS", "ZH-SG" -> {
                return "ZH-HANS";
            }
            case "ZH-TW", "ZH-HK", "ZH-HANT" -> {
                return "ZH-HANT";
            }
            case "IN", "ID" -> {
                return "ID";
            }
            case "IW", "HE" -> {
                return "HE";
            }
            case "JI", "YI" -> {
                return "YI";
            }
            case "NO" -> {
                return "NB";
            }
        }
        // Other languages use the plain two-letter code, such as JA, KO or DE.
        int hyphen = clean.indexOf('-');
        return hyphen > 0 ? clean.substring(0, hyphen) : clean;
    }
}
