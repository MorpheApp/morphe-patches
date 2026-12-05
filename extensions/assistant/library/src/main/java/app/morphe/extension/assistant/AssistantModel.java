/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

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

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;

final class AssistantModel {
    private static final StringSetting LAST_STATUS =
            new StringSetting("morphe_settings_assistant_last_status", "", false, false);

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

    private static GenerativeModel generativeModel;
    private static GenerativeModelFutures modelFutures;
    private static boolean mlKitInitialized;
    private static boolean downloadInProgress;
    private static int lastDownloadPercent = -1;
    private static boolean modelReady;
    private static boolean modelUnavailable;
    private static final List<String> recentQuips = new ArrayList<>();

    interface StatusListener {
        void onReady();

        void onStatusMessage(String message);

        void onUnavailable();
    }

    interface TextReplyListener {
        void onReply(String replyText);

        void onError();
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
        if (AssistantLocalModel.isRuntimeAvailable()) {
            AssistantLocalModel.resetSearch();
            AssistantLocalModel.closeEngine();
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
        if (modelFutures == null) {
            listener.onError();
            return;
        }
        try {
            GenerateContentRequest.Builder builder =
                    GenerateContentRequest.Companion.builder(new TextPart(prompt));
            builder.setTemperature(STEADY_TEMPERATURE);
            ListenableFuture<GenerateContentResponse> future =
                    modelFutures.generateContent(builder.build());
            future.addListener(() -> {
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

    static void generateQuip(Context context, String prompt, TextReplyListener listener) {
        if (modelFutures == null) {
            listener.onError();
            return;
        }
        try {
            GenerateContentRequest.Builder builder =
                    GenerateContentRequest.Companion.builder(new TextPart(prompt));
            builder.setTemperature(QUIP_TEMPERATURE);
            builder.setTopK(QUIP_TOP_K);
            builder.setSeed(QUIP_RANDOM.nextInt());
            builder.setMaxOutputTokens(QUIP_MAX_OUTPUT_TOKENS);
            ListenableFuture<GenerateContentResponse> future =
                    modelFutures.generateContent(builder.build());
            future.addListener(() -> {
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

    static String buildRoutePrompt(String appName, String pageMap, String userQuery) {
        return "You route a user's request to pages of a " + appName + " app's mod settings.\n"
                + "Pages, one per line: id | page | settings on it\n" + pageMap + "\n"
                + "Request: " + userQuery + "\n"
                + "Reply with the ids of 1 to 4 pages that could hold the answer, best first, one per line. Include pages for every part of the request.\n"
                + "If the request is not about using or changing a " + appName + " app at all, reply exactly: offtopic\n"
                + "If no page fits, reply exactly: none";
    }

    static String buildQuipPrompt(String userQuery, boolean includeRecent) {
        return "Write a cheeky one-liner reacting to a request typed into the wrong place. Tease the request itself with a pun or playful exaggeration. Kind, never mean. Under 18 words.\n"
                + "Examples of the style (do not reuse them):\n"
                + "Request: walk my dog -> Line: I'd love to, but I have no legs and frankly no leash.\n"
                + "Request: fix my car -> Line: My mechanical skills peak at toggling switches. Your engine deserves better.\n"
                + "Request: write my essay -> Line: Your teacher would spot my writing instantly. Too many toggles.\n"
                + "Request: tell me a joke -> Line: You're asking a settings screen for comedy. That's the joke.\n"
                + (includeRecent && !recentQuips.isEmpty()
                        ? "Avoid repeating: " + String.join(" / ", recentQuips) + "\n"
                        : "")
                + "Request: " + userQuery + " -> Line:";
    }

    static String buildDetailPrompt(String appName, String details, String userQuery) {
        return "You help a user change settings of a " + appName + " app mod. Settings that may fit:\n"
                + details + "\n"
                + "Request: " + userQuery + "\n"
                + "Some requests need two settings used together (one turns a feature on, another arranges or tunes it). List every setting that is part of the answer.\n"
                + "Only pick a setting whose 'does' text does what the request asks. A different property of the same thing does not count.\n"
                + "Reply with 0 to 5 lines, best first, each exactly:\n"
                + "key | what to do with it for this request, under 16 words: name the option to pick or the steps (for example: pick Never; add Search, then drag it between Home and Inbox). Say 'already on' if it is already set. Never just repeat the request.\n"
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
                .replaceFirst("^.*?(?:->|\u2192)\\s*", "")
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
            s = s.substring(0, cut).trim() + "\u2026";
        }
        return s;
    }

    static String pickCannedQuip(String appName, String query) {
        int hash = query.trim().toLowerCase(Locale.ROOT).hashCode();
        int index = (hash == Integer.MIN_VALUE ? 0 : Math.abs(hash)) % 5 + 1;
        String template = str("morphe_settings_assistant_quip_" + index);
        return !template.isEmpty()
                ? String.format(Locale.getDefault(), template, appName)
                : "";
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

    static List<MatchResult> parseModelReply(
            List<SettingEntry> entries, Set<String> validKeys, String replyText) {
        if (replyText == null) {
            return Collections.emptyList();
        }
        String trimmed = replyText.trim();
        String normalizedNone = trimmed.replaceAll("[\\p{Punct}\\s]+$", "");
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(normalizedNone)) {
            return Collections.emptyList();
        }
        Set<String> seen = new HashSet<>();
        List<MatchResult> results = new ArrayList<>();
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
            SettingEntry entry = AssistantCatalog.findEntry(entries, key);
            if (entry == null) {
                continue;
            }
            String reason = line.substring(pipe + 1).trim();
            seen.add(key);
            results.add(new MatchResult(entry, reason));
            if (results.size() >= AssistantKeywords.MAX_RESULTS) {
                break;
            }
        }
        return results;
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
