/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5226
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.TranscriptFormat;
import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;

/**
 * Copies the transcript of a video, from a button in the transcript panel
 * and from an item in the Shorts menus.
 * <p>
 * The copy is in the language that the transcript panel opens with, which can differ from the
 * captions, and is never a translation. See {@link CaptionTrackRequest.Captions#transcriptTrack}.
 */
@SuppressWarnings("unused")
public final class CopyTranscriptPatch {

    /**
     * Panel with chapters and transcript.
     */
    private static final String TIMELINE_PANEL_ID = "engagement-panel-timeline-view-consolidated";

    private static final String COPY_BUTTON_TAG = "morphe_copy_transcript_button";

    private static final int ID_CLOSE_BUTTON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "close_button");

    /**
     * Menu button of the panel header, such as the track menu of the transcript panel.
     * It is inside the header view left of the close button, not next to the close button.
     */
    private static final int ID_ACTION_BUTTON = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "action_button");

    /**
     * Chapter number of the chapter headings, such as "Chapter 2", translated by the app.
     */
    private static final int ID_CHAPTER_NUMBER = ResourceUtils.getIdentifierOrThrow(
            ResourceType.STRING, "chapter_title_overlay_index");

    private static final boolean USE_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !SpoofAppVersionPatch.isSpoofingToLessThan("20.31.00");

    private static final String COPY_ICON = USE_EXPERIMENTAL_ICONS
            ? "yt_outline_experimental_copy_vd_theme_24"
            : "yt_outline_copy_black_24";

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

        if (!(closeButton.getParent() instanceof ViewGroup headerRow)) {
            Logger.printDebug(() -> "Close button has no parent layout");
            return;
        }

        View copyButton = headerRow.findViewWithTag(COPY_BUTTON_TAG);
        if (copyButton == null) {
            copyButton = createCopyButton(headerRow, closeButton);
        }
        copyButton.setVisibility(isTranscriptPanel(EngagementPanel.getLastOpenedPanelId())
                ? View.VISIBLE
                : View.GONE);
    }

    private static boolean isTranscriptPanel(@Nullable String panelId) {
        // Such as PAmodern_transcript_view.
        return panelId != null && (panelId.contains("transcript") || panelId.equals(TIMELINE_PANEL_ID));
    }

    /**
     * @param headerRow Parent of the close button.
     * @return A button that looks like the close button, added before the menu button of the
     *         header, otherwise before the close button.
     */
    private static View createCopyButton(ViewGroup headerRow, ImageView closeButton) {
        View anchor = headerRow.findViewById(ID_ACTION_BUTTON);
        if (anchor == null) {
            anchor = closeButton;
        }
        ViewGroup header = (ViewGroup) anchor.getParent();

        ImageView button = new ImageView(header.getContext());
        button.setTag(COPY_BUTTON_TAG);
        button.setContentDescription(str("morphe_copy_transcript_title"));
        button.setImageDrawable(ResourceUtils.getDrawable(COPY_ICON));
        button.setImageTintList(closeButton.getImageTintList());
        button.setScaleType(closeButton.getScaleType());
        button.setPadding(closeButton.getPaddingLeft(), closeButton.getPaddingTop(),
                closeButton.getPaddingRight(), closeButton.getPaddingBottom());
        Drawable background = closeButton.getBackground();
        if (background != null && background.getConstantState() != null) {
            button.setBackground(background.getConstantState().newDrawable().mutate());
        }
        button.setOnClickListener(view -> copyTranscript());

        ViewGroup.LayoutParams closeParams = closeButton.getLayoutParams();
        ViewGroup.LayoutParams params = header instanceof LinearLayout
                && closeParams instanceof LinearLayout.LayoutParams linearParams
                ? new LinearLayout.LayoutParams(linearParams)
                : new ViewGroup.LayoutParams(closeParams.width, closeParams.height);
        header.addView(button, header.indexOfChild(anchor), params);
        return button;
    }

    /**
     * Called by {@link FlyoutUtils} for the menus of Shorts.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, String videoId) {
        if (!Settings.COPY_TRANSCRIPT.get() || !Settings.COPY_TRANSCRIPT_SHORTS_FLYOUT.get()
                || videoId.isEmpty()) {
            return nextButtonIndex;
        }

        // Disabled until the captions are loaded, and stays disabled without captions,
        // like the Captions item of the menu.
        Future<CaptionTrackRequest.Captions> captions = Utils.submitOnBackgroundThread(
                () -> CaptionTrackRequest.fetchCaptions(videoId));
        return FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                ResourceUtils.getDrawable(COPY_ICON),
                str("morphe_copy_transcript_title"),
                v -> {
                    FlyoutUtils.dismissFlyout();
                    // Shorts have no chapters.
                    copyTranscript(videoId, captions::get, List.of());
                },
                nextButtonIndex,
                new FlyoutUtils.FlyoutButtonResource(captions, text -> hasCaptions(captions))
        );
    }

    /**
     * @param captions Loaded captions.
     * @return If the video has captions, or if loading them failed, so that a copy shows the error.
     */
    private static boolean hasCaptions(Future<CaptionTrackRequest.Captions> captions) {
        try {
            return !captions.get().tracks().isEmpty();
        } catch (Exception ex) {
            // Such as no connection. Copying shows the error.
            Logger.printInfo(() -> "Could not load the captions", ex);
            return true;
        }
    }

    /**
     * @return The chapters of the video that is playing, titled like the headings of the
     *         transcript panel, such as "Chapter 2: Title", with the translation of the app.
     */
    private static List<TranscriptFormat.Chapter> chapterHeadings() {
        ChaptersHookPatch.TimelineMarker[] markers = ChaptersHookPatch.getChapterMarkers();
        if (markers == null) return List.of();

        final String number = ResourceUtils.getString(ID_CHAPTER_NUMBER);
        List<TranscriptFormat.Chapter> headings = new ArrayList<>(markers.length);
        for (int i = 0; i < markers.length; i++) {
            CharSequence title = markers[i].patch_getTitle();
            if (Utils.isNotEmpty(title)) {
                headings.add(new TranscriptFormat.Chapter(markers[i].patch_getStartMillis(),
                        String.format(Requester.getAppLocale(), number, i + 1) + ": " + title));
            }
        }
        return headings;
    }

    /**
     * Copies the transcript of the video that is playing.
     */
    private static void copyTranscript() {
        String videoId = VideoInformation.getVideoId();
        copyTranscript(videoId, () -> CaptionTrackRequest.fetchCaptions(videoId),
                Settings.COPY_TRANSCRIPT_CHAPTERS.get() ? chapterHeadings() : List.of());
    }

    /**
     * @param captions Captions of the video, called on a background thread.
     * @param chapters Chapter headings to add, or empty.
     */
    private static void copyTranscript(String videoId, Callable<CaptionTrackRequest.Captions> captions,
                                       List<TranscriptFormat.Chapter> chapters) {
        final boolean withTimestamps = Settings.COPY_TRANSCRIPT_TIMESTAMPS.get();

        Utils.runOnBackgroundThread(() -> {
            try {
                CaptionTrackRequest.Track track = captions.call()
                        .transcriptTrack(Requester.getAppLocale());
                Logger.printDebug(() -> "Copying transcript of " + videoId + " with track "
                        + (track == null ? null : track.languageCode()));
                List<CaptionTrackRequest.Line> lines = track == null
                        ? List.of()
                        : CaptionTrackRequest.fetchLines(track.url());
                String text = TranscriptFormat.format(lines, chapters, withTimestamps);

                Utils.runOnMainThread(() -> {
                    if (text.isEmpty()) {
                        Utils.showSnackbarShort(str("morphe_copy_transcript_empty"));
                        return;
                    }

                    try {
                        Utils.setClipboard(text);
                    } catch (Exception ex) {
                        // Such as a transcript over the size limit of the clipboard.
                        Logger.printInfo(() -> "Could not set the clipboard", ex);
                        Utils.showSnackbarShort(str("morphe_copy_transcript_error"));
                        return;
                    }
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
}
