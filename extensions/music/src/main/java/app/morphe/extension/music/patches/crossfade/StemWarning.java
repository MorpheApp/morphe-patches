/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Tells the user when separate fades of vocals, drums, bass and melody turn off because the
 * phone is too slow, or on again, and lets them check the speed again.
 */
public final class StemWarning {

    /**
     * @param load Measured load of the separation, where 1 is real time.
     * @param on   If the phone is fast enough.
     */
    private record Result(double load, boolean on) {
    }

    /**
     * Result not shown yet, such as while the app is in the background.
     */
    @Nullable
    private static volatile Result pending;

    /**
     * Activity with the dialog open. Only used on the main thread.
     */
    private static WeakReference<Activity> shownIn = new WeakReference<>(null);

    private StemWarning() {
    }

    static void show(double measuredLoad) {
        show(new Result(measuredLoad, false));
    }

    static void showOn(double measuredLoad) {
        show(new Result(measuredLoad, true));
    }

    private static void show(Result result) {
        pending = result;
        Utils.runOnMainThread(StemWarning::showPending);
    }

    static void toastOn(double measuredLoad) {
        Utils.showToastShort(str("morphe_music_crossfade_stems_still_on", speed(measuredLoad)));
    }

    public static void onActivityStart() {
        if (pending != null) Utils.runOnMainThread(StemWarning::showPending);
    }

    private static String speed(double load) {
        double speed = Engine.stemSpeed(load);
        if (Double.isInfinite(speed)) return "∞";
        return String.format(Locale.US, speed < 10 ? "%.1f" : "%.0f", speed);
    }

    private static void showPending() {
        try {
            Result result = pending;
            if (result == null) return;
            Activity activity = Utils.getActivity();
            // Stays pending until the app is in front again.
            if (!ActivityUtils.isActive(activity)) return;
            pending = null;
            // A result that arrives while the dialog is open is not shown later. A dialog closed
            // together with its activity, such as by a rotation, does not call the dismiss listener.
            if (ActivityUtils.isActive(shownIn.get())) return;

            CustomDialog.Builder builder = new CustomDialog.Builder(activity);
            String detail = str("morphe_music_crossfade_stems_slow_detail", speed(result.load));
            if (result.on) {
                builder.setTitle(str("morphe_music_crossfade_stems_on_title"))
                        .setMessage(str("morphe_music_crossfade_stems_on_message") + "\n\n" + detail);
            } else {
                builder.setTitle(str("morphe_music_crossfade_stems_slow_title"))
                        .setMessage(str("morphe_music_crossfade_stems_slow_message") + "\n\n" + detail
                                + "\n" + str("morphe_music_crossfade_stems_slow_hint"))
                        .setNeutralButton(str("morphe_music_crossfade_stems_slow_retry"), StemWarning::checkAgain);
            }
            Dialog dialog = builder.setOkButton().build().getDialog();
            // Shows up while the app is in use, so a tap beside it does not close it unread.
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnDismissListener(d -> shownIn = new WeakReference<>(null));
            dialog.show();
            shownIn = new WeakReference<>(activity);
            CrossfadeLog.info(result.on ? "stems on dialog shown" : "stem warning shown");
        } catch (Exception ex) {
            Logger.printException(() -> "StemWarning showPending failure", ex);
        }
    }

    private static void checkAgain() {
        CrossfadeLog.info("stem check run again by the user");
        Utils.showToastShort(str("morphe_music_crossfade_stems_slow_running"));
        Utils.runOnBackgroundThread(Engine::measureStemsAgain);
    }
}
