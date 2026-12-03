/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.normalizeLanguageCode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.CaptionTrackInterface;

final class CaptionLanguageMenu {
    private static final int RECENT_LIMIT = 5;
    private static final Pattern LANGUAGE_TAG = Pattern.compile("[a-z]{2,8}(-[a-z0-9]{2,8})*");

    private CaptionLanguageMenu() {}

    static String remember(String previous, String selected) {
        String language = menuLanguage(selected);
        if (language.isEmpty()) return previous;

        Set<String> recent = new LinkedHashSet<>();
        recent.add(language);
        addRecent(recent, previous, RECENT_LIMIT);
        return String.join(",", recent);
    }

    static List<CaptionTrackInterface> prioritize(List<CaptionTrackInterface> tracks,
            List<String> favorites, String recent) {
        Set<String> priorities = new LinkedHashSet<>();
        for (String favorite : favorites) {
            String language = menuLanguage(favorite);
            if (!language.isEmpty()) priorities.add(language);
        }
        addRecent(priorities, recent, priorities.size() + RECENT_LIMIT);
        if (priorities.isEmpty() || tracks.size() < 2) return tracks;

        List<CaptionTrackInterface> result = new ArrayList<>(tracks.size());
        boolean[] promoted = new boolean[tracks.size()];
        for (String priority : priorities) {
            int best = -1;
            int bestRank = 1;
            for (int i = 0; i < tracks.size(); i++) {
                CaptionTrackInterface track = tracks.get(i);
                if (track == null) continue;
                int rank = CaptionLanguage.matchRank(track.patch_getLanguageCode(), priority);
                if (rank > bestRank) {
                    best = i;
                    bestRank = rank;
                }
            }
            if (best >= 0 && !promoted[best]) {
                promoted[best] = true;
                result.add(tracks.get(best));
            }
        }
        if (result.isEmpty()) return tracks;
        for (int i = 0; i < tracks.size(); i++) {
            if (!promoted[i]) result.add(tracks.get(i));
        }
        return result;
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
        return language.length() <= 64 && !"off".equals(language) && !"default".equals(language)
                && !"und".equals(language) && LANGUAGE_TAG.matcher(language).matches() ? language : "";
    }
}
