/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import android.content.pm.PackageManager;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public final class InstalledPackages {

    private InstalledPackages() {
    }

    /**
     * @return If the app is installed and not disabled. Is false if the manifest of this app does not declare
     *         that it can see the package.
     */
    public static boolean isEnabled(String packageName) {
        try {
            if (Utils.getContext().getPackageManager().getApplicationInfo(packageName, 0).enabled) {
                Logger.printDebug(() -> "App installed: " + packageName);
                return true;
            }
        } catch (PackageManager.NameNotFoundException ex) {
            Logger.printDebug(() -> "App not installed: " + packageName);
        }
        return false;
    }
}
