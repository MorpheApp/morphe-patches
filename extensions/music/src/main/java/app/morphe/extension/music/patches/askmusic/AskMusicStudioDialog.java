/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.askmusic.AskMusicStyle.*;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.SoundFxDialog;
import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Session;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Turn;
import app.morphe.extension.music.patches.askmusic.AskMusicStore.Memory;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.AskMusicAiPreference;
import app.morphe.extension.music.shared.ActivityResultFragment;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * The chat of Ask Music, a sheet with a drawer of the chats, the memory and the AI settings.
 */
final class AskMusicStudioDialog {

    /** Longest side of an image sent to the AI. */
    private static final int MAX_IMAGE_SIZE = 1024;
    private static final int IMAGE_QUALITY = 85;
    /** Characters of the first message used as the title of a chat. */
    private static final int MAX_TITLE_LENGTH = 36;
    /** Distance the sheet is dragged down to close it. */
    private static final int DISMISS_DRAG_DP = 110;
    private static final int DRAWER_WIDTH_DP = 300;
    private static final float DRAWER_MAX_SCREEN_FRACTION = 0.82f;
    private static final int ANIMATION_MS = 200;
    private static final float SEND_DISABLED_ALPHA = 0.38f;
    private static final long TYPING_TICK_MS = 1000;
    /** Seconds before the thinking text shows how long it takes. */
    private static final int TYPING_SHOW_SECONDS = 2;

    private final Context context;
    private final Dialog dialog;
    private final LinearLayout shell;
    private final FrameLayout drawerOverlay;
    private final LinearLayout drawer;
    private final AskMusicGlowViews.AuraGlowBackgroundDrawable auraBackground;
    private final AskMusicGlowViews.GlowingPillDrawable inputBackground;
    private final ScrollView chatScroll;
    private final LinearLayout chatLayout;
    private final LinearLayout pendingImageBar;
    private final ImageView pendingImageThumbnail;
    private final EditText input;
    private final TextView sendButton;
    private final ImageView voiceButton;
    private final LinearLayout voiceBar;
    private final View voiceDot;
    private final AskMusicVoiceInput voiceInput;

    private final List<Turn> turns = new ArrayList<>();
    private String sessionId = AskMusicStore.newSessionId();
    private String sessionTitle = "";

    @Nullable
    private Bitmap pendingImage;
    @Nullable
    private String pendingImageJpeg;
    @Nullable
    private View typingRow;
    @Nullable
    private Runnable typingTicker;
    private boolean busy;

    private final AskMusicCardViews.Actions cardActions = new AskMusicCardViews.Actions() {
        @Override
        public void onSend(String text) {
            send(text, false);
        }

        @Override
        public void onPlay(List<Track> tracks) {
            AskMusicPlaylists.play(context, tracks);
        }

        @Override
        public void onPlayPlaylist(Playlist playlist) {
            AskMusicPlaylists.play(context, playlist.tracks());
            dialog.dismiss();
        }

        @Override
        public void onSave(Playlist playlist) {
            AskMusicStore.savePlaylist(playlist);
            Utils.setClipboard(AskMusicPlaylists.toM3u(playlist));
            Utils.showToastShort(str("morphe_music_ask_music_saved", playlist.title()));
            if (!Settings.ASK_MUSIC_YOUTUBE_TOKEN.get().trim().isEmpty()) AskMusicPlaylists.syncToYouTube(playlist);
        }

        @Override
        public boolean isBusy() {
            return busy;
        }

        @Override
        public void onUndoSoundFx() {
            Utils.showToastShort(str(SoundFxEngine.undo()
                    ? "morphe_music_ask_music_sound_undone"
                    : "morphe_music_ask_music_sound_nothing_to_undo"));
        }

        @Override
        public void onOpenSoundStudio() {
            SoundFxDialog.show(context);
        }
    };

    static void show(Context context) {
        new AskMusicStudioDialog(context).dialog.show();
    }

    private AskMusicStudioDialog(Context context) {
        this.context = context;
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = vertical(context);
        root.setBackgroundColor(0x66000000);
        View topSpacer = new View(context);
        topSpacer.setOnClickListener(v -> dialog.dismiss());
        root.addView(topSpacer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(30)));

        shell = vertical(context);
        auraBackground = new AskMusicGlowViews.AuraGlowBackgroundDrawable(context, 22);
        shell.setBackground(auraBackground);
        shell.addView(createDragHandle());
        shell.addView(createTopBar());

        chatScroll = new ScrollView(context);
        chatScroll.setFillViewport(true);
        chatScroll.setFocusable(false);
        chatScroll.setFocusableInTouchMode(false);
        chatLayout = vertical(context);
        chatLayout.setPadding(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp12);
        chatScroll.addView(chatLayout);
        shell.addView(chatScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = vertical(context);
        bottom.setPadding(Dim.dp12, Dim.dp4, Dim.dp12, Dim.dp12);
        pendingImageBar = horizontal(context);
        pendingImageBar.setPadding(Dim.dp10, Dim.dp6, Dim.dp10, Dim.dp6);
        pendingImageBar.setBackground(rounded(0xFF261B36, 14, PURPLE_DARK));
        pendingImageBar.setVisibility(View.GONE);
        pendingImageThumbnail = new ImageView(context);
        pendingImageThumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pendingImageThumbnail.setBackground(rounded(0xFF18181D, 8, null));
        pendingImageThumbnail.setClipToOutline(true);
        pendingImageBar.addView(pendingImageThumbnail, new LinearLayout.LayoutParams(Dim.dp(42), Dim.dp(42)));
        pendingImageBar.addView(text(context, str("morphe_music_ask_music_image_attached"), 0xFFF5D0FE, 12, false),
                weight(1, 10, 0));
        TextView removeImage = text(context, "✕", TEXT, 14, false);
        removeImage.setPadding(Dim.dp8, Dim.dp4, Dim.dp4, Dim.dp4);
        removeImage.setContentDescription(str("morphe_music_ask_music_remove_image"));
        removeImage.setOnClickListener(v -> setPendingImage(null, null));
        pendingImageBar.addView(removeImage);
        bottom.addView(pendingImageBar, matchWidth(0, 8));

        voiceInput = new AskMusicVoiceInput(context);
        voiceBar = horizontal(context);
        voiceBar.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        voiceBar.setBackground(rounded(0xFF261538, 14, PINK));
        voiceBar.setVisibility(View.GONE);
        voiceDot = new View(context);
        voiceDot.setBackground(rounded(PINK, 6, null));
        voiceBar.addView(voiceDot, new LinearLayout.LayoutParams(Dim.dp10, Dim.dp10));
        voiceBar.addView(text(context, str("morphe_music_ask_music_voice_listening"), 0xFFF5D0FE, 12, false),
                weight(1, 10, 0));
        TextView stopVoice = text(context, str("morphe_music_ask_music_voice_stop"), TEXT_DANGER, 12, true);
        stopVoice.setPadding(Dim.dp8, Dim.dp2, Dim.dp4, Dim.dp2);
        stopVoice.setOnClickListener(v -> stopVoiceInput());
        voiceBar.addView(stopVoice);
        bottom.addView(voiceBar, matchWidth(0, 8));

        LinearLayout pill = horizontal(context);
        pill.setPadding(Dim.dp10, Dim.dp6, Dim.dp8, Dim.dp6);
        inputBackground = new AskMusicGlowViews.GlowingPillDrawable(context, 28);
        pill.setBackground(inputBackground);
        ImageView imageButton = icon(context, "yt_outline_image_vd_theme_24", 0xFFE9D5FF,
                str("morphe_music_ask_music_add_image"));
        imageButton.setOnClickListener(v -> {
            haptic(v);
            pickImage();
        });
        pill.addView(imageButton, new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36));

        input = new EditText(context);
        input.setHintTextColor(TEXT_MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(15);
        input.setMaxLines(4);
        input.setBackground(null);
        input.setPadding(Dim.dp4, Dim.dp8, Dim.dp8, Dim.dp8);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollToEnd();
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEND) return false;
            stopVoiceInput();
            sendInput(false);
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendButton();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        pill.addView(input, weight(1, 0, 0));

        voiceButton = icon(context, "yt_outline_mic_vd_theme_24", TEXT_LAVENDER,
                str("morphe_music_ask_music_voice"));
        voiceButton.setOnClickListener(v -> {
            haptic(v);
            startVoiceInput();
        });
        LinearLayout.LayoutParams voiceParams = new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36);
        voiceParams.rightMargin = Dim.dp4;
        pill.addView(voiceButton, voiceParams);

        sendButton = text(context, "↑", TEXT, 18, true);
        sendButton.setGravity(Gravity.CENTER);
        sendButton.setContentDescription(str("morphe_music_ask_music_send"));
        sendButton.setBackground(gradient(20));
        sendButton.setOnClickListener(v -> {
            haptic(v);
            stopVoiceInput();
            sendInput(false);
        });
        pill.addView(sendButton, new LinearLayout.LayoutParams(Dim.dp(38), Dim.dp(38)));
        bottom.addView(pill);
        shell.addView(bottom);

        FrameLayout sheet = new FrameLayout(context);
        sheet.addView(shell);
        drawerOverlay = new FrameLayout(context);
        drawerOverlay.setBackgroundColor(0x88000000);
        drawerOverlay.setVisibility(View.GONE);
        drawerOverlay.setOnClickListener(v -> closeDrawer());
        drawer = vertical(context);
        drawer.setBackground(rounded(0xFF130F1E, 18, 0xFF5B21B6));
        drawer.setPadding(Dim.dp16, Dim.dp(18), Dim.dp16, Dim.dp16);
        drawer.setClickable(true);
        drawerOverlay.addView(drawer, new FrameLayout.LayoutParams(drawerWidth(),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));
        sheet.addView(drawerOverlay);
        root.addView(sheet, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottomInset;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottomInset = Math.max(ime.bottom, bars.bottom);
            } else {
                top = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
            }
            if (v.getPaddingTop() != top || v.getPaddingBottom() != bottomInset) {
                v.setPadding(0, top, 0, bottomInset);
                scrollToEnd();
            }
            return insets;
        });

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            stopTypingTicker();
            voiceInput.stop();
            auraBackground.stop();
            inputBackground.stop();
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(false);
        }

        List<Session> sessions = AskMusicStore.loadSessions();
        if (sessions.isEmpty()) {
            showWelcome();
        } else {
            openChat(sessions.get(0));
        }
        updateSendButton();
    }

    private int drawerWidth() {
        return Math.min(Dim.dp(DRAWER_WIDTH_DP),
                (int) (context.getResources().getDisplayMetrics().widthPixels * DRAWER_MAX_SCREEN_FRACTION));
    }

    // Header.

    private View createDragHandle() {
        LinearLayout handleArea = vertical(context);
        handleArea.setGravity(Gravity.CENTER);
        handleArea.setPadding(0, Dim.dp10, 0, Dim.dp6);
        View handle = new View(context);
        handle.setBackground(rounded(0xFF7C7494, 4, null));
        handleArea.addView(handle, new LinearLayout.LayoutParams(Dim.dp40, Dim.dp4));

        float[] startY = {0};
        handleArea.setOnTouchListener((v, event) -> {
            float distance = Math.max(0, event.getRawY() - startY[0]);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> startY[0] = event.getRawY();
                case MotionEvent.ACTION_MOVE -> shell.setTranslationY(distance);
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (distance > Dim.dp(DISMISS_DRAG_DP)) {
                        haptic(v);
                        shell.animate().translationY(shell.getHeight()).setDuration(ANIMATION_MS)
                                .withEndAction(dialog::dismiss).start();
                    } else {
                        shell.animate().translationY(0).setDuration(ANIMATION_MS).start();
                    }
                }
                default -> {
                    return false;
                }
            }
            return true;
        });
        return handleArea;
    }

    private View createTopBar() {
        LinearLayout bar = horizontal(context);
        bar.setPadding(Dim.dp(14), Dim.dp2, Dim.dp(14), Dim.dp10);

        ImageView menu = new ImageView(context);
        menu.setImageDrawable(new AskMusicGlowViews.HamburgerDrawable(context));
        menu.setPadding(Dim.dp6, Dim.dp6, Dim.dp10, Dim.dp6);
        menu.setContentDescription(str("morphe_music_ask_music_menu"));
        menu.setOnClickListener(v -> {
            haptic(v);
            openDrawer();
        });
        bar.addView(menu, new LinearLayout.LayoutParams(Dim.dp(38), Dim.dp36));

        bar.addView(text(context, str("morphe_music_ask_music_title"), TEXT, 18, true), weight(1, 4, 0));

        TextView newChat = text(context, "+", TEXT, 20, false);
        newChat.setGravity(Gravity.CENTER);
        newChat.setBackground(rounded(0xFF221A33, 18, 0xFF5B21B6));
        newChat.setContentDescription(str("morphe_music_ask_music_new_chat"));
        newChat.setOnClickListener(v -> {
            haptic(v);
            newChat();
        });
        bar.addView(newChat, new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36));
        return bar;
    }

    // Drawer.

    private void openDrawer() {
        updateDrawer();
        drawerOverlay.setVisibility(View.VISIBLE);
        drawer.setTranslationX(-drawerWidth());
        drawer.animate().translationX(0).setDuration(ANIMATION_MS).start();
    }

    private void closeDrawer() {
        drawer.animate().translationX(-drawerWidth()).setDuration(ANIMATION_MS)
                .withEndAction(() -> drawerOverlay.setVisibility(View.GONE)).start();
    }

    private void updateDrawer() {
        drawer.removeAllViews();

        Memory memory = AskMusicStore.loadMemory();
        LinearLayout memoryCard = vertical(context);
        memoryCard.setPadding(Dim.dp(14), Dim.dp(13), Dim.dp(14), Dim.dp(13));
        memoryCard.setBackground(rounded(0xFF1D162E, 14, VIOLET));
        memoryCard.setOnClickListener(v -> {
            closeDrawer();
            AskMusicPanelDialogs.showMemory(context, this::onMemoryChanged);
        });
        TextView memoryTitle = text(context, str("morphe_music_ask_music_memory"), TEXT, 16, false);
        memoryTitle.setTypeface(Typeface.SERIF, Typeface.BOLD);
        memoryCard.addView(memoryTitle);
        String memorySummary = !memory.summary().isEmpty() ? memory.summary()
                : memory.memories().isEmpty() ? str("morphe_music_ask_music_memory_card_empty")
                : str("morphe_music_ask_music_memory_card_count", memory.memories().size());
        memoryCard.addView(singleLine(text(context, memorySummary, TEXT_LAVENDER, 11, false), 2), matchWidth(4, 0));
        drawer.addView(memoryCard);

        LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC);
        LinearLayout aiRow = horizontal(context);
        aiRow.addView(drawerSetting(str("morphe_music_ask_music_model"), endpoint.model() + " ▾", TEXT),
                weight(1.45f, 0, 6));
        aiRow.addView(drawerSetting(str("morphe_music_ask_music_thinking_effort"),
                AskMusicAiPreference.reasoningEffortLabel() + " ▾", PINK_LIGHT), weight(0.85f, 0, 0));
        drawer.addView(aiRow, matchWidth(12, 0));

        LinearLayout chipRow = horizontal(context);
        TextView endpointChip = chip(context, str("morphe_music_ask_music_ai_endpoint_title"));
        endpointChip.setOnClickListener(v -> showAiEndpoint());
        chipRow.addView(endpointChip, weight(1, 0, 6));
        TextView playlistsChip = chip(context, str("morphe_music_ask_music_saved_playlists"));
        playlistsChip.setOnClickListener(v -> {
            closeDrawer();
            AskMusicPanelDialogs.showSavedPlaylists(context);
        });
        chipRow.addView(playlistsChip, weight(1.2f, 0, 0));
        drawer.addView(chipRow, matchWidth(8, 0));

        LinearLayout chatsHeader = horizontal(context);
        chatsHeader.addView(text(context, str("morphe_music_ask_music_recent_chats"), TEXT_LAVENDER, 12, true),
                weight(1, 0, 0));
        TextView clear = text(context, str("morphe_music_ask_music_clear"), TEXT_DANGER, 11, false);
        clear.setOnClickListener(v -> {
            AskMusicStore.clearSessions();
            newChat();
            updateDrawer();
        });
        chatsHeader.addView(clear);
        drawer.addView(chatsHeader, matchWidth(16, 8));

        LinearLayout chats = vertical(context);
        ScrollView chatsScroll = new ScrollView(context);
        chatsScroll.addView(chats);
        drawer.addView(chatsScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        List<Session> sessions = AskMusicStore.loadSessions();
        if (sessions.isEmpty()) {
            chats.addView(AskMusicPanelDialogs.emptyText(context, str("morphe_music_ask_music_recent_chats_empty")));
        }
        for (Session session : sessions) {
            LinearLayout row = horizontal(context);
            row.setPadding(Dim.dp10, Dim.dp(9), Dim.dp8, Dim.dp(9));
            row.setBackground(rounded(0xFF1B152A, 10, session.id().equals(sessionId) ? PINK : ROW_BORDER));

            LinearLayout info = vertical(context);
            info.setOnClickListener(v -> {
                openChat(session);
                closeDrawer();
            });
            info.addView(singleLine(text(context, session.title(), TEXT, 13, false), 1));
            info.addView(text(context, str("morphe_music_ask_music_chat_info", session.turns().size(),
                    DateUtils.getRelativeTimeSpanString(session.updatedAt())), TEXT_MUTED, 10, false));
            row.addView(info, weight(1, 0, 0));

            TextView delete = text(context, "✕", TEXT_MUTED, 12, false);
            delete.setPadding(Dim.dp8, Dim.dp4, Dim.dp4, Dim.dp4);
            delete.setContentDescription(str("morphe_music_ask_music_delete"));
            delete.setOnClickListener(v -> {
                AskMusicStore.deleteSession(session.id());
                if (session.id().equals(sessionId)) newChat();
                updateDrawer();
            });
            row.addView(delete);
            chats.addView(row, matchWidth(0, 6));
        }
    }

    private View drawerSetting(String label, String value, int valueColor) {
        LinearLayout box = vertical(context);
        box.setPadding(Dim.dp(11), Dim.dp(9), Dim.dp(11), Dim.dp(9));
        box.setBackground(rounded(0xFF1A1626, 12, CARD_BORDER));
        box.setOnClickListener(v -> showAiEndpoint());
        box.addView(text(context, label, TEXT_MUTED, 10, false));
        box.addView(singleLine(text(context, value, valueColor, 12, true), 1));
        return box;
    }

    private void showAiEndpoint() {
        Activity activity = context instanceof Activity contextActivity ? contextActivity : Utils.getActivity();
        if (activity == null) {
            Logger.printDebug(() -> "No activity for the AI endpoint dialog");
            return;
        }
        AskMusicAiPreference.showDialog(activity, () -> {
            if (drawerOverlay.getVisibility() == View.VISIBLE) updateDrawer();
            if (turns.isEmpty()) showWelcome();
        });
    }

    private void onMemoryChanged() {
        if (turns.isEmpty()) showWelcome();
    }

    // Chats.

    private void newChat() {
        if (busy) return;
        stopVoiceInput();
        turns.clear();
        sessionId = AskMusicStore.newSessionId();
        sessionTitle = "";
        setPendingImage(null, null);
        showWelcome();
    }

    private void openChat(Session session) {
        if (busy) return;
        stopVoiceInput();
        turns.clear();
        chatLayout.removeAllViews();
        sessionId = session.id();
        sessionTitle = session.title();
        for (Turn turn : session.turns()) {
            turns.add(turn);
            addTurn(turn, null);
        }
        scrollToEnd();
    }

    private void showWelcome() {
        chatLayout.removeAllViews();
        LinearLayout welcome = vertical(context);
        welcome.setGravity(Gravity.CENTER_HORIZONTAL);
        welcome.setPadding(Dim.dp4, Dim.dp12, Dim.dp4, Dim.dp8);
        welcome.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1));
        welcome.addView(new AskMusicGlowViews.ThinkingView(context), new LinearLayout.LayoutParams(Dim.dp(56), Dim.dp(56)));
        welcome.addView(new AskMusicGlowViews.MorphingGlowTitleView(context, str("morphe_music_ask_music_welcome_title")),
                matchWidth(10, 0));

        if (!AskMusicClient.isConfigured()) {
            TextView setup = text(context, str("morphe_music_ask_music_ai_endpoint_missing"), TEXT, 14, false);
            setup.setPadding(Dim.dp16, Dim.dp10, Dim.dp16, Dim.dp10);
            setup.setBackground(gradient(18));
            setup.setOnClickListener(v -> showAiEndpoint());
            LinearLayout.LayoutParams setupParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            setupParams.topMargin = Dim.dp16;
            welcome.addView(setup, setupParams);
        }
        welcome.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1));

        List<String> suggestions = List.of(
                str(AskMusicStore.loadMemory().isEmpty() ? "morphe_music_ask_music_suggestion_workout"
                        : "morphe_music_ask_music_suggestion_taste"),
                str("morphe_music_ask_music_suggestion_night_drive"),
                str("morphe_music_ask_music_suggestion_trending"),
                str("morphe_music_ask_music_suggestion_meaning"));
        for (String suggestion : suggestions) {
            TextView chip = text(context, "✦  " + suggestion, TEXT_SOFT, 14, false);
            chip.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);
            chip.setBackground(rounded(0xFF181523, 16, CARD_BORDER));
            chip.setOnClickListener(v -> {
                haptic(v);
                send(suggestion, false);
            });
            welcome.addView(chip, matchWidth(0, 8));
        }
        chatLayout.addView(welcome, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
            showAiEndpoint();
            return;
        }

        if (turns.isEmpty()) {
            chatLayout.removeAllViews();
            sessionTitle = text.length() > MAX_TITLE_LENGTH ? text.substring(0, MAX_TITLE_LENGTH) + "..." : text;
        }
        Turn turn = new Turn(text, pendingImageJpeg, null);
        turns.add(turn);
        addTurn(turn, pendingImage);
        setPendingImage(null, null);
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
        addTurn(turn, null);

        List<Track> tracks = reply.playlist().tracks();
        if (playReply && !tracks.isEmpty()) AskMusicPlaylists.play(context, tracks);
        Session session = new Session(sessionId, sessionTitle, System.currentTimeMillis(), new ArrayList<>(turns));
        Utils.runOnBackgroundThread(() -> AskMusicStore.saveSession(session));
    }

    private void onError(@Nullable String error) {
        setBusy(false);
        LinearLayout card = horizontal(context);
        card.setPadding(Dim.dp(14), Dim.dp(11), Dim.dp12, Dim.dp(11));
        card.setBackground(rounded(0xFF1B121D, 14, 0xFF9D174D));
        card.addView(text(context, str("morphe_music_ask_music_error", error == null ? "" : error),
                0xFFFECDD3, 12.5f, false), weight(1, 0, 0));

        TextView retry = text(context, str("morphe_music_ask_music_retry"), TEXT, 12, true);
        retry.setPadding(Dim.dp(14), Dim.dp7, Dim.dp(14), Dim.dp7);
        retry.setBackground(rounded(VIOLET, 14, PINK));
        retry.setOnClickListener(v -> {
            if (busy) return;
            haptic(v);
            chatLayout.removeView(card);
            requestReply(false);
        });
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.leftMargin = Dim.dp10;
        card.addView(retry, retryParams);
        chatLayout.addView(card, matchWidth(0, 12));
        scrollToEnd();
    }

    private void setBusy(boolean isBusy) {
        busy = isBusy;
        stopTypingTicker();
        if (typingRow != null) {
            chatLayout.removeView(typingRow);
            typingRow = null;
        }
        if (!isBusy) return;

        LinearLayout row = horizontal(context);
        row.setPadding(Dim.dp4, Dim.dp8, Dim.dp4, Dim.dp12);
        row.addView(new AskMusicGlowViews.ThinkingView(context), new LinearLayout.LayoutParams(Dim.dp(42), Dim.dp(42)));
        TextView label = text(context, str("morphe_music_ask_music_thinking"), PINK_LIGHT, 14, true);
        row.addView(label, weight(1, 10, 0));
        typingRow = row;
        chatLayout.addView(row);
        scrollToEnd();

        long start = System.currentTimeMillis();
        typingTicker = new Runnable() {
            @Override
            public void run() {
                // Stopped, or replaced by the ticker of a newer message.
                if (typingTicker != this) return;
                long seconds = (System.currentTimeMillis() - start) / 1000;
                if (seconds >= TYPING_SHOW_SECONDS) {
                    label.setText(str("morphe_music_ask_music_thinking_seconds", seconds));
                }
                Utils.runOnMainThreadDelayed(this, TYPING_TICK_MS);
            }
        };
        Utils.runOnMainThreadDelayed(typingTicker, TYPING_TICK_MS);
    }

    private void stopTypingTicker() {
        typingTicker = null;
    }

    // Image and voice.

    private void updateSendButton() {
        boolean hasImage = pendingImageJpeg != null;
        sendButton.setAlpha(hasImage || input.getText().toString().trim().length() > 0 ? 1 : SEND_DISABLED_ALPHA);
        input.setHint(str(hasImage ? "morphe_music_ask_music_input_hint_image" : "morphe_music_ask_music_input_hint"));
    }

    private void pickImage() {
        if (busy) return;
        LyricsBackgroundStyle.pickImage(context, str("morphe_music_ask_music_add_image"),
                () -> {}, (bitmap, failed) -> {
                    if (failed) Utils.showToastShort(str("morphe_music_ask_music_image_failed"));
                    if (bitmap == null) return;
                    // Compressing can take a while, so it is done off the main thread.
                    Utils.runOnBackgroundThread(() -> {
                        Bitmap scaled = scale(bitmap);
                        String jpeg = toJpegBase64(scaled);
                        Utils.runOnMainThread(() -> setPendingImage(scaled, jpeg));
                    });
                });
    }

    private static Bitmap scale(Bitmap bitmap) {
        int longestSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (longestSide <= MAX_IMAGE_SIZE) return bitmap;
        float factor = (float) MAX_IMAGE_SIZE / longestSide;
        return Bitmap.createScaledBitmap(bitmap, Math.round(bitmap.getWidth() * factor),
                Math.round(bitmap.getHeight() * factor), true);
    }

    @WorkerThread
    private static String toJpegBase64(Bitmap image) {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        image.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, jpeg);
        return Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
    }

    /**
     * @param jpeg The image as Base64 JPEG, or null to clear the image.
     */
    private void setPendingImage(@Nullable Bitmap image, @Nullable String jpeg) {
        pendingImage = image;
        pendingImageJpeg = jpeg;
        pendingImageThumbnail.setImageBitmap(image);
        pendingImageBar.setVisibility(image == null ? View.GONE : View.VISIBLE);
        updateSendButton();
    }

    /**
     * Sends what the user says, and plays the songs of the reply.
     * Shows the words in the chat while they are said if the app can use the speech recognizer,
     * or else opens the speech recognizer.
     */
    private void startVoiceInput() {
        if (busy) return;
        if (voiceInput.isListening()) {
            stopVoiceInput();
            return;
        }
        if (AskMusicVoiceInput.isAvailable(context)) {
            startVoiceInputInChat();
            return;
        }

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, str("morphe_music_ask_music_voice_prompt"));
        // No resolveActivity check: the app manifest has no queries entry for speech recognition,
        // so on Android 11 and later it finds nothing even when a recognizer is installed.
        boolean started = ActivityResultFragment.start(context, intent, (resultCode, data) -> {
            if (resultCode != Activity.RESULT_OK || data == null) return;
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results == null || results.isEmpty()) return;
            input.setText(results.get(0));
            sendInput(true);
        });
        if (!started) Utils.showToastLong(str("morphe_music_ask_music_voice_unavailable"));
    }

    private void startVoiceInputInChat() {
        setVoiceListening(true);
        voiceInput.start(new AskMusicVoiceInput.Listener() {
            @Override
            public void onVolume(float rmsDb) {
                final float scale = 1f + Math.max(0f, Math.min(0.65f, (rmsDb + 2f) / 14f));
                voiceDot.setScaleX(scale);
                voiceDot.setScaleY(scale);
            }

            @Override
            public void onPartialText(String text) {
                input.setText(text);
                input.setSelection(text.length());
            }

            @Override
            public void onText(String text) {
                setVoiceListening(false);
                input.setText(text);
                sendInput(true);
            }

            @Override
            public void onError(@Nullable String message) {
                setVoiceListening(false);
                if (message != null) Utils.showToastShort(message);
            }
        });
    }

    private void stopVoiceInput() {
        voiceInput.stop();
        setVoiceListening(false);
    }

    private void setVoiceListening(boolean listening) {
        voiceBar.setVisibility(listening ? View.VISIBLE : View.GONE);
        voiceDot.setScaleX(1f);
        voiceDot.setScaleY(1f);
        voiceButton.setImageTintList(ColorStateList.valueOf(listening ? PINK : TEXT_LAVENDER));
    }

    // Chat views.

    /**
     * @param image The image the user sent, or null for none.
     */
    private void addTurn(Turn turn, @Nullable Bitmap image) {
        Reply reply = turn.reply();
        if (reply == null) {
            if (image != null) {
                ImageView imageView = new ImageView(context);
                imageView.setImageBitmap(image);
                imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                imageView.setBackground(rounded(0xFF261B36, 14, VIOLET));
                imageView.setClipToOutline(true);
                LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(Dim.dp(160), Dim.dp(120));
                imageParams.topMargin = Dim.dp6;
                imageParams.gravity = Gravity.END;
                chatLayout.addView(imageView, imageParams);
            }
            TextView bubble = text(context, turn.text(), TEXT, 15, false);
            bubble.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);
            bubble.setBackground(rounded(0xFF201830, 18, 0xFF5B21B6));
            bubble.setOnLongClickListener(v -> {
                Utils.setClipboard(turn.text());
                return true;
            });
            chatLayout.addView(bubble, matchWidth(6, 12));
            scrollToEnd();
            return;
        }

        if (!reply.message().isEmpty()) {
            TextView message = text(context, reply.message(), TEXT_SOFT, 15, false);
            message.setLineSpacing(0, 1.25f);
            message.setOnLongClickListener(v -> {
                Utils.setClipboard(reply.message());
                return true;
            });
            chatLayout.addView(message, matchWidth(0, 8));
        }

        if (!reply.memory().isEmpty()) {
            TextView memory = text(context, str("morphe_music_ask_music_memory_saved", reply.memory()),
                    0xFFF5D0FE, 11, false);
            memory.setPadding(Dim.dp10, Dim.dp(5), Dim.dp10, Dim.dp(5));
            memory.setBackground(rounded(0xFF231636, 10, VIOLET));
            memory.setEllipsize(TextUtils.TruncateAt.END);
            memory.setOnClickListener(v -> AskMusicPanelDialogs.showMemory(context, this::onMemoryChanged));
            LinearLayout.LayoutParams memoryParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            memoryParams.bottomMargin = Dim.dp10;
            chatLayout.addView(memory, memoryParams);
        }

        if (!reply.questions().isEmpty()) {
            addCard(AskMusicCardViews.questions(context, reply.questions(), cardActions));
        }
        if (reply.lyrics() != null) {
            addCard(AskMusicCardViews.lyrics(context, reply.lyrics(), cardActions));
        }
        if (reply.soundCard() != null) {
            addCard(AskMusicCardViews.soundCard(context, reply.soundCard(), cardActions));
        }
        List<Track> tracks = reply.playlist().tracks();
        if (AskMusicData.MODE_PLAYLIST.equals(reply.mode()) && !tracks.isEmpty()) {
            addCard(AskMusicCardViews.playlist(context, reply.playlist(), cardActions));
        } else {
            for (Track track : tracks) addCard(AskMusicCardViews.song(context, track, cardActions));
        }
        scrollToEnd();
    }

    private void addCard(View card) {
        chatLayout.addView(card, matchWidth(0, 16));
    }

    private void scrollToEnd() {
        chatScroll.post(() -> chatScroll.scrollTo(0, chatLayout.getHeight()));
    }
}
