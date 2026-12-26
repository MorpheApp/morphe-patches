/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.utils.DocumentPicker;

/**
 * Picks the photo behind the lyrics, or changes or removes the picked photo.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsBackgroundPhotoPreference extends Preference {

    private static final int PICK_PANEL_PHOTO_REQUEST_CODE = 0xC026;
    private static final int PICK_FULLSCREEN_PHOTO_REQUEST_CODE = 0xC027;

    private final boolean fullscreen = LyricsAppearanceUi.isFullscreenRow(this);

    public LyricsBackgroundPhotoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private boolean hasPhoto() {
        return LyricsBackgroundStyle.hasSavedSurfacePhoto(getContext(), fullscreen);
    }

    @Override
    public CharSequence getSummary() {
        return str(hasPhoto()
                ? "morphe_music_lyrics_panel_bg_photo_saved"
                : "morphe_music_lyrics_panel_bg_photo_empty");
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        View view = super.onCreateView(parent);
        LyricsAppearanceUi.followPhotoAndFont(view, this::notifyChanged);
        return view;
    }

    @Override
    protected void onClick() {
        if (!hasPhoto()) {
            openPicker();
            return;
        }
        CustomDialogListPreference.createActionListDialog(getContext(), getTitle(),
                new CharSequence[]{
                        str("morphe_music_lyrics_panel_bg_choose_photo"),
                        str("morphe_settings_remove")
                }, index -> {
                    if (index == 0) {
                        openPicker();
                    } else {
                        LyricsBackgroundStyle.clearSurfacePhoto(getContext(), fullscreen);
                        LyricsBackgroundStyle.notifyPhotoChanged();
                    }
                }).show();
    }

    private void openPicker() {
        DocumentPicker.open(fullscreen ? PICK_FULLSCREEN_PHOTO_REQUEST_CODE : PICK_PANEL_PHOTO_REQUEST_CODE, "image/*");
    }

    /**
     * Called by the settings fragment with the result of a file picker, which can be of another preference.
     */
    static void handleActivityResult(Context context, int requestCode, int resultCode, @Nullable Intent data) {
        if (requestCode != PICK_PANEL_PHOTO_REQUEST_CODE && requestCode != PICK_FULLSCREEN_PHOTO_REQUEST_CODE) {
            return;
        }
        final boolean fullscreen = requestCode == PICK_FULLSCREEN_PHOTO_REQUEST_CODE;
        DocumentPicker.importPickedFile(context, resultCode, data,
                (appContext, uri, fileName) -> LyricsBackgroundStyle.saveSurfacePhotoBitmap(
                        appContext, fullscreen, LyricsBackgroundStyle.decodeSampledImage(appContext, uri)),
                fileName -> {
                    LyricsBackgroundStyle.saveSurfaceMode(fullscreen, BackgroundMode.CUSTOM_IMAGE);
                    LyricsBackgroundStyle.notifyPhotoChanged();
                    Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
                },
                str("morphe_music_lyrics_share_photo_failed"));
    }
}
