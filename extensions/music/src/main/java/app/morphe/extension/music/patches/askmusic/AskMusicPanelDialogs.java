/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.askmusic.AskMusicStyle.*;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicStore.Memory;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dialogs of the drawer of the chat: memory and saved playlists.
 */
final class AskMusicPanelDialogs {

    private static final int PANEL = 0xFF141020;
    private static final int LIST_HEIGHT_DP = 310;

    private AskMusicPanelDialogs() {
    }

    /**
     * @param onChanged Runs when the memories or their summary change.
     */
    static void showMemory(Context context, Runnable onChanged) {
        LinearLayout root = panel(context);
        Dialog dialog = createDialog(context, root);
        root.addView(header(context, str("morphe_music_ask_music_memory"), dialog));

        LinearLayout summaryCard = vertical(context);
        summaryCard.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
        summaryCard.setBackground(rounded(0xFF1F1733, 12, PINK));
        summaryCard.addView(text(context, str("morphe_music_ask_music_memory_summary"), PINK_LIGHT, 11, true));
        TextView summary = text(context, "", TEXT, 12, false);
        summaryCard.addView(summary);
        root.addView(summaryCard, matchWidth(10, 0));

        LinearLayout content = vertical(context);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        LinearLayout.LayoutParams scrollParams = matchWidth(10, 0);
        scrollParams.height = Dim.dp(LIST_HEIGHT_DP);
        root.addView(scroll, scrollParams);

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            Memory memory = AskMusicStore.loadMemory();
            summary.setText(memory.summary().isEmpty()
                    ? str("morphe_music_ask_music_memory_summary_none") : memory.summary());
            content.removeAllViews();

            LinearLayout addRow = horizontal(context);
            EditText input = input(context, str("morphe_music_ask_music_memory_hint"), 13);
            addRow.addView(input, weight(1, 0, 0));
            TextView add = chip(context, str("morphe_music_ask_music_memory_add"));
            add.setBackground(rounded(PURPLE, 10, null));
            add.setOnClickListener(v -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) return;
                AskMusicStore.addMemory(text);
                onChanged.run();
                refresh[0].run();
            });
            LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            addParams.leftMargin = Dim.dp8;
            addRow.addView(add, addParams);
            content.addView(addRow);

            List<String> memories = memory.memories();
            if (memories.isEmpty()) {
                content.addView(emptyText(context, str("morphe_music_ask_music_memory_empty")));
                return;
            }
            for (int i = memories.size() - 1; i >= 0; i--) {
                String saved = memories.get(i);
                LinearLayout row = horizontal(context);
                row.setPadding(Dim.dp12, Dim.dp10, Dim.dp10, Dim.dp10);
                row.setBackground(rounded(0xFF1D162B, 12, CARD_BORDER));
                row.addView(text(context, "• " + saved, TEXT_SOFT, 13, false), weight(1, 0, 0));
                TextView delete = chip(context, "✕");
                delete.setContentDescription(str("morphe_music_ask_music_delete"));
                delete.setOnClickListener(v -> {
                    AskMusicStore.removeMemory(saved);
                    onChanged.run();
                    refresh[0].run();
                });
                row.addView(delete);
                content.addView(row, matchWidth(8, 0));
            }

            LinearLayout buttons = horizontal(context);
            buttons.addView(secondaryButton(context, str("morphe_music_ask_music_memory_summarize"), () -> {
                summary.setText(str("morphe_music_ask_music_memory_summarizing"));
                Utils.runOnBackgroundThread(() -> {
                    try {
                        AskMusicStore.saveSummary(AskMusicClient.summarize(memories));
                        Utils.runOnMainThread(() -> {
                            onChanged.run();
                            if (dialog.isShowing()) refresh[0].run();
                        });
                    } catch (Exception ex) {
                        Logger.printInfo(() -> "Could not summarize the memories", ex);
                        Utils.runOnMainThread(() -> summary.setText(
                                str("morphe_music_ask_music_memory_summarize_failed", ex.getMessage())));
                    }
                });
            }), buttonWeight(1.5f, 0, 6));
            Button clear = secondaryButton(context, str("morphe_music_ask_music_memory_clear"), () -> {
                AskMusicStore.clearMemory();
                onChanged.run();
                refresh[0].run();
            });
            clear.setTextColor(TEXT_DANGER);
            clear.setBackground(rounded(0xFF2A1215, 12, 0xFF7F1D1D));
            buttons.addView(clear, buttonWeight(1, 0, 0));
            content.addView(buttons, matchWidth(14, 0));
        };
        refresh[0].run();
        dialog.show();
    }

    static void showSavedPlaylists(Context context) {
        LinearLayout root = panel(context);
        Dialog dialog = createDialog(context, root);
        root.addView(header(context, str("morphe_music_ask_music_saved_playlists"), dialog));

        LinearLayout content = vertical(context);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        root.addView(scroll, matchWidth(4, 0));

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            content.removeAllViews();
            List<Playlist> playlists = AskMusicStore.loadPlaylists();
            if (playlists.isEmpty()) {
                content.addView(emptyText(context, str("morphe_music_ask_music_saved_playlists_empty")));
                return;
            }
            for (Playlist playlist : playlists) {
                LinearLayout card = vertical(context);
                card.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
                card.setBackground(rounded(0xFF1D162B, 12, CARD_BORDER));

                LinearLayout titleRow = horizontal(context);
                LinearLayout texts = vertical(context);
                texts.addView(singleLine(text(context, playlist.title(), TEXT, 14, true), 2));
                texts.addView(text(context, str("morphe_music_ask_music_playlist_songs", playlist.tracks().size()),
                        TEXT_LILAC, 12, false));
                titleRow.addView(texts, weight(1, 0, 0));
                TextView delete = chip(context, "✕");
                delete.setContentDescription(str("morphe_music_ask_music_delete"));
                delete.setOnClickListener(v -> {
                    AskMusicStore.deletePlaylist(playlist);
                    refresh[0].run();
                });
                titleRow.addView(delete);
                card.addView(titleRow);

                LinearLayout buttons = horizontal(context);
                buttons.addView(gradientButton(context, str("morphe_music_ask_music_play"), () -> {
                    AskMusicPlaylists.play(context, playlist.tracks());
                    dialog.dismiss();
                }), buttonWeight(1, 0, 6));
                buttons.addView(secondaryButton(context, str("morphe_music_ask_music_copy_m3u"), () -> {
                    Utils.setClipboard(AskMusicPlaylists.toM3u(playlist));
                    Utils.showToastShort(str("morphe_music_ask_music_m3u_copied"));
                }), buttonWeight(1, 0, 6));
                buttons.addView(secondaryButton(context, str("morphe_music_ask_music_sync_youtube"),
                        () -> AskMusicPlaylists.syncToYouTube(playlist)), buttonWeight(1.2f, 0, 0));
                card.addView(buttons, matchWidth(10, 0));
                content.addView(card, matchWidth(8, 0));
            }
        };
        refresh[0].run();
        dialog.show();
    }

    private static LinearLayout panel(Context context) {
        LinearLayout root = vertical(context);
        root.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        root.setBackground(rounded(PANEL, 18, VIOLET));
        return root;
    }

    private static Dialog createDialog(Context context, LinearLayout root) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setBackgroundDrawableResource(android.R.color.transparent);
        }
        return dialog;
    }

    private static LinearLayout header(Context context, String title, Dialog dialog) {
        LinearLayout header = horizontal(context);
        TextView titleView = text(context, title, TEXT, 19, false);
        titleView.setTypeface(Typeface.SERIF, Typeface.BOLD);
        header.addView(titleView, weight(1, 0, 0));
        TextView close = chip(context, "✕");
        close.setContentDescription(str("morphe_music_ask_music_close"));
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        return header;
    }

    static TextView emptyText(Context context, String text) {
        TextView view = text(context, text, TEXT_MUTED, 13, false);
        view.setPadding(Dim.dp4, Dim.dp(14), Dim.dp4, Dim.dp8);
        return view;
    }
}
