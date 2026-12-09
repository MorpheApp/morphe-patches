package app.morphe.extension.music.patches.askmusic;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class AskMusicStudioDialog {

    private final Context context;
    private final String initialSeed;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AskMusicMemoryManager memoryManager;

    private final List<GeminiPlaylistClient.ChatTurn> chatHistory = new ArrayList<>();
    private final List<AskMusicMemoryManager.SavedTurn> persistedTurns = new ArrayList<>();
    private String currentSessionId;
    private String currentSessionTitle = "Ask Music Chat";

    private Dialog dialog;
    private AskMusicGlowViews.AuraGlowBackgroundDrawable auraBg;
    private AskMusicGlowViews.GlowingPillDrawable inputGlowBg;
    private ScrollView chatScroll;
    private LinearLayout chatContainer;
    private LinearLayout emptyStateView;
    private LinearLayout pendingImageBar;
    private ImageView pendingImageThumb;
    private TextView modelBadge;
    private EditText inputBox;
    private LinearLayout typingRow;
    private TextView typingLabel;
    private boolean isBusy = false;

    @Nullable private Bitmap pendingImageBitmap;
    @Nullable private String pendingImageBase64;

    public AskMusicStudioDialog(Context context, String seedTrack) {
        this.context = context;
        this.initialSeed = seedTrack == null ? "" : seedTrack.trim();
        this.memoryManager = new AskMusicMemoryManager(context.getFilesDir());
        this.currentSessionId = memoryManager.createNewSessionId();
    }

    public void show() {
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout outerRoot = new LinearLayout(context);
        outerRoot.setOrientation(LinearLayout.VERTICAL);
        outerRoot.setBackgroundColor(Color.parseColor("#66000000"));

        View topSpacer = new View(context);
        topSpacer.setOnClickListener(v -> dialog.dismiss());
        outerRoot.addView(topSpacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        auraBg = new AskMusicGlowViews.AuraGlowBackgroundDrawable(context, 22);
        shell.setBackground(auraBg);

        shell.addView(buildTopBar());

        chatScroll = new ScrollView(context);
        chatScroll.setFillViewport(true);
        chatContainer = new LinearLayout(context);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        chatContainer.setPadding(pad, dp(8), pad, dp(16));
        chatScroll.addView(chatContainer);

        shell.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        shell.addView(buildBottomInputBar());

        outerRoot.addView(shell, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        outerRoot.setOnApplyWindowInsetsListener((v, insets) -> {
            int topInset;
            int bottomInset;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                topInset = sys.top;
                bottomInset = Math.max(ime.bottom, sys.bottom);
            } else {
                topInset = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(0, topInset, 0, bottomInset);
            scrollToBottom();
            return insets;
        });

        dialog.setContentView(outerRoot);
        dialog.setOnDismissListener(d -> {
            if (auraBg != null) auraBg.stop();
            if (inputGlowBg != null) inputGlowBg.stop();
            executor.shutdownNow();
        });

        if (dialog.getWindow() != null) {
            Window window = dialog.getWindow();
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
            }
        }

        List<AskMusicMemoryManager.ChatSessionRecord> sessions = memoryManager.listSessions();
        if (initialSeed.isEmpty() && !sessions.isEmpty()) {
            restoreSession(sessions.get(0));
        } else {
            renderEmptyState();
        }

        dialog.show();
        outerRoot.requestApplyInsets();

        if (!initialSeed.isEmpty()) {
            sendMessage("Create a 15-song playlist inspired by " + initialSeed, null, null);
        }
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(12), dp(12), dp(10));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setOnClickListener(v -> showModelAndApiDialog());

        TextView title = new TextView(context);
        title.setText("✦ Ask Music");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        modelBadge = new TextView(context);
        modelBadge.setText(Settings.ASK_MUSIC_GEMINI_MODEL.get() + " ▾");
        modelBadge.setTextColor(Color.parseColor("#D8B4FE"));
        modelBadge.setTextSize(11);
        titleCol.addView(modelBadge);

        bar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView memBtn = makeIconPill("🧠");
        memBtn.setOnClickListener(v -> showMemoryHistoryDialog(0));
        bar.addView(memBtn);

        TextView newChatBtn = makeIconPill("New");
        newChatBtn.setOnClickListener(v -> startNewChat());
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
        wrapper.setPadding(dp(12), dp(4), dp(12), dp(12));

        pendingImageBar = new LinearLayout(context);
        pendingImageBar.setOrientation(LinearLayout.HORIZONTAL);
        pendingImageBar.setGravity(Gravity.CENTER_VERTICAL);
        pendingImageBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        pendingImageBar.setBackground(roundedBg("#261B36", 14, "#6D28D9"));
        pendingImageBar.setVisibility(View.GONE);

        pendingImageThumb = new ImageView(context);
        pendingImageThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pendingImageThumb.setBackground(roundedBg("#18181D", 8, null));
        pendingImageThumb.setClipToOutline(true);
        pendingImageBar.addView(pendingImageThumb, new LinearLayout.LayoutParams(dp(42), dp(42)));

        TextView imgLabel = new TextView(context);
        imgLabel.setText("Image attached for Gemini");
        imgLabel.setTextColor(Color.parseColor("#F5D0FE"));
        imgLabel.setTextSize(12);
        LinearLayout.LayoutParams ilLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilLp.leftMargin = dp(10);
        pendingImageBar.addView(imgLabel, ilLp);

        TextView removeImg = new TextView(context);
        removeImg.setText("✕");
        removeImg.setTextColor(Color.WHITE);
        removeImg.setTextSize(14);
        removeImg.setPadding(dp(8), dp(4), dp(4), dp(4));
        removeImg.setOnClickListener(v -> clearPendingImage());
        pendingImageBar.addView(removeImg);

        LinearLayout.LayoutParams pibLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pibLp.bottomMargin = dp(8);
        wrapper.addView(pendingImageBar, pibLp);

        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), dp(6), dp(8), dp(6));
        inputGlowBg = new AskMusicGlowViews.GlowingPillDrawable(context, 28);
        pill.setBackground(inputGlowBg);

        TextView keyBtn = new TextView(context);
        keyBtn.setText("+");
        keyBtn.setTextColor(Color.parseColor("#E9D5FF"));
        keyBtn.setTextSize(21);
        keyBtn.setGravity(Gravity.CENTER);
        keyBtn.setPadding(dp(9), dp(2), dp(7), dp(4));
        keyBtn.setOnClickListener(v -> showModelAndApiDialog());
        pill.addView(keyBtn);

        TextView photoBtn = new TextView(context);
        photoBtn.setText("📷");
        photoBtn.setTextSize(17);
        photoBtn.setGravity(Gravity.CENTER);
        photoBtn.setPadding(dp(6), dp(4), dp(8), dp(4));
        photoBtn.setOnClickListener(v -> pickImage());
        pill.addView(photoBtn);

        inputBox = new EditText(context);
        inputBox.setHint("Ask Gemini");
        inputBox.setHintTextColor(Color.parseColor("#A193B8"));
        inputBox.setTextColor(Color.WHITE);
        inputBox.setTextSize(15);
        inputBox.setMaxLines(4);
        inputBox.setBackgroundColor(Color.TRANSPARENT);
        inputBox.setPadding(dp(4), dp(8), dp(8), dp(8));
        inputBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputBox.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        inputBox.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) scrollToBottom();
        });
        inputBox.setOnClickListener(v -> scrollToBottom());
        inputBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                triggerSend();
                return true;
            }
            return false;
        });
        pill.addView(inputBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sendBtn = new TextView(context);
        sendBtn.setText("↑");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(18);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setGravity(Gravity.CENTER);
        GradientDrawable sendGrad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        sendGrad.setCornerRadius(dp(20));
        sendBtn.setBackground(sendGrad);
        sendBtn.setOnClickListener(v -> triggerSend());
        pill.addView(sendBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        wrapper.addView(pill);
        return wrapper;
    }

    private void pickImage() {
        if (isBusy) return;
        ImagePickerFragment.launch(context, (bmp, base64) -> {
            if (!dialog.isShowing()) return;
            if (bmp != null && base64 != null) {
                pendingImageBitmap = bmp;
                pendingImageBase64 = base64;
                pendingImageThumb.setImageBitmap(bmp);
                pendingImageBar.setVisibility(View.VISIBLE);
            } else {
                Toast.makeText(context, "No image selected", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void clearPendingImage() {
        pendingImageBitmap = null;
        pendingImageBase64 = null;
        if (pendingImageBar != null) {
            pendingImageBar.setVisibility(View.GONE);
        }
    }

    private void renderEmptyState() {
        chatContainer.removeAllViews();
        emptyStateView = new LinearLayout(context);
        emptyStateView.setOrientation(LinearLayout.VERTICAL);
        emptyStateView.setPadding(dp(4), dp(22), dp(4), dp(12));

        TextView greet = new TextView(context);
        greet.setText("What should we listen to?");
        greet.setTextColor(Color.WHITE);
        greet.setTextSize(22);
        greet.setTypeface(Typeface.DEFAULT_BOLD);
        emptyStateView.addView(greet);

        int memCount = memoryManager.getMemories().size();
        TextView hint = new TextView(context);
        hint.setText(memCount > 0
                ? "Using " + memCount + " saved personal memories. Chat or upload a photo to create a playlist."
                : "Chat with Gemini or upload a photo to build a playable YouTube Music playlist.");
        hint.setTextColor(Color.parseColor("#C4B5FD"));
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
            setupBtn.setTextColor(Color.WHITE);
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
            g.setCornerRadius(dp(18));
            setupBtn.setBackground(g);
            setupBtn.setOnClickListener(v -> showModelAndApiDialog());
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.bottomMargin = dp(16);
            emptyStateView.addView(setupBtn, bLp);
        }

        String[] suggestions = {
                "Create a playlist for night drive",
                "Latest trending Sinhala hits",
                "Remember I prefer acoustic & lo-fi vibes",
                "High energy workout songs"
        };
        for (String s : suggestions) {
            TextView chip = new TextView(context);
            chip.setText("✦  " + s);
            chip.setTextColor(Color.parseColor("#F5F3FF"));
            chip.setTextSize(14);
            chip.setPadding(dp(16), dp(13), dp(16), dp(13));
            chip.setBackground(roundedBg("#181523", 16, "#4C1D95"));
            chip.setOnClickListener(v -> sendMessage(s, null, null));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(10);
            emptyStateView.addView(chip, cLp);
        }

        chatContainer.addView(emptyStateView);
    }

    private void startNewChat() {
        if (isBusy) return;
        chatHistory.clear();
        persistedTurns.clear();
        currentSessionId = memoryManager.createNewSessionId();
        currentSessionTitle = "Ask Music Chat";
        clearPendingImage();
        renderEmptyState();
    }

    private void restoreSession(AskMusicMemoryManager.ChatSessionRecord session) {
        chatHistory.clear();
        persistedTurns.clear();
        chatContainer.removeAllViews();
        currentSessionId = session.id;
        currentSessionTitle = session.title;

        for (AskMusicMemoryManager.SavedTurn st : session.turns) {
            persistedTurns.add(st);
            if ("user".equals(st.role)) {
                chatHistory.add(new GeminiPlaylistClient.ChatTurn("user", st.displayText));
                addUserBubble(st.displayText, null);
            } else {
                String raw = st.modelRawJson.isEmpty() ? st.displayText : st.modelRawJson;
                chatHistory.add(new GeminiPlaylistClient.ChatTurn("model", raw));
                addGeminiReply(new GeminiPlaylistClient.ChatReply(st.displayText, st.plan, raw, ""));
            }
        }
        scrollToBottom();
    }

    private void triggerSend() {
        if (isBusy) return;
        String text = inputBox.getText().toString().trim();
        Bitmap bmp = pendingImageBitmap;
        String b64 = pendingImageBase64;
        if (text.isEmpty() && b64 == null) return;
        if (text.isEmpty()) {
            text = "Analyze this image and create a matching YouTube Music playlist.";
        }
        inputBox.setText("");
        clearPendingImage();
        sendMessage(text, bmp, b64);
    }

    private void sendMessage(String userMessage, @Nullable Bitmap previewBmp, @Nullable String imageBase64) {
        String apiKey = Settings.ASK_MUSIC_GEMINI_API_KEY.get().trim();
        if (apiKey.isEmpty()) {
            Toast.makeText(context, "Please set your Gemini API key first (+)", Toast.LENGTH_LONG).show();
            showModelAndApiDialog();
            return;
        }

        if (emptyStateView != null && emptyStateView.getParent() == chatContainer) {
            chatContainer.removeView(emptyStateView);
        }

        if (persistedTurns.isEmpty()) {
            currentSessionTitle = userMessage.length() > 36
                    ? userMessage.substring(0, 36) + "…"
                    : userMessage;
        }

        addUserBubble(userMessage, previewBmp);
        chatHistory.add(new GeminiPlaylistClient.ChatTurn("user", userMessage, imageBase64));
        persistedTurns.add(new AskMusicMemoryManager.SavedTurn("user", userMessage, "", null));
        showTypingIndicator();
        isBusy = true;

        String model = Settings.ASK_MUSIC_GEMINI_MODEL.get();
        int defaultCount = Settings.ASK_MUSIC_DEFAULT_TRACK_COUNT.get();
        String memoryBlock = memoryManager.buildMemoryPromptBlock();

        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient(model);
                GeminiPlaylistClient.ChatReply reply = client.chat(apiKey, chatHistory, defaultCount, memoryBlock);
                chatHistory.add(new GeminiPlaylistClient.ChatTurn("model", reply.rawModelJson));

                if (!reply.memoryToSave.isEmpty()) {
                    memoryManager.addMemory(reply.memoryToSave);
                }

                if (reply.playlistPlan != null) {
                    updateTypingText("Matching songs on YouTube Music...");
                    YouTubeMusicResolver.resolveAllTracks(reply.playlistPlan.getTracks());
                }

                persistedTurns.add(new AskMusicMemoryManager.SavedTurn(
                        "model", reply.assistantMessage, reply.rawModelJson, reply.playlistPlan));
                memoryManager.saveSession(currentSessionId, currentSessionTitle, persistedTurns);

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

    private void addUserBubble(String text, @Nullable Bitmap previewBmp) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.END);

        if (previewBmp != null) {
            ImageView img = new ImageView(context);
            img.setImageBitmap(previewBmp);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(roundedBg("#261B36", 14, "#7C3AED"));
            img.setClipToOutline(true);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(160), dp(120));
            iLp.bottomMargin = dp(6);
            row.addView(img, iLp);
        }

        TextView bubble = new TextView(context);
        bubble.setText(text);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(15);
        bubble.setPadding(dp(16), dp(11), dp(16), dp(11));
        bubble.setBackground(roundedBg("#2A1F3D", 20, "#5B21B6"));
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
        msg.setTextColor(Color.parseColor("#F5F3FF"));
        msg.setTextSize(15);
        msg.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.bottomMargin = dp(8);
        chatContainer.addView(msg, mLp);

        if (!reply.memoryToSave.isEmpty()) {
            TextView memPill = new TextView(context);
            memPill.setText("🧠 Remembered: " + reply.memoryToSave);
            memPill.setTextColor(Color.parseColor("#F5D0FE"));
            memPill.setTextSize(11);
            memPill.setPadding(dp(10), dp(5), dp(10), dp(5));
            memPill.setBackground(roundedBg("#231636", 10, "#7C3AED"));
            memPill.setOnClickListener(v -> showMemoryHistoryDialog(0));
            LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpLp.bottomMargin = dp(10);
            chatContainer.addView(memPill, mpLp);
        }

        if (reply.playlistPlan != null) {
            chatContainer.addView(buildYouTubeMusicCard(reply.playlistPlan));
        }
        scrollToBottom();
    }

    private View buildYouTubeMusicCard(PlaylistPlan plan) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg("#161221", 18, "#4C1D95"));
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(18);
        card.setLayoutParams(cardLp);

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
        brandName.setTextColor(Color.WHITE);
        brandName.setTextSize(13);
        brandName.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams bnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bnLp.leftMargin = dp(8);
        brandRow.addView(brandName, bnLp);
        card.addView(brandRow);

        View div = new View(context);
        div.setBackgroundColor(Color.parseColor("#33224A"));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dLp.topMargin = dp(10);
        dLp.bottomMargin = dp(12);
        card.addView(div, dLp);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView mainCover = new ImageView(context);
        mainCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mainCover.setBackground(roundedBg("#271F3A", 12, null));
        mainCover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(findFirstVideoId(plan.getTracks()), bmp -> {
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
        pMeta.setTextColor(Color.parseColor("#D8B4FE"));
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
            desc.setTextColor(Color.parseColor("#E9D5FF"));
            desc.setTextSize(13);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descLp.topMargin = dp(12);
            card.addView(desc, descLp);
        }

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
            showAllBtn.setTextColor(Color.parseColor("#F472B6"));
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

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(10);

        Button playBtn = new Button(context);
        playBtn.setText("▶  Play Playlist");
        playBtn.setAllCaps(false);
        playBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playBtn.setTextColor(Color.WHITE);
        GradientDrawable playGrad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        playGrad.setCornerRadius(dp(20));
        playBtn.setBackground(playGrad);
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
        saveBtn.setBackground(roundedBg("#261D38", 20, "#6D28D9"));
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
            thumb.setBackground(roundedBg("#271F3A", 8, null));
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
            tArtist.setTextColor(Color.parseColor("#C4B5FD"));
            tArtist.setTextSize(12);
            tArtist.setMaxLines(1);
            tArtist.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tArtist);

            row.addView(textCol, tLp);

            TextView playIcon = new TextView(context);
            playIcon.setText("▶");
            playIcon.setTextColor(Color.parseColor("#F472B6"));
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

    private void showMemoryHistoryDialog(int initialTab) {
        Dialog sheet = new Dialog(context);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackground(roundedBg("#141020", 18, "#7C3AED"));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdr = new TextView(context);
        hdr.setText("Memory & History");
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(18);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView xBtn = makeIconPill("✕");
        xBtn.setOnClickListener(v -> sheet.dismiss());
        top.addView(xBtn);
        root.addView(top);

        LinearLayout tabs = new LinearLayout(context);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabRowLp.topMargin = dp(12);
        tabRowLp.bottomMargin = dp(12);

        TextView tabMem = makeTabButton("🧠 Memory");
        TextView tabChats = makeTabButton("📜 Chats");
        TextView tabSaved = makeTabButton("💾 Playlists");
        tabs.addView(tabMem, weightLp(1f, 0, 4));
        tabs.addView(tabChats, weightLp(1f, 2, 2));
        tabs.addView(tabSaved, weightLp(1f, 4, 0));
        root.addView(tabs, tabRowLp);

        ScrollView scroll = new ScrollView(context);
        LinearLayout contentBox = new LinearLayout(context);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentBox);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));

        Runnable[] renderers = new Runnable[3];
        final int[] activeTab = {initialTab};
        Runnable refreshTabs = () -> {
            styleTab(tabMem, activeTab[0] == 0);
            styleTab(tabChats, activeTab[0] == 1);
            styleTab(tabSaved, activeTab[0] == 2);
            renderers[activeTab[0]].run();
        };

        renderers[0] = () -> {
            contentBox.removeAllViews();

            LinearLayout addRow = new LinearLayout(context);
            addRow.setOrientation(LinearLayout.HORIZONTAL);
            addRow.setGravity(Gravity.CENTER_VERTICAL);
            EditText addInput = new EditText(context);
            addInput.setHint("Tell Ask Music what to remember...");
            addInput.setHintTextColor(Color.parseColor("#8B7AA8"));
            addInput.setTextColor(Color.WHITE);
            addInput.setTextSize(13);
            addInput.setPadding(dp(12), dp(9), dp(12), dp(9));
            addInput.setBackground(roundedBg("#0E0B14", 10, "#4C1D95"));
            addRow.addView(addInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button addBtn = new Button(context);
            addBtn.setText("Add");
            addBtn.setAllCaps(false);
            addBtn.setTextColor(Color.WHITE);
            addBtn.setBackground(roundedBg("#9333EA", 10, null));
            addBtn.setOnClickListener(v -> {
                String txt = addInput.getText().toString().trim();
                if (!txt.isEmpty()) {
                    memoryManager.addMemory(txt);
                    addInput.setText("");
                    renderers[0].run();
                }
            });
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            abLp.leftMargin = dp(8);
            addRow.addView(addBtn, abLp);
            contentBox.addView(addRow);

            List<String> memories = memoryManager.getMemories();
            if (memories.isEmpty()) {
                contentBox.addView(makeEmptyHint("No personal memories saved yet. Tell Gemini what you like or add one above!"));
            } else {
                for (int i = memories.size() - 1; i >= 0; i--) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(12), dp(10), dp(10), dp(10));
                    row.setBackground(roundedBg("#1D162B", 12, "#4C1D95"));

                    TextView tv = new TextView(context);
                    tv.setText("• " + memories.get(i));
                    tv.setTextColor(Color.parseColor("#F5F3FF"));
                    tv.setTextSize(13);
                    row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView del = makeIconPill("✕");
                    del.setOnClickListener(v -> {
                        memoryManager.removeMemory(idx);
                        renderers[0].run();
                    });
                    row.addView(del);

                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.topMargin = dp(8);
                    contentBox.addView(row, rLp);
                }

                Button clearBtn = new Button(context);
                clearBtn.setText("Clear All Memories");
                clearBtn.setAllCaps(false);
                clearBtn.setTextColor(Color.parseColor("#FCA5A5"));
                clearBtn.setBackground(roundedBg("#2A1215", 12, "#7F1D1D"));
                clearBtn.setOnClickListener(v -> {
                    memoryManager.clearAllMemories();
                    Toast.makeText(context, "All memories cleared", Toast.LENGTH_SHORT).show();
                    renderers[0].run();
                });
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.topMargin = dp(14);
                contentBox.addView(clearBtn, cLp);
            }
        };

        renderers[1] = () -> {
            contentBox.removeAllViews();
            List<AskMusicMemoryManager.ChatSessionRecord> sessions = memoryManager.listSessions();
            if (sessions.isEmpty()) {
                contentBox.addView(makeEmptyHint("No chat history yet."));
            } else {
                SimpleDateFormat df = new SimpleDateFormat("MMM dd, HH:mm", Locale.US);
                for (AskMusicMemoryManager.ChatSessionRecord s : sessions) {
                    LinearLayout card = new LinearLayout(context);
                    card.setOrientation(LinearLayout.HORIZONTAL);
                    card.setGravity(Gravity.CENTER_VERTICAL);
                    card.setPadding(dp(12), dp(10), dp(10), dp(10));
                    card.setBackground(roundedBg("#1D162B", 12,
                            s.id.equals(currentSessionId) ? "#EC4899" : "#4C1D95"));

                    LinearLayout info = new LinearLayout(context);
                    info.setOrientation(LinearLayout.VERTICAL);
                    info.setOnClickListener(v -> {
                        restoreSession(s);
                        sheet.dismiss();
                    });
                    TextView st = new TextView(context);
                    st.setText(s.title);
                    st.setTextColor(Color.WHITE);
                    st.setTextSize(14);
                    st.setTypeface(Typeface.DEFAULT_BOLD);
                    info.addView(st);

                    TextView sm = new TextView(context);
                    sm.setText(s.turns.size() + " messages • " + df.format(new Date(s.updatedAt)));
                    sm.setTextColor(Color.parseColor("#C4B5FD"));
                    sm.setTextSize(11);
                    info.addView(sm);

                    card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView del = makeIconPill("✕");
                    del.setOnClickListener(v -> {
                        memoryManager.deleteSession(s.id);
                        if (s.id.equals(currentSessionId)) {
                            startNewChat();
                        }
                        renderers[1].run();
                    });
                    card.addView(del);

                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cLp.topMargin = dp(8);
                    contentBox.addView(card, cLp);
                }

                Button clearChats = new Button(context);
                clearChats.setText("Clear All Chat History");
                clearChats.setAllCaps(false);
                clearChats.setTextColor(Color.parseColor("#FCA5A5"));
                clearChats.setBackground(roundedBg("#2A1215", 12, "#7F1D1D"));
                clearChats.setOnClickListener(v -> {
                    memoryManager.clearAllSessions();
                    startNewChat();
                    renderers[1].run();
                });
                LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ccLp.topMargin = dp(14);
                contentBox.addView(clearChats, ccLp);
            }
        };

        renderers[2] = () -> {
            contentBox.removeAllViews();
            try {
                LocalPlaylistAdapter adapter = new LocalPlaylistAdapter(context.getFilesDir());
                List<PlaylistPlan> playlists = adapter.loadAllPlaylists();
                if (playlists.isEmpty()) {
                    contentBox.addView(makeEmptyHint("No saved playlists yet."));
                } else {
                    for (int i = playlists.size() - 1; i >= 0; i--) {
                        PlaylistPlan p = playlists.get(i);
                        LinearLayout card = new LinearLayout(context);
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setPadding(dp(12), dp(10), dp(12), dp(10));
                        card.setBackground(roundedBg("#1D162B", 12, "#6D28D9"));

                        TextView pt = new TextView(context);
                        pt.setText(p.getTitle() + " (" + p.getTracks().size() + " tracks)");
                        pt.setTextColor(Color.WHITE);
                        pt.setTextSize(14);
                        pt.setTypeface(Typeface.DEFAULT_BOLD);
                        card.addView(pt);

                        LinearLayout row = new LinearLayout(context);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        Button playB = new Button(context);
                        playB.setText("▶ Play");
                        playB.setAllCaps(false);
                        playB.setTextColor(Color.WHITE);
                        playB.setBackground(roundedBg("#9333EA", 8, null));
                        playB.setOnClickListener(v -> {
                            executor.execute(() -> YouTubeMusicResolver.playPlaylistInApp(context, p));
                            sheet.dismiss();
                            dialog.dismiss();
                        });

                        Button copyB = new Button(context);
                        copyB.setText("Copy M3U");
                        copyB.setAllCaps(false);
                        copyB.setTextColor(Color.WHITE);
                        copyB.setBackground(roundedBg("#065F46", 8, null));
                        copyB.setOnClickListener(v -> {
                            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("Ask Music M3U", adapter.exportAsM3U(p)));
                                Toast.makeText(context, "M3U copied!", Toast.LENGTH_SHORT).show();
                            }
                        });

                        row.addView(playB, weightLp(1f, 0, 6));
                        row.addView(copyB, weightLp(1f, 0, 0));
                        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rLp.topMargin = dp(8);
                        card.addView(row, rLp);

                        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        cLp.topMargin = dp(8);
                        contentBox.addView(card, cLp);
                    }
                }
            } catch (Exception ex) {
                contentBox.addView(makeEmptyHint("Could not load playlists."));
            }
        };

        tabMem.setOnClickListener(v -> { activeTab[0] = 0; refreshTabs.run(); });
        tabChats.setOnClickListener(v -> { activeTab[0] = 1; refreshTabs.run(); });
        tabSaved.setOnClickListener(v -> { activeTab[0] = 2; refreshTabs.run(); });
        refreshTabs.run();

        sheet.setContentView(root);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sheet.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        sheet.show();
    }

    private void showModelAndApiDialog() {
        Dialog cfg = new Dialog(context);
        cfg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(roundedBg("#161221", 18, "#7C3AED"));

        TextView title = new TextView(context);
        title.setText("Gemini Model & API Key");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView sub = new TextView(context);
        sub.setText("Switching models preserves your full chat history & personal memory.");
        sub.setTextColor(Color.parseColor("#C4B5FD"));
        sub.setTextSize(12);
        box.addView(sub);

        EditText modelInput = new EditText(context);
        modelInput.setText(Settings.ASK_MUSIC_GEMINI_MODEL.get());
        modelInput.setHint("e.g., gemini-3.8-flash");
        modelInput.setHintTextColor(Color.parseColor("#8B7AA8"));
        modelInput.setTextColor(Color.WHITE);
        modelInput.setSingleLine(true);
        modelInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        modelInput.setBackground(roundedBg("#0E0B14", 10, "#4C1D95"));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = dp(12);
        box.addView(modelInput, mLp);

        LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] models = {"gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen"};
        for (String m : models) {
            TextView chip = new TextView(context);
            chip.setText(m.replace("gemini-", ""));
            chip.setTextColor(Color.WHITE);
            chip.setTextSize(11);
            chip.setPadding(dp(9), dp(6), dp(9), dp(6));
            chip.setBackground(roundedBg("#261D38", 12, "#6D28D9"));
            chip.setOnClickListener(v -> modelInput.setText(m));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(6);
            chips.addView(chip, clp);
        }
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.topMargin = dp(8);
        box.addView(chips, chLp);

        EditText keyInput = new EditText(context);
        keyInput.setHint("Paste Gemini API Key (Google AI Studio)");
        keyInput.setHintTextColor(Color.parseColor("#8B7AA8"));
        keyInput.setText(Settings.ASK_MUSIC_GEMINI_API_KEY.get());
        keyInput.setTextColor(Color.WHITE);
        keyInput.setSingleLine(true);
        keyInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        keyInput.setBackground(roundedBg("#0E0B14", 10, "#4C1D95"));
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.topMargin = dp(12);
        box.addView(keyInput, kLp);

        Button saveBtn = new Button(context);
        saveBtn.setText("Save & Apply");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        g.setCornerRadius(dp(12));
        saveBtn.setBackground(g);
        saveBtn.setOnClickListener(v -> {
            String newModel = modelInput.getText().toString().trim();
            if (newModel.isEmpty()) newModel = GeminiPlaylistClient.DEFAULT_MODEL;
            Settings.ASK_MUSIC_GEMINI_MODEL.save(newModel);
            Settings.ASK_MUSIC_GEMINI_API_KEY.save(keyInput.getText().toString().trim());
            if (modelBadge != null) modelBadge.setText(newModel + " ▾");
            Toast.makeText(context, "Using " + newModel + " (history kept!)", Toast.LENGTH_SHORT).show();
            cfg.dismiss();
            if (chatHistory.isEmpty()) renderEmptyState();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(14);
        box.addView(saveBtn, bLp);

        cfg.setContentView(box);
        if (cfg.getWindow() != null) {
            cfg.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cfg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        cfg.show();
    }

    private TextView makeTabButton(String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(9), dp(8), dp(9));
        return tv;
    }

    private void styleTab(TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#C4B5FD"));
        tv.setBackground(roundedBg(active ? "#7C3AED" : "#1D162B", 12, active ? "#EC4899" : "#4C1D95"));
    }

    private TextView makeEmptyHint(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A193B8"));
        tv.setTextSize(13);
        tv.setPadding(dp(4), dp(16), dp(4), dp(8));
        return tv;
    }

    private void showTypingIndicator() {
        typingRow = new LinearLayout(context);
        typingRow.setOrientation(LinearLayout.HORIZONTAL);
        typingRow.setGravity(Gravity.CENTER_VERTICAL);
        typingRow.setPadding(dp(4), dp(8), dp(4), dp(12));

        AskMusicGlowViews.GeminiThinkingView thinkingView = new AskMusicGlowViews.GeminiThinkingView(context);
        typingRow.addView(thinkingView, new LinearLayout.LayoutParams(dp(42), dp(42)));

        typingLabel = new TextView(context);
        typingLabel.setText("Searching & thinking...");
        typingLabel.setTextColor(Color.parseColor("#F472B6"));
        typingLabel.setTextSize(14);
        typingLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(10);
        typingRow.addView(typingLabel, tLp);

        chatContainer.addView(typingRow);
        scrollToBottom();
    }

    private void updateTypingText(String text) {
        mainHandler.post(() -> {
            if (typingLabel != null) {
                typingLabel.setText(text);
            }
        });
    }

    private void removeTypingIndicator() {
        if (typingRow != null && typingRow.getParent() == chatContainer) {
            chatContainer.removeView(typingRow);
        }
        typingRow = null;
        typingLabel = null;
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
        tv.setTextColor(Color.parseColor("#F5F3FF"));
        tv.setTextSize(12);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        tv.setBackground(roundedBg("#221A33", 14, "#5B21B6"));
        return tv;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.leftMargin = dp(leftDp);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    private GradientDrawable roundedBg(String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        try {
            gd.setColor(Color.parseColor(fillHex));
        } catch (Exception e) {
            gd.setColor(Color.parseColor("#161221"));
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
