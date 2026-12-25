/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.StreamUtils;

/** Downloadable per-language stopword table from stopwords-iso (MIT). */
public final class StopwordsIsoStore {

    private static final String FILE = "stopwords-iso.json";
    private static final String NAME = "Stopwords ISO";
    private static final String URL =
            "https://raw.githubusercontent.com/stopwords-iso/stopwords-iso/"
                    + "6e8e9a2d1c019ad2a885bcbe157628dea624dfb6/" + FILE;

    private static volatile Map<String, Set<String>> parsed;

    private StopwordsIsoStore() {
    }

    @Nullable
    public static File file() {
        return RomanizationDictionary.wordDictionaryFile(FILE);
    }

    public static boolean isReady() {
        File f = file();
        return f != null && f.exists() && parsed() != null;
    }

    public static void ensure(RomanizationDictionary.Listener listener) {
        if (isReady()) {
            listener.onDownload(NAME, 100);
            listener.onReady(size());
            return;
        }
        RomanizationDictionary.ensureWordDictionary(URL, FILE, NAME, listener, target -> {
            Map<String, Set<String>> map = read(target);
            parsed = map;
            return size(map);
        });
    }

    public static void delete() {
        parsed = null;
        RomanizationDictionary.deleteWordDictionary(FILE);
    }

    public static Set<String> forLanguage(@Nullable String language) {
        Map<String, Set<String>> map = parsed();
        if (map == null || language == null || language.trim().isEmpty()) {
            return Collections.emptySet();
        }
        String code = language.toLowerCase(Locale.ROOT).split("-", 2)[0];
        Set<String> words = map.get(code);
        return words == null ? Collections.emptySet() : words;
    }

    public static Set<String> languages() {
        Map<String, Set<String>> map = parsed();
        return map == null ? Collections.emptySet() : map.keySet();
    }

    public static int size() {
        return size(parsed());
    }

    private static int size(@Nullable Map<String, Set<String>> map) {
        if (map == null) {
            return 0;
        }
        int n = 0;
        for (Set<String> set : map.values()) {
            n += set.size();
        }
        return n;
    }

    @Nullable
    private static Map<String, Set<String>> parsed() {
        Map<String, Set<String>> local = parsed;
        if (local != null) {
            return local;
        }
        File f = file();
        if (f == null || !f.exists()) {
            return null;
        }
        try {
            local = read(f);
            parsed = local;
            return local;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not parse stopwords-iso", ex);
            return null;
        }
    }

    private static Map<String, Set<String>> read(File file) throws Exception {
        String json = StreamUtils.readText(file);
        JSONObject root = new JSONObject(json);
        Map<String, Set<String>> out = new HashMap<>();
        Iterator<String> keys = root.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Set<String> words = new HashSet<>();
            for (int i = 0; i < root.getJSONArray(key).length(); i++) {
                String word = root.getJSONArray(key).getString(i)
                        .toLowerCase(Locale.ROOT).trim();
                if (!word.isEmpty()) {
                    words.add(word);
                }
            }
            out.put(key, Collections.unmodifiableSet(words));
        }
        return Collections.unmodifiableMap(out);
    }
}
