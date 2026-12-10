/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.assistant.LyricsEmbeddingBridge;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;

/**
 * Switch for the on-device similarity filter. It cannot be turned on until the LiteRT-LM search
 * model has been downloaded; turning it off is always allowed.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsEmbeddingFilterPreference extends BooleanSettingPreference {

    public LyricsEmbeddingFilterPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public LyricsEmbeddingFilterPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public LyricsEmbeddingFilterPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public LyricsEmbeddingFilterPreference(Context context) {
        super(context);
    }

    public LyricsEmbeddingFilterPreference(Context context,
                                           app.morphe.extension.shared.settings.BooleanSetting setting) {
        super(context, setting);
    }

    @Override
    protected void onClick() {
        if (!isChecked() && !LyricsEmbeddingBridge.isAvailable(getContext())) {
            // Model not downloaded: keep the switch off and show the summary explaining why.
            setChecked(false);
            notifyChanged();
            return;
        }
        super.onClick();
    }
}
