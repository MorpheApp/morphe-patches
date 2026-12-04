/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.content.Context;
import android.text.Html;
import android.text.Spanned;
import android.preference.Preference;
import android.util.AttributeSet;

/** Shows the HTML formatted information of the animated artwork settings. */
@SuppressWarnings({"unused", "deprecation"})
public final class AnimatedArtworkAboutPreference extends Preference {
    public AnimatedArtworkAboutPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        CharSequence summary = getSummary();
        if (summary != null) {
            Spanned formattedSummary = Html.fromHtml(summary.toString(), Html.FROM_HTML_MODE_LEGACY);
            setSummary(formattedSummary);
        }
    }
}
