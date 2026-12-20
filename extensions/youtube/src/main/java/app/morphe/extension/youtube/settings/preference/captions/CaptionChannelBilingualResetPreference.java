/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionChannelBilingualResetPreference extends Preference {
    public CaptionChannelBilingualResetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    @Override
    public boolean isEnabled() {
        return super.isEnabled() && CaptionChannelMemory.hasBilingualChoices();
    }

    @Override
    public CharSequence getSummary() {
        return str(isEnabled()
                ? "morphe_bilingual_channel_memory_reset_summary"
                : "morphe_bilingual_channel_memory_reset_empty");
    }

    @Override
    protected void onClick() {
        if (!CaptionChannelMemory.hasBilingualChoices()) return;
        String channelId = VideoInformation.getChannelId();
        boolean currentChannel = CaptionChannelMemory.hasBilingualChoiceForChannel(channelId);
        var builder = new CustomDialog.Builder(getContext())
                .setTitle(getTitle().toString())
                .setMessage(str("morphe_bilingual_channel_memory_reset_message"))
                .setOkButton(str("morphe_bilingual_channel_memory_reset_all"), () -> {
                    CaptionChannelMemory.clearBilingual();
                    notifyChanged();
                    Utils.showToastShort(str("morphe_bilingual_channel_memory_reset_done"));
                })
                .setCancelButton();
        if (currentChannel) {
            builder.setNeutralButton(str("morphe_bilingual_channel_memory_reset_current"), () -> {
                CaptionChannelMemory.clearBilingualForChannel(channelId);
                notifyChanged();
                Utils.showToastShort(str("morphe_bilingual_channel_memory_reset_current_done"));
            });
        }
        builder.show();
    }
}
