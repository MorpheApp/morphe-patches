package app.morphe.extension.music.patches.askmusic;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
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
    private LinearLayout shell;
    private FrameLayout drawerOverlay;
    private LinearLayout drawerPanel;
    private AskMusicGlowViews.AuraGlowBackgroundDrawable auraBg;
    private AskMusicGlowViews.GlowingPillDrawable inputGlowBg;
    private ScrollView chatScroll;
    private LinearLayout chatContainer;
    private LinearLayout emptyStateView;
    private LinearLayout pendingImageBar;
    private ImageView pendingImageThumb;
    private TextView tierTitleView;
    private EditText inputBox;
    private TextView sendBtn;
    private LinearLayout typingRow;
    private TextView typingLabel;
    private String typingBaseText = "Searching & thinking...";
    private long typingStartMs = 0L;
    private Runnable typingTicker;
    private boolean isBusy = false;

    @Nullable private Bitmap pendingImageBitmap;
    @Nullable private String pendingImageBase64;

    // Voice Command Input fields
    @Nullable private AskMusicVoiceController voiceController;
    private LinearLayout voiceListeningBar;
    private TextView voiceStatusLabel;
    private View voicePulseDot;
    private ImageView micBtn;
    private boolean isVoiceListening = false;
    private boolean pendingVoiceAutoPlay = false;

    private final AskMusicPanelDialogs.Host panelHost = new AskMusicPanelDialogs.Host() {
        @Override
        public void onModelOrThinkingChanged() {
            if (tierTitleView != null) {
                tierTitleView.setText(GeminiPlaylistClient.getTierDisplayTitle());
            }
            populateDrawerContent();
        }

        @Override
        public void onApiKeySaved() {
            if (chatHistory.isEmpty()) renderEmptyState();
        }

        @Override
        public void onMemoryUpdated() {
            if (chatHistory.isEmpty()) renderEmptyState();
        }
    };

    private final AskMusicCardViews.Actions cardActions = new AskMusicCardViews.Actions() {
        @Override
        public void onSendMessage(String text) {
            pendingVoiceAutoPlay = false;
            sendMessage(text, null, null);
        }

        @Override
        public void onPlaySingleTrack(PlaylistPlan.TrackSuggestion track) {
            executor.execute(() -> YouTubeMusicResolver.playSingleTrackInApp(context, track));
        }

        @Override
        public void onPlayPlaylist(PlaylistPlan plan) {
            Toast.makeText(context, "Loading playlist in YouTube Music...", Toast.LENGTH_SHORT).show();
            executor.execute(() -> {
                YouTubeMusicResolver.playPlaylistInApp(context, plan);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                });
            });
        }

        @Override
        public void onSavePlaylist(PlaylistPlan plan) {
            savePlaylistDual(plan);
        }

        @Override
        public void onCopyText(String label, String text) {
            copyToClipboard(label, text);
        }

        @Override
        public void onHaptic(View v) {
            hapticTap(v);
        }

        @Override
        public boolean isBusy() {
            return isBusy;
        }
    };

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
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30)));

        FrameLayout sheetHost = new FrameLayout(context);

        shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        auraBg = new AskMusicGlowViews.AuraGlowBackgroundDrawable(context, 22);
        shell.setBackground(auraBg);

        shell.addView(buildDragHandle());
        shell.addView(buildTopBar());

        chatScroll = new ScrollView(context);
        chatScroll.setFillViewport(true);
        chatContainer = new LinearLayout(context);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        chatContainer.setPadding(pad, dp(4), pad, dp(12));
        chatScroll.addView(chatContainer);

        shell.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        shell.addView(buildBottomInputBar());

        sheetHost.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        drawerOverlay = buildLeftDrawerOverlay();
        sheetHost.addView(drawerOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        outerRoot.addView(sheetHost, new LinearLayout.LayoutParams(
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
            stopTypingTicker();
            if (voiceController != null) {
                voiceController.destroy();
                voiceController = null;
            }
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

    private View buildDragHandle() {
        LinearLayout handleArea = new LinearLayout(context);
        handleArea.setOrientation(LinearLayout.VERTICAL);
        handleArea.setGravity(Gravity.CENTER);
        handleArea.setPadding(0, dp(10), 0, dp(6));

        View pill = new View(context);
        pill.setBackground(roundedBg("#7C7494", 4, null));
        handleArea.addView(pill, new LinearLayout.LayoutParams(dp(40), dp(4)));

        final float[] startY = {0f};
        final boolean[] fired = {false};
        handleArea.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = event.getRawY();
                    fired[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dy = Math.max(0f, event.getRawY() - startY[0]);
                    shell.setTranslationY(dy);
                    if (dy > dp(110) && !fired[0]) {
                        fired[0] = true;
                        hapticTap(v);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (event.getRawY() - startY[0] > dp(110)) {
                        shell.animate().translationY(shell.getHeight()).setDuration(180)
                                .withEndAction(() -> {
                                    if (dialog.isShowing()) dialog.dismiss();
                                }).start();
                    } else {
                        shell.animate().translationY(0f).setDuration(180).start();
                    }
                    return true;
            }
            return false;
        });

        return handleArea;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(2), dp(14), dp(10));

        ImageView menuBtn = new ImageView(context);
        menuBtn.setImageDrawable(new AskMusicGlowViews.HamburgerDrawable(context));
        menuBtn.setPadding(dp(6), dp(6), dp(10), dp(6));
        menuBtn.setOnClickListener(v -> {
            hapticTap(v);
            openDrawer();
        });
        bar.addView(menuBtn, new LinearLayout.LayoutParams(dp(38), dp(36)));

        tierTitleView = new TextView(context);
        tierTitleView.setText(GeminiPlaylistClient.getTierDisplayTitle());
        tierTitleView.setTextColor(Color.WHITE);
        tierTitleView.setTextSize(18);
        tierTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(4);
        bar.addView(tierTitleView, tLp);

        TextView newChatCircle = new TextView(context);
        newChatCircle.setText("+");
        newChatCircle.setTextColor(Color.WHITE);
        newChatCircle.setTextSize(20);
        newChatCircle.setGravity(Gravity.CENTER);
        newChatCircle.setBackground(roundedBg("#221A33", 18, "#5B21B6"));
        newChatCircle.setOnClickListener(v -> {
            hapticTap(v);
            startNewChat();
        });
        bar.addView(newChatCircle, new LinearLayout.LayoutParams(dp(36), dp(36)));

        return bar;
    }

    private FrameLayout buildLeftDrawerOverlay() {
        FrameLayout overlay = new FrameLayout(context);
        overlay.setBackgroundColor(Color.parseColor("#88000000"));
        overlay.setVisibility(View.GONE);
        overlay.setOnClickListener(v -> closeDrawer());

        drawerPanel = new LinearLayout(context);
        drawerPanel.setOrientation(LinearLayout.VERTICAL);
        drawerPanel.setBackground(roundedBg("#130F1E", 18, "#5B21B6"));
        drawerPanel.setPadding(dp(16), dp(18), dp(16), dp(16));
        drawerPanel.setClickable(true);

        int drawerWidth = Math.min(dp(300),
                (int) (context.getResources().getDisplayMetrics().widthPixels * 0.82f));
        overlay.addView(drawerPanel, new FrameLayout.LayoutParams(
                drawerWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));
        return overlay;
    }

    private void openDrawer() {
        populateDrawerContent();
        drawerOverlay.setVisibility(View.VISIBLE);
        drawerPanel.setTranslationX(-dp(310));
        drawerPanel.animate().translationX(0f).setDuration(210).start();
    }

    private void closeDrawer() {
        drawerPanel.animate().translationX(-dp(310)).setDuration(180)
                .withEndAction(() -> drawerOverlay.setVisibility(View.GONE)).start();
    }

    private void populateDrawerContent() {
        drawerPanel.removeAllViews();

        LinearLayout memCard = new LinearLayout(context);
        memCard.setOrientation(LinearLayout.VERTICAL);
        memCard.setPadding(dp(14), dp(13), dp(14), dp(13));
        memCard.setBackground(roundedBg("#1D162E", 14, "#7C3AED"));
        memCard.setOnClickListener(v -> {
            closeDrawer();
            AskMusicPanelDialogs.showMemoryPersonalizeDialog(
                    context, memoryManager, executor, mainHandler, panelHost);
        });

        TextView memTitle = new TextView(context);
        memTitle.setText("Memory Personalize");
        memTitle.setTextColor(Color.WHITE);
        memTitle.setTextSize(16);
        memTitle.setTypeface(Typeface.SERIF, Typeface.BOLD);
        memCard.addView(memTitle);

        String summary = Settings.ASK_MUSIC_MEMORY_SUMMARY.get().trim();
        int memCount = memoryManager.getMemories().size();
        TextView memSub = new TextView(context);
        if (!summary.isEmpty()) memSub.setText(summary);
        else if (memCount > 0) memSub.setText(memCount + " saved preferences • Tap to manage");
        else memSub.setText("Tap to personalize tastes & preferences");
        memSub.setTextColor(Color.parseColor("#C4B5FD"));
        memSub.setTextSize(11);
        memSub.setMaxLines(2);
        memSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msLp.topMargin = dp(4);
        memCard.addView(memSub, msLp);
        drawerPanel.addView(memCard);

        LinearLayout modelRow = new LinearLayout(context);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(12);

        String activeModel = GeminiPlaylistClient.getActiveModelStatic();
        String shortModel = activeModel.startsWith("models/")
                ? activeModel.substring("models/".length()) : activeModel;

        LinearLayout modelSelectBox = new LinearLayout(context);
        modelSelectBox.setOrientation(LinearLayout.VERTICAL);
        modelSelectBox.setPadding(dp(11), dp(9), dp(11), dp(9));
        modelSelectBox.setBackground(roundedBg("#1A1626", 12, "#4C1D95"));
        modelSelectBox.setOnClickListener(v -> AskMusicPanelDialogs.showModelPickerDialog(
                context, executor, mainHandler, panelHost));

        TextView msLabel = new TextView(context);
        msLabel.setText("Model Select");
        msLabel.setTextColor(Color.parseColor("#A193B8"));
        msLabel.setTextSize(10);
        modelSelectBox.addView(msLabel);

        TextView msValue = new TextView(context);
        msValue.setText(shortModel + " ▾");
        msValue.setTextColor(Color.WHITE);
        msValue.setTextSize(12);
        msValue.setTypeface(Typeface.DEFAULT_BOLD);
        msValue.setMaxLines(1);
        msValue.setEllipsize(TextUtils.TruncateAt.END);
        modelSelectBox.addView(msValue);
        modelRow.addView(modelSelectBox, weightLp(1.45f, 0, 6));

        boolean thinkingSupported = GeminiPlaylistClient.supportsThinking(activeModel);
        LinearLayout effortBox = new LinearLayout(context);
        effortBox.setOrientation(LinearLayout.VERTICAL);
        effortBox.setPadding(dp(10), dp(9), dp(10), dp(9));
        effortBox.setBackground(roundedBg(
                thinkingSupported ? "#1A1626" : "#15131C", 12,
                thinkingSupported ? "#6D28D9" : "#2D2A36"));
        effortBox.setAlpha(thinkingSupported ? 1f : 0.42f);
        effortBox.setEnabled(thinkingSupported);
        if (thinkingSupported) {
            effortBox.setOnClickListener(v -> AskMusicPanelDialogs.showThinkingEffortPicker(context, panelHost));
        }

        TextView efLabel = new TextView(context);
        efLabel.setText("Thinking");
        efLabel.setTextColor(Color.parseColor("#A193B8"));
        efLabel.setTextSize(10);
        effortBox.addView(efLabel);

        TextView efValue = new TextView(context);
        efValue.setText(thinkingSupported ? formatEffortLabel(Settings.ASK_MUSIC_THINKING_EFFORT.get()) + " ▾" : "Off");
        efValue.setTextColor(thinkingSupported ? Color.parseColor("#F472B6") : Color.parseColor("#71717A"));
        efValue.setTextSize(12);
        efValue.setTypeface(Typeface.DEFAULT_BOLD);
        effortBox.addView(efValue);
        modelRow.addView(effortBox, weightLp(0.85f, 0, 0));
        drawerPanel.addView(modelRow, mrLp);

        LinearLayout quickRow = new LinearLayout(context);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrLp.topMargin = dp(8);

        TextView apiKeyPill = makeDrawerChip("API Key");
        apiKeyPill.setOnClickListener(v -> AskMusicPanelDialogs.showQuickApiKeyDialog(context, panelHost));
        quickRow.addView(apiKeyPill, weightLp(1f, 0, 6));

        TextView savedPlaylistsPill = makeDrawerChip("Saved Playlists");
        savedPlaylistsPill.setOnClickListener(v -> {
            closeDrawer();
            AskMusicToolbar.showSavedPlaylistsDialog(context);
        });
        quickRow.addView(savedPlaylistsPill, weightLp(1.2f, 0, 0));
        drawerPanel.addView(quickRow, qrLp);

        LinearLayout chatHeader = new LinearLayout(context);
        chatHeader.setOrientation(LinearLayout.HORIZONTAL);
        chatHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.topMargin = dp(16);
        chLp.bottomMargin = dp(8);

        TextView rcTitle = new TextView(context);
        rcTitle.setText("Recent Chats");
        rcTitle.setTextColor(Color.parseColor("#C4B5FD"));
        rcTitle.setTextSize(12);
        rcTitle.setTypeface(Typeface.DEFAULT_BOLD);
        chatHeader.addView(rcTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearChatsBtn = new TextView(context);
        clearChatsBtn.setText("Clear");
        clearChatsBtn.setTextColor(Color.parseColor("#FCA5A5"));
        clearChatsBtn.setTextSize(11);
        clearChatsBtn.setOnClickListener(v -> {
            memoryManager.clearAllSessions();
            startNewChat();
            populateDrawerContent();
        });
        chatHeader.addView(clearChatsBtn);
        drawerPanel.addView(chatHeader, chLp);

        ScrollView chatListScroll = new ScrollView(context);
        LinearLayout chatListBox = new LinearLayout(context);
        chatListBox.setOrientation(LinearLayout.VERTICAL);
        chatListScroll.addView(chatListBox);

        List<AskMusicMemoryManager.ChatSessionRecord> sessions = memoryManager.listSessions();
        if (sessions.isEmpty()) {
            chatListBox.addView(makeEmptyHint("No saved chats yet."));
        } else {
            SimpleDateFormat df = new SimpleDateFormat("MMM dd, HH:mm", Locale.US);
            for (AskMusicMemoryManager.ChatSessionRecord s : sessions) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));
                row.setBackground(roundedBg("#1B152A", 10,
                        s.id.equals(currentSessionId) ? "#EC4899" : "#34284D"));

                LinearLayout info = new LinearLayout(context);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setOnClickListener(v -> {
                    restoreSession(s);
                    closeDrawer();
                });

                TextView st = new TextView(context);
                st.setText(s.title);
                st.setTextColor(Color.WHITE);
                st.setTextSize(13);
                st.setMaxLines(1);
                st.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(st);

                TextView sm = new TextView(context);
                sm.setText(s.turns.size() + " msgs • " + df.format(new Date(s.updatedAt)));
                sm.setTextColor(Color.parseColor("#A193B8"));
                sm.setTextSize(10);
                info.addView(sm);

                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView del = new TextView(context);
                del.setText("✕");
                del.setTextColor(Color.parseColor("#A193B8"));
                del.setTextSize(12);
                del.setPadding(dp(8), dp(4), dp(4), dp(4));
                del.setOnClickListener(v -> {
                    memoryManager.deleteSession(s.id);
                    if (s.id.equals(currentSessionId)) startNewChat();
                    populateDrawerContent();
                });
                row.addView(del);

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(6);
                chatListBox.addView(row, rLp);
            }
        }

        drawerPanel.addView(chatListScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private static String formatEffortLabel(String effort) {
        if (effort == null) return "Low";
        switch (effort.toLowerCase(Locale.US)) {
            case "medium": return "Medium";
            case "high": return "High";
            case "xhigh":
            case "eh": return "EH";
            default: return "Low";
        }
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
        imgLabel.setText("Image attached");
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

        // Voice Listening Bar (above input pill)
        voiceListeningBar = new LinearLayout(context);
        voiceListeningBar.setOrientation(LinearLayout.HORIZONTAL);
        voiceListeningBar.setGravity(Gravity.CENTER_VERTICAL);
        voiceListeningBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        voiceListeningBar.setBackground(roundedBg("#261538", 14, "#EC4899"));
        voiceListeningBar.setVisibility(View.GONE);

        voicePulseDot = new View(context);
        voicePulseDot.setBackground(roundedBg("#EC4899", 6, null));
        voiceListeningBar.addView(voicePulseDot, new LinearLayout.LayoutParams(dp(10), dp(10)));

        voiceStatusLabel = new TextView(context);
        voiceStatusLabel.setText("Listening... Speak your command");
        voiceStatusLabel.setTextColor(Color.parseColor("#F5D0FE"));
        voiceStatusLabel.setTextSize(12);
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vsLp.leftMargin = dp(10);
        voiceListeningBar.addView(voiceStatusLabel, vsLp);

        TextView cancelVoiceBtn = new TextView(context);
        cancelVoiceBtn.setText("Stop");
        cancelVoiceBtn.setTextColor(Color.parseColor("#FCA5A5"));
        cancelVoiceBtn.setTextSize(12);
        cancelVoiceBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelVoiceBtn.setPadding(dp(8), dp(2), dp(4), dp(2));
        cancelVoiceBtn.setOnClickListener(v -> stopVoiceListening());
        voiceListeningBar.addView(cancelVoiceBtn);

        LinearLayout.LayoutParams vlbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlbLp.bottomMargin = dp(8);
        wrapper.addView(voiceListeningBar, vlbLp);

        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(6), dp(8), dp(6));
        inputGlowBg = new AskMusicGlowViews.GlowingPillDrawable(context, 28);
        pill.setBackground(inputGlowBg);

        ImageView photoBtn = new ImageView(context);
        photoBtn.setImageDrawable(new AskMusicGlowViews.GalleryIconDrawable(context));
        photoBtn.setPadding(dp(6), dp(6), dp(8), dp(6));
        photoBtn.setOnClickListener(v -> {
            hapticTap(v);
            pickImage();
        });
        pill.addView(photoBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        inputBox = new EditText(context);
        inputBox.setHint("Ask Morphe");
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
                if (isVoiceListening) stopVoiceListening();
                pendingVoiceAutoPlay = false;
                triggerSend();
                return true;
            }
            return false;
        });
        inputBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendButtonState();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        pill.addView(inputBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Voice Command Mic Button
        micBtn = new ImageView(context);
        micBtn.setImageDrawable(createMicDrawable(false));
        micBtn.setPadding(dp(7), dp(7), dp(7), dp(7));
        micBtn.setOnClickListener(v -> {
            hapticTap(v);
            toggleVoiceInput();
        });
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        micLp.rightMargin = dp(4);
        pill.addView(micBtn, micLp);

        sendBtn = new TextView(context);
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
        sendBtn.setAlpha(0.38f);
        sendBtn.setOnClickListener(v -> {
            hapticTap(v);
            if (isVoiceListening) stopVoiceListening();
            pendingVoiceAutoPlay = false;
            triggerSend();
        });
        pill.addView(sendBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        wrapper.addView(pill);
        return wrapper;
    }

    private void updateSendButtonState() {
        if (sendBtn == null || inputBox == null) return;
        boolean hasImage = pendingImageBase64 != null;
        boolean ready = !inputBox.getText().toString().trim().isEmpty() || hasImage;
        sendBtn.setAlpha(ready ? 1.0f : 0.38f);
        if (isVoiceListening) {
            inputBox.setHint("Listening...");
        } else {
            inputBox.setHint(hasImage ? "Ask Morphe about this image..." : "Ask Morphe");
        }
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
                updateSendButtonState();
            } else {
                Toast.makeText(context, "No image selected", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void clearPendingImage() {
        pendingImageBitmap = null;
        pendingImageBase64 = null;
        if (pendingImageBar != null) pendingImageBar.setVisibility(View.GONE);
        updateSendButtonState();
    }

    private void renderEmptyState() {
        chatContainer.removeAllViews();
        emptyStateView = new LinearLayout(context);
        emptyStateView.setOrientation(LinearLayout.VERTICAL);
        emptyStateView.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyStateView.setPadding(dp(4), dp(12), dp(4), dp(8));

        emptyStateView.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1f));

        AskMusicGlowViews.GeminiThinkingView heroStar = new AskMusicGlowViews.GeminiThinkingView(context);
        emptyStateView.addView(heroStar, new LinearLayout.LayoutParams(dp(56), dp(56)));

        AskMusicGlowViews.MorphingGlowTitleView heroTitle = new AskMusicGlowViews.MorphingGlowTitleView(context);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htLp.topMargin = dp(10);
        emptyStateView.addView(heroTitle, htLp);

        if (GeminiPlaylistClient.getActiveApiKeyStatic().isEmpty() && !GeminiPlaylistClient.isOpenAiMode()) {
            Button setupBtn = new Button(context);
            setupBtn.setText("Set API Key to Begin");
            setupBtn.setAllCaps(false);
            setupBtn.setTextColor(Color.WHITE);
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
            g.setCornerRadius(dp(18));
            setupBtn.setBackground(g);
            setupBtn.setOnClickListener(v -> AskMusicPanelDialogs.showQuickApiKeyDialog(context, panelHost));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = dp(16);
            emptyStateView.addView(setupBtn, bLp);
        }

        emptyStateView.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1f));

        for (String s : buildPersonalizedWelcomeChips()) {
            TextView chip = new TextView(context);
            chip.setText("✦  " + s);
            chip.setTextColor(Color.parseColor("#F5F3FF"));
            chip.setTextSize(14);
            chip.setPadding(dp(16), dp(12), dp(16), dp(12));
            chip.setBackground(roundedBg("#181523", 16, "#4C1D95"));
            chip.setOnClickListener(v -> {
                hapticTap(v);
                pendingVoiceAutoPlay = false;
                sendMessage(s, null, null);
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(8);
            emptyStateView.addView(chip, cLp);
        }

        chatContainer.addView(emptyStateView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private List<String> buildPersonalizedWelcomeChips() {
        List<String> chips = new ArrayList<>();
        if (!memoryManager.getMemories().isEmpty() || !Settings.ASK_MUSIC_MEMORY_SUMMARY.get().trim().isEmpty()) {
            chips.add("Curate a mix matching my saved taste");
        } else {
            chips.add("High energy workout songs");
        }
        chips.add("Create a playlist for night drive");
        chips.add("Latest trending Sinhala hits");
        chips.add("Explain the lyrics meaning of Raataan Lambiyan");
        return chips;
    }

    private void startNewChat() {
        if (isBusy) return;
        stopVoiceListening();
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
                addGeminiReply(new GeminiPlaylistClient.ChatReply(
                        st.displayText, st.plan, st.singleTrack, st.lyricsCard,
                        Collections.emptyList(), raw, ""));
            }
        }
        scrollToBottom();
    }

    private void triggerSend() {
        if (isBusy) return;
        String text = inputBox.getText().toString().trim();
        Bitmap bmp = pendingImageBitmap;
        String b64 = pendingImageBase64;
        if (text.isEmpty() && b64 == null) {
            pendingVoiceAutoPlay = false;
            return;
        }
        if (text.isEmpty()) text = "Analyze this image and create a matching YouTube Music playlist.";
        inputBox.setText("");
        clearPendingImage();
        sendMessage(text, bmp, b64);
    }

    private void sendMessage(String userMessage, @Nullable Bitmap previewBmp, @Nullable String imageBase64) {
        String apiKey = GeminiPlaylistClient.getActiveApiKeyStatic();
        if (apiKey.isEmpty() && !GeminiPlaylistClient.isOpenAiMode()) {
            pendingVoiceAutoPlay = false;
            Toast.makeText(context, "Please set your API key first (Menu -> API Key)", Toast.LENGTH_LONG).show();
            AskMusicPanelDialogs.showQuickApiKeyDialog(context, panelHost);
            return;
        }

        if (emptyStateView != null && emptyStateView.getParent() == chatContainer) {
            chatContainer.removeView(emptyStateView);
        }

        if (persistedTurns.isEmpty()) {
            currentSessionTitle = userMessage.length() > 36
                    ? userMessage.substring(0, 36) + "…" : userMessage;
        }

        addUserBubble(userMessage, previewBmp);
        chatHistory.add(new GeminiPlaylistClient.ChatTurn("user", userMessage, imageBase64));
        persistedTurns.add(new AskMusicMemoryManager.SavedTurn("user", userMessage, "", null, null, null));
        executeChatTurn(apiKey);
    }

    private void executeChatTurn(String apiKey) {
        final boolean autoPlayFromVoice = pendingVoiceAutoPlay;
        pendingVoiceAutoPlay = false;

        showTypingIndicator();
        isBusy = true;

        int defaultCount = Settings.ASK_MUSIC_DEFAULT_TRACK_COUNT.get();
        String summary = Settings.ASK_MUSIC_MEMORY_SUMMARY.get().trim();
        String rawMem = memoryManager.buildMemoryPromptBlock();
        String combinedMemory = (summary.isEmpty() ? "" : "Profile Summary: " + summary + "\n") + rawMem;

        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient();
                GeminiPlaylistClient.ChatReply reply = client.chat(apiKey, chatHistory, defaultCount, combinedMemory);
                chatHistory.add(new GeminiPlaylistClient.ChatTurn("model", reply.rawModelJson));

                if (!reply.memoryToSave.isEmpty()) {
                    memoryManager.addMemory(reply.memoryToSave);
                }

                if (reply.singleTrack != null) {
                    updateTypingText("Finding track on YouTube Music...");
                    YouTubeMusicResolver.resolveAllTracks(Collections.singletonList(reply.singleTrack));
                } else if (reply.playlistPlan != null) {
                    updateTypingText("Matching songs on YouTube Music...");
                    YouTubeMusicResolver.resolveAllTracks(reply.playlistPlan.getTracks());
                }

                persistedTurns.add(new AskMusicMemoryManager.SavedTurn(
                        "model", reply.assistantMessage, reply.rawModelJson,
                        reply.playlistPlan, reply.lyricsCard, reply.singleTrack));
                memoryManager.saveSession(currentSessionId, currentSessionTitle, persistedTurns);

                mainHandler.post(() -> {
                    if (!dialog.isShowing()) return;
                    removeTypingIndicator();
                    addGeminiReply(reply);
                    isBusy = false;

                    if (autoPlayFromVoice) {
                        if (reply.singleTrack != null) {
                            cardActions.onPlaySingleTrack(reply.singleTrack);
                        } else if (reply.playlistPlan != null) {
                            cardActions.onPlayPlaylist(reply.playlistPlan);
                        }
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "Ask Music chat error", ex);
                mainHandler.post(() -> {
                    if (!dialog.isShowing()) return;
                    removeTypingIndicator();
                    addErrorBubble(cleanErrorMessage(ex.getMessage()), apiKey);
                    isBusy = false;
                });
            }
        });
    }

    private static String cleanErrorMessage(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return "Could not reach AI provider.";
        if (raw.contains("(503)") || raw.contains("UNAVAILABLE")) {
            return "Provider servers are currently busy (503). Tap Retry in a moment.";
        }
        if (raw.contains("(429)") || raw.contains("RESOURCE_EXHAUSTED")) {
            return "Rate limit reached (429). Wait a few seconds and tap Retry.";
        }
        return raw.length() > 160 ? raw.substring(0, 160) + "..." : raw;
    }

    private void addUserBubble(String text, @Nullable Bitmap previewBmp) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);

        if (previewBmp != null) {
            ImageView img = new ImageView(context);
            img.setImageBitmap(previewBmp);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(roundedBg("#261B36", 14, "#7C3AED"));
            img.setClipToOutline(true);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(160), dp(120));
            iLp.bottomMargin = dp(6);
            iLp.gravity = Gravity.END;
            row.addView(img, iLp);
        }

        TextView bubble = new TextView(context);
        bubble.setText(text);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(15);
        bubble.setPadding(dp(16), dp(12), dp(16), dp(12));
        bubble.setBackground(roundedBg("#201830", 18, "#5B21B6"));
        row.addView(bubble, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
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
        msg.setOnLongClickListener(v -> {
            copyToClipboard("Ask Morphe", reply.assistantMessage);
            Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show();
            return true;
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.bottomMargin = dp(8);
        chatContainer.addView(msg, mLp);

        if (!reply.memoryToSave.isEmpty()) {
            TextView memPill = new TextView(context);
            memPill.setText("Saved to Memory: " + reply.memoryToSave);
            memPill.setTextColor(Color.parseColor("#F5D0FE"));
            memPill.setTextSize(11);
            memPill.setPadding(dp(10), dp(5), dp(10), dp(5));
            memPill.setBackground(roundedBg("#231636", 10, "#7C3AED"));
            memPill.setOnClickListener(v -> AskMusicPanelDialogs.showMemoryPersonalizeDialog(
                    context, memoryManager, executor, mainHandler, panelHost));
            LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpLp.bottomMargin = dp(10);
            chatContainer.addView(memPill, mpLp);
        }

        if (!reply.clarifyQuestions.isEmpty()) {
            chatContainer.addView(AskMusicCardViews.buildClarifyCard(context, reply.clarifyQuestions, cardActions));
        }

        if (reply.lyricsCard != null) {
            chatContainer.addView(AskMusicCardViews.buildLyricsCard(context, reply.lyricsCard, cardActions));
        }

        if (reply.singleTrack != null) {
            chatContainer.addView(AskMusicCardViews.buildSingleTrackCard(context, reply.singleTrack, cardActions));
        } else if (reply.playlistPlan != null) {
            chatContainer.addView(AskMusicCardViews.buildYouTubeMusicCard(context, reply.playlistPlan, cardActions));
        }
        scrollToBottom();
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
                            Settings.ASK_MUSIC_YT_API_KEY.get(), oauth, Settings.ASK_MUSIC_YT_PRIVACY.get());
                    String ytId = yt.savePlaylist(plan);
                    ytMsg = " & synced to YouTube (" + ytId + ")";
                }

                final String msg = "Saved locally + M3U copied" + ytMsg;
                mainHandler.post(() -> {
                    copyToClipboard("Ask Music M3U", m3u);
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
                });
            } catch (Exception ex) {
                mainHandler.post(() -> Toast.makeText(context, "Save failed: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private void hapticTap(View v) {
        if (v != null) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private TextView makeDrawerChip(String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#F5F3FF"));
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(9), dp(10), dp(9));
        tv.setBackground(roundedBg("#1E1830", 12, "#4C1D95"));
        return tv;
    }

    private TextView makeEmptyHint(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A193B8"));
        tv.setTextSize(13);
        tv.setPadding(dp(4), dp(14), dp(4), dp(8));
        return tv;
    }

    private void showTypingIndicator() {
        stopTypingTicker();
        typingBaseText = "Searching & thinking...";
        typingStartMs = System.currentTimeMillis();

        typingRow = new LinearLayout(context);
        typingRow.setOrientation(LinearLayout.HORIZONTAL);
        typingRow.setGravity(Gravity.CENTER_VERTICAL);
        typingRow.setPadding(dp(4), dp(8), dp(4), dp(12));

        AskMusicGlowViews.GeminiThinkingView thinkingView = new AskMusicGlowViews.GeminiThinkingView(context);
        typingRow.addView(thinkingView, new LinearLayout.LayoutParams(dp(42), dp(42)));

        typingLabel = new TextView(context);
        typingLabel.setText(typingBaseText);
        typingLabel.setTextColor(Color.parseColor("#F472B6"));
        typingLabel.setTextSize(14);
        typingLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(10);
        typingRow.addView(typingLabel, tLp);

        chatContainer.addView(typingRow);
        scrollToBottom();

        typingTicker = new Runnable() {
            @Override
            public void run() {
                if (typingLabel != null && isBusy) {
                    long sec = (System.currentTimeMillis() - typingStartMs) / 1000L;
                    typingLabel.setText(sec >= 2 ? typingBaseText + " (" + sec + "s)" : typingBaseText);
                    mainHandler.postDelayed(this, 1000L);
                }
            }
        };
        mainHandler.postDelayed(typingTicker, 1000L);
    }

    private void updateTypingText(String text) {
        mainHandler.post(() -> {
            typingBaseText = text;
            if (typingLabel != null) {
                long sec = (System.currentTimeMillis() - typingStartMs) / 1000L;
                typingLabel.setText(sec >= 2 ? typingBaseText + " (" + sec + "s)" : typingBaseText);
            }
        });
    }

    private void stopTypingTicker() {
        if (typingTicker != null) {
            mainHandler.removeCallbacks(typingTicker);
            typingTicker = null;
        }
    }

    private void removeTypingIndicator() {
        stopTypingTicker();
        if (typingRow != null && typingRow.getParent() == chatContainer) {
            chatContainer.removeView(typingRow);
        }
        typingRow = null;
        typingLabel = null;
    }

    private void addErrorBubble(String error, String apiKey) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(11), dp(12), dp(11));
        card.setBackground(roundedBg("#1B121D", 14, "#9D174D"));

        TextView tv = new TextView(context);
        tv.setText(error);
        tv.setTextColor(Color.parseColor("#FECDD3"));
        tv.setTextSize(12.5f);
        card.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView retryBtn = new TextView(context);
        retryBtn.setText("Retry");
        retryBtn.setTextColor(Color.WHITE);
        retryBtn.setTextSize(12);
        retryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        retryBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        retryBtn.setBackground(roundedBg("#7C3AED", 14, "#EC4899"));
        retryBtn.setOnClickListener(v -> {
            if (isBusy) return;
            hapticTap(v);
            chatContainer.removeView(card);
            executeChatTurn(apiKey);
        });
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.leftMargin = dp(10);
        card.addView(retryBtn, rbLp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        chatContainer.addView(card, lp);
        scrollToBottom();
    }

    private void scrollToBottom() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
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
        if (strokeHex != null) gd.setStroke(dp(1), Color.parseColor(strokeHex));
        return gd;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    // =========================================================================
    // Voice Command Helpers
    // =========================================================================

    private void toggleVoiceInput() {
        if (isBusy) return;
        if (isVoiceListening) {
            stopVoiceListening();
            return;
        }

        VoicePermissionFragment.ensureRecordAudioPermission(context, granted -> {
            if (dialog == null || !dialog.isShowing()) return;
            if (granted) {
                startVoiceListening();
            } else {
                Toast.makeText(context, "Microphone permission is required for voice commands", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void startVoiceListening() {
        if (voiceController == null) {
            voiceController = new AskMusicVoiceController(context);
        }
        if (!voiceController.isAvailable()) {
            Toast.makeText(context, "Voice recognition service unavailable on this device", Toast.LENGTH_SHORT).show();
            return;
        }

        isVoiceListening = true;
        voiceListeningBar.setVisibility(View.VISIBLE);
        voiceStatusLabel.setText("Listening... Speak now");
        micBtn.setImageDrawable(createMicDrawable(true));
        updateSendButtonState();

        voiceController.start(new AskMusicVoiceController.Listener() {
            @Override
            public void onReady() {
                if (dialog == null || !dialog.isShowing()) return;
                voiceStatusLabel.setText("Listening... Speak your music command");
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (dialog == null || !dialog.isShowing() || !isVoiceListening) return;
                float scale = 1.0f + Math.max(0f, Math.min(0.65f, (rmsdB + 2f) / 14f));
                voicePulseDot.setScaleX(scale);
                voicePulseDot.setScaleY(scale);
                micBtn.setScaleX(0.95f + (scale - 1f) * 0.35f);
                micBtn.setScaleY(0.95f + (scale - 1f) * 0.35f);
            }

            @Override
            public void onPartialResult(String partialText) {
                if (dialog == null || !dialog.isShowing() || !isVoiceListening) return;
                inputBox.setText(partialText);
                inputBox.setSelection(partialText.length());
            }

            @Override
            public void onFinalResult(String finalText) {
                if (dialog == null || !dialog.isShowing()) return;
                resetVoiceUiState();
                pendingVoiceAutoPlay = true;
                inputBox.setText(finalText);
                inputBox.setSelection(finalText.length());
                triggerSend();
            }

            @Override
            public void onError(String message) {
                if (dialog == null || !dialog.isShowing()) return;
                resetVoiceUiState();
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void stopVoiceListening() {
        if (voiceController != null) {
            voiceController.stop();
        }
        resetVoiceUiState();
    }

    private void resetVoiceUiState() {
        isVoiceListening = false;
        if (voiceListeningBar != null) voiceListeningBar.setVisibility(View.GONE);
        if (voicePulseDot != null) {
            voicePulseDot.setScaleX(1f);
            voicePulseDot.setScaleY(1f);
        }
        if (micBtn != null) {
            micBtn.setScaleX(1f);
            micBtn.setScaleY(1f);
            micBtn.setImageDrawable(createMicDrawable(false));
        }
        updateSendButtonState();
    }

    private Drawable createMicDrawable(boolean active) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                float w = b.width();
                float h = b.height();
                float cx = w / 2f;
                int color = active ? Color.parseColor("#EC4899") : Color.parseColor("#C4B5FD");

                paint.setColor(color);
                paint.setStrokeWidth(dp(2));
                paint.setStrokeCap(Paint.Cap.ROUND);

                float capW = w * 0.28f;
                float capTop = h * 0.16f;
                float capBottom = h * 0.56f;
                paint.setStyle(active ? Paint.Style.FILL : Paint.Style.STROKE);
                canvas.drawRoundRect(cx - capW / 2f, capTop, cx + capW / 2f, capBottom, capW / 2f, capW / 2f, paint);

                paint.setStyle(Paint.Style.STROKE);
                float arcR = w * 0.26f;
                RectF arcRect = new RectF(cx - arcR, h * 0.32f, cx + arcR, h * 0.68f);
                canvas.drawArc(arcRect, 0, 180, false, paint);
                canvas.drawLine(cx, h * 0.68f, cx, h * 0.84f, paint);
                canvas.drawLine(cx - w * 0.14f, h * 0.84f, cx + w * 0.14f, h * 0.84f, paint);
            }

            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
