/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;

import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionAppearancePreference extends Preference {
    public CaptionAppearancePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSummary(app.morphe.extension.shared.StringRef.str("morphe_caption_appearance_editor_summary"));
    }

    public static boolean isPatchIncluded() {
        return false; // Patched on versions with native wrapping and vertical placement hooks.
    }

    @Override
    protected void onClick() {
        getContext().startActivity(new Intent(getContext(), CaptionAppearanceActivity.class));
    }

    public static String prepareAppearanceBackup(String settings, String single, String bilingual) {
        String migrated = migrateAppearanceBackup(settings);
        String text = migrated.trim();
        if (text.endsWith(",")) text = text.substring(0, text.length() - 1);
        if (!text.startsWith("{")) text = "{" + text + "}";
        try {
            JSONObject values = new JSONObject(text);
            // A nonempty backup without style keys may predate this editor.
            // Preserve the normal empty-backup reset and explicit modern style values.
            if (values.length() == 0 || values.has("caption_style_profile")
                    || values.has("bilingual_caption_style_profile")) return migrated;
            if (single.isEmpty() && bilingual.isEmpty()) return migrated;
            if (!single.isEmpty()) values.put("caption_style_profile", single);
            if (!bilingual.isEmpty()) values.put("bilingual_caption_style_profile", bilingual);
            return values.toString();
        } catch (JSONException ex) {
            Logger.printInfo(() -> "Could not migrate caption appearance", ex);
            return migrated;
        }
    }

    /** Older exports omit defaults. Only infer a legacy profile from a retired Width key. */
    static String migrateAppearanceBackup(String settings) {
        String text = settings.trim();
        if (text.endsWith(",")) text = text.substring(0, text.length() - 1);
        if (!text.startsWith("{")) text = "{" + text + "}";
        try {
            JSONObject values = new JSONObject(text);
            if (!values.has("caption_width") && !values.has("caption_width_percent")) return settings;
            if (!values.has("caption_width_native_percent")) {
                int oldSafeWidth = values.optInt("caption_width_percent", 55);
                int oldScreenWidth = values.optInt("caption_width", 100);
                if (oldSafeWidth != 55 || oldScreenWidth != 100) {
                    values.put("caption_width_native_percent", CaptionViewportPolicy.migrateSafeWidth(
                            oldSafeWidth != 55 ? oldSafeWidth : oldScreenWidth));
                }
            }
            copyProfileValue(values, "caption_scale", "bilingual_caption_scale");
            copyProfileValue(values, "caption_width_native_percent", "bilingual_caption_width");
            copyProfileValue(values, "caption_position", "bilingual_caption_position");
            return values.toString();
        } catch (JSONException ex) {
            Logger.printInfo(() -> "Could not migrate caption appearance import", ex);
            // Let the normal import path handle an invalid backup.
            return settings;
        }
    }

    private static void copyProfileValue(JSONObject values, String single, String bilingual) throws JSONException {
        if (values.has(single) && !values.has(bilingual)) values.put(bilingual, values.get(single));
    }

}
