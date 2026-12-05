/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.assistant;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.assistant.SettingsAssistantHost;
import app.morphe.extension.assistant.SettingsAssistantPreference;

@SuppressWarnings("unused")
public final class MusicSettingsAssistantPreference extends SettingsAssistantPreference {
    public MusicSettingsAssistantPreference(Context context) {
        super(context);
    }

    public MusicSettingsAssistantPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected SettingsAssistantHost createHost() {
        return new MusicSettingsAssistantHost(getContext());
    }
}
