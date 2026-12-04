/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 * https://github.com/MorpheApp/morphe-patches/pull/5226
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_CHECK_ICON;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_CHECK_ICON_PLACEHOLDER;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_ITEM_TEXT;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.createCheckedListItem;

import android.app.AlertDialog;
import android.content.Context;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.getLanguageKey;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.TranscriptFormat;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.ChaptersHookPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PipDismissHelper;

/**
 * Copies the transcript of a video, from a button in the transcript panel
 * and from an item in the Shorts menus.
 * <p>
 * The copy is in the language that the transcript panel opens with, which can differ from the
 * captions, and is never a translation. See {@link CaptionTrackRequest.Captions#transcriptTrack}.
 * <p>
 * A long press on the button opens a sheet to change the options and the language of one copy.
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

    /**
     * If the captions of the options sheet are loading, so a second long press does not open
     * a second sheet. Only used on the main thread.
     */
    private static boolean loadingOptionsSheet;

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

        if (!(closeButton.getParent() instanceof ViewGroup headerRow)) {
            Logger.printDebug(() -> "Close button has no parent layout");
            return;
        }

        int visibility = isTranscriptPanel(EngagementPanel.getLastOpenedPanelId()) ? View.VISIBLE : View.GONE;
        View copyButton = headerRow.findViewWithTag(COPY_BUTTON_TAG);
        View exportButton = headerRow.findViewWithTag(EXPORT_BUTTON_TAG);
        if (visibility == View.VISIBLE) {
            if (copyButton == null) copyButton = createCopyButton(headerRow, closeButton);
            if (exportButton == null) {
                exportButton = createHeaderButton(headerRow, closeButton, EXPORT_BUTTON_TAG,
                        exportIcon(), EXPORT_TITLE,
                        view -> chooseExportFormat(view.getContext(), VideoInformation.getVideoId()), null);
            }
        }
        if (copyButton != null) copyButton.setVisibility(visibility);
        if (exportButton != null) exportButton.setVisibility(visibility);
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
        return createHeaderButton(headerRow, closeButton, COPY_BUTTON_TAG,
                ResourceUtils.getDrawable(COPY_ICON), "morphe_copy_transcript_title",
                view -> copyTranscript(), view -> { showOptionsSheet(view); return true; });
    }

    private static View createHeaderButton(ViewGroup headerRow, ImageView closeButton, String tag,
            Drawable icon, String title, View.OnClickListener click, View.OnLongClickListener longClick) {
        View anchor = headerRow.findViewById(ID_ACTION_BUTTON);
        if (anchor == null) {
            anchor = closeButton;
        }
        ViewGroup header = (ViewGroup) anchor.getParent();

        ImageView button = new ImageView(header.getContext());
        button.setTag(tag);
        button.setContentDescription(str(title));
        button.setImageDrawable(icon);
        button.setImageTintList(closeButton.getImageTintList());
        button.setScaleType(closeButton.getScaleType());
        button.setPadding(closeButton.getPaddingLeft(), closeButton.getPaddingTop(),
                closeButton.getPaddingRight(), closeButton.getPaddingBottom());
        Drawable background = closeButton.getBackground();
        if (background != null && background.getConstantState() != null) {
            button.setBackground(background.getConstantState().newDrawable().mutate());
        }
        button.setOnClickListener(click);
        if (longClick != null) button.setOnLongClickListener(longClick);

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
        nextButtonIndex = FlyoutUtils.addFlyoutButton(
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
        return FlyoutUtils.addFlyoutButton(flyoutPanel, exportIcon(), str(EXPORT_TITLE), view -> {
            FlyoutUtils.dismissFlyout();
            chooseExportFormat(view.getContext(), videoId);
        }, nextButtonIndex, new FlyoutUtils.FlyoutButtonResource(captions, text -> hasCaptions(captions)));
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
        copyTranscript(videoId, () -> captions.call().transcriptTrack(Requester.getAppLocale()), chapters,
                Settings.COPY_TRANSCRIPT_TIMESTAMPS.get());
    }

    /**
     * @param transcriptTrack Track to copy, called on a background thread. Null if the video has no captions.
     * @param chapters        Chapter headings to add, or empty.
     */
    private static void copyTranscript(String videoId, Callable<CaptionTrackRequest.Track> transcriptTrack,
                                       List<TranscriptFormat.Chapter> chapters, boolean withTimestamps) {
        Utils.runOnBackgroundThread(() -> {
            try {
                CaptionTrackRequest.Track track = transcriptTrack.call();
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

    /**
     * Opens a sheet with the options of one copy, which do not change the settings.
     * Must be called on the main thread.
     *
     * @param button Copy button. The sheet is not shown if the panel is closed while the
     *               captions load.
     */
    private static void showOptionsSheet(View button) {
        if (loadingOptionsSheet) return;
        loadingOptionsSheet = true;

        final String videoId = VideoInformation.getVideoId();
        final List<TranscriptFormat.Chapter> headings = chapterHeadings();
        Utils.runOnBackgroundThread(() -> {
            try {
                CaptionTrackRequest.Captions captions = CaptionTrackRequest.fetchCaptions(videoId);
                Utils.runOnMainThread(() -> {
                    loadingOptionsSheet = false;
                    if (!button.isAttachedToWindow() || !videoId.equals(VideoInformation.getVideoId())) return;

                    if (captions.tracks().isEmpty()) {
                        Utils.showSnackbarShort(str("morphe_copy_transcript_empty"));
                    } else {
                        createOptionsSheet(button.getContext(), videoId, captions, headings).show();
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "showOptionsSheet failure", ex);
                Utils.runOnMainThread(() -> {
                    loadingOptionsSheet = false;
                    Utils.showSnackbarShort(str("morphe_copy_transcript_error"));
                });
            }
        });
    }

    /**
     * @return Name of the track language in the app language, such as "English (auto-generated)".
     */
    private static String trackName(CaptionTrackRequest.Track track) {
        Locale appLocale = Requester.getAppLocale();
        String language = Locale.forLanguageTag(track.languageCode()).getDisplayName(appLocale);
        if (language.isEmpty()) {
            language = track.languageCode();
        } else {
            // Such as "español", which the app shows as "Español".
            language = language.substring(0, 1).toUpperCase(appLocale) + language.substring(1);
        }
        return track.automatic()
                ? str("morphe_copy_transcript_auto_generated", language)
                : language;
    }

    private static SheetBottomDialog.SlideDialog createOptionsSheet(Context context, String videoId,
            CaptionTrackRequest.Captions captions, List<TranscriptFormat.Chapter> headings) {
        SheetBottomDialog.DraggableLinearLayout mainLayout = SheetBottomDialog.createMainLayout(context, null);
        mainLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);
        mainLayout.addView(SheetBottomDialog.createTitle(context,
                str("morphe_copy_transcript_title"), ThemeUtils.getDialogTextColor()));

        Switch timestamps = createSwitch(context, str("morphe_copy_transcript_timestamps_title"),
                Settings.COPY_TRANSCRIPT_TIMESTAMPS.get());
        mainLayout.addView(timestamps);
        Switch chapters = headings.isEmpty()
                ? null
                : createSwitch(context, str("morphe_copy_transcript_chapters_title"),
                        Settings.COPY_TRANSCRIPT_CHAPTERS.get());
        if (chapters != null) mainLayout.addView(chapters);

        TextView languageTitle = new TextView(context);
        languageTitle.setText(str("morphe_copy_transcript_language_title"));
        languageTitle.setTextColor(ThemeUtils.getDialogTextColor());
        languageTitle.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp4);
        mainLayout.addView(languageTitle);

        List<CaptionTrackRequest.Track> tracks = captions.tracks();
        final int[] selected = {Math.max(tracks.indexOf(captions.transcriptTrack(Requester.getAppLocale())), 0)};
        List<View> rows = new ArrayList<>(tracks.size());
        LinearLayout languageList = new LinearLayout(context);
        languageList.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0, size = tracks.size(); i < size; i++) {
            final int index = i;
            View row = createCheckedListItem(context);
            TextView text = row.findViewById(ID_MORPHE_ITEM_TEXT);
            text.setText(trackName(tracks.get(i)));
            text.setTextColor(ThemeUtils.getDialogTextColor());
            ((ImageView) row.findViewById(ID_MORPHE_CHECK_ICON)).setColorFilter(ThemeUtils.getDialogTextColor());
            setChecked(row, i == selected[0]);
            row.setOnClickListener(view -> {
                selected[0] = index;
                for (int j = 0; j < rows.size(); j++) setChecked(rows.get(j), j == index);
            });
            rows.add(row);
            languageList.addView(row);
        }

        // The list can be long, such as for videos with many uploaded tracks.
        ScrollView scrollView = SheetBottomDialog.createCappedScrollView(context);
        scrollView.addView(languageList);
        scrollView.post(() -> scrollView.scrollTo(0, rows.get(selected[0]).getTop()));
        mainLayout.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout, 300);
        Button copyButton = CustomDialog.createAccentButton(context, str("morphe_settings_copy"), () -> {
            dialog.dismiss();
            CaptionTrackRequest.Track track = tracks.get(selected[0]);
            copyTranscript(videoId, () -> track,
                    chapters != null && chapters.isChecked() ? headings : List.of(),
                    timestamps.isChecked());
        });
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
        copyParams.topMargin = Dim.dp8;
        mainLayout.addView(copyButton, copyParams);
        PipDismissHelper.dismissOnPip(dialog);
        return dialog;
    }

    private static Switch createSwitch(Context context, String text, boolean checked) {
        Switch view = new Switch(context);
        view.setText(text);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        view.setChecked(checked);
        view.setMinimumHeight(Dim.dp48);
        view.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        return view;
    }

    private static void setChecked(View row, boolean checked) {
        row.findViewById(ID_MORPHE_CHECK_ICON).setVisibility(checked ? View.VISIBLE : View.GONE);
        row.findViewById(ID_MORPHE_CHECK_ICON_PLACEHOLDER).setVisibility(checked ? View.GONE : View.VISIBLE);
    }
}
