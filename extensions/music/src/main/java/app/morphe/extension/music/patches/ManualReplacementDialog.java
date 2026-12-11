package app.morphe.extension.music.patches;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

/** UI only: source comes from the exact native playlist row; verification uses the target queue renderer. */
final class ManualReplacementDialog {
    private final Activity activity;
    private final PlaylistTagsProto.Entry source;
    private final long revision;
    private final CustomDialog dialog;
    private final CharSequence confirmLabel;
    private final LinearLayout content;
    private final EditText input;
    private final ProgressBar progress;
    private final TextView status;
    // Preview keeps a weak reference. The attached dialog owns this callback until dismissed.
    private final Consumer<Boolean> completion = this::finish;
    private boolean normalizing, busy, completed;

    static void show(Activity activity, PlaylistTagsProto.Entry source, String title) {
        if (source != null) new ManualReplacementDialog(activity, source, title).dialog.show();
    }

    private ManualReplacementDialog(Activity activity, PlaylistTagsProto.Entry source, String title) {
        this.activity = activity;
        this.source = source;
        revision = PlaylistReplacement.editRevision.incrementAndGet();
        ReplacementPreview.cancel();
        String saved = PlaylistReplacement.mappings.get(source);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(4), 0, dp(4), dp(8));
        content.addView(text(str("morphe_music_replace_song_original"), 13));
        TextView originalTitle = text(title.isEmpty() ? str("morphe_music_replace_song_original") : title, 18);
        originalTitle.setTypeface(null, Typeface.BOLD);
        originalTitle.setMaxLines(3);
        originalTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        originalTitle.setPadding(0, dp(4), 0, dp(4));
        content.addView(originalTitle);

        LinearLayout identity = new LinearLayout(activity);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        TextView originalId = text(source.video(), 14);
        originalId.setTypeface(Typeface.MONOSPACE);
        originalId.setTextIsSelectable(true);
        identity.addView(originalId, new LinearLayout.LayoutParams(0, -2, 1));
        identity.addView(CustomDialog.createButton(activity, str("morphe_music_replace_song_copy_id"),
                () -> Utils.setClipboard(source.video())));
        content.addView(identity);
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
        feedback.addView(progress, new LinearLayout.LayoutParams(dp(24), dp(24)));
        status = text("", 14);
        status.setPaddingRelative(dp(8), 0, 0, 0);
        feedback.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        progress.setVisibility(View.GONE);
        content.addView(feedback);

        var builder = new CustomDialog.Builder(activity)
                .setTitle(str(saved == null ? "morphe_music_replace_song" : "morphe_music_replace_song_edit"))
                .addContent(content).setCancelButton().setOkButton(() -> {});
        if (saved != null) builder.setNeutralButton(str("morphe_music_replace_song_restore"), () -> {
            if (validSession() && !busy && !completed
                    && PlaylistReplacement.editRevision.compareAndSet(revision, revision + 1)) {
                PlaylistReplacement.mappings.remove(source);
                finish(true);
            }
        }).keepOpenOnNeutralClick();
        dialog = builder.build();
        confirmLabel = dialog.getOkButton().getText();
        dialog.getOkButton().setOnClickListener(view -> confirm());
        dialog.getDialog().setOnDismissListener(closed -> {
            content.animate().cancel();
            if (busy && revision == PlaylistReplacement.editRevision.get()) ReplacementPreview.cancel();
        });
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable text) {
                if (normalizing) return;
                String id = ManualQueue.id(text.toString());
                if (id != null && !id.equals(text.toString())) {
                    normalizing = true;
                    input.setText(id);
                    input.setSelection(id.length());
                    normalizing = false;
                    Logger.printInfo(() -> "Manual replacement paste: source=" + source.video() + " target=" + id);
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

    private boolean validSession() {
        return PlaylistReplacement.enabled() && revision == PlaylistReplacement.editRevision.get()
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private String error(String id) {
        return ManualQueue.inputError(id, source.video());
    }

    private void validate() {
        String value = input.getText().toString();
        String id = ManualQueue.id(value);
        String error = error(id);
        dialog.getOkButton().setText(id != null && id.equals(PlaylistReplacement.mappings.get(source))
                ? str("morphe_music_replace_song_resync") : confirmLabel);
        input.setError(value.isEmpty() || error == null ? null : str(error));
        dialog.getOkButton().setEnabled(!busy && !completed && error == null);
    }

    private void confirm() {
        if (!validSession()) { dialog.dismiss(); return; }
        if (busy || completed) return;
        String target = ManualQueue.id(input.getText().toString());
        if (error(target) != null) { validate(); return; }
        if (target.equals(PlaylistReplacement.mappings.activeTarget(source))) {
            PlaylistShelfBinding.refresh(source, target);
            finish(true);
            return;
        }
        Logger.printInfo(() -> "Manual replacement confirm: source=" + source.video() + " target=" + target);
        busy = true;
        input.setEnabled(false);
        dialog.getOkButton().setEnabled(false);
        if (dialog.getNeutralButton() != null) dialog.getNeutralButton().setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        status.setText(str("morphe_music_replace_song_loading"));
        ReplacementPreview.start(source, target, revision, completion);
    }

    private void finish(boolean success) {
        if (!dialog.getDialog().isShowing()) return;
        busy = false;
        progress.setVisibility(View.GONE);
        if (!success) {
            if (!validSession()) { dialog.dismiss(); return; }
            status.setText(str("morphe_music_replace_song_unavailable"));
            input.setEnabled(true);
            if (dialog.getNeutralButton() != null) dialog.getNeutralButton().setEnabled(true);
            validate();
            return;
        }
        completed = true;
        input.setEnabled(false);
        dialog.getOkButton().setEnabled(false);
        if (dialog.getNeutralButton() != null) dialog.getNeutralButton().setEnabled(false);
        status.setText(str(PlaylistReplacement.mappings.get(source) == null
                ? "morphe_music_replace_song_restored" : "morphe_music_replace_song_saved"));
        // Storage, native refresh and queue work have already run; only the closing UI animates.
        if (dialog.getDialog().getWindow() != null) dialog.getDialog().getWindow().setWindowAnimations(0);
        if (ValueAnimator.areAnimatorsEnabled())
            content.animate().alpha(0f).setDuration(180).withEndAction(dialog::dismiss).start();
        else dialog.dismiss();
    }
}
