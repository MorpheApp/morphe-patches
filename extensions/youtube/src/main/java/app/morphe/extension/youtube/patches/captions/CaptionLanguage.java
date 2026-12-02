/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.getLanguageKey;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.normalizeLanguageCode;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.youtube.settings.Settings;

/**
 * Caption languages the user chose, in the order of preference.
 */
public final class CaptionLanguage {
    public static final int ORDER_LIMIT = 3;
    private static final String OFF = "off";

    private CaptionLanguage() {
    }

    /**
     * @return Languages for the automatic caption track selection, in the order of preference.
     */
    public static List<String> preferredOrder() {
        return parseOrder(Settings.CAPTION_LANGUAGE_ORDER.get());
    }

    /**
     * @return Languages shown first in the Auto-translate menu.
     */
    public static List<String> favorites() {
        return parseOrder(Settings.CAPTION_FAVORITES.get());
    }

    static List<String> parseOrder(String stored) {
        List<String> order = new ArrayList<>(ORDER_LIMIT);
        for (String value : stored.split(",")) {
            String tag = normalizeLanguageCode(value);
            if (!tag.isEmpty() && !OFF.equals(tag) && !order.contains(tag)) {
                order.add(tag);
                if (order.size() == ORDER_LIMIT) break;
            }
        }
        return order;
    }

    /**
     * @return First language of the order, or "off" if no language is chosen.
     */
    static String primaryPreference() {
        List<String> order = preferredOrder();
        return order.isEmpty() ? OFF : order.get(0);
    }

    static boolean isAppLanguage(String preference) {
        return "default".equalsIgnoreCase(preference);
    }

    /**
     * @return Language codes of the order, with the app language replaced by its language code.
     */
    static List<String> orderedTargets(Locale appLocale, List<String> order) {
        List<String> targets = new ArrayList<>(ORDER_LIMIT);
        for (String preference : order) {
            if (OFF.equalsIgnoreCase(preference)) continue;
            String tag = isAppLanguage(preference) ? appLocale.toLanguageTag() : preference;
            String target = normalizeLanguageCode(tag);
            if (!target.isEmpty() && !"und".equals(target) && !targets.contains(target)) targets.add(target);
        }
        return targets;
    }

    /**
     * @return How well a language matches the target language, from 0 (no match) to 4 (same language).
     *         Exact tags outrank compatible equivalents, generic tags, and other regional variants.
     */
    static int matchRank(@Nullable String candidate, String target) {
        String first = normalizeLanguageCode(candidate);
        String second = normalizeLanguageCode(target);
        if (first.isEmpty() || second.isEmpty()) return 0;
        if (first.equals(second)) return 4;

        int firstBaseEnd = first.indexOf('-');
        int secondBaseEnd = second.indexOf('-');
        if (firstBaseEnd < 0) firstBaseEnd = first.length();
        if (secondBaseEnd < 0) secondBaseEnd = second.length();
        if (firstBaseEnd != secondBaseEnd || !first.regionMatches(0, second, 0, firstBaseEnd)) return 0;

        Locale candidateLocale = Locale.forLanguageTag(first);
        Locale targetLocale = Locale.forLanguageTag(second);
        String base = candidateLocale.getLanguage();
        if (base.isEmpty()) return 0;

        String candidateScript = candidateLocale.getScript();
        String targetScript = targetLocale.getScript();
        if (!candidateScript.isEmpty() && !targetScript.isEmpty() && !candidateScript.equals(targetScript)) return 0;

        if ("zh".equals(base) || "pt".equals(base)) {
            String candidateKey = getLanguageKey(first);
            String targetKey = getLanguageKey(second);
            if (candidateKey.equals(targetKey)) return 3;
            if ("pt".equals(base)) {
                // Retain a bare pt fallback, but never substitute an explicit opposing region.
                if (!first.equals(base) && !second.equals(base)) return 0;
            } else if (!base.equals(candidateKey) && !base.equals(targetKey)) return 0;
        }
        if (!candidateScript.isEmpty() && candidateScript.equals(targetScript)) return 3;
        return first.equals(base) || second.equals(base) ? 2 : 1;
    }
}
