package app.morphe.extension.music.patches.askmusic;

import android.app.AlertDialog;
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
import java.util.Arrays;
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
        final boolean[] thresholdHapticFired = {false};
        handleArea.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = event.getRawY();
                    thresholdHapticFired[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dy = Math.max(0f, event.getRawY() - startY[0]);
                    shell.setTranslationY(dy);
                    if (dy > dp(110) && !thresholdHapticFired[0]) {
                        thresholdHapticFired[0] = true;
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float totalDy = event.getRawY() - startY[0];
                    if (totalDy > dp(110)) {
                        shell.animate()
                                .translationY(shell.getHeight())
                                .setDuration(180)
                                .withEndAction(() -> {
                                    if (dialog.isShowing()) dialog.dismiss();
                                })
                                .start();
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
        FrameLayout.LayoutParams dpLp = new FrameLayout.LayoutParams(
                drawerWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        overlay.addView(drawerPanel, dpLp);

        return overlay;
    }

    private void openDrawer() {
        populateDrawerContent();
        drawerOverlay.setVisibility(View.VISIBLE);
        drawerPanel.setTranslationX(-dp(310));
        drawerPanel.animate().translationX(0f).setDuration(210).start();
    }

    private void closeDrawer() {
        drawerPanel.animate()
                .translationX(-dp(310))
                .setDuration(180)
                .withEndAction(() -> drawerOverlay.setVisibility(View.GONE))
                .start();
    }

    private void populateDrawerContent() {
        drawerPanel.removeAllViews();

        LinearLayout memCard = new LinearLayout(context);
        memCard.setOrientation(LinearLayout.VERTICAL);
        memCard.setPadding(dp(14), dp(13), dp(14), dp(13));
        memCard.setBackground(roundedBg("#1D162E", 14, "#7C3AED"));
        memCard.setOnClickListener(v -> {
            closeDrawer();
            showMemoryPersonalizeDialog();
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
        if (!summary.isEmpty()) {
            memSub.setText(summary);
        } else if (memCount > 0) {
            memSub.setText(memCount + " saved preferences • Tap to manage");
        } else {
            memSub.setText("Tap to personalize tastes & preferences");
        }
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
        modelSelectBox.setOnClickListener(v -> showModelPickerDialog());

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
                thinkingSupported ? "#1A1626" : "#15131C",
                12,
                thinkingSupported ? "#6D28D9" : "#2D2A36"));
        effortBox.setAlpha(thinkingSupported ? 1f : 0.42f);
        effortBox.setEnabled(thinkingSupported);
        if (thinkingSupported) {
            effortBox.setOnClickListener(v -> showThinkingEffortPicker());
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
        apiKeyPill.setOnClickListener(v -> showQuickApiKeyDialog());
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

    private void showThinkingEffortPicker() {
        String[] labels = {"Low (Ask Music)", "Medium (Plus)", "High (Pro)", "EH (Ultra)"};
        String[] keys = {"low", "medium", "high", "xhigh"};
        new AlertDialog.Builder(context)
                .setTitle("Thinking Effort")
                .setItems(labels, (d, which) -> {
                    Settings.ASK_MUSIC_THINKING_EFFORT.save(keys[which]);
                    if (tierTitleView != null) {
                        tierTitleView.setText(GeminiPlaylistClient.getTierDisplayTitle());
                    }
                    populateDrawerContent();
                })
                .show();
    }

    private void showModelPickerDialog() {
        Dialog picker = new Dialog(context);
        picker.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackground(roundedBg("#12101B", 20, "#6D28D9"));

        TextView title = new TextView(context);
        title.setText("Select a Model");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        EditText searchInput = new EditText(context);
        searchInput.setHint("Search or type model name...");
        searchInput.setHintTextColor(Color.parseColor("#8B7AA8"));
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        searchInput.setBackground(roundedBg("#1B1728", 12, "#4C1D95"));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(12);
        root.addView(searchInput, sLp);

        TextView statusTv = new TextView(context);
        statusTv.setText("Fetching models from provider...");
        statusTv.setTextColor(Color.parseColor("#C4B5FD"));
        statusTv.setTextSize(12);
        statusTv.setPadding(0, dp(8), 0, dp(6));
        root.addView(statusTv);

        ScrollView listScroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);
        root.addView(listScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));

        Button cancelBtn = new Button(context);
        cancelBtn.setText("Cancel");
        cancelBtn.setAllCaps(false);
        cancelBtn.setTextColor(Color.WHITE);
        cancelBtn.setBackground(roundedBg("#252036", 14, "#4C1D95"));
        cancelBtn.setOnClickListener(v -> picker.dismiss());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        cbLp.topMargin = dp(10);
        root.addView(cancelBtn, cbLp);

        final List<String> allModels = new ArrayList<>();
        if (GeminiPlaylistClient.isOpenAiMode()) {
            allModels.addAll(Arrays.asList("gpt-4o-mini", "gpt-4o", "o3-mini", "gpt-5", "models/gemini-4-hydrogen"));
        } else {
            allModels.addAll(Arrays.asList("models/gemini-4-hydrogen", "models/gemini-4-neon",
                    "models/gemini-3.8-flash", "models/gemini-3.5-flash-lite", "models/gemini-2.5-flash"));
        }

        Runnable renderFiltered = () -> {
            listBox.removeAllViews();
            String q = searchInput.getText().toString().trim().toLowerCase(Locale.US);
            String current = GeminiPlaylistClient.getActiveModelStatic();
            int shown = 0;

            for (String model : allModels) {
                if (!q.isEmpty() && !model.toLowerCase(Locale.US).contains(q)) continue;
                shown++;
                boolean selected = model.equals(current)
                        || ("models/" + current).equals(model)
                        || current.equals("models/" + model);

                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(11), dp(12), dp(11));
                row.setOnClickListener(v -> {
                    saveSelectedModel(model);
                    picker.dismiss();
                });

                TextView check = new TextView(context);
                check.setText(selected ? "✓" : "");
                check.setTextColor(Color.parseColor("#F472B6"));
                check.setTextSize(15);
                check.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(check, new LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView name = new TextView(context);
                name.setText(model);
                name.setTextColor(selected ? Color.WHITE : Color.parseColor("#E4E4E7"));
                name.setTextSize(14);
                row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                listBox.addView(row);
            }

            if (!q.isEmpty() && shown == 0) {
                TextView customRow = new TextView(context);
                customRow.setText("Use custom model: \"" + searchInput.getText().toString().trim() + "\"");
                customRow.setTextColor(Color.parseColor("#F472B6"));
                customRow.setTextSize(14);
                customRow.setPadding(dp(12), dp(12), dp(12), dp(12));
                customRow.setOnClickListener(v -> {
                    saveSelectedModel(searchInput.getText().toString().trim());
                    picker.dismiss();
                });
                listBox.addView(customRow);
            }
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderFiltered.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        renderFiltered.run();

        executor.execute(() -> {
            try {
                List<String> fetched = GeminiPlaylistClient.fetchAvailableModels();
                mainHandler.post(() -> {
                    if (!picker.isShowing()) return;
                    if (!fetched.isEmpty()) {
                        allModels.clear();
                        allModels.addAll(fetched);
                        statusTv.setText(fetched.size() + " models available");
                        renderFiltered.run();
                    } else {
                        statusTv.setText("Showing default models");
                    }
                });
            } catch (Exception ex) {
                mainHandler.post(() -> {
                    if (picker.isShowing()) {
                        statusTv.setText("Using preset list (" + ex.getMessage() + ")");
                    }
                });
            }
        });

        picker.setContentView(root);
        if (picker.getWindow() != null) {
            picker.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            picker.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        picker.show();
    }

    private void saveSelectedModel(String model) {
        if (GeminiPlaylistClient.isOpenAiMode()) {
            Settings.ASK_MUSIC_OPENAI_MODEL.save(model);
        } else {
            Settings.ASK_MUSIC_GEMINI_MODEL.save(model);
        }
        if (tierTitleView != null) {
            tierTitleView.setText(GeminiPlaylistClient.getTierDisplayTitle());
        }
        populateDrawerContent();
        Toast.makeText(context, "Model: " + model + " (history kept)", Toast.LENGTH_SHORT).show();
    }

    private void showQuickApiKeyDialog() {
        Dialog cfg = new Dialog(context);
        cfg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(roundedBg("#161221", 18, "#7C3AED"));

        boolean isOpenAi = GeminiPlaylistClient.isOpenAiMode();
        TextView title = new TextView(context);
        title.setText(isOpenAi ? "OpenAI Compatible API Key" : "Gemini API Key");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView sub = new TextView(context);
        sub.setText(isOpenAi
                ? "Endpoint: " + Settings.ASK_MUSIC_OPENAI_BASE_URL.get()
                : "Google AI Studio Key (change provider in Morphe Settings)");
        sub.setTextColor(Color.parseColor("#C4B5FD"));
        sub.setTextSize(11);
        box.addView(sub);

        EditText keyInput = new EditText(context);
        keyInput.setHint("Paste API Key");
        keyInput.setHintTextColor(Color.parseColor("#8B7AA8"));
        keyInput.setText(GeminiPlaylistClient.getActiveApiKeyStatic());
        keyInput.setTextColor(Color.WHITE);
        keyInput.setSingleLine(true);
        keyInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        keyInput.setBackground(roundedBg("#0E0B14", 10, "#4C1D95"));
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.topMargin = dp(12);
        box.addView(keyInput, kLp);

        Button saveBtn = new Button(context);
        saveBtn.setText("Save API Key");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        g.setCornerRadius(dp(12));
        saveBtn.setBackground(g);
        saveBtn.setOnClickListener(v -> {
            String key = keyInput.getText().toString().trim();
            if (isOpenAi) Settings.ASK_MUSIC_OPENAI_API_KEY.save(key);
            else Settings.ASK_MUSIC_GEMINI_API_KEY.save(key);
            Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show();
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

    private void showMemoryPersonalizeDialog() {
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
        hdr.setText("Memory Personalize");
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(19);
        hdr.setTypeface(Typeface.SERIF, Typeface.BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView xBtn = makeDrawerChip("✕");
        xBtn.setOnClickListener(v -> sheet.dismiss());
        top.addView(xBtn);
        root.addView(top);

        LinearLayout sumCard = new LinearLayout(context);
        sumCard.setOrientation(LinearLayout.VERTICAL);
        sumCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        sumCard.setBackground(roundedBg("#1F1733", 12, "#EC4899"));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = dp(10);

        TextView sumHeader = new TextView(context);
        sumHeader.setText("Personal Taste Summary");
        sumHeader.setTextColor(Color.parseColor("#F472B6"));
        sumHeader.setTextSize(11);
        sumHeader.setTypeface(Typeface.DEFAULT_BOLD);
        sumCard.addView(sumHeader);

        TextView sumBody = new TextView(context);
        String savedSum = Settings.ASK_MUSIC_MEMORY_SUMMARY.get().trim();
        sumBody.setText(savedSum.isEmpty()
                ? "Add memories and select 'Summarize Profile' to build a clean music taste profile."
                : savedSum);
        sumBody.setTextColor(Color.WHITE);
        sumBody.setTextSize(12);
        sumCard.addView(sumBody);
        root.addView(sumCard, scLp);

        ScrollView scroll = new ScrollView(context);
        LinearLayout contentBox = new LinearLayout(context);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentBox);
        LinearLayout.LayoutParams scrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(310));
        scrLp.topMargin = dp(10);
        root.addView(scroll, scrLp);

        Runnable[] refresh = {null};
        refresh[0] = () -> {
            contentBox.removeAllViews();

            LinearLayout addRow = new LinearLayout(context);
            addRow.setOrientation(LinearLayout.HORIZONTAL);
            addRow.setGravity(Gravity.CENTER_VERTICAL);
            EditText addInput = new EditText(context);
            addInput.setHint("Add a taste, artist, or rule to remember...");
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
                    refresh[0].run();
                }
            });
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            abLp.leftMargin = dp(8);
            addRow.addView(addBtn, abLp);
            contentBox.addView(addRow);

            List<String> memories = memoryManager.getMemories();
            if (memories.isEmpty()) {
                contentBox.addView(makeEmptyHint("No personal memories saved yet."));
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

                    TextView del = makeDrawerChip("✕");
                    del.setOnClickListener(v -> {
                        memoryManager.removeMemory(idx);
                        refresh[0].run();
                    });
                    row.addView(del);

                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.topMargin = dp(8);
                    contentBox.addView(row, rLp);
                }

                LinearLayout bottomBtns = new LinearLayout(context);
                bottomBtns.setOrientation(LinearLayout.HORIZONTAL);
                Button sumBtn = new Button(context);
                sumBtn.setText("Summarize Profile");
                sumBtn.setAllCaps(false);
                sumBtn.setTextColor(Color.WHITE);
                sumBtn.setBackground(roundedBg("#6D28D9", 12, null));
                sumBtn.setOnClickListener(v -> {
                    sumBody.setText("Summarizing your profile...");
                    executor.execute(() -> {
                        try {
                            GeminiPlaylistClient client = new GeminiPlaylistClient();
                            String res = client.summarizeMemory(GeminiPlaylistClient.getActiveApiKeyStatic(), memories);
                            Settings.ASK_MUSIC_MEMORY_SUMMARY.save(res);
                            mainHandler.post(() -> {
                                if (sheet.isShowing()) sumBody.setText(res);
                            });
                        } catch (Exception ex) {
                            mainHandler.post(() -> {
                                if (sheet.isShowing()) sumBody.setText("Could not summarize: " + ex.getMessage());
                            });
                        }
                    });
                });

                Button clearBtn = new Button(context);
                clearBtn.setText("Clear All");
                clearBtn.setAllCaps(false);
                clearBtn.setTextColor(Color.parseColor("#FCA5A5"));
                clearBtn.setBackground(roundedBg("#2A1215", 12, "#7F1D1D"));
                clearBtn.setOnClickListener(v -> {
                    memoryManager.clearAllMemories();
                    Settings.ASK_MUSIC_MEMORY_SUMMARY.save("");
                    sumBody.setText("All personal memories cleared.");
                    refresh[0].run();
                });

                bottomBtns.addView(sumBtn, weightLp(1.5f, 0, 6));
                bottomBtns.addView(clearBtn, weightLp(1f, 0, 0));
                LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bbLp.topMargin = dp(14);
                contentBox.addView(bottomBtns, bbLp);
            }
        };
        refresh[0].run();

        sheet.setContentView(root);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sheet.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        sheet.show();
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
        inputBox.setHint(hasImage ? "Ask Morphe about this image..." : "Ask Morphe");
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
        if (pendingImageBar != null) {
            pendingImageBar.setVisibility(View.GONE);
        }
        updateSendButtonState();
    }

    private void renderEmptyState() {
        chatContainer.removeAllViews();
        emptyStateView = new LinearLayout(context);
        emptyStateView.setOrientation(LinearLayout.VERTICAL);
        emptyStateView.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyStateView.setPadding(dp(4), dp(12), dp(4), dp(8));

        View topFlex = new View(context);
        emptyStateView.addView(topFlex, new LinearLayout.LayoutParams(1, 0, 1f));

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
            setupBtn.setOnClickListener(v -> showQuickApiKeyDialog());
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = dp(16);
            emptyStateView.addView(setupBtn, bLp);
        }

        View midFlex = new View(context);
        emptyStateView.addView(midFlex, new LinearLayout.LayoutParams(1, 0, 1f));

        List<String> suggestions = buildPersonalizedWelcomeChips();
        for (String s : suggestions) {
            TextView chip = new TextView(context);
            chip.setText("✦  " + s);
            chip.setTextColor(Color.parseColor("#F5F3FF"));
            chip.setTextSize(14);
            chip.setPadding(dp(16), dp(12), dp(16), dp(12));
            chip.setBackground(roundedBg("#181523", 16, "#4C1D95"));
            chip.setOnClickListener(v -> {
                hapticTap(v);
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
                        st.displayText, st.plan, st.singleTrack, st.lyricsCard, raw, ""));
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
        String apiKey = GeminiPlaylistClient.getActiveApiKeyStatic();
        if (apiKey.isEmpty() && !GeminiPlaylistClient.isOpenAiMode()) {
            Toast.makeText(context, "Please set your API key first (Menu -> API Key)", Toast.LENGTH_LONG).show();
            showQuickApiKeyDialog();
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
        persistedTurns.add(new AskMusicMemoryManager.SavedTurn("user", userMessage, "", null, null, null));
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
                });
            } catch (Exception ex) {
                Logger.printException(() -> "Ask Music chat error", ex);
                mainHandler.post(() -> {
                    if (!dialog.isShowing()) return;
                    removeTypingIndicator();
                    addErrorBubble(ex.getMessage() == null ? "Failed to reach AI provider." : ex.getMessage());
                    isBusy = false;
                });
            }
        });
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
            memPill.setOnClickListener(v -> showMemoryPersonalizeDialog());
            LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpLp.bottomMargin = dp(10);
            chatContainer.addView(memPill, mpLp);
        }

        if (reply.lyricsCard != null) {
            chatContainer.addView(buildLyricsCard(reply.lyricsCard));
        }

        if (reply.singleTrack != null) {
            chatContainer.addView(buildSingleTrackCard(reply.singleTrack));
        } else if (reply.playlistPlan != null) {
            chatContainer.addView(buildYouTubeMusicCard(reply.playlistPlan));
        }
        scrollToBottom();
    }

    private View buildSingleTrackCard(PlaylistPlan.TrackSuggestion track) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg("#161221", 18, "#4C1D95"));
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(16);
        card.setLayoutParams(cardLp);

        LinearLayout tagRow = new LinearLayout(context);
        tagRow.setOrientation(LinearLayout.HORIZONTAL);
        tagRow.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(context);
        dot.setBackground(roundedBg("#EC4899", 5, null));
        tagRow.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

        TextView tagLabel = new TextView(context);
        tagLabel.setText("Single Track");
        tagLabel.setTextColor(Color.parseColor("#D8B4FE"));
        tagLabel.setTextSize(12);
        tagLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlLp.leftMargin = dp(8);
        tagRow.addView(tagLabel, tlLp);
        card.addView(tagRow);

        LinearLayout infoRow = new LinearLayout(context);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams irLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irLp.topMargin = dp(10);

        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(roundedBg("#271F3A", 12, null));
        cover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(track.getResolvedVideoId(), bmp -> {
            if (bmp != null) cover.setImageBitmap(bmp);
        });
        infoRow.addView(cover, new LinearLayout.LayoutParams(dp(64), dp(64)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(12);

        TextView titleTv = new TextView(context);
        titleTv.setText(track.getTitle());
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(titleTv);

        if (!track.getArtist().isEmpty()) {
            TextView artistTv = new TextView(context);
            artistTv.setText(track.getArtist());
            artistTv.setTextColor(Color.parseColor("#C4B5FD"));
            artistTv.setTextSize(13);
            artistTv.setMaxLines(1);
            artistTv.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(artistTv);
        }

        if (!track.getReason().isEmpty()) {
            TextView reasonTv = new TextView(context);
            reasonTv.setText(track.getReason());
            reasonTv.setTextColor(Color.parseColor("#A193B8"));
            reasonTv.setTextSize(11);
            reasonTv.setMaxLines(2);
            reasonTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(3);
            meta.addView(reasonTv, rLp);
        }

        infoRow.addView(meta, mLp);
        card.addView(infoRow, irLp);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(12);

        Button playBtn = new Button(context);
        playBtn.setText("▶ Play");
        playBtn.setAllCaps(false);
        playBtn.setTextSize(12);
        playBtn.setTextColor(Color.WHITE);
        GradientDrawable pg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        pg.setCornerRadius(dp(16));
        playBtn.setBackground(pg);
        playBtn.setOnClickListener(v -> {
            hapticTap(v);
            Toast.makeText(context, "Playing " + track.getTitle(), Toast.LENGTH_SHORT).show();
            executor.execute(() -> YouTubeMusicResolver.playSingleTrackInApp(context, track));
        });

        Button lyricsBtn = new Button(context);
        lyricsBtn.setText("Lyrics");
        lyricsBtn.setAllCaps(false);
        lyricsBtn.setTextSize(12);
        lyricsBtn.setTextColor(Color.WHITE);
        lyricsBtn.setBackground(roundedBg("#261D38", 16, "#6D28D9"));
        lyricsBtn.setOnClickListener(v -> {
            hapticTap(v);
            if (!isBusy) {
                sendMessage("Show lyrics and meaning of '" + track.getTitle() + "' by " + track.getArtist(), null, null);
            }
        });

        Button mixBtn = new Button(context);
        mixBtn.setText("✦ Similar Mix");
        mixBtn.setAllCaps(false);
        mixBtn.setTextSize(12);
        mixBtn.setTextColor(Color.WHITE);
        mixBtn.setBackground(roundedBg("#261D38", 16, "#6D28D9"));
        mixBtn.setOnClickListener(v -> {
            hapticTap(v);
            if (!isBusy) {
                sendMessage("Create a playable playlist inspired by '" + track.getTitle() + "' by " + track.getArtist(), null, null);
            }
        });

        actions.addView(playBtn, weightLp(1f, 0, 5));
        actions.addView(lyricsBtn, weightLp(0.95f, 2, 5));
        actions.addView(mixBtn, weightLp(1.25f, 2, 0));
        card.addView(actions, aLp);

        return card;
    }

    private View buildLyricsCard(AskMorpheLyricsBridge.LyricsCardData data) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg("#161221", 18, "#4C1D95"));
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(16);
        card.setLayoutParams(cardLp);

        LinearLayout srcRow = new LinearLayout(context);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        srcRow.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(context);
        dot.setBackground(roundedBg("#EC4899", 5, null));
        srcRow.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

        TextView srcLabel = new TextView(context);
        srcLabel.setText("Lyrics • " + data.provider);
        srcLabel.setTextColor(Color.parseColor("#D8B4FE"));
        srcLabel.setTextSize(12);
        srcLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slLp.leftMargin = dp(8);
        srcRow.addView(srcLabel, slLp);
        card.addView(srcRow);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hrLp.topMargin = dp(10);

        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(roundedBg("#271F3A", 10, null));
        cover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(data.videoId, bmp -> {
            if (bmp != null) cover.setImageBitmap(bmp);
        });
        headerRow.addView(cover, new LinearLayout.LayoutParams(dp(58), dp(58)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(12);

        TextView tTitle = new TextView(context);
        tTitle.setText(data.title);
        tTitle.setTextColor(Color.WHITE);
        tTitle.setTextSize(16);
        tTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tTitle.setMaxLines(2);
        tTitle.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(tTitle);

        if (!data.artist.isEmpty()) {
            TextView tArtist = new TextView(context);
            tArtist.setText(data.artist);
            tArtist.setTextColor(Color.parseColor("#C4B5FD"));
            tArtist.setTextSize(13);
            meta.addView(tArtist);
        }
        headerRow.addView(meta, mLp);
        card.addView(headerRow, hrLp);

        boolean hasMeaning = data.meaningText != null && !data.meaningText.isEmpty();
        final boolean[] showingMeaning = {data.showMeaningFirst && hasMeaning};

        LinearLayout tabRow = new LinearLayout(context);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(12);

        TextView tabLyrics = makeTabPill("Lyrics");
        TextView tabMeaning = makeTabPill("Meaning");
        tabRow.addView(tabLyrics, weightLp(1f, 0, 5));
        if (hasMeaning) {
            tabRow.addView(tabMeaning, weightLp(1f, 5, 0));
        }
        card.addView(tabRow, trLp);

        TextView bodyTv = new TextView(context);
        bodyTv.setTextColor(Color.parseColor("#F5F3FF"));
        bodyTv.setTextSize(13.5f);
        bodyTv.setLineSpacing(0, 1.32f);
        bodyTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        bodyTv.setBackground(roundedBg("#110D1B", 12, "#2E2247"));
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = dp(10);
        card.addView(bodyTv, btLp);

        TextView expandToggle = new TextView(context);
        expandToggle.setTextColor(Color.parseColor("#F472B6"));
        expandToggle.setTextSize(12);
        expandToggle.setGravity(Gravity.CENTER);
        expandToggle.setPadding(0, dp(8), 0, dp(4));
        card.addView(expandToggle);

        final boolean[] expanded = {false};
        Runnable refreshCardBody = () -> {
            styleTabPill(tabLyrics, !showingMeaning[0]);
            if (hasMeaning) styleTabPill(tabMeaning, showingMeaning[0]);

            String activeText = showingMeaning[0] ? data.meaningText : data.lyricsText;
            bodyTv.setText(activeText);
            if (expanded[0] || showingMeaning[0]) {
                bodyTv.setMaxLines(Integer.MAX_VALUE);
                bodyTv.setEllipsize(null);
            } else {
                bodyTv.setMaxLines(10);
                bodyTv.setEllipsize(TextUtils.TruncateAt.END);
            }

            if (showingMeaning[0]) {
                expandToggle.setVisibility(View.GONE);
            } else {
                expandToggle.setVisibility(View.VISIBLE);
                expandToggle.setText(expanded[0] ? "Show less ▴" : "Show full lyrics ▾");
            }
        };

        tabLyrics.setOnClickListener(v -> {
            showingMeaning[0] = false;
            refreshCardBody.run();
        });
        tabMeaning.setOnClickListener(v -> {
            showingMeaning[0] = true;
            refreshCardBody.run();
        });
        expandToggle.setOnClickListener(v -> {
            expanded[0] = !expanded[0];
            refreshCardBody.run();
        });
        refreshCardBody.run();

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(10);

        Button playBtn = new Button(context);
        playBtn.setText("▶ Play");
        playBtn.setAllCaps(false);
        playBtn.setTextSize(12);
        playBtn.setTextColor(Color.WHITE);
        GradientDrawable pg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        pg.setCornerRadius(dp(16));
        playBtn.setBackground(pg);
        playBtn.setOnClickListener(v -> {
            hapticTap(v);
            PlaylistPlan.TrackSuggestion ts = new PlaylistPlan.TrackSuggestion(
                    data.title, data.artist, data.title + " " + data.artist, "");
            if (data.videoId != null) ts.setResolvedVideoId(data.videoId);
            executor.execute(() -> YouTubeMusicResolver.playSingleTrackInApp(context, ts));
        });

        Button copyBtn = new Button(context);
        copyBtn.setText("Copy");
        copyBtn.setAllCaps(false);
        copyBtn.setTextSize(12);
        copyBtn.setTextColor(Color.WHITE);
        copyBtn.setBackground(roundedBg("#261D38", 16, "#6D28D9"));
        copyBtn.setOnClickListener(v -> {
            hapticTap(v);
            String toCopy = showingMeaning[0] && hasMeaning ? data.meaningText : data.lyricsText;
            copyToClipboard(data.title + " Lyrics", toCopy);
            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show();
        });

        Button similarBtn = new Button(context);
        similarBtn.setText("✦ Similar Vibe");
        similarBtn.setAllCaps(false);
        similarBtn.setTextSize(12);
        similarBtn.setTextColor(Color.WHITE);
        similarBtn.setBackground(roundedBg("#261D38", 16, "#6D28D9"));
        similarBtn.setOnClickListener(v -> {
            hapticTap(v);
            if (!isBusy) {
                sendMessage("Create a 12-song playable playlist matching the deep lyrical meaning and emotion of '"
                        + data.title + "' by " + data.artist, null, null);
            }
        });

        actions.addView(playBtn, weightLp(1f, 0, 5));
        actions.addView(copyBtn, weightLp(0.9f, 2, 5));
        actions.addView(similarBtn, weightLp(1.4f, 2, 0));
        card.addView(actions, aLp);

        return card;
    }

    private TextView makeTabPill(String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        return tv;
    }

    private void styleTabPill(TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#C4B5FD"));
        tv.setBackground(roundedBg(active ? "#6D28D9" : "#1D162B", 12, active ? "#EC4899" : "#3A2C59"));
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
            hapticTap(v);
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
        saveBtn.setOnClickListener(v -> {
            hapticTap(v);
            savePlaylistDual(plan);
        });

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
                hapticTap(v);
                Toast.makeText(context, "Playing " + track.getTitle(), Toast.LENGTH_SHORT).show();
                executor.execute(() -> YouTubeMusicResolver.playSingleTrackInApp(context, track));
            });
            row.setOnLongClickListener(v -> {
                hapticTap(v);
                if (!isBusy) {
                    sendMessage("Replace '" + track.getTitle() + "' by " + track.getArtist()
                            + " with another matching song", null, null);
                }
                return true;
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
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private void hapticTap(View v) {
        if (v != null) {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }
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
        tv.setText("Error: " + error);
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
