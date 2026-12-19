/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Dialog to replace a song, or to restore it.
 */
final class ReplacementDialog {
    private static final Set<String> LINK_HOSTS = Set.of("youtube.com", "www.youtube.com",
            "music.youtube.com", "m.youtube.com", "youtu.be");
    private static final long LOOKUP_TIMEOUT_MILLISECONDS = 12_000;

    private final Activity activity;
    private final String source;
    private final CustomDialog dialog;
    private final CharSequence okLabel;
    private final EditText input;
    private final ProgressBar progress;
    private final TextView status;
    private boolean busy;

    static void show(Activity activity, String source, String title) {
        new ReplacementDialog(activity, source, title).dialog.show();
    }

    private ReplacementDialog(Activity activity, String source, String title) {
        this.activity = activity;
        this.source = source;
        String saved = ReplacementMappings.target(source);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(4), 0, dp(4), dp(8));
        content.addView(text(str("morphe_music_replace_song_original"), 13));

        TextView titleView = text(title.isEmpty() ? source : title, 18);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(3);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setPadding(0, dp(4), 0, dp(4));
        content.addView(titleView);

        LinearLayout idRow = new LinearLayout(activity);
        idRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView idView = text(source, 14);
        idView.setTypeface(Typeface.MONOSPACE);
        idView.setTextIsSelectable(true);
        idRow.addView(idView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        idRow.addView(CustomDialog.createButton(activity, str("morphe_music_replace_song_copy_id"),
                () -> Utils.setClipboard(source)));
        content.addView(idRow);

        TextView label = text(str("morphe_music_replace_song_link"), 13);
        label.setPadding(0, dp(12), 0, dp(6));
        content.addView(label);
        input = CustomDialog.createEditText(activity);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(str("morphe_music_replace_song_link"));
        content.addView(input);

        LinearLayout feedback = new LinearLayout(activity);
        feedback.setGravity(Gravity.CENTER_VERTICAL);
        feedback.setPadding(0, dp(12), 0, 0);
        progress = new ProgressBar(activity);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ThemeUtils.getDialogTextColor()));
        progress.setVisibility(View.GONE);
        feedback.addView(progress, new LinearLayout.LayoutParams(dp(24), dp(24)));
        status = text("", 14);
        status.setPaddingRelative(dp(8), 0, 0, 0);
        feedback.addView(status, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        content.addView(feedback);

        var builder = new CustomDialog.Builder(activity)
                .setTitle(str(saved == null ? "morphe_music_replace_song" : "morphe_music_replace_song_edit"))
                .addContent(content)
                .setCancelButton()
                .setOkButton(() -> {});
        if (saved != null) {
            builder.setNeutralButton(str("morphe_music_replace_song_restore"), this::restore)
                    .keepOpenOnNeutralClick();
        }
        dialog = builder.build();
        okLabel = dialog.getOkButton().getText();
        dialog.getOkButton().setOnClickListener(view -> confirm());

        input.addTextChangedListener(new TextWatcher() {
            private boolean normalizing;

            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                if (normalizing) return;
                // Replace a pasted link with its video ID.
                String id = videoId(text.toString());
                if (id != null && !id.equals(text.toString())) {
                    normalizing = true;
                    input.setText(id);
                    input.setSelection(id.length());
                    normalizing = false;
                }
                validate();
            }
        });
        if (saved != null) input.setText(saved);
        validate();
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        return view;
    }

    /**
     * @return The video ID of a YouTube link or of a video ID, or null if it is neither.
     */
    @Nullable
    static String videoId(String input) {
        String text = input.trim();
        if (ReplacementMappings.isVideoId(text)) return text;
        try {
            URI uri = URI.create(text);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (host == null || !LINK_HOSTS.contains(host.toLowerCase(Locale.ROOT))
                    || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) return null;

            String path = uri.getRawPath();
            String id = null;
            if (host.equalsIgnoreCase("youtu.be")) {
                id = path.substring(1);
            } else if (path.startsWith("/shorts/")) {
                id = path.substring("/shorts/".length());
            } else if (path.equals("/watch") && uri.getRawQuery() != null) {
                for (String parameter : uri.getRawQuery().split("&")) {
                    if (parameter.startsWith("v=")) id = parameter.substring(2);
                }
            }
            return ReplacementMappings.isVideoId(id) ? id : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Nullable
    private String inputError(@Nullable String id) {
        if (id == null) return "morphe_music_replace_song_invalid_link";
        if (id.equals(source)) return "morphe_music_replace_song_same_original";
        return null;
    }

    private void validate() {
        String value = input.getText().toString();
        String id = videoId(value);
        String error = inputError(id);
        dialog.getOkButton().setText(id != null && id.equals(ReplacementMappings.target(source))
                ? str("morphe_music_replace_song_resync")
                : okLabel);
        input.setError(value.isEmpty() || error == null ? null : str(error));
        dialog.getOkButton().setEnabled(!busy && error == null);
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        input.setEnabled(!busy);
        if (dialog.getNeutralButton() != null) dialog.getNeutralButton().setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        validate();
    }

    private void restore() {
        if (busy) return;
        ReplacementMappings.remove(source);
        Utils.showToastShort(str("morphe_music_replace_song_restored"));
        dialog.dismiss();
    }

    private void confirm() {
        String target = videoId(input.getText().toString());
        if (busy || target == null || inputError(target) != null) return;

        setBusy(true);
        status.setText(str("morphe_music_replace_song_loading"));
        // Get the queue renderer of the target, which has all that is needed to show and play it.
        Utils.runOnBackgroundThread(() -> {
            byte[] renderer = null;
            try {
                renderer = AlbumRequests.getSongs(List.of(target), LOOKUP_TIMEOUT_MILLISECONDS).get(target);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not load the replacement song " + target, ex);
            }
            final byte[] result = renderer;
            Utils.runOnMainThread(() -> {
                if (!dialog.getDialog().isShowing() || activity.isDestroyed()) return;
                setBusy(false);
                if (!ManualSongReplacementPatch.enabled() || !ReplacementMappings.put(source, target, result)) {
                    status.setText(str("morphe_music_replace_song_unavailable"));
                    return;
                }
                Utils.showToastShort(str("morphe_music_replace_song_saved"));
                dialog.dismiss();
            });
        });
    }
}
