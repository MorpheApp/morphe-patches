/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static java.lang.Boolean.FALSE;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.search.SearchAssistant;
import app.morphe.extension.shared.ui.Dim;

/**
 * Finds settings by what the user describes, in the settings search bar. Gemini Nano is used if
 * the phone has it. Otherwise a search model is downloaded by itself on an unmetered network,
 * and settings are indexed on a low priority thread, so it is ready by the time it is used.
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
     * The guide under the search bar is shown for this long after it is first shown,
     * or until this many searches used AI.
     */
    private static final long GUIDE_DURATION_MS = 2 * 24 * 60 * 60 * 1000L;
    private static final int GUIDE_SEARCHES = 20;

    /**
     * Set if the user removed or canceled the download, so it is not downloaded by itself again.
     */
    private static final BooleanSetting AUTOMATIC_DOWNLOAD_DECLINED = new BooleanSetting(
            "morphe_settings_ai_search_download_declined", FALSE, false, false);
    private static final IntegerSetting DOWNLOAD_FAILURES = new IntegerSetting(
            "morphe_settings_ai_search_download_failures", 0, false, false);
    private static final LongSetting LAST_DOWNLOAD_FAILURE = new LongSetting(
            "morphe_settings_ai_search_last_download_failure", 0L, false, false);
    private static final LongSetting GUIDE_FIRST_SHOWN = new LongSetting(
            "morphe_settings_ai_search_guide_first_shown", 0L, false, false);
    private static final IntegerSetting AI_SEARCH_COUNT = new IntegerSetting(
            "morphe_settings_ai_search_count", 0, false, false);

    private static boolean appStarted;
    @Nullable
    private static AssistantSearch currentSearch;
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

    static boolean isEnabled() {
        return SharedSettings.SETTINGS_AI_SEARCH.get() && SharedSettings.SETTINGS_AI_SEARCH.isAvailable();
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
            if (!isEnabled() || !AssistantLocalModel.isSupported()) {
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
        if (!isEnabled()) {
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
        AssistantSearch previous = currentSearch;
        if (previous != null) {
            previous.close();
        }
        AssistantSearch search = new AssistantSearch(host);
        currentSearch = search;
        return search;
    }

    /**
     * Closes the models once the settings are closed, so they take no memory.
     */
    public static void closeModel() {
        AssistantSearch search = currentSearch;
        currentSearch = null;
        if (search != null) {
            search.close();
        }
        AssistantModel.closeQuietly();
    }

    @Nullable
    private static AssistantSearch getOpenSearch() {
        AssistantSearch search = currentSearch;
        return search != null && !search.isClosed() ? search : null;
    }

    private static void refreshGuide() {
        AssistantSearch search = getOpenSearch();
        if (search != null) {
            search.refreshGuide();
        }
    }

    /**
     * Turning AI search off deletes the download. Turning it on downloads it again if allowed.
     */
    static void onEnabledChanged(AssistantSearch search) {
        Activity activity = search.host.getActivity();
        if (activity == null) {
            return;
        }
        if (isEnabled()) {
            AUTOMATIC_DOWNLOAD_DECLINED.resetToDefault();
            search.prepareLocalSearch();
        } else {
            AssistantLocalModel.cancelDownload();
            if (AssistantLocalModel.hasInstalledModelSetting()) {
                AssistantLocalModel.deleteModel(activity);
            }
            resetGuide();
        }
    }

    // endregion

    // region Download

    static boolean isAutomaticDownloadDeclined() {
        return AUTOMATIC_DOWNLOAD_DECLINED.get();
    }

    @Nullable
    static String getDownloadError() {
        return downloadError;
    }

    /**
     * Downloads the search model if the phone has no Gemini Nano, is on an unmetered network and
     * not saving battery, and the user did not decline it.
     */
    static void startAutomaticDownloadIfAllowed(Context context) {
        if (!isEnabled()
                || AssistantLocalModel.isDownloading()
                || !AssistantLocalModel.isSupported()
                || AUTOMATIC_DOWNLOAD_DECLINED.get()
                || AssistantLocalModel.isModelInstalled(context)) {
            return;
        }
        if (DOWNLOAD_FAILURES.get() >= MAX_QUICK_DOWNLOAD_RETRIES && System.currentTimeMillis()
                - LAST_DOWNLOAD_FAILURE.get() < DOWNLOAD_RETRY_INTERVAL_MS) {
            Logger.printDebug(() -> "Search model download failed recently, not trying again yet");
            return;
        }
        if (!AssistantLocalModel.isOnUnmeteredNetwork(context)) {
            Logger.printDebug(() -> "Not on an unmetered network, not downloading the search model");
            return;
        }
        PowerManager powerManager = context.getSystemService(PowerManager.class);
        if (powerManager != null && powerManager.isPowerSaveMode()) {
            Logger.printDebug(() -> "Battery saver is on, not downloading the search model");
            return;
        }

        if (AssistantModel.isUnavailable()) {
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
     * Deletes the download, which is then only downloaded again if the user starts it.
     */
    static void removeDownload(Context context) {
        AUTOMATIC_DOWNLOAD_DECLINED.save(true);
        AssistantLocalModel.cancelDownload();
        AssistantLocalModel.deleteModel(context);
        refreshGuide();
    }

    /**
     * Updates the search that is open, also after the settings were closed and opened again.
     */
    private static final class DownloadListener implements AssistantLocalModel.DownloadListener {
        private final Context context;

        DownloadListener(Context context) {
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
     * @return If the guide under the search bar is still in its first days. The first call
     * starts them.
     */
    static boolean isGuidePeriod() {
        if (!isEnabled() || SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DONE.get()) {
            return false;
        }
        long firstShown = GUIDE_FIRST_SHOWN.get();
        long now = System.currentTimeMillis();
        if (firstShown == 0) {
            GUIDE_FIRST_SHOWN.save(now);
            return true;
        }
        if (now - firstShown > GUIDE_DURATION_MS || AI_SEARCH_COUNT.get() >= GUIDE_SEARCHES) {
            SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DONE.save(true);
            return false;
        }
        return true;
    }

    /**
     * Shows the guide again for its full time once AI search is turned back on.
     */
    private static void resetGuide() {
        SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DONE.resetToDefault();
        GUIDE_FIRST_SHOWN.resetToDefault();
        AI_SEARCH_COUNT.resetToDefault();
    }

    static void onAiSearchDone() {
        if (!SharedSettings.SETTINGS_AI_SEARCH_GUIDE_DONE.get()) {
            AI_SEARCH_COUNT.save(AI_SEARCH_COUNT.get() + 1);
        }
    }

    static String getGuideSummary() {
        if (AssistantModel.hasGeminiLastStatus()) {
            return str("morphe_settings_assistant_summary_gemini");
        }
        return str(AssistantLocalModel.hasInstalledModelSetting()
                ? "morphe_settings_assistant_summary_local"
                : "morphe_settings_assistant_summary_search");
    }

    static GradientDrawable buildTintedBackground(
            SettingsAssistantHost host, float cornerDp, boolean useAccent, int alpha) {
        int base = useAccent && host.getAccentColor() != 0
                ? host.getAccentColor()
                : host.getTextColor();
        int tint = base != 0
                ? Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
                : 0x14888888;
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(Dim.dp(cornerDp));
        background.setColor(tint);
        return background;
    }

    // endregion
}
