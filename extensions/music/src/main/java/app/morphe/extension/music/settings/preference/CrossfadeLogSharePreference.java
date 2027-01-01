/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;

import java.io.File;

import app.morphe.extension.music.patches.crossfade.CrossfadeLog;
import app.morphe.extension.music.patches.crossfade.CrossfadeLogProvider;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Shares the saved debug log. Disabled while there is none.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeLogSharePreference extends Preference {

    public CrossfadeLogSharePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        boolean saved = CrossfadeLog.isSaved();
        if (isEnabled() != saved) view.post(() -> setEnabled(saved));
    }

    @Override
    protected void onClick() {
        if (!CrossfadeLog.isSaved()) {
            Utils.showToastShort(str("morphe_music_crossfade_debug_log_share_empty"));
            setEnabled(false);
            return;
        }
        CrossfadeLog.forShare(this::share);
    }

    private void share(File file) {
        if (file == null) {
            Utils.showToastShort(str("morphe_music_crossfade_debug_log_share_empty"));
            return;
        }
        Context context = getContext();
        try {
            Uri uri = CrossfadeLogProvider.uriFor(context, file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            // the grant only reaches the receiving app through the clip
            send.setClipData(ClipData.newRawUri("crossfade_log", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            Intent chooser = Intent.createChooser(send, str("morphe_music_crossfade_debug_log_share_title"));
            if (!(context instanceof Activity)) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        } catch (Exception ex) {
            Logger.printException(() -> "Crossfade: debug log not shared", ex);
        }
    }
}
