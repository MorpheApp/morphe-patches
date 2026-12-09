package app.morphe.extension.music.settings.preference;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import app.morphe.extension.music.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class AskMusicConfigPreference extends Preference {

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
        scroll.setBackgroundColor(Color.parseColor("#121216"));

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(ctx);
        title.setText("Ask Music API Configuration");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        EditText geminiKeyInput = addField(ctx, root, "Gemini API Key (Google AI Studio)",
                Settings.ASK_MUSIC_GEMINI_API_KEY.get(), true);

        EditText geminiModelInput = addField(ctx, root, "Gemini Model",
                Settings.ASK_MUSIC_GEMINI_MODEL.get(), false);

        EditText ytApiKeyInput = addField(ctx, root, "YouTube Data API v3 Key (Optional)",
                Settings.ASK_MUSIC_YT_API_KEY.get(), true);

        EditText ytOAuthInput = addField(ctx, root, "YouTube OAuth Access Token (Optional, for YT sync)",
                Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get(), true);

        EditText ytPrivacyInput = addField(ctx, root, "YouTube Playlist Privacy (private / unlisted / public)",
                Settings.ASK_MUSIC_YT_PRIVACY.get(), false);

        Button saveBtn = new Button(ctx);
        saveBtn.setText("Save Configuration");
        saveBtn.setAllCaps(false);
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setBackground(roundedBg(ctx, "#6D28D9", 10, null));
        saveBtn.setOnClickListener(v -> {
            Settings.ASK_MUSIC_GEMINI_API_KEY.save(geminiKeyInput.getText().toString().trim());

            String model = geminiModelInput.getText().toString().trim();
            Settings.ASK_MUSIC_GEMINI_MODEL.save(model.isEmpty() ? "gemini-3.5-flash-lite" : model);

            Settings.ASK_MUSIC_YT_API_KEY.save(ytApiKeyInput.getText().toString().trim());
            Settings.ASK_MUSIC_YT_OAUTH_TOKEN.save(ytOAuthInput.getText().toString().trim());

            String privacy = ytPrivacyInput.getText().toString().trim().toLowerCase();
            if (!privacy.equals("public") && !privacy.equals("unlisted")) {
                privacy = "private";
            }
            Settings.ASK_MUSIC_YT_PRIVACY.save(privacy);

            Toast.makeText(ctx, "Ask Music API configuration saved", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(ctx, 16);
        root.addView(saveBtn, btnLp);

        dialog.setContentView(scroll);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private static EditText addField(Context ctx, LinearLayout root, String labelText, String currentVal, boolean secret) {
        TextView label = new TextView(ctx);
        label.setText(labelText);
        label.setTextColor(Color.parseColor("#E4E4E7"));
        label.setTextSize(12);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(ctx, 12);
        root.addView(label, llp);

        EditText et = new EditText(ctx);
        et.setText(currentVal);
        et.setTextColor(Color.WHITE);
        et.setTextSize(13);
        et.setSingleLine(true);
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(roundedBg(ctx, "#1B1B22", 8, "#3F3F46"));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(ctx, 4);
        root.addView(et, elp);
        return et;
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
