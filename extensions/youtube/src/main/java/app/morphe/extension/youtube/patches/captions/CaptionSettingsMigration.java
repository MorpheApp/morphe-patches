/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;

/** Compatibility at preference startup and at the ordinary YouTube import boundary. */
public final class CaptionSettingsMigration {
    private CaptionSettingsMigration() {}

    public static String prepareBackup(String settings, String single, String bilingual) {
        String text = settings.trim();
        if (text.endsWith(",")) text = text.substring(0, text.length() - 1);
        if (!text.startsWith("{")) text = "{" + text + "}";
        try {
            JSONObject values = new JSONObject(text);
            if (values.length() == 0) return settings;
            boolean changed = values.has("caption_width") || values.has("caption_width_percent");
            if (changed) migrateLegacyGeometry(values);
            changed |= migrateLanguageList(values, true);
            changed |= migrateLanguageList(values, false);
            changed |= preserveManualWidth(values, "caption_width_native_percent", "caption_width_mode");
            changed |= preserveManualWidth(values, "bilingual_caption_width", "bilingual_caption_width_mode");
            // Unversioned nonempty backups can predate both styles. An explicit modern style wins.
            if (!values.has("caption_style_profile") && !values.has("bilingual_caption_style_profile")) {
                if (!single.isEmpty()) { values.put("caption_style_profile", single); changed = true; }
                if (!bilingual.isEmpty()) { values.put("bilingual_caption_style_profile", bilingual); changed = true; }
            }
            return changed ? values.toString() : settings;
        } catch (JSONException malformed) {
            // The shared importer reports malformed input. Never log the backup or the parser message.
            Logger.printDebug(() -> "Caption settings left for the shared importer");
            return settings;
        }
    }

    private static boolean migrateLanguageList(JSONObject values, boolean preferred) throws JSONException {
        String list = preferred ? "caption_language_order" : "caption_favorites";
        if (!"legacy".equals(values.optString(list, "legacy"))) return false;
        String first = preferred ? "preferred_caption_language" : "caption_favorite_language_1";
        String second = preferred ? "caption_fallback_language_1" : "caption_favorite_language_2";
        String third = preferred ? "caption_fallback_language_2" : "caption_favorite_language_3";
        if (!values.has(first) && !values.has(second) && !values.has(third)) return false;
        values.put(list, String.join(",", CaptionLanguage.legacyChoices(preferred, values.optString(first, "off"),
                values.optString(second, "off"), values.optString(third, "off"))));
        return true;
    }

    /** Preserve old slot values for downgrade. A saved empty modern list takes precedence. */
    public static void migrateStoredList(boolean preferred, StringSetting list, StringSetting first,
                                         StringSetting second, StringSetting third) {
        if (!"legacy".equals(list.get())) return;
        var choices = CaptionLanguage.legacyChoices(preferred, first.get(), second.get(), third.get());
        if (!choices.isEmpty()) list.save(String.join(",", choices));
    }

    private static boolean preserveManualWidth(JSONObject values, String width, String mode) throws JSONException {
        if (values.optInt(width, Integer.MIN_VALUE) == Integer.MIN_VALUE
                || values.has(mode) && values.optInt(mode, Integer.MIN_VALUE) != -1) return false;
        values.put(mode, 0);
        return true;
    }

    private static void migrateLegacyGeometry(JSONObject values) throws JSONException {
        if (!values.has("caption_width_native_percent")) {
            final int oldSafeWidth = values.optInt("caption_width_percent", 55);
            final int oldScreenWidth = values.optInt("caption_width", 100);
            if (oldSafeWidth != 55 || oldScreenWidth != 100) {
                values.put("caption_width_native_percent", CaptionViewportPolicy.migrateSafeWidth(
                        oldSafeWidth != 55 ? oldSafeWidth : oldScreenWidth));
            }
        }
        copyProfileValue(values, "caption_scale", "bilingual_caption_scale");
        copyProfileValue(values, "caption_width_native_percent", "bilingual_caption_width");
        copyProfileValue(values, "caption_position", "bilingual_caption_position");
    }

    private static void copyProfileValue(JSONObject values, String single, String bilingual) throws JSONException {
        if (values.has(single) && !values.has(bilingual)) values.put(bilingual, values.get(single));
    }

}
