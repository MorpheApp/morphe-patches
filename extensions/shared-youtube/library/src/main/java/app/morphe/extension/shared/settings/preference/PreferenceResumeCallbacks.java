/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.preference.Preference;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Runs an action when an activity of the app resumes while a preference is shown,
 * such as when the user comes back from installing another app.
 */
@SuppressWarnings("deprecation")
final class PreferenceResumeCallbacks implements Application.ActivityLifecycleCallbacks {

    private final Preference preference;
    private final Runnable onResumed;

    PreferenceResumeCallbacks(Preference preference, Runnable onResumed) {
        this.preference = preference;
        this.onResumed = onResumed;
    }

    /**
     * Call when the preference is attached to the hierarchy.
     */
    void register() {
        ((Application) preference.getContext().getApplicationContext()).registerActivityLifecycleCallbacks(this);
    }

    /**
     * Call when the preference is removed.
     */
    void unregister() {
        ((Application) preference.getContext().getApplicationContext()).unregisterActivityLifecycleCallbacks(this);
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        Logger.printDebug(() -> "onActivityResumed");
        onResumed.run();
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
        // onPrepareForRemoval() is not called when the settings Activity is destroyed.
        if (activity == preference.getContext()) {
            activity.getApplication().unregisterActivityLifecycleCallbacks(this);
        }
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle bundle) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle bundle) {
    }
}
