/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.Setting.ImportExport;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.common.internal.CommonComponentRegistrar;
import com.google.mlkit.common.sdkinternal.MlKitContext;
import com.google.mlkit.genai.common.DownloadCallback;
import com.google.mlkit.genai.common.FeatureStatus;
import com.google.mlkit.genai.common.GenAiException;
import com.google.mlkit.genai.prompt.Candidate;
import com.google.mlkit.genai.prompt.GenerateContentRequest;
import com.google.mlkit.genai.prompt.GenerateContentResponse;
import com.google.mlkit.genai.prompt.Generation;
import com.google.mlkit.genai.prompt.GenerativeModel;
import com.google.mlkit.genai.prompt.TextPart;
import com.google.mlkit.genai.prompt.java.GenerativeModelFutures;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.BuiltInMatch;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.StringSetting;

final class AssistantModel {
    private static final StringSetting LAST_STATUS =
            new StringSetting("morphe_settings_assistant_last_status", "", false, ImportExport.EXCLUDE);

    private static final String STATUS_AVAILABLE = "available";
    private static final String STATUS_DOWNLOADABLE = "downloadable";
    private static final String STATUS_DOWNLOADING = "downloading";
    private static final String STATUS_UNAVAILABLE = "unavailable";

    static final int MAX_STEP1_PAGES = 4;
    static final int MAX_DETAIL_CHARS = 10000;
    private static final int MAX_QUIP_LENGTH = 120;
    private static final int MAX_RECENT_QUIPS = 5;
    private static final float STEADY_TEMPERATURE = 0.2f;
    private static final float QUIP_TEMPERATURE = 1.0f;
    private static final int QUIP_TOP_K = 64;
    private static final int QUIP_MAX_OUTPUT_TOKENS = 48;
    /**
     * Other languages than English take more tokens per word.
     */
    private static final int QUIP_MAX_OUTPUT_TOKENS_OTHER_LANGUAGE = 96;
    private static final Random QUIP_RANDOM = new Random();

    private static final String[] REJECTED_QUIP_PHRASES = {
            "setting", "scope", "only help", "can only", "can't help", "cannot help", "unable to"
    };

    private static final String[] EXAMPLE_QUIPS = {
            "I'd love to, but I have no legs and frankly no leash.",
            "My mechanical skills peak at toggling switches. Your engine deserves better.",
            "Your teacher would spot my writing instantly. Too many toggles.",
            "You're asking a settings screen for comedy. That's the joke."
    };

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /**
     * Guards the check-only / blocking generation API used by other extensions. The settings
     * search path keeps its own (main-thread) lifecycle; this lock only serializes the callers
     * that generate from a background thread, so two lyric tasks cannot race on the model.
     */
    private static final Object BLOCKING_LOCK = new Object();
    private static final long STATUS_TIMEOUT_MS = 10_000L;
    private static final long GENERATE_TIMEOUT_MS = 120_000L;

    @Nullable
    private static GenerativeModel generativeModel;
    @Nullable
    private static GenerativeModelFutures modelFutures;
    private static boolean mlKitInitialized;
    private static boolean downloadInProgress;
    private static int lastDownloadPercent = -1;
    private static boolean modelReady;
    private static boolean modelUnavailable;
    private static final List<String> recentQuips = new ArrayList<>();
    /**
     * The reply that is being generated, or null if there is none.
     */
    @Nullable
    private static ListenableFuture<GenerateContentResponse> pendingReply;

    interface StatusListener {
        void onReady();

        void onStatusMessage(String message);

        void onUnavailable();
    }

    interface TextReplyListener {
        void onReply(String replyText);

        void onError();
    }

    static final class ModelReply {
        static final ModelReply EMPTY = new ModelReply(
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());

        final List<MatchResult> exactMatches;
        final List<MatchResult> partialMatches;
        final List<BuiltInMatch> builtIns;

        ModelReply(
                List<MatchResult> exactMatches,
                List<MatchResult> partialMatches,
                List<BuiltInMatch> builtIns) {
            this.exactMatches = exactMatches;
            this.partialMatches = partialMatches;
            this.builtIns = builtIns;
        }
    }

    private AssistantModel() {
    }

    static boolean hasGeminiLastStatus() {
        String lastStatus = LAST_STATUS.get();
        return STATUS_AVAILABLE.equals(lastStatus)
                || STATUS_DOWNLOADABLE.equals(lastStatus)
                || STATUS_DOWNLOADING.equals(lastStatus);
    }

    static boolean isReady() {
        return modelReady && !modelUnavailable && modelFutures != null;
    }

    /**
     * Checks Gemini Nano without starting a download or touching the settings-search state.
     * Only {@link FeatureStatus#AVAILABLE} counts as usable: a model that still has to be
     * downloaded is not an installed model for the lyrics provider.
     *
     * <p>Must be called off the main thread; it blocks while ML Kit reports the status.
     */
    static boolean checkAvailable(Context context) {
        synchronized (BLOCKING_LOCK) {
            try {
                ensureModel(context);
                GenerativeModelFutures futures = modelFutures;
                if (futures == null) {
                    return false;
                }
                Integer status = futures.checkStatus().get(STATUS_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                return status != null && status == FeatureStatus.AVAILABLE;
            } catch (Throwable ex) {
                // ML Kit throws on phones without AICore.
                Logger.printDebug(() -> "Gemini Nano availability check failed: " + ex);
                return false;
            }
        }
    }

    /**
     * Sends a prompt to Gemini Nano and waits for the text. Does not call {@link #cancelReply()}
     * and does not touch {@link #pendingReply}, so a settings-search generation is not cancelled.
     * Must be called off the main thread.
     *
     * @return The reply text, or null if the model is unavailable, the request failed, or it
     *         timed out. A null result lets the caller fall back to the next provider.
     */
    @Nullable
    static String generateBlocking(Context context, String prompt) {
        synchronized (BLOCKING_LOCK) {
            ListenableFuture<GenerateContentResponse> future = null;
            try {
                ensureModel(context);
                GenerativeModelFutures futures = modelFutures;
                if (futures == null) {
                    return null;
                }
                GenerateContentRequest.Builder builder =
                        GenerateContentRequest.Companion.builder(new TextPart(prompt));
                builder.setTemperature(STEADY_TEMPERATURE);
                future = futures.generateContent(builder.build());
                String text = extractResponseText(
                        future.get(GENERATE_TIMEOUT_MS, TimeUnit.MILLISECONDS));
                return text.isEmpty() ? null : text;
            } catch (Throwable ex) {
                if (future != null) {
                    future.cancel(true);
                }
                Logger.printException(() -> "Gemini Nano blocking generation failed", ex);
                return null;
            }
        }
    }

    /** @return The stable model name. */
    static String modelName() {
        return "Gemini Nano";
    }

    /**
     * @return If Gemini Nano is not available, so the downloaded search model is used instead.
     */
    static boolean isUnavailable() {
        return modelUnavailable;
    }

    static void prepare(Context context, StatusListener listener) {
        if (isReady()) {
            listener.onReady();
        } else if (modelUnavailable) {
            listener.onUnavailable();
        } else {
            checkStatus(context, listener);
        }
    }

    static void closeQuietly() {
        closeGemini();
        AssistantLocalModel.resetSearch();
        AssistantLocalModel.closeEngine();
    }

    /**
     * Closes Gemini Nano, so its availability is checked again the next time it is prepared.
     */
    static void closeGemini() {
        cancelReply();
        downloadInProgress = false;
        lastDownloadPercent = -1;
        modelReady = false;
        modelUnavailable = false;
        modelFutures = null;
        GenerativeModel model = generativeModel;
        generativeModel = null;
        if (model != null) {
            try {
                model.close();
            } catch (Throwable ex) {
                Logger.printException(() -> "close failure", ex);
            }
        }
    }

    private static void ensureModel(Context context) {
        if (!mlKitInitialized) {
            MlKitContext.initializeIfNeeded(
                    context.getApplicationContext(),
                    Collections.singletonList(new CommonComponentRegistrar()));
            mlKitInitialized = true;
        }
        if (modelFutures == null) {
            generativeModel = Generation.INSTANCE.getClient();
            modelFutures = GenerativeModelFutures.from(generativeModel);
        }
    }

    private static void checkStatus(Context context, StatusListener listener) {
        GenerativeModelFutures futures = null;
        try {
            ensureModel(context);
            futures = modelFutures;
            final GenerativeModelFutures expectedFutures = futures;
            ListenableFuture<Integer> statusFuture = futures.checkStatus();
            statusFuture.addListener(() -> {
                if (expectedFutures != modelFutures) {
                    return;
                }
                int status;
                try {
                    Integer value = statusFuture.get();
                    status = value != null ? value : FeatureStatus.UNAVAILABLE;
                } catch (Throwable ex) {
                    Logger.printInfo(() -> "Gemini Nano status check failed: " + ex);
                    markUnavailable(listener);
                    return;
                }
                if (status == FeatureStatus.AVAILABLE) {
                    LAST_STATUS.save(STATUS_AVAILABLE);
                    modelReady = true;
                    downloadInProgress = false;
                    listener.onReady();
                } else if (status == FeatureStatus.DOWNLOADABLE) {
                    LAST_STATUS.save(STATUS_DOWNLOADABLE);
                    modelReady = false;
                    listener.onStatusMessage(str("morphe_settings_assistant_downloading_starting"));
                    startDownload();
                } else if (status == FeatureStatus.DOWNLOADING) {
                    LAST_STATUS.save(STATUS_DOWNLOADING);
                    modelReady = false;
                    String msg = lastDownloadPercent >= 0
                            ? formatDownloadProgress(lastDownloadPercent)
                            : str("morphe_settings_assistant_downloading_starting");
                    listener.onStatusMessage(msg);
                } else {
                    markUnavailable(listener);
                }
            }, mainExecutor(context));
        } catch (Throwable ex) {
            // ML Kit throws here on phones without AICore.
            Logger.printInfo(() -> "Gemini Nano is not available: " + ex);
            if (futures != null && futures != modelFutures) {
                return;
            }
            markUnavailable(listener);
        }
    }

    private static void markUnavailable(StatusListener listener) {
        modelReady = false;
        modelUnavailable = true;
        LAST_STATUS.save(STATUS_UNAVAILABLE);
        listener.onUnavailable();
    }

    private static void startDownload() {
        if (downloadInProgress || modelFutures == null) {
            return;
        }
        downloadInProgress = true;
        final long[] totalBytes = {0L};
        try {
            modelFutures.download(new DownloadCallback() {
                @Override
                public void onDownloadStarted(long bytesToDownload) {
                    totalBytes[0] = bytesToDownload;
                    if (bytesToDownload > 0) {
                        lastDownloadPercent = 0;
                    }
                    MAIN_HANDLER.post(() -> {
                        String msg = bytesToDownload > 0
                                ? formatDownloadProgress(0)
                                : str("morphe_settings_assistant_downloading_starting");
                        SettingsAssistant.onModelDownloadStatus(msg);
                    });
                }

                @Override
                public void onDownloadProgress(long totalBytesDownloaded) {
                    MAIN_HANDLER.post(() -> {
                        if (totalBytes[0] > 0) {
                            int pct = (int) Math.min(100L, (totalBytesDownloaded * 100L) / totalBytes[0]);
                            lastDownloadPercent = pct;
                            SettingsAssistant.onModelDownloadStatus(formatDownloadProgress(pct));
                        }
                    });
                }

                @Override
                public void onDownloadCompleted() {
                    MAIN_HANDLER.post(() -> {
                        downloadInProgress = false;
                        lastDownloadPercent = -1;
                        LAST_STATUS.save(STATUS_AVAILABLE);
                        if (modelFutures != null) {
                            modelReady = true;
                        }
                        SettingsAssistant.onModelDownloadCompleted();
                    });
                }

                @Override
                public void onDownloadFailed(GenAiException e) {
                    Logger.printInfo(() -> "Gemini Nano download failed", e);
                    MAIN_HANDLER.post(() -> {
                        downloadInProgress = false;
                        lastDownloadPercent = -1;
                        SettingsAssistant.onModelDownloadCompleted();
                    });
                }
            });
        } catch (Throwable ex) {
            Logger.printException(() -> "startDownload failure", ex);
            downloadInProgress = false;
            lastDownloadPercent = -1;
        }
    }

    private static String formatDownloadProgress(int percent) {
        String template = str("morphe_settings_assistant_downloading");
        if (template.isEmpty()) {
            return "";
        }
        return String.format(Locale.getDefault(), template, percent);
    }

    static void generateSteady(Context context, String prompt, TextReplyListener listener) {
        GenerateContentRequest.Builder builder =
                GenerateContentRequest.Companion.builder(new TextPart(prompt));
        builder.setTemperature(STEADY_TEMPERATURE);
        generate(context, builder, listener);
    }

    static void generateQuip(Context context, String prompt, TextReplyListener listener) {
        GenerateContentRequest.Builder builder =
                GenerateContentRequest.Companion.builder(new TextPart(prompt));
        builder.setTemperature(QUIP_TEMPERATURE);
        builder.setTopK(QUIP_TOP_K);
        builder.setSeed(QUIP_RANDOM.nextInt(Integer.MAX_VALUE));
        builder.setMaxOutputTokens(getQuipLanguageName() != null
                ? QUIP_MAX_OUTPUT_TOKENS_OTHER_LANGUAGE
                : QUIP_MAX_OUTPUT_TOKENS);
        generate(context, builder, listener);
    }

    private static void generate(Context context, GenerateContentRequest.Builder builder,
                                 TextReplyListener listener) {
        GenerativeModelFutures futures = modelFutures;
        if (futures == null) {
            listener.onError();
            return;
        }
        cancelReply();
        try {
            ListenableFuture<GenerateContentResponse> future =
                    futures.generateContent(builder.build());
            pendingReply = future;
            future.addListener(() -> {
                if (pendingReply == future) {
                    pendingReply = null;
                }
                if (future.isCancelled()) {
                    Logger.printDebug(() -> "generateContent canceled");
                    return;
                }
                String text;
                try {
                    text = extractResponseText(future.get());
                } catch (Throwable ex) {
                    Logger.printException(() -> "generateContent failure", ex);
                    listener.onError();
                    return;
                }
                listener.onReply(text);
            }, mainExecutor(context));
        } catch (Throwable ex) {
            Logger.printException(() -> "generateContent failure", ex);
            listener.onError();
        }
    }

    /**
     * Stops the reply that is being generated, if there is one. Its listener is not called.
     */
    static void cancelReply() {
        ListenableFuture<GenerateContentResponse> future = pendingReply;
        pendingReply = null;
        if (future != null) {
            future.cancel(true);
        }
    }

    static String buildRoutePrompt(
            String appName, String pageMap, String userQuery, boolean hasBuiltIns) {
        return "You route a user's request to pages of a " + appName + " app's mod settings.\n"
                + "Pages, one per line: id | page | settings on it\n" + pageMap + "\n"
                + "Request: " + userQuery + "\n"
                + "Reply with the ids of 1 to 4 pages that could hold the answer, best first, one per line. Include pages for every part of the request.\n"
                + (hasBuiltIns
                        ? "Pick " + AssistantCatalog.BUILTIN_PAGE_ID + " only for things " + appName
                                + "'s own settings control; still list mod pages that could help.\n"
                        : "")
                + "If the request is not about using or changing a " + appName + " app at all, reply exactly: offtopic\n"
                + "If no page fits, reply exactly: none";
    }

    /**
     * @return The English name of the Morphe language, or null if it is English.
     */
    @Nullable
    private static String getQuipLanguageName() {
        Locale locale = BaseSettings.MORPHE_LANGUAGE.get().getLocale();
        if (Locale.ENGLISH.getLanguage().equals(locale.getLanguage())) {
            return null;
        }
        return locale.getDisplayLanguage(Locale.ENGLISH);
    }

    static String buildQuipPrompt(String userQuery, boolean includeRecent) {
        String language = getQuipLanguageName();
        return "Write a cheeky one-liner reacting to a request typed into the wrong place. Tease the request itself with a pun or playful exaggeration. Kind, never mean. Under 18 words.\n"
                + (language != null
                        ? "Write the line in " + language + ", even though the examples are in English.\n"
                        : "")
                + "Examples of the style (do not reuse them):\n"
                + "Request: walk my dog -> Line: I'd love to, but I have no legs and frankly no leash.\n"
                + "Request: fix my car -> Line: My mechanical skills peak at toggling switches. Your engine deserves better.\n"
                + "Request: write my essay -> Line: Your teacher would spot my writing instantly. Too many toggles.\n"
                + "Request: tell me a joke -> Line: You're asking a settings screen for comedy. That's the joke.\n"
                + (includeRecent && !recentQuips.isEmpty()
                        ? "Avoid repeating: " + String.join(" / ", recentQuips) + "\n"
                        : "")
                + "Request: " + userQuery + " -> Line"
                + (language != null ? " in " + language : "") + ":";
    }

    static String buildDetailPrompt(
            String appName, String details, String userQuery, boolean hasBuiltIns) {
        int maxLines = hasBuiltIns ? 7 : 5;
        return "You help a user change settings of a " + appName + " app mod. Settings that may fit:\n"
                + details + "\n"
                + "Request: " + userQuery + "\n"
                + "Some requests need two settings used together (one turns a feature on, another arranges or tunes it). List every setting that is part of the answer.\n"
                + "Only pick a setting whose 'does' text does what the request asks. A different property of the same thing does not count.\n"
                + (hasBuiltIns
                        ? "Settings whose key starts with " + BuiltInSetting.KEY_PREFIX
                                + " are in " + appName + "'s own settings; for those, say what to pick there.\n"
                        : "")
                + "Reply with 0 to " + maxLines + " lines, best first, each exactly:\n"
                + "key | fit | what to do\n"
                + "fit is yes (the setting does what the request asks) or partly (related, but does not do it).\n"
                + "what to do (under 16 words): only say which option to pick or which steps to take, based on that setting's own text (for example: Turn on to hide Shorts in the feed; Pick Never; Add Search, then drag it between Home and Inbox). Never say the setting does something its text does not say. For an on/off switch write Turn on or Turn off followed by what it does (for example: Turn on to hide Shorts in the feed), never just Turn on or Turn off alone. Say 'Already on' if it is already set. Leave it empty when unsure.\n"
                + "If none fit, reply exactly: none";
    }

    private static String extractResponseText(GenerateContentResponse response) {
        if (response == null) {
            return "";
        }
        List<Candidate> candidates = response.getCandidates();
        if (candidates == null || candidates.isEmpty()) {
            return "";
        }
        Candidate first = candidates.get(0);
        if (first == null) {
            return "";
        }
        String text = first.getText();
        return text != null ? text : "";
    }

    static boolean isOffTopicReply(String replyText) {
        if (replyText == null) {
            return false;
        }
        String firstLine = null;
        for (String rawLine : replyText.split("\\r?\\n")) {
            String trimmed = rawLine.trim();
            if (!trimmed.isEmpty()) {
                firstLine = trimmed;
                break;
            }
        }
        if (firstLine == null) {
            return false;
        }
        int pipe = firstLine.indexOf('|');
        String markerPart = pipe >= 0 ? firstLine.substring(0, pipe) : firstLine;
        String cleanedMarker = markerPart
                .replaceFirst("^(?:\\s*(?:[-*•`\"']|\\d+[.)]))+\\s*", "")
                .replaceAll("[`*\"'\\s:]+$", "");
        return "offtopic".equalsIgnoreCase(cleanedMarker)
                || (pipe < 0 && cleanedMarker.toLowerCase(Locale.ROOT).startsWith("offtopic")
                        && (cleanedMarker.length() == 8
                                || !Character.isLetterOrDigit(cleanedMarker.charAt(8))));
    }

    static void recordRecentQuip(String quip) {
        recentQuips.remove(quip);
        recentQuips.add(quip);
        while (recentQuips.size() > MAX_RECENT_QUIPS) {
            recentQuips.remove(0);
        }
    }

    static String parseQuipReply(String raw, boolean rejectRepeats) {
        if (raw == null) {
            return "";
        }
        String firstLine = "";
        for (String line : raw.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                firstLine = trimmed;
                break;
            }
        }
        if (firstLine.isEmpty()) {
            return "";
        }
        String stripped = firstLine
                .replaceFirst("(?i)^Request:.*?->\\s*", "")
                .replaceFirst("(?i)^Line:\\s*", "")
                .replaceFirst("^.*?(?:->|→)\\s*", "")
                .replaceFirst("(?i)^Line:\\s*", "");
        String quip = cleanQuip(stripped);
        return isRejectedQuip(quip, rejectRepeats) ? "" : quip;
    }

    private static boolean isRejectedQuip(String quip, boolean rejectRepeats) {
        if (quip.isEmpty()) {
            return true;
        }
        String lower = quip.toLowerCase(Locale.ROOT);
        for (String phrase : REJECTED_QUIP_PHRASES) {
            if (lower.contains(phrase)) {
                return true;
            }
        }
        for (String example : EXAMPLE_QUIPS) {
            if (quip.equalsIgnoreCase(example)) {
                return true;
            }
        }
        if (rejectRepeats) {
            for (String recent : recentQuips) {
                if (quip.equalsIgnoreCase(recent)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String cleanQuip(String raw) {
        String s = raw.replaceAll("\\s+", " ").trim()
                .replace("`", "")
                .replace("**", "")
                .replace("__", "")
                .replaceAll("^[\"'*\\s]+|[\"'*\\s]+$", "");
        if (s.length() > MAX_QUIP_LENGTH) {
            int space = s.lastIndexOf(' ', MAX_QUIP_LENGTH - 1);
            int cut = space > 0 ? space : MAX_QUIP_LENGTH - 1;
            s = s.substring(0, cut).trim() + "…";
        }
        return s;
    }

    static Map<String, String> parsePageTitles(String pageMap) {
        if (pageMap == null || pageMap.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> titles = new LinkedHashMap<>();
        for (String line : pageMap.split("\n")) {
            int first = line.indexOf(" | ");
            if (first <= 0) {
                continue;
            }
            int second = line.indexOf(" | ", first + 3);
            if (second <= first + 3) {
                continue;
            }
            titles.put(line.substring(0, first), line.substring(first + 3, second));
        }
        return titles;
    }

    static List<String> parsePageIds(Map<String, String> pageTitles, String replyText) {
        if (replyText == null) {
            return Collections.emptyList();
        }
        String trimmed = replyText.trim();
        String normalizedNone = trimmed.replaceAll("[\\p{Punct}\\s]+$", "");
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(normalizedNone)) {
            return Collections.emptyList();
        }
        List<String> ids = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String rawLine : trimmed.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            int pipe = line.indexOf('|');
            String rawId = pipe >= 0 ? line.substring(0, pipe) : line;
            String id = cleanReplyKey(rawId);
            if (pageTitles.containsKey(id) && seen.add(id)) {
                ids.add(id);
                if (ids.size() >= MAX_STEP1_PAGES) {
                    break;
                }
            }
        }
        return ids;
    }

    static ModelReply parseModelReply(
            SettingsAssistantHost host,
            List<SettingEntry> entries,
            List<BuiltInSetting> builtIns,
            Set<String> validKeys,
            String query,
            String replyText) {
        if (replyText == null) {
            return ModelReply.EMPTY;
        }
        String trimmed = replyText.trim();
        String normalizedNone = trimmed.replaceAll("[\\p{Punct}\\s]+$", "");
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(normalizedNone)) {
            return ModelReply.EMPTY;
        }
        Set<String> seen = new HashSet<>();
        List<MatchResult> exactMatches = new ArrayList<>();
        List<MatchResult> partialMatches = new ArrayList<>();
        List<BuiltInMatch> builtInMatches = new ArrayList<>();
        String[] lines = trimmed.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            int pipe = line.indexOf('|');
            if (pipe <= 0) {
                continue;
            }
            String key = cleanReplyKey(line.substring(0, pipe));
            if (!validKeys.contains(key) || seen.contains(key)) {
                continue;
            }
            String rest = line.substring(pipe + 1);
            boolean exact = true;
            String rawHint;
            int secondPipe = rest.indexOf('|');
            if (secondPipe >= 0) {
                String fit = rest.substring(0, secondPipe).trim().toLowerCase(Locale.ROOT);
                rawHint = rest.substring(secondPipe + 1);
                if (fit.startsWith("part") || "no".equals(fit)) {
                    exact = false;
                }
            } else {
                String single = rest.trim();
                if ("partly".equalsIgnoreCase(single) || "partial".equalsIgnoreCase(single)) {
                    exact = false;
                    rawHint = "";
                } else if ("yes".equalsIgnoreCase(single)) {
                    rawHint = "";
                } else {
                    rawHint = single;
                }
            }
            String hint = exact ? cleanHint(rawHint) : null;
            if (key.startsWith(BuiltInSetting.KEY_PREFIX)) {
                if (builtInMatches.size() >= AssistantKeywords.MAX_BUILTIN_RESULTS) {
                    continue;
                }
                BuiltInSetting builtIn = AssistantCatalog.findBuiltIn(builtIns, key);
                if (builtIn == null) {
                    continue;
                }
                if (hint != null && AssistantKeywords.repeatsQueryWord(host, query, hint, builtIn)) {
                    hint = null;
                }
                seen.add(key);
                builtInMatches.add(new BuiltInMatch(builtIn, hint));
            } else {
                if (exactMatches.size() + partialMatches.size() >= AssistantKeywords.MAX_RESULTS) {
                    continue;
                }
                SettingEntry entry = AssistantCatalog.findEntry(entries, key);
                if (entry == null) {
                    continue;
                }
                if (hint != null && AssistantKeywords.repeatsQueryWord(host, query, hint, entry)) {
                    hint = null;
                    exact = false;
                }
                seen.add(key);
                if (exact) {
                    exactMatches.add(new MatchResult(entry, hint));
                } else {
                    partialMatches.add(new MatchResult(entry, null));
                }
            }
        }
        return new ModelReply(exactMatches, partialMatches, builtInMatches);
    }

    @Nullable
    static String cleanHint(@Nullable String rawHint) {
        if (rawHint == null) {
            return null;
        }
        String hint = rawHint.trim();
        if (hint.isEmpty() || "-".equals(hint)
                || "none".equalsIgnoreCase(hint) || "n/a".equalsIgnoreCase(hint)) {
            return null;
        }
        String withoutPeriod = hint.endsWith(".")
                ? hint.substring(0, hint.length() - 1).trim()
                : hint;
        if ("turn on".equalsIgnoreCase(withoutPeriod)
                || "turn off".equalsIgnoreCase(withoutPeriod)) {
            return null;
        }
        if (Character.isLowerCase(hint.charAt(0))) {
            hint = hint.substring(0, 1).toUpperCase(Locale.getDefault()) + hint.substring(1);
        }
        if (Character.isLetterOrDigit(hint.charAt(hint.length() - 1))) {
            hint = hint + '.';
        }
        return hint;
    }

    private static String cleanReplyKey(String rawKey) {
        return rawKey.replaceFirst("^(?:\\s*(?:[-*•`\\[]|\\d+[.)]))+\\s*", "")
                .replaceAll("[`\\]\\s]+$", "");
    }

    private static Executor mainExecutor(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return context.getMainExecutor();
        }
        return MAIN_HANDLER::post;
    }
}
