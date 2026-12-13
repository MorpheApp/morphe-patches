/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.WindowManager;

import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.shared.Logger;

/**
 * Sets the AI endpoint of Ask Music, which is the endpoint of the lyrics AI features unless it has its own.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class AskMusicAiPreference extends Preference {

    public AskMusicAiPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public AskMusicAiPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public AskMusicAiPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AskMusicAiPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        if (getContext() instanceof Activity activity) showDialog(activity, () -> {});
    }

    /**
     * @param onSaved Runs after the endpoint is saved.
     */
    public static void showDialog(Activity activity, Runnable onSaved) {
        try {
            LyricsProviderConfigDialog.compatibleDialog(activity, Feature.ASK_MUSIC,
                    null, null, onSaved, null).show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Could not show the AI endpoint dialog", ex);
        }
    }

    /**
     * @return The reasoning effort of the AI endpoint of Ask Music, as the endpoint dialog shows it.
     */
    public static String reasoningEffortLabel() {
        return LyricsProviderConfigDialog.reasoningEffortLabel(
                LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC).reasoningEffort());
    }
}
