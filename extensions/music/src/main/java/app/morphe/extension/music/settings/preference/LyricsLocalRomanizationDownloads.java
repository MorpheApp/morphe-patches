/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import java.util.Locale;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.romanizers.CldrTransformsStore;
import app.morphe.extension.music.patches.lyrics.romanizers.JapaneseDictionaryStore;
import app.morphe.extension.music.patches.lyrics.romanizers.JiebaSegmentStore;
import app.morphe.extension.music.patches.lyrics.romanizers.KuromojiDictStore;
import app.morphe.extension.music.patches.lyrics.romanizers.PinyinDictionaryStore;
import app.morphe.extension.music.patches.lyrics.romanizers.ProperNounStore;
import app.morphe.extension.music.patches.lyrics.romanizers.StopwordsIsoStore;
import app.morphe.extension.music.patches.lyrics.romanizers.ThaiDictionaryStore;
import app.morphe.extension.music.patches.lyrics.romanizers.ThaiSyllableStore;
import app.morphe.extension.music.patches.lyrics.romanizers.RomanizationDictionary;
import app.morphe.extension.music.patches.lyrics.romanizers.UniDictionaryStore;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/** Owns the Local romanization provider's dictionary downloads and status toasts. The Rime word
 * tables are not one of these: they are the Rime Wordlist provider's own download, and that provider
 * fetches what it needs rather than being chosen here. */
@SuppressWarnings("unused")
public final class LyricsLocalRomanizationDownloads {

    /** The providers, in the order the settings store them. Each is one download and one
     * deletion unit; only {@link #UNIDICT} writes two files, the character tables the Mandarin
     * and the Cantonese word tables both build on, and {@link #CLDR} writes the transliteration
     * rules every script read by rule draws on. */
    public static final int SUDACHI = 0;
    public static final int UNIDICT = 1;
    public static final int PINYIN = 2;
    public static final int CLDR = 3;
    public static final int KUROMOJI = 4;
    public static final int JIEBA = 5;
    public static final int STOPWORDS_ISO = 6;
    public static final int PROPER_NOUNS = 7;
    /** Thai word list for local Thai dictionary segmentation (PyThaiNLP words_th, CC0-1.0). */
    public static final int THAI = 8;
    /** Receives progress text while a dialog is open; a closed dialog sees no further updates. */
    public interface ProgressSink {
        void onHint(CharSequence hint);
    }

    private static final Progress[] progress = {new Progress(), new Progress(), new Progress(),
            new Progress(), new Progress(), new Progress(), new Progress(), new Progress(), new Progress()};

    private static boolean started;
    private static boolean failed;
    private static boolean announced;
    private static boolean startAnnounced;

    private static volatile ProgressSink sink;

    private static final class Progress {
        int entries;
        boolean done;
        @Nullable
        String label;
        int percent;
        boolean building;
    }

    private LyricsLocalRomanizationDownloads() {
    }

    /** A saved choice of none, told apart from never having chosen. */
    private static final String NONE = "none";

    /**
     * The dialog is the only place a dictionary is chosen, so nothing is inferred from the
     * romanization language.
     */
    public static boolean[] chosen() {
        final String stored = Settings.LYRICS_LOCAL_DICTIONARIES.get();
        if (!stored.isBlank()) {
            final boolean[] picked = new boolean[9];
            for (String token : stored.split(",")) {
                switch (token.trim().toLowerCase(Locale.ROOT)) {
                    case "kuromoji" -> picked[KUROMOJI] = true;
                    case "sudachi" -> picked[SUDACHI] = true;
                    case "unidict" -> picked[UNIDICT] = true;
                    case "pinyin" -> picked[PINYIN] = true;
                    case "cldr" -> picked[CLDR] = true;
                    case "jieba" -> picked[JIEBA] = true;
                    case "stopwords_iso" -> picked[STOPWORDS_ISO] = true;
                    case "proper_nouns" -> picked[PROPER_NOUNS] = true;
                    case "thai" -> picked[THAI] = true;
                    // A dev build stored the languages this provider split covers. The Cantonese
                    // word table became the Rime Wordlist provider, which fetches the character
                    // tables it needs itself, so "yue" is no longer a choice here either.
                    case "ja" -> picked[SUDACHI] = true;
                    case "zh" -> {
                        picked[UNIDICT] = true;
                        picked[PINYIN] = true;
                    }
                    default -> {
                    }
                }
            }
            return picked;
        }
        return new boolean[9];
    }

    /** A copy that never chose gets an empty checklist rather than one inferred for it. */
    public static boolean hasChoice() {
        final String stored = Settings.LYRICS_LOCAL_DICTIONARIES.get();
        return !stored.isBlank();
    }

    /** Stores the choice, deletes what was turned off, and keeps word tables with their readers. */
    static void saveChoice(boolean kuromoji, boolean sudachi, boolean unidict,
                           boolean pinyin, boolean cldr, boolean jieba,
                           boolean stopwordsIso, boolean properNouns, boolean thai) {
        if (jieba) {
            pinyin = true;
        }
        if (pinyin) {
            unidict = true;
        }
        final boolean[] before = chosen();
        if (!kuromoji && before[KUROMOJI]) {
            KuromojiDictStore.delete();
        }
        if (!sudachi && before[SUDACHI]) {
            JapaneseDictionaryStore.delete();
        }
        if (!unidict && before[UNIDICT]) {
            UniDictionaryStore.delete();
        }
        if (!pinyin && before[PINYIN]) {
            PinyinDictionaryStore.delete();
        }
        if (!cldr && before[CLDR]) {
            CldrTransformsStore.delete();
        }
        if (!jieba && before[JIEBA]) {
            JiebaSegmentStore.delete();
        }
        if (!stopwordsIso && before[STOPWORDS_ISO]) {
            StopwordsIsoStore.delete();
        }
        if (!properNouns && before[PROPER_NOUNS]) {
            ProperNounStore.delete();
        }
        if (!thai && before[THAI]) {
            ThaiDictionaryStore.delete();
            ThaiSyllableStore.delete();
        }
        if (kuromoji && !sudachi) {
            Settings.LYRICS_JAPANESE_DICT_ENGINE.save("kuromoji");
        } else if (sudachi && !kuromoji) {
            Settings.LYRICS_JAPANESE_DICT_ENGINE.save("sudachi");
        }
        final StringBuilder value = new StringBuilder();
        if (kuromoji) {
            value.append("kuromoji");
        }
        if (sudachi) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("sudachi");
        }
        if (unidict) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("unidict");
        }
        if (pinyin) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("pinyin");
        }
        if (cldr) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("cldr");
        }
        if (jieba) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("jieba");
        }
        if (stopwordsIso) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("stopwords_iso");
        }
        if (properNouns) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("proper_nouns");
        }
        if (thai) {
            if (Utils.isNotEmpty(value)) value.append(',');
            value.append("thai");
        }
        // Kept distinct from blank, which is a copy that never chose.
        Settings.LYRICS_LOCAL_DICTIONARIES.save(Utils.isEmpty(value) ? NONE : value.toString());
    }

    /** Starts only the providers the choice needs. */
    public static synchronized void ensure() {
        final boolean[] picked = chosen();
        final boolean needsKuromoji = picked[KUROMOJI];
        final boolean needsSudachi = picked[SUDACHI];
        final boolean needsUniDict = picked[UNIDICT];
        final boolean needsPinyin = picked[PINYIN];
        final boolean needsCldr = picked[CLDR];
        final boolean needsJieba = picked[JIEBA];
        final boolean needsStopwordsIso = picked[STOPWORDS_ISO];
        final boolean needsProperNouns = picked[PROPER_NOUNS];
        final boolean needsThai = picked[THAI];

        if (!needsKuromoji && !needsSudachi && !needsUniDict && !needsPinyin && !needsCldr
                && !needsJieba && !needsStopwordsIso && !needsProperNouns && !needsThai) {
            return;
        }
        if (!started) {
            if ((!needsKuromoji || KuromojiDictStore.isReady())
                    && (!needsSudachi || JapaneseDictionaryStore.isReady())
                    && (!needsUniDict || UniDictionaryStore.isReady())
                    && (!needsPinyin || PinyinDictionaryStore.isComplete())
                    && (!needsCldr || CldrTransformsStore.isReady())
                    && (!needsJieba || JiebaSegmentStore.isReady())
                    && (!needsStopwordsIso || StopwordsIsoStore.isReady())
                    && (!needsProperNouns || ProperNounStore.isReady())
                    && (!needsThai || (ThaiDictionaryStore.isReady() && ThaiSyllableStore.isReady()))) {
                return;
            }
            start(needsKuromoji, needsSudachi, needsUniDict, needsPinyin, needsCldr, needsJieba,
                    needsStopwordsIso, needsProperNouns, needsThai);
            return;
        }
        // Reattach in case runtime setup replaced the settings listeners.
        if (needsKuromoji) {
            KuromojiDictStore.ensure(listener(KUROMOJI));
        }
        if (needsUniDict) {
            UniDictionaryStore.ensure(listener(UNIDICT));
        }
        if (needsPinyin) {
            PinyinDictionaryStore.ensure(listener(PINYIN));
        }
        if (needsSudachi) {
            JapaneseDictionaryStore.ensure(listener(SUDACHI));
        }
        if (needsJieba) {
            JiebaSegmentStore.ensure(listener(JIEBA));
        }
        if (needsCldr) {
            CldrTransformsStore.ensure(listener(CLDR));
        }
        if (needsStopwordsIso) StopwordsIsoStore.ensure(listener(STOPWORDS_ISO));
        if (needsProperNouns) ProperNounStore.ensure(listener(PROPER_NOUNS));
        if (needsThai) ensureThai(listener(THAI));
    }

    /**
     * Forgets an earlier run, so a download the user asked for again reports its outcome. Without
     * this the announcement latched by a failure would keep the retry silent.
     */
    public static synchronized void resetForUserDownload() {
        failed = false;
        announced = false;
        started = false;
        startAnnounced = false;
        progress[SUDACHI] = new Progress();
        progress[UNIDICT] = new Progress();
        progress[PINYIN] = new Progress();
        progress[CLDR] = new Progress();
        progress[KUROMOJI] = new Progress();
        progress[JIEBA] = new Progress();
        progress[STOPWORDS_ISO] = new Progress();
        progress[PROPER_NOUNS] = new Progress();
        progress[THAI] = new Progress();
    }

    /** Whether every provider the choice needs is ready. */
    public static boolean isReady() {
        final boolean[] picked = chosen();
        if (picked[KUROMOJI] && !KuromojiDictStore.isReady()) {
            return false;
        }
        if (picked[SUDACHI] && !JapaneseDictionaryStore.isReady()) {
            return false;
        }
        if (picked[UNIDICT] && !UniDictionaryStore.isReady()) {
            return false;
        }
        if (picked[PINYIN] && !PinyinDictionaryStore.isComplete()) {
            return false;
        }
        if (picked[JIEBA] && !JiebaSegmentStore.isReady()) {
            return false;
        }
        if (picked[STOPWORDS_ISO] && !StopwordsIsoStore.isReady()) return false;
        if (picked[THAI] && (!ThaiDictionaryStore.isReady() || !ThaiSyllableStore.isReady())) return false;
        return (!picked[CLDR] || CldrTransformsStore.isReady())
                && (!picked[PROPER_NOUNS] || ProperNounStore.isReady());
    }

    /** Whether a fetch the user asked for is running and not finished yet. */
    public static synchronized boolean isDownloading() {
        return started && !isReady();
    }

    /** Text a dialog shows while a download runs; null once everything is ready. */
    @Nullable
    public static CharSequence progressHint() {
        final Progress slot = busy();
        if (slot == null || slot.label == null) {
            return null;
        }
        return str(slot.building
                        ? "morphe_music_lyrics_local_romanization_dict_building"
                        : "morphe_music_lyrics_local_romanization_dict_downloading",
                slot.label, slot.percent);
    }

    @Nullable
    private static Progress busy() {
        for (Progress p : progress) {
            if (!p.done && p.label != null) {
                return p;
            }
        }
        return null;
    }

    public static void attach(@Nullable ProgressSink target) {
        sink = target;
    }

    public static void detach(@Nullable ProgressSink target) {
        if (sink == target) {
            sink = null;
        }
    }

    private static void start(boolean kuromoji, boolean sudachi, boolean unidict,
                              boolean pinyin, boolean cldr, boolean jieba,
                              boolean stopwordsIso, boolean properNouns, boolean thai) {
        started = true;
        if (!startAnnounced) {
            startAnnounced = true;
            Utils.runOnMainThread(() -> Utils.showToastShort(
                    str("morphe_music_lyrics_local_romanization_download_started")));
        }
        if (kuromoji) {
            KuromojiDictStore.ensure(listener(KUROMOJI));
        } else {
            progress[KUROMOJI].done = true;
        }
        if (unidict) {
            UniDictionaryStore.ensure(listener(UNIDICT));
        } else {
            progress[UNIDICT].done = true;
        }
        if (pinyin) {
            PinyinDictionaryStore.ensure(listener(PINYIN));
        } else {
            progress[PINYIN].done = true;
        }
        if (sudachi) {
            JapaneseDictionaryStore.ensure(listener(SUDACHI));
        } else {
            progress[SUDACHI].done = true;
        }
        if (cldr) {
            CldrTransformsStore.ensure(listener(CLDR));
        } else {
            progress[CLDR].done = true;
        }
        if (jieba) {
            JiebaSegmentStore.ensure(listener(JIEBA));
        } else {
            progress[JIEBA].done = true;
        }
        if (stopwordsIso) {
            StopwordsIsoStore.ensure(listener(STOPWORDS_ISO));
        } else {
            progress[STOPWORDS_ISO].done = true;
        }
        if (properNouns) {
            ProperNounStore.ensure(listener(PROPER_NOUNS));
        } else {
            progress[PROPER_NOUNS].done = true;
        }
        if (thai) {
            ensureThai(listener(THAI));
        } else {
            progress[THAI].done = true;
        }
    }

    /** The Thai word list and the syllable list are one choice in settings, fetched in sequence. */
    private static void ensureThai(RomanizationDictionary.Listener listener) {
        ThaiDictionaryStore.ensure(new RomanizationDictionary.Listener() {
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
                ThaiSyllableStore.ensure(listener);
            }

            @Override
            public void onFailed() {
                listener.onFailed();
            }
        });
    }

    private static RomanizationDictionary.Listener listener(int which) {
        final Progress slot = progress[which];
        return new RomanizationDictionary.Listener() {
            @Override
            public void onDownload(String fileName, int percent) {
                slot.label = fileName;
                slot.percent = percent;
                slot.building = false;
                hint();
            }

            @Override
            public void onBuilding(int percent) {
                slot.percent = percent;
                slot.building = true;
                hint();
            }

            @Override
            public void onReady(int entries) {
                slot.entries = entries;
                slot.done = true;
                hint();
                announce();
            }

            @Override
            public void onFailed() {
                failed = true;
                announce();
            }
        };
    }

    /** Only a dialog that is still open is told about progress; a closed one gets the toast. */
    private static void hint() {
        final ProgressSink target = sink;
        if (target == null) {
            return;
        }
        final CharSequence text = progressHint();
        if (text != null) {
            Utils.runOnMainThread(() -> target.onHint(text));
        }
    }

    private static synchronized void announce() {
        if (announced) {
            return;
        }
        if (failed) {
            announced = true;
            Utils.runOnMainThread(() -> Utils.showToastShort(
                    str("morphe_music_lyrics_local_romanization_dict_failed")));
            return;
        }
        for (Progress slot : progress) {
            if (!slot.done) return;
        }
        announced = true;
        int count = 0;
        for (Progress slot : progress) count += slot.entries;
        final int total = count;
        Utils.runOnMainThread(() -> Utils.showToastShort(
                str("morphe_music_lyrics_local_romanization_dict_ready", total)));
    }
}
