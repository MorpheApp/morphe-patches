/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.romanizers.LocalDictionary;
import app.morphe.extension.music.patches.lyrics.romanizers.RomanizationDictionary;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/** Owns the Local romanization provider's dictionary downloads and status toasts. The Rime word
 * tables are not one of these: they are the Rime Wordlist provider's own download, and that provider
 * fetches what it needs rather than being chosen here. */
@SuppressWarnings("unused")
public final class LyricsLocalRomanizationDownloads {

    /** Receives progress text while a dialog is open; a closed dialog sees no further updates. */
    public interface ProgressSink {
        void onHint(CharSequence hint);
    }

    private static final Map<LocalDictionary, Progress> progress = new EnumMap<>(LocalDictionary.class);

    static {
        resetProgress();
    }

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

    private static void resetProgress() {
        for (LocalDictionary dictionary : LocalDictionary.values()) {
            progress.put(dictionary, new Progress());
        }
    }

    /**
     * The dialog is the only place a dictionary is chosen, so nothing is inferred from the
     * romanization language.
     */
    public static Set<LocalDictionary> chosen() {
        return LocalDictionary.parse(Settings.LYRICS_LOCAL_DICTIONARIES.get());
    }

    /** A copy that never chose gets an empty checklist rather than one inferred for it. */
    public static boolean hasChoice() {
        return !Settings.LYRICS_LOCAL_DICTIONARIES.get().isBlank();
    }

    /** Stores the choice, deletes what was turned off, and keeps word tables with their readers. */
    static void saveChoice(Set<LocalDictionary> choice) {
        Set<LocalDictionary> dictionaries = LocalDictionary.withRequired(choice);
        for (LocalDictionary dictionary : chosen()) {
            if (!dictionaries.contains(dictionary)) {
                dictionary.delete();
            }
        }

        final boolean kuromoji = dictionaries.contains(LocalDictionary.KUROMOJI);
        final boolean sudachi = dictionaries.contains(LocalDictionary.SUDACHI);
        if (kuromoji && !sudachi) {
            Settings.LYRICS_JAPANESE_DICT_ENGINE.save("kuromoji");
        } else if (sudachi && !kuromoji) {
            Settings.LYRICS_JAPANESE_DICT_ENGINE.save("sudachi");
        }
        Settings.LYRICS_LOCAL_DICTIONARIES.save(LocalDictionary.serialize(dictionaries));
    }

    /** Starts only the providers the choice needs. */
    public static synchronized void ensure() {
        Set<LocalDictionary> picked = chosen();
        if (picked.isEmpty()) {
            return;
        }
        if (!started) {
            if (allReady(picked)) {
                return;
            }
            started = true;
            if (!startAnnounced) {
                startAnnounced = true;
                Utils.runOnMainThread(() -> Utils.showToastShort(
                        str("morphe_music_lyrics_local_romanization_download_started")));
            }
            progress.forEach((dictionary, slot) -> {
                if (!picked.contains(dictionary)) slot.done = true;
            });
        }
        // If already started, this attaches again in case runtime setup replaced the settings listeners.
        for (LocalDictionary dictionary : picked) {
            dictionary.ensure(listener(dictionary));
        }
    }

    private static boolean allReady(Set<LocalDictionary> dictionaries) {
        for (LocalDictionary dictionary : dictionaries) {
            if (!dictionary.isReady()) {
                return false;
            }
        }
        return true;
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
        resetProgress();
    }

    /** Whether every provider the choice needs is ready. */
    public static boolean isReady() {
        return allReady(chosen());
    }

    /** Whether a fetch the user asked for is running and not finished yet. */
    public static synchronized boolean isDownloading() {
        return started && !isReady();
    }

    /** Text a dialog shows while a download runs; null once everything is ready. */
    @Nullable
    public static CharSequence progressHint() {
        Progress slot = busy();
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
        for (Progress p : progress.values()) {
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

    private static RomanizationDictionary.Listener listener(LocalDictionary dictionary) {
        Progress slot = progress.get(dictionary);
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
        ProgressSink target = sink;
        if (target == null) {
            return;
        }
        CharSequence text = progressHint();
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
        for (Progress slot : progress.values()) {
            if (!slot.done) return;
        }
        announced = true;
        int count = 0;
        for (Progress slot : progress.values()) count += slot.entries;
        final int total = count;
        Utils.runOnMainThread(() -> Utils.showToastShort(
                str("morphe_music_lyrics_local_romanization_dict_ready", total)));
    }
}
