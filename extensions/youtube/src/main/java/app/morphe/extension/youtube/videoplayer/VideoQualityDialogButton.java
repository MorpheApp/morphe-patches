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

import android.content.Context;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.VideoInformation.VideoQualityInterface;
import app.morphe.extension.youtube.patches.playback.quality.RememberVideoQualityPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PipDismissHelper;

@SuppressWarnings("unused")
public class VideoQualityDialogButton {

    private static WeakReference<TextView> overlayTextRef = new WeakReference<>(null);

    @Nullable
    private static LegacyPlayerControlButton legacy;

    @Nullable
    private static CharSequence currentOverlayText;

    static {
        VideoInformation.onQualityChange.addObserver(
                (@Nullable VideoQualityInterface quality) -> updateButtonText(quality));
    }

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS ||
                    !Settings.VIDEO_QUALITY_DIALOG_BUTTON.get()) {
                return;
            }

            overlayTextRef = new WeakReference<>(PlayerOverlayButton.addButtonWithTextOverlay(
                    controlsView,
                    PlayerButton.VIDEO_QUALITY,
                    getOnClickListener(),
                    getOnLongClickListener()
            ));

            // Set initial text.
            updateButtonText(VideoInformation.getCurrentQuality());
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            legacy = new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_video_quality_dialog_button_container",
                    "morphe_video_quality_dialog_button",
                    "morphe_video_quality_dialog_button_text",
                    null,
                    Settings.VIDEO_QUALITY_DIALOG_BUTTON,
                    getOnClickListener(),
                    getOnLongClickListener()
            );

            // Set initial text.
            updateButtonText(VideoInformation.getCurrentQuality());
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }


    private static View.OnClickListener getOnClickListener() {
        return view -> {
            try {
                showVideoQualityDialog(view.getContext());
            } catch (Exception ex) {
                Logger.printException(() -> "Video quality button onClick failure", ex);
            }
        };
    }

    private static View.OnLongClickListener getOnLongClickListener() {
        return view -> {
            try {
                VideoQualityInterface[] qualities = VideoInformation.getCurrentQualities();
                if (qualities == null) {
                    Logger.printDebug(() -> "Cannot reset quality, videoQualities is null");
                    return true;
                }

                // Reset to default quality.
                final int defaultResolution = RememberVideoQualityPatch.getDefaultQualityResolution();
                for (VideoQualityInterface quality : qualities) {
                    final int resolution = quality.patch_getResolution();
                    if (resolution != VideoInformation.AUTOMATIC_VIDEO_QUALITY_VALUE &&
                            resolution <= defaultResolution) {
                        Logger.printDebug(() -> "Resetting quality to: " + quality);
                        VideoInformation.changeQuality(RememberVideoQualityPatch.getPlayableQuality(quality));
                        return true;
                    }
                }

                // Existing hook cannot set default quality to auto.
                // Instead, show the quality dialog.
                showVideoQualityDialog(view.getContext());
                return true;
            } catch (Exception ex) {
                Logger.printException(() -> "Video quality button reset failure", ex);
            }
            return false;
        };
    }

    /**
     * Updates the button text based on the current video quality.
     */
    public static void updateButtonText(@Nullable VideoQualityInterface quality) {
        try {
            Utils.verifyOnMainThread();

            final TextView overlay = overlayTextRef.get();
            if (overlay == null && legacy == null) return;

            final int resolution = quality == null
                    ? VideoInformation.AUTOMATIC_VIDEO_QUALITY_VALUE // Video is still loading.
                    : quality.patch_getResolution();

            SpannableStringBuilder text = new SpannableStringBuilder();
            String qualityText = qualityText(resolution);
            text.append(qualityText);

            if (quality != null && VideoInformation.isPremiumVideoQuality(quality)) {
                // Underline the entire "FHD" or "1080" text for 1080p Premium.
                text.setSpan(new UnderlineSpan(), 0, qualityText.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            currentOverlayText = text;
            Utils.runOnMainThreadDelayed(() -> {
                if (currentOverlayText != text) {
                    Logger.printDebug(() -> "Ignoring stale button text update of: " + text);
                    return;
                }
                if (overlay != null) overlay.setText(text);
                if (legacy != null) legacy.setTextOverlay(text);
            }, 100);
        } catch (Exception ex) {
            Logger.printException(() -> "updateButtonText failure", ex);
        }
    }

    private static String qualityText(int resolution) {
        if (resolution == VideoInformation.AUTOMATIC_VIDEO_QUALITY_VALUE) return "";
        if (Settings.VIDEO_QUALITY_DIALOG_BUTTON_RESOLUTION.get()) return String.valueOf(resolution);

        return switch (resolution) {
            case 144, 240, 360 -> "LD";
            case 480  -> "SD";
            case 720  -> "HD";
            case 1080 -> "FHD";
            case 1440 -> "QHD";
            case 2160 -> "4K";
            default   -> "?"; // Should never happen.
        };
    }

    /**
     * Shows a dialog with available video qualities, excluding Auto, with a title showing the current quality.
     */
    private static void showVideoQualityDialog(Context context) {
        try {
            VideoQualityInterface[] currentQualities = VideoInformation.getCurrentQualities();
            VideoQualityInterface currentQuality = VideoInformation.getCurrentQuality();
            if (currentQualities == null || currentQuality == null) {
                Logger.printDebug(() -> "Cannot show qualities dialog, videoQualities is null");
                return;
            }
            if (currentQualities.length < 2) {
                // Should never happen.
                Logger.printException(() -> "Cannot show qualities dialog, no qualities available");
                return;
            }

            String currentQualityName = currentQuality.patch_getQualityName();
            List<String> qualityLabels = new ArrayList<>(currentQualities.length - 1);
            for (VideoQualityInterface availableQuality : currentQualities) {
                if (availableQuality.patch_getResolution() != VideoInformation.AUTOMATIC_VIDEO_QUALITY_VALUE) {
                    qualityLabels.add(availableQuality.patch_getQualityName());
                }
            }

            // Create main layout.
            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context);

            // The quality after the title is dimmed.
            String titlePart = str("video_quality_quick_menu_title");
            SpannableStringBuilder spannableTitle = new SpannableStringBuilder(titlePart)
                    .append("   ")
                    .append(str("video_quality_title_seperator"))
                    .append("   ")
                    .append(currentQualityName);
            spannableTitle.setSpan(
                    new ForegroundColorSpan(Utils.adjustColorBrightness(
                            ThemeUtils.getAppForegroundColor(), 1.6f, 0.6f)),
                    titlePart.length(),
                    spannableTitle.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            );

            // Add title with current quality.
            if (!Settings.HIDE_PLAYER_FLYOUT_QUALITY_HEADER.get()) {
                mainLayout.addView(SheetBottomDialog.createTitle(context, spannableTitle));
            }

            // Create ListView for quality selection.
            ListView listView = new ListView(context);
            listView.setAdapter(new QualityAdapter(
                    context, qualityLabels.toArray(new String[0]), currentQualityName));
            listView.setDivider(null);

            // Create dialog.
            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, mainLayout);

            listView.setOnItemClickListener((parent, view, which, id) -> {
                try {
                    final int originalIndex = which + 1; // Adjust for automatic.
                    VideoInformation.changeQuality(
                            RememberVideoQualityPatch.userChangedQuality(currentQualities[originalIndex]));

                    dialog.dismiss();
                } catch (Exception ex) {
                    Logger.printException(() -> "Video quality selection failure", ex);
                }
            });

            mainLayout.addView(listView);

            PipDismissHelper.dismissOnPip(dialog);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showVideoQualityDialog failure", ex);
        }
    }

    private static class QualityAdapter extends CustomDialogListPreference.ListPreferenceArrayAdapter {

        QualityAdapter(Context context, String[] qualities, String currentQuality) {
            super(context, qualities, qualities, currentQuality);
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View view = super.getView(position, convertView, parent);
            TextView text = view.findViewById(CustomDialogListPreference.ID_MORPHE_ITEM_TEXT);
            text.setTypeface(Utils.appIsUsingBoldIcons() ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            return view;
        }
    }
}
