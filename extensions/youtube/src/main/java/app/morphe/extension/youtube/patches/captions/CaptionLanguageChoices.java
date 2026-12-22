/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionLanguage.normalizeLanguageCode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.youtube.settings.Settings;

public final class CaptionLanguageChoices {
    private static final int RECENT_LIMIT = 5;

    private CaptionLanguageChoices() {}

    public static List<String> preferredOrder() {
        return CaptionLanguage.parseOrder(Settings.CAPTION_LANGUAGE_ORDER.get());
    }

    public static List<String> favorites() {
        return CaptionLanguage.parseOrder(Settings.CAPTION_FAVORITES.get());
    }

    /** A settings import can change the switch without replacing the device-local list. */
    public static void clearDisabledHistory() {
        if (!Settings.CAPTION_SHOW_RECENT_LANGUAGES.get()) Settings.CAPTION_RECENT_LANGUAGES.resetToDefault();
    }

    static String primaryPreference() {
        List<String> order = preferredOrder();
        return order.isEmpty() ? "off" : order.get(0);
    }

    static boolean wantsOriginalLanguage() {
        String stored = Settings.CAPTION_LANGUAGE_ORDER.get();
        return stored.length() <= CaptionLanguage.MAX_ORDER_LENGTH
                && stored.toLowerCase(Locale.ROOT).contains(CaptionLanguage.VIDEO_LANGUAGE)
                && CaptionLanguage.parseOrder(stored).contains(CaptionLanguage.VIDEO_LANGUAGE);
    }

    static String remember(String previous, String selected) {
        String language = menuLanguage(selected);
        if (language.isEmpty()) return previous;

        Set<String> recent = new LinkedHashSet<>();
        recent.add(language);
        addRecent(recent, previous, RECENT_LIMIT);
        return String.join(",", recent);
    }

    static Set<String> menuPriorities(List<String> favorites, String recent) {
        Set<String> priorities = new LinkedHashSet<>();
        for (String favorite : favorites) {
            String language = menuLanguage(favorite);
            if (!language.isEmpty()) priorities.add(language);
        }
        addRecent(priorities, recent, priorities.size() + RECENT_LIMIT);
        return priorities;
    }

    private static void addRecent(Set<String> languages, String recent, int limit) {
        for (String value : recent.split(",", RECENT_LIMIT + 1)) {
            if (languages.size() >= limit) break;
            String language = menuLanguage(value);
            if (!language.isEmpty()) languages.add(language);
        }
    }

    private static String menuLanguage(String value) {
        String language = normalizeLanguageCode(value);
        return language.length() <= CaptionLanguage.MAX_TAG_LENGTH && !"off".equals(language)
                && !"default".equals(language) && !"und".equals(language) && CaptionLanguage.isLanguageCode(language)
                ? language : "";
    }
}
