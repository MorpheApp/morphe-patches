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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class AskMusicStudioDialog {

    private final Context context;
    private final String seedTrack;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private Dialog dialog;
    private LinearLayout rootContainer;
    private PlaylistRequest lastRequest;
    private PlaylistPlan currentPlan;

    public AskMusicStudioDialog(Context context, String seedTrack) {
        this.context = context;
        this.seedTrack = seedTrack == null ? "" : seedTrack.trim();
    }

    public void show() {
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(Color.parseColor("#121216"));

        rootContainer = new LinearLayout(context);
        rootContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        rootContainer.setPadding(pad, pad, pad, pad);
        scroll.addView(rootContainer);

        dialog.setContentView(scroll);
        dialog.setOnDismissListener(d -> executor.shutdownNow());

        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            dialog.getWindow().setBackgroundDrawable(roundedBg("#121216", 18, "#2A2A35"));
        }

        renderPromptMixer();
        dialog.show();
    }

    private void renderPromptMixer() {
        rootContainer.removeAllViews();

        TextView header = makeTitle("Ask Music Studio", "#FFFFFF", 20);
        rootContainer.addView(header);

        TextView sub = makeSubtitle("Describe your mood, curve & discovery style", "#A1A1AA", 12);
        rootContainer.addView(sub);

        if (!seedTrack.isEmpty()) {
            TextView seedBadge = new TextView(context);
            seedBadge.setText("Seed track: " + seedTrack);
            seedBadge.setTextColor(Color.parseColor("#C4B5FD"));
            seedBadge.setTextSize(12);
            seedBadge.setPadding(dp(10), dp(8), dp(10), dp(8));
            seedBadge.setBackground(roundedBg("#1E1B4B", 10, "#4C1D95"));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            rootContainer.addView(seedBadge, lp);
        }

        EditText promptInput = makeInput("e.g., Rainy night drive, 90s Sinhala classics, deep focus...");
        rootContainer.addView(promptInput, topMarginLp(12));

        // Quick Vibe Chips
        LinearLayout chipsRow = new LinearLayout(context);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] quickVibes = {"Night Drive", "Deep Focus", "Gym Pump", "Chill Acoustic"};
        for (String vibe : quickVibes) {
            TextView chip = new TextView(context);
            chip.setText(vibe);
            chip.setTextColor(Color.parseColor("#E4E4E7"));
            chip.setTextSize(11);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setBackground(roundedBg("#1F1F27", 14, "#3F3F46"));
            chip.setOnClickListener(v -> promptInput.setText(vibe + " playlist"));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(6);
            chipsRow.addView(chip, clp);
        }
        rootContainer.addView(chipsRow, topMarginLp(8));

        // Track count
        int defaultCount = Settings.ASK_MUSIC_DEFAULT_TRACK_COUNT.get();
        TextView countLabel = makeSubtitle("Tracks: " + defaultCount, "#E4E4E7", 13);
        rootContainer.addView(countLabel, topMarginLp(14));
        SeekBar countBar = new SeekBar(context);
        countBar.setMax(25); // 5..30
        countBar.setProgress(Math.max(0, Math.min(25, defaultCount - 5)));
        countBar.setOnSeekBarChangeListener(simpleSeekListener(p ->
                countLabel.setText("Tracks: " + (p + 5))));
        rootContainer.addView(countBar);

        // Energy slider
        TextView energyLabel = makeSubtitle("Energy: Balanced (50%)", "#E4E4E7", 13);
        rootContainer.addView(energyLabel, topMarginLp(10));
        SeekBar energyBar = new SeekBar(context);
        energyBar.setMax(100);
        energyBar.setProgress(50);
        energyBar.setOnSeekBarChangeListener(simpleSeekListener(p ->
                energyLabel.setText("Energy: " + p + "% (Chill ↔ High)")));
        rootContainer.addView(energyBar);

        // Discovery slider
        TextView discoveryLabel = makeSubtitle("Discovery: 40% (Hits ↔ Hidden Gems)", "#E4E4E7", 13);
        rootContainer.addView(discoveryLabel, topMarginLp(10));
        SeekBar discoveryBar = new SeekBar(context);
        discoveryBar.setMax(100);
        discoveryBar.setProgress(40);
        discoveryBar.setOnSeekBarChangeListener(simpleSeekListener(p ->
                discoveryLabel.setText("Discovery: " + p + "% (Hits ↔ Hidden Gems)")));
        rootContainer.addView(discoveryBar);

        // Mood curve spinner
        rootContainer.addView(makeSubtitle("Mood Progression Curve", "#E4E4E7", 13), topMarginLp(12));
        Spinner curveSpinner = new Spinner(context);
        ArrayAdapter<PlaylistRequest.MoodCurve> curveAdapter = new ArrayAdapter<>(
                context, android.R.layout.simple_spinner_dropdown_item,
                PlaylistRequest.MoodCurve.values());
        curveSpinner.setAdapter(curveAdapter);
        rootContainer.addView(curveSpinner, topMarginLp(4));

        // Avoid rules
        EditText avoidInput = makeInput("Avoid (optional): e.g., No remixes, no live versions");
        rootContainer.addView(avoidInput, topMarginLp(10));

        // Generate button
        Button generateBtn = makeActionButton("Generate Blueprint ✨", "#6D28D9", "#FFFFFF");
        generateBtn.setOnClickListener(v -> {
            try {
                PlaylistRequest req = new PlaylistRequest.Builder(promptInput.getText().toString())
                        .trackCount(countBar.getProgress() + 5)
                        .energyLevel(energyBar.getProgress())
                        .discoveryRatio(discoveryBar.getProgress())
                        .moodCurve((PlaylistRequest.MoodCurve) curveSpinner.getSelectedItem())
                        .avoidRules(avoidInput.getText().toString())
                        .seedTrack(seedTrack)
                        .build();
                lastRequest = req;
                runGeneration(req);
            } catch (Exception ex) {
                toast(ex.getMessage());
            }
        });
        rootContainer.addView(generateBtn, topMarginLp(16));
    }

    private void runGeneration(PlaylistRequest request) {
        showLoading("Curating your playlist with Gemini...");
        String apiKey = Settings.ASK_MUSIC_GEMINI_API_KEY.get();
        String model = Settings.ASK_MUSIC_GEMINI_MODEL.get();

        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient(model);
                PlaylistPlan plan = client.generatePlaylist(apiKey, request);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        currentPlan = plan;
                        renderBlueprintDeck();
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "Ask Music generation failed", ex);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        toast("Error: " + ex.getMessage());
                        renderPromptMixer();
                    }
                });
            }
        });
    }

    private void renderBlueprintDeck() {
        rootContainer.removeAllViews();

        // Dynamic accent banner
        LinearLayout banner = new LinearLayout(context);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(14), dp(14), dp(14), dp(14));
        banner.setBackground(roundedBg(currentPlan.getAccentColorHex(), 12, "#FFFFFF33"));
        banner.addView(makeTitle(currentPlan.getTitle(), "#FFFFFF", 18));
        banner.addView(makeSubtitle(currentPlan.getDescription(), "#F4F4F5", 12));
        rootContainer.addView(banner);

        List<PlaylistPlan.TrackSuggestion> tracks = currentPlan.getTracks();
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            PlaylistPlan.TrackSuggestion track = tracks.get(i);

            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(roundedBg("#1B1B22", 10, track.isLocked() ? "#8B5CF6" : "#27272A"));

            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout infoCol = new LinearLayout(context);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoCol.addView(makeTitle((i + 1) + ". " + track.getTitle(), "#FFFFFF", 14));
            infoCol.addView(makeSubtitle(track.getArtist(), "#A1A1AA", 12));
            topRow.addView(infoCol, infoLp);

            Button lockBtn = makeSmallChipButton(track.isLocked() ? "🔒" : "🔓");
            lockBtn.setOnClickListener(v -> {
                track.setLocked(!track.isLocked());
                renderBlueprintDeck();
            });
            topRow.addView(lockBtn);

            Button swapBtn = makeSmallChipButton("↻");
            swapBtn.setOnClickListener(v -> swapSingleTrack(index));
            LinearLayout.LayoutParams swapLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swapLp.leftMargin = dp(6);
            topRow.addView(swapBtn, swapLp);

            card.addView(topRow);
            if (!track.getReason().isEmpty()) {
                card.addView(makeSubtitle("💡 " + track.getReason(), "#C4B5FD", 11), topMarginLp(4));
            }
            rootContainer.addView(card, topMarginLp(8));
        }

        // Remix unlocked + Edit Prompt row
        LinearLayout remixRow = new LinearLayout(context);
        remixRow.setOrientation(LinearLayout.HORIZONTAL);
        Button backBtn = makeActionButton("← Edit", "#27272A", "#FFFFFF");
        backBtn.setOnClickListener(v -> renderPromptMixer());
        Button remixBtn = makeActionButton("Remix Unlocked 🎲", "#3B0764", "#E9D5FF");
        remixBtn.setOnClickListener(v -> remixUnlocked());
        remixRow.addView(backBtn, weightLp(1f, 0, 6));
        remixRow.addView(remixBtn, weightLp(2f, 0, 0));
        rootContainer.addView(remixRow, topMarginLp(14));

        // Dual Save Buttons
        LinearLayout saveRow = new LinearLayout(context);
        saveRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saveLocalBtn = makeActionButton("Save Local + M3U 💾", "#065F46", "#FFFFFF");
        saveLocalBtn.setOnClickListener(v -> saveLocally());
        Button saveYtBtn = makeActionButton("Save to YouTube ▶", "#B91C1C", "#FFFFFF");
        saveYtBtn.setOnClickListener(v -> saveToYouTube());
        saveRow.addView(saveLocalBtn, weightLp(1f, 0, 6));
        saveRow.addView(saveYtBtn, weightLp(1f, 0, 0));
        rootContainer.addView(saveRow, topMarginLp(8));
    }

    private void swapSingleTrack(int index) {
        showLoading("Finding a better track for #" + (index + 1) + "...");
        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient(Settings.ASK_MUSIC_GEMINI_MODEL.get());
                PlaylistPlan updated = client.replaceSingleTrack(
                        Settings.ASK_MUSIC_GEMINI_API_KEY.get(), lastRequest, currentPlan, index);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        currentPlan = updated;
                        renderBlueprintDeck();
                    }
                });
            } catch (Exception ex) {
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        toast("Swap failed: " + ex.getMessage());
                        renderBlueprintDeck();
                    }
                });
            }
        });
    }

    private void remixUnlocked() {
        showLoading("Remixing unlocked tracks...");
        executor.execute(() -> {
            try {
                GeminiPlaylistClient client = new GeminiPlaylistClient(Settings.ASK_MUSIC_GEMINI_MODEL.get());
                PlaylistPlan updated = client.remixUnlockedTracks(
                        Settings.ASK_MUSIC_GEMINI_API_KEY.get(), lastRequest, currentPlan);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        currentPlan = updated;
                        renderBlueprintDeck();
                    }
                });
            } catch (Exception ex) {
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        toast("Remix failed: " + ex.getMessage());
                        renderBlueprintDeck();
                    }
                });
            }
        });
    }

    private void saveLocally() {
        executor.execute(() -> {
            try {
                LocalPlaylistAdapter local = new LocalPlaylistAdapter(context.getFilesDir());
                String id = local.savePlaylist(currentPlan);
                String m3u = local.exportAsM3U(currentPlan);
                mainHandler.post(() -> {
                    ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Ask Music M3U", m3u));
                    }
                    toast("Saved locally (" + id + ") & M3U copied to clipboard!");
                });
            } catch (Exception ex) {
                mainHandler.post(() -> toast("Local save failed: " + ex.getMessage()));
            }
        });
    }

    private void saveToYouTube() {
        showLoading("Matching tracks & saving to YouTube...");
        executor.execute(() -> {
            try {
                YouTubeDataApiAdapter yt = new YouTubeDataApiAdapter(
                        Settings.ASK_MUSIC_YT_API_KEY.get(),
                        Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get(),
                        Settings.ASK_MUSIC_YT_PRIVACY.get()
                );
                String playlistId = yt.savePlaylist(currentPlan);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        toast("Saved to YouTube! Playlist ID: " + playlistId);
                        dialog.dismiss();
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "YouTube save failed", ex);
                mainHandler.post(() -> {
                    if (dialog.isShowing()) {
                        toast("YouTube Save Error: " + ex.getMessage());
                        renderBlueprintDeck();
                    }
                });
            }
        });
    }

    private void showLoading(String message) {
        rootContainer.removeAllViews();
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(20), dp(40), dp(20), dp(40));
        box.addView(new ProgressBar(context));
        TextView tv = makeSubtitle(message, "#E4E4E7", 14);
        tv.setGravity(Gravity.CENTER);
        box.addView(tv, topMarginLp(12));
        rootContainer.addView(box);
    }

    private TextView makeTitle(String text, String colorHex, int sp) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(colorHex));
        tv.setTextSize(sp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeSubtitle(String text, String colorHex, int sp) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(colorHex));
        tv.setTextSize(sp);
        return tv;
    }

    private EditText makeInput(String hint) {
        EditText et = new EditText(context);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#71717A"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(14);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundedBg("#1B1B22", 10, "#3F3F46"));
        return et;
    }

    private Button makeActionButton(String label, String bgHex, String textHex) {
        Button b = new Button(context);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(textHex));
        b.setBackground(roundedBg(bgHex, 10, null));
        return b;
    }

    private Button makeSmallChipButton(String label) {
        Button b = new Button(context);
        b.setText(label);
        b.setTextSize(14);
        b.setMinWidth(dp(38));
        b.setMinimumWidth(dp(38));
        b.setMinHeight(dp(36));
        b.setMinimumHeight(dp(36));
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        b.setTextColor(Color.WHITE);
        b.setBackground(roundedBg("#27272A", 8, "#3F3F46"));
        return b;
    }

    private GradientDrawable roundedBg(String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(radiusDp));
        if (strokeHex != null) {
            gd.setStroke(dp(1), Color.parseColor(strokeHex));
        }
        return gd;
    }

    private LinearLayout.LayoutParams topMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.leftMargin = dp(leftDp);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    private SeekBar.OnSeekBarChangeListener simpleSeekListener(java.util.function.IntConsumer onProgress) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                onProgress.accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
    }
}
