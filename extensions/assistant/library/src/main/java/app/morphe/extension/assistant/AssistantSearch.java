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

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.KeywordCandidate;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.settings.search.SearchAssistant;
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
    /**
     * Next closest settings shown under the best results.
     */
    private static final int LOCAL_SEARCH_MORE_RESULTS = 5;
    /**
     * A query this long is searched once typing pauses. Shorter queries are usually words the
     * settings search finds by itself, and are searched only when submitted.
     */
    private static final int MIN_WORDS_WHILE_TYPING = 3;
    private static final long TYPING_PAUSE_MS = 600;
    /**
     * Settings are indexed this long after the settings open, once the settings search has
     * collected them.
     */
    private static final long INDEX_DELAY_MS = 1000;

    private static final class CandidateBundle {
        final String details;
        final Set<String> keys;

        CandidateBundle(String details, Set<String> keys) {
            this.details = details;
            this.keys = keys;
        }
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
         * If the guide is shown even after its first days, such as while something downloads.
         */
        boolean important;
    }

    final SettingsAssistantHost host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private List<SettingEntry> entries = Collections.emptyList();
    private int requestId;
    @Nullable
    private Runnable pendingSearch;
    private boolean modelsPrepared;
    private boolean closed;
    /**
     * Queries counted for {@link SettingsAssistant#onAiSearchDone()}, so a query searched while
     * typing and again when submitted counts once.
     */
    private final Set<String> countedQueries = new HashSet<>();

    @Nullable
    private LinearLayout guideView;
    private TextView guideStatusView;
    private Button guideButton;

    private final SharedPreferences.OnSharedPreferenceChangeListener enabledListener =
            (prefs, key) -> {
                if (SharedSettings.SETTINGS_AI_SEARCH.key.equals(key)) {
                    SettingsAssistant.onEnabledChanged(this);
                }
            };

    AssistantSearch(SettingsAssistantHost host) {
        this.host = host;
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(enabledListener);
        handler.postDelayed(this::indexSettings, INDEX_DELAY_MS);
    }

    void close() {
        closed = true;
        requestId++;
        handler.removeCallbacksAndMessages(null);
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(enabledListener);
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

    List<AssistantLocalModel.SearchDocument> buildDocuments() {
        entries = AssistantCatalog.loadEntries(host);
        List<AssistantLocalModel.SearchDocument> documents = new ArrayList<>(entries.size());
        for (SettingEntry entry : entries) {
            documents.add(new AssistantLocalModel.SearchDocument(entry.key,
                    AssistantLocalModel.buildDocumentText(
                            entry.title, AssistantKeywords.buildSearchText(entry))));
        }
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
                prepareLocalSearch();
                refreshGuide();
            }
        });
    }

    /**
     * Starts the downloaded search model, or starts the download if it can run by itself.
     */
    void prepareLocalSearch() {
        Activity activity = host.getActivity();
        if (closed || activity == null || !SettingsAssistant.isEnabled()
                || !AssistantModel.isUnavailable()
                || !AssistantLocalModel.isSupported()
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
        boolean show = SettingsAssistant.isEnabled()
                && (status.important || SettingsAssistant.isGuidePeriod());

        guideStatusView.setText(status.text);
        guideStatusView.setVisibility(status.text != null ? View.VISIBLE : View.GONE);
        guideButton.setText(status.buttonText);
        guideButton.setOnClickListener(status.buttonAction != null
                ? v -> status.buttonAction.run()
                : null);
        guideButton.setVisibility(status.buttonText != null ? View.VISIBLE : View.GONE);
        guideView.setVisibility(show ? View.VISIBLE : View.GONE);
        return show;
    }

    private GuideStatus getGuideStatus(Activity activity) {
        GuideStatus status = new GuideStatus();
        String geminiStatus = SettingsAssistant.getGeminiStatus();
        if (geminiStatus != null) {
            status.text = geminiStatus;
            status.important = true;
        } else if (!AssistantModel.isUnavailable()) {
            // Gemini Nano is ready, or its check has not finished.
            return status;
        } else if (!AssistantLocalModel.isSupported()) {
            status.text = str("morphe_settings_assistant_unavailable");
        } else if (AssistantLocalModel.isDownloading()) {
            status.text = AssistantLocalModel.isDownloadVerifying()
                    ? str("morphe_settings_assistant_model_verifying")
                    : String.format(Locale.getDefault(),
                            str("morphe_settings_assistant_model_downloading"),
                            Math.max(0, AssistantLocalModel.getDownloadPercent()));
            status.buttonText = str("morphe_settings_assistant_model_cancel");
            status.buttonAction = SettingsAssistant::cancelDownload;
            status.important = true;
        } else if (AssistantLocalModel.isSearchFailed()) {
            status.text = str("morphe_settings_assistant_model_failed");
        } else if (AssistantLocalModel.getSearchPreparePercent() >= 0) {
            status.text = String.format(Locale.getDefault(),
                    str("morphe_settings_assistant_model_indexing"),
                    AssistantLocalModel.getSearchPreparePercent());
            status.important = true;
        } else if (AssistantLocalModel.isSearchPreparing()) {
            status.text = str("morphe_settings_assistant_model_loading");
            status.important = true;
        } else if (!AssistantLocalModel.isModelInstalled(activity)) {
            String error = SettingsAssistant.getDownloadError();
            status.text = error != null
                    ? error
                    : str("morphe_settings_assistant_unavailable_download");
            status.buttonText = str("morphe_settings_assistant_model_download");
            status.buttonAction = this::showDownloadDialog;
            // Someone who removed or canceled the download is not asked again and again.
            status.important = !SettingsAssistant.isAutomaticDownloadDeclined();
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
        titleView.setText(str("morphe_settings_assistant_title"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        setTextColor(titleView, host.getTextColor());
        titleRow.addView(titleView);
        card.addView(titleRow);

        TextView summaryView = new TextView(context);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = Dim.dp8;
        summaryView.setLayoutParams(summaryParams);
        summaryView.setText(SettingsAssistant.getGuideSummary() + "\n" + host.getInputHint());
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(summaryView, host.getSecondaryTextColor());
        card.addView(summaryView);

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
        if (pendingSearch != null) {
            handler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
        requestId++;
        if (closed || query.isEmpty() || !SettingsAssistant.isEnabled()) {
            return;
        }
        if (submitted) {
            runSearch(query, true);
        } else if (countWords(query) >= MIN_WORDS_WHILE_TYPING) {
            Runnable search = () -> {
                pendingSearch = null;
                runSearch(query, false);
            };
            pendingSearch = search;
            handler.postDelayed(search, TYPING_PAUSE_MS);
        }
    }

    @Override
    public void onSearchClosed() {
        if (pendingSearch != null) {
            handler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
        requestId++;
    }

    private static int countWords(String query) {
        return query.split("\\s+").length;
    }

    /**
     * @param submitted If the query was submitted. Gemini Nano is slow, so it only answers
     *                  submitted queries.
     */
    private void runSearch(String query, boolean submitted) {
        entries = AssistantCatalog.loadEntries(host);
        if (entries.isEmpty()) {
            return;
        }
        final int reqId = ++requestId;
        if (submitted && AssistantModel.isReady()) {
            countSearch(query);
            showLoading(query, str("morphe_settings_assistant_suggestions"));
            runModelQuery(query, reqId);
        } else if (AssistantLocalModel.isSearchReady()) {
            countSearch(query);
            runLocalSearch(query, reqId);
        } else {
            renderKeywordResults(query, reqId, false);
        }
    }

    private void countSearch(String query) {
        if (countedQueries.add(query.toLowerCase(Locale.ROOT))) {
            SettingsAssistant.onAiSearchDone();
        }
    }

    private boolean isCurrent(int reqId) {
        return reqId == requestId && !closed;
    }

    private void runModelQuery(String query, int reqId) {
        Activity activity = host.getActivity();
        String pageMap = AssistantCatalog.getPageMap(entries, host.getAppName());
        Map<String, String> pageTitles = AssistantModel.parsePageTitles(pageMap);
        String routePrompt = AssistantModel.buildRoutePrompt(host.getAppName(), pageMap, query);

        AssistantModel.generateSteady(activity, routePrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (!isCurrent(reqId)) {
                    return;
                }
                if (AssistantModel.isOffTopicReply(replyText)) {
                    runQuipQuery(query, reqId, 0);
                    return;
                }
                List<String> chosenPages = AssistantModel.parsePageIds(pageTitles, replyText);
                if (chosenPages.isEmpty()) {
                    renderKeywordResults(query, reqId, true);
                    return;
                }
                String firstPageTitle = pageTitles.get(chosenPages.get(0));
                if (firstPageTitle != null && !firstPageTitle.isEmpty()) {
                    showLoading(query, String.format(Locale.getDefault(),
                            str("morphe_settings_assistant_looking"), firstPageTitle));
                }
                CandidateBundle bundle = buildCandidateDetails(query, chosenPages);
                if (bundle.details.isEmpty() || bundle.keys.isEmpty()) {
                    renderKeywordResults(query, reqId, true);
                    return;
                }
                runDetailQuery(query, reqId, bundle);
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    renderKeywordResults(query, reqId, false);
                }
            }
        });
    }

    private void runDetailQuery(String query, int reqId, CandidateBundle bundle) {
        String detailPrompt = AssistantModel.buildDetailPrompt(
                host.getAppName(), bundle.details, query);

        AssistantModel.generateSteady(host.getActivity(), detailPrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (!isCurrent(reqId)) {
                    return;
                }
                if (AssistantModel.isOffTopicReply(replyText)) {
                    runQuipQuery(query, reqId, 0);
                    return;
                }
                List<MatchResult> matches = AssistantModel.parseModelReply(
                        entries, bundle.keys, replyText);
                if (matches.isEmpty()) {
                    renderKeywordResults(query, reqId, true);
                    return;
                }
                if (matches.size() < AssistantKeywords.MAX_RESULTS) {
                    matches = AssistantKeywords.mergeKeywordFallbacks(host, entries, query, matches);
                }
                matches = AssistantKeywords.addLinkedSettings(entries, matches);
                List<MatchResult> more = AssistantKeywords.filterOutSeen(matches,
                        AssistantKeywords.selectMoreKeywords(host, entries, query, null, false));
                renderResults(query, matches, more, true);
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    renderKeywordResults(query, reqId, true);
                }
            }
        });
    }

    /**
     * Shows the settings closest in meaning to the query, then the ones keyword search finds.
     */
    private void runLocalSearch(String query, int reqId) {
        AssistantLocalModel.search(query, new AssistantLocalModel.SearchListener() {
            @Override
            public void onResults(List<AssistantLocalModel.SearchHit> hits) {
                if (!isCurrent(reqId)) {
                    return;
                }
                Map<String, SettingEntry> entriesByKey = new HashMap<>();
                for (SettingEntry entry : entries) {
                    entriesByKey.put(entry.key, entry);
                }
                List<MatchResult> closest = new ArrayList<>(hits.size());
                for (AssistantLocalModel.SearchHit hit : hits) {
                    SettingEntry entry = entriesByKey.get(hit.key);
                    if (entry != null) {
                        closest.add(new MatchResult(entry, null));
                    }
                }
                List<KeywordCandidate> scored =
                        AssistantKeywords.scoreKeywordCandidates(host, entries, query);
                // Every query has a closest setting, so a weak match with no keyword or app word
                // is taken as a request that has nothing to do with the app.
                boolean weak = hits.isEmpty() || hits.get(0).score < LOCAL_SEARCH_MIN_SCORE;
                if (closest.isEmpty() || (weak && scored.isEmpty()
                        && !AssistantKeywords.hasAppWord(host, query))) {
                    showOffTopic(query);
                    return;
                }
                int split = Math.min(AssistantKeywords.MAX_RESULTS, closest.size());
                List<MatchResult> top = AssistantKeywords.addLinkedSettings(
                        entries, closest.subList(0, split));
                List<MatchResult> more = new ArrayList<>(closest.subList(split,
                        Math.min(closest.size(), split + LOCAL_SEARCH_MORE_RESULTS)));
                more.addAll(AssistantKeywords.selectMoreKeywords(host, entries, query, scored, false));
                renderResults(query, top, AssistantKeywords.filterOutSeen(top, more), true);
            }

            @Override
            public void onError() {
                if (isCurrent(reqId)) {
                    renderKeywordResults(query, reqId, false);
                }
            }
        });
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

    private CandidateBundle buildCandidateDetails(String query, List<String> chosenPages) {
        List<SettingEntry> ordered = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();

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
                host, entries, query, AssistantKeywords.MAX_RESULTS)) {
            if (seenKeys.add(kw.entry.key)) {
                ordered.add(kw.entry);
            }
        }

        String appName = host.getAppName();
        StringBuilder sb = new StringBuilder();
        Set<String> includedKeys = new HashSet<>();
        for (SettingEntry entry : ordered) {
            String detail = AssistantCatalog.getSettingDetail(entry, entries, appName);
            if (detail.isEmpty()) {
                continue;
            }
            int extra = sb.length() > 0 ? 2 + detail.length() : detail.length();
            if (sb.length() > 0 && sb.length() + extra > AssistantModel.MAX_DETAIL_CHARS) {
                break;
            }
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(detail);
            includedKeys.add(entry.key);
        }
        return new CandidateBundle(sb.toString(), includedKeys);
    }

    /**
     * @param modelPath If Gemini Nano was asked first, so it can reply if nothing fits.
     */
    private void renderKeywordResults(String query, int reqId, boolean modelPath) {
        List<KeywordCandidate> scored = AssistantKeywords.scoreKeywordCandidates(host, entries, query);
        List<MatchResult> top = AssistantKeywords.selectTopKeywords(scored);
        boolean weakOnly = top.isEmpty() && !scored.isEmpty();
        if (top.isEmpty() && scored.isEmpty() && !AssistantKeywords.hasAppWord(host, query)) {
            if (modelPath) {
                runQuipQuery(query, reqId, 0);
            } else {
                showOffTopic(query);
            }
            return;
        }
        if (weakOnly) {
            int split = Math.min(AssistantKeywords.MAX_RESULTS, scored.size());
            top = AssistantKeywords.toMatchResults(scored, split, false);
        }
        top = AssistantKeywords.addLinkedSettings(entries, top);
        List<MatchResult> more = AssistantKeywords.filterOutSeen(
                top, AssistantKeywords.selectMoreKeywords(host, entries, query, scored, weakOnly));
        renderResults(query, top, more, modelPath);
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
    private void renderResults(String query, List<MatchResult> matches,
                               List<MatchResult> moreMatches, boolean ai) {
        Activity activity = host.getActivity();
        if (activity == null) {
            return;
        }
        List<Row> rows = new ArrayList<>();
        rows.add(Row.view(buildHeader(activity, str(ai
                ? "morphe_settings_assistant_suggestions"
                : "morphe_settings_assistant_best_matches"), false)));
        if (matches.isEmpty()) {
            rows.add(Row.view(wrapBanner(
                    buildBannerCard(activity, str("morphe_settings_assistant_no_match")))));
            showRows(query, rows);
            return;
        }
        for (MatchResult match : matches) {
            rows.add(Row.setting(match.entry.searchItem));
            if (match.reason != null && !match.reason.isEmpty()) {
                rows.add(Row.view(buildReasonView(activity, match.reason)));
            }
        }
        if (!moreMatches.isEmpty()) {
            rows.add(Row.view(buildHeader(activity, str("morphe_settings_assistant_more"), false)));
            for (MatchResult extra : moreMatches) {
                rows.add(Row.setting(extra.entry.searchItem));
            }
        }
        showRows(query, rows);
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
        TextView noteView = new TextView(activity);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        noteParams.topMargin = Dim.dp(6);
        noteView.setLayoutParams(noteParams);
        noteView.setText(host.getOffTopicNote());
        noteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setTextColor(noteView, host.getSecondaryTextColor());
        banner.addView(noteView);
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
        banner.setBackground(SettingsAssistant.buildTintedBackground(host, 16f, true, 26));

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
