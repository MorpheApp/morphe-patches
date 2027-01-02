/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.widget.ImageButton;

import app.morphe.extension.music.patches.SpectrogramPatch.SpectrogramButton;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Spectrogram button in the top bar of the player, inflated from the layout of the patch.
 */
@SuppressLint("AppCompatCustomView")
@SuppressWarnings("unused")
public final class SpectrogramPlayerButton extends ImageButton {

    public SpectrogramPlayerButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPadding(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        setScaleType(ScaleType.FIT_CENTER);
        setImageDrawable(new SpectrogramIcon(SpectrogramIcon.Type.SPECTROGRAM));
        // The color of the icons of the app, which follows a custom theme color.
        setColorFilter(ResourceUtils.getColor("ytm_color_white", Color.WHITE));
        setContentDescription(str("morphe_music_spectrogram_title"));
        setOnClickListener(view -> {
            try {
                if (!Utils.isFastClick()) SpectrogramScreen.show(getContext());
            } catch (Exception ex) {
                Logger.printException(() -> "Could not show the spectrogram", ex);
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            PlayerTopBar.setButtonShown(this, Settings.SPECTROGRAM.get() == SpectrogramButton.TOP_BAR);
        } catch (Exception ex) {
            Logger.printException(() -> "Spectrogram button attach failure", ex);
        }
    }
}
