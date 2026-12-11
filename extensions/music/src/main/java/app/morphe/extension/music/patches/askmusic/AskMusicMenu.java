/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Session;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.settings.preference.AskMusicAiPreference;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * The menu of the chat, and the dialogs it opens.
 */
final class AskMusicMenu {

    private AskMusicMenu() {
    }

    private record Item(String label, Runnable action) {
    }

    static void show(Context context, AskMusicStudioDialog studio) {
        List<Item> items = List.of(
                new Item(str("morphe_music_ask_music_new_chat"), studio::newChat),
                new Item(str("morphe_music_ask_music_recent_chats"), () -> showChats(context, studio)),
                new Item(str("morphe_music_ask_music_saved_playlists"), () -> showPlaylists(context)),
                new Item(str("morphe_music_ask_music_memory"), () -> showMemory(context)),
                new Item(str("morphe_music_ask_music_ai_endpoint_title"), () -> showAiEndpoint(context, studio)));

        CustomDialog[] dialog = new CustomDialog[1];
        ChoiceGroup<Item> list = ChoiceGroup.list(context, item -> {
            dialog[0].dismiss();
            item.action().run();
        });
        list.setOptions(items, Item::label);
        dialog[0] = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_ask_music_menu"))
                .addContent(list.getView())
                .setCancelButton()
                .show();
    }

    /**
     * @param studio The chat to show again after the endpoint is saved, or null for none.
     */
    static void showAiEndpoint(Context context, @Nullable AskMusicStudioDialog studio) {
        Activity activity = context instanceof Activity contextActivity ? contextActivity : Utils.getActivity();
        if (activity == null) {
            Logger.printDebug(() -> "No activity for the AI endpoint dialog");
            return;
        }
        AskMusicAiPreference.showDialog(activity, () -> {
            if (studio != null) studio.onEndpointSaved();
        });
    }

    private static void showChats(Context context, AskMusicStudioDialog studio) {
        List<Session> sessions = AskMusicStore.loadSessions();
        ChoiceGroup<Session> list = ChoiceGroup.list(context);
        list.setOptions(sessions, Session::title);
        for (Session session : sessions) {
            list.setSummary(session, DateUtils.getRelativeTimeSpanString(session.updatedAt()));
        }

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_ask_music_recent_chats"))
                .setMessage(sessions.isEmpty() ? str("morphe_music_ask_music_recent_chats_empty") : null)
                .addContent(scrolling(context, list.getView()), scrollingParams())
                .setOkButton(str("morphe_music_ask_music_open"), () -> {
                    Session session = list.getChecked();
                    if (session != null) studio.openChat(session);
                })
                .setNeutralButton(str("morphe_music_ask_music_delete"), () -> {
                    Session session = list.getChecked();
                    if (session == null) return;
                    AskMusicStore.deleteSession(session.id());
                    studio.onChatDeleted(session.id());
                })
                .setCancelButton(str("morphe_music_ask_music_delete_all"), () -> {
                    AskMusicStore.clearSessions();
                    studio.onChatDeleted(null);
                })
                .show();
    }

    private static void showPlaylists(Context context) {
        List<Playlist> playlists = AskMusicStore.loadPlaylists();
        ChoiceGroup<Playlist> list = ChoiceGroup.list(context, playlist -> showPlaylist(context, playlist));
        list.setOptions(playlists, Playlist::title);
        for (Playlist playlist : playlists) {
            list.setSummary(playlist, String.valueOf(playlist.tracks().size()));
        }

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_ask_music_saved_playlists"))
                .setMessage(playlists.isEmpty() ? str("morphe_music_ask_music_saved_playlists_empty") : null)
                .addContent(scrolling(context, list.getView()), scrollingParams())
                .setOkButton(str("morphe_music_ask_music_close"), () -> {})
                .setOkButtonAccented(false)
                .show();
    }

    private static void showPlaylist(Context context, Playlist playlist) {
        StringBuilder songs = new StringBuilder();
        for (Track track : playlist.tracks()) songs.append(track.label()).append('\n');

        Button copy = CustomDialog.createButton(context, str("morphe_music_ask_music_copy_m3u"), () -> {
            Utils.setClipboard(AskMusicPlaylists.toM3u(playlist));
            Utils.showToastShort(str("morphe_music_ask_music_m3u_copied"));
        });
        Button sync = CustomDialog.createButton(context, str("morphe_music_ask_music_sync_youtube"),
                () -> AskMusicPlaylists.syncToYouTube(playlist));

        TextView songsView = new TextView(context);
        songsView.setText(songs.toString().trim());
        songsView.setTextColor(ThemeUtils.getDialogTextColor());
        songsView.setTextIsSelectable(true);

        new CustomDialog.Builder(context)
                .setTitle(playlist.title())
                .setMessage(playlist.description().isEmpty() ? null : playlist.description())
                .addContent(scrolling(context, songsView), scrollingParams())
                .addContent(CustomDialog.createButtonRow(context, copy, sync))
                .setOkButton(str("morphe_music_ask_music_play_all"),
                        () -> AskMusicPlaylists.play(context, playlist.tracks()))
                .setNeutralButton(str("morphe_music_ask_music_delete"),
                        () -> AskMusicStore.deletePlaylist(playlist))
                .setCancelButton()
                .show();
    }

    static void showMemory(Context context) {
        AskMusicStore.Memory memory = AskMusicStore.loadMemory();
        ChoiceGroup<String> list = ChoiceGroup.list(context);
        list.setOptions(memory.memories(), text -> text);

        TextView summary = new TextView(context);
        summary.setTextColor(ThemeUtils.getDialogTextColor());
        summary.setText(memory.summary().isEmpty()
                ? str("morphe_music_ask_music_memory_summary_none") : memory.summary());

        EditText input = CustomDialog.createEditText(context);
        input.setHint(str("morphe_music_ask_music_memory_hint"));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(CustomDialog.createSectionTitle(context, str("morphe_music_ask_music_memory_summary")));
        content.addView(summary);
        content.addView(list.getView());

        Button summarize = CustomDialog.createButton(context, str("morphe_music_ask_music_memory_summarize"), null);
        summarize.setOnClickListener(v -> {
            List<String> memories = AskMusicStore.loadMemory().memories();
            if (memories.isEmpty()) return;
            summarize.setEnabled(false);
            summary.setText(str("morphe_music_ask_music_thinking"));
            Utils.runOnBackgroundThread(() -> {
                String text;
                try {
                    text = AskMusicClient.summarize(memories);
                    AskMusicStore.saveSummary(text);
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not summarize the memory", ex);
                    text = str("morphe_music_ask_music_error", ex.getMessage());
                }
                String finalText = text;
                Utils.runOnMainThread(() -> {
                    summary.setText(finalText);
                    summarize.setEnabled(true);
                });
            });
        });
        Button add = CustomDialog.createButton(context, str("morphe_music_ask_music_memory_add"), () -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            AskMusicStore.addMemory(text);
            input.setText("");
            list.setOptions(AskMusicStore.loadMemory().memories(), item -> item);
        });

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_ask_music_memory"))
                .addContent(scrolling(context, content), scrollingParams())
                .addContent(input)
                .addContent(CustomDialog.createButtonRow(context, summarize, add))
                .setNeutralButton(str("morphe_music_ask_music_delete"), () -> {
                    String checked = list.getChecked();
                    if (checked == null) return;
                    AskMusicStore.removeMemory(checked);
                    list.setOptions(AskMusicStore.loadMemory().memories(), item -> item);
                })
                .keepOpenOnNeutralClick()
                .setCancelButton(str("morphe_music_ask_music_delete_all"), AskMusicStore::clearMemory)
                .setOkButton(str("morphe_music_ask_music_close"), () -> {})
                .show();
    }

    private static View scrolling(Context context, View view) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(view);
        return scrollView;
    }

    /**
     * @return Params that shrink a scrolling view to keep the buttons on screen.
     */
    private static LinearLayout.LayoutParams scrollingParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.topMargin = Dim.dp8;
        return params;
    }
}
