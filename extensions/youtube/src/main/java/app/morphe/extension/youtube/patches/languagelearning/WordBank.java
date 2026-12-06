/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * What the viewer has met, is learning, and knows, in one language.
 *
 * <p>Two very different things are kept. Every word ever met is remembered only as a hash and a
 * count of how often it has turned up, because the only question ever asked of that set is how
 * well met a word is, and a hash answers it in nine bytes instead of the word itself. The words
 * being learned are kept whole, with their translation and how often they have turned up, because
 * they are read back and shown.
 */
public final class WordBank {

    /**
     * How a word is treated when it appears in a subtitle.
     */
    public enum State {
        /**
         * Never met before this moment.
         */
        NEW,
        /**
         * Met before, but not being learned.
         */
        SEEN,
        /**
         * Added to the words being learned.
         */
        LEARNING,
        /**
         * Marked as already known.
         */
        KNOWN
    }

    /**
     * A word being learned or already known.
     */
    public static final class Entry {
        public final String word;
        @Nullable
        public String translation;

        /**
         * The line the word or phrase was taken out of, or null when none was kept.
         *
         * <p>A phrase means what it means because of the sentence around it, and a word taken out
         * of one is a word without the case, the preposition or the register that made it worth
         * writing down. The sentence is what a flashcard needs to be answerable months later.
         */
        @Nullable
        public String example;

        public State state;

        /**
         * How often the word has turned up in subtitles, which is what makes one word worth
         * studying before another.
         */
        public int count;

        Entry(String word, @Nullable String translation, State state, int count) {
            this(word, translation, null, state, count);
        }

        Entry(String word, @Nullable String translation, @Nullable String example, State state,
              int count) {
            this.word = word;
            this.translation = translation;
            this.example = example;
            this.state = state;
            this.count = count;
        }

        /**
         * @return Whether this entry is more than one word, which is what makes it a phrase: it
         * is matched in a line as a whole, and is never counted as met or filed under a
         * dictionary form.
         */
        public boolean isPhrase() {
            return word.trim().indexOf(' ') >= 0;
        }
    }

    /**
     * Wait before writing, so that a burst of words from one subtitle becomes one write.
     */
    private static final long SAVE_DELAY_SECONDS = 5;

    /**
     * Counts are kept in one byte, and a word met more often than this is met often enough for any
     * threshold the viewer can ask for.
     */
    private static final int SEEN_COUNT_CEILING = 255;

    /**
     * How a file of counted hashes begins, so that one written before counts were kept is not read
     * as though its first word were a count.
     */
    private static final byte[] SEEN_MAGIC = {'M', 'S', 'E', 'N'};

    /**
     * @return How often a word has to turn up before it stops being new.
     */
    private static int seenThreshold() {
        return Math.max(1, Settings.LANGUAGE_LEARNING_SEEN_AFTER.get());
    }

    private static final Map<String, WordBank> banks = new ConcurrentHashMap<>();

    private static final ScheduledExecutorService saver =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "morphe-word-bank");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * @return The bank for a language, loading it the first time it is asked for.
     */
    public static WordBank of(String language) {
        return banks.computeIfAbsent(LanguageLearningToolkit.baseLanguage(language), WordBank::new);
    }

    /**
     * @return The languages a bank has been kept for.
     */
    public static Set<String> languages() {
        return new LinkedHashSet<>(banks.keySet());
    }

    private final String language;

    /**
     * Hashes of every word met, sorted, as they were last written.
     */
    private long[] seen = new long[0];

    /**
     * How often each of those words has turned up, in the same order, counted no further than
     * {@link #SEEN_COUNT_CEILING} because nothing is asked of a count past the threshold.
     */
    private byte[] seenCounts = new byte[0];

    /**
     * Meetings since loading, held apart so that the sorted array is only rebuilt on a write.
     */
    private final Map<Long, Integer> seenSinceLoad = new ConcurrentHashMap<>();

    /**
     * Whether the file of hashes has to be written even though nothing new has been met, which is
     * what carrying a bank written before counts were kept over to the new file takes.
     */
    private volatile boolean seenNeedsWrite;

    /**
     * Hashes of the words already asked about that turned out to be their own dictionary form,
     * sorted, as they were last written.
     */
    private long[] looked = new long[0];

    /**
     * The same, asked about since loading.
     */
    private final Set<Long> lookedSinceLoad = ConcurrentHashMap.newKeySet();

    /**
     * Words being learned or known, keyed by the word folded to lower case.
     */
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * Which written form belongs to which dictionary form, learned as words are looked up.
     *
     * <p>Looking a form up costs a request, so it is never done while subtitles are being drawn.
     * What is remembered here is enough to recognise a form met again later.
     */
    private final Map<String, String> forms = new ConcurrentHashMap<>();

    private volatile boolean dirty;
    private volatile boolean saveScheduled;

    private WordBank(String language) {
        this.language = language;
        load();
    }

    /**
     * @return The key a word is filed under, which is its dictionary form when that is known.
     */
    private String resolve(String word) {
        String key = key(word);
        String lemma = forms.get(key);
        return lemma == null ? key : lemma;
    }

    /**
     * Records that a written form belongs to a dictionary form, so that meeting the form again
     * finds the word it belongs to.
     */
    public void addForm(String form, String lemma) {
        String key = key(form);
        String lemmaKey = key(lemma);

        if (key.equals(lemmaKey)) {
            // Its own dictionary form, which is remembered as an answer rather than as a form.
            markLooked(form);
            return;
        }

        // A mapping the viewer's own choice established is not replaced by one a lemma lookup
        // guessed at afterwards. The word was filed under the dictionary form the card offered,
        // and pointing its written form at some other dictionary form leaves that entry with
        // nothing that finds it again - which on screen is a word marked as being learned going
        // back to new on the next line. The lookup runs in the background and answers whenever it
        // answers, so without this it is a race, and which colour the word ends up is decided by
        // whether the answer arrived before the tap or after it.
        String established = forms.get(key);
        if (established != null && !established.equals(lemmaKey)
                && entries.containsKey(established)) {
            return;
        }

        if (!lemmaKey.equals(forms.put(key, lemmaKey))) {
            markDirty();
        }
    }

    /**
     * Records that a word has been looked up and is its own dictionary form, so that it is not
     * looked up again in this session or any later one.
     *
     * <p>Kept as a hash rather than beside the forms, because most words turn out to be their own
     * dictionary form and a list of all of them would soon be longer than everything else here
     * put together, for the sake of one bit of information about each.
     */
    public void markLooked(String word) {
        if (lookedSinceLoad.add(hash(key(word)))) {
            markDirty();
        }
    }

    /**
     * @return Whether the dictionary form of {@code word} is already known, one way or the other.
     */
    public boolean wasLooked(String word) {
        final long hash = hash(key(word));
        return forms.containsKey(key(word))
                || Arrays.binarySearch(looked, hash) >= 0
                || lookedSinceLoad.contains(hash);
    }

    /**
     * @return What the bank holds for a word, found by its dictionary form or, failing that, by
     * the way it is written.
     *
     * <p>Both, because the two can disagree. A word is filed under its dictionary form and found
     * again through the form-to-dictionary-form map, and that map is filled in by a lookup that
     * answers when it answers; a bank written before the word was ever looked up holds the word
     * itself. Asking only one of the two is what makes a word's colour depend on which of those
     * happened first.
     */
    @Nullable
    private Entry entryFor(String word) {
        Entry entry = entries.get(resolve(word));
        return entry != null ? entry : entries.get(key(word));
    }

    /**
     * @return How {@code word} should be treated, without changing anything.
     */
    public State stateOf(String word) {
        Entry entry = entryFor(word);
        if (entry != null) {
            return entry.state;
        }

        return timesMet(hash(resolve(word))) >= seenThreshold()
                ? State.SEEN
                : State.NEW;
    }

    /**
     * Records that {@code word} has been met, and counts the meeting when it is being learned.
     */
    public void record(String word) {
        Entry entry = entryFor(word);
        if (entry != null) {
            entry.count++;
            markDirty();
            return;
        }

        final long hash = hash(resolve(word));
        // Once a word is met often enough to count as seen, counting it again would change
        // nothing on screen and would only make another write of the whole file.
        if (timesMet(hash) >= seenThreshold()) {
            return;
        }

        seenSinceLoad.merge(hash, 1, Integer::sum);
        markDirty();
    }

    /**
     * @return How often the word behind {@code hash} has turned up, counting what has been met
     * since loading along with what was written.
     */
    private int timesMet(long hash) {
        int met = 0;

        final int index = Arrays.binarySearch(seen, hash);
        if (index >= 0 && index < seenCounts.length) {
            met = seenCounts[index] & 0xFF;
        }

        Integer since = seenSinceLoad.get(hash);
        return since == null ? met : met + since;
    }

    /**
     * Adds a word to the bank, or moves one already there to a new state.
     */
    public void put(String word, @Nullable String translation, State state) {
        put(word, translation, null, state);
    }

    /**
     * As above, keeping the line the word or phrase was taken out of.
     */
    public void put(String word, @Nullable String translation, @Nullable String example,
                    State state) {
        // The key the reads use, so that a word filed here is a word found again.
        String key = resolve(word);
        Entry existing = entries.get(key);

        if (existing == null) {
            entries.put(key, new Entry(word, translation, example, state, 1));
        } else {
            existing.state = state;
            if (translation != null && !translation.isEmpty()) {
                existing.translation = translation;
            }
            if (example != null && !example.isEmpty()) {
                existing.example = example;
            }
        }

        phrases = null;
        markDirty();
        saveNow();
        WordColors.refresh(word, language);

        Logger.printDebug(() -> "Filed " + word + " under " + key + " as " + state
                + ", which reads back as " + stateOf(word));
    }

    /**
     * Sets the translation shown for a word already in the bank.
     */
    public void setTranslation(String word, @Nullable String translation) {
        Entry entry = entryFor(word);
        if (entry != null) {
            entry.translation = translation;
            markDirty();
            saveNow();
        }
    }

    /**
     * Sets the line kept alongside a word or phrase already in the bank.
     */
    public void setExample(String word, @Nullable String example) {
        Entry entry = entryFor(word);
        if (entry != null) {
            entry.example = example == null || example.isEmpty() ? null : example;
            markDirty();
            saveNow();
        }
    }

    /**
     * The phrases in the bank, longest first, folded to lower case.
     *
     * <p>Rebuilt only when the bank changes, because every subtitle line drawn asks for this.
     * Longest first so that a phrase inside a longer one does not claim the line before the
     * longer one is tried.
     */
    @Nullable
    private volatile List<String> phrases;

    public List<String> phrases() {
        List<String> known = phrases;
        if (known != null) {
            return known;
        }

        List<String> found = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.isPhrase()) {
                found.add(entry.word.trim().toLowerCase());
            }
        }
        found.sort(Comparator.comparingInt(String::length).reversed());

        List<String> immutable = List.copyOf(found);
        phrases = immutable;
        return immutable;
    }

    /**
     * Forgets everything kept for this language: the words being learned and the record of what
     * has been met at all.
     */
    public synchronized void reset() {
        entries.clear();
        phrases = null;
        forms.clear();
        looked = new long[0];
        lookedSinceLoad.clear();
        seenSinceLoad.clear();
        seen = new long[0];
        seenCounts = new byte[0];
        seenNeedsWrite = false;
        dirty = false;

        saver.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            new File(directory(), "seen-" + language + ".bin").delete();
            //noinspection ResultOfMethodCallIgnored
            new File(directory(), countedSeenFileName()).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(directory(), lookedFileName()).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(directory(), "bank-" + language + ".json").delete();
            Logger.printDebug(() -> "Reset the " + language + " word bank");
        });

        WordColors.clearCache();
    }

    public void remove(String word) {
        // Filed under whichever key put() used, which is the dictionary form when one is known.
        Entry removed = entries.remove(resolve(word));
        if (removed == null) {
            removed = entries.remove(key(word));
        }

        if (removed != null) {
            phrases = null;
            markDirty();
            saveNow();
            WordColors.refresh(word, language);
        }
    }

    /**
     * @return Every word in the bank, the ones met most often first.
     */
    public List<Entry> byRelevance() {
        List<Entry> all = new ArrayList<>(entries.values());
        all.sort(Comparator.<Entry>comparingInt(entry -> entry.count).reversed()
                .thenComparing(entry -> entry.word, String.CASE_INSENSITIVE_ORDER));
        return all;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int size() {
        return entries.size();
    }

    public String language() {
        return language;
    }

    /**
     * @return The bank as comma separated values, ready for a flashcard program to read.
     */
    public String toCsv() {
        StringBuilder csv = new StringBuilder("word,translation,example,state,count\n");
        for (Entry entry : byRelevance()) {
            csv.append(quote(entry.word)).append(',')
                    .append(quote(entry.translation == null ? "" : entry.translation)).append(',')
                    .append(quote(entry.example == null ? "" : entry.example)).append(',')
                    .append(entry.state == State.KNOWN ? "known" : "learning").append(',')
                    .append(entry.count).append('\n');
        }
        return csv.toString();
    }

    /**
     * Wraps a field in quotes, doubling any it already contains, as the format requires.
     */
    private static String quote(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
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

    /**
     * Writes without waiting, for a change the viewer made by hand and expects to survive.
     */
    private void saveNow() {
        saver.execute(this::save);
    }

    private synchronized void save() {
        if (!dirty) {
            return;
        }
        dirty = false;

        try {
            File directory = directory();
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();

            if (!seenSinceLoad.isEmpty() || seenNeedsWrite) {
                TreeMap<Long, Integer> merged = new TreeMap<>();
                for (int i = 0; i < seen.length; i++) {
                    merged.put(seen[i], seenCounts[i] & 0xFF);
                }

                // Taken one at a time rather than cleared afterwards, so that a word met while
                // this is running is either written now or still waiting to be written later.
                for (Long hash : new ArrayList<>(seenSinceLoad.keySet())) {
                    Integer since = seenSinceLoad.remove(hash);
                    if (since != null) {
                        merged.merge(hash, since, Integer::sum);
                    }
                }

                seen = new long[merged.size()];
                seenCounts = new byte[merged.size()];

                int index = 0;
                for (Map.Entry<Long, Integer> met : merged.entrySet()) {
                    seen[index] = met.getKey();
                    seenCounts[index] = (byte) Math.min(SEEN_COUNT_CEILING, met.getValue());
                    index++;
                }

                ByteBuffer buffer = ByteBuffer.allocate(
                        SEEN_MAGIC.length + seen.length * (Long.BYTES + 1));
                buffer.put(SEEN_MAGIC);
                for (int i = 0; i < seen.length; i++) {
                    buffer.putLong(seen[i]);
                    buffer.put(seenCounts[i]);
                }
                Files.write(new File(directory, countedSeenFileName()).toPath(), buffer.array());

                // Everything it held has just been written with its count beside it.
                //noinspection ResultOfMethodCallIgnored
                new File(directory, "seen-" + language + ".bin").delete();
                seenNeedsWrite = false;
            }

            if (!lookedSinceLoad.isEmpty()) {
                long[] merged = new long[looked.length + lookedSinceLoad.size()];
                System.arraycopy(looked, 0, merged, 0, looked.length);

                int index = looked.length;
                for (Long hash : new ArrayList<>(lookedSinceLoad)) {
                    if (lookedSinceLoad.remove(hash)) {
                        merged[index++] = hash;
                    }
                }

                looked = Arrays.copyOf(merged, index);
                Arrays.sort(looked);

                ByteBuffer buffer = ByteBuffer.allocate(looked.length * Long.BYTES);
                buffer.asLongBuffer().put(looked);
                Files.write(new File(directory, lookedFileName()).toPath(), buffer.array());
            }

            JSONArray array = new JSONArray();
            for (Entry entry : entries.values()) {
                JSONObject object = new JSONObject();
                object.put("word", entry.word);
                object.put("translation", entry.translation == null ? "" : entry.translation);
                object.put("example", entry.example == null ? "" : entry.example);
                object.put("state", entry.state.name());
                object.put("count", entry.count);
                array.put(object);
            }

            JSONObject bank = new JSONObject();
            bank.put("words", array);
            bank.put("forms", new JSONObject(forms));

            Files.write(new File(directory, "bank-" + language + ".json").toPath(),
                    bank.toString().getBytes(StandardCharsets.UTF_8));

            Logger.printDebug(() -> "Saved the " + language + " word bank: " + entries.size()
                    + " words, " + seen.length + " seen");
        } catch (Exception ex) {
            dirty = true;
            Logger.printException(() -> "Saving the " + language + " word bank failed", ex);
        }
    }

    private void load() {
        try {
            loadSeen();
            loadLooked();

            File bankFile = new File(directory(), "bank-" + language + ".json");
            if (bankFile.exists()) {
                String contents =
                        new String(Files.readAllBytes(bankFile.toPath()), StandardCharsets.UTF_8);

                // Banks written before dictionary forms were kept are a bare list of words.
                JSONArray array;
                if (contents.startsWith("[")) {
                    array = new JSONArray(contents);
                } else {
                    JSONObject bank = new JSONObject(contents);
                    array = bank.optJSONArray("words");
                    if (array == null) array = new JSONArray();

                    JSONObject saved = bank.optJSONObject("forms");
                    if (saved != null) {
                        for (java.util.Iterator<String> it = saved.keys(); it.hasNext(); ) {
                            String form = it.next();
                            forms.put(form, saved.getString(form));
                        }
                    }
                }

                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.getJSONObject(i);
                    String word = object.getString("word");
                    String translation = object.optString("translation", "");
                    String example = object.optString("example", "");

                    entries.put(key(word), new Entry(
                            word,
                            translation.isEmpty() ? null : translation,
                            example.isEmpty() ? null : example,
                            State.valueOf(object.optString("state", State.LEARNING.name())),
                            object.optInt("count", 1)));
                }
            }

            Logger.printDebug(() -> "Loaded the " + language + " word bank: " + entries.size()
                    + " words, " + seen.length + " seen");
        } catch (Exception ex) {
            Logger.printException(() -> "Loading the " + language + " word bank failed", ex);
        }
    }

    /**
     * Reads the words met, from the file that counts them or, the first time after an update,
     * from the older one that only listed them.
     */
    private void loadSeen() throws Exception {
        File counted = new File(directory(), countedSeenFileName());
        if (counted.exists()) {
            byte[] contents = read(counted);
            if (contents.length >= SEEN_MAGIC.length) {
                final int words = (contents.length - SEEN_MAGIC.length) / (Long.BYTES + 1);
                ByteBuffer buffer = ByteBuffer.wrap(contents, SEEN_MAGIC.length,
                        contents.length - SEEN_MAGIC.length);

                seen = new long[words];
                seenCounts = new byte[words];
                for (int i = 0; i < words; i++) {
                    seen[i] = buffer.getLong();
                    seenCounts[i] = buffer.get();
                }
                sortSeen();
            }
            return;
        }

        File listed = new File(directory(), "seen-" + language + ".bin");
        if (!listed.exists()) {
            return;
        }

        ByteBuffer buffer = ByteBuffer.wrap(read(listed));
        seen = new long[buffer.remaining() / Long.BYTES];
        buffer.asLongBuffer().get(seen);
        sortSeen();

        // A bank written before words were counted knew only that these had been met, which is
        // what it took to be seen then, so they stay seen however high the threshold now is.
        seenCounts = new byte[seen.length];
        Arrays.fill(seenCounts, (byte) SEEN_COUNT_CEILING);
        seenNeedsWrite = true;
        markDirty();
    }

    private static byte[] read(File file) throws Exception {
        try (RandomAccessFile open = new RandomAccessFile(file, "r");
             FileChannel channel = open.getChannel()) {
            ByteBuffer buffer = ByteBuffer.allocate((int) channel.size());
            channel.read(buffer);
            return buffer.array();
        }
    }

    /**
     * Sorts the words met along with their counts. They are written sorted, but sorting again
     * costs little and a truncated file would otherwise make every lookup wrong rather than only
     * the lost words.
     */
    private void sortSeen() {
        TreeMap<Long, Integer> sorted = new TreeMap<>();
        for (int i = 0; i < seen.length; i++) {
            sorted.put(seen[i], i < seenCounts.length ? seenCounts[i] & 0xFF : SEEN_COUNT_CEILING);
        }

        seen = new long[sorted.size()];
        seenCounts = new byte[sorted.size()];

        int index = 0;
        for (Map.Entry<Long, Integer> met : sorted.entrySet()) {
            seen[index] = met.getKey();
            seenCounts[index] = (byte) Math.min(SEEN_COUNT_CEILING, met.getValue());
            index++;
        }
    }

    private String countedSeenFileName() {
        return "met-" + language + ".bin";
    }

    private String lookedFileName() {
        return "looked-" + language + ".bin";
    }

    /**
     * Reads the words already asked about that are their own dictionary form.
     */
    private void loadLooked() throws Exception {
        File file = new File(directory(), lookedFileName());
        if (!file.exists()) {
            return;
        }

        ByteBuffer buffer = ByteBuffer.wrap(read(file));
        looked = new long[buffer.remaining() / Long.BYTES];
        buffer.asLongBuffer().get(looked);
        Arrays.sort(looked);
    }

    private static File directory() {
        return new File(Utils.getContext().getFilesDir(), "languagelearning");
    }

    private static String key(String word) {
        return word.toLowerCase();
    }

    /**
     * Folds a word to sixty four bits.
     *
     * <p>Two different words landing on the same value would show one of them as already met the
     * first time it appears. At sixty four bits that is not worth the eight bytes it would cost to
     * rule out: a bank of a hundred thousand words has about one chance in four billion of a single
     * collision.
     */
    private static long hash(String key) {
        long hash = 0xcbf29ce484222325L;

        for (int i = 0, length = key.length(); i < length; i++) {
            hash ^= key.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }
}
