package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class AskMusicConfigPreference extends Preference {

    private static final String[][] PRESETS = {
            {"OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"},
            {"Google Gemini (OpenAI)", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-3.5-flash-lite"},
            {"Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile"},
            {"OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "google/gemini-2.5-flash"},
            {"DeepSeek", "https://api.deepseek.com/chat/completions", "deepseek-chat"},
            {"Anthropic (OpenAI Compat)", "https://api.anthropic.com/v1/chat/completions", "claude-sonnet-4-5"}
    };

    public AskMusicConfigPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public AskMusicConfigPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public AskMusicConfigPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AskMusicConfigPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        Context ctx = getContext();
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(Color.parseColor("#111015"));

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(ctx);
        title.setText("Ask Music AI Provider");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        // Provider Switcher: Gemini Native vs OpenAI Compatible
        LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(ctx, 14);

        final String[] activeMode = {
                "openai".equalsIgnoreCase(Settings.ASK_MUSIC_PROVIDER_MODE.get()) ? "openai" : "gemini"
        };

        TextView geminiTab = makeModeTab(ctx, "Gemini Native");
        TextView openaiTab = makeModeTab(ctx, "OpenAI Compatible");
        modeRow.addView(geminiTab, weightLp(ctx, 1f, 0, 5));
        modeRow.addView(openaiTab, weightLp(ctx, 1f, 5, 0));
        root.addView(modeRow, mrLp);

        // Gemini Native Section
        LinearLayout geminiSection = new LinearLayout(ctx);
        geminiSection.setOrientation(LinearLayout.VERTICAL);
        EditText geminiKeyInput = addField(ctx, geminiSection, "Gemini API Key (Google AI Studio)",
                Settings.ASK_MUSIC_GEMINI_API_KEY.get(), true, false);
        EditText geminiModelInput = addField(ctx, geminiSection, "Default Gemini Model",
                Settings.ASK_MUSIC_GEMINI_MODEL.get(), false, false);
        root.addView(geminiSection);

        // OpenAI Compatible Section
        LinearLayout openaiSection = new LinearLayout(ctx);
        openaiSection.setOrientation(LinearLayout.VERTICAL);

        TextView urlLabel = makeLabel(ctx, "Base URL");
        openaiSection.addView(urlLabel, topLp(ctx, 12));
        LinearLayout urlRow = new LinearLayout(ctx);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText baseUrlInput = new EditText(ctx);
        baseUrlInput.setText(Settings.ASK_MUSIC_OPENAI_BASE_URL.get());
        baseUrlInput.setTextColor(Color.WHITE);
        baseUrlInput.setTextSize(13);
        baseUrlInput.setSingleLine(true);
        baseUrlInput.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        baseUrlInput.setBackground(roundedBg(ctx, "#1B1B22", 12, "#343440"));
        urlRow.addView(baseUrlInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        EditText openaiKeyInput = addField(ctx, openaiSection, "API key (optional)",
                Settings.ASK_MUSIC_OPENAI_API_KEY.get(), true, false);
        EditText openaiModelInput = addField(ctx, openaiSection, "Model",
                Settings.ASK_MUSIC_OPENAI_MODEL.get(), false, false);

        TextView presetBtn = new TextView(ctx);
        presetBtn.setText("▾");
        presetBtn.setTextColor(Color.WHITE);
        presetBtn.setTextSize(16);
        presetBtn.setGravity(Gravity.CENTER);
        presetBtn.setBackground(roundedBg(ctx, "#25252E", 18, "#3F3F4C"));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        pbLp.leftMargin = dp(8);
        presetBtn.setOnClickListener(v -> {
            String[] names = new String[PRESETS.length];
            for (int i = 0; i < PRESETS.length; i++) names[i] = PRESETS[i][0];
            new AlertDialog.Builder(ctx)
                    .setTitle("Service Presets")
                    .setItems(names, (d, which) -> {
                        baseUrlInput.setText(PRESETS[which][1]);
                        openaiModelInput.setText(PRESETS[which][2]);
                    })
                    .show();
        });
        urlRow.addView(presetBtn, pbLp);
        // Insert urlRow right after urlLabel (index 1)
        openaiSection.addView(urlRow, 1, topLp(ctx, 4));

        EditText extraHeadersInput = addField(ctx, openaiSection, "Extra request headers (optional JSON)",
                Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get(), false, true);
        extraHeadersInput.setHint("e.g. {\"api-key\": \"abc\"}");

        EditText extraBodyInput = addField(ctx, openaiSection, "Extra request body (optional JSON)",
                Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.get(), false, true);
        extraBodyInput.setHint("e.g. {\"temperature\": 0.3}");

        root.addView(openaiSection);

        // Test Connection Row
        LinearLayout testRow = new LinearLayout(ctx);
        testRow.setOrientation(LinearLayout.HORIZONTAL);
        testRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView testBtn = new TextView(ctx);
        testBtn.setText("▶");
        testBtn.setTextColor(Color.WHITE);
        testBtn.setTextSize(13);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setBackground(roundedBg(ctx, "#25252E", 18, "#4C1D95"));
        testRow.addView(testBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        TextView testStatus = new TextView(ctx);
        testStatus.setText("Tap ▶ to test connection");
        testStatus.setTextColor(Color.parseColor("#A1A1AA"));
        testStatus.setTextSize(12);
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tsLp.leftMargin = dp(10);
        testRow.addView(testStatus, tsLp);
        root.addView(testRow, topLp(ctx, 14));

        testBtn.setOnClickListener(v -> {
            testStatus.setText("Testing connection...");
            testStatus.setTextColor(Color.parseColor("#C4B5FD"));
            String mode = activeMode[0];
            String gKey = geminiKeyInput.getText().toString().trim();
            String oUrl = baseUrlInput.getText().toString().trim();
            String oKey = openaiKeyInput.getText().toString().trim();
            String oHeaders = extraHeadersInput.getText().toString().trim();
            Handler main = new Handler(Looper.getMainLooper());
            Executors.newSingleThreadExecutor().execute(() -> {
                String res = runConnectionTest(mode, gKey, oUrl, oKey, oHeaders);
                main.post(() -> {
                    boolean ok = res.startsWith("OK:");
                    testStatus.setText(res);
                    testStatus.setTextColor(Color.parseColor(ok ? "#86EFAC" : "#FCA5A5"));
                });
            });
        });

        // Optional YouTube Data API v3 Section
        TextView ytHeader = makeLabel(ctx, "Optional: YouTube Account Sync (Data API v3)");
        ytHeader.setTextColor(Color.parseColor("#D8B4FE"));
        root.addView(ytHeader, topLp(ctx, 18));

        EditText ytApiKeyInput = addField(ctx, root, "YouTube Data API v3 Key",
                Settings.ASK_MUSIC_YT_API_KEY.get(), true, false);
        EditText ytOAuthInput = addField(ctx, root, "YouTube OAuth Access Token",
                Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get(), true, false);
        EditText ytPrivacyInput = addField(ctx, root, "YouTube Playlist Privacy (private / unlisted / public)",
                Settings.ASK_MUSIC_YT_PRIVACY.get(), false, false);

        Runnable updateModeUi = () -> {
            boolean isOpenAi = "openai".equals(activeMode[0]);
            styleTab(ctx, geminiTab, !isOpenAi);
            styleTab(ctx, openaiTab, isOpenAi);
            geminiSection.setVisibility(isOpenAi ? View.GONE : View.VISIBLE);
            openaiSection.setVisibility(isOpenAi ? View.VISIBLE : View.GONE);
        };
        geminiTab.setOnClickListener(v -> { activeMode[0] = "gemini"; updateModeUi.run(); });
        openaiTab.setOnClickListener(v -> { activeMode[0] = "openai"; updateModeUi.run(); });
        updateModeUi.run();

        Button saveBtn = new Button(ctx);
        saveBtn.setText("Save Configuration");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        grad.setCornerRadius(dp(ctx, 14));
        saveBtn.setBackground(grad);
        saveBtn.setOnClickListener(v -> {
            String headersStr = extraHeadersInput.getText().toString().trim();
            String bodyStr = extraBodyInput.getText().toString().trim();
            if (!isValidJsonObjectOrEmpty(headersStr) || !isValidJsonObjectOrEmpty(bodyStr)) {
                Toast.makeText(ctx, "Extra headers and extra body must be valid JSON objects.", Toast.LENGTH_LONG).show();
                return;
            }

            Settings.ASK_MUSIC_PROVIDER_MODE.save(activeMode[0]);
            Settings.ASK_MUSIC_GEMINI_API_KEY.save(geminiKeyInput.getText().toString().trim());
            String gm = geminiModelInput.getText().toString().trim();
            Settings.ASK_MUSIC_GEMINI_MODEL.save(gm.isEmpty() ? "gemini-3.5-flash-lite" : gm);

            String bUrl = baseUrlInput.getText().toString().trim();
            Settings.ASK_MUSIC_OPENAI_BASE_URL.save(bUrl.isEmpty() ? "https://api.openai.com/v1/chat/completions" : bUrl);
            Settings.ASK_MUSIC_OPENAI_API_KEY.save(openaiKeyInput.getText().toString().trim());
            String om = openaiModelInput.getText().toString().trim();
            Settings.ASK_MUSIC_OPENAI_MODEL.save(om.isEmpty() ? "gpt-4o-mini" : om);
            Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.save(headersStr);
            Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.save(bodyStr);

            Settings.ASK_MUSIC_YT_API_KEY.save(ytApiKeyInput.getText().toString().trim());
            Settings.ASK_MUSIC_YT_OAUTH_TOKEN.save(ytOAuthInput.getText().toString().trim());
            String privacy = ytPrivacyInput.getText().toString().trim().toLowerCase();
            if (!privacy.equals("public") && !privacy.equals("unlisted")) privacy = "private";
            Settings.ASK_MUSIC_YT_PRIVACY.save(privacy);

            Toast.makeText(ctx, "Ask Music provider settings saved!", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        root.addView(saveBtn, topLp(ctx, 18));

        dialog.setContentView(scroll);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private static String runConnectionTest(String mode, String geminiKey, String baseUrl, String openaiKey, String extraHeaders) {
        HttpURLConnection conn = null;
        try {
            if ("gemini".equals(mode)) {
                if (geminiKey.isEmpty()) return "Missing Gemini API key";
                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=5");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("x-goog-api-key", geminiKey);
            } else {
                String modelsUrl = toModelsUrl(baseUrl);
                URL url = new URL(modelsUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                if (!openaiKey.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + openaiKey);
                }
                if (!extraHeaders.isEmpty()) {
                    JSONObject hdrs = new JSONObject(extraHeaders);
                    Iterator<String> keys = hdrs.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        String val = hdrs.optString(k, "");
                        if (!val.isEmpty()) conn.setRequestProperty(k, val);
                    }
                }
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                return "OK: Connected! (" + code + ")";
            }
            InputStream err = conn.getErrorStream();
            String msg = readAll(err);
            return "Failed (" + code + "): " + (msg.length() > 100 ? msg.substring(0, 100) : msg);
        } catch (Exception ex) {
            return "Error: " + ex.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String toModelsUrl(String chatUrl) {
        String u = chatUrl == null ? "" : chatUrl.trim();
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/models";
        }
        if (u.endsWith("/")) {
            return u + "models";
        }
        return u + "/models";
    }

    private static boolean isValidJsonObjectOrEmpty(String s) {
        if (s == null || s.trim().isEmpty()) return true;
        try {
            new JSONObject(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String readAll(InputStream is) {
        if (is == null) return "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static TextView makeModeTab(Context ctx, String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));
        return tv;
    }

    private static void styleTab(Context ctx, TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#A1A1AA"));
        tv.setBackground(roundedBg(ctx, active ? "#6D28D9" : "#1B1B22", 12, active ? "#EC4899" : "#343440"));
    }

    private static TextView makeLabel(Context ctx, String text) {
        TextView label = new TextView(ctx);
        label.setText(text);
        label.setTextColor(Color.parseColor("#E4E4E7"));
        label.setTextSize(12);
        return label;
    }

    private static EditText addField(Context ctx, LinearLayout root, String labelText, String currentVal,
                                     boolean secret, boolean multiline) {
        root.addView(makeLabel(ctx, labelText), topLp(ctx, 12));
        EditText et = new EditText(ctx);
        et.setText(currentVal);
        et.setHintTextColor(Color.parseColor("#71717A"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(13);
        et.setSingleLine(!multiline);
        if (multiline) {
            et.setMinLines(2);
            et.setMaxLines(4);
        }
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(roundedBg(ctx, "#1B1B22", 12, "#343440"));
        root.addView(et, topLp(ctx, 4));
        return et;
    }

    private static LinearLayout.LayoutParams topLp(Context ctx, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topDp);
        return lp;
    }

    private static LinearLayout.LayoutParams weightLp(Context ctx, float w, int lDp, int rDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.leftMargin = dp(ctx, lDp);
        lp.rightMargin = dp(ctx, rDp);
        return lp;
    }

    private static GradientDrawable roundedBg(Context ctx, String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeHex != null) {
            gd.setStroke(dp(ctx, 1), Color.parseColor(strokeHex));
        }
        return gd;
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
