/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;

/** Keep a caption dialog alive across pauses, but never beyond its own activity. */
public final class CaptionDialogs implements Application.ActivityLifecycleCallbacks {
    private final Activity host;
    private final Runnable close;

    CaptionDialogs(Activity host, Runnable close) {
        this.host = host;
        this.close = close;
        host.getApplication().registerActivityLifecycleCallbacks(this);
    }

    void release() {
        host.getApplication().unregisterActivityLifecycleCallbacks(this);
    }

    public static boolean show(Dialog dialog) {
        return show(dialog, null);
    }

    public static boolean show(Dialog dialog, @Nullable Runnable dismissed) {
        return show(dialog, dialog::show, dismissed);
    }

    public static void show(MultiChoiceDialog.Builder choices) {
        var dialog = choices.build();
        show(dialog.getDialog(), () -> dialog.showFullHeight(true), null);
    }

    private static boolean show(Dialog dialog, Runnable display, @Nullable Runnable dismissed) {
        Activity host = Utils.findActivity(dialog.getContext());
        if (host == null || host.isFinishing() || host.isDestroyed()) return false;
        display.run();
        var owner = new CaptionDialogs(host, dialog::dismiss);
        dialog.setOnDismissListener(ignored -> {
            owner.release();
            if (dismissed != null) dismissed.run();
        });
        return true;
    }

    @Override public void onActivityDestroyed(@NonNull Activity activity) {
        if (activity == host) close.run();
    }
    @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {}
    @Override public void onActivityStarted(@NonNull Activity activity) {}
    @Override public void onActivityResumed(@NonNull Activity activity) {}
    @Override public void onActivityPaused(@NonNull Activity activity) {}
    @Override public void onActivityStopped(@NonNull Activity activity) {}
    @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {}
}
