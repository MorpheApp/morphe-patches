/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Local synchronous replies for session tests. Transport tests use the real document provider. */
@FunctionalInterface
interface FakeTranslator extends CaptionSession.Translator {
    List<String> translate(String from, String to, List<String> texts) throws IOException;

    @Override default boolean isCurrent() { return true; }
    @Override default boolean batchesTexts() { return true; }
    @Override default String cached(String from, String to, String text) { return null; }

    @Override
    default CaptionSession.TranslationBatch translateBatch(String from, String to, List<String> texts,
            BooleanSupplier active, BooleanSupplier wanted, Consumer<String> ready) throws IOException {
        return new CaptionSession.TranslationBatch(translate(from, to, texts), null);
    }

    static CaptionSession session(List<? extends CaptionInterval> cues, String source, String primary,
            String secondary, FakeTranslator reply, Executor worker,
            Consumer<CaptionSession> changed, Consumer<CaptionSession> failed) {
        return session(cues, source, primary, secondary, reply, worker, changed, failed, true, true);
    }

    static CaptionSession session(List<? extends CaptionInterval> cues, String source, String primary,
            String secondary, FakeTranslator reply, Executor worker,
            Consumer<CaptionSession> changed, Consumer<CaptionSession> failed, LongSupplier clock) {
        return new CaptionSession(cues, source, primary, secondary, reply, worker, changed, failed, clock, true, true);
    }

    static CaptionSession session(List<? extends CaptionInterval> cues, String source, String primary,
            String secondary, FakeTranslator reply, Executor worker, Consumer<CaptionSession> changed,
            Consumer<CaptionSession> failed, boolean translatePrimary, boolean translateSecondary) {
        return new CaptionSession(cues, source, primary, secondary, reply, worker, changed, failed,
                translatePrimary, translateSecondary);
    }
}
