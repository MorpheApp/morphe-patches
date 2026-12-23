/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.content.Context;

import androidx.annotation.Nullable;

import com.google.ai.edge.litertlm.EmbeddingEngine;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Lets other extensions score text with the downloaded LiteRT-LM embedding model. Only
 * embeddings are exposed; no generative model is involved. Seeds come from the user's
 * lyrics-filter settings, and one index file holds every category so a category can be built
 * lazily without disturbing the others. The engine is shared with {@link AssistantLocalModel}.
 */
public final class LyricsEmbeddingBridge {

    /** The kind of text a seed represents. Categories are scored independently. */
    public enum Category {
        /** Provider noise that should be dropped from the lyric body. */
        LYRIC_JUNK,
        /** Decoration inside a track title, such as "Official Video" or "Remaster". */
        TITLE_DECORATION,
        /** Credit labels that belong at the bottom instead of in place. */
        CREDIT,
        /** Names that must never be removed from a lyric line. Protection only. */
        PROPER_NOUN,
        /** Filler words. Protection and word-cloud exclusion only, never deletion. */
        STOPWORD
    }

    /** One user-derived example. {@code builtIn} marks values that came from a default. */
    public record Seed(String id, Category category, String text, boolean builtIn) {
    }

    /** Best cosine similarity per category; a missing category is NaN and must fail open. */
    public record Scores(float junk, float decoration, float credit, float properNoun, float stopword) {
        public static final Scores EMPTY =
                new Scores(Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN);

        public float of(Category category) {
            return switch (category) {
                case LYRIC_JUNK -> junk;
                case TITLE_DECORATION -> decoration;
                case CREDIT -> credit;
                case PROPER_NOUN -> properNoun;
                case STOPWORD -> stopword;
            };
        }

        /** Highest score among the categories that are present. */
        public float max() {
            float best = Float.NaN;
            for (float value : new float[]{junk, decoration, credit, properNoun, stopword}) {
                if (!Float.isNaN(value) && (Float.isNaN(best) || value > best)) {
                    best = value;
                }
            }
            return best;
        }
    }

    private static final String INDEX_FILE = "assistant_lyrics_filter_index.bin";
    private static final int INDEX_VERSION = 3;
    /** EmbeddingGemma task prefix; seeds and queries must use the same one. */
    private static final String PREFIX = "task: sentence similarity | query: ";

    private static final AtomicInteger prepareGeneration = new AtomicInteger();
    private static final AtomicLong snapshotVersion = new AtomicLong();
    private static volatile Snapshot snapshot;

    private record Snapshot(EnumMap<Category, float[][]> vectors,
                            EnumMap<Category, String[]> seeds, String hash, long version) {
        int size() {
            int total = 0;
            for (float[][] values : vectors.values()) {
                total += values.length;
            }
            return total;
        }

        boolean has(Category category) {
            float[][] values = vectors.get(category);
            return values != null && values.length > 0;
        }

        List<String> seeds(Category category) {
            String[] values = seeds.get(category);
            return values == null ? List.of() : List.of(values);
        }
    }

    private LyricsEmbeddingBridge() {
    }

    /** @return Whether the model is installed; callers still check their own switch. */
    public static boolean isAvailable(Context context) {
        try {
            Context appContext = context.getApplicationContext();
            return !AssistantLocalModel.isUnsupported()
                    && AssistantLocalModel.isModelInstalled(appContext);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "Lyrics embedding model unavailable: " + ex);
            return false;
        }
    }

    /** @return Whether the current in-memory index can score this category. */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean hasCategory(Category category) {
        Snapshot current = snapshot;
        return current != null && current.has(category);
    }

    public static List<String> seeds(Category category) {
        Snapshot current = snapshot;
        return current == null ? List.of() : current.seeds(category);
    }

    /**
     * Builds or reloads the seed index, embedding only the requested categories that are missing
     * from disk. Runs on the shared model thread; callbacks run on the main thread.
     */
    public static void prepare(Context context, List<Seed> seeds, Set<Category> buildCategories,
                               @Nullable Runnable onReady, @Nullable Runnable onFailed) {
        final int generation = prepareGeneration.incrementAndGet();
        Context appContext = context.getApplicationContext();
        List<Seed> copy = List.copyOf(seeds);
        EnumSet<Category> requested = buildCategories.isEmpty()
                ? EnumSet.noneOf(Category.class) : EnumSet.copyOf(buildCategories);
        AssistantLocalModel.ENGINE_EXECUTOR.execute(() -> {
            boolean success = false;
            try {
                File modelFile = AssistantLocalModel.getModelFile(appContext);
                if (modelFile == null) {
                    throw new IllegalStateException("Embedding model is not installed");
                }
                AssistantLocalModel.loadRuntime(AssistantLocalModel.getModelsDirectory(appContext));
                EmbeddingEngine engine = AssistantLocalModel.getEngine(
                        modelFile.getPath(), appContext.getCacheDir().getPath());

                File indexFile = new File(appContext.getNoBackupFilesDir(), INDEX_FILE);
                Map<String, float[]> known = EmbeddingVectors.read(indexFile, indexFormat());
                boolean dirty = false;

                EnumMap<Category, List<Seed>> byCategory = new EnumMap<>(Category.class);
                for (Seed seed : copy) {
                    byCategory.computeIfAbsent(seed.category(), ignored -> new ArrayList<>())
                            .add(seed);
                }
                for (Category category : requested) {
                    List<Seed> categorySeeds = byCategory.get(category);
                    if (categorySeeds == null) {
                        continue;
                    }
                    List<Seed> missing = new ArrayList<>();
                    List<String> texts = new ArrayList<>();
                    for (Seed seed : categorySeeds) {
                        if (!known.containsKey(keyOf(seed))) {
                            missing.add(seed);
                            texts.add(PREFIX + seed.text());
                        }
                    }
                    List<float[]> vectors = AssistantLocalModel.embedAll(engine, texts);
                    for (int i = 0; i < missing.size(); i++) {
                        known.put(keyOf(missing.get(i)), vectors.get(i));
                        dirty = true;
                    }
                }

                // Prune seeds the user removed so the file cannot grow without bound.
                Map<String, float[]> current = new HashMap<>(2 * copy.size());
                for (Seed seed : copy) {
                    String key = keyOf(seed);
                    float[] vector = known.get(key);
                    if (vector != null) {
                        current.put(key, vector);
                    }
                }
                if (!current.keySet().equals(known.keySet())) {
                    dirty = true;
                }
                if (dirty) {
                    EmbeddingVectors.write(indexFile, indexFormat(), current);
                }

                EnumMap<Category, List<float[]>> grouped = new EnumMap<>(Category.class);
                EnumMap<Category, List<String>> groupedTexts = new EnumMap<>(Category.class);
                for (Seed seed : copy) {
                    float[] vector = current.get(keyOf(seed));
                    if (vector != null) {
                        grouped.computeIfAbsent(seed.category(), ignored -> new ArrayList<>())
                                .add(vector);
                        groupedTexts.computeIfAbsent(seed.category(), ignored -> new ArrayList<>())
                                .add(seed.text());
                    }
                }
                EnumMap<Category, float[][]> vectors = new EnumMap<>(Category.class);
                EnumMap<Category, String[]> seedTexts = new EnumMap<>(Category.class);
                for (Map.Entry<Category, List<float[]>> entry : grouped.entrySet()) {
                    vectors.put(entry.getKey(), entry.getValue().toArray(new float[0][]));
                    List<String> texts = groupedTexts.get(entry.getKey());
                    seedTexts.put(entry.getKey(),
                            texts == null ? new String[0] : texts.toArray(new String[0]));
                }
                // A reset or a newer build may have been requested while this one ran; do not
                // publish a snapshot built from seeds that are already out of date.
                if (generation == prepareGeneration.get()) {
                    snapshot = new Snapshot(vectors, seedTexts, indexState(copy),
                            snapshotVersion.incrementAndGet());
                    success = true;
                }
            } catch (Throwable ex) {
                Logger.printException(() -> "Lyrics filter index failure", ex);
            }
            final boolean done = success;
            Utils.runOnMainThread(() -> {
                if (generation != prepareGeneration.get()) {
                    return;
                }
                if (done) {
                    if (onReady != null) {
                        onReady.run();
                    }
                } else if (onFailed != null) {
                    onFailed.run();
                }
            });
        });
    }

    /**
     * Scores one line. Must be called off the main thread; blocks on the shared model thread so
     * engine access stays serialized with settings search. Returns null if the index is
     * unavailable or no category has been built.
     */
    @Nullable
    public static Scores score(Context context, String line) {
        if (line == null || line.isEmpty()) {
            return null;
        }
        List<Scores> scores = scoreBatch(context, List.of(line));
        return scores.isEmpty() ? null : scores.get(0);
    }

    /**
     * Scores several lines in one model round-trip. The query embeddings are computed in batches;
     * the returned list has one entry per input and an empty list when the index is unavailable.
     */
    public static List<Scores> scoreBatch(Context context, List<String> lines) {
        Snapshot current = snapshot;
        if (current == null || current.size() == 0 || lines == null || lines.isEmpty()) {
            return List.of();
        }
        Context appContext = context.getApplicationContext();
        try {
            // The engine and the native library are shared with settings search. All access has
            // to run on ENGINE_EXECUTOR, one task at a time, or the two features race.
            return AssistantLocalModel.ENGINE_EXECUTOR.submit(() -> scoreBatchOnEngineThread(
                    appContext, current, lines)).get(120, TimeUnit.SECONDS);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "Lyrics embedding scoring failed: " + ex);
            return List.of();
        }
    }

    private static List<Scores> scoreBatchOnEngineThread(Context context, Snapshot current,
                                                         List<String> lines) {
        File modelFile = AssistantLocalModel.getModelFile(context);
        if (modelFile == null) {
            return List.of();
        }
        try {
            AssistantLocalModel.loadRuntime(AssistantLocalModel.getModelsDirectory(context));
            EmbeddingEngine engine = AssistantLocalModel.getEngine(
                    modelFile.getPath(), context.getCacheDir().getPath());
            List<String> texts = new ArrayList<>(lines.size());
            for (String line : lines) {
                texts.add(PREFIX + line);
            }
            List<Scores> out = new ArrayList<>(lines.size());
            for (float[] query : AssistantLocalModel.embedAll(engine, texts)) {
                out.add(scoreVector(current, query));
            }
            return out;
        } catch (Throwable ex) {
            Logger.printDebug(() -> "Lyrics embedding scoring failed: " + ex);
            return List.of();
        }
    }

    private static Scores scoreVector(Snapshot current, float[] query) {
        EnumMap<Category, Float> best = new EnumMap<>(Category.class);
        for (Map.Entry<Category, float[][]> entry : current.vectors().entrySet()) {
            float max = Float.NaN;
            for (float[] vector : entry.getValue()) {
                if (vector.length != query.length) {
                    continue;
                }
                final float similarity = EmbeddingVectors.similarity(vector, query);
                if (Float.isNaN(max) || similarity > max) {
                    max = similarity;
                }
            }
            if (!Float.isNaN(max)) {
                best.put(entry.getKey(), max);
            }
        }
        return new Scores(
                value(best, Category.LYRIC_JUNK),
                value(best, Category.TITLE_DECORATION),
                value(best, Category.CREDIT),
                value(best, Category.PROPER_NOUN),
                value(best, Category.STOPWORD));
    }

    private static float value(EnumMap<Category, Float> best, Category category) {
        Float value = best.get(category);
        return value == null ? Float.NaN : value;
    }

    /** @return A stable string identifying the current index, for lyrics cache keys. */
    public static String indexState() {
        Snapshot current = snapshot;
        return current == null ? "off" : current.hash() + "/" + current.version();
    }

    /** Invalidates the in-memory index, e.g. when the model is deleted or the switch is off. */
    public static void reset() {
        prepareGeneration.incrementAndGet();
        snapshot = null;
    }

    private static String keyOf(Seed seed) {
        return seed.category().name() + '\u0000' + seed.text();
    }

    private static EmbeddingVectors.Format indexFormat() {
        return new EmbeddingVectors.Format("lyrics filter index", INDEX_VERSION,
                List.of(AssistantLocalModel.getModelFileName(), PREFIX));
    }

    private static String indexState(List<Seed> seeds) {
        StringBuilder sb = new StringBuilder(INDEX_VERSION + "/"
                + AssistantLocalModel.getModelFileName() + "/" + PREFIX);
        for (Seed seed : seeds) {
            sb.append('|').append(seed.category().name()).append(':')
                    .append(seed.builtIn() ? "d" : "u").append(':').append(seed.text());
        }
        return Integer.toHexString(sb.toString().hashCode());
    }
}
