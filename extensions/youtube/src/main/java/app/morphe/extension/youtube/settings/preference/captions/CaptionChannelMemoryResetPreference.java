/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.WindowManager;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Forgets the saved caption choices of the current channel or of all channels.
 * The preference key selects the choice, and is the prefix of the strings used.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionChannelMemoryResetPreference extends Preference implements SettingPreference {
    private static final String BILINGUAL_KEY = Settings.BILINGUAL_CAPTION_CHANNEL_MEMORY.key + "_reset";

    public CaptionChannelMemoryResetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        // The choices are saved by their own setting, so this preference saves nothing.
        setPersistent(false);
        updateSummary();
    }

    private Choice choice() {
        return BILINGUAL_KEY.equals(getKey()) ? Choice.BILINGUAL : Choice.VISIBILITY;
    }

    private void updateSummary() {
        // Saved choices can be cleared even if channel memory is turned off.
        final boolean saved = CaptionChannelMemory.hasChoices(choice());
        setEnabled(saved);
        setSummary(str(getKey() + (saved ? "_summary" : "_empty")));
    }

    @Override
    public void updateFromSetting() {
        updateSummary();
    }

    @Override
    protected void onClick() {
        try {
            final Choice choice = choice();
            final String channelId = VideoInformation.getChannelId();
            var builder = new CustomDialog.Builder(getContext())
                    .setTitle(getTitle().toString())
                    .setMessage(str(getKey() + "_message"))
                    .setOkButton(str("morphe_caption_channel_memory_all_channels"), () -> {
                        CaptionChannelMemory.clear(choice);
                        updateSummary();
                        Utils.showToastShort(str(getKey() + "_done"));
                    })
                    .setCancelButton();
            if (CaptionChannelMemory.hasChoice(choice, channelId)) {
                builder.setNeutralButton(str("morphe_caption_channel_memory_current_channel"), () -> {
                    CaptionChannelMemory.clear(choice, channelId);
                    updateSummary();
                    Utils.showToastShort(str(getKey() + "_current_done"));
                });
            }
            builder.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Could not show the reset channel caption choices dialog", ex);
        }
    }
}
