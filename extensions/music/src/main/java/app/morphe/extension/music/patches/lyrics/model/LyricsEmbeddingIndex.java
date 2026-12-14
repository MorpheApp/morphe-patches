/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.LyricsEmbeddingBridge;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Seed;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Lazily builds the parts of the shared seed index the current feature needs. Lyric filtering
 * only asks for {@link Category#LYRIC_JUNK} and {@link Category#PROPER_NOUN}; the large credit
 * and stopword lists are built the first time a credit block or a word cloud actually needs them.
 */
public final class LyricsEmbeddingIndex {

    private static final Object lock = new Object();
    private static final Set<Category> pending = EnumSet.noneOf(Category.class);
    /** Categories found to have no seeds; they can never be built until a dialog changes. */
    private static final Set<Category> noSeeds = EnumSet.noneOf(Category.class);

    private LyricsEmbeddingIndex() {
    }

    /** Builds the categories the lyric body filter needs, then calls {@code onReady}. */
    public static void prepare(Context context, @Nullable Runnable onReady) {
        ensure(context, onReady, Category.LYRIC_JUNK, Category.PROPER_NOUN);
    }

    /** Fire-and-forget build of the categories needed by the lyric body filter. */
    public static void prepare(Context context) {
        ensure(context, Category.LYRIC_JUNK, Category.PROPER_NOUN);
    }

    /** Fire-and-forget build of one or more categories. Fail-open if the model is missing. */
    public static void ensure(Context context, Category... categories) {
        ensure(context, (Runnable) null, categories);
    }

    /**
     * Ensures the requested categories are present, merging concurrent requests into one model
     * pass. The callback runs on the main thread whether or not a build was needed.
     */
    public static void ensure(Context context, @Nullable Runnable onReady, Category... categories) {
        if (context == null || !LyricsEmbeddingBridge.isAvailable(context)) {
            runOnMain(onReady);
            return;
        }
        synchronized (lock) {
            boolean anyMissing = false;
            for (Category category : categories) {
                if (!LyricsEmbeddingBridge.hasCategory(category)
                        && !pending.contains(category)
                        && !noSeeds.contains(category)) {
                    anyMissing = true;
                    break;
                }
            }
            if (!anyMissing) {
                runOnMain(onReady);
                return;
            }
        }

        // Seed loading can download a user-entered URL, so it runs without holding the lock.
        List<Seed> seeds = LyricsEmbeddingSeeds.all();
        Set<Category> seeded = EnumSet.noneOf(Category.class);
        for (Seed seed : seeds) {
            seeded.add(seed.category());
        }

        synchronized (lock) {
            boolean needed = false;
            for (Category category : categories) {
                if (!seeded.contains(category)) {
                    // Cache the empty dialog so loads do not retry the download; reset() clears it.
                    noSeeds.add(category);
                    continue;
                }
                // A category already pending is left alone so a load cannot cancel a build.
                if (!LyricsEmbeddingBridge.hasCategory(category)
                        && !pending.contains(category)) {
                    pending.add(category);
                    needed = true;
                }
            }
            if (!needed) {
                runOnMain(onReady);
                return;
            }
            final Set<Category> request = EnumSet.copyOf(pending);
            final Runnable clear = () -> {
                synchronized (lock) {
                    pending.removeAll(request);
                }
            };
            try {
                LyricsEmbeddingBridge.prepare(context, seeds, request,
                        () -> {
                            clear.run();
                            runOnMain(onReady);
                        },
                        clear);
            } catch (Throwable ex) {
                clear.run();
                Logger.printDebug(() -> "Could not build lyrics embedding index: " + ex);
                runOnMain(onReady);
            }
        }
    }

    /** Drops the in-memory index and any pending requests. */
    public static void reset() {
        synchronized (lock) {
            pending.clear();
            noSeeds.clear();
        }
        LyricsEmbeddingBridge.reset();
    }

    private static void runOnMain(@Nullable Runnable action) {
        if (action != null) {
            Utils.runOnMainThread(action);
        }
    }
}
