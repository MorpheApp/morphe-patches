/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Interactive manager for auto-ghost channels:
 * - Search YouTube channels by name, @handle, or URL and add with one tap
 * - Compact expandable list of saved channels (shows avatar, handle, description, and recent videos on tap)
 * - Live search filter over saved channels and one-tap deletion
 */
public final class GhostChannelManagerDialog {

    private static final int TAB_SAVED = 0;
    private static final int TAB_SEARCH = 1;

    private GhostChannelManagerDialog() {
    }

    public static void show(Context rawContext, @Nullable Runnable onDismissCallback) {
        try {
            Context context = GhostHistoryDialog.resolveActivityContext(rawContext);
            if (context == null) return;

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_ghost_play_manage_channels_title"))
                    .setOkButton(str("morphe_settings_close"))
                    .build();
            Dialog dialog = customDialog.getDialog();
            if (onDismissCallback != null) {
                dialog.setOnDismissListener(d -> onDismissCallback.run());
            }

            Controller controller = new Controller(context, dialog);
            customDialog.addContent(controller.root);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "GhostChannelManagerDialog.show failure", ex);
        }
    }

    private static final class Controller {
        final Context context;
        final Dialog dialog;
        final LinearLayout root;

        final Button tabSavedBtn;
        final Button tabSearchBtn;
        final LinearLayout savedPanel;
        final LinearLayout searchPanel;

        // Saved tab views.
        final EditText savedFilterInput;
        final LinearLayout savedListContainer;
        final TextView savedEmptyText;
        final Set<String> expandedKeys = new HashSet<>();
        final Set<String> loadingKeys = new HashSet<>();
        final Set<String> fetchedKeys = new HashSet<>();

        // Search tab views.
        final EditText searchQueryInput;
        final TextView searchStatusText;
        final LinearLayout searchResultsContainer;

        int activeTab;
        List<GhostChannelStore.ChannelEntry> lastSearchResults = Collections.emptyList();

        Controller(Context context, Dialog dialog) {
            this.context = context;
            this.dialog = dialog;

            root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Tab bar.
            tabSavedBtn = CustomDialog.createButton(context, "", () -> switchTab(TAB_SAVED));
            tabSearchBtn = CustomDialog.createButton(context, "", () -> switchTab(TAB_SEARCH));
            LinearLayout tabs = CustomDialog.createButtonRow(context, tabSavedBtn, tabSearchBtn);
            ((LinearLayout.LayoutParams) tabs.getLayoutParams()).setMargins(0, 0, 0, Dim.dp12);
            root.addView(tabs);

            // Saved panel.
            savedPanel = new LinearLayout(context);
            savedPanel.setOrientation(LinearLayout.VERTICAL);

            savedFilterInput = CustomDialog.createEditText(context);
            savedFilterInput.setHint(str("morphe_ghost_play_channels_filter_hint"));
            savedFilterInput.setSingleLine(true);
            LinearLayout.LayoutParams filterLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            filterLp.bottomMargin = Dim.dp8;
            savedFilterInput.setLayoutParams(filterLp);
            savedFilterInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) { renderSavedList(); }
            });
            savedPanel.addView(savedFilterInput);

            ScrollView savedScroll = new ScrollView(context);
            savedScroll.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(320)));
            savedListContainer = new LinearLayout(context);
            savedListContainer.setOrientation(LinearLayout.VERTICAL);
            savedScroll.addView(savedListContainer);
            savedPanel.addView(savedScroll);

            savedEmptyText = CustomDialog.createSecondaryText(context, str("morphe_ghost_play_channels_empty"), 14);
            savedEmptyText.setGravity(Gravity.CENTER);
            savedEmptyText.setPadding(Dim.dp12, Dim.dp24, Dim.dp12, Dim.dp24);

            // Search panel.
            searchPanel = new LinearLayout(context);
            searchPanel.setOrientation(LinearLayout.VERTICAL);

            LinearLayout searchRow = new LinearLayout(context);
            searchRow.setOrientation(LinearLayout.HORIZONTAL);
            searchRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srLp.bottomMargin = Dim.dp8;
            searchRow.setLayoutParams(srLp);

            searchQueryInput = CustomDialog.createEditText(context);
            searchQueryInput.setHint(str("morphe_ghost_play_channels_search_hint"));
            searchQueryInput.setSingleLine(true);
            searchQueryInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            LinearLayout.LayoutParams sqLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            sqLp.rightMargin = Dim.dp8;
            searchQueryInput.setLayoutParams(sqLp);
            searchQueryInput.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    runChannelSearch();
                    return true;
                }
                return false;
            });

            searchRow.addView(searchQueryInput);
            searchRow.addView(CustomDialog.createAccentButton(
                    context, str("morphe_search"), this::runChannelSearch));
            searchPanel.addView(searchRow);

            searchStatusText = CustomDialog.createSecondaryText(
                    context, str("morphe_ghost_play_channels_search_guide"), 12);
            searchStatusText.setPadding(Dim.dp4, 0, Dim.dp4, Dim.dp8);
            searchPanel.addView(searchStatusText);

            ScrollView searchScroll = new ScrollView(context);
            searchScroll.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(290)));
            searchResultsContainer = new LinearLayout(context);
            searchResultsContainer.setOrientation(LinearLayout.VERTICAL);
            searchScroll.addView(searchResultsContainer);
            searchPanel.addView(searchScroll);

            root.addView(savedPanel);
            root.addView(searchPanel);

            switchTab(GhostChannelStore.count() == 0 ? TAB_SEARCH : TAB_SAVED);
        }

        private void switchTab(int tab) {
            activeTab = tab;
            updateTabLabels();
            savedPanel.setVisibility(tab == TAB_SAVED ? View.VISIBLE : View.GONE);
            searchPanel.setVisibility(tab == TAB_SEARCH ? View.VISIBLE : View.GONE);
            if (tab == TAB_SAVED) {
                renderSavedList();
            } else {
                renderSearchResults();
            }
        }

        private void updateTabLabels() {
            int count = GhostChannelStore.count();
            tabSavedBtn.setText(str("morphe_ghost_play_channels_tab_saved", count));
            tabSearchBtn.setText(str("morphe_ghost_play_channels_tab_search"));

            CustomDialog.setButtonColors(tabSavedBtn, activeTab == TAB_SAVED);
            CustomDialog.setButtonColors(tabSearchBtn, activeTab == TAB_SEARCH);
        }

        private void triggerDetailFetch(String key, GhostChannelStore.ChannelEntry entry) {
            if (loadingKeys.contains(key)) {
                return;
            }
            loadingKeys.add(key);
            GhostChannelSearchApi.fetchDetailsAsync(entry, updated -> {
                loadingKeys.remove(key);
                fetchedKeys.add(key);
                if (updated != null && GhostChannelStore.contains(updated.channelId(), updated.name())) {
                    GhostChannelStore.addOrUpdate(updated);
                }
                if (dialog.isShowing() && activeTab == TAB_SAVED) {
                    renderSavedList();
                }
            });
        }

        private void renderSavedList() {
            savedListContainer.removeAllViews();
            updateTabLabels();

            // Quick-add banner for the currently playing channel if not yet saved.
            String playingChannelName = VideoInformation.getChannelName();
            String playingChannelId = VideoInformation.getChannelId();
            if (Utils.isNotEmpty(playingChannelName) && !GhostChannelStore.contains(playingChannelId, playingChannelName)) {
                savedListContainer.addView(buildCurrentChannelBanner(playingChannelId, playingChannelName));
            }

            List<GhostChannelStore.ChannelEntry> all = GhostChannelStore.getAll();
            String query = savedFilterInput.getText() == null
                    ? "" : savedFilterInput.getText().toString().trim().toLowerCase(Locale.ROOT);

            int shown = 0;
            for (GhostChannelStore.ChannelEntry entry : all) {
                if (!entry.matchesFilter(query)) continue;
                savedListContainer.addView(buildSavedRow(entry));
                shown++;
            }

            if (shown == 0) {
                savedEmptyText.setText(all.isEmpty()
                        ? str("morphe_ghost_play_channels_empty")
                        : str("morphe_ghost_play_channels_filter_no_match"));
                savedListContainer.addView(savedEmptyText);
            }
        }

        private View buildCurrentChannelBanner(@Nullable String channelId, String channelName) {
            LinearLayout banner = new LinearLayout(context);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(banner);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Dim.dp8;
            banner.setLayoutParams(lp);

            TextView label = CustomDialog.toSingleLine(CustomDialog.createBoldText(
                    context, str("morphe_ghost_play_channels_add_current", channelName), 14));
            label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button addBtn = CustomDialog.createAccentButton(context, str("morphe_settings_add"), null);
            addBtn.setOnClickListener(v -> {
                GhostChannelStore.ChannelEntry base = new GhostChannelStore.ChannelEntry(
                        channelId != null ? channelId : "",
                        channelName,
                        "", "", "", "", Collections.emptyList(), System.currentTimeMillis()
                );
                GhostChannelStore.addOrUpdate(base);
                GhostPlayPatch.markCurrentVideoIfMatchesChannel();
                Utils.showSnackbarShort(str("morphe_ghost_play_channel_added_toast", channelName));
                String key = !base.channelId().isEmpty() ? base.channelId() : base.name();
                triggerDetailFetch(key, base);
                renderSavedList();
            });

            banner.addView(label);
            banner.addView(addBtn);
            return banner;
        }

        private View buildSavedRow(GhostChannelStore.ChannelEntry entry) {
            String key = !entry.channelId().isEmpty() ? entry.channelId() : entry.name();
            boolean expanded = expandedKeys.contains(key);

            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            CustomDialog.styleCard(card);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = Dim.dp8;
            card.setLayoutParams(cardLp);

            // Compact top row: Avatar + Name/Handle + Expand indicator + Delete button.
            LinearLayout top = new LinearLayout(context);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            ImageView avatar = buildAvatarView(context, entry);
            top.addView(avatar);

            LinearLayout info = new LinearLayout(context);
            info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.leftMargin = Dim.dp10;
            infoLp.rightMargin = Dim.dp6;
            info.setLayoutParams(infoLp);

            TextView nameView = CustomDialog.toSingleLine(CustomDialog.createBoldText(
                    context, entry.name().isEmpty() ? entry.channelId() : entry.name(), 14));
            info.addView(nameView);

            String subLine = buildSubLine(entry);
            if (!subLine.isEmpty()) {
                TextView subView = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, subLine, 12));
                info.addView(subView);
            }
            top.addView(info);

            TextView chevron = CustomDialog.createSecondaryText(context, expanded ? "▲" : "▼", 12);
            chevron.setPadding(Dim.dp6, Dim.dp4, Dim.dp6, Dim.dp4);
            top.addView(chevron);

            Button delBtn = CustomDialog.createButton(context, str("morphe_settings_remove"), null);
            delBtn.setOnClickListener(v -> {
                GhostChannelStore.remove(entry.channelId(), entry.name());
                expandedKeys.remove(key);
                loadingKeys.remove(key);
                fetchedKeys.remove(key);
                Utils.showSnackbarShort(str("morphe_ghost_play_channel_removed_toast",
                        entry.name().isEmpty() ? entry.channelId() : entry.name()));
                renderSavedList();
            });
            top.addView(delBtn);

            card.addView(top);

            // Expandable detail drawer: description + recent video titles.
            if (expanded) {
                LinearLayout detail = new LinearLayout(context);
                detail.setOrientation(LinearLayout.VERTICAL);
                detail.setPadding(Dim.dp4, Dim.dp8, Dim.dp4, Dim.dp2);

                if (!entry.description().isEmpty()) {
                    TextView descView = CustomDialog.createSecondaryText(context, entry.description(), 12);
                    descView.setMaxLines(3);
                    descView.setEllipsize(TextUtils.TruncateAt.END);
                    detail.addView(descView);
                }

                if (!entry.recentVideos().isEmpty()) {
                    TextView hdr = CustomDialog.createSecondaryText(
                            context, str("morphe_ghost_play_channels_recent_videos"), 12);
                    hdr.setTypeface(Typeface.DEFAULT_BOLD);
                    hdr.setPadding(0, Dim.dp6, 0, Dim.dp2);
                    detail.addView(hdr);

                    for (String videoTitle : entry.recentVideos()) {
                        TextView vt = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(
                                context, str("morphe_ghost_play_channels_recent_video_item", videoTitle), 12));
                        vt.setPadding(0, Dim.dp2, 0, 0);
                        detail.addView(vt);
                    }
                } else if (loadingKeys.contains(key)) {
                    TextView loading = CustomDialog.createSecondaryText(
                            context, str("morphe_ghost_play_channels_loading_details"), 12);
                    loading.setPadding(0, Dim.dp4, 0, 0);
                    detail.addView(loading);
                } else {
                    TextView emptyRecent = CustomDialog.createSecondaryText(
                            context, str("morphe_ghost_play_channels_no_recent_videos"), 12);
                    emptyRecent.setPadding(0, Dim.dp4, 0, 0);
                    emptyRecent.setOnClickListener(v -> {
                        fetchedKeys.remove(key);
                        triggerDetailFetch(key, entry);
                        renderSavedList();
                    });
                    detail.addView(emptyRecent);
                }

                card.addView(detail);
            }

            top.setOnClickListener(v -> {
                if (expandedKeys.contains(key)) {
                    expandedKeys.remove(key);
                } else {
                    expandedKeys.add(key);
                    if ((entry.recentVideos().isEmpty() || entry.avatarUrl().isEmpty()) && !fetchedKeys.contains(key)) {
                        triggerDetailFetch(key, entry);
                    }
                }
                renderSavedList();
            });

            return card;
        }

        private void runChannelSearch() {
            String query = searchQueryInput.getText() == null ? "" : searchQueryInput.getText().toString().trim();
            if (query.isEmpty()) {
                return;
            }
            searchStatusText.setText(str("morphe_ghost_play_channels_searching"));
            searchResultsContainer.removeAllViews();

            GhostChannelSearchApi.searchAsync(query, (results, error) -> {
                if (!dialog.isShowing()) return;
                lastSearchResults = results;
                if (error) {
                    searchStatusText.setText(str("morphe_ghost_play_channels_search_error"));
                } else if (results.isEmpty()) {
                    searchStatusText.setText(str("morphe_ghost_play_channels_search_no_results"));
                } else {
                    searchStatusText.setText(str("morphe_ghost_play_channels_search_count", results.size()));
                }
                renderSearchResults();
            });
        }

        private void renderSearchResults() {
            searchResultsContainer.removeAllViews();
            for (GhostChannelStore.ChannelEntry entry : lastSearchResults) {
                searchResultsContainer.addView(buildSearchResultRow(entry));
            }
        }

        private View buildSearchResultRow(GhostChannelStore.ChannelEntry entry) {
            boolean alreadyAdded = GhostChannelStore.contains(entry.channelId(), entry.name());

            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            CustomDialog.styleCard(card);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = Dim.dp8;
            card.setLayoutParams(cardLp);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            row.addView(buildAvatarView(context, entry));

            LinearLayout info = new LinearLayout(context);
            info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.leftMargin = Dim.dp10;
            infoLp.rightMargin = Dim.dp8;
            info.setLayoutParams(infoLp);

            TextView nameView = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, entry.name(), 14));
            info.addView(nameView);

            String sub = buildSubLine(entry);
            if (!sub.isEmpty()) {
                TextView subView = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, sub, 12));
                info.addView(subView);
            }

            if (!entry.description().isEmpty()) {
                TextView descView = CustomDialog.createSecondaryText(context, entry.description(), 12);
                descView.setMaxLines(2);
                descView.setEllipsize(TextUtils.TruncateAt.END);
                descView.setPadding(0, Dim.dp2, 0, 0);
                info.addView(descView);
            }

            row.addView(info);

            Button actionBtn = CustomDialog.createButton(context, str(alreadyAdded
                    ? "morphe_ghost_play_channels_added_badge"
                    : "morphe_settings_add"), null);
            CustomDialog.setButtonColors(actionBtn, !alreadyAdded);
            actionBtn.setOnClickListener(v -> {
                if (GhostChannelStore.contains(entry.channelId(), entry.name())) {
                    GhostChannelStore.remove(entry.channelId(), entry.name());
                    Utils.showSnackbarShort(str("morphe_ghost_play_channel_removed_toast", entry.name()));
                } else {
                    GhostChannelStore.addOrUpdate(entry);
                    GhostPlayPatch.markCurrentVideoIfMatchesChannel();
                    Utils.showSnackbarShort(str("morphe_ghost_play_channel_added_toast", entry.name()));
                    if (entry.recentVideos().isEmpty()) {
                        String key = !entry.channelId().isEmpty() ? entry.channelId() : entry.name();
                        triggerDetailFetch(key, entry);
                    }
                }
                updateTabLabels();
                renderSearchResults();
            });

            row.addView(actionBtn);
            card.addView(row);

            if (!entry.recentVideos().isEmpty()) {
                TextView rv = CustomDialog.createSecondaryText(context, String.join(" / ", entry.recentVideos()), 12);
                rv.setMaxLines(2);
                rv.setEllipsize(TextUtils.TruncateAt.END);
                rv.setPadding(Dim.dp4, Dim.dp6, Dim.dp4, 0);
                card.addView(rv);
            }

            return card;
        }
    }

    private static ImageView buildAvatarView(Context context, GhostChannelStore.ChannelEntry entry) {
        int size = Dim.dp(38);
        ImageView iv = new ImageView(context);
        iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(CustomDialog.createCircleBackground(ThemeUtils.getDialogFaintColor()));
        if (!entry.avatarUrl().isEmpty()) {
            GhostChannelSearchApi.loadAvatar(iv, entry.avatarUrl());
        }
        return iv;
    }

    private static String buildSubLine(GhostChannelStore.ChannelEntry entry) {
        String handle = entry.handle();
        String subscribers = entry.subscriberText();
        if (handle.isEmpty()) return subscribers;
        if (subscribers.isEmpty()) return handle;
        return handle + " · " + subscribers;
    }
}
