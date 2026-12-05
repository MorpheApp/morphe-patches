/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.getLanguageKey;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.normalizeLanguageCode;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.translationLanguage;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.youtube.settings.Settings;

public final class CaptionLanguage {
    public static final int ORDER_LIMIT = 3;
    private static final String LEGACY = "legacy";
    private static final String OFF = "off";
    private CaptionLanguage() {}

    public static List<String> preferredOrder() {
        String stored = Settings.CAPTION_LANGUAGE_ORDER.get();
        return LEGACY.equals(stored)
                ? legacyOrder(Settings.PREFERRED_CAPTION_LANGUAGE.get(), Settings.CAPTION_FALLBACK_LANGUAGE_1.get(),
                        Settings.CAPTION_FALLBACK_LANGUAGE_2.get())
                : parseOrder(stored);
    }

    static List<String> legacyOrder(String primary, String second, String third) {
        if (OFF.equalsIgnoreCase(primary)) return List.of();
        if (CaptionOriginalLanguage.isVideoLanguage(primary)) return List.of(primary);
        return compact(List.of(primary, second, third));
    }

    public static List<String> favorites() {
        String stored = Settings.CAPTION_FAVORITES.get();
        return LEGACY.equals(stored)
                ? compact(List.of(Settings.CAPTION_FAVORITE_LANGUAGE_1.get(),
                        Settings.CAPTION_FAVORITE_LANGUAGE_2.get(), Settings.CAPTION_FAVORITE_LANGUAGE_3.get()))
                : parseOrder(stored);
    }

    static List<String> parseOrder(String stored) {
        // Bound work on malformed imports as well as on the settings UI path.
        return stored.length() > 195 ? List.of() : compact(List.of(stored.split(",", ORDER_LIMIT + 1)));
    }

    private static List<String> compact(List<String> values) {
        List<String> order = new ArrayList<>(ORDER_LIMIT);
        for (String value : values) {
            String tag = normalizeLanguageCode(value);
            if (!tag.isEmpty() && tag.length() <= 64 && !OFF.equals(tag) && !order.contains(tag)) {
                if (order.size() == ORDER_LIMIT) break;
                order.add(tag);
            }
        }
        return order;
    }

    static String primaryPreference() {
        String stored = Settings.CAPTION_LANGUAGE_ORDER.get();
        if (LEGACY.equals(stored)) return Settings.PREFERRED_CAPTION_LANGUAGE.get();
        List<String> order = parseOrder(stored);
        return order.isEmpty() ? OFF : order.get(0);
    }

    static boolean wantsOriginalLanguage() {
        String stored = Settings.CAPTION_LANGUAGE_ORDER.get();
        if (LEGACY.equals(stored)) {
            return CaptionOriginalLanguage.isVideoLanguage(Settings.PREFERRED_CAPTION_LANGUAGE.get());
        }
        return stored.contains(CaptionOriginalLanguage.VIDEO_LANGUAGE)
                && parseOrder(stored).contains(CaptionOriginalLanguage.VIDEO_LANGUAGE);
    }

    static boolean isAppLanguage(String preference) {
        return "default".equalsIgnoreCase(preference);
    }

    static boolean hasSecondaryPreference(String preference) {
        return isAppLanguage(preference) || CaptionOriginalLanguage.isVideoLanguage(preference)
                || translationLanguage(preference) != null;
    }

    @Nullable
    static String secondaryTranslationTarget(String preference, Locale appLocale) {
        String target = isAppLanguage(preference) ? appLocale.toLanguageTag() : preference;
        String language = translationLanguage(target);
        return language == null ? null : getLanguageKey(language);
    }

    static List<String> orderedTargets(Locale appLocale, String preferred, String second, String third) {
        if (OFF.equalsIgnoreCase(preferred)) return List.of();
        return orderedTargets(appLocale, List.of(preferred, second, third));
    }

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

    /** Exact tags outrank compatible equivalents, generic tags, and other regional variants. */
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
