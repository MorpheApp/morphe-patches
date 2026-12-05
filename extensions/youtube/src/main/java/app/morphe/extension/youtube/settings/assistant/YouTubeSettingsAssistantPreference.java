/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.assistant;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.assistant.SettingsAssistantHost;
import app.morphe.extension.assistant.SettingsAssistantPreference;

@SuppressWarnings("unused")
public final class YouTubeSettingsAssistantPreference extends SettingsAssistantPreference {
    public YouTubeSettingsAssistantPreference(Context context) {
        super(context);
    }

    public YouTubeSettingsAssistantPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected SettingsAssistantHost createHost() {
        return new YouTubeSettingsAssistantHost(getContext());
    }
}
