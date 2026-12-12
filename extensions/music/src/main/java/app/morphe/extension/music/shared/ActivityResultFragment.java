/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Starts an activity for its result from code that has no activity of its own, such as a dialog.
 */
@SuppressWarnings("deprecation")
public final class ActivityResultFragment extends Fragment {

    public interface ResultCallback {
        /**
         * Called on the main thread.
         *
         * @param data The result data, or null if there is none.
         */
        void onResult(int resultCode, @Nullable Intent data);
    }

    private static final String TAG = "MorpheActivityResultFragment";
    private static final int REQUEST_CODE = 0xC492;

    @Nullable
    private Intent intent;
    @Nullable
    private ResultCallback callback;

    /**
     * The system recreates the fragment with this constructor, without the callback,
     * if the activity is recreated while the other activity is open.
     */
    public ActivityResultFragment() {
    }

    /**
     * @return False if the activity could not be started.
     */
    public static boolean start(Context context, Intent intent, ResultCallback callback) {
        Activity activity = findActivity(context);
        if (activity == null || activity.isFinishing()) return false;

        FragmentManager manager = activity.getFragmentManager();
        ActivityResultFragment fragment = new ActivityResultFragment();
        fragment.intent = intent;
        fragment.callback = callback;
        try {
            Fragment existing = manager.findFragmentByTag(TAG);
            var transaction = manager.beginTransaction();
            if (existing != null) transaction.remove(existing);
            transaction.add(fragment, TAG).commitAllowingStateLoss();
            manager.executePendingTransactions();
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not start: " + intent, ex);
            return false;
        }
    }

    @Nullable
    private static Activity findActivity(@Nullable Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) return activity;
            context = wrapper.getBaseContext();
        }
        return null;
    }

    @Override
    public void onCreate(@Nullable android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (intent == null) {
            // Recreated without the callback.
            remove();
            return;
        }
        try {
            startActivityForResult(intent, REQUEST_CODE);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not start: " + intent, ex);
            deliver(Activity.RESULT_CANCELED, null);
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE) deliver(resultCode, data);
    }

    private void deliver(int resultCode, @Nullable Intent data) {
        ResultCallback resultCallback = callback;
        callback = null;
        remove();
        if (resultCallback != null) resultCallback.onResult(resultCode, data);
    }

    private void remove() {
        FragmentManager manager = getFragmentManager();
        if (manager != null && isAdded()) {
            manager.beginTransaction().remove(this).commitAllowingStateLoss();
        }
    }
}
