/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("deprecation")
public final class TTMLFilePicker extends Fragment {

    private static final int REQUEST_CODE_OPEN_TTML = 9482;
    private static final String TAG = "MorpheTTMLPickerFragment";

    public interface OnFilePickedListener {
        void onFilePicked(@Nullable Uri uri);
    }

    private OnFilePickedListener listener;

    public static void pickTTMLFile(OnFilePickedListener listener) {
        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing()) {
            Logger.printDebug(() -> "Activity not available for TTML picker");
            return;
        }

        FragmentManager fm = activity.getFragmentManager();
        Fragment existing = fm.findFragmentByTag(TAG);
        if (existing != null) {
            fm.beginTransaction().remove(existing).commitAllowingStateLoss();
        }

        TTMLFilePicker fragment = new TTMLFilePicker();
        fragment.listener = listener;
        fm.beginTransaction().add(fragment, TAG).commitAllowingStateLoss();
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/ttml+xml",
                "text/xml",
                "application/xml",
                "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_CODE_OPEN_TTML);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to launch file picker", ex);
            cleanup();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_OPEN_TTML) {
            Uri uri = (resultCode == Activity.RESULT_OK && data != null) ? data.getData() : null;
            if (listener != null) {
                listener.onFilePicked(uri);
            }
            cleanup();
        }
    }

    private void cleanup() {
        Activity activity = getActivity();
        if (activity != null && !activity.isFinishing()) {
            activity.getFragmentManager().beginTransaction()
                    .remove(this)
                    .commitAllowingStateLoss();
        }
    }
}
