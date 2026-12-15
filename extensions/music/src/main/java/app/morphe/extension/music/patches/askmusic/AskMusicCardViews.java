/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.askmusic.AskMusicStyle.*;
import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Question;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundSetting;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ThumbnailLoader;

/**
 * Cards of the replies of the chat: questions, a song, lyrics, a playlist and sound effects.
 */
final class AskMusicCardViews {

    interface Actions {
        void onSend(String text);

        void onPlay(List<Track> tracks);

        void onPlayPlaylist(Playlist playlist);

        void onSave(Playlist playlist);

        boolean isBusy();

        default void onUndoSoundFx() {}

        default void onOpenSoundStudio() {}
    }

    /** Songs of a playlist shown until it is expanded. */
    private static final int COLLAPSED_TRACKS = 5;
    /** Lines of lyrics shown until they are expanded. */
    private static final int COLLAPSED_LYRICS_LINES = 10;

    private static final int SELECTED_ROW = 0xFF2D1D48;

    // Obsidian Dark theme colors for Sound Card (No Purple!)
    private static final int SOUND_CARD_BG = 0xFF0F0F12;
    private static final int SOUND_CARD_BORDER = 0xFF27272A;
    private static final int SOUND_CARD_ROW_BG = 0xFF17171C;
    private static final int SOUND_GREEN_MINT = 0xFF4ADE80;
    private static final int SOUND_GREEN_BADGE_BG = 0xFF14532D;
    private static final int SOUND_GREEN_BADGE_BORDER = 0xFF166534;
    private static final int SOUND_TEXT_WHITE = 0xFFFFFFFF;
    private static final int SOUND_TEXT_MUTED = 0xFFA1A1AA;
    private static final int SOUND_BTN_BG = 0xFF1E1E24;
    private static final int SOUND_BTN_BORDER = 0xFF3F3F46;

    private AskMusicCardViews() {
    }

    /**
     * Card displayed when sound effects / EQ / 8D are adjusted by the AI.
     * Uses an obsidian dark background with crisp white text and emerald highlights (No purple).
     */
    static View soundCard(Context context, SoundCard soundCard, Actions actions) {
        LinearLayout card = vertical(context);
        card.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        card.setBackground(rounded(SOUND_CARD_BG, 16, SOUND_CARD_BORDER));

        // Header: Waveform Icon + "Sound Updated" + "Applied" badge
        LinearLayout header = horizontal(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(createAudioLinesIcon(context, SOUND_GREEN_MINT));

        TextView title = text(context, "Sound Updated", SOUND_TEXT_WHITE, 16, true);
        title.setPadding(Dim.dp8, 0, 0, 0);
        header.addView(title, weight(1, 0, 0));

        TextView badge = text(context, "Applied", SOUND_GREEN_MINT, 11, true);
        badge.setPadding(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
        badge.setBackground(rounded(SOUND_GREEN_BADGE_BG, 8, SOUND_GREEN_BADGE_BORDER));
        header.addView(badge);
        card.addView(header);

        // Playing song label (e.g. "Tum Hi Ho • Arijit Singh")
        if (!soundCard.trackLabel().isEmpty()) {
            TextView trackTv = text(context, soundCard.trackLabel(), SOUND_TEXT_MUTED, 12.5f, false);
            card.addView(singleLine(trackTv, 1), matchWidth(4, 12));
        }

        // Section Title: "Applied sound settings"
        card.addView(text(context, "Applied sound settings", SOUND_TEXT_WHITE, 14, true), matchWidth(6, 8));

        // Settings items list
        for (SoundSetting s : soundCard.settings()) {
            LinearLayout row = horizontal(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Dim.dp10, Dim.dp8, Dim.dp10, Dim.dp8);
            row.setBackground(rounded(SOUND_CARD_ROW_BG, 10, null));

            TextView nameTv = text(context, s.name(), SOUND_TEXT_WHITE, 13.5f, false);
            row.addView(nameTv, weight(1, 0, 0));

            TextView statusTv = text(context, s.status(), SOUND_GREEN_MINT, 12.5f, true);
            row.addView(statusTv);

            card.addView(row, matchWidth(0, 4));
        }

        // Footer status: "✓ Sound Studio configuration applied"
        LinearLayout footer = horizontal(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.addView(text(context, "✓", SOUND_GREEN_MINT, 12, true));
        TextView footNote = text(context, "Sound Studio configuration applied", SOUND_TEXT_MUTED, 11.5f, false);
        footNote.setPadding(Dim.dp6, 0, 0, 0);
        footer.addView(footNote);
        card.addView(footer, matchWidth(10, 14));

        // Action Buttons: [ ↶ Undo ] and [ 🎛️ Open Studio ]
        LinearLayout buttons = horizontal(context);

        Button undoBtn = secondaryButton(context, "↶ Undo", () -> {
            haptic(card);
            actions.onUndoSoundFx();
        });
        undoBtn.setBackground(rounded(SOUND_BTN_BG, 12, SOUND_BTN_BORDER));
        undoBtn.setTextColor(SOUND_TEXT_WHITE);

        Button studioBtn = secondaryButton(context, "🎛️ Open Studio", () -> {
            haptic(card);
            actions.onOpenSoundStudio();
        });
        studioBtn.setBackground(rounded(SOUND_BTN_BG, 12, SOUND_GREEN_MINT));
        studioBtn.setTextColor(SOUND_TEXT_WHITE);

        buttons.addView(undoBtn, buttonWeight(1f, 0, 6));
        buttons.addView(studioBtn, buttonWeight(1.4f, 0, 0));
        card.addView(buttons);

        return card;
    }

    private static View createAudioLinesIcon(Context context, int color) {
        LinearLayout row = horizontal(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int[] heights = {6, 12, 18, 12, 6};
        for (int h : heights) {
            View bar = new View(context);
            bar.setBackground(rounded(color, 2, null));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Dim.dp2, Dim.dp(h));
            lp.rightMargin = Dim.dp2;
            row.addView(bar, lp);
        }
        return row;
    }

    static View questions(Context context, List<Question> questions, Actions actions) {
        LinearLayout card = card(context);
        card.addView(badge(context, str("morphe_music_ask_music_questions")));

        int[] selected = new int[questions.size()];
        Arrays.fill(selected, -1);
        boolean[] answered = {false};

        for (int q = 0; q < questions.size(); q++) {
            int questionIndex = q;
            Question question = questions.get(q);
            card.addView(text(context, question.question(), TEXT, 14, true), matchWidth(12, 6));

            List<LinearLayout> rows = new ArrayList<>();
            for (int o = 0; o < question.options().size(); o++) {
                int optionIndex = o;
                LinearLayout row = horizontal(context);
                row.setPadding(Dim.dp10, Dim.dp(9), Dim.dp10, Dim.dp(9));

                FrameLayout radio = new FrameLayout(context);
                View dot = new View(context);
                dot.setBackground(rounded(TEXT, 6, null));
                radio.addView(dot, new FrameLayout.LayoutParams(Dim.dp8, Dim.dp8, Gravity.CENTER));
                row.addView(radio, new LinearLayout.LayoutParams(Dim.dp(18), Dim.dp(18)));

                row.addView(text(context, question.options().get(o), TEXT_SOFT, 13, false),
                        weight(1, 10, 0));
                row.setOnClickListener(v -> {
                    if (answered[0] || actions.isBusy()) return;
                    haptic(v);
                    selected[questionIndex] = selected[questionIndex] == optionIndex ? -1 : optionIndex;
                    for (int i = 0; i < rows.size(); i++) {
                        styleOption(rows.get(i), i == selected[questionIndex]);
                    }
                });
                styleOption(row, false);
                rows.add(row);
                card.addView(row, matchWidth(0, 6));
            }
        }

        card.addView(text(context, str("morphe_music_ask_music_questions_hint"), TEXT_LAVENDER, 11.5f, false),
                matchWidth(6, 0));

        LinearLayout buttons = horizontal(context);
        Button[] submit = new Button[1];
        Button[] skip = new Button[1];
        submit[0] = gradientButton(context, str("morphe_music_ask_music_questions_submit"), () -> {
            if (answered[0] || actions.isBusy()) return;
            List<String> answers = new ArrayList<>();
            for (int i = 0; i < questions.size(); i++) {
                if (selected[i] < 0) continue;
                Question question = questions.get(i);
                answers.add(question.question() + ": " + question.options().get(selected[i]));
            }
            if (answers.isEmpty()) {
                Utils.showToastShort(str("morphe_music_ask_music_questions_none"));
                return;
            }
            answered[0] = true;
            submit[0].setText(str("morphe_music_ask_music_questions_submitted"));
            submit[0].setAlpha(0.55f);
            skip[0].setAlpha(0.45f);
            actions.onSend(String.join(" | ", answers));
        });
        skip[0] = secondaryButton(context, str("morphe_music_ask_music_questions_skip"), () -> {
            if (answered[0] || actions.isBusy()) return;
            answered[0] = true;
            submit[0].setAlpha(0.45f);
            skip[0].setText(str("morphe_music_ask_music_questions_skipped"));
            skip[0].setAlpha(0.55f);
            actions.onSend(str("morphe_music_ask_music_questions_skip_message"));
        });
        buttons.addView(submit[0], buttonWeight(1.2f, 0, 6));
        buttons.addView(skip[0], buttonWeight(1, 0, 0));
        card.addView(buttons, matchWidth(10, 0));
        return card;
    }

    private static void styleOption(LinearLayout row, boolean selected) {
        row.setBackground(rounded(selected ? SELECTED_ROW : ROW, 12, selected ? PINK : ROW_BORDER));
        FrameLayout radio = (FrameLayout) row.getChildAt(0);
        radio.setBackground(rounded(selected ? PINK : CARD, 10, selected ? PINK : PURPLE_DARK));
        radio.getChildAt(0).setVisibility(selected ? View.VISIBLE : View.GONE);
    }

    static View song(Context context, Track track, Actions actions) {
        LinearLayout card = card(context);
        card.addView(badge(context, str("morphe_music_ask_music_song")));
        card.addView(header(context, track, track.title(), track.artist(), 64, 16), matchWidth(10, 0));

        LinearLayout buttons = horizontal(context);
        buttons.addView(gradientButton(context, str("morphe_music_ask_music_play"),
                () -> actions.onPlay(List.of(track))), buttonWeight(1, 0, 5));
        buttons.addView(secondaryButton(context, str("morphe_music_ask_music_lyrics"), () -> {
            if (!actions.isBusy()) actions.onSend(str("morphe_music_ask_music_lyrics_message", track.label()));
        }), buttonWeight(0.95f, 2, 5));
        buttons.addView(secondaryButton(context, str("morphe_music_ask_music_similar"), () -> {
            if (!actions.isBusy()) actions.onSend(str("morphe_music_ask_music_similar_message", track.label()));
        }), buttonWeight(1.25f, 2, 0));
        card.addView(buttons, matchWidth(12, 0));
        return card;
    }

    static View lyrics(Context context, LyricsCard lyrics, Actions actions) {
        Track track = new Track(lyrics.title(), lyrics.artist());
        LinearLayout card = card(context);
        card.addView(badge(context, str("morphe_music_ask_music_lyrics_badge", lyrics.provider())));
        card.addView(header(context, track, lyrics.title(), lyrics.artist(), 58, 16), matchWidth(10, 0));

        boolean hasMeaning = !lyrics.meaning().isEmpty();
        boolean[] showMeaning = {lyrics.meaningFirst() && hasMeaning};
        boolean[] expanded = {false};

        LinearLayout tabs = horizontal(context);
        TextView lyricsTab = tab(context, str("morphe_music_ask_music_lyrics"));
        TextView meaningTab = tab(context, str("morphe_music_ask_music_meaning"));
        tabs.addView(lyricsTab, weight(1, 0, 5));
        if (hasMeaning) tabs.addView(meaningTab, weight(1, 5, 0));
        card.addView(tabs, matchWidth(12, 0));

        TextView body = text(context, "", TEXT_SOFT, 13.5f, false);
        body.setLineSpacing(0, 1.32f);
        body.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
        body.setBackground(rounded(0xFF110D1B, 12, 0xFF2E2247));
        body.setTextIsSelectable(true);
        card.addView(body, matchWidth(10, 0));

        TextView expand = text(context, "", PINK_LIGHT, 12, false);
        expand.setGravity(Gravity.CENTER);
        expand.setPadding(0, Dim.dp8, 0, Dim.dp4);
        card.addView(expand);

        Runnable refresh = () -> {
            styleTab(lyricsTab, !showMeaning[0]);
            styleTab(meaningTab, showMeaning[0]);
            body.setText(showMeaning[0] ? lyrics.meaning() : lyrics.lyrics());
            boolean full = expanded[0] || showMeaning[0];
            body.setMaxLines(full ? Integer.MAX_VALUE : COLLAPSED_LYRICS_LINES);
            body.setEllipsize(full ? null : TextUtils.TruncateAt.END);
            expand.setVisibility(showMeaning[0] ? View.GONE : View.VISIBLE);
            expand.setText(str(expanded[0] ? "morphe_music_ask_music_show_less" : "morphe_music_ask_music_show_lyrics"));
        };
        lyricsTab.setOnClickListener(v -> {
            showMeaning[0] = false;
            refresh.run();
        });
        meaningTab.setOnClickListener(v -> {
            showMeaning[0] = true;
            refresh.run();
        });
        expand.setOnClickListener(v -> {
            expanded[0] = !expanded[0];
            refresh.run();
        });
        refresh.run();

        LinearLayout buttons = horizontal(context);
        buttons.addView(gradientButton(context, str("morphe_music_ask_music_play"),
                () -> actions.onPlay(List.of(track))), buttonWeight(1, 0, 5));
        buttons.addView(secondaryButton(context, str("morphe_music_ask_music_copy"), () -> {
            Utils.setClipboard(showMeaning[0] ? lyrics.meaning() : lyrics.lyrics());
            Utils.showToastShort(str("morphe_music_ask_music_copied"));
        }), buttonWeight(0.9f, 2, 5));
        buttons.addView(secondaryButton(context, str("morphe_music_ask_music_similar_vibe"), () -> {
            if (!actions.isBusy()) actions.onSend(str("morphe_music_ask_music_similar_vibe_message", track.label()));
        }), buttonWeight(1.4f, 2, 0));
        card.addView(buttons, matchWidth(10, 0));
        return card;
    }

    static View playlist(Context context, Playlist playlist, Actions actions) {
        List<Track> tracks = playlist.tracks();
        LinearLayout card = card(context);

        LinearLayout brand = horizontal(context);
        TextView logo = text(context, "▶", TEXT, 10, false);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(rounded(0xFFFF0033, 10, null));
        brand.addView(logo, new LinearLayout.LayoutParams(Dim.dp20, Dim.dp20));
        brand.addView(text(context, str("morphe_music_ask_music_youtube_music"), TEXT, 13, true), weight(1, 8, 0));
        card.addView(brand);

        View divider = new View(context);
        divider.setBackgroundColor(0xFF33224A);
        LinearLayout.LayoutParams dividerParams = matchWidth(10, 12);
        dividerParams.height = Dim.dp1;
        card.addView(divider, dividerParams);

        LinearLayout header = horizontal(context);
        if (!tracks.isEmpty()) header.addView(thumbnail(context, tracks.get(0), 72, 12));
        LinearLayout meta = vertical(context);
        meta.addView(singleLine(text(context, playlist.title(), TEXT, 17, true), 2));
        meta.addView(text(context, str("morphe_music_ask_music_playlist_songs", tracks.size()), TEXT_LILAC, 13, false),
                matchWidth(4, 0));
        header.addView(meta, weight(1, 14, 0));
        card.addView(header);

        if (!playlist.description().isEmpty()) {
            card.addView(singleLine(text(context, playlist.description(), 0xFFE9D5FF, 13, false), 2),
                    matchWidth(12, 0));
        }

        LinearLayout rows = vertical(context);
        card.addView(rows, matchWidth(12, 0));
        trackRows(context, rows, tracks, false, actions);

        if (tracks.size() > COLLAPSED_TRACKS) {
            TextView showAll = text(context, str("morphe_music_ask_music_show_all", tracks.size()), PINK_LIGHT, 13, false);
            showAll.setGravity(Gravity.CENTER);
            showAll.setPadding(0, Dim.dp8, 0, Dim.dp6);
            boolean[] expanded = {false};
            showAll.setOnClickListener(v -> {
                expanded[0] = !expanded[0];
                trackRows(context, rows, tracks, expanded[0], actions);
                showAll.setText(expanded[0] ? str("morphe_music_ask_music_show_less")
                        : str("morphe_music_ask_music_show_all", tracks.size()));
            });
            card.addView(showAll);
        }

        LinearLayout buttons = horizontal(context);
        buttons.addView(gradientButton(context, str("morphe_music_ask_music_play_playlist"),
                () -> actions.onPlayPlaylist(playlist)), buttonWeight(2, 0, 8));
        buttons.addView(secondaryButton(context, str("morphe_music_ask_music_save"),
                () -> actions.onSave(playlist)), buttonWeight(1, 0, 0));
        card.addView(buttons, matchWidth(10, 0));
        return card;
    }

    private static void trackRows(Context context, LinearLayout rows, List<Track> tracks,
                                  boolean showAll, Actions actions) {
        rows.removeAllViews();
        int count = showAll ? tracks.size() : Math.min(COLLAPSED_TRACKS, tracks.size());
        for (int i = 0; i < count; i++) {
            Track track = tracks.get(i);
            LinearLayout row = horizontal(context);
            row.setPadding(Dim.dp4, Dim.dp7, Dim.dp4, Dim.dp7);
            row.setOnClickListener(v -> {
                haptic(v);
                actions.onPlay(List.of(track));
            });
            row.setOnLongClickListener(v -> {
                haptic(v);
                if (!actions.isBusy()) actions.onSend(str("morphe_music_ask_music_replace_message", track.label()));
                return true;
            });

            row.addView(thumbnail(context, track, 44, 8));
            LinearLayout texts = vertical(context);
            texts.addView(singleLine(text(context, track.title(), TEXT, 14, false), 1));
            texts.addView(singleLine(text(context, str("morphe_music_ask_music_song_by", track.artist()),
                    TEXT_LAVENDER, 12, false), 1));
            row.addView(texts, weight(1, 12, 0));

            TextView play = text(context, "▶", PINK_LIGHT, 12, false);
            play.setPadding(Dim.dp8, Dim.dp4, Dim.dp4, Dim.dp4);
            row.addView(play);
            rows.addView(row);
        }
    }

    /**
     * @return The thumbnail of a song, with its title and artist.
     */
    private static LinearLayout header(Context context, Track track, String title, String artist,
                                       int thumbnailDp, float titleSp) {
        LinearLayout header = horizontal(context);
        header.addView(thumbnail(context, track, thumbnailDp, 12));
        LinearLayout meta = vertical(context);
        meta.addView(singleLine(text(context, title, TEXT, titleSp, true), 2));
        if (!artist.isEmpty()) meta.addView(singleLine(text(context, artist, TEXT_LAVENDER, 13, false), 1));
        header.addView(meta, weight(1, 12, 0));
        return header;
    }

    private static ImageView thumbnail(Context context, Track track, int sizeDp, int radiusDp) {
        ImageView thumbnail = new ImageView(context);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setBackground(rounded(THUMBNAIL, radiusDp, null));
        thumbnail.setClipToOutline(true);
        thumbnail.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(sizeDp), Dim.dp(sizeDp)));
        AskMusicPlaylists.findVideoId(track, id -> ThumbnailLoader.load(thumbnail, id));
        return thumbnail;
    }

    private static View badge(Context context, String label) {
        LinearLayout row = horizontal(context);
        View dot = new View(context);
        dot.setBackground(rounded(PINK, 5, null));
        row.addView(dot, new LinearLayout.LayoutParams(Dim.dp(9), Dim.dp(9)));
        row.addView(text(context, label, TEXT_LILAC, 12, true), weight(1, 8, 0));
        return row;
    }

    private static TextView tab(Context context, String label) {
        TextView tab = text(context, label, TEXT, 12, true);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        return tab;
    }

    private static void styleTab(TextView tab, boolean active) {
        tab.setTextColor(active ? TEXT : TEXT_LAVENDER);
        tab.setBackground(rounded(active ? PURPLE_DARK : 0xFF1D162B, 12, active ? PINK : 0xFF3A2C59));
        tab.setTypeface(Typeface.DEFAULT_BOLD);
    }
}
