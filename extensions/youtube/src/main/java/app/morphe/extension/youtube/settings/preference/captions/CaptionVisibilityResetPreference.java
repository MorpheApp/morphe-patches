/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionVisibilityResetPreference extends Preference {
    public CaptionVisibilityResetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    @Override
    public boolean isEnabled() {
        return super.isEnabled()
                && (AutoCaptionsPatch.hasRememberedChoice(false) || AutoCaptionsPatch.hasRememberedChoice(true));
    }

    @Override
    public CharSequence getSummary() {
        return str(isEnabled() ? "morphe_caption_reset_cc_summary" : "morphe_caption_reset_cc_empty");
    }

    void refresh() {
        notifyChanged();
    }

    @Override
    protected void onClick() {
        boolean videos = AutoCaptionsPatch.hasRememberedChoice(false);
        boolean shorts = AutoCaptionsPatch.hasRememberedChoice(true);
        if (!videos && !shorts) return;

        String videoAction = str("morphe_caption_reset_watch_cc");
        String shortsAction = str("morphe_caption_reset_shorts_cc");
        String[] actions = videos && shorts ? new String[]{videoAction, shortsAction}
                : new String[]{videos ? videoAction : shortsAction};
        CaptionDialogs.show(CustomDialogListPreference.createActionListDialog(getContext(), getTitle(), actions,
                index -> {
                    boolean resetShorts = !videos || index == 1;
                    AutoCaptionsPatch.resetRememberedChoice(resetShorts);
                    refresh();
                    Utils.showToastShort(str(resetShorts
                            ? "morphe_caption_reset_shorts_done" : "morphe_caption_reset_watch_done"));
                }));
    }
}
