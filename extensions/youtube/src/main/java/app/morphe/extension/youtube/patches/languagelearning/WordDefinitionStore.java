/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import org.json.JSONArray;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * What words were found to mean, kept between sittings.
 *
 * <p>Every service that will translate a word for nothing counts how often it is asked, and a
 * learner asks about the same words over and over: the word tapped today is one met again next
 * week, in another video, after the app has been closed and opened. Holding the answer only in
 * memory meant paying for it again every time, which is what runs a free service's allowance out.
 *
 * <p>Answers are kept per language being translated into, since that is what makes one answer
 * different from another, and the least recently read are dropped once there are too many.
 */
final class WordDefinitionStore {

    /**
     * How many words are kept for one language. A word takes a couple of hundred bytes, so this
     * is a file of about a megabyte at worst, holding far more words than a learner will meet.
     */
    private static final int MOST_WORDS = 5_000;

    /**
     * Wait before writing, so that reading through a subtitle line is one write and not ten.
     */
    private static final long SAVE_DELAY_SECONDS = 10;

    private static final Map<String, WordDefinitionStore> stores = new LinkedHashMap<>();

    private static final ScheduledExecutorService saver =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "morphe-word-definitions");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * @return The store for words translated into {@code language}, loading it when first asked.
     */
    static synchronized WordDefinitionStore of(String language) {
        WordDefinitionStore store = stores.get(language);
        if (store == null) {
            store = new WordDefinitionStore(language);
            stores.put(language, store);
        }
        return store;
    }

    private final String language;

    /**
     * Kept in the order they were last read, so that dropping the first is dropping the one
     * longest out of use.
     */
    private final LinkedHashMap<String, WordDefinition> definitions =
            new LinkedHashMap<>(16, 0.75f, true);

    private volatile boolean dirty;
    private volatile boolean saveScheduled;

    private WordDefinitionStore(String language) {
        this.language = language;
        load();
    }

    @Nullable
    synchronized WordDefinition get(String word) {
        return definitions.get(key(word));
    }

    synchronized void put(WordDefinition definition) {
        definitions.put(key(definition.word), definition);

        Iterator<String> oldest = definitions.keySet().iterator();
        while (definitions.size() > MOST_WORDS && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }

        markDirty();
    }

    private void markDirty() {
        dirty = true;

        if (!saveScheduled) {
            saveScheduled = true;
            saver.schedule(() -> {
                saveScheduled = false;
                save();
            }, SAVE_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void save() {
        if (!dirty) {
            return;
        }
        dirty = false;

        try {
            List<WordDefinition> writing;
            synchronized (this) {
                writing = new ArrayList<>(definitions.values());
            }

            JSONArray array = new JSONArray();
            for (WordDefinition definition : writing) {
                array.put(definition.toJson());
            }

            File file = file();
            //noinspection ResultOfMethodCallIgnored
            file.getParentFile().mkdirs();
            Files.write(file.toPath(), array.toString().getBytes(StandardCharsets.UTF_8));

            Logger.printDebug(() -> "Saved " + writing.size() + " " + language + " word definitions");
        } catch (Exception ex) {
            dirty = true;
            Logger.printException(() -> "Saving the " + language + " word definitions failed", ex);
        }
    }

    private void load() {
        try {
            File file = file();
            if (!file.exists()) {
                return;
            }

            JSONArray array = new JSONArray(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));

            for (int i = 0; i < array.length(); i++) {
                WordDefinition definition = WordDefinition.fromJson(array.getJSONObject(i));
                if (definition != null) {
                    definitions.put(key(definition.word), definition);
                }
            }

            Logger.printDebug(() -> "Loaded " + definitions.size() + " " + language
                    + " word definitions");
        } catch (Exception ex) {
            Logger.printException(() -> "Loading the " + language + " word definitions failed", ex);
        }
    }

    private File file() {
        return new File(new File(Utils.getContext().getFilesDir(), "languagelearning"),
                "definitions-" + language + ".json");
    }

    private static String key(String word) {
        return word.toLowerCase();
    }

}
