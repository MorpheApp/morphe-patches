/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.derive.QuickLRCClient;
import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.storage.ImportedLyricsStore;
import app.morphe.extension.music.settings.preference.ThemedInput;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SheetBottomDialog.SlideDialog;

/**
 * The dialog opened by long-pressing the refresh button. It edits the search terms and can
 * either hand them to the enabled providers or open them as a Google web search, or import a
 * TTML file for the playing song, so it lives on its own rather than as another block inside the
 * panel view.
 */
final class LyricsSearchDialog {

    /**
     * The panel operations the dialog reaches back for, since the transcribe and section buttons
     * act on the panel's current lyrics and transcription state rather than on the dialog itself.
     */
    interface Callbacks {
        Lyrics getCurrentLyrics();

        TrackInfo getCurrentTrack();

        Lyrics getPendingAlignment();

        void applyPendingAlignment();

        void cancelTranscription(boolean announce);

        void startTranscription(@Nullable String lyricsText);

        void setDialogAlignButton(TextView button);

        void setDialogSectionButton(TextView button);

        void updateSectionButton();

        void onSearchDialogDismiss();

        void toastError(String message);

        void onConfirmSearch(String title, String artist, boolean defaultTerms);
    }

    private LyricsSearchDialog() {
    }

    @SuppressWarnings("deprecation")
    static void show(Context context, LyricsManager manager, Callbacks callbacks) {
        TrackInfo track = manager.getCurrentTrack();
        if (track == null || context == null) {
            return;
        }
        // Opens without searchable providers too, so a TTML file can still be imported.
        final boolean canSearch = manager.hasSearchProviders();

        AutoCompleteTextView titleInput = LyricsSearchUI.createSearchInput(context,
                str("morphe_music_lyrics_search_title_hint"));
        AutoCompleteTextView artistInput = LyricsSearchUI.createSearchInput(context,
                str("morphe_music_lyrics_search_artist_hint"));

        String rawTitle = manager.getCurrentRawTitle();
        String rawArtist = manager.getCurrentRawArtist();
        String defaultTitle = rawTitle != null && !rawTitle.trim().isEmpty()
                ? rawTitle.trim() : track.title();
        String defaultArtist = rawArtist != null && !rawArtist.trim().isEmpty()
                ? rawArtist.trim() : track.artist();
        String[] remembered = manager.rememberedSearchTerms();
        String initialTitle = remembered != null && remembered[0] != null
                ? remembered[0] : defaultTitle;
        String initialArtist = remembered != null && remembered[1] != null
                ? remembered[1] : defaultArtist;
        titleInput.setText(initialTitle);
        titleInput.setSelection(initialTitle.length());
        artistInput.setText(initialArtist);
        artistInput.setSelection(initialArtist.length());

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(titleInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        artistParams.topMargin = Dim.dp8;
        content.addView(artistInput, artistParams);

        // Opens the terms as a Google web search, so the user can hunt for lyrics no provider found.
        Button googleButton = CustomDialog.createButton(context, str("morphe_music_lyrics_search_google"), null);
        addTallButton(content, googleButton);
        googleButton.setOnClickListener(view -> {
            String title = titleInput.getText().toString().trim();
            String artist = artistInput.getText().toString().trim();
            if (title.isEmpty() || artist.isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_search_empty"));
                return;
            }
            Utils.openLink("https://www.google.com/search?q="
                    + Uri.encode(title + " by " + artist + " lyrics"));
        });

        final SlideDialog[] dialogRef = new SlideDialog[1];

        // Imported lyrics are kept by video id and shown before any provider on later loads.
        final String importVideoId = VideoInformation.getVideoId();
        if (!importVideoId.isEmpty()) {
            Button importButton = CustomDialog.createButton(context, str("morphe_music_lyrics_import_ttml"), null);
            addTallButton(content, importButton);
            importButton.setOnClickListener(view -> TTMLFilePicker.pick(
                    uri -> importTtml(manager, track, importVideoId, uri, dialogRef)));
            importButton.setOnLongClickListener(view -> {
                manager.clearImported(importVideoId, cleared -> {
                    if (!cleared) {
                        Utils.showToastShort(str("morphe_music_lyrics_import_ttml_clear_failed"));
                        return;
                    }
                    Utils.showToastShort(str("morphe_music_lyrics_import_ttml_cleared"));
                    SlideDialog dialog = dialogRef[0];
                    if (dialog != null) {
                        dialog.dismissImmediately();
                    }
                });
                return true;
            });
        }

        // Sits with the terms rather than in the button row, which this dialog leaves empty: it
        // reuses the same two fields rather than searching on its own. Read at open time, so the
        // button follows the key on disk rather than whatever was there when the class loaded.
        // Transcribe needs a video id to align against.
        if (canSearch && QuickLRCClient.isConfigured()
                && !VideoInformation.getVideoId().isEmpty()) {
            Button transcribeButton = CustomDialog.createButton(context, "", null);
            addTallButton(content, transcribeButton);

            Lyrics pendingAlignment = callbacks.getPendingAlignment();
            transcribeButton.setText(pendingAlignment != null
                    ? str("morphe_music_lyrics_transcribe_apply_align")
                    : QuickLRCClient.isRunning()
                      ? str("morphe_music_lyrics_transcribe_aligning")
                      : str("morphe_music_lyrics_transcribe_align"));
            callbacks.setDialogAlignButton(transcribeButton);

            transcribeButton.setOnClickListener(view -> {
                if (pendingAlignment != null) {
                    callbacks.applyPendingAlignment();
                    if (dialogRef[0] != null) dialogRef[0].dismissImmediately();
                    return;
                }
                if (QuickLRCClient.isRunning()) {
                    callbacks.cancelTranscription(true);
                    return;
                }
                Lyrics current = callbacks.getCurrentLyrics();
                String text = null;
                if (current != null && !current.isEmpty() && current != Lyrics.NOT_FOUND) {
                    StringBuilder joined = createJoined(current, callbacks.getCurrentTrack());
                    text = joined.toString();
                }
                if (text == null || text.trim().isEmpty()) {
                    Utils.showToastShort(str("morphe_music_lyrics_transcribe_no_text"));
                    text = null;
                }
                callbacks.startTranscription(text);
            });
        }

        // Lets the user detect sections when automatic detection missed them or was off when the track loaded.
        if (canSearch && SectionDetector.isEnabled()
                && SectionDetector.needsDetection(callbacks.getCurrentLyrics())) {
            Button sectionButton = CustomDialog.createButton(context, "", null);
            addTallButton(content, sectionButton);

            callbacks.setDialogSectionButton(sectionButton);
            callbacks.updateSectionButton();

            sectionButton.setOnClickListener(view -> {
                if (manager.hasPendingSections()) {
                    manager.applyPendingSections();
                    if (dialogRef[0] != null) dialogRef[0].dismissImmediately();
                } else {
                    Lyrics current = callbacks.getCurrentLyrics();
                    if (current == null || current.isEmpty() || current == Lyrics.NOT_FOUND) {
                        Utils.showToastShort(str("morphe_music_lyrics_ai_section_no_text"));
                    } else {
                        manager.requestSectionDetection();
                    }
                }
            });
        }

        LinearLayout sheet = SheetBottomDialog.createMainLayout(context);
        sheet.setPadding(Dim.dp(20), 0, Dim.dp(20), Dim.dp(16));
        sheet.addView(SheetBottomDialog.createTitle(context,
                str("morphe_music_lyrics_search_dialog_title")));
        SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, sheet);
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            dialogRef[0] = null;
            callbacks.onSearchDialogDismiss();
        });

        Button okButton = pillButton(context,
                ResourceUtils.getSystemStringByLocale("ok",
                        BaseSettings.MORPHE_LANGUAGE.get().getLocale()),
                ThemeUtils.getOkButtonTextColor(), ThemeUtils.getOkButtonBackgroundColor(),
                () -> {
                    if (!manager.hasSearchProviders()) {
                        Utils.showToastShort(str("morphe_music_lyrics_search_no_providers"));
                        return;
                    }
                    String title = titleInput.getText().toString().trim();
                    String artist = artistInput.getText().toString().trim();
                    if (title.isEmpty() || artist.isEmpty()) {
                        Utils.showToastShort(str("morphe_music_lyrics_search_empty"));
                        return;
                    }
                    boolean defaultTerms = title.equals(defaultTitle)
                            && artist.equals(defaultArtist);
                    callbacks.onConfirmSearch(title, artist, defaultTerms);
                    dialog.dismiss();
                });
        ScrollView scroll = SheetBottomDialog.createCappedScrollView(context, 70);
        scroll.addView(content);
        sheet.addView(scroll);
        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.addView(okButton, new LinearLayout.LayoutParams(0, Dim.dp(48), 1));
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = Dim.dp(12);
        sheet.addView(actions, actionsParams);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dialog.show();
        titleInput.requestFocus();

        // One round per dialog, fetched once it is on screen so the first keystroke never
        // waits for MusicBrainz.
        String titleSuggestion = titleInput.getText().toString();
        String artistSuggestion = artistInput.getText().toString();
        Utils.runOnBackgroundThread(() -> {
            List<String> titles = LyricsRequests.MusicBrainzClient.suggestTitles(titleSuggestion);
            List<String> artists = LyricsRequests.MusicBrainzClient.suggestArtists(artistSuggestion);
            Utils.runOnMainThread(() -> {
                if (titles.isEmpty() && artists.isEmpty()) {
                    return;
                }
                if (dialogRef[0] != dialog || !dialog.isShowing()) {
                    return;
                }
                if (!titles.isEmpty()) {
                    LyricsSearchUI.setSuggestionAdapter(context, titleInput, titles);
                }
                if (!artists.isEmpty()) {
                    LyricsSearchUI.setSuggestionAdapter(context, artistInput, artists);
                }
            });
        });
    }

    /**
     * Parses and saves the picked file off the main thread. The file is kept for the song the
     * dialog was opened on, and only shown if that song is still the one playing.
     */
    private static void importTtml(LyricsManager manager, TrackInfo track, String videoId,
                                   @Nullable Uri uri, SlideDialog[] dialogRef) {
        if (uri == null) {
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            Lyrics imported = ImportedLyricsStore.importFile(videoId, uri, track);
            Utils.runOnMainThread(() -> {
                if (imported == null) {
                    Utils.showToastShort(str("morphe_music_lyrics_import_ttml_invalid"));
                    return;
                }
                if (!manager.publishImported(videoId, imported)) {
                    Utils.showToastShort(str("morphe_music_lyrics_import_ttml_stale"));
                    return;
                }
                Utils.showToastShort(str("morphe_music_lyrics_import_ttml_success"));
                SlideDialog dialog = dialogRef[0];
                if (dialog != null) {
                    dialog.dismissImmediately();
                }
            });
        });
    }

    /** Adds a full-width 48dp button below the other search controls. */
    private static void addTallButton(LinearLayout content, Button button) {
        ThemedInput.addButton(content, button);
        button.setMinHeight(Dim.dp(48));
        ((LinearLayout.LayoutParams) button.getLayoutParams()).height = Dim.dp(48);
    }

    /** A 48dp pill action button styled like the playback speed sheet actions. */
    private static Button pillButton(Context context, String label, int textColor,
                                     int background, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPaddingRelative(Dim.dp(8), 0, Dim.dp(8), 0);
        button.setStateListAnimator(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(Dim.dp(24));
        shape.setColor(background);
        int ripple = (textColor & 0x00FFFFFF) | 0x29000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private static StringBuilder createJoined(Lyrics current, TrackInfo track) {
        StringBuilder joined = new StringBuilder();
        for (String line : LyricsTextUtils.visibleLines(current, track)) {
            joined.append(line).append('\n');
        }
        return joined;
    }
}
