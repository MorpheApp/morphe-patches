/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.annotation.NonNull;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Removes the rounded corners of the album art of the player.
 */
@SuppressWarnings("unused")
public final class SharpAlbumArtCornersPatch {

    private static final ViewOutlineProvider SQUARE_OUTLINE = new ViewOutlineProvider() {
        @Override
        public void getOutline(@NonNull View view, @NonNull Outline outline) {
            outline.setRect(0, 0, view.getWidth(), view.getHeight());
        }
    };

    private SharpAlbumArtCornersPatch() {
    }

    /**
     * Injection point.
     */
    public static void setPlayerThumbnail(ImageView thumbnail) {
        if (!Settings.SHARP_ALBUM_ART_CORNERS.get()) return;

        try {
            applySquareCorners(thumbnail);
            // The app can set the clip again when it binds new artwork.
            thumbnail.getViewTreeObserver().addOnPreDrawListener(() -> {
                if (!Settings.SHARP_ALBUM_ART_CORNERS.get()) return true;
                applySquareCorners(thumbnail);
                return true;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerThumbnail failure", ex);
        }
    }

    private static void applySquareCorners(ImageView thumbnail) {
        if (thumbnail.getClipToOutline()) {
            thumbnail.setClipToOutline(false);
        }
        if (thumbnail.getOutlineProvider() != SQUARE_OUTLINE) {
            thumbnail.setOutlineProvider(SQUARE_OUTLINE);
        }
    }
}
