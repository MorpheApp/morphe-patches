package app.morphe.extension.music.patches.askmusic;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.music.settings.Settings;

public final class AskMusicPanelDialogs {

    public interface Host {
        void onModelOrThinkingChanged();
        void onApiKeySaved();
        void onMemoryUpdated();
    }

    private AskMusicPanelDialogs() {}

    public static void showThinkingEffortPicker(Context context, Host host) {
        String[] labels = {"Low (Ask Music)", "Medium (Plus)", "High (Pro)", "EH (Ultra)"};
        String[] keys = {"low", "medium", "high", "xhigh"};
        new AlertDialog.Builder(context)
                .setTitle("Thinking Effort")
                .setItems(labels, (d, which) -> {
                    Settings.ASK_MUSIC_THINKING_EFFORT.save(keys[which]);
                    host.onModelOrThinkingChanged();
                })
                .show();
    }

    public static void showModelPickerDialog(
            Context context,
            ExecutorService executor,
            Handler mainHandler,
            Host host) {

        Dialog picker = new Dialog(context);
        picker.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16));
        root.setBackground(roundedBg(context, "#12101B", 20, "#6D28D9"));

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
        searchInput.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        searchInput.setBackground(roundedBg(context, "#1B1728", 12, "#4C1D95"));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(context, 12);
        root.addView(searchInput, sLp);

        TextView statusTv = new TextView(context);
        statusTv.setText("Fetching models from provider...");
        statusTv.setTextColor(Color.parseColor("#C4B5FD"));
        statusTv.setTextSize(12);
        statusTv.setPadding(0, dp(context, 8), 0, dp(context, 6));
        root.addView(statusTv);

        ScrollView listScroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);
        root.addView(listScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 320)));

        Button cancelBtn = new Button(context);
        cancelBtn.setText("Cancel");
        cancelBtn.setAllCaps(false);
        cancelBtn.setTextColor(Color.WHITE);
        cancelBtn.setBackground(roundedBg(context, "#252036", 14, "#4C1D95"));
        cancelBtn.setOnClickListener(v -> picker.dismiss());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 42));
        cbLp.topMargin = dp(context, 10);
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
                row.setPadding(dp(context, 12), dp(context, 11), dp(context, 12), dp(context, 11));
                row.setOnClickListener(v -> {
                    saveModel(context, model, host);
                    picker.dismiss();
                });

                TextView check = new TextView(context);
                check.setText(selected ? "✓" : "");
                check.setTextColor(Color.parseColor("#F472B6"));
                check.setTextSize(15);
                check.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(check, new LinearLayout.LayoutParams(dp(context, 26), ViewGroup.LayoutParams.WRAP_CONTENT));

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
                customRow.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
                customRow.setOnClickListener(v -> {
                    saveModel(context, searchInput.getText().toString().trim(), host);
                    picker.dismiss();
                });
                listBox.addView(customRow);
            }
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderFiltered.run(); }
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
                    if (picker.isShowing()) statusTv.setText("Using preset list (" + ex.getMessage() + ")");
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

    private static void saveModel(Context context, String model, Host host) {
        if (GeminiPlaylistClient.isOpenAiMode()) {
            Settings.ASK_MUSIC_OPENAI_MODEL.save(model);
        } else {
            Settings.ASK_MUSIC_GEMINI_MODEL.save(model);
        }
        host.onModelOrThinkingChanged();
        Toast.makeText(context, "Model: " + model + " (history kept)", Toast.LENGTH_SHORT).show();
    }

    public static void showQuickApiKeyDialog(Context context, Host host) {
        Dialog cfg = new Dialog(context);
        cfg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 18));
        box.setBackground(roundedBg(context, "#161221", 18, "#7C3AED"));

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
        keyInput.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        keyInput.setBackground(roundedBg(context, "#0E0B14", 10, "#4C1D95"));
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.topMargin = dp(context, 12);
        box.addView(keyInput, kLp);

        Button saveBtn = new Button(context);
        saveBtn.setText("Save API Key");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        g.setCornerRadius(dp(context, 12));
        saveBtn.setBackground(g);
        saveBtn.setOnClickListener(v -> {
            String key = keyInput.getText().toString().trim();
            if (isOpenAi) Settings.ASK_MUSIC_OPENAI_API_KEY.save(key);
            else Settings.ASK_MUSIC_GEMINI_API_KEY.save(key);
            Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show();
            cfg.dismiss();
            host.onApiKeySaved();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(context, 14);
        box.addView(saveBtn, bLp);

        cfg.setContentView(box);
        if (cfg.getWindow() != null) {
            cfg.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cfg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        cfg.show();
    }

    public static void showMemoryPersonalizeDialog(
            Context context,
            AskMusicMemoryManager memoryManager,
            ExecutorService executor,
            Handler mainHandler,
            Host host) {

        Dialog sheet = new Dialog(context);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16));
        root.setBackground(roundedBg(context, "#141020", 18, "#7C3AED"));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdr = new TextView(context);
        hdr.setText("Memory Personalize");
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(19);
        hdr.setTypeface(Typeface.SERIF, Typeface.BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView xBtn = makeChip(context, "✕");
        xBtn.setOnClickListener(v -> sheet.dismiss());
        top.addView(xBtn);
        root.addView(top);

        LinearLayout sumCard = new LinearLayout(context);
        sumCard.setOrientation(LinearLayout.VERTICAL);
        sumCard.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        sumCard.setBackground(roundedBg(context, "#1F1733", 12, "#EC4899"));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = dp(context, 10);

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
        LinearLayout.LayoutParams scrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 310));
        scrLp.topMargin = dp(context, 10);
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
            addInput.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
            addInput.setBackground(roundedBg(context, "#0E0B14", 10, "#4C1D95"));
            addRow.addView(addInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button addBtn = new Button(context);
            addBtn.setText("Add");
            addBtn.setAllCaps(false);
            addBtn.setTextColor(Color.WHITE);
            addBtn.setBackground(roundedBg(context, "#9333EA", 10, null));
            addBtn.setOnClickListener(v -> {
                String txt = addInput.getText().toString().trim();
                if (!txt.isEmpty()) {
                    memoryManager.addMemory(txt);
                    addInput.setText("");
                    host.onMemoryUpdated();
                    refresh[0].run();
                }
            });
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 40));
            abLp.leftMargin = dp(context, 8);
            addRow.addView(addBtn, abLp);
            contentBox.addView(addRow);

            List<String> memories = memoryManager.getMemories();
            if (memories.isEmpty()) {
                TextView empty = new TextView(context);
                empty.setText("No personal memories saved yet.");
                empty.setTextColor(Color.parseColor("#A193B8"));
                empty.setTextSize(13);
                empty.setPadding(dp(context, 4), dp(context, 14), dp(context, 4), dp(context, 8));
                contentBox.addView(empty);
            } else {
                for (int i = memories.size() - 1; i >= 0; i--) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(context, 12), dp(context, 10), dp(context, 10), dp(context, 10));
                    row.setBackground(roundedBg(context, "#1D162B", 12, "#4C1D95"));

                    TextView tv = new TextView(context);
                    tv.setText("• " + memories.get(i));
                    tv.setTextColor(Color.parseColor("#F5F3FF"));
                    tv.setTextSize(13);
                    row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView del = makeChip(context, "✕");
                    del.setOnClickListener(v -> {
                        memoryManager.removeMemory(idx);
                        host.onMemoryUpdated();
                        refresh[0].run();
                    });
                    row.addView(del);

                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.topMargin = dp(context, 8);
                    contentBox.addView(row, rLp);
                }

                LinearLayout bottomBtns = new LinearLayout(context);
                bottomBtns.setOrientation(LinearLayout.HORIZONTAL);
                Button sumBtn = new Button(context);
                sumBtn.setText("Summarize Profile");
                sumBtn.setAllCaps(false);
                sumBtn.setTextColor(Color.WHITE);
                sumBtn.setBackground(roundedBg(context, "#6D28D9", 12, null));
                sumBtn.setOnClickListener(v -> {
                    sumBody.setText("Summarizing your profile...");
                    executor.execute(() -> {
                        try {
                            GeminiPlaylistClient client = new GeminiPlaylistClient();
                            String res = client.summarizeMemory(GeminiPlaylistClient.getActiveApiKeyStatic(), memories);
                            Settings.ASK_MUSIC_MEMORY_SUMMARY.save(res);
                            mainHandler.post(() -> {
                                if (sheet.isShowing()) {
                                    sumBody.setText(res);
                                    host.onMemoryUpdated();
                                }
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
                clearBtn.setBackground(roundedBg(context, "#2A1215", 12, "#7F1D1D"));
                clearBtn.setOnClickListener(v -> {
                    memoryManager.clearAllMemories();
                    Settings.ASK_MUSIC_MEMORY_SUMMARY.save("");
                    sumBody.setText("All personal memories cleared.");
                    host.onMemoryUpdated();
                    refresh[0].run();
                });

                bottomBtns.addView(sumBtn, weightLp(context, 1.5f, 0, 6));
                bottomBtns.addView(clearBtn, weightLp(context, 1f, 0, 0));
                LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bbLp.topMargin = dp(context, 14);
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

    private static TextView makeChip(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#F5F3FF"));
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8));
        tv.setBackground(roundedBg(context, "#1E1830", 12, "#4C1D95"));
        return tv;
    }

    private static LinearLayout.LayoutParams weightLp(Context context, float w, int lDp, int rDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.leftMargin = dp(context, lDp);
        lp.rightMargin = dp(context, rDp);
        return lp;
    }

    private static GradientDrawable roundedBg(Context context, String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(context, radiusDp));
        if (strokeHex != null) gd.setStroke(dp(context, 1), Color.parseColor(strokeHex));
        return gd;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
