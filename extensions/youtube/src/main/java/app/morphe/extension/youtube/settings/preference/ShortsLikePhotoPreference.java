/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.utils.DocumentPicker;
import app.morphe.extension.youtube.patches.shortslikephoto.ShortsCustomLikePatch;
import app.morphe.extension.youtube.patches.shortslikephoto.ShortsLikePhotoSettings;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the photo of the Shorts liked heart, or changes or removes the picked photo.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ShortsLikePhotoPreference extends Preference {

    public static final int PICK_PHOTO_REQUEST_CODE = 0xC003;

    private static WeakReference<ShortsLikePhotoPreference> shownPreference = new WeakReference<>(null);

    public ShortsLikePhotoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        shownPreference = new WeakReference<>(this);
        updateTitle();
    }

    private void updateTitle() {
        setTitle(str(ShortsLikePhotoSettings.hasPhoto()
                ? "morphe_shorts_like_photo_studio_change"
                : "morphe_shorts_like_photo_studio_pick"));
        // The preview only follows the settings, and the photo is not one of them.
        notifyChanged();
    }

    @Override
    protected void onClick() {
        if (!ShortsLikePhotoSettings.hasPhoto()) {
            openPicker();
            return;
        }
        CustomDialogListPreference.createActionListDialog(getContext(), str("morphe_shorts_like_photo_title"),
                new CharSequence[]{
                        str("morphe_shorts_like_photo_studio_change"),
                        str("morphe_settings_remove")
                }, index -> {
                    if (index == 0) {
                        openPicker();
                    } else {
                        ShortsLikePhotoSettings.clearPhoto();
                        updateTitle();
                    }
                }).show();
    }

    private static void openPicker() {
        DocumentPicker.open(PICK_PHOTO_REQUEST_CODE, "image/*");
    }

    /**
     * Called by the settings fragment with the result of the file picker.
     */
    public static void handleActivityResult(Context context, int resultCode, @Nullable Intent data) {
        DocumentPicker.importPickedFile(context, resultCode, data,
                (appContext, uri, fileName) -> ShortsLikePhotoSettings.importPhoto(appContext, uri),
                fileName -> {
                    Settings.SHORTS_LIKE_PHOTO_ENABLED.save(true);
                    ShortsCustomLikePatch.invalidateAll();
                    Utils.showToastShort(str("morphe_shorts_like_photo_toast_updated"));

                    ShortsLikePhotoPreference preference = shownPreference.get();
                    if (preference != null) {
                        preference.updateTitle();
                    }
                },
                str("morphe_shorts_like_photo_toast_invalid"));
    }
}
