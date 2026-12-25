/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.WaitingItem;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated full-screen views for Downloaded, Cache used, Pinned, and Queued cards.
 */
final class SmartDownloadsSubScreens {

    private static final int BG_BASE = 0xFF0F0F0F;
    private static final int SURFACE = 0xFF1A1A1D;
    private static final int PILL_BG = 0xFF27272A;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFFAAAAAA;
    private static final int TEXT_MUTED = 0xFF71717A;

    private static final int ACCENT_ORANGE = 0xFFFF6D00;
    private static final int ACCENT_GREEN = 0xFF34D399;
    private static final int ACCENT_BLUE = 0xFF38BDF8;
    private static final int ACCENT_AMBER = 0xFFFBBF24;
    private static final int ACCENT_RED = 0xFFF87171;

    private SmartDownloadsSubScreens() {}

    static void showTotalSongsLibrary(Activity activity, SmartDownloadsDashboardController controller,
                                      Runnable onDashboardChanged, @Nullable Runnable dismissDashboard) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog, str("morphe_music_smart_downloads_v4_lib_title"), null, null);

        TextView subtitle = tv(activity, "", 12, TEXT_SECONDARY, false);
        subtitle.setPadding(0, 0, 0, Dim.dp(10));
        body.addView(subtitle);

        EditText search = new EditText(activity);
        search.setHint(str("morphe_music_smart_downloads_search_hint"));
        search.setHintTextColor(TEXT_MUTED);
        search.setTextColor(TEXT_PRIMARY);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setBackground(box(14, SURFACE, 0x1FFFFFFF));
        search.setPadding(Dim.dp(12), Dim.dp(8), Dim.dp(12), Dim.dp(8));
        search.setSingleLine(true);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = Dim.dp(10);
        body.addView(search, sLp);

        HorizontalScrollView sortScroll = new HorizontalScrollView(activity);
        sortScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sortRow = new LinearLayout(activity);
        sortScroll.addView(sortRow);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sortLp.bottomMargin = Dim.dp(12);
        body.addView(sortScroll, sortLp);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);

        final int[] sortMode = {SmartDownloadsDashboardController.LIBRARY_SORT_TITLE};
        final String[] query = {""};
        TextView[] chips = {
                chip(activity, str("morphe_music_smart_downloads_v4_lib_sort_title")),
                chip(activity, str("morphe_music_smart_downloads_v4_lib_sort_artist")),
                chip(activity, str("morphe_music_smart_downloads_v4_lib_sort_recent")),
                chip(activity, str("morphe_music_smart_downloads_v4_lib_sort_size"))
        };
        for (TextView c : chips) sortRow.addView(c);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            for (int i = 0; i < chips.length; i++) {
                boolean active = i == sortMode[0];
                chips[i].setTextColor(active ? 0xFF0F0F0F : TEXT_SECONDARY);
                chips[i].setBackground(box(16, active ? 0xFFF4F4F5 : PILL_BG, 0));
            }
            controller.loadCachedLibrary(query[0], sortMode[0], tracks -> {
                subtitle.setText(str("morphe_music_smart_downloads_v4_lib_subtitle", tracks.size(), SmartDownloadsManager.getMaxSongs()));
                list.removeAllViews();
                if (tracks.isEmpty()) {
                    list.addView(tv(activity, str("morphe_music_smart_downloads_v4_lib_empty"), 13, TEXT_SECONDARY, false));
                    return;
                }
                for (SmartDownloadTrack t : tracks) {
                    String meta = formatBytes(t.effectiveSizeBytes()) + " • " + str("morphe_music_smart_downloads_v4_state_cached")
                            + (t.isPinned ? " • " + str("morphe_music_smart_downloads_tag_pinned") : "");
                    Runnable refreshBoth = () -> { onDashboardChanged.run(); reload[0].run(); };
                    Runnable play = () -> controller.playTrack(activity, t.videoId, () -> {
                        dialog.dismiss();
                        if (dismissDashboard != null) dismissDashboard.run();
                    });
                    View row = buildTrackRow(activity, controller, t.videoId, t.title, t.artist, meta,
                            t.isPinned ? ACCENT_BLUE : ACCENT_GREEN,
                            pill(activity, "▶", PILL_BG, ACCENT_GREEN, v -> play.run()),
                            pill(activity, str(t.isPinned ? "morphe_music_smart_downloads_action_unpin" : "morphe_music_smart_downloads_action_pin"),
                                    t.isPinned ? 0x3338BDF8 : PILL_BG, t.isPinned ? ACCENT_BLUE : TEXT_PRIMARY,
                                    v -> controller.togglePin(t, refreshBoth)),
                            pill(activity, "✕", 0x22F87171, ACCENT_RED, v -> controller.removeTrack(t.videoId, refreshBoth)));
                    row.setOnClickListener(v -> CustomDialogListPreference.createActionListDialog(activity, t.displayName(),
                            new String[]{
                                    str("morphe_music_smart_downloads_v4_action_play"),
                                    str(t.isPinned ? "morphe_music_smart_downloads_action_unpin" : "morphe_music_smart_downloads_action_pin"),
                                    str("morphe_music_smart_downloads_action_delete")
                            }, w -> {
                                if (w == 0) play.run();
                                else if (w == 1) controller.togglePin(t, refreshBoth);
                                else controller.removeTrack(t.videoId, refreshBoth);
                            }).show());
                    list.addView(row);
                }
            });
        };

        for (int i = 0; i < chips.length; i++) {
            int idx = i;
            chips[i].setOnClickListener(v -> { sortMode[0] = idx; reload[0].run(); });
        }
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { query[0] = s != null ? s.toString() : ""; reload[0].run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        reload[0].run();
        dialog.show();
    }

    static void showStorageOverview(Activity activity, SmartDownloadsDashboardController controller, Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog, str("morphe_music_smart_downloads_v4_storage_title"), null, null);

        LinearLayout summaryCard = new LinearLayout(activity);
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setBackground(box(14, SURFACE, 0x1AFFFFFF));
        summaryCard.setPadding(Dim.dp(14), Dim.dp(14), Dim.dp(14), Dim.dp(14));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = Dim.dp(16);
        body.addView(summaryCard, scLp);

        TextView filesHeader = tv(activity, str("morphe_music_smart_downloads_v4_storage_files_header"), 16, TEXT_PRIMARY, true);
        filesHeader.setPadding(0, 0, 0, Dim.dp(10));
        body.addView(filesHeader);

        LinearLayout files = new LinearLayout(activity);
        files.setOrientation(LinearLayout.VERTICAL);
        body.addView(files);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadStorageOverview(data -> {
            summaryCard.removeAllViews();
            summaryCard.addView(tv(activity, formatBytes(data.smartCacheBytes), 26, ACCENT_ORANGE, true));
            TextView budget = tv(activity, str("morphe_music_smart_downloads_v4_storage_budget_format",
                    formatBytes(data.smartCacheBytes), formatBytes(data.maxBudgetBytes)), 12, TEXT_SECONDARY, false);
            budget.setPadding(0, 0, 0, Dim.dp(12));
            summaryCard.addView(budget);

            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(14));
            barLp.bottomMargin = Dim.dp(14);
            summaryCard.addView(new StorageBarView(activity, data.totalDeviceBytes, data.usedDeviceBytes, data.smartCacheBytes), barLp);

            summaryCard.addView(legendRow(activity, ACCENT_ORANGE, str("morphe_music_smart_downloads_v4_storage_smart_cache"), formatBytes(data.smartCacheBytes), true));
            summaryCard.addView(legendRow(activity, 0xFF64748B, str("morphe_music_smart_downloads_v4_storage_used_device"), formatBytes(data.usedDeviceBytes), false));
            summaryCard.addView(legendRow(activity, ACCENT_GREEN, str("morphe_music_smart_downloads_v4_storage_free_device"), formatBytes(data.freeDeviceBytes), false));
            summaryCard.addView(legendRow(activity, TEXT_SECONDARY, str("morphe_music_smart_downloads_v4_storage_total_device"), formatBytes(data.totalDeviceBytes), false));

            files.removeAllViews();
            if (data.cachedBySizeDesc.isEmpty()) {
                files.addView(tv(activity, str("morphe_music_smart_downloads_v4_lib_empty"), 13, TEXT_SECONDARY, false));
                return;
            }
            for (SmartDownloadTrack t : data.cachedBySizeDesc) {
                files.addView(buildTrackRow(activity, controller, t.videoId, t.title, t.artist,
                        formatBytes(t.effectiveSizeBytes()), ACCENT_GREEN,
                        pill(activity, str("morphe_music_smart_downloads_v4_queue_remove"), 0x22F87171, ACCENT_RED,
                                v -> controller.removeTrack(t.videoId, () -> { onDashboardChanged.run(); reload[0].run(); }))));
            }
        });

        reload[0].run();
        dialog.show();
    }

    private static View legendRow(Activity activity, int dotColor, String label, String value, boolean highlight) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp(4), 0, Dim.dp(4));
        View dot = new View(activity);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(dotColor);
        dot.setBackground(gd);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(Dim.dp(9), Dim.dp(9));
        dLp.setMarginEnd(Dim.dp(8));
        row.addView(dot, dLp);
        TextView lbl = tv(activity, label, 13, highlight ? TEXT_PRIMARY : TEXT_SECONDARY, highlight);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(lbl);
        row.addView(tv(activity, value, 13, highlight ? ACCENT_ORANGE : TEXT_PRIMARY, true));
        return row;
    }

    static void showPinnedSongs(Activity activity, SmartDownloadsDashboardController controller, Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        Runnable[] onAdd = new Runnable[1];
        LinearLayout body = createScreenShell(activity, dialog, str("morphe_music_smart_downloads_v4_pinned_title"),
                () -> { if (onAdd[0] != null) onAdd[0].run(); }, str("morphe_music_smart_downloads_v4_pinned_add"));

        TextView banner = tv(activity, str("morphe_music_smart_downloads_v4_pinned_subtitle"), 12, ACCENT_BLUE, false);
        banner.setBackground(box(12, 0x1A38BDF8, 0x3338BDF8));
        banner.setPadding(Dim.dp(12), Dim.dp(8), Dim.dp(12), Dim.dp(8));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = Dim.dp(12);
        body.addView(banner, bLp);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadPinnedTracks(true, pinned -> {
            list.removeAllViews();
            if (pinned.isEmpty()) {
                list.addView(tv(activity, str("morphe_music_smart_downloads_v4_pinned_empty"), 13, TEXT_SECONDARY, false));
                return;
            }
            for (SmartDownloadTrack t : pinned) {
                list.addView(buildTrackRow(activity, controller, t.videoId, t.title, t.artist, null, TEXT_SECONDARY,
                        pill(activity, str("morphe_music_smart_downloads_action_unpin"), PILL_BG, ACCENT_BLUE,
                                v -> controller.togglePin(t, () -> { onDashboardChanged.run(); reload[0].run(); }))));
            }
        });

        onAdd[0] = () -> controller.loadPinnedTracks(false, unpinned -> {
            if (unpinned.isEmpty()) { Utils.showToastShort(str("morphe_music_smart_downloads_no_tracks")); return; }
            List<MultiChoiceDialog.Choice> choices = new ArrayList<>(unpinned.size());
            Map<String, SmartDownloadTrack> byId = new HashMap<>();
            for (SmartDownloadTrack t : unpinned) {
                choices.add(new MultiChoiceDialog.Choice(t.videoId, t.displayName()));
                byId.put(t.videoId, t);
            }
            new MultiChoiceDialog.Builder(activity, str("morphe_music_smart_downloads_v4_pinned_pick_title"), choices, List.of())
                    .setSaveText(str("morphe_music_smart_downloads_action_pin"))
                    .setOnSave(sel -> {
                        List<SmartDownloadTrack> pick = new ArrayList<>();
                        for (String id : sel) { SmartDownloadTrack t = byId.get(id); if (t != null) pick.add(t); }
                        controller.pinSelectedTracks(pick, () -> { onDashboardChanged.run(); reload[0].run(); });
                    }).show();
        });

        reload[0].run();
        dialog.show();
    }

    static void showQueueManager(Activity activity, SmartDownloadsDashboardController controller, Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog, str("morphe_music_smart_downloads_v4_queue_title"), null, null);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        body.addView(content);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadQueueOverview(data -> {
            content.removeAllViews();
            Runnable refreshBoth = () -> { onDashboardChanged.run(); reload[0].run(); };

            content.addView(sectionHeader(activity, str("morphe_music_smart_downloads_v4_queue_sec_downloading"), ACCENT_BLUE, null));
            if (data.downloading.isEmpty()) {
                content.addView(tv(activity, str("morphe_music_smart_downloads_v4_queue_none_downloading"), 13, TEXT_SECONDARY, false));
            } else {
                for (SmartDownloadTrack t : data.downloading) {
                    LinearLayout row = buildTrackRow(activity, controller, t.videoId, t.title, t.artist, null, ACCENT_BLUE,
                            pill(activity, str("morphe_music_smart_downloads_v4_queue_cancel"), 0x22F87171, ACCENT_RED,
                                    v -> controller.cancelActiveDownload(t.videoId, refreshBoth)));
                    LinearLayout infoCol = (LinearLayout) row.getChildAt(1);
                    LinearLayout progRow = new LinearLayout(activity);
                    progRow.setGravity(Gravity.CENTER_VERTICAL);
                    progRow.setPadding(0, Dim.dp(4), 0, 0);
                    ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
                    bar.setIndeterminate(true);
                    bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT_ORANGE));
                    LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, Dim.dp(6), 1f);
                    bLp.setMarginEnd(Dim.dp(8));
                    progRow.addView(bar, bLp);
                    progRow.addView(tv(activity, str("morphe_music_smart_downloads_v4_queue_progress_active"), 11, ACCENT_BLUE, false));
                    infoCol.addView(progRow);
                    content.addView(row);
                }
            }

            content.addView(sectionHeader(activity, str("morphe_music_smart_downloads_v4_queue_sec_waiting"), ACCENT_ORANGE, null));
            if (data.waiting.isEmpty()) {
                content.addView(tv(activity, str("morphe_music_smart_downloads_v4_queue_none_waiting"), 13, TEXT_SECONDARY, false));
            } else {
                for (WaitingItem item : data.waiting) {
                    String vid = item.queueItem.videoId;
                    SmartDownloadTrack tr = item.track;
                    String title = tr != null && !tr.title.isEmpty() ? tr.title : vid;
                    String artist = tr != null ? tr.artist : "";
                    String meta = str("morphe_music_smart_downloads_v4_queue_pos_format", item.position) + " • " + data.waitingConditionLabel;
                    content.addView(buildTrackRow(activity, controller, vid, title, artist, meta, ACCENT_ORANGE,
                            pill(activity, str("morphe_music_smart_downloads_v4_queue_remove"), 0x22F87171, ACCENT_RED,
                                    v -> controller.removeFromQueue(vid, refreshBoth))));
                }
            }

            TextView clearBtn = pill(activity, str("morphe_music_smart_downloads_v4_queue_clear_unplayed"),
                    PILL_BG, TEXT_SECONDARY, v -> controller.clearUnplayedOpened(refreshBoth));
            content.addView(sectionHeader(activity, str("morphe_music_smart_downloads_v4_queue_sec_listening"), TEXT_PRIMARY, clearBtn));
            if (data.listeningActivity.isEmpty()) {
                content.addView(tv(activity, str("morphe_music_smart_downloads_v4_queue_none_listening"), 13, TEXT_SECONDARY, false));
            } else {
                int threshold = SmartDownloadsManager.getPlayThreshold();
                for (SmartDownloadTrack t : data.listeningActivity) {
                    String status;
                    int color;
                    if (t.isExcluded) {
                        status = str("morphe_music_smart_downloads_v4_listening_excluded");
                        color = ACCENT_RED;
                    } else if (t.playCount >= threshold) {
                        status = str("morphe_music_smart_downloads_v4_listening_eligible");
                        color = ACCENT_GREEN;
                    } else if (t.playCount == 0) {
                        status = str("morphe_music_smart_downloads_v4_listening_opened_today");
                        color = ACCENT_BLUE;
                    } else {
                        int rem = Math.max(1, threshold - t.playCount);
                        status = rem == 1 ? str("morphe_music_smart_downloads_v4_listening_needs_one_play")
                                : str("morphe_music_smart_downloads_v4_listening_needs_plays", rem);
                        color = ACCENT_AMBER;
                    }
                    String ago = formatRelativeTime(t.lastPlayedMs);
                    String line = str("morphe_music_smart_downloads_state_plays", t.playCount, threshold)
                            + (ago.isEmpty() ? "" : " • " + ago) + " • " + status;
                    TextView dlBtn = t.isExcluded ? null : pill(activity, str("morphe_music_smart_downloads_v4_rec_download"),
                            PILL_BG, TEXT_PRIMARY, v -> controller.requestDownload(t.videoId, refreshBoth));
                    content.addView(buildTrackRow(activity, controller, t.videoId, t.title, t.artist, line, color, dlBtn));
                }
            }
        });

        reload[0].run();
        dialog.show();
    }

    private static LinearLayout buildTrackRow(Activity activity, SmartDownloadsDashboardController controller,
                                              String videoId, String titleStr, String artistStr,
                                              @Nullable String metaStr, int metaColor, View... actions) {
        LinearLayout card = new LinearLayout(activity);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(box(12, SURFACE, 0));
        card.setPadding(Dim.dp(10), Dim.dp(10), Dim.dp(10), Dim.dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Dim.dp(8);
        card.setLayoutParams(lp);

        FrameLayout thumbBox = new FrameLayout(activity);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(Dim.dp(46), Dim.dp(46));
        tLp.setMarginEnd(Dim.dp(12));
        thumbBox.setLayoutParams(tLp);
        thumbBox.setBackground(box(8, 0xFF27272A, 0));
        thumbBox.setClipToOutline(true);
        thumbBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Dim.dp(8)); }
        });
        ImageView img = new ImageView(activity);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbBox.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadTrackThumbnail(videoId, img::setImageBitmap);
        card.addView(thumbBox);

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(ellipsizedTv(activity, titleStr.isEmpty() ? videoId : titleStr, 14, TEXT_PRIMARY, true));
        if (!artistStr.isEmpty()) info.addView(ellipsizedTv(activity, artistStr, 12, TEXT_SECONDARY, false));
        if (metaStr != null) info.addView(tv(activity, metaStr, 11, metaColor, false));
        card.addView(info);

        for (View action : actions) {
            if (action == null) continue;
            ((LinearLayout.LayoutParams) action.getLayoutParams()).setMarginStart(Dim.dp(6));
            card.addView(action);
        }
        return card;
    }

    private static Dialog createFullscreenDialog(Activity activity) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dialog.getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(BG_BASE);
            w.setNavigationBarColor(BG_BASE);
        }
        return dialog;
    }

    private static LinearLayout createScreenShell(Activity activity, Dialog dialog, String titleText,
                                                  @Nullable Runnable extraAction, @Nullable String extraText) {
        FrameLayout root = new FrameLayout(activity);
        root.setBackground(new SubBackdropDrawable());

        LinearLayout main = new LinearLayout(activity);
        main.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topBar = new LinearLayout(activity);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(12), Dim.dp(6));

        ImageView back = new ImageView(activity);
        back.setImageDrawable(new BackArrowDrawable());
        int pad = Dim.dp(10);
        back.setPadding(pad, pad, pad, pad);
        back.setOnClickListener(v -> dialog.dismiss());
        topBar.addView(back, new LinearLayout.LayoutParams(Dim.dp(42), Dim.dp(42)));

        TextView title = tv(activity, titleText, 19, TEXT_PRIMARY, true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(Dim.dp(6));
        topBar.addView(title, tLp);

        if (extraAction != null && extraText != null) {
            topBar.addView(pill(activity, extraText, PILL_BG, ACCENT_BLUE, v -> extraAction.run()));
        }
        main.addView(topBar);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Dim.dp(16), Dim.dp(4), Dim.dp(16), Dim.dp(24));
        scroll.addView(body);
        main.addView(scroll);

        root.addView(main, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setContentView(root);
        return body;
    }

    private static View sectionHeader(Activity activity, String text, int color, @Nullable View rightAction) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp(2), Dim.dp(12), Dim.dp(2), Dim.dp(8));
        TextView title = tv(activity, text, 15, color, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);
        if (rightAction != null) row.addView(rightAction);
        return row;
    }

    private static TextView tv(Activity a, String text, int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static TextView ellipsizedTv(Activity a, String text, int sp, int color, boolean bold) {
        TextView t = tv(a, text, sp, color, bold);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static TextView chip(Activity a, String label) {
        TextView tv = tv(a, label, 12, TEXT_SECONDARY, true);
        tv.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp(8));
        tv.setLayoutParams(lp);
        return tv;
    }

    private static TextView pill(Activity a, String label, int bg, int fg, View.OnClickListener onClick) {
        TextView btn = tv(a, label, 11, fg, true);
        btn.setPadding(Dim.dp(10), Dim.dp(6), Dim.dp(10), Dim.dp(6));
        btn.setBackground(box(14, bg, 0));
        btn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btn.setOnClickListener(onClick);
        return btn;
    }

    private static GradientDrawable box(int radiusDp, int fill, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(Dim.dp(radiusDp));
        if (border != 0) d.setStroke(Dim.dp(1), border);
        return d;
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        if (gb >= 1.0) return String.format(Locale.US, "%.1f GB", gb);
        double mb = bytes / (1024.0 * 1024.0);
        return mb >= 1.0 ? String.format(Locale.US, "%.1f MB", mb) : Math.max(1L, bytes / 1024L) + " KB";
    }

    private static String formatRelativeTime(long timestampMs) {
        if (timestampMs <= 0) return "";
        long diff = Math.max(0, System.currentTimeMillis() - timestampMs);
        long mins = TimeUnit.MILLISECONDS.toMinutes(diff);
        if (mins < 1) return str("morphe_music_smart_downloads_v4_time_just_now");
        if (mins < 60) return str("morphe_music_smart_downloads_v4_time_min_ago", mins);
        long hrs = TimeUnit.MILLISECONDS.toHours(diff);
        return hrs < 24 ? str("morphe_music_smart_downloads_v4_time_hr_ago", hrs)
                : str("morphe_music_smart_downloads_v4_time_day_ago", TimeUnit.MILLISECONDS.toDays(diff));
    }

    private static final class StorageBarView extends View {
        private final long totalBytes, usedBytes, smartBytes;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clip = new Path();

        StorageBarView(Activity a, long total, long used, long smart) {
            super(a);
            this.totalBytes = Math.max(1L, total);
            this.usedBytes = Math.max(0L, Math.min(this.totalBytes, used));
            this.smartBytes = Math.max(0L, Math.min(this.usedBytes, smart));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            clip.reset();
            rect.set(0, 0, w, h);
            clip.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            paint.setColor(0xFF27272A);
            canvas.drawRect(0, 0, w, h, paint);

            float otherW = (Math.max(0f, usedBytes - smartBytes) / (float) totalBytes) * w;
            float smartW = smartBytes > 0 ? Math.max(Dim.dp(8), (smartBytes / (float) totalBytes) * w) : 0f;
            if (otherW + smartW > w) otherW = Math.max(0f, w - smartW);

            if (otherW > 0f) { paint.setColor(0xFF52525B); canvas.drawRect(0, 0, otherW, h, paint); }
            if (smartW > 0f) {
                paint.setShader(new LinearGradient(otherW, 0, otherW + smartW, 0, ACCENT_ORANGE, 0xFFFF9E40, Shader.TileMode.CLAMP));
                canvas.drawRect(otherW, 0, otherW + smartW, h, paint);
                paint.setShader(null);
            }
            canvas.restore();
        }
    }

    private static final class BackArrowDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        @Override
        public void draw(@NonNull Canvas canvas) {
            float sx = getBounds().width() / 24f, sy = getBounds().height() / 24f;
            paint.setColor(TEXT_PRIMARY);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2f * sx);
            path.reset();
            path.moveTo(19 * sx, 12 * sy); path.lineTo(5 * sx, 12 * sy);
            path.moveTo(11 * sx, 6 * sy); path.lineTo(5 * sx, 12 * sy); path.lineTo(11 * sx, 18 * sy);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class SubBackdropDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            paint.setShader(null);
            paint.setColor(BG_BASE);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(w * 0.5f, h * 0.05f, w * 0.75f,
                    new int[]{0x33683412, 0x143B1E0B, 0x000F0F0F}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            cDraw(canvas, w, h);
            paint.setShader(null);
        }

        private void cDraw(Canvas c, float w, float h) { c.drawRect(0, 0, w, h * 0.4f, paint); }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
