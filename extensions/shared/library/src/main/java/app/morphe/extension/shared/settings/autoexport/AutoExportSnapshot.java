/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/6315
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.autoexport;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Helpers for the settings file that the auto-export feature writes.
 * <p>
 * The file holds the same JSON that the settings importer reads, so the text exported by
 * {@code Setting.exportToJson} is wrapped in braces before it is written.
 */
public final class AutoExportSnapshot {

    private AutoExportSnapshot() {}

    /**
     * Wraps the text exported by {@code Setting.exportToJson} in JSON braces.
     *
     * @param exportText The exported settings, without the outer braces.
     * @return The exported settings as a JSON object.
     */
    public static String toJson(@Nullable String exportText) {
        if (exportText == null) {
            return "{}";
        }

        String text = exportText.trim();
        if (text.isEmpty()) {
            return "{}";
        }
        if (text.startsWith("{")) {
            return text;
        }
        if (text.endsWith(",")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        return "{" + text + "}";
    }

    /**
     * @param appName The name of the app, for example {@code YouTube Music}.
     * @return The name of the file the settings are written to.
     */
    public static String settingsFileName(String appName) {
        return "morphe_" + toSlug(appName) + "_settings.json";
    }

    /**
     * @param appName The name of the app, for example {@code YouTube Music}.
     * @return The name of the file the previous settings are kept in.
     */
    public static String backupFileName(String appName) {
        return settingsFileName(appName) + ".bak";
    }

    /**
     * @param text The content of a settings file.
     * @param knownKey Returns if a key of the file is a setting of this app.
     * @return If the file can be imported without losing settings.
     *         <p>
     *         A file that is empty, not JSON, or holds no known setting is not importable,
     *         because importing it resets every setting it does not hold to its default.
     */
    public static boolean isImportable(@Nullable String text, Predicate<String> knownKey) {
        if (text == null) {
            return false;
        }

        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return false;
        }

        JSONObject json;
        try {
            if (trimmed.startsWith("{")) {
                json = new JSONObject(trimmed);
            } else {
                if (trimmed.endsWith(",")) {
                    trimmed = trimmed.substring(0, trimmed.length() - 1);
                }
                json = new JSONObject("{" + trimmed + "}");
            }
        } catch (JSONException ex) {
            return false;
        }

        if (json.length() == 0) {
            return false;
        }

        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            if (knownKey.test(keys.next())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param first  The content of the settings file.
     * @param second The settings that should be in the file.
     * @return If the file already holds the given settings.
     */
    public static boolean isSameContent(@Nullable String first, @Nullable String second) {
        if (first == null || second == null) {
            return false;
        }
        return first.trim().equals(second.trim());
    }

    private static String toSlug(String appName) {
        StringBuilder slug = new StringBuilder();
        boolean separatorAdded = false;
        for (char character : appName.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(character)) {
                slug.append(character);
                separatorAdded = false;
            } else if (!separatorAdded) {
                slug.append('_');
                separatorAdded = true;
            }
        }
        return slug.toString();
    }
}
