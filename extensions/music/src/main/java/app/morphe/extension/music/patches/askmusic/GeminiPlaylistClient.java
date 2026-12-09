package app.morphe.extension.music.patches.askmusic;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class AskMusicStudioDialog {

    private final Context context;
    private final String initialSeed;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<GeminiPlaylistClient.ChatTurn> chatHistory = new ArrayList<>();

    private Dialog dialog;
    private ScrollView chatScroll;
    private LinearLayout chatContainer;
    private LinearLayout emptyStateView;
    private EditText inputBox;
    private TextView sendBtn;
    private LinearLayout typingRow;
    private boolean isBusy = false;

    public AskMusicStudioDialog(Context context, String seedTrack) {
        this.context = context;
        this.initialSeed = seedTrack == null ? "" : seedTrack.trim();
    }

    public void show() {
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(Color.parseColor("#0E0E10"));

        // 1. Minimal Gemini-style Top Bar
        shell.addView(buildTopBar());

        // 2. Scrollable Chat Area
        chatScroll = new ScrollView(context);
        chatScroll.setFillViewport(true);
        chatContainer = new LinearLayout(context);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        chatContainer.setPadding(pad, dp(8), pad, dp(16));
        chatScroll.addView(chatContainer);

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shell.addView(chatScroll, scrollLp);

        // 3. Bottom Floating "Ask Gemini" Pill Bar
        shell.addView(buildBottomInputBar());

        dialog.setContentView(shell);
        dialog.setOnDismissListener(d -> executor.shutdownNow());

        if (dialog.getWindow() != null) {
            int heightPx = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.88f);
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, heightPx);
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            dialog.getWindow().setBackgroundDrawable(roundedBg("#0E0E10", 20, "#232329"));
        }

        renderEmptyState();
        dialog.show();

        if (!initialSeed.isEmpty()) {
            sendMessage("Create a 15-song playlist inspired by " + initialSeed);
        }
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(14), dp(14), dp(10));

        TextView title = new TextView(context);
        title.setText("✦ Ask Music");
        title.setTextColor(Color.parseColor("#F4F4F5"));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView savedBtn = makeIconPill("Saved");
        savedBtn.setOnClickListener(v -> AskMusicToolbar.showSavedPlaylistsDialog(context));
        bar.addView(savedBtn);

        TextView newChatBtn = makeIconPill("New");
        newChatBtn.setOnClickListener(v -> resetChat());
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nLp.leftMargin = dp(6);
        bar.addView(newChatBtn, nLp);

        TextView closeBtn = makeIconPill("✕");
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.leftMargin = dp(6);
        bar.addView(closeBtn, cLp);

        return bar;
    }

    private View buildBottomInputBar() {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setPadding(dp(12), dp(6), dp(12), dp(14));
        wrapper.setBackgroundColor(Color.parseColor("#0E0E10"));

        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(6), dp(8), dp(6));
        pill.setBackground(roundedBg("#1E1F23", 28, "#303138"));

        TextView plusBtn = new TextView(context);
        plusBtn.setText("+");
        plusBtn.setTextColor(Color.parseColor("#E4E4E7"));
        plusBtn.setTextSize(22);
        plusBtn.setGravity(Gravity.CENTER);
        plusBtn.setPadding(dp(10), dp(2), dp(10), dp(4));
        plusBtn.setOnClickListener(v -> showApiKeyDialog());
        pill.addView(plusBtn);

        inputBox = new EditText(context);
        inputBox.setHint("Ask Gemini");
        inputBox.setHintTextColor(Color.parseColor("#8E9199"));
        inputBox.setTextColor(Color.WHITE);
        inputBox.setTextSize(15);
        inputBox.setMaxLines(4);
        inputBox.setBackgroundColor(Color.TRANSPARENT);
        inputBox.setPadding(dp(6), dp(8), dp(8), dp(8));
        inputBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        inputBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                triggerSend();
                return true;
            }
            return false;
        });
        pill.addView(inputBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sendBtn = new TextView(context);
        sendBtn.setText("↑");
        sendBtn.setTextColor(Color.parseColor("#0E0E10"));
        sendBtn.setTextSize(18);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(roundedBg("#A8C7FA", 20, null));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        sendBtn.setOnClickListener(v -> triggerSend());
        pill.addView(sendBtn, sLp);

        wrapper.addView(pill);
        return wrapper;
    }

    private void renderEmptyState() {
        chatContainer.removeAllViews();
        emptyStateView = new LinearLayout(context);
        emptyStateView.setOrientation(LinearLayout.VERTICAL);
        emptyStateView.setPadding(dp(4), dp(24), dp(4), dp(12));

        TextView greet = new TextView(context);
        greet.setText("What should we listen to?");
        greet.setTextColor(Color.parseColor("#E3E3E3"));
        greet.setTextSize(22);
        greet.setTypeface(Typeface.DEFAULT_BOLD);
        emptyStateView.addView(greet);

        TextView hint = new TextView(context);
        hint.setText("Chat with Gemini to build and refine a playable YouTube Music playlist.");
        hint.setTextColor(Color.parseColor("#9AA0A6"));
        hint.setTextSize(14);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(6);
        hLp.bottomMargin = dp(18);
        emptyStateView.addView(hint, hLp);

        if (Settings.ASK_MUSIC_GEMINI_API_KEY.get().trim().isEmpty()) {
            Button setupBtn = new Button(context);
            setupBtn.setText("Set Gemini API Key First 🔑");
            setupBtn.setAllCaps(false);
            setupBtn.setTextColor(Color.parseColor("#0E0E10"));
            setupBtn.setBackground(roundedBg("#A8C7FA", 18, null));
            setupBtn.setOnClickListener(v -> showApiKeyDialog());
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.bottomMargin = dp(16);
            emptyStateView.addView(setupBtn, bLp);
        }

        String[] suggestions = {
                "Create a playlist for night drive",
                "90s Sinhala romantic classics",
                "Chill lo-fi beats for deep focus",
                "High energy workout songs"
        };
        for (String s : suggestions) {
            TextView chip = new TextView(context);
            chip.setText("✦  " + s);
            chip.setTextColor(Color.parseColor("#E3E3E3"));
            chip.setTextSize(14);
            chip.setPadding(dp(16), dp(13), dp(16), dp(13));
            chip.setBackground(roundedBg("#17171B", 16, "#2A2A32"));
            chip.setOnClickListener(v -> sendMessage(s));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(10);
            emptyStateView.addView(chip, cLp);
        }

        chatContainer.addView(emptyStateView);
    }

    private void resetChat() {
        if (isBusy) return;
        chatHistory.clear();
        renderEmptyState();
    }

    private void triggerSend() {
        String text = inputBox.getText().toString().trim();
        if (text.isEmpty() || isBusy) return;
        inputBox.setText("");
        sendMessage(text);
    }

    private void sendMessage(String userMessage) {
        String apiKey = Settings.ASK_MUSIC_GEMINI_API_KEY.get().trim();
        if (apiKey.isEmpty()) {
            Toast.makeText(context, "Please set your Gemini API key first (+)", Toast.LENGTH_LONG).show();
            showApiKeyDialog();
            return;
        }

        if (emptyStateView != null && emptyStateView.getParent() == chatContainer) {
            chatContainer.removeView(emptyStateView);
        }

        addUserBubble(userMessage);
        chatHistory.add(new GeminiPlaylistClient.ChatTurn("user", userMessage));
        showTypingIndicator();
        isBusy = true;

        String model = Settings.ASK_MUSIC_GEMINI_MODEL.get();
        int defaultCount = Settings.ASK_MUSIC_DEFAULT_TRACK_COUNT.get();

        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient(model);
                GeminiPlaylistClient.ChatReply reply = client.chat(apiKey, chatHistory, defaultCount);
                chatHistory.add(new GeminiPlaylistClient.ChatTurn("model", reply.rawModelJson));

                if (reply.playlistPlan != null) {
                    updateTypingText("Matching songs on YouTube Music...");
                    YouTubeMusicResolver.resolveAllTracks(reply.playlistPlan.getTracks());
                }

                mainHandler.post(() -> {
                    if (!dialog.isShowing()) return;
                    removeTypingIndicator();
                    addGeminiReply(reply);
                    isBusy = false;
                });
            } catch (Exception ex) {
                Logger.printException(() -> "Ask Music chat error", ex);
                mainHandler.post(() -> {
                    if (!dialog.isShowing()) return;
                    removeTypingIndicator();
                    addErrorBubble(ex.getMessage() == null ? "Failed to reach Gemini." : ex.getMessage());
                    isBusy = false;
                });
            }
        });
    }

    private void addUserBubble(String text) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView bubble = new TextView(context);
        bubble.setText(text);
        bubble.setTextColor(Color.parseColor("#E3E3E3"));
        bubble.setTextSize(15);
        bubble.setPadding(dp(16), dp(11), dp(16), dp(11));
        bubble.setBackground(roundedBg("#24262B", 20, null));
        bubble.setMaxWidth(dp(290));

        row.addView(bubble);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(12);
        chatContainer.addView(row, lp);
        scrollToBottom();
    }

    private void addGeminiReply(GeminiPlaylistClient.ChatReply reply) {
        TextView msg = new TextView(context);
        msg.setText(reply.assistantMessage);
        msg.setTextColor(Color.parseColor("#E3E3E3"));
        msg.setTextSize(15);
        msg.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.bottomMargin = dp(12);
        chatContainer.addView(msg, mLp);

        if (reply.playlistPlan != null) {
            chatContainer.addView(buildYouTubeMusicCard(reply.playlistPlan));
        }
        scrollToBottom();
    }

    private View buildYouTubeMusicCard(PlaylistPlan plan) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg("#18181D", 18, "#2C2C35"));
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(18);
        card.setLayoutParams(cardLp);

        // Top Strip: ▶ YouTube Music
        LinearLayout brandRow = new LinearLayout(context);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(context);
        badge.setText("▶");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(10);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedBg("#FF0033", 10, null));
        brandRow.addView(badge, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView brandName = new TextView(context);
        brandName.setText("YouTube Music");
        brandName.setTextColor(Color.parseColor("#E3E3E3"));
        brandName.setTextSize(13);
        brandName.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams bnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bnLp.leftMargin = dp(8);
        brandRow.addView(brandName, bnLp);
        card.addView(brandRow);

        // Divider
        View div = new View(context);
        div.setBackgroundColor(Color.parseColor("#2A2A32"));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dLp.topMargin = dp(10);
        dLp.bottomMargin = dp(12);
        card.addView(div, dLp);

        // Playlist Cover + Title Row (Screenshot 3 style)
        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView mainCover = new ImageView(context);
        mainCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mainCover.setBackground(roundedBg("#272730", 12, null));
        mainCover.setClipToOutline(true);
        String firstVid = findFirstVideoId(plan.getTracks());
        YouTubeMusicResolver.loadThumbnail(firstVid, bmp -> {
            if (bmp != null) mainCover.setImageBitmap(bmp);
        });
        headerRow.addView(mainCover, new LinearLayout.LayoutParams(dp(72), dp(72)));

        LinearLayout metaCol = new LinearLayout(context);
        metaCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mcLp.leftMargin = dp(14);

        TextView pTitle = new TextView(context);
        pTitle.setText(plan.getTitle());
        pTitle.setTextColor(Color.WHITE);
        pTitle.setTextSize(17);
        pTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pTitle.setMaxLines(2);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(pTitle);

        TextView pMeta = new TextView(context);
        pMeta.setText("Playlist • " + plan.getTracks().size() + " songs");
        pMeta.setTextColor(Color.parseColor("#9AA0A6"));
        pMeta.setTextSize(13);
        LinearLayout.LayoutParams pmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmLp.topMargin = dp(4);
        metaCol.addView(pMeta, pmLp);

        headerRow.addView(metaCol, mcLp);
        card.addView(headerRow);

        if (!plan.getDescription().isEmpty()) {
            TextView desc = new TextView(context);
            desc.setText(plan.getDescription());
            desc.setTextColor(Color.parseColor("#BDC1C6"));
            desc.setTextSize(13);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descLp.topMargin = dp(12);
            card.addView(desc, descLp);
        }

        // Track Rows Container (initially shows 5, expandable to all!)
        LinearLayout tracksContainer = new LinearLayout(context);
        tracksContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.topMargin = dp(12);
        card.addView(tracksContainer, tcLp);

        renderTrackRows(tracksContainer, plan.getTracks(), false);

        if (plan.getTracks().size() > 5) {
            TextView showAllBtn = new TextView(context);
            showAllBtn.setText("Show all " + plan.getTracks().size() + " songs ▾");
            showAllBtn.setTextColor(Color.parseColor("#A8C7FA"));
            showAllBtn.setTextSize(13);
            showAllBtn.setGravity(Gravity.CENTER);
            showAllBtn.setPadding(0, dp(8), 0, dp(6));
            final boolean[] expanded = {false};
            showAllBtn.setOnClickListener(v -> {
                expanded[0] = !expanded[0];
                renderTrackRows(tracksContainer, plan.getTracks(), expanded[0]);
                showAllBtn.setText(expanded[0]
                        ? "Show less ▴"
                        : "Show all " + plan.getTracks().size() + " songs ▾");
            });
            card.addView(showAllBtn);
        }

        // Bottom Action Buttons: ▶ Play in YouTube Music + Save
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(10);

        Button playBtn = new Button(context);
        playBtn.setText("▶  Play Playlist");
        playBtn.setAllCaps(false);
        playBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playBtn.setTextColor(Color.parseColor("#0E0E10"));
        playBtn.setBackground(roundedBg("#FFFFFF", 20, null));
        playBtn.setOnClickListener(v -> {
            Toast.makeText(context, "Loading playlist in YouTube Music...", Toast.LENGTH_SHORT).show();
            executor.execute(() -> {
                YouTubeMusicResolver.playPlaylistInApp(context, plan);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                });
            });
        });

        Button saveBtn = new Button(context);
        saveBtn.setText("Save");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setBackground(roundedBg("#272730", 20, "#3F3F4B"));
        saveBtn.setOnClickListener(v -> savePlaylistDual(plan));

        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(42), 2f);
        pLp.rightMargin = dp(8);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        actions.addView(playBtn, pLp);
        actions.addView(saveBtn, sLp);
        card.addView(actions, aLp);

        return card;
    }

    private void renderTrackRows(LinearLayout container, List<PlaylistPlan.TrackSuggestion> tracks, boolean showAll) {
        container.removeAllViews();
        int limit = showAll ? tracks.size() : Math.min(5, tracks.size());
        for (int i = 0; i < limit; i++) {
            PlaylistPlan.TrackSuggestion track = tracks.get(i);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(7), dp(4), dp(7));
            row.setOnClickListener(v -> {
                Toast.makeText(context, "Playing " + track.getTitle(), Toast.LENGTH_SHORT).show();
                executor.execute(() -> YouTubeMusicResolver.playSingleTrackInApp(context, track));
            });

            ImageView thumb = new ImageView(context);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(roundedBg("#272730", 8, null));
            thumb.setClipToOutline(true);
            YouTubeMusicResolver.loadThumbnail(track.getResolvedVideoId(), bmp -> {
                if (bmp != null) thumb.setImageBitmap(bmp);
            });
            row.addView(thumb, new LinearLayout.LayoutParams(dp(44), dp(44)));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tLp.leftMargin = dp(12);

            TextView tTitle = new TextView(context);
            tTitle.setText(track.getTitle());
            tTitle.setTextColor(Color.WHITE);
            tTitle.setTextSize(14);
            tTitle.setMaxLines(1);
            tTitle.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tTitle);

            TextView tArtist = new TextView(context);
            tArtist.setText("Song • " + track.getArtist());
            tArtist.setTextColor(Color.parseColor("#9AA0A6"));
            tArtist.setTextSize(12);
            tArtist.setMaxLines(1);
            tArtist.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tArtist);

            row.addView(textCol, tLp);

            TextView playIcon = new TextView(context);
            playIcon.setText("▶");
            playIcon.setTextColor(Color.parseColor("#9AA0A6"));
            playIcon.setTextSize(12);
            playIcon.setPadding(dp(8), dp(4), dp(4), dp(4));
            row.addView(playIcon);

            container.addView(row);
        }
    }

    private void savePlaylistDual(PlaylistPlan plan) {
        executor.execute(() -> {
            try {
                LocalPlaylistAdapter local = new LocalPlaylistAdapter(context.getFilesDir());
                local.savePlaylist(plan);
                String m3u = local.exportAsM3U(plan);

                String oauth = Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get().trim();
                String ytMsg = "";
                if (!oauth.isEmpty()) {
                    YouTubeDataApiAdapter yt = new YouTubeDataApiAdapter(
                            Settings.ASK_MUSIC_YT_API_KEY.get(),
                            oauth,
                            Settings.ASK_MUSIC_YT_PRIVACY.get()
                    );
                    String ytId = yt.savePlaylist(plan);
                    ytMsg = " & synced to YouTube (" + ytId + ")";
                }

                final String msg = "Saved locally + M3U copied" + ytMsg + "!";
                mainHandler.post(() -> {
                    ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Ask Music M3U", m3u));
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
                });
            } catch (Exception ex) {
                mainHandler.post(() -> Toast.makeText(context, "Save failed: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showApiKeyDialog() {
        Dialog keyDialog = new Dialog(context);
        keyDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(roundedBg("#18181D", 16, "#2C2C35"));

        TextView title = new TextView(context);
        title.setText("Ask Music Setup");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        EditText keyInput = new EditText(context);
        keyInput.setHint("Paste Gemini API Key (Google AI Studio)");
        keyInput.setHintTextColor(Color.parseColor("#71717A"));
        keyInput.setText(Settings.ASK_MUSIC_GEMINI_API_KEY.get());
        keyInput.setTextColor(Color.WHITE);
        keyInput.setSingleLine(true);
        keyInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        keyInput.setBackground(roundedBg("#0E0E10", 10, "#3F3F46"));
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.topMargin = dp(12);
        box.addView(keyInput, kLp);

        Button saveBtn = new Button(context);
        saveBtn.setText("Save Key");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.parseColor("#0E0E10"));
        saveBtn.setBackground(roundedBg("#A8C7FA", 12, null));
        saveBtn.setOnClickListener(v -> {
            Settings.ASK_MUSIC_GEMINI_API_KEY.save(keyInput.getText().toString().trim());
            Toast.makeText(context, "Gemini API key saved!", Toast.LENGTH_SHORT).show();
            keyDialog.dismiss();
            if (chatHistory.isEmpty()) renderEmptyState();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);
        box.addView(saveBtn, bLp);

        keyDialog.setContentView(box);
        if (keyDialog.getWindow() != null) {
            keyDialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        keyDialog.show();
    }

    private void showTypingIndicator() {
        typingRow = new LinearLayout(context);
        typingRow.setOrientation(LinearLayout.HORIZONTAL);
        typingRow.setGravity(Gravity.CENTER_VERTICAL);
        typingRow.setPadding(dp(4), dp(8), dp(4), dp(12));

        ProgressBar pb = new ProgressBar(context);
        typingRow.addView(pb, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView tv = new TextView(context);
        tv.setText("Thinking with Gemini...");
        tv.setTextColor(Color.parseColor("#A8C7FA"));
        tv.setTextSize(14);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(10);
        typingRow.addView(tv, tLp);

        chatContainer.addView(typingRow);
        scrollToBottom();
    }

    private void updateTypingText(String text) {
        mainHandler.post(() -> {
            if (typingRow != null && typingRow.getChildCount() > 1 && typingRow.getChildAt(1) instanceof TextView tv) {
                tv.setText(text);
            }
        });
    }

    private void removeTypingIndicator() {
        if (typingRow != null && typingRow.getParent() == chatContainer) {
            chatContainer.removeView(typingRow);
        }
        typingRow = null;
    }

    private void addErrorBubble(String error) {
        TextView tv = new TextView(context);
        tv.setText("⚠️ " + error);
        tv.setTextColor(Color.parseColor("#FCA5A5"));
        tv.setTextSize(13);
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(roundedBg("#2A1215", 12, "#7F1D1D"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        chatContainer.addView(tv, lp);
        scrollToBottom();
    }

    private void scrollToBottom() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private static String findFirstVideoId(List<PlaylistPlan.TrackSuggestion> tracks) {
        for (PlaylistPlan.TrackSuggestion t : tracks) {
            if (t.getResolvedVideoId() != null && !t.getResolvedVideoId().isEmpty()) {
                return t.getResolvedVideoId();
            }
        }
        return null;
    }

    private TextView makeIconPill(String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#E4E4E7"));
        tv.setTextSize(12);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        tv.setBackground(roundedBg("#1E1F23", 14, "#303138"));
        return tv;
    }

    private GradientDrawable roundedBg(String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        try {
            gd.setColor(Color.parseColor(fillHex));
        } catch (Exception e) {
            gd.setColor(Color.parseColor("#18181D"));
        }
        gd.setCornerRadius(dp(radiusDp));
        if (strokeHex != null) {
            gd.setStroke(dp(1), Color.parseColor(strokeHex));
        }
        return gd;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
