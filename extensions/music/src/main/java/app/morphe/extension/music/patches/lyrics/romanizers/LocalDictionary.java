/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The dictionaries of the Local romanization provider, in the order the settings store them.
 * Each is one download and one deletion unit.
 */
public enum LocalDictionary {
    KUROMOJI("kuromoji", "morphe_music_lyrics_local_romanization_dict_kuromoji",
            KuromojiDictStore::isReady, KuromojiDictStore::ensure, KuromojiDictStore::delete),
    SUDACHI("sudachi", "morphe_music_lyrics_local_romanization_dict_japanese",
            JapaneseDictionaryStore::isReady, JapaneseDictionaryStore::ensure, JapaneseDictionaryStore::delete),
    /** Writes two files, the character tables the Mandarin and the Cantonese word tables both build on. */
    UNIDICT("unidict", "morphe_music_lyrics_local_romanization_dict_unidict",
            UniDictionaryStore::isReady, UniDictionaryStore::ensure, UniDictionaryStore::delete),
    PINYIN("pinyin", "morphe_music_lyrics_local_romanization_dict_chinese",
            PinyinDictionaryStore::isComplete, PinyinDictionaryStore::ensure, PinyinDictionaryStore::delete),
    /** Writes the transliteration rules every script read by rule draws on. */
    CLDR("cldr", "morphe_music_lyrics_local_romanization_dict_cldr",
            CldrTransformsStore::isReady, CldrTransformsStore::ensure, CldrTransformsStore::delete),
    JIEBA("jieba", "morphe_music_lyrics_local_romanization_dict_jieba",
            WordListStore.JIEBA::isReady, WordListStore.JIEBA::ensure, WordListStore.JIEBA::delete),
    STOPWORDS_ISO("stopwords_iso", "morphe_music_lyrics_local_romanization_dict_stopwords_iso",
            StopwordsIsoStore::isReady, StopwordsIsoStore::ensure, StopwordsIsoStore::delete),
    PROPER_NOUNS("proper_nouns", "morphe_music_lyrics_local_romanization_dict_proper_nouns",
            ProperNounStore::isReady, ProperNounStore::ensure, ProperNounStore::delete),
    /** Thai word list for local Thai dictionary segmentation (PyThaiNLP words_th, CC0-1.0). */
    THAI("thai", "morphe_music_lyrics_local_romanization_dict_thai",
            () -> WordListStore.THAI_WORDS.isReady() && WordListStore.THAI_SYLLABLES.isReady(),
            LocalDictionary::ensureThai,
            () -> {
                WordListStore.THAI_WORDS.delete();
                WordListStore.THAI_SYLLABLES.delete();
            });

    /** A saved choice of none, told apart from never having chosen. */
    private static final String NONE = "none";

    private final String id;
    public final String titleKey;
    private final BooleanSupplier ready;
    private final Consumer<RomanizationDictionary.Listener> ensure;
    private final Runnable delete;

    LocalDictionary(String id, String titleKey, BooleanSupplier ready,
                    Consumer<RomanizationDictionary.Listener> ensure, Runnable delete) {
        this.id = id;
        this.titleKey = titleKey;
        this.ready = ready;
        this.ensure = ensure;
        this.delete = delete;
    }

    public boolean isReady() {
        return ready.getAsBoolean();
    }

    /** Fetches the dictionary if it is missing, and tells the listener once it is ready. */
    public void ensure(RomanizationDictionary.Listener listener) {
        ensure.accept(listener);
    }

    public void delete() {
        delete.run();
    }

    /** The Thai word list and the syllable list are one choice in settings, fetched in sequence. */
    private static void ensureThai(RomanizationDictionary.Listener listener) {
        WordListStore.THAI_WORDS.ensure(new RomanizationDictionary.Listener() {
            @Override
            public void onDownload(String fileName, int percent) {
                listener.onDownload(fileName, percent);
            }

            @Override
            public void onBuilding(int percent) {
                listener.onBuilding(percent);
            }

            @Override
            public void onReady(int entries) {
                // The word list is ready; fetch the syllable list before telling settings done.
                WordListStore.THAI_SYLLABLES.ensure(listener);
            }

            @Override
            public void onFailed() {
                listener.onFailed();
            }
        });
    }

    /** The saved choice. Blank, a choice of none and unknown ids are all no dictionary. */
    public static Set<LocalDictionary> parse(String saved) {
        Set<LocalDictionary> dictionaries = EnumSet.noneOf(LocalDictionary.class);
        for (String token : saved.split(",")) {
            String id = token.trim().toLowerCase(Locale.ROOT);
            // A dev build stored the languages this provider split covers. The Cantonese
            // word table became the Rime Wordlist provider, which fetches the character
            // tables it needs itself, so "yue" is no longer a choice here either.
            if (id.equals("ja")) {
                dictionaries.add(SUDACHI);
            } else if (id.equals("zh")) {
                dictionaries.add(UNIDICT);
                dictionaries.add(PINYIN);
            }
            for (LocalDictionary dictionary : values()) {
                if (dictionary.id.equals(id)) {
                    dictionaries.add(dictionary);
                }
            }
        }
        return dictionaries;
    }

    /** The text to save. Never blank, which is a copy that never chose. */
    public static String serialize(Set<LocalDictionary> dictionaries) {
        StringBuilder saved = new StringBuilder();
        for (LocalDictionary dictionary : values()) {
            if (dictionaries.contains(dictionary)) {
                if (saved.length() > 0) saved.append(',');
                saved.append(dictionary.id);
            }
        }
        return saved.length() == 0 ? NONE : saved.toString();
    }

    /** The choice with the dictionaries it reads: Jieba builds on Pinyin, and Pinyin on UniDict. */
    public static Set<LocalDictionary> withRequired(Set<LocalDictionary> dictionaries) {
        Set<LocalDictionary> all = EnumSet.noneOf(LocalDictionary.class);
        all.addAll(dictionaries);
        if (all.contains(JIEBA)) {
            all.add(PINYIN);
        }
        if (all.contains(PINYIN)) {
            all.add(UNIDICT);
        }
        return all;
    }
}
