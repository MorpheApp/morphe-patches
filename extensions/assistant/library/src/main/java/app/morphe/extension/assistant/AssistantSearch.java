/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.BuiltInMatch;
import app.morphe.extension.assistant.AssistantKeywords.KeywordCandidate;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.settings.search.SearchAssistant;
import app.morphe.extension.shared.settings.search.SparkleDrawable;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * The settings assistant in the settings search bar of one settings screen. It shows a guide
 * under the search bar, and settings found by Gemini Nano, the downloaded search model or
 * keyword ranking above the results of the settings search.
 */
final class AssistantSearch implements SearchAssistant {
    /**
     * Lowest search model score of a setting that fits the query. Requests that have nothing to
     * do with the app score below it, but so do a few vague requests that do, so it is only used
     * if keyword search finds nothing either.
     */
    private static final float LOCAL_SEARCH_MIN_SCORE = 0.68f;
    private static final float LOCAL_SEARCH_GOOD_SCORE = 0.77f;
    /**
     * Next closest settings shown under the best results.
     */
    private static final int LOCAL_SEARCH_MORE_RESULTS = 5;
    /**
     * A query is searched once typing pauses this long, or right away when submitted.
     */
    private static final long TYPING_PAUSE_MS = 300;
    /**
     * Settings are indexed this long after the settings open, once the settings search has
     * collected them.
     */
    private static final long INDEX_DELAY_MS = 1000;

    private record CandidateBundle(String details, Set<String> keys, boolean hasBuiltIns,
                                   List<SettingEntry> hintMatches) {
    }

    /**
     * What the guide shows under its description.
     */
    private static final class GuideStatus {
        @Nullable
        String text;
        @Nullable
        String buttonText;
        @Nullable
        Runnable buttonAction;
        /**
         * If the card is shown even after the user closed the guide: only while a model
         * downloads, so it can still be canceled. Loading and indexing are not, because they
         * often take only a moment and would make the closed card flash.
         */
        boolean busy;
    }

    /**
     * Ranks settings and builds prompts, so typing stays smooth. One task runs at a time, and a
     * task of a search that was replaced is skipped.
     */
    private static final ExecutorService SEARCH_EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> AssistantLocalModel.newDaemonThread(runnable, "assistant-search"));

    final SettingsAssistantHost host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Replaced on the main thread, read on the search thread. The lists are never changed.
    private volatile List<SettingEntry> entries = Collections.emptyList();
    private volatile List<BuiltInSetting> builtIns = Collections.emptyList();
    /**
     * If a setting changed since the entries were loaded, so their values and summaries are old.
     */
    private boolean entriesStale = true;
    /**
     * Search model documents of the entries, or null if not built since the entries were loaded.
     */
    @Nullable
    private List<AssistantLocalModel.SearchDocument> documents;
    private final AtomicInteger requestId = new AtomicInteger();
    @Nullable
    private Runnable pendingSearch;
    /**
     * The query of the search that runs or ran last, or null if it was canceled.
     */
    @Nullable
    private String searchedQuery;
    private boolean modelsPrepared;
    private volatile boolean closed;

    @Nullable
    private LinearLayout guideView;
    private TextView guideStatusView;
    private Button guideButton;
    private ImageView guideCloseButton;

    private final SharedPreferences.OnSharedPreferenceChangeListener enabledListener =
            (prefs, key) -> {
                entriesStale = true;
                if (SharedSettings.SETTINGS_AI_SEARCH_TYPE.key.equals(key)) {
                    SettingsAssistant.onTypeChanged(this);
                    updateSearchIcon();
                }
            };

    AssistantSearch(SettingsAssistantHost host) {
        this.host = host;
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(enabledListener);
        // After the settings screen started and collected its search items.
        handler.post(() -> AssistantCatalog.loadAiHintIdsInBackground(host, SEARCH_EXECUTOR));
        handler.postDelayed(this::indexSettings, INDEX_DELAY_MS);
    }

    void close() {
        closed = true;
        cancelSearch();
        handler.removeCallbacksAndMessages(null);
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(enabledListener);
    }

    private void updateSearchIcon() {
        BaseSearchViewController controller = host.getSearchController();
        if (controller != null) {
            controller.updateSearchIcon(true);
        }
    }

    boolean isClosed() {
        return closed;
    }

    /**
     * @return If the settings search is open.
     */
    boolean isSearchActive() {
        BaseSearchViewController controller = host.getSearchController();
        return controller != null && controller.isSearchActive();
    }

    // region Models

    /**
     * Reads the settings from the settings search. Reading the preferences must be done on the
     * main thread and takes a while, so it is done only once and after settings change.
     */
    private void loadEntries() {
        documents = null;
        entries = AssistantCatalog.loadEntries(host);
        builtIns = host.getBuiltInSettings();
        entriesStale = entries.isEmpty() && builtIns.isEmpty();
    }

    /**
     * Adds the settings to the index of the downloaded search model, if there is one, so search
     * is quick to start once the search opens.
     */
    void indexSettings() {
        Activity activity = host.getActivity();
        if (closed || activity == null || !SettingsAssistant.isEnabled()) {
            return;
        }
        List<AssistantLocalModel.SearchDocument> documents = buildDocuments();
        if (!documents.isEmpty()) {
            AssistantLocalModel.indexInBackground(
                    activity, documents, SettingsAssistant.INDEX_LISTENER);
        }
    }

    /**
     * @return The search model documents of the settings. Reuses the documents of the last call
     *         unless a setting changed since, so opening the search after the settings were
     *         indexed does not read the preferences again.
     */
    List<AssistantLocalModel.SearchDocument> buildDocuments() {
        if (entriesStale) {
            loadEntries();
        } else if (documents != null) {
            return documents;
        }
        List<AssistantLocalModel.SearchDocument> built =
                new ArrayList<>(entries.size() + builtIns.size());
        for (SettingEntry entry : entries) {
            built.add(new AssistantLocalModel.SearchDocument(entry.key,
                    AssistantLocalModel.buildDocumentText(
                            entry.title, AssistantKeywords.buildSearchText(entry))));
        }
        for (BuiltInSetting builtIn : builtIns) {
            if (!builtIn.title.isEmpty()) {
                built.add(new AssistantLocalModel.SearchDocument(builtIn.key,
                        AssistantLocalModel.buildDocumentText(
                                builtIn.title, AssistantKeywords.buildBuiltInSearchText(builtIn))));
            }
        }
        documents = Collections.unmodifiableList(built);
        return documents;
    }

    /**
     * Checks for Gemini Nano the first time the search opens, and otherwise starts the
     * downloaded search model.
     */
    private void prepareModels() {
        Activity activity = host.getActivity();
        if (modelsPrepared || activity == null) {
            return;
        }
        modelsPrepared = true;
        if (!SettingsAssistant.allowsGeminiNano()) {
            prepareLocalSearch();
            return;
        }
        AssistantModel.prepare(activity, new AssistantModel.StatusListener() {
            @Override
            public void onReady() {
                SettingsAssistant.setGeminiStatus(null);
                refreshGuide();
            }

            @Override
            public void onStatusMessage(String message) {
                SettingsAssistant.setGeminiStatus(message);
                refreshGuide();
            }

            @Override
            public void onUnavailable() {
                SettingsAssistant.setGeminiStatus(null);
                if (!SettingsAssistant.allowsLocalModel()) {
                    // Changes the type, which prepares the models again.
                    SettingsAssistant.onGeminiNanoUnavailable();
                    return;
                }
                prepareLocalSearch();
                refreshGuide();
            }
        });
    }

    /**
     * Prepares the models of a new AI search type. Gemini Nano is checked once the search opens.
     */
    void restartModels() {
        modelsPrepared = false;
        if (isSearchActive()) {
            prepareModels();
        } else {
            prepareLocalSearch();
        }
        refreshGuide();
    }

    /**
     * Starts the downloaded search model, or starts the download if it can run by itself.
     */
    void prepareLocalSearch() {
        Activity activity = host.getActivity();
        if (closed || activity == null || !SettingsAssistant.usesLocalModel()
                || AssistantLocalModel.isUnsupported()
                || AssistantLocalModel.isSearchFailed()) {
            return;
        }
        if (!AssistantLocalModel.isModelInstalled(activity)) {
            SettingsAssistant.startAutomaticDownloadIfAllowed(activity);
            return;
        }
        if (AssistantLocalModel.isSearchReady() || AssistantLocalModel.isSearchPreparing()) {
            return;
        }
        AssistantLocalModel.prepareSearch(
                activity, buildDocuments(), SettingsAssistant.PREPARE_LISTENER);
    }

    // endregion

    @Override
    public boolean isEnabled() {
        return SettingsAssistant.isEnabled();
    }

    @Override
    public boolean isGuideDismissed() {
        return SettingsAssistant.isGuideDismissed();
    }

    // region Guide

    @Nullable
    @Override
    public View getHistoryHeaderView() {
        if (closed || !SettingsAssistant.isEnabled()) {
            return null;
        }
        prepareModels();
        return updateGuide() ? guideView : null;
    }

    void refreshGuide() {
        if (guideView != null && !closed) {
            updateGuide();
        }
    }

    /**
     * @return If the guide is shown.
     */
    private boolean updateGuide() {
        Activity activity = host.getActivity();
        if (activity == null) {
            return false;
        }
        if (guideView == null) {
            createGuideView(activity);
        }
        GuideStatus status = getGuideStatus(activity);
        boolean dismissed = SettingsAssistant.isGuideDismissed();
        boolean show = SettingsAssistant.isEnabled() && (!dismissed || status.busy);

        guideStatusView.setText(status.text);
        guideStatusView.setVisibility(status.text != null ? View.VISIBLE : View.GONE);
        guideButton.setText(status.buttonText);
        Runnable buttonAction = status.buttonAction;
        guideButton.setOnClickListener(buttonAction != null
                ? v -> buttonAction.run()
                : null);
        guideButton.setVisibility(status.buttonText != null ? View.VISIBLE : View.GONE);
        // Once closed, the card only comes back while something is busy, and then can't be closed.
        guideCloseButton.setVisibility(dismissed ? View.GONE : View.VISIBLE);
        guideView.setVisibility(show ? View.VISIBLE : View.GONE);
        return show;
    }

    private GuideStatus getGuideStatus(Activity activity) {
        GuideStatus status = new GuideStatus();
        String geminiStatus = SettingsAssistant.getGeminiStatus();
        if (geminiStatus != null) {
            status.text = geminiStatus;
            status.busy = true;
        } else if (!SettingsAssistant.usesLocalModel()) {
            // Gemini Nano is ready, or its check has not finished.
            return status;
        } else if (AssistantLocalModel.isUnsupported()) {
            status.text = str("morphe_settings_assistant_unavailable");
        } else if (AssistantLocalModel.isDownloading()) {
            status.text = AssistantLocalModel.isDownloadVerifying()
                    ? str("morphe_settings_assistant_model_verifying")
                    : String.format(Locale.getDefault(),
                            str("morphe_settings_assistant_model_downloading"),
                            Math.max(0, AssistantLocalModel.getDownloadPercent()));
            status.buttonText = str("morphe_settings_assistant_model_cancel");
            status.buttonAction = SettingsAssistant::cancelDownload;
            status.busy = true;
        } else if (AssistantLocalModel.isSearchFailed()) {
            status.text = str("morphe_settings_assistant_model_failed");
        } else if (AssistantLocalModel.getSearchPreparePercent() >= 0) {
            status.text = String.format(Locale.getDefault(),
                    str("morphe_settings_assistant_model_indexing"),
                    AssistantLocalModel.getSearchPreparePercent());
        } else if (AssistantLocalModel.isSearchPreparing()) {
            status.text = str("morphe_settings_assistant_model_loading");
        } else if (!AssistantLocalModel.isModelInstalled(activity)) {
            String error = SettingsAssistant.getDownloadError();
            status.text = error != null
                    ? error
                    : str("morphe_settings_assistant_unavailable_download");
            status.buttonText = str("morphe_settings_assistant_model_download");
            status.buttonAction = this::showDownloadDialog;
        }
        return status;
    }

    private void createGuideView(Context context) {
        LinearLayout card = buildBannerCard(context, null);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp4);
        card.setLayoutParams(params);

        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        int iconSize = Dim.dp24;
        ImageView sparkle = new ImageView(context);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconParams.setMarginEnd(Dim.dp(14));
        sparkle.setLayoutParams(iconParams);
        sparkle.setImageDrawable(new SparkleDrawable());
        titleRow.addView(sparkle);
        TextView titleView = new TextView(context);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleView.setText(str("morphe_settings_assistant_title"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        setTextColor(titleView, host.getTextColor());
        titleRow.addView(titleView);

        guideCloseButton = new ImageView(context);
        int closeSize = Dim.dp32;
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(closeSize, closeSize);
        // Centered on the title, with a touch area larger than the row and the card padding,
        // so the row keeps the height of the icon and the X lines up with the text edge.
        closeParams.topMargin = (iconSize - closeSize) / 2;
        closeParams.bottomMargin = (iconSize - closeSize) / 2;
        closeParams.setMarginEnd(-Dim.dp10);
        guideCloseButton.setLayoutParams(closeParams);
        int closeColor = host.getSecondaryTextColor();
        guideCloseButton.setImageDrawable(new CloseDrawable(closeColor != 0 ? closeColor : Color.GRAY));
        // Dimmer than the summary, so the X doesn't draw the eye away from the guide.
        guideCloseButton.setAlpha(0.6f);
        guideCloseButton.setContentDescription(str("morphe_settings_close"));
        guideCloseButton.setOnClickListener(v -> {
            SettingsAssistant.dismissGuide();
            updateGuide();
        });
        titleRow.addView(guideCloseButton);
        card.addView(titleRow);

        card.addView(buildSubTextView(context, SettingsAssistant.getGuideSummary(), Dim.dp8));
        String inputHint = host.getInputHint();
        if (!inputHint.isEmpty()) {
            card.addView(buildSubTextView(context, inputHint, 0));
        }

        guideStatusView = new TextView(context);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = Dim.dp8;
        guideStatusView.setLayoutParams(statusParams);
        guideStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(guideStatusView, host.getTextColor());
        card.addView(guideStatusView);

        guideButton = new Button(context, null, android.R.attr.borderlessButtonStyle);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = Dim.dp4;
        guideButton.setLayoutParams(buttonParams);
        guideButton.setAllCaps(false);
        guideButton.setMinimumHeight(0);
        guideButton.setMinimumWidth(0);
        guideButton.setPaddingRelative(0, Dim.dp4, Dim.dp8, Dim.dp4);
        guideButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        setTextColor(guideButton, host.getAccentColor());
        card.addView(guideButton);

        guideView = card;
    }

    private void showDownloadDialog() {
        Activity activity = host.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        String size = AssistantLocalModel.formatSize(
                activity, AssistantLocalModel.getDownloadSizeBytes());
        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_settings_assistant_model_download_title"))
                .setMessage(String.format(Locale.getDefault(),
                        str("morphe_settings_assistant_model_download_message"), size))
                .setOkButton(str("morphe_settings_assistant_model_download_confirm"),
                        () -> SettingsAssistant.startManualDownload(activity))
                .setCancelButton()
                .show();
    }

    // endregion

    // region Queries

    @Override
    public void onQueryChanged(String query, boolean submitted) {
        if (submitted && query.equals(searchedQuery)) {
            // Already searched or searching while typing.
            return;
        }
        cancelSearch();
        if (closed || query.isEmpty() || !SettingsAssistant.isEnabled()) {
            return;
        }
        if (submitted) {
            runSearch(query);
        } else {
            Runnable search = () -> {
                pendingSearch = null;
                runSearch(query);
            };
            pendingSearch = search;
            handler.postDelayed(search, TYPING_PAUSE_MS);
        }
    }

    @Override
    public void onSearchClosed() {
        cancelSearch();
    }

    /**
     * Stops the search that waits for typing to pause and the search that runs, so only one
     * search runs at a time.
     */
    private void cancelSearch() {
        if (pendingSearch != null) {
            handler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
        searchedQuery = null;
        requestId.incrementAndGet();
        AssistantModel.cancelReply();
        AssistantLocalModel.cancelSearch();
    }

    private void runSearch(String query) {
        searchedQuery = query;
        if (entriesStale) {
            loadEntries();
        }
        if (entries.isEmpty() && builtIns.isEmpty()) {
            return;
        }
        final int reqId = requestId.incrementAndGet();
        if (AssistantModel.isReady()) {
            showLoading(query, str("morphe_settings_assistant_suggestions"));
            runModelQuery(query, reqId);
        } else if (AssistantLocalModel.isSearchReady()) {
            runLocalSearch(query, reqId);
        } else {
            runKeywordSearch(query, reqId, false);
        }
    }

    private boolean isCurrent(int reqId) {
        return reqId == requestId.get() && !closed;
    }

    /**
     * Runs work on the search thread, and the UI update it returns on the main thread, unless
     * the search was replaced meanwhile.
     */
    private void runInBackground(int reqId, Supplier<Runnable> work) {
        SEARCH_EXECUTOR.execute(() -> {
            if (!isCurrent(reqId)) {
                return;
            }
            Runnable update;
            try {
                update = work.get();
            } catch (Exception ex) {
                Logger.printException(() -> "runInBackground failure", ex);
                return;
            }
            Utils.runOnMainThread(() -> {
                if (isCurrent(reqId)) {
                    update.run();
                }
            });
        });
    }

    /**
     * @param modelPath If Gemini Nano was asked first, so it can reply if nothing fits.
     */
    private void runKeywordSearch(String query, int reqId, boolean modelPath) {
        runInBackground(reqId, () -> buildKeywordResults(query, reqId, modelPath));
    }

    private void runModelQuery(String query, int reqId) {
        Activity activity = host.getActivity();
        runInBackground(reqId, () -> {
            String pageMap = AssistantCatalog.getPageMap(entries, builtIns, host.getAppName());
            Map<String, String> pageTitles = AssistantModel.parsePageTitles(pageMap);
            String routePrompt = AssistantModel.buildRoutePrompt(
                    host.getAppName(), pageMap, query, !builtIns.isEmpty());
            return () -> AssistantModel.generateSteady(activity, routePrompt,
                    new AssistantModel.TextReplyListener() {
                        @Override
                        public void onReply(String replyText) {
                            if (isCurrent(reqId)) {
                                runInBackground(reqId, () ->
                                        handleRouteReply(query, reqId, pageTitles, replyText));
                            }
                        }

                        @Override
                        public void onError() {
                            if (isCurrent(reqId)) {
                                runKeywordSearch(query, reqId, false);
                            }
                        }
                    });
        });
    }

    /**
     * Runs on the search thread.
     */
    private Runnable handleRouteReply(
            String query, int reqId, Map<String, String> pageTitles, String replyText) {
        List<BuiltInSetting> keywordBuiltIns =
                AssistantKeywords.matchBuiltIns(host, builtIns, query);
        // The page map has no AI hints, so the model can't know a page that only a hint describes.
        List<SettingEntry> hintMatches = AssistantKeywords.findHintMatches(host, entries, query);
        if (hintMatches.isEmpty() && AssistantModel.isOffTopicReply(replyText)) {
            if (!keywordBuiltIns.isEmpty()) {
                return buildModelFallbackResults(query, reqId, toBuiltInMatches(keywordBuiltIns));
            }
            return () -> runQuipQuery(query, reqId, 0);
        }
        List<String> chosenPages = AssistantModel.parsePageIds(pageTitles, replyText);
        if (chosenPages.isEmpty() && hintMatches.isEmpty()) {
            return buildModelFallbackResults(query, reqId, toBuiltInMatches(keywordBuiltIns));
        }
        CandidateBundle bundle = buildCandidateDetails(
                query, hintMatches, chosenPages, keywordBuiltIns);
        if (bundle.details.isEmpty() || bundle.keys.isEmpty()) {
            return buildModelFallbackResults(query, reqId, toBuiltInMatches(keywordBuiltIns));
        }
        String detailPrompt = AssistantModel.buildDetailPrompt(
                host.getAppName(), bundle.details, query, bundle.hasBuiltIns);
        String firstPageTitle = chosenPages.isEmpty() ? null : pageTitles.get(chosenPages.get(0));
        return () -> {
            if (firstPageTitle != null && !firstPageTitle.isEmpty()) {
                showLoading(query, String.format(Locale.getDefault(),
                        str("morphe_settings_assistant_looking"), firstPageTitle));
            }
            runDetailQuery(query, reqId, bundle, detailPrompt, keywordBuiltIns);
        };
    }

    private void runDetailQuery(String query, int reqId, CandidateBundle bundle,
                                String detailPrompt, List<BuiltInSetting> keywordBuiltIns) {
        AssistantModel.generateSteady(host.getActivity(), detailPrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (isCurrent(reqId)) {
                    runInBackground(reqId, () ->
                            handleDetailReply(query, reqId, bundle, keywordBuiltIns, replyText));
                }
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    runKeywordSearch(query, reqId, true);
                }
            }
        });
    }

    /**
     * Runs on the search thread.
     */
    private Runnable handleDetailReply(String query, int reqId, CandidateBundle bundle,
                                       List<BuiltInSetting> keywordBuiltIns, String replyText) {
        if (AssistantModel.isOffTopicReply(replyText)) {
            if (!keywordBuiltIns.isEmpty()) {
                return buildModelFallbackResults(query, reqId, toBuiltInMatches(keywordBuiltIns));
            }
            return () -> runQuipQuery(query, reqId, 0);
        }
        AssistantModel.ModelReply reply = AssistantModel.parseModelReply(
                host, entries, builtIns, bundle.keys, query, replyText);
        List<BuiltInMatch> builtInMatches = !reply.builtIns().isEmpty()
                ? reply.builtIns()
                : toBuiltInMatches(keywordBuiltIns);
        List<MatchResult> exact = reply.exactMatches();
        List<MatchResult> partial = reply.partialMatches();
        if (exact.isEmpty() && partial.isEmpty() && !bundle.hintMatches.isEmpty()) {
            // Gemini Nano often breaks the reply format, even if it understood the request.
            partial = new ArrayList<>();
            for (SettingEntry entry : bundle.hintMatches) {
                partial.add(new MatchResult(entry, null));
            }
        }
        if (exact.isEmpty() && partial.isEmpty()) {
            return buildModelFallbackResults(query, reqId, builtInMatches);
        }
        if (!exact.isEmpty()) {
            exact = AssistantKeywords.addLinkedSettings(entries, exact);
        }
        List<MatchResult> looseCandidates = new ArrayList<>(partial);
        looseCandidates.addAll(
                AssistantKeywords.selectMoreKeywords(host, entries, query, null, false));
        List<MatchResult> loose = AssistantKeywords.filterOutSeen(exact, looseCandidates);
        List<MatchResult> exactResults = exact;
        return () -> renderResults(query, exactResults, loose, builtInMatches, true);
    }

    /**
     * Shows the settings closest in meaning to the query, then the ones keyword search finds.
     */
    private void runLocalSearch(String query, int reqId) {
        AssistantLocalModel.search(query, new AssistantLocalModel.SearchListener() {
            @Override
            public void onResults(List<AssistantLocalModel.SearchHit> hits) {
                if (isCurrent(reqId)) {
                    runInBackground(reqId, () -> buildLocalResults(query, hits));
                }
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    runKeywordSearch(query, reqId, false);
                }
            }
        });
    }

    /**
     * Runs on the search thread.
     */
    private Runnable buildLocalResults(String query, List<AssistantLocalModel.SearchHit> hits) {
        Logger.printDebug(() -> formatTopLocalHits(query, hits));
        Map<String, SettingEntry> entriesByKey = new HashMap<>();
        for (SettingEntry entry : entries) {
            entriesByKey.put(entry.key, entry);
        }
        Map<String, BuiltInSetting> builtInsByKey = new HashMap<>();
        for (BuiltInSetting builtIn : builtIns) {
            builtInsByKey.put(builtIn.key, builtIn);
        }

        List<MatchResult> goodHits = new ArrayList<>();
        List<MatchResult> looseHits = new ArrayList<>();
        List<BuiltInMatch> builtInMatches = new ArrayList<>();
        Set<String> seenBuiltInKeys = new HashSet<>();

        for (AssistantLocalModel.SearchHit hit : hits) {
            if (hit.key().startsWith(BuiltInSetting.KEY_PREFIX)) {
                BuiltInSetting builtIn = builtInsByKey.get(hit.key());
                if (builtIn != null
                        && hit.score() >= LOCAL_SEARCH_MIN_SCORE
                        && builtInMatches.size() < AssistantKeywords.MAX_BUILTIN_RESULTS
                        && seenBuiltInKeys.add(builtIn.key)) {
                    builtInMatches.add(new BuiltInMatch(builtIn, null));
                }
                continue;
            }
            SettingEntry entry = entriesByKey.get(hit.key());
            if (entry == null) {
                continue;
            }
            if (hit.score() >= LOCAL_SEARCH_GOOD_SCORE) {
                goodHits.add(new MatchResult(entry, null));
            } else if (hit.score() >= LOCAL_SEARCH_MIN_SCORE) {
                looseHits.add(new MatchResult(entry, null));
            }
        }
        for (BuiltInSetting kw : AssistantKeywords.matchBuiltIns(host, builtIns, query)) {
            if (builtInMatches.size() >= AssistantKeywords.MAX_BUILTIN_RESULTS) {
                break;
            }
            if (seenBuiltInKeys.add(kw.key)) {
                builtInMatches.add(new BuiltInMatch(kw, null));
            }
        }

        List<KeywordCandidate> scored =
                AssistantKeywords.scoreKeywordCandidates(host, entries, query);
        // Every query has a closest setting, so a weak match with no keyword or app word
        // is taken as a request that has nothing to do with the app.
        AssistantLocalModel.SearchHit bestModHit = null;
        for (AssistantLocalModel.SearchHit hit : hits) {
            if (!hit.key().startsWith(BuiltInSetting.KEY_PREFIX)) {
                bestModHit = hit;
                break;
            }
        }
        boolean weak = bestModHit == null || bestModHit.score() < LOCAL_SEARCH_MIN_SCORE;
        if ((bestModHit == null || (weak && scored.isEmpty()
                && !AssistantKeywords.hasAppWord(host, query)))
                && builtInMatches.isEmpty()) {
            return () -> showOffTopic(query);
        }

        int split = Math.min(AssistantKeywords.MAX_RESULTS, goodHits.size());
        List<MatchResult> exact = split > 0
                ? AssistantKeywords.addLinkedSettings(entries, goodHits.subList(0, split))
                : Collections.emptyList();
        List<MatchResult> more = new ArrayList<>();
        for (int i = split; i < goodHits.size() && more.size() < LOCAL_SEARCH_MORE_RESULTS; i++) {
            more.add(goodHits.get(i));
        }
        for (int i = 0; i < looseHits.size() && more.size() < LOCAL_SEARCH_MORE_RESULTS; i++) {
            more.add(looseHits.get(i));
        }
        boolean weakOnly = exact.isEmpty() && more.isEmpty()
                && AssistantKeywords.selectTopKeywords(scored).isEmpty()
                && !scored.isEmpty();
        more.addAll(AssistantKeywords.selectMoreKeywords(host, entries, query, scored, weakOnly));
        List<MatchResult> loose = AssistantKeywords.filterOutSeen(exact, more);
        return () -> renderResults(query, exact, loose, builtInMatches, true);
    }

    private static String formatTopLocalHits(String query, List<AssistantLocalModel.SearchHit> hits) {
        StringBuilder sb = new StringBuilder("Local search \"").append(query).append("\":");
        int count = Math.min(3, hits.size());
        for (int i = 0; i < count; i++) {
            AssistantLocalModel.SearchHit hit = hits.get(i);
            sb.append(' ').append(hit.key()).append('=')
                    .append(String.format(Locale.US, "%.3f", hit.score()));
        }
        return sb.toString();
    }

    private void runQuipQuery(String query, int reqId, int attempt) {
        boolean includeRecent = attempt < 2;
        String quipPrompt = AssistantModel.buildQuipPrompt(query, includeRecent);

        AssistantModel.generateQuip(host.getActivity(), quipPrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (!isCurrent(reqId)) {
                    return;
                }
                String quip = AssistantModel.parseQuipReply(replyText, includeRecent);
                if (quip.isEmpty()) {
                    handleQuipFailure(query, reqId, attempt);
                    return;
                }
                AssistantModel.recordRecentQuip(quip);
                showQuip(query, quip);
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    handleQuipFailure(query, reqId, attempt);
                }
            }
        });
    }

    private void handleQuipFailure(String query, int reqId, int attempt) {
        if (attempt < 2) {
            runQuipQuery(query, reqId, attempt + 1);
            return;
        }
        showOffTopic(query);
    }

    private CandidateBundle buildCandidateDetails(
            String query, List<SettingEntry> hintMatches, List<String> chosenPages,
            List<BuiltInSetting> keywordBuiltIns) {
        List<SettingEntry> ordered = new ArrayList<>(hintMatches);
        Set<String> seenKeys = new HashSet<>();
        for (SettingEntry entry : hintMatches) {
            seenKeys.add(entry.key);
        }

        for (String chosenId : chosenPages) {
            int slash = chosenId.indexOf('/');
            String pageId = slash >= 0 ? chosenId.substring(0, slash) : chosenId;
            String groupId = slash >= 0 ? chosenId : null;
            for (SettingEntry entry : entries) {
                if (!pageId.equals(entry.pageId)) {
                    continue;
                }
                if (groupId != null && !groupId.equals(entry.groupId)) {
                    continue;
                }
                if (seenKeys.add(entry.key)) {
                    ordered.add(entry);
                }
            }
        }

        int pageEntryCount = ordered.size();
        for (int i = 0; i < pageEntryCount; i++) {
            for (SettingEntry linked : AssistantCatalog.findLinkedEntries(ordered.get(i), entries)) {
                if (seenKeys.add(linked.key)) {
                    ordered.add(linked);
                }
            }
        }

        for (MatchResult kw : AssistantKeywords.rankByKeywords(
                host, entries, query)) {
            if (seenKeys.add(kw.entry().key)) {
                ordered.add(kw.entry());
            }
        }

        String appName = host.getAppName();
        StringBuilder sb = new StringBuilder();
        Set<String> includedKeys = new HashSet<>();
        for (SettingEntry entry : ordered) {
            String detail = AssistantCatalog.getSettingDetail(entry, entries, appName);
            if (cannotAppendDetailBlock(sb, detail)) {
                break;
            }
            includedKeys.add(entry.key);
        }

        boolean hasBuiltIns = false;
        if (!builtIns.isEmpty()) {
            boolean builtInRouted = chosenPages.contains(AssistantCatalog.BUILTIN_PAGE_ID);
            List<BuiltInSetting> candidateBuiltIns = builtInRouted ? builtIns : keywordBuiltIns;
            for (BuiltInSetting builtIn : candidateBuiltIns) {
                if (!seenKeys.add(builtIn.key)) {
                    continue;
                }
                String detail = AssistantCatalog.getBuiltInDetail(builtIn);
                if (cannotAppendDetailBlock(sb, detail)) {
                    break;
                }
                includedKeys.add(builtIn.key);
                hasBuiltIns = true;
            }
        }
        return new CandidateBundle(sb.toString(), includedKeys, hasBuiltIns, hintMatches);
    }

    /**
     * Appends {@code detail} to {@code sb} if it fits within {@link AssistantModel#MAX_DETAIL_CHARS},
     * returning {@code true} if appending it would exceed the limit.
     */
    private static boolean cannotAppendDetailBlock(StringBuilder sb, String detail) {
        if (detail.isEmpty()) {
            return false;
        }
        boolean hasPrevious = Utils.isNotEmpty(sb);
        int extra = hasPrevious ? 2 + detail.length() : detail.length();
        if (hasPrevious && sb.length() + extra > AssistantModel.MAX_DETAIL_CHARS) {
            return true;
        }
        if (hasPrevious) {
            sb.append("\n\n");
        }
        sb.append(detail);
        return false;
    }

    /**
     * Runs on the search thread.
     */
    private Runnable buildModelFallbackResults(
            String query, int reqId, List<BuiltInMatch> builtInMatches) {
        List<KeywordCandidate> scored = AssistantKeywords.scoreKeywordCandidates(host, entries, query);
        if (scored.isEmpty() && builtInMatches.isEmpty() && !AssistantKeywords.hasAppWord(host, query)) {
            return () -> runQuipQuery(query, reqId, 0);
        }
        boolean weakOnly = AssistantKeywords.selectTopKeywords(scored).isEmpty() && !scored.isEmpty();
        List<MatchResult> loose = AssistantKeywords.selectMoreKeywords(
                host, entries, query, scored, weakOnly);
        return () -> renderResults(query, Collections.emptyList(), loose, builtInMatches, true);
    }

    /**
     * Runs on the search thread.
     *
     * @param modelPath If Gemini Nano was asked first, so it can reply if nothing fits.
     */
    private Runnable buildKeywordResults(String query, int reqId, boolean modelPath) {
        List<KeywordCandidate> scored = AssistantKeywords.scoreKeywordCandidates(host, entries, query);
        List<MatchResult> top = AssistantKeywords.selectTopKeywords(scored);
        List<BuiltInMatch> builtInMatches =
                toBuiltInMatches(AssistantKeywords.matchBuiltIns(host, builtIns, query));
        boolean weakOnly = top.isEmpty() && !scored.isEmpty();
        if (top.isEmpty() && scored.isEmpty() && builtInMatches.isEmpty()
                && !AssistantKeywords.hasAppWord(host, query)) {
            if (modelPath) {
                return () -> runQuipQuery(query, reqId, 0);
            }
            return () -> showOffTopic(query);
        }
        if (weakOnly) {
            int split = Math.min(AssistantKeywords.MAX_RESULTS, scored.size());
            top = AssistantKeywords.toMatchResults(scored, split, false);
        }
        List<MatchResult> topResults = AssistantKeywords.addLinkedSettings(entries, top);
        List<MatchResult> more = AssistantKeywords.filterOutSeen(topResults,
                AssistantKeywords.selectMoreKeywords(host, entries, query, scored, weakOnly));
        return () -> renderResults(query, topResults, more, builtInMatches, modelPath);
    }

    private static List<BuiltInMatch> toBuiltInMatches(List<BuiltInSetting> list) {
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        List<BuiltInMatch> matches = new ArrayList<>(list.size());
        for (BuiltInSetting setting : list) {
            matches.add(new BuiltInMatch(setting, null));
        }
        return matches;
    }

    // endregion

    // region Results

    private void showRows(String query, List<Row> rows) {
        BaseSearchViewController controller = host.getSearchController();
        if (controller != null && !closed) {
            controller.showAssistantRows(query, rows);
        }
    }

    private void showLoading(String query, String text) {
        Activity activity = host.getActivity();
        if (activity != null) {
            showRows(query, Collections.singletonList(Row.view(buildHeader(activity, text, true))));
        }
    }

    /**
     * @param ai If a model found the settings, rather than keyword ranking.
     */
    private void renderResults(
            String query,
            List<MatchResult> exactMatches,
            List<MatchResult> looseMatches,
            List<BuiltInMatch> builtInMatches,
            boolean ai) {
        Activity activity = host.getActivity();
        if (activity == null) {
            return;
        }
        List<Row> rows = new ArrayList<>();
        rows.add(Row.view(buildHeader(activity, str(ai
                ? "morphe_settings_assistant_suggestions"
                : "morphe_settings_assistant_best_matches"), false)));
        final boolean onlyLooseMatches = exactMatches.isEmpty() && builtInMatches.isEmpty()
                && !looseMatches.isEmpty();
        if (onlyLooseMatches) {
            // Show the loose matches as the suggestions, instead of a no match banner
            // above settings that may be what the user wants.
            addSettingRows(activity, rows, looseMatches);
            showRows(query, rows);
            return;
        }
        if (exactMatches.isEmpty()) {
            if (builtInMatches.isEmpty()) {
                rows.add(Row.view(wrapBanner(
                        buildBannerCard(activity, str("morphe_settings_assistant_no_match")))));
            } else {
                addBuiltInRows(activity, rows, builtInMatches);
            }
        } else {
            addSettingRows(activity, rows, exactMatches);
            addBuiltInRows(activity, rows, builtInMatches);
        }
        if (!looseMatches.isEmpty()) {
            rows.add(Row.view(buildHeader(activity, str("morphe_settings_assistant_more"), false)));
            addSettingRows(activity, rows, looseMatches);
        }
        showRows(query, rows);
    }

    private void addSettingRows(Activity activity, List<Row> rows, List<MatchResult> matches) {
        for (MatchResult match : matches) {
            rows.add(Row.setting(match.entry().searchItem));
            if (match.reason() != null && !match.reason().isEmpty()) {
                rows.add(Row.view(buildReasonView(activity, match.reason())));
            }
        }
    }

    private void addBuiltInRows(
            Activity activity, List<Row> rows, List<BuiltInMatch> builtInMatches) {
        if (builtInMatches.isEmpty()) {
            return;
        }
        String headerFmt = str("morphe_settings_assistant_builtin_header");
        String header = !headerFmt.isEmpty()
                ? String.format(Locale.getDefault(), headerFmt, host.getAppName())
                : "";
        rows.add(Row.view(buildHeader(activity, header, false)));
        for (BuiltInMatch builtIn : builtInMatches) {
            rows.add(Row.view(buildBuiltInRow(activity, builtIn)));
        }
        rows.add(Row.view(buildBuiltInHelpView(activity)));
    }

    private View buildBuiltInRow(Context context, BuiltInMatch match) {
        BuiltInSetting setting = match.setting();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPaddingRelative(Dim.dp16, Dim.dp(12), Dim.dp16, Dim.dp(12));
        row.setMinimumHeight(Dim.dp48);
        row.setClickable(true);
        row.setFocusable(true);
        int selectableBg = ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackground);
        if (selectableBg != 0) {
            row.setBackgroundResource(selectableBg);
        }
        String openCd = str("morphe_settings_assistant_builtin_open_cd");
        if (!openCd.isEmpty()) {
            row.setContentDescription(String.format(
                    Locale.getDefault(), openCd, setting.title, host.getAppName()));
        }
        row.setOnClickListener(v -> {
            if (setting.open != null) {
                setting.open.run();
            }
        });

        TextView titleView = new TextView(context);
        ThemeUtils.setThemeTextStyle(
                titleView, android.R.attr.textAppearanceMedium, android.R.attr.textColorPrimary);
        titleView.setText(setting.title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        setTextColor(titleView, host.getTextColor());
        row.addView(titleView);

        if (!setting.path.isEmpty()) {
            row.addView(buildSubTextView(context, setting.path, Dim.dp2));
        }
        if (!setting.does.isEmpty()) {
            row.addView(buildSubTextView(context, setting.does, Dim.dp2));
        }
        if (match.reason() != null && !match.reason().isEmpty()) {
            row.addView(buildSubTextView(context, match.reason(), Dim.dp4));
        }
        return row;
    }

    private TextView buildSubTextView(Context context, String text, int topMargin) {
        TextView view = new TextView(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        view.setLayoutParams(params);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(view, host.getSecondaryTextColor());
        return view;
    }

    private View buildBuiltInHelpView(Context context) {
        TextView helpView = new TextView(context);
        helpView.setPaddingRelative(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp16);
        String helpFmt = str("morphe_settings_assistant_builtin_help");
        helpView.setText(!helpFmt.isEmpty()
                ? String.format(Locale.getDefault(), helpFmt, host.getAppName())
                : "");
        helpView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(helpView, host.getSecondaryTextColor());
        return helpView;
    }

    /**
     * A search with nothing to do with the app shows no AI rows, only the keyword results.
     */
    private void showOffTopic(String query) {
        showRows(query, Collections.emptyList());
    }

    private void showQuip(String query, String quip) {
        Activity activity = host.getActivity();
        if (activity == null) {
            return;
        }
        LinearLayout banner = buildBannerCard(activity, quip);
        banner.addView(buildSubTextView(activity, host.getOffTopicNote(), Dim.dp(6)));
        showRows(query, Collections.singletonList(Row.view(wrapBanner(banner))));
    }

    private View buildHeader(Context context, String text, boolean loading) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp4);

        int iconSize = Dim.dp(18);
        ImageView sparkle = new ImageView(context);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconParams.setMarginEnd(Dim.dp8);
        sparkle.setLayoutParams(iconParams);
        sparkle.setImageDrawable(new SparkleDrawable());
        header.addView(sparkle);

        TextView textView = new TextView(context);
        textView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        textView.setText(text);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        textView.setTypeface(textView.getTypeface(), Typeface.BOLD);
        setTextColor(textView, host.getAccentColor());
        header.addView(textView);

        if (loading) {
            int progressSize = Dim.dp(18);
            ProgressBar progress = new ProgressBar(context);
            progress.setLayoutParams(new LinearLayout.LayoutParams(progressSize, progressSize));
            progress.setIndeterminate(true);
            header.addView(progress);
        }
        return header;
    }

    private View buildReasonView(Context context, String reason) {
        TextView reasonView = new TextView(context);
        reasonView.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp8);
        reasonView.setText(reason);
        reasonView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(reasonView, host.getSecondaryTextColor());
        return reasonView;
    }

    private LinearLayout buildBannerCard(Context context, @Nullable String titleText) {
        LinearLayout banner = new LinearLayout(context);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPaddingRelative(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        banner.setBackground(SettingsAssistant.buildTintedBackground(host));

        if (titleText != null && !titleText.isEmpty()) {
            TextView titleView = new TextView(context);
            titleView.setText(titleText);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            setTextColor(titleView, host.getTextColor());
            banner.addView(titleView);
        }
        return banner;
    }

    /**
     * List rows ignore margins, so a banner in the results gets its space from a wrapper.
     */
    private static View wrapBanner(View banner) {
        FrameLayout wrapper = new FrameLayout(banner.getContext());
        wrapper.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
        wrapper.addView(banner);
        return wrapper;
    }

    private static void setTextColor(TextView view, int color) {
        if (color != 0) {
            view.setTextColor(color);
        }
    }

    // endregion
}
