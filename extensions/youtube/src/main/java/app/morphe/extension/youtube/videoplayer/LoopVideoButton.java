/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TimestampInput;
import app.morphe.extension.youtube.patches.LoopVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class LoopVideoButton {

    private static WeakReference<ImageView> buttonRef = new WeakReference<>(null);

    private static final int LOOP_VIDEO_ON = PlayerIcons.id("morphe_loop_video_button_on");
    private static final int LOOP_VIDEO_OFF = PlayerIcons.id("morphe_loop_video_button_off");
    private static final int LOOP_VIDEO_RANGE = PlayerIcons.id("morphe_loop_video_button_range");
    private static final String videoRangeInvalidTimeStringName =
            "morphe_loop_video_range_invalid_time";

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            buttonRef = new WeakReference<>(PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.LOOP_VIDEO,
                    Settings.LOOP_VIDEO_BUTTON::get,
                    LoopVideoButton::handleShortClick,
                    v -> {
                        showRangeDialog(v.getContext());
                        return true;
                    }
            ));
            updateButtonIcon();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    public static void setLoopButton(boolean newState) {
        Settings.LOOP_VIDEO.save(newState);

        if (!newState) {
            LoopVideoPatch.clearRange();
        }
    }

    /**
     * Injection point.
     */
    public static void resetLoopButton() {
        if (Settings.LOOP_VIDEO_BUTTON.get() && Settings.DO_NOT_REMEMBER_LOOP_VIDEO.get()) {
            setLoopButton(false);
        }
        updateButtonIcon();
    }



    /**
     * Short click: toggle loop on/off. Turning off also clears any active range.
     */
    private static void handleShortClick(View buttonView) {
        Utils.verifyOnMainThread();

        toggleLoopState();
        animateButtonTransition(buttonView);
    }

    /**
     * Toggles the loop from outside the button, such as from the launcher of the hold gesture.
     */
    public static void toggleLoop() {
        toggleLoopState();
        updateButtonIcon();
    }

    private static void toggleLoopState() {
        final boolean newState = !Settings.LOOP_VIDEO.get();
        setLoopButton(newState);

        Utils.showSnackbarShort(str(newState
                ? "morphe_loop_video_button_toast_on"
                : "morphe_loop_video_button_toast_off"));
    }

    /**
     * Long click: open dialog to configure loop range.
     */
    private static void showRangeDialog(Context context) {
        try {
            final long currentTime = VideoInformation.getVideoTime();
            final long videoLength = VideoInformation.getVideoLength();

            final boolean rangeActive = LoopVideoPatch.isRangeActive();
            final String startPrefill = rangeActive
                    ? MediaTime.format(LoopVideoPatch.rangeStartMs)
                    : (currentTime > 0 ? MediaTime.format(currentTime) : "");
            final String endPrefill = rangeActive
                    ? MediaTime.format(LoopVideoPatch.rangeEndMs)
                    : "";

            final EditText startField = TimestampInput.create(context,
                    str("morphe_loop_video_range_hint_start"),
                    startPrefill);

            final EditText endField = TimestampInput.create(context,
                    str("morphe_loop_video_range_hint_end"),
                    endPrefill);

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_loop_video_range_dialog_title"))
                    .setOkButton(str("morphe_set"), () -> applyRange(startField.getText().toString(),
                            endField.getText().toString(), videoLength))
                    .setCancelButton(() -> { /* dismiss only */ })
                    .setNeutralButton(str("morphe_settings_clear"), () -> {
                        LoopVideoPatch.clearRange();
                        Settings.LOOP_VIDEO.save(false);
                        onRangeCleared();
                    })
                    .build();

            Dialog dialog = customDialog.getDialog();
            customDialog.addContent(buildFieldsLayout(context, startField, endField));

            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showRangeDialog failure", ex);
        }
    }

    private static void applyRange(String startInput, String endInput, long videoLengthMs) {
        final boolean startIsVideoStart = startInput.trim().isEmpty();
        boolean endIsVideoEnd = endInput.trim().isEmpty();
        final long startMs = startIsVideoStart ? 0 : MediaTime.parse(startInput);
        // Without both times there is no range to loop.
        if (startMs < 0 || (startIsVideoStart && endIsVideoEnd)) {
            Utils.showSnackbarShort(str(videoRangeInvalidTimeStringName));
            return;
        }

        final long endMs;
        if (endIsVideoEnd) {
            if (videoLengthMs <= 0) {
                Utils.showSnackbarShort(str(videoRangeInvalidTimeStringName));
                return;
            }
            endMs = videoLengthMs;
        } else {
            final long parsed = MediaTime.parse(endInput);
            if (parsed < 0) {
                Utils.showSnackbarShort(str(videoRangeInvalidTimeStringName));
                return;
            }
            if (videoLengthMs > 0 && parsed >= videoLengthMs) {
                endMs = videoLengthMs;
                endIsVideoEnd = true;
            } else {
                endMs = parsed;
            }
        }

        if (endMs <= startMs) {
            Utils.showSnackbarShort(str(videoRangeInvalidTimeStringName));
            return;
        }

        // Resets the loop range state, if set, to avoid possible errors
        if (!LoopVideoPatch.rangeVideoId.isEmpty()) {
            setLoopButton(false);
        }

        LoopVideoPatch.setRange(startMs, endMs, endIsVideoEnd);
        Settings.LOOP_VIDEO.save(true);
        Utils.showSnackbarShort(str("morphe_loop_video_range_toast_on",
                MediaTime.format(startMs), MediaTime.format(endMs)));
        updateButtonIcon();
    }

    private static int getTargetIcon() {
        if (!Settings.LOOP_VIDEO.get()) return LOOP_VIDEO_OFF;
        if (LoopVideoPatch.isRangeActive()) return LOOP_VIDEO_RANGE;
        return LOOP_VIDEO_ON;
    }

    private static void updateButtonIcon() {
        ImageView button = buttonRef.get();
        if (button != null) {
            applyIcon(button);
        }
    }

    private static void applyIcon(ImageView button) {
        button.setImageResource(getTargetIcon());
        PlayerOverlayButton.setToggleState(button, Settings.LOOP_VIDEO.get());
    }

    /**
     * Called when the range is cleared externally (video change or "Clear" button).
     */
    public static void onRangeCleared() {
        Utils.runOnMainThread(LoopVideoButton::updateButtonIcon);
    }

    private static void animateButtonTransition(View buttonView) {
        buttonView.animate()
                .alpha(0.3f)
                .scaleX(1.15f)
                .scaleY(1.15f)
                .setDuration(100)
                .withEndAction(() -> {
                    applyIcon((ImageView) buttonView);
                    buttonView.animate()
                            .alpha(1.0f)
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(100)
                            .start();
                })
                .start();
    }

    private static LinearLayout buildFieldsLayout(Context context, EditText startField, EditText endField) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        container.addView(buildLabeledField(context,
                str("morphe_loop_video_range_label_start"), startField, true));
        container.addView(buildLabeledField(context,
                str("morphe_loop_video_range_label_end"), endField, false));

        return container;
    }

    private static LinearLayout buildLabeledField(Context context, String label, EditText field, boolean isFirst) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        columnParams.setMargins(0, isFirst ? Dim.dp8 : Dim.dp16, 0, 0);
        column.setLayoutParams(columnParams);

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextSize(13);
        labelView.setTextColor(ThemeUtils.getAppForegroundColor());
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.setMargins(Dim.dp4, 0, 0, Dim.dp4);
        labelView.setLayoutParams(labelParams);

        column.addView(labelView);
        column.addView(field);
        return column;
    }
}
