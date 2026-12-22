/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static java.lang.Boolean.FALSE;
import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.Setting.ImportExport;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.search.AiSearchType;
import app.morphe.extension.shared.settings.search.SearchAssistant;
import app.morphe.extension.shared.ui.Dim;

/**
 * Finds settings by what the user describes, in the settings search bar. By default, Gemini Nano
 * is used if the phone has it. Otherwise, a search model is downloaded by itself on an unmetered
 * network, and settings are indexed on a low priority thread, so it is ready by the time it is
 * used. The user can also pick either of them.
 */
public final class SettingsAssistant {
    /**
     * Time after the app starts before the download or indexing starts, so the app start is not
     * slowed down.
     */
    private static final long APP_START_DELAY_MS = 30_000;
    /**
     * Failed automatic downloads after which it is tried only once a day.
     */
    private static final int MAX_QUICK_DOWNLOAD_RETRIES = 3;
    private static final long DOWNLOAD_RETRY_INTERVAL_MS = 24 * 60 * 60 * 1000L;

    /**
     * Set if the user removed or canceled the download, so it is not downloaded by itself again.
     */
    private static final BooleanSetting AUTOMATIC_DOWNLOAD_DECLINED = new BooleanSetting(
            "morphe_settings_ai_search_download_declined", FALSE, false, ImportExport.EXCLUDE);
    private static final IntegerSetting DOWNLOAD_FAILURES = new IntegerSetting(
            "morphe_settings_ai_search_download_failures", 0, false, ImportExport.EXCLUDE);
    private static final LongSetting LAST_DOWNLOAD_FAILURE = new LongSetting(
            "morphe_settings_ai_search_last_download_failure", 0L, false, ImportExport.EXCLUDE);

    private static boolean appStarted;
    private static WeakReference<AssistantSearch> currentSearchRef = new WeakReference<>(null);
    /**
     * Download progress of Gemini Nano, or null if it is not downloading.
     */
    @Nullable
    private static String geminiStatus;
    /**
     * Error of the last download of the search model, or null if there was none.
     */
    @Nullable
    private static String downloadError;

    private SettingsAssistant() {
    }

    private static AiSearchType getType() {
        return SharedSettings.SETTINGS_AI_SEARCH_TYPE.isAvailable()
                ? SharedSettings.SETTINGS_AI_SEARCH_TYPE.get()
                : AiSearchType.NONE;
    }

    public static boolean isEnabled() {
        return getType() != AiSearchType.NONE;
    }

    /**
     * @return If Gemini Nano is used when the phone has it.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    static boolean allowsGeminiNano() {
        AiSearchType type = getType();
        return type == AiSearchType.DEFAULT || type == AiSearchType.GEMINI_NANO;
    }

    /**
     * @return If the downloaded search model is used, now or once Gemini Nano is found missing.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    static boolean allowsLocalModel() {
        AiSearchType type = getType();
        return type == AiSearchType.DEFAULT || type == AiSearchType.GEMMA_EMBEDDINGS;
    }

    /**
     * @return If the downloaded search model is used now.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    static boolean usesLocalModel() {
        return switch (getType()) {
            case DEFAULT -> AssistantModel.isUnavailable();
            case GEMMA_EMBEDDINGS -> true;
            default -> false;
        };
    }

    /**
     * @return The type in use. The default type is Gemini Nano if the phone had it the last time
     *         it was checked, otherwise Gemma embeddings.
     */
    static AiSearchType getActiveType() {
        AiSearchType type = getType();
        if (type != AiSearchType.DEFAULT) {
            return type;
        }
        return AssistantModel.hasGeminiLastStatus()
                ? AiSearchType.GEMINI_NANO
                : AiSearchType.GEMMA_EMBEDDINGS;
    }

    /**
     * @return If Gemini Nano is the model named in the settings.
     */
    static boolean namesGeminiNano() {
        return getActiveType() == AiSearchType.GEMINI_NANO;
    }

    // region Lifecycle

    /**
     * Injection point.
     * <p>
     * Downloads the search model or indexes settings in the background a while after the app
     * starts.
     *
     * @param firstLaunch If this is the first launch after installing, which is soon followed
     *                    by a restart, so nothing is downloaded yet.
     */
    public static void onMainActivityCreated(Activity activity, boolean firstLaunch) {
        try {
            // Also called when the activity is created again, such as after a theme change.
            if (appStarted) {
                return;
            }
            appStarted = true;
            if (!allowsLocalModel() || AssistantLocalModel.isUnsupported()) {
                return;
            }
            Context context = activity.getApplicationContext();
            Utils.runOnMainThreadDelayed(() -> startBackgroundWork(context, firstLaunch),
                    APP_START_DELAY_MS);
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    private static void startBackgroundWork(Context context, boolean firstLaunch) {
        if (!allowsLocalModel()) {
            return;
        }
        if (AssistantLocalModel.isModelInstalled(context)) {
            // Settings saved by the last indexing that was cut short, such as by closing the app.
            AssistantLocalModel.indexInBackground(context, null, INDEX_LISTENER);
        } else if (!firstLaunch) {
            startAutomaticDownloadIfAllowed(context);
        }
    }

    /**
     * @return The assistant for the search bar of a settings screen that just opened.
     */
    public static SearchAssistant createSearchAssistant(SettingsAssistantHost host) {
        AssistantSearch previous = currentSearchRef.get();
        if (previous != null) {
            previous.close();
        }
        AssistantSearch search = new AssistantSearch(host);
        currentSearchRef = new WeakReference<>(search);
        return search;
    }

    /**
     * Closes the models once the settings are closed, so they take no memory.
     */
    public static void closeModel() {
        AssistantSearch search = currentSearchRef.get();
        currentSearchRef.clear();
        if (search != null) {
            search.close();
        }
        AssistantModel.closeQuietly();
    }

    @Nullable
    private static AssistantSearch getOpenSearch() {
        AssistantSearch search = currentSearchRef.get();
        return search != null && !search.isClosed() ? search : null;
    }

    private static void refreshGuide() {
        AssistantSearch search = getOpenSearch();
        if (search != null) {
            search.refreshGuide();
        }
    }

    /**
     * Changing to a type without the downloaded model keeps the download, unless the user deletes
     * it when asked. Changing to a type with it downloads it again if allowed.
     */
    static void onTypeChanged(AssistantSearch search) {
        Activity activity = search.host.getActivity();
        if (activity == null) {
            return;
        }
        if (!allowsGeminiNano()) {
            AssistantModel.closeGemini();
            geminiStatus = null;
        }
        if (!allowsLocalModel()) {
            // The download and the index are kept, so changing back needs neither again.
            // Remove AI search deletes them.
            AssistantLocalModel.cancelDownload();
            AssistantLocalModel.resetSearch();
            AssistantLocalModel.closeEngine();
        }
        if (isEnabled()) {
            AUTOMATIC_DOWNLOAD_DECLINED.resetToDefault();
            search.restartModels();
        } else {
            resetGuide();
        }
    }

    /**
     * Gemini Nano was picked, but the phone does not have it, so the default type is used.
     */
    static void onGeminiNanoUnavailable() {
        Utils.showToastShort(str("morphe_settings_ai_search_gemini_nano_unavailable"));
        SharedSettings.SETTINGS_AI_SEARCH_TYPE.save(AiSearchType.DEFAULT);
    }

    // endregion

    // region Download

    @Nullable
    static String getDownloadError() {
        return downloadError;
    }

    /**
     * Downloads the search model if it is picked or the phone has no Gemini Nano, the phone is on
     * an unmetered network and not saving battery, and the user did not decline it.
     */
    static void startAutomaticDownloadIfAllowed(Context context) {
        if (!allowsLocalModel()
                || AssistantLocalModel.isDownloading()
                || AssistantLocalModel.isUnsupported()
                || AUTOMATIC_DOWNLOAD_DECLINED.get()
                || AssistantLocalModel.isModelInstalled(context)) {
            return;
        }
        if (DOWNLOAD_FAILURES.get() >= MAX_QUICK_DOWNLOAD_RETRIES && System.currentTimeMillis()
                - LAST_DOWNLOAD_FAILURE.get() < DOWNLOAD_RETRY_INTERVAL_MS) {
            Logger.printDebug(() -> "Search model download failed recently, not trying again yet");
            return;
        }
        if (AssistantLocalModel.isUnmeteredNetworkUnavailable(context)) {
            Logger.printDebug(() -> "Not on an unmetered network, not downloading the search model");
            return;
        }
        PowerManager powerManager = context.getSystemService(PowerManager.class);
        if (powerManager != null && powerManager.isPowerSaveMode()) {
            Logger.printDebug(() -> "Battery saver is on, not downloading the search model");
            return;
        }

        if (!allowsGeminiNano() || AssistantModel.isUnavailable()) {
            startDownload(context, true);
            return;
        }
        // Phones with Gemini Nano do not need the search model.
        AssistantModel.prepare(context, new AssistantModel.StatusListener() {
            @Override
            public void onReady() {
            }

            @Override
            public void onStatusMessage(String message) {
            }

            @Override
            public void onUnavailable() {
                startDownload(context, true);
            }
        });
    }

    static void startManualDownload(Context context) {
        AUTOMATIC_DOWNLOAD_DECLINED.resetToDefault();
        startDownload(context, false);
    }

    private static void startDownload(Context context, boolean automatic) {
        Logger.printInfo(() -> (automatic ? "Automatic" : "Manual") + " search model download");
        downloadError = null;
        AssistantLocalModel.resetSearch();
        AssistantLocalModel.startDownload(context, automatic, new DownloadListener(context));
        refreshGuide();
    }

    /**
     * Canceled by the user, so it is not downloaded by itself again.
     */
    static void cancelDownload() {
        AUTOMATIC_DOWNLOAD_DECLINED.save(true);
        AssistantLocalModel.cancelDownload();
    }

    /**
     * Deletes the download. It is then not downloaded by itself until AI search is turned back on.
     */
    static void removeDownload(Context context) {
        AUTOMATIC_DOWNLOAD_DECLINED.save(true);
        AssistantLocalModel.cancelDownload();
        AssistantLocalModel.deleteModel(context);
        LyricsEmbeddingBridge.reset();
        refreshGuide();
    }

    /**
     * Updates the search that is open, also after the settings were closed and opened again.
     */
    private record DownloadListener(Context context) implements AssistantLocalModel.DownloadListener {
        private DownloadListener(Context context) {
            this.context = context.getApplicationContext();
        }

        @Override
        public void onProgress(int percent) {
            refreshGuide();
        }

        @Override
        public void onVerifying() {
            refreshGuide();
        }

        @Override
        public void onCompleted() {
            DOWNLOAD_FAILURES.resetToDefault();
            LAST_DOWNLOAD_FAILURE.resetToDefault();
            AssistantSearch search = getOpenSearch();
            // Without open settings, the settings saved by the last indexing are used.
            AssistantLocalModel.indexInBackground(context,
                    search != null ? search.buildDocuments() : null, INDEX_LISTENER);
            refreshGuide();
        }

        @Override
        public void onFailed(@Nullable String message) {
            if (message != null) {
                downloadError = message;
                DOWNLOAD_FAILURES.save(DOWNLOAD_FAILURES.get() + 1);
                LAST_DOWNLOAD_FAILURE.save(System.currentTimeMillis());
            }
            refreshGuide();
        }

        @Override
        public void onPaused() {
            refreshGuide();
        }
    }

    // endregion

    // region Search

    static final AssistantLocalModel.PrepareListener INDEX_LISTENER =
            new AssistantLocalModel.PrepareListener() {
                @Override
                public void onProgress(int percent) {
                    refreshGuide();
                }

                @Override
                public void onReady() {
                    AssistantSearch search = getOpenSearch();
                    if (search != null && search.isSearchActive()) {
                        search.prepareLocalSearch();
                    }
                    refreshGuide();
                }

                @Override
                public void onFailed() {
                    refreshGuide();
                }
            };

    static final AssistantLocalModel.PrepareListener PREPARE_LISTENER =
            new AssistantLocalModel.PrepareListener() {
                @Override
                public void onProgress(int percent) {
                    refreshGuide();
                }

                @Override
                public void onReady() {
                    refreshGuide();
                }

                @Override
                public void onFailed() {
                    refreshGuide();
                }
            };

    // endregion

    // region Gemini Nano

    static void setGeminiStatus(@Nullable String status) {
        geminiStatus = status;
    }

    @Nullable
    static String getGeminiStatus() {
        return geminiStatus;
    }

    static void onModelDownloadStatus(String message) {
        geminiStatus = message.isEmpty() ? null : message;
        refreshGuide();
    }

    static void onModelDownloadCompleted() {
        geminiStatus = null;
        refreshGuide();
    }

    // endregion

    // region Guide

    /**
     * @return If the user closed the guide under the search bar.
     */
    public static boolean isGuideDismissed() {
        return SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DISMISSED.get();
    }

    static void dismissGuide() {
        SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DISMISSED.save(true);
    }

    /**
     * Shows the guide again once AI search is turned back on.
     */
    private static void resetGuide() {
        SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DISMISSED.resetToDefault();
    }

    static String getGuideSummary() {
        if (namesGeminiNano()) {
            return str("morphe_settings_assistant_summary_gemini");
        }
        return str(AssistantLocalModel.hasInstalledModelSetting()
                ? "morphe_settings_assistant_summary_local"
                : "morphe_settings_assistant_summary_search");
    }

    static GradientDrawable buildTintedBackground(SettingsAssistantHost host) {
        int accent = host.getAccentColor();
        int base = accent != 0 ? accent : host.getTextColor();
        int tint = base != 0
                ? Color.argb(26, Color.red(base), Color.green(base), Color.blue(base))
                : 0x14888888;
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(Dim.dp16);
        background.setColor(tint);
        return background;
    }

    // endregion
}
