/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5226
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.getLanguageKey;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;

/**
 * Copies the transcript of a video, from a button in the transcript panel
 * and from an item in the Shorts menus.
 */
@SuppressWarnings("unused")
public final class CopyTranscriptPatch {

    /**
     * Panel with chapters and transcript.
     */
    private static final String TIMELINE_PANEL_ID = "engagement-panel-timeline-view-consolidated";

    private static final String COPY_BUTTON_TAG = "morphe_copy_transcript_button";

    private static final String EXPORT_BUTTON_TAG = "morphe_export_transcript_button";
    private static final String EXPORT_TITLE = "morphe_export_transcript_title";

    private static final int ID_CLOSE_BUTTON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "close_button");

    private static final boolean USE_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !SpoofAppVersionPatch.isSpoofingToLessThan("20.31.00");

    private static final String COPY_ICON = USE_EXPERIMENTAL_ICONS
            ? "yt_outline_experimental_copy_vd_theme_24"
            : "yt_outline_copy_black_24";

    private static final String EXPORT_ICON = USE_EXPERIMENTAL_ICONS
            ? "yt_outline_experimental_download_vd_theme_24"
            : "yt_outline_download_black_24";

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param panel Layout of an engagement panel, whose header is set up.
     *              Panels reuse their header, so this is called for every panel.
     */
    public static void onPanelHeaderSetUp(@Nullable View panel) {
        if (panel == null || !Settings.COPY_TRANSCRIPT.get()) return;

        // The panel is opened after its header is set up.
        panel.post(() -> {
            try {
                updateCopyButton(panel);
            } catch (Exception ex) {
                Logger.printException(() -> "updateCopyButton failure", ex);
            }
        });
    }

    private static void updateCopyButton(View panel) {
        ImageView closeButton = panel.findViewById(ID_CLOSE_BUTTON);
        if (closeButton == null) {
            Logger.printDebug(() -> "Panel has no close button");
            return;
        }

        LinearLayout header = (LinearLayout) closeButton.getParent();
        int visibility = isTranscriptPanel(EngagementPanel.getLastOpenedPanelId()) ? View.VISIBLE : View.GONE;
        updateButton(header, closeButton, COPY_BUTTON_TAG, COPY_ICON, "morphe_copy_transcript_title",
                view -> copyTranscript(VideoInformation.getVideoId()), visibility);
        updateButton(header, closeButton, EXPORT_BUTTON_TAG, EXPORT_ICON, EXPORT_TITLE,
                view -> chooseExportFormat(view.getContext(), VideoInformation.getVideoId()), visibility);
    }

    private static boolean isTranscriptPanel(@Nullable String panelId) {
        // Such as PAmodern_transcript_view.
        return panelId != null && (panelId.contains("transcript") || panelId.equals(TIMELINE_PANEL_ID));
    }

    private static void updateButton(LinearLayout header, ImageView closeButton, String tag, String icon,
                                     String title, View.OnClickListener listener, int visibility) {
        View existing = header.findViewWithTag(tag);
        if (existing != null) {
            existing.setVisibility(visibility);
            return;
        }
        if (visibility != View.VISIBLE) return;
        ImageView button = new ImageView(header.getContext());
        button.setTag(tag);
        button.setContentDescription(str(title));
        button.setImageDrawable(COPY_ICON.equals(icon) ? ResourceUtils.getDrawable(icon) : exportIcon());
        button.setImageTintList(closeButton.getImageTintList());
        button.setScaleType(closeButton.getScaleType());
        button.setPadding(closeButton.getPaddingLeft(), closeButton.getPaddingTop(),
                closeButton.getPaddingRight(), closeButton.getPaddingBottom());
        Drawable background = closeButton.getBackground();
        if (background != null && background.getConstantState() != null) {
            button.setBackground(background.getConstantState().newDrawable().mutate());
        }
        button.setOnClickListener(listener);

        header.addView(button, header.indexOfChild(closeButton),
                new LinearLayout.LayoutParams((LinearLayout.LayoutParams) closeButton.getLayoutParams()));
    }

    /**
     * Called by {@link FlyoutUtils} for the menus of Shorts.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, String videoId) {
        if (!Settings.COPY_TRANSCRIPT.get() || !Settings.COPY_TRANSCRIPT_SHORTS_FLYOUT.get()
                || videoId.isEmpty()) {
            return nextButtonIndex;
        }

        nextButtonIndex = FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                ResourceUtils.getDrawable(COPY_ICON),
                str("morphe_copy_transcript_title"),
                v -> {
                    FlyoutUtils.dismissFlyout();
                    copyTranscript(videoId);
                },
                nextButtonIndex
        );
        return FlyoutUtils.addFlyoutButton(flyoutPanel, exportIcon(),
                str(EXPORT_TITLE), view -> {
                    FlyoutUtils.dismissFlyout();
                    chooseExportFormat(view.getContext(), videoId);
                }, nextButtonIndex);
    }

    private static Drawable exportIcon() {
        int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, EXPORT_ICON);
        return id == 0 ? ResourceUtils.getDrawable(COPY_ICON) : ResourceUtils.getDrawable(EXPORT_ICON);
    }

    private static void chooseExportFormat(Context context, @Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            Utils.showToastShort(str("morphe_copy_transcript_empty"));
            return;
        }
        final String selected = PreferredCaptionLanguagePatch.getSelectedLanguage(videoId);
        final String language = selected == null ? transcriptLanguage(videoId) : selected;
        new AlertDialog.Builder(context)
                .setTitle(str(EXPORT_TITLE))
                .setItems(new String[]{"TXT", "SRT", "WebVTT"}, (dialog, index) ->
                        TranscriptExportActivity.start(context, videoId, language, selected != null,
                                TranscriptExportFormat.values()[index]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    static List<CaptionTrackRequest.Line> fetchTranscriptForExport(String videoId, @Nullable String language,
                                                                   boolean requireLanguage) throws Exception {
        String trackUrl = selectTrackUrl(CaptionTrackRequest.fetchCaptions(videoId), language, requireLanguage);
        return trackUrl == null ? List.of() : CaptionTrackRequest.fetchLines(trackUrl, true);
    }

    private static void copyTranscript(String videoId) {
        final boolean withTimestamps = Settings.COPY_TRANSCRIPT_TIMESTAMPS.get();
        final String language = transcriptLanguage(videoId);

        Utils.runOnBackgroundThread(() -> {
            try {
                String trackUrl = selectTrackUrl(CaptionTrackRequest.fetchCaptions(videoId), language, false);
                List<CaptionTrackRequest.Line> lines = trackUrl == null
                        ? List.of()
                        : CaptionTrackRequest.fetchLines(trackUrl);
                String text = format(lines, withTimestamps);

                Utils.runOnMainThread(() -> {
                    if (text.isEmpty()) {
                        Utils.showSnackbarShort(str("morphe_copy_transcript_empty"));
                        return;
                    }

                    Utils.setClipboard(text);
                    // Android 13+ shows its own message.
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                        Utils.showSnackbarShort(str("morphe_copy_transcript_copied"));
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "copyTranscript failure", ex);
                Utils.runOnMainThread(() -> Utils.showSnackbarShort(str("morphe_copy_transcript_error")));
            }
        });
    }

    /**
     * @return Language of the captions shown in the player, otherwise the preferred caption language,
     *         or null to use the default caption track.
     */
    @Nullable
    private static String transcriptLanguage(String videoId) {
        String selected = PreferredCaptionLanguagePatch.getSelectedLanguage(videoId);
        if (selected != null) return selected;

        String preferred = Settings.PREFERRED_CAPTION_LANGUAGE.get();
        if ("off".equalsIgnoreCase(preferred)) return null;
        return "default".equalsIgnoreCase(preferred)
                ? Requester.getAppLocale().toLanguageTag()
                : preferred;
    }

    /**
     * @return Url of the uploaded or auto-generated track of the language, or a translation of
     *         the default track to the language, or the default track.
     */
    @Nullable
    private static String selectTrackUrl(CaptionTrackRequest.Captions captions, @Nullable String language,
                                         boolean requireLanguage) {
        List<CaptionTrackRequest.Track> tracks = captions.tracks();
        if (tracks.isEmpty()) return null;

        CaptionTrackRequest.Track defaultTrack = tracks.get(Math.max(captions.defaultIndex(), 0));
        if (language == null) return defaultTrack.url();

        String key = getLanguageKey(language);
        CaptionTrackRequest.Track automatic = null;
        for (CaptionTrackRequest.Track track : tracks) {
            if (!key.equals(getLanguageKey(track.languageCode()))) continue;
            if (!track.automatic()) return track.url();
            if (automatic == null || (automatic.gemini() && !track.gemini())) automatic = track;
        }
        if (automatic != null) return automatic.url();

        String translation = AutoTranslateCaptionsPatch.translationLanguage(language);
        return translation != null && defaultTrack.translatable()
                ? defaultTrack.url() + "&tlang=" + translation
                : requireLanguage ? null : defaultTrack.url();
    }

    private static String format(List<CaptionTrackRequest.Line> lines, boolean withTimestamps) {
        StringBuilder builder = new StringBuilder();
        for (CaptionTrackRequest.Line line : lines) {
            String text = line.text();
            // Sound descriptions, such as [Music].
            if ((text.startsWith("[") && text.endsWith("]"))
                    || (text.startsWith("(") && text.endsWith(")"))) continue;

            if (builder.length() > 0) builder.append('\n');
            if (withTimestamps) builder.append(formatTimestamp(line.startMs())).append(' ');
            builder.append(text);
        }
        return builder.toString();
    }

    private static String formatTimestamp(long timeMs) {
        final long totalSeconds = timeMs / 1000;
        final long hours = totalSeconds / 3600;
        final long minutes = (totalSeconds % 3600) / 60;
        final long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format(Locale.US, "[%d:%02d:%02d]", hours, minutes, seconds)
                : String.format(Locale.US, "[%02d:%02d]", minutes, seconds);
    }
}
