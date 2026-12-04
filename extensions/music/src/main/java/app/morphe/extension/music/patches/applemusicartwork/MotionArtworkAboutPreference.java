/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.applemusicartwork;

import android.content.Context;
import android.text.Html;
import android.text.Spanned;
import android.preference.Preference;
import android.util.AttributeSet;

/** Provides formatted motion-artwork information with an inline GitHub link. */
@SuppressWarnings("unused")
public final class MotionArtworkAboutPreference extends Preference {
    public MotionArtworkAboutPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        CharSequence summary = getSummary();
        if (summary != null) {
            Spanned formattedSummary = Html.fromHtml(summary.toString(), Html.FROM_HTML_MODE_LEGACY);
            setSummary(formattedSummary);
        }
    }
}
