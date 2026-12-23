/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

@SuppressWarnings("unused")
public class ExportLogToClipboardPreference extends SettingsFragmentPreference {

    public ExportLogToClipboardPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ExportLogToClipboardPreference(Context context) {
        super(context);
    }

    @Override
    protected void showDialog(AbstractPreferenceFragment fragment) {
        fragment.showLogDialog();
    }
}
