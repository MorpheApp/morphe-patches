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
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.speech.RecognizerIntent;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Question;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Session;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Turn;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.shared.ActivityResultFragment;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ThumbnailLoader;

/**
 * The chat of Ask Music.
 */
final class AskMusicStudioDialog {

    /** Longest side of an image sent to the AI. */
    private static final int MAX_IMAGE_SIZE = 1024;
    private static final int IMAGE_QUALITY = 85;
    /** Songs of a playlist shown before the button that shows them all. */
    private static final int COLLAPSED_TRACKS = 8;
    private static final int MAX_TITLE_LENGTH = 40;
    private static final int CORNER_RADIUS = 12;
    private static final int THUMBNAIL_CORNER_RADIUS = 4;
    private static final float SECONDARY_TEXT_ALPHA = 0.7f;

    private final Context context;
    private final CustomDialog dialog;
    private final ScrollView scrollView;
    private final LinearLayout chatLayout;
    private final EditText input;
    private final ImageView imagePreview;

    private final List<Turn> turns = new ArrayList<>();
    private String sessionId = AskMusicStore.newSessionId();
    private String sessionTitle = "";
    /** An image to send with the next message, and its JPEG as Base64. */
    @Nullable
    private Bitmap pendingImage;
    @Nullable
    private String pendingImageJpeg;
    @Nullable
    private View progressRow;
    private boolean busy;

    static void show(Context context) {
        new AskMusicStudioDialog(context).dialog.showFullHeight(true);
    }

    private AskMusicStudioDialog(Context context) {
        this.context = context;
        dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_ask_music_screen_title"))
                .setNeutralButton(str("morphe_music_ask_music_menu"),
                        () -> AskMusicMenu.show(context, this))
                .keepOpenOnNeutralClick()
                .setOkButton(str("morphe_music_ask_music_close"), () -> {})
                .setOkButtonAccented(false)
                .build();

        chatLayout = new LinearLayout(context);
        chatLayout.setOrientation(LinearLayout.VERTICAL);
        scrollView = new ScrollView(context);
        scrollView.addView(chatLayout);
        dialog.addContent(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        imagePreview = new ImageView(context);
        imagePreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imagePreview.setContentDescription(str("morphe_music_ask_music_remove_image"));
        imagePreview.setOnClickListener(v -> setPendingImage(null));
        imagePreview.setVisibility(View.GONE);
        dialog.addContent(imagePreview, imageParams(Gravity.START));

        input = CustomDialog.createEditText(context);
        input.setHint(str("morphe_music_ask_music_input_hint"));
        input.setMaxLines(4);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEND) return false;
            sendInput(false);
            return true;
        });

        LinearLayout inputRow = new LinearLayout(context);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        inputRow.addView(createIconButton("yt_outline_image_vd_theme_24",
                "morphe_music_ask_music_add_image", v -> pickImage()));
        inputRow.addView(createIconButton("yt_outline_mic_vd_theme_24",
                "morphe_music_ask_music_voice", v -> startVoiceInput()));
        inputRow.addView(createIconButton("yt_fill_send_vd_theme_24",
                "morphe_music_ask_music_send", v -> sendInput(false)));
        dialog.addContent(inputRow, cardParams());

        showWelcome();
    }

    private ImageButton createIconButton(String icon, String description, View.OnClickListener onClick) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(ResourceUtils.getDrawableIdentifier(icon));
        button.setImageTintList(ColorStateList.valueOf(ThemeUtils.getDialogTextColor()));
        button.setBackground(null);
        button.setContentDescription(str(description));
        button.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        button.setOnClickListener(onClick);
        return button;
    }

    // Chats.

    void newChat() {
        if (busy) return;
        turns.clear();
        sessionId = AskMusicStore.newSessionId();
        sessionTitle = "";
        setPendingImage(null);
        showWelcome();
    }

    void openChat(Session session) {
        if (busy) return;
        turns.clear();
        turns.addAll(session.turns());
        sessionId = session.id();
        sessionTitle = session.title();
        chatLayout.removeAllViews();
        for (Turn turn : turns) addTurn(turn);
        scrollToEnd();
    }

    /**
     * Starts a new chat if the chat that is open is deleted.
     *
     * @param id ID of the chat deleted, or null if all are.
     */
    void onChatDeleted(@Nullable String id) {
        if (id == null || id.equals(sessionId)) newChat();
    }

    void onEndpointSaved() {
        if (turns.isEmpty()) showWelcome();
    }

    private void showWelcome() {
        chatLayout.removeAllViews();
        chatLayout.addView(createText(str("morphe_music_ask_music_welcome"), false));

        if (!AskMusicClient.isConfigured()) {
            Button setup = CustomDialog.createAccentButton(context,
                    str("morphe_music_ask_music_ai_endpoint_title"), () -> AskMusicMenu.showAiEndpoint(context, this));
            chatLayout.addView(setup, cardParams());
        }

        List<String> suggestions = new ArrayList<>();
        if (!AskMusicStore.loadMemory().isEmpty()) {
            suggestions.add(str("morphe_music_ask_music_suggestion_taste"));
        }
        suggestions.add(str("morphe_music_ask_music_suggestion_night_drive"));
        suggestions.add(str("morphe_music_ask_music_suggestion_workout"));
        suggestions.add(str("morphe_music_ask_music_suggestion_meaning"));
        ChoiceGroup<String> chips = ChoiceGroup.chips(context, suggestion -> send(suggestion, false));
        chips.setOptions(suggestions, suggestion -> suggestion);
        chatLayout.addView(chips.getView(), cardParams());
    }

    // Sending.

    /**
     * @param playReply If the songs of the reply play right away, as for a voice message.
     */
    private void sendInput(boolean playReply) {
        String text = input.getText().toString().trim();
        if (text.isEmpty() && pendingImageJpeg != null) text = str("morphe_music_ask_music_image_message");
        if (text.isEmpty() || busy) return;
        input.setText("");
        send(text, playReply);
    }

    private void send(String text, boolean playReply) {
        if (busy) return;
        if (!AskMusicClient.isConfigured()) {
            Utils.showToastLong(str("morphe_music_ask_music_ai_endpoint_missing"));
            AskMusicMenu.showAiEndpoint(context, this);
            return;
        }

        if (turns.isEmpty()) {
            chatLayout.removeAllViews();
            sessionTitle = text.length() > MAX_TITLE_LENGTH ? text.substring(0, MAX_TITLE_LENGTH) + "..." : text;
        }
        if (pendingImage != null) {
            ImageView image = new ImageView(context);
            image.setImageBitmap(pendingImage);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            chatLayout.addView(image, imageParams(Gravity.END));
        }
        Turn turn = new Turn(text, pendingImageJpeg, null);
        turns.add(turn);
        addTurn(turn);
        setPendingImage(null);
        requestReply(playReply);
    }

    private void requestReply(boolean playReply) {
        setBusy(true);
        List<Turn> chat = new ArrayList<>(turns);
        Utils.runOnBackgroundThread(() -> {
            try {
                Reply reply = AskMusicClient.reply(chat, AskMusicStore.loadMemory().toPrompt());
                if (!reply.memory().isEmpty()) AskMusicStore.addMemory(reply.memory());
                Utils.runOnMainThread(() -> onReply(reply, playReply));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Ask Music reply failed", ex);
                Utils.runOnMainThread(() -> onError(ex.getMessage()));
            }
        });
    }

    private void onReply(Reply reply, boolean playReply) {
        setBusy(false);
        Turn turn = new Turn(reply.message(), null, reply);
        turns.add(turn);
        addTurn(turn);
        scrollToEnd();

        List<Track> tracks = reply.playlist().tracks();
        if (playReply && !tracks.isEmpty()) AskMusicPlaylists.play(context, tracks);
        Session session = new Session(sessionId, sessionTitle, System.currentTimeMillis(), new ArrayList<>(turns));
        Utils.runOnBackgroundThread(() -> AskMusicStore.saveSession(session));
    }

    private void onError(@Nullable String error) {
        setBusy(false);
        LinearLayout errorLayout = new LinearLayout(context);
        errorLayout.setOrientation(LinearLayout.VERTICAL);
        errorLayout.addView(createText(str("morphe_music_ask_music_error", error == null ? "" : error), true));
        errorLayout.addView(CustomDialog.createButton(context, str("morphe_music_ask_music_retry"), () -> {
            chatLayout.removeView(errorLayout);
            requestReply(false);
        }), cardParams());
        chatLayout.addView(errorLayout, cardParams());
        scrollToEnd();
    }

    private void setBusy(boolean isBusy) {
        busy = isBusy;
        if (progressRow != null) {
            chatLayout.removeView(progressRow);
            progressRow = null;
        }
        if (!isBusy) return;

        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar progress = new ProgressBar(context);
        progress.setIndeterminate(true);
        row.addView(progress, new LinearLayout.LayoutParams(Dim.dp24, Dim.dp24));
        TextView text = createText(str("morphe_music_ask_music_thinking"), false);
        text.setPadding(Dim.dp8, 0, 0, 0);
        row.addView(text);
        progressRow = row;
        chatLayout.addView(row, cardParams());
        scrollToEnd();
    }

    // Image and voice.

    private void pickImage() {
        LyricsBackgroundStyle.pickImage(context, str("morphe_music_ask_music_add_image"),
                () -> {}, (bitmap, failed) -> {
                    if (failed) Utils.showToastShort(str("morphe_music_ask_music_image_failed"));
                    if (bitmap != null) setPendingImage(scale(bitmap));
                });
    }

    private static Bitmap scale(Bitmap bitmap) {
        int longestSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (longestSide <= MAX_IMAGE_SIZE) return bitmap;
        float factor = (float) MAX_IMAGE_SIZE / longestSide;
        return Bitmap.createScaledBitmap(bitmap, Math.round(bitmap.getWidth() * factor),
                Math.round(bitmap.getHeight() * factor), true);
    }

    private void setPendingImage(@Nullable Bitmap image) {
        pendingImage = image;
        pendingImageJpeg = null;
        if (image != null) {
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            image.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, jpeg);
            pendingImageJpeg = Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
        }
        imagePreview.setImageBitmap(image);
        imagePreview.setVisibility(image == null ? View.GONE : View.VISIBLE);
    }

    /**
     * Sends what the user says, and plays the songs of the reply.
     */
    private void startVoiceInput() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, str("morphe_music_ask_music_voice_prompt"));
        boolean started = intent.resolveActivity(context.getPackageManager()) != null
                && ActivityResultFragment.start(context, intent, (resultCode, data) -> {
            if (resultCode != Activity.RESULT_OK || data == null) return;
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results == null || results.isEmpty()) return;
            input.setText(results.get(0));
            sendInput(true);
        });
        if (!started) Utils.showToastLong(str("morphe_music_ask_music_voice_unavailable"));
    }

    // Chat views.

    private void addTurn(Turn turn) {
        Reply reply = turn.reply();
        if (reply == null) {
            TextView bubble = createText(turn.text(), true);
            bubble.setBackground(CustomDialog.createRoundedBackground(CORNER_RADIUS,
                    ThemeUtils.getEditTextBackground()));
            bubble.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
            LinearLayout.LayoutParams params = cardParams();
            params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.END;
            params.leftMargin = Dim.dp48;
            chatLayout.addView(bubble, params);
            return;
        }

        chatLayout.addView(createText(reply.message(), true), cardParams());
        if (!reply.memory().isEmpty()) {
            TextView memory = createSecondaryText(str("morphe_music_ask_music_memory_saved", reply.memory()));
            memory.setOnClickListener(v -> AskMusicMenu.showMemory(context));
            chatLayout.addView(memory, cardParams());
        }
        if (!reply.questions().isEmpty()) chatLayout.addView(createQuestions(reply.questions()), cardParams());
        if (reply.lyrics() != null) chatLayout.addView(createLyrics(reply.lyrics()), cardParams());
        if (!reply.playlist().tracks().isEmpty()) {
            chatLayout.addView(createTracks(reply.playlist(),
                    AskMusicData.MODE_PLAYLIST.equals(reply.mode())), cardParams());
        }
    }

    /**
     * @return Multiple choice questions, which the user answers with one message.
     */
    private View createQuestions(List<Question> questions) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        List<ChoiceGroup<String>> groups = new ArrayList<>();
        for (Question question : questions) {
            layout.addView(CustomDialog.createSectionTitle(context, question.question()), cardParams());
            ChoiceGroup<String> options = ChoiceGroup.chips(context);
            options.setOptions(question.options(), option -> option);
            groups.add(options);
            layout.addView(options.getView());
        }

        Button answer = CustomDialog.createAccentButton(context, str("morphe_music_ask_music_answer"), null);
        answer.setOnClickListener(v -> {
            StringBuilder message = new StringBuilder();
            for (int i = 0; i < questions.size(); i++) {
                String option = groups.get(i).getChecked();
                if (option != null) message.append(questions.get(i).question()).append(' ').append(option).append('\n');
            }
            if (message.length() == 0 || busy) return;
            answer.setEnabled(false);
            send(message.toString().trim(), false);
        });
        layout.addView(answer, cardParams());
        return layout;
    }

    /**
     * @return The lyrics and their meaning, one at a time.
     */
    private View createLyrics(LyricsCard card) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(CustomDialog.createSectionTitle(context, str("morphe_music_ask_music_lyrics_source",
                card.title(), card.artist(), card.provider())));

        TextView text = createText("", true);
        String lyrics = str("morphe_music_ask_music_lyrics");
        String meaning = str("morphe_music_ask_music_meaning");
        Consumer<String> showTab = tab -> text.setText(tab.equals(meaning) ? card.meaning() : card.lyrics());
        String firstTab = card.meaningFirst() && !card.meaning().isEmpty() ? meaning : lyrics;
        if (!card.meaning().isEmpty()) {
            ChoiceGroup<String> tabs = ChoiceGroup.chips(context, showTab);
            tabs.setOptions(List.of(lyrics, meaning), tab -> tab);
            tabs.setChecked(firstTab);
            layout.addView(tabs.getView(), cardParams());
        }
        showTab.accept(firstTab);
        layout.addView(text, cardParams());
        return layout;
    }

    /**
     * @return The songs, which play on a tap. A long press asks for another song in place of one.
     */
    private View createTracks(Playlist playlist, boolean isPlaylist) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackground(CustomDialog.createRoundedBackground(CORNER_RADIUS, ThemeUtils.getEditTextBackground()));
        layout.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp12);

        if (isPlaylist && !playlist.title().isEmpty()) {
            TextView title = createText(playlist.title(), false);
            title.setTextSize(16);
            layout.addView(title);
            if (!playlist.description().isEmpty()) layout.addView(createSecondaryText(playlist.description()));
        }

        List<Track> tracks = playlist.tracks();
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        layout.addView(rows);
        // Not a button that shows only one more song.
        int shown = tracks.size() > COLLAPSED_TRACKS + 1 ? COLLAPSED_TRACKS : tracks.size();
        for (Track track : tracks.subList(0, shown)) rows.addView(createTrackRow(track));
        if (shown < tracks.size()) {
            Button showAll = CustomDialog.createButton(context,
                    str("morphe_music_ask_music_show_all", tracks.size()), null);
            showAll.setOnClickListener(v -> {
                for (Track track : tracks.subList(shown, tracks.size())) rows.addView(createTrackRow(track));
                layout.removeView(showAll);
            });
            layout.addView(showAll, cardParams());
        }

        Button play = CustomDialog.createAccentButton(context, str(isPlaylist
                ? "morphe_music_ask_music_play_all" : "morphe_music_ask_music_play"),
                () -> AskMusicPlaylists.play(context, tracks));
        if (!isPlaylist) {
            layout.addView(play, cardParams());
            return layout;
        }

        Playlist saved = playlist.title().isEmpty()
                ? new Playlist(sessionTitle, playlist.description(), tracks) : playlist;
        Button save = CustomDialog.createButton(context, str("morphe_music_ask_music_save"), () -> {
            Utils.runOnBackgroundThread(() -> AskMusicStore.savePlaylist(saved));
            Utils.showToastShort(str("morphe_music_ask_music_saved", saved.title()));
        });
        layout.addView(CustomDialog.createButtonRow(context, save, play));
        return layout;
    }

    private View createTrackRow(Track track) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp8, 0, 0);

        ImageView thumbnail = new ImageView(context);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setBackground(CustomDialog.createRoundedBackground(THUMBNAIL_CORNER_RADIUS,
                ThemeUtils.getDialogBackgroundColor()));
        thumbnail.setClipToOutline(true);
        row.addView(thumbnail, new LinearLayout.LayoutParams(Dim.dp40, Dim.dp40));
        AskMusicPlaylists.findVideoId(track, id -> ThumbnailLoader.load(thumbnail, id));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Dim.dp12, 0, 0, 0);
        TextView title = createText(track.title(), false);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        if (!track.artist().isEmpty()) texts.addView(createSecondaryText(track.artist()));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        row.setOnClickListener(v -> AskMusicPlaylists.play(context, List.of(track)));
        row.setOnLongClickListener(v -> {
            send(str("morphe_music_ask_music_replace_message", track.label()), false);
            return true;
        });
        return row;
    }

    private TextView createText(String text, boolean selectable) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(15);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        view.setTextIsSelectable(selectable);
        return view;
    }

    private TextView createSecondaryText(String text) {
        TextView view = createText(text, false);
        view.setTextSize(13);
        view.setAlpha(SECONDARY_TEXT_ALPHA);
        return view;
    }

    private static LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp8;
        return params;
    }

    private static LinearLayout.LayoutParams imageParams(int gravity) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp48 * 2, Dim.dp48 * 2);
        params.topMargin = Dim.dp8;
        params.gravity = gravity;
        return params;
    }

    private void scrollToEnd() {
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }
}
