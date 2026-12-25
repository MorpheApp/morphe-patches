/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6183
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.app.FragmentTransaction;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Opens the system file picker for a TTML file. A headless fragment receives the result, since
 * the lyrics panel is not an activity.
 */
@SuppressWarnings("deprecation")
public final class TTMLFilePicker extends Fragment {

    public interface Callback {
        /**
         * Called on the main thread.
         *
         * @param uri The picked file, or null if the user backed out.
         */
        void onFilePicked(@Nullable Uri uri);
    }

    private static final int REQUEST_CODE = 0x77AE;
    private static final String FRAGMENT_TAG = "MorpheTTMLFilePicker";

    /**
     * Android has no MIME type for TTML files, so most file managers report them as XML or as
     * plain bytes.
     */
    private static final String[] MIME_TYPES = {
            "application/ttml+xml",
            "application/xml",
            "text/xml",
            "text/plain",
            "application/octet-stream"
    };

    @Nullable
    private Callback callback;

    static void pick(Callback callback) {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null || activity.isFinishing()) {
                Logger.printDebug(() -> "No activity to open the TTML file picker from");
                return;
            }

            FragmentManager manager = activity.getFragmentManager();
            TTMLFilePicker picker = new TTMLFilePicker();
            picker.callback = callback;
            FragmentTransaction transaction = manager.beginTransaction();
            Fragment existing = manager.findFragmentByTag(FRAGMENT_TAG);
            if (existing != null) {
                transaction.remove(existing);
            }
            transaction.add(picker, FRAGMENT_TAG).commitAllowingStateLoss();
        } catch (Exception ex) {
            Logger.printException(() -> "pick failure", ex);
        }
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (callback == null) {
            // Restored after the activity was recreated: whoever asked for the file is gone.
            remove();
            return;
        }

        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, MIME_TYPES);
            startActivityForResult(intent, REQUEST_CODE);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open the TTML file picker", ex);
            callback = null;
            remove();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CODE) {
            return;
        }

        Callback picked = callback;
        callback = null;
        remove();
        if (picked != null) {
            picked.onFilePicked(resultCode == Activity.RESULT_OK && data != null
                    ? data.getData()
                    : null);
        }
    }

    private void remove() {
        try {
            FragmentManager manager = getFragmentManager();
            if (manager != null && isAdded()) {
                manager.beginTransaction().remove(this).commitAllowingStateLoss();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "remove failure", ex);
        }
    }
}
