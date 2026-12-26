/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.content.Context;
import android.icu.util.ULocale;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextClassifier;
import android.view.textclassifier.TextLanguage;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.shared.Logger;

final class LiveCaptionsLanguage {

    interface Callback {
        void onDecided(String primaryTag, boolean confident);

        void onChecked(String text, boolean isFinal, boolean show, String switchedToTag);
    }

    private static final int MIN_DECISION_LETTERS = 12;
    private static final int MIN_DECISION_CJK_LETTERS = 6;
    private static final int MIN_LETTERS = 20;
    private static final int MIN_CJK_LETTERS = 8;
    private static final float DECIDE_CONFIDENCE = 0.6f;
    private static final float SWITCH_CONFIDENCE = 0.8f;
    private static final long DECISION_TIMEOUT_MS = 1500L;

    private final Context appContext;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final ExecutorService executor;

    private volatile boolean closed;
    private volatile boolean bypass;
    private boolean decided;
    private String decidedLang;
    private String bestGuessLang;
    private float bestGuessConf;
    private String lastCandidateLang;
    private int consecutiveCandidateMatches;
    private String lastOtherFinalLang;
    private int consecutiveOtherFinals;

    private String pendingDecisionText;
    private final ArrayDeque<PendingItem> postQueue = new ArrayDeque<>();
    private boolean workerScheduled;
    private boolean timeoutScheduled;

    private final Runnable timeoutRunnable = this::onTimeout;

    LiveCaptionsLanguage(Context context, Callback callback) {
        this.appContext = context != null ? context.getApplicationContext() : null;
        this.callback = callback;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || this.appContext == null) {
            this.bypass = true;
            this.decided = true;
            this.executor = null;
        } else {
            this.executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "live-captions-lang");
                t.setDaemon(true);
                return t;
            });
        }
    }

    boolean isDecided() {
        synchronized (lock) {
            return decided;
        }
    }

    boolean isBypass() {
        return bypass;
    }

    void onTextForDecision(String accumulatedText) {
        if (closed || bypass) {
            return;
        }
        boolean scheduleTimeout = false;
        synchronized (lock) {
            if (decided) {
                return;
            }
            if (!timeoutScheduled) {
                timeoutScheduled = true;
                scheduleTimeout = true;
            }
            if (hasEnoughDecisionLetters(accumulatedText)) {
                enqueueDecisionLocked(accumulatedText);
            }
        }
        if (scheduleTimeout) {
            mainHandler.postDelayed(timeoutRunnable, DECISION_TIMEOUT_MS);
        }
    }

    void checkPostDecision(String text, boolean isFinal) {
        if (closed) {
            return;
        }
        synchronized (lock) {
            if (bypass || !decided) {
                if (postQueue.isEmpty() && !workerScheduled) {
                    deliverPostOnMain(text, isFinal, true, null);
                    return;
                }
                enqueuePostLocked(text, isFinal, false);
                return;
            }
            if (decidedLang == null) {
                final boolean needsCheck = hasEnoughDecisionLetters(text);
                if (!needsCheck && postQueue.isEmpty() && !workerScheduled) {
                    deliverPostOnMain(text, isFinal, true, null);
                    return;
                }
                enqueuePostLocked(text, isFinal, needsCheck);
                return;
            }
            final boolean needsCheck = hasEnoughLetters(text);
            enqueuePostLocked(text, isFinal, needsCheck);
        }
    }

    void close() {
        closed = true;
        synchronized (lock) {
            pendingDecisionText = null;
            postQueue.clear();
        }
        mainHandler.removeCallbacks(timeoutRunnable);
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void enqueueDecisionLocked(String text) {
        if (closed || executor == null) {
            return;
        }
        pendingDecisionText = text;
        scheduleWorkerLocked();
    }

    private void enqueuePostLocked(String text, boolean isFinal, boolean needsCheck) {
        if (closed || executor == null) {
            deliverPostOnMain(text, isFinal, true, null);
            return;
        }
        PendingItem tail = postQueue.peekLast();
        if (tail != null && !tail.isFinal) {
            postQueue.removeLast();
        }
        postQueue.addLast(new PendingItem(text, isFinal, needsCheck));
        scheduleWorkerLocked();
    }

    private void scheduleWorkerLocked() {
        if (workerScheduled) {
            return;
        }
        workerScheduled = true;
        try {
            executor.execute(this::runNext);
        } catch (Throwable t) {
            Logger.printDebug(() -> "LiveCaptionsLanguage schedule failed: " + t);
            workerScheduled = false;
            drainPostQueueLocked();
            failOpen();
        }
    }

    private void drainPostQueueLocked() {
        PendingItem item;
        while ((item = postQueue.pollFirst()) != null) {
            deliverPostOnMain(item.text, item.isFinal, true, null);
        }
    }

    private void deliverPostOnMain(String text, boolean isFinal, boolean show, String switchedToTag) {
        mainHandler.post(() -> {
            if (!closed) {
                callback.onChecked(text, isFinal, show, switchedToTag);
            }
        });
    }

    private void runNext() {
        try {
            while (!closed) {
                String decisionText = null;
                PendingItem postItem = null;
                synchronized (lock) {
                    if (!decided && pendingDecisionText != null) {
                        decisionText = pendingDecisionText;
                        pendingDecisionText = null;
                    } else if (!postQueue.isEmpty()) {
                        postItem = postQueue.pollFirst();
                    } else {
                        workerScheduled = false;
                        return;
                    }
                }

                if (decisionText != null) {
                    Detection result = detect(decisionText);
                    if (closed) {
                        return;
                    }
                    if (result == null) {
                        failOpen();
                    } else {
                        handleDecisionResult(result);
                    }
                    continue;
                }

                if (postItem != null) {
                    if (!postItem.needsCheck) {
                        deliverPostOnMain(postItem.text, postItem.isFinal, true, null);
                        continue;
                    }
                    Detection result = detect(postItem.text);
                    if (closed) {
                        return;
                    }
                    if (result == null) {
                        deliverPostOnMain(postItem.text, postItem.isFinal, true, null);
                    } else {
                        handlePostDecisionResult(postItem.text, postItem.isFinal, result);
                    }
                }
            }
        } catch (Throwable t) {
            Logger.printDebug(() -> "LiveCaptionsLanguage worker failed: " + t);
            synchronized (lock) {
                workerScheduled = false;
                drainPostQueueLocked();
            }
            failOpen();
        }
    }

    private void handleDecisionResult(Detection result) {
        String resolved = null;
        synchronized (lock) {
            if (decided) {
                return;
            }
            if (result.tag != null && result.confidence > bestGuessConf) {
                bestGuessLang = result.tag;
                bestGuessConf = result.confidence;
            }
            if (result.tag != null && result.confidence >= SWITCH_CONFIDENCE) {
                decided = true;
                decidedLang = result.tag;
                resolved = decidedLang;
            } else if (result.tag != null && result.confidence >= DECIDE_CONFIDENCE) {
                if (result.tag.equals(lastCandidateLang)) {
                    consecutiveCandidateMatches++;
                } else {
                    lastCandidateLang = result.tag;
                    consecutiveCandidateMatches = 1;
                }
                if (consecutiveCandidateMatches >= 2) {
                    decided = true;
                    decidedLang = result.tag;
                    resolved = decidedLang;
                }
            } else {
                lastCandidateLang = null;
                consecutiveCandidateMatches = 0;
            }
        }
        if (resolved != null) {
            final String lang = resolved;
            mainHandler.post(() -> {
                mainHandler.removeCallbacks(timeoutRunnable);
                if (!closed) {
                    callback.onDecided(lang, true);
                }
            });
        }
    }

    private void handlePostDecisionResult(String text, boolean isFinal, Detection result) {
        boolean show = true;
        String switched = null;
        synchronized (lock) {
            if (decidedLang == null) {
                if (result.tag != null && result.confidence >= SWITCH_CONFIDENCE) {
                    decidedLang = result.tag;
                    switched = result.tag;
                }
            } else if (hasEnoughLetters(text)
                    && result.tag != null
                    && !result.tag.equals(decidedLang)
                    && result.confidence >= SWITCH_CONFIDENCE) {
                show = false;
                if (isFinal) {
                    if (result.tag.equals(lastOtherFinalLang)) {
                        consecutiveOtherFinals++;
                    } else {
                        lastOtherFinalLang = result.tag;
                        consecutiveOtherFinals = 1;
                    }
                    if (consecutiveOtherFinals >= 2) {
                        decidedLang = result.tag;
                        lastOtherFinalLang = null;
                        consecutiveOtherFinals = 0;
                        show = true;
                        switched = result.tag;
                    }
                }
            } else if (isFinal) {
                lastOtherFinalLang = null;
                consecutiveOtherFinals = 0;
            }
        }
        final boolean shouldShow = show;
        final String newLang = switched;
        deliverPostOnMain(text, isFinal, shouldShow, newLang);
    }

    private void onTimeout() {
        if (closed) {
            return;
        }
        String lang;
        synchronized (lock) {
            if (decided) {
                return;
            }
            decided = true;
            decidedLang = bestGuessLang;
            lang = decidedLang;
        }
        callback.onDecided(lang, false);
    }

    private void failOpen() {
        String lang;
        synchronized (lock) {
            bypass = true;
            if (decided) {
                return;
            }
            decided = true;
            decidedLang = bestGuessLang;
            lang = decidedLang;
        }
        mainHandler.post(() -> {
            mainHandler.removeCallbacks(timeoutRunnable);
            if (!closed) {
                callback.onDecided(lang, false);
            }
        });
    }

    private Detection detect(String text) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || appContext == null) {
            return null;
        }
        try {
            TextClassificationManager tcm = appContext.getSystemService(TextClassificationManager.class);
            if (tcm == null) {
                return null;
            }
            TextClassifier classifier = tcm.getTextClassifier();
            if (classifier == null) {
                return null;
            }
            TextLanguage language = classifier.detectLanguage(new TextLanguage.Request.Builder(text).build());
            if (language == null || language.getLocaleHypothesisCount() <= 0) {
                return new Detection(null, 0f);
            }
            ULocale locale = language.getLocale(0);
            if (locale == null) {
                return new Detection(null, 0f);
            }
            final float confidence = language.getConfidenceScore(locale);
            String tag = primaryTag(locale.getLanguage());
            return new Detection(tag, confidence);
        } catch (Throwable t) {
            Logger.printDebug(() -> "LiveCaptionsLanguage detect failed: " + t);
            return null;
        }
    }

    private static String primaryTag(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty() || "und".equals(trimmed)) {
            return null;
        }
        final int dash = trimmed.indexOf('-');
        return dash > 0 ? trimmed.substring(0, dash) : trimmed;
    }

    static boolean hasEnoughDecisionLetters(String text) {
        return hasEnoughLetters(text, MIN_DECISION_LETTERS, MIN_DECISION_CJK_LETTERS);
    }

    static boolean hasEnoughLetters(String text) {
        return hasEnoughLetters(text, MIN_LETTERS, MIN_CJK_LETTERS);
    }

    private static boolean hasEnoughLetters(String text, int minLetters, int minCjkLetters) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int totalLetters = 0;
        int cjkLetters = 0;
        final int len = text.length();
        for (int i = 0; i < len; ) {
            final int cp = text.codePointAt(i);
            if (Character.isLetter(cp)) {
                totalLetters++;
                Character.UnicodeScript script = Character.UnicodeScript.of(cp);
                if (script == Character.UnicodeScript.HAN
                        || script == Character.UnicodeScript.HIRAGANA
                        || script == Character.UnicodeScript.KATAKANA
                        || script == Character.UnicodeScript.HANGUL
                        || script == Character.UnicodeScript.THAI) {
                    cjkLetters++;
                }
            }
            i += Character.charCount(cp);
        }
        return cjkLetters >= minCjkLetters || totalLetters >= minLetters;
    }

    private static final class PendingItem {
        final String text;
        final boolean isFinal;
        final boolean needsCheck;

        PendingItem(String text, boolean isFinal, boolean needsCheck) {
            this.text = text;
            this.isFinal = isFinal;
            this.needsCheck = needsCheck;
        }
    }

    private static final class Detection {
        final String tag;
        final float confidence;

        Detection(String tag, float confidence) {
            this.tag = tag;
            this.confidence = confidence;
        }
    }
}
