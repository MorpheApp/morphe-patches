/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5737
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionAppearancePreference extends Preference {
    public CaptionAppearancePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSummary(str("morphe_caption_appearance_editor_summary"));
    }

    public static boolean isPatchIncluded() {
        return false; // Patched on versions with native wrapping and vertical placement hooks.
    }

    @Override
    protected void onClick() {
        getContext().startActivity(new Intent(getContext(), CaptionAppearanceActivity.class));
    }

}
