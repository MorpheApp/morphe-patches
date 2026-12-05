/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toolbar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.KeywordCandidate;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.search.BaseSearchResultItem;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

public final class SettingsAssistant {
    private static final String GITHUB_NEW_ISSUE_URL =
            "https://github.com/MorpheApp/morphe-patches/issues/new";
    private static final String ISSUE_TEMPLATE = "feature_request.yml";
    private static final int MAX_TITLE_LENGTH = 80;

    private static int activeRequestId;
    private static AssistantUi currentUi;

    private static final class AssistantUi {
        final SettingsAssistantHost host;
        final Dialog dialog;
        final EditText input;
        final ImageButton sendButton;
        final TextView statusView;
        final ProgressBar progressBar;
        final LinearLayout resultsContainer;
        List<SettingEntry> entries;
        AssistantResultsAdapter adapter;
        SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;

        AssistantUi(
                SettingsAssistantHost host,
                Dialog dialog,
                EditText input,
                ImageButton sendButton,
                TextView statusView,
                ProgressBar progressBar,
                LinearLayout resultsContainer,
                List<SettingEntry> entries) {
            this.host = host;
            this.dialog = dialog;
            this.input = input;
            this.sendButton = sendButton;
            this.statusView = statusView;
            this.progressBar = progressBar;
            this.resultsContainer = resultsContainer;
            this.entries = entries;
        }

        boolean isActive() {
            return currentUi == this && dialog.isShowing();
        }
    }

    private static final class CandidateBundle {
        final String details;
        final Set<String> keys;

        CandidateBundle(String details, Set<String> keys) {
            this.details = details;
            this.keys = keys;
        }
    }

    private SettingsAssistant() {
    }

    static String getCardSummary() {
        return str(AssistantModel.hasGeminiLastStatus()
                ? "morphe_settings_assistant_summary_gemini"
                : "morphe_settings_assistant_summary_search");
    }

    static void show(SettingsAssistantHost host, Runnable onDismissed) {
        if (host == null) {
            return;
        }
        Activity activity = host.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (currentUi != null && currentUi.dialog.isShowing()) {
            currentUi.dialog.dismiss();
        }

        int theme = Utils.isDarkModeEnabled()
                ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar;
        Dialog dialog = new Dialog(activity, theme);
        host.styleDialog(dialog);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        LinearLayout root = new LinearLayout(activity);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(host.getBackgroundColor());
        root.setFitsSystemWindows(true);

        Toolbar toolbar = host.createToolbar(
                dialog, str("morphe_settings_assistant_title"), dialog::dismiss);
        root.addView(toolbar);

        ScrollView scrollView = new ScrollView(activity);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout contentLayout = new LinearLayout(activity);
        contentLayout.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        contentLayout.setPadding(0, 0, 0, Dim.dp16);

        LinearLayout inputRow = new LinearLayout(activity);
        inputRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.BOTTOM);
        inputRow.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp4);

        EditText input = new EditText(activity);
        input.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Keep TYPE_TEXT_FLAG_MULTI_LINE off inputType so IME shows Send while still wrapping.
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHorizontallyScrolling(false);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setHint(str("morphe_settings_assistant_hint"));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setPaddingRelative(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        input.setBackground(buildTintedBackground(activity, host, 12f, false, 18));
        if (host.getTextColor() != 0) {
            input.setTextColor(host.getTextColor());
        }
        if (host.getSecondaryTextColor() != 0) {
            input.setHintTextColor(host.getSecondaryTextColor());
        }
        inputRow.addView(input);

        int sendSize = Dim.dp48;
        int sendPad = Dim.dp(14);
        ImageButton sendButton = new ImageButton(activity);
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(sendSize, sendSize);
        sendParams.setMarginStart(Dim.dp4);
        sendButton.setLayoutParams(sendParams);
        sendButton.setContentDescription(str("morphe_settings_assistant_send"));
        sendButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sendButton.setPadding(sendPad, sendPad, sendPad, sendPad);
        sendButton.setImageDrawable(new SparkleDrawable());
        int sendBg = ThemeUtils.getThemeResourceId(
                activity, android.R.attr.selectableItemBackgroundBorderless);
        if (sendBg != 0) {
            sendButton.setBackgroundResource(sendBg);
        }
        inputRow.addView(sendButton);
        contentLayout.addView(inputRow);

        TextView statusView = new TextView(activity);
        statusView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        statusView.setPaddingRelative(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp4);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        if (host.getSecondaryTextColor() != 0) {
            statusView.setTextColor(host.getSecondaryTextColor());
        }
        statusView.setVisibility(View.GONE);
        contentLayout.addView(statusView);

        ProgressBar progressBar = new ProgressBar(
                activity, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.setMargins(Dim.dp16, Dim.dp2, Dim.dp16, Dim.dp2);
        progressBar.setLayoutParams(progressParams);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        contentLayout.addView(progressBar);

        LinearLayout resultsContainer = new LinearLayout(activity);
        resultsContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        resultsContainer.setOrientation(LinearLayout.VERTICAL);
        contentLayout.addView(resultsContainer);

        scrollView.addView(contentLayout);
        root.addView(scrollView);
        dialog.setContentView(root);

        List<SettingEntry> entries = AssistantCatalog.loadEntries(host);
        AssistantUi ui = new AssistantUi(
                host, dialog, input, sendButton, statusView, progressBar, resultsContainer, entries);
        currentUi = ui;

        ui.preferenceListener = (prefs, key) -> Utils.runOnMainThread(() -> {
            if (ui.isActive() && ui.adapter != null) {
                ui.adapter.notifyDataSetChanged();
            }
        });
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(ui.preferenceListener);

        dialog.setOnDismissListener(d -> {
            activeRequestId++;
            hideKeyboard(activity, input);
            Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(
                    ui.preferenceListener);
            ui.adapter = null;
            if (currentUi == ui) {
                currentUi = null;
            }
            if (onDismissed != null) {
                onDismissed.run();
            }
        });

        Runnable submitAction = () -> submitQuery(ui);
        sendButton.setOnClickListener(v -> submitAction.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null
                            && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                submitAction.run();
                return true;
            }
            return false;
        });

        dialog.show();
        input.requestFocus();
        input.post(() -> {
            InputMethodManager imm =
                    (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        });

        if (AssistantModel.isUnavailable()) {
            showUnavailable(ui);
        } else if (!AssistantModel.isReady()) {
            AssistantModel.checkStatus(activity, new AssistantModel.StatusListener() {
                @Override
                public void onReady() {
                    if (ui.isActive()) {
                        ui.statusView.setVisibility(View.GONE);
                    }
                }

                @Override
                public void onStatusMessage(String message) {
                    if (ui.isActive()) {
                        showStatusText(ui, message);
                    }
                }

                @Override
                public void onUnavailable() {
                    showUnavailable(ui);
                }
            });
        }
    }

    public static void closeModel() {
        activeRequestId++;
        AssistantUi ui = currentUi;
        currentUi = null;
        if (ui != null && ui.dialog.isShowing()) {
            ui.dialog.dismiss();
        }
        AssistantModel.closeQuietly();
    }

    static void onModelDownloadStatus(String message) {
        AssistantUi active = currentUi;
        if (active != null && active.isActive()) {
            showStatusText(active, message);
        }
    }

    static void onModelDownloadCompleted() {
        AssistantUi active = currentUi;
        if (active != null && active.isActive()) {
            active.statusView.setVisibility(View.GONE);
        }
    }

    private static void showUnavailable(AssistantUi ui) {
        if (ui.isActive()) {
            showStatusText(ui, str("morphe_settings_assistant_unavailable"));
        }
    }

    private static void showStatusText(AssistantUi ui, String text) {
        if (!ui.isActive() || text == null || text.isEmpty()) {
            return;
        }
        ui.statusView.setText(text);
        ui.statusView.setVisibility(View.VISIBLE);
    }

    private static void hideLookingStatus(AssistantUi ui) {
        if (ui.isActive() && AssistantModel.isReady()) {
            ui.statusView.setVisibility(View.GONE);
        }
    }

    private static void submitQuery(AssistantUi ui) {
        if (!ui.isActive()) {
            return;
        }
        ui.entries = AssistantCatalog.loadEntries(ui.host);
        String query = ui.input.getText() != null ? ui.input.getText().toString().trim() : "";
        if (query.isEmpty()) {
            return;
        }
        hideKeyboard(ui.input.getContext(), ui.input);
        final int reqId = ++activeRequestId;

        if (AssistantModel.isReady()) {
            setLoading(ui, true);
            runModelQuery(ui, query, reqId);
        } else {
            renderKeywordResults(ui, query, reqId, false);
        }
    }

    private static void runModelQuery(AssistantUi ui, String query, int reqId) {
        SettingsAssistantHost host = ui.host;
        String pageMap = AssistantCatalog.getPageMap(ui.entries, host.getAppName());
        Map<String, String> pageTitles = AssistantModel.parsePageTitles(pageMap);
        String routePrompt = AssistantModel.buildRoutePrompt(host.getAppName(), pageMap, query);

        AssistantModel.generateSteady(host.getActivity(), routePrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                if (AssistantModel.isOffTopicReply(replyText)) {
                    runQuipQuery(ui, query, reqId, 0);
                    return;
                }
                List<String> chosenPages = AssistantModel.parsePageIds(pageTitles, replyText);
                if (chosenPages.isEmpty()) {
                    renderKeywordResults(ui, query, reqId, true);
                    return;
                }
                String firstPageTitle = pageTitles.get(chosenPages.get(0));
                String lookingTpl = str("morphe_settings_assistant_looking");
                if (!lookingTpl.isEmpty() && firstPageTitle != null && !firstPageTitle.isEmpty()) {
                    showStatusText(ui, String.format(Locale.getDefault(), lookingTpl, firstPageTitle));
                }
                CandidateBundle bundle = buildCandidateDetails(ui, query, chosenPages);
                if (bundle.details.isEmpty() || bundle.keys.isEmpty()) {
                    renderKeywordResults(ui, query, reqId, true);
                    return;
                }
                runDetailQuery(ui, query, reqId, bundle);
            }

            @Override
            public void onError() {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                renderKeywordResults(ui, query, reqId, false);
            }
        });
    }

    private static void runDetailQuery(
            AssistantUi ui, String query, int reqId, CandidateBundle bundle) {
        SettingsAssistantHost host = ui.host;
        String detailPrompt = AssistantModel.buildDetailPrompt(
                host.getAppName(), bundle.details, query);

        AssistantModel.generateSteady(host.getActivity(), detailPrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                if (AssistantModel.isOffTopicReply(replyText)) {
                    runQuipQuery(ui, query, reqId, 0);
                    return;
                }
                List<MatchResult> matches = AssistantModel.parseModelReply(
                        ui.entries, bundle.keys, replyText);
                if (matches.isEmpty()) {
                    renderKeywordResults(ui, query, reqId, true);
                    return;
                }
                setLoading(ui, false);
                if (matches.size() < AssistantKeywords.MAX_RESULTS) {
                    matches = AssistantKeywords.mergeKeywordFallbacks(
                            host, ui.entries, query, matches);
                }
                matches = AssistantKeywords.addLinkedSettings(ui.entries, matches);
                List<MatchResult> more = AssistantKeywords.filterOutSeen(
                        matches,
                        AssistantKeywords.selectMoreKeywords(host, ui.entries, query, null, false));
                renderResults(ui, query, matches, more);
            }

            @Override
            public void onError() {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                renderKeywordResults(ui, query, reqId, true);
            }
        });
    }

    private static void runQuipQuery(
            AssistantUi ui, String query, int reqId, int attempt) {
        boolean includeRecent = attempt < 2;
        String quipPrompt = AssistantModel.buildQuipPrompt(query, includeRecent);

        AssistantModel.generateQuip(ui.host.getActivity(), quipPrompt, new AssistantModel.TextReplyListener() {
            @Override
            public void onReply(String replyText) {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                String quip = AssistantModel.parseQuipReply(replyText, includeRecent);
                if (quip.isEmpty()) {
                    handleQuipFailure(ui, query, reqId, attempt);
                    return;
                }
                AssistantModel.recordRecentQuip(quip);
                setLoading(ui, false);
                renderOffTopic(ui, query, quip);
            }

            @Override
            public void onError() {
                if (reqId != activeRequestId || !ui.isActive()) {
                    return;
                }
                handleQuipFailure(ui, query, reqId, attempt);
            }
        });
    }

    private static void handleQuipFailure(
            AssistantUi ui, String query, int reqId, int attempt) {
        if (attempt < 2) {
            runQuipQuery(ui, query, reqId, attempt + 1);
            return;
        }
        setLoading(ui, false);
        renderOffTopic(ui, query, "");
    }

    private static CandidateBundle buildCandidateDetails(
            AssistantUi ui, String query, List<String> chosenPages) {
        List<SettingEntry> allEntries = ui.entries;
        List<SettingEntry> ordered = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();

        for (String chosenId : chosenPages) {
            int slash = chosenId.indexOf('/');
            String pageId = slash >= 0 ? chosenId.substring(0, slash) : chosenId;
            String groupId = slash >= 0 ? chosenId : null;
            for (SettingEntry entry : allEntries) {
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
            for (SettingEntry linked : AssistantCatalog.findLinkedEntries(ordered.get(i), allEntries)) {
                if (seenKeys.add(linked.key)) {
                    ordered.add(linked);
                }
            }
        }

        for (MatchResult kw : AssistantKeywords.rankByKeywords(
                ui.host, allEntries, query, AssistantKeywords.MAX_RESULTS)) {
            if (seenKeys.add(kw.entry.key)) {
                ordered.add(kw.entry);
            }
        }

        String appName = ui.host.getAppName();
        StringBuilder sb = new StringBuilder();
        Set<String> includedKeys = new HashSet<>();
        for (SettingEntry entry : ordered) {
            String detail = AssistantCatalog.getSettingDetail(entry, allEntries, appName);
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

    private static void renderKeywordResults(
            AssistantUi ui, String query, int reqId, boolean modelPath) {
        SettingsAssistantHost host = ui.host;
        List<KeywordCandidate> scored = AssistantKeywords.scoreKeywordCandidates(host, ui.entries, query);
        List<MatchResult> top = AssistantKeywords.selectTopKeywords(scored);
        boolean weakOnly = top.isEmpty() && !scored.isEmpty();
        if (top.isEmpty() && scored.isEmpty() && !AssistantKeywords.hasAppWord(host, query)) {
            if (modelPath) {
                runQuipQuery(ui, query, reqId, 0);
            } else {
                setLoading(ui, false);
                renderOffTopic(ui, query, AssistantModel.pickCannedQuip(host.getAppName(), query));
            }
            return;
        }
        setLoading(ui, false);
        if (weakOnly) {
            int split = Math.min(AssistantKeywords.MAX_RESULTS, scored.size());
            top = AssistantKeywords.toMatchResults(scored, split, false);
        }
        top = AssistantKeywords.addLinkedSettings(ui.entries, top);
        List<MatchResult> more = AssistantKeywords.filterOutSeen(
                top, AssistantKeywords.selectMoreKeywords(host, ui.entries, query, scored, weakOnly));
        renderResults(ui, query, top, more);
    }

    private static void setLoading(AssistantUi ui, boolean loading) {
        ui.sendButton.setEnabled(!loading);
        ui.sendButton.setAlpha(loading ? 0.4f : 1.0f);
        ui.progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private static void renderResults(
            AssistantUi ui,
            String query,
            List<MatchResult> matches,
            List<MatchResult> moreMatches) {
        if (!ui.isActive()) {
            return;
        }
        hideLookingStatus(ui);
        ui.resultsContainer.removeAllViews();
        ui.adapter = null;

        Context context = ui.host.getActivity();
        if (matches.isEmpty()) {
            ui.resultsContainer.addView(buildNoMatchBanner(context, ui.host, query));
            return;
        }

        List<BaseSearchResultItem> items = new ArrayList<>(
                matches.size() + (moreMatches != null ? moreMatches.size() : 0));
        for (MatchResult match : matches) {
            items.add(match.entry.searchItem);
        }
        if (moreMatches != null) {
            for (MatchResult extra : moreMatches) {
                items.add(extra.entry.searchItem);
            }
        }

        AssistantResultsAdapter adapter = new AssistantResultsAdapter(
                ui.host, items, ui.dialog::dismiss);
        ui.adapter = adapter;

        int index = 0;
        for (MatchResult match : matches) {
            ui.resultsContainer.addView(adapter.createTrackedRow(index++, ui.resultsContainer));
            if (match.reason != null && !match.reason.isEmpty()) {
                TextView reasonView = new TextView(context);
                reasonView.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                reasonView.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp8);
                reasonView.setText(match.reason);
                reasonView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                if (ui.host.getSecondaryTextColor() != 0) {
                    reasonView.setTextColor(ui.host.getSecondaryTextColor());
                }
                ui.resultsContainer.addView(reasonView);
            }
        }

        if (moreMatches != null && !moreMatches.isEmpty()) {
            String moreTitle = str("morphe_settings_assistant_more");
            if (!moreTitle.isEmpty()) {
                TextView moreHeader = new TextView(context);
                LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                headerParams.topMargin = Dim.dp16;
                moreHeader.setLayoutParams(headerParams);
                moreHeader.setText(moreTitle);
                moreHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                if (ui.host.getAccentColor() != 0) {
                    moreHeader.setTextColor(ui.host.getAccentColor());
                }
                moreHeader.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp4);
                ui.resultsContainer.addView(moreHeader);
            }
            for (int i = 0; i < moreMatches.size(); i++) {
                ui.resultsContainer.addView(adapter.createTrackedRow(index++, ui.resultsContainer));
            }
        }

        LinearLayout footer = new LinearLayout(context);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        footerParams.topMargin = Dim.dp8;
        footer.setLayoutParams(footerParams);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPaddingRelative(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp8);

        footer.addView(buildGitHubTextButton(
                context, ui.host, str("morphe_settings_assistant_request_other"), query));
        footer.addView(buildGitHubHelpText(context, ui.host, 0));
        ui.resultsContainer.addView(footer);
    }

    private static void renderOffTopic(AssistantUi ui, String query, String quip) {
        if (!ui.isActive()) {
            return;
        }
        hideLookingStatus(ui);
        ui.resultsContainer.removeAllViews();
        ui.adapter = null;
        ui.resultsContainer.addView(buildOffTopicBanner(ui.host.getActivity(), ui.host, query, quip));
    }

    private static LinearLayout buildBannerCard(
            Context context, SettingsAssistantHost host, String titleText) {
        LinearLayout banner = new LinearLayout(context);
        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerParams.setMargins(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
        banner.setLayoutParams(bannerParams);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPaddingRelative(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        banner.setBackground(buildTintedBackground(context, host, 16f, true, 26));

        if (titleText != null && !titleText.isEmpty()) {
            TextView titleView = new TextView(context);
            titleView.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            titleView.setText(titleText);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            if (host.getTextColor() != 0) {
                titleView.setTextColor(host.getTextColor());
            }
            banner.addView(titleView);
        }
        return banner;
    }

    private static View buildNoMatchBanner(
            Context context, SettingsAssistantHost host, String query) {
        LinearLayout banner = buildBannerCard(
                context, host, str("morphe_settings_assistant_no_match"));

        Button ctaButton = buildGitHubTextButton(
                context, host, str("morphe_settings_assistant_request_cta"), query);
        LinearLayout.LayoutParams ctaParams = (LinearLayout.LayoutParams) ctaButton.getLayoutParams();
        ctaParams.topMargin = Dim.dp8;
        ctaButton.setLayoutParams(ctaParams);
        banner.addView(ctaButton);

        banner.addView(buildGitHubHelpText(context, host, Dim.dp2));
        return banner;
    }

    private static View buildOffTopicBanner(
            Context context, SettingsAssistantHost host, String query, String quip) {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        wrapper.setOrientation(LinearLayout.VERTICAL);

        LinearLayout banner = buildBannerCard(context, host, quip);
        TextView noteView = new TextView(context);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (quip != null && !quip.isEmpty()) {
            noteParams.topMargin = Dim.dp(6);
        }
        noteView.setLayoutParams(noteParams);
        String noteFmt = str("morphe_settings_assistant_offtopic_note");
        noteView.setText(!noteFmt.isEmpty()
                ? String.format(Locale.getDefault(), noteFmt, host.getAppName())
                : "");
        noteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (host.getSecondaryTextColor() != 0) {
            noteView.setTextColor(host.getSecondaryTextColor());
        }
        banner.addView(noteView);
        wrapper.addView(banner);

        String githubFmt = str("morphe_settings_assistant_offtopic_github");
        String githubLabel = !githubFmt.isEmpty()
                ? String.format(Locale.getDefault(), githubFmt, host.getAppName())
                : "";
        Button githubButton = buildGitHubTextButton(context, host, githubLabel, query);
        githubButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (host.getSecondaryTextColor() != 0) {
            githubButton.setTextColor(host.getSecondaryTextColor());
        }
        LinearLayout.LayoutParams btnParams = (LinearLayout.LayoutParams) githubButton.getLayoutParams();
        btnParams.setMarginStart(Dim.dp16);
        btnParams.setMarginEnd(Dim.dp16);
        githubButton.setLayoutParams(btnParams);
        wrapper.addView(githubButton);

        return wrapper;
    }

    private static Button buildGitHubTextButton(
            Context context, SettingsAssistantHost host, String label, String query) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        button.setAllCaps(false);
        button.setMinimumHeight(0);
        button.setMinimumWidth(0);
        button.setPaddingRelative(0, Dim.dp(6), Dim.dp8, Dim.dp(6));
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        if (host.getAccentColor() != 0) {
            button.setTextColor(host.getAccentColor());
        } else if (host.getTextColor() != 0) {
            button.setTextColor(host.getTextColor());
        }
        button.setOnClickListener(v -> openGitHubRequest(context, host, query));
        return button;
    }

    private static TextView buildGitHubHelpText(
            Context context, SettingsAssistantHost host, int topMarginPx) {
        TextView helpView = new TextView(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMarginPx;
        helpView.setLayoutParams(params);
        helpView.setText(str("morphe_settings_assistant_github_help"));
        helpView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        if (host.getSecondaryTextColor() != 0) {
            helpView.setTextColor(host.getSecondaryTextColor());
        }
        return helpView;
    }

    private static void openGitHubRequest(
            Context context, SettingsAssistantHost host, String query) {
        String title = buildIssueTitle(host.getAppName(), query);
        String description = buildIssueDescription(context, host.getAppName(), query);
        Uri uri = Uri.parse(GITHUB_NEW_ISSUE_URL)
                .buildUpon()
                .appendQueryParameter("template", ISSUE_TEMPLATE)
                .appendQueryParameter("title", title)
                .appendQueryParameter("app", host.getGitHubAppValue())
                .appendQueryParameter("description", description)
                .build();
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        Activity activity = host.getActivity();
        try {
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                activity.startActivity(intent);
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            }
        } catch (Exception ignored) {
        }
    }

    private static String buildIssueTitle(String appName, String query) {
        String prefix = "feat(" + appName + "): ";
        String normalized = query != null ? query.trim().replaceAll("\\s+", " ") : "";
        String full = prefix + normalized;
        if (full.length() <= MAX_TITLE_LENGTH) {
            return full;
        }
        int limit = MAX_TITLE_LENGTH - 1;
        int space = full.lastIndexOf(' ', limit);
        int cut = space > prefix.length() ? space : limit;
        return full.substring(0, cut) + "\u2026";
    }

    private static String buildIssueDescription(
            Context context, String appName, String query) {
        String trimmed = query != null ? query.trim() : "";
        String footer = "Asked in the Settings assistant (" + appName + " "
                + getAppVersionName(context) + ").";
        return trimmed.isEmpty() ? footer : trimmed + "\n\n" + footer;
    }

    private static String getAppVersionName(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            String pkg = context.getPackageName();
            PackageInfo info = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                    : pm.getPackageInfo(pkg, 0);
            if (info != null && info.versionName != null) {
                return info.versionName;
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    static GradientDrawable buildTintedBackground(
            Context context, SettingsAssistantHost host, float cornerDp, boolean useAccent, int alpha) {
        int base = useAccent && host.getAccentColor() != 0
                ? host.getAccentColor()
                : host.getTextColor();
        int tint = base != 0
                ? Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
                : 0x14888888;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(Dim.dp(cornerDp));
        bg.setColor(tint);
        return bg;
    }

    private static void hideKeyboard(Context context, View input) {
        if (input == null) {
            return;
        }
        InputMethodManager imm =
                (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        input.clearFocus();
    }
}
