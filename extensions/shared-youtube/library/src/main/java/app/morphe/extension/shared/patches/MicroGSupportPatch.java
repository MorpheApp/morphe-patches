/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2907
 * https://github.com/MorpheApp/morphe-patches/pull/5743
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 * https://github.com/MorpheApp/morphe-patches/pull/7036
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.SharedYouTubeSettings.GMS_CORE_IGNORED_CONFLICTS;
import static app.morphe.extension.shared.settings.SharedYouTubeSettings.GMS_CORE_UPDATE_DIALOG_LAST_SHOWN;
import static app.morphe.extension.shared.settings.SharedYouTubeSettings.MICROG_REMOTE_AUTH;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.HashUtils;

@SuppressWarnings("unused")
public class MicroGSupportPatch {
    private static final String GMS_CORE_PACKAGE_NAME
            = getGmsCoreVendorGroupId() + ".android.gms";
    private static final Uri GMS_CORE_PROVIDER
            = Uri.parse("content://" + getGmsCoreVendorGroupId() + ".android.gsf.gservices/prefix");
    private static final String GMS_CORE_REMOTE_AUTH_ACTIVITY_CLASS
            = "org.microg.gms.auth.AskPackageOverrideActivity";
    private static final String PUSH_TOKEN_VERSION_SEPARATOR = "|";
    private static final String MORPHE_PACKAGE_NAME_PREFIX = "app.morphe.";

    /**
     * Injection point. Some GmsCore variants do not expose the rewritten Cast controller action.
     * Skip SDK initialization in that case, before it can schedule connection retries.
     */
    public static boolean hasCastControllerService(Context context) {
        return hasService(context, GMS_CORE_PACKAGE_NAME + ".cast.service.BIND_CAST_DEVICE_CONTROLLER_SERVICE");
    }

    /**
     * @return If the installed GmsCore has a service with this action.
     */
    public static boolean hasService(Context context, String serviceAction) {
        Intent intent = new Intent(serviceAction).setPackage(GMS_CORE_PACKAGE_NAME);
        return context.getPackageManager().resolveService(intent, 0) != null;
    }

    private static final String DONT_KILL_MY_APP_URL
            = "https://dontkillmyapp.com/";
    private static final Route DONT_KILL_MY_APP_MANUFACTURER_API
            = new Route(Route.Method.GET, "/api/v2/{manufacturer}.json");
    private static final String DONT_KILL_MY_APP_NAME_PARAMETER
            = "?app=MicroG";
    private static final String BUILD_MANUFACTURER
            = Build.MANUFACTURER.toLowerCase(Locale.ROOT).replace(" ", "-");

    /**
     * Latest stable Morphe MicroG release, written by its release workflow. A raw file is used
     * instead of the GitHub API, which has a low rate limit for requests without a login.
     */
    private static final String MICROG_LATEST_RELEASE_URL =
            "https://raw.githubusercontent.com/MorpheApp/morphe-microg/main/microg-release.json";

    /**
     * SHA-256 digest of the signing certificate used by official Morphe MicroG releases.
     * Verified against the release APKs (e.g. 7.1.0 and 7.1.1).
     */
    private static final String OFFICIAL_MICROG_SIGNING_CERT_SHA256 =
            "0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7";

    /**
     * Morphe MicroG settings activity. It checks for updates and shows its own update dialog
     * when started with {@link #MICROG_EXTRA_CHECK_UPDATE}.
     */
    private static final String MICROG_SETTINGS_ACTIVITY = "org.microg.gms.ui.MainSettingsActivity";

    /**
     * Intent extra that makes Morphe MicroG check for an update and show it, even if the user
     * ignored that version in MicroG before.
     */
    private static final String MICROG_EXTRA_CHECK_UPDATE = "extra_check_update";

    /**
     * Minimum time between two MicroG update dialogs, so a user who ignores the update
     * is reminded again later.
     */
    private static final long MICROG_UPDATE_DIALOG_INTERVAL_MILLIS = 48 * 60 * 60 * 1000L;

    /**
     * Other package names that may hold a different MicroG install, which prevents Morphe MicroG
     * from being installed or working correctly.
     * <p>
     * Google Play services is deliberately not checked: only a rooted or signature spoofing
     * setup can install another MicroG under that name, and genuine Google Play services
     * coexists with Morphe MicroG without any problem.
     */
    private static final String[] CONFLICTING_GMS_PACKAGE_NAMES = {
            "com.mgoogle.android.gms",  // Older MicroG spoof builds.
            "org.microg.gms",           // Alternate MicroG package name.
    };

    /**
     * Package name of MicroG 7 and older. Morphe MicroG 8.0 is installed next to it instead of
     * updating it, and copies the accounts from it.
     */
    private static final String OLD_MICROG_PACKAGE_NAME = "app.revanced.android.gms";

    /**
     * Platform extra (hidden from the public SDK) that makes the system uninstaller remove the
     * package for every user instead of only the current one.
     */
    private static final String EXTRA_UNINSTALL_ALL_USERS =
            "android.intent.extra.UNINSTALL_ALL_USERS";

    /**
     * Delay between two uninstallation requests, so the system can show each of them.
     */
    private static final long UNINSTALL_PROMPT_DELAY_MILLIS = 1500;

    /**
     * If a manufacturer specific page exists on DontKillMyApp.
     */
    @Nullable
    private static volatile Boolean DONT_KILL_MY_APP_MANUFACTURER_SUPPORTED;

    /**
     * Whether 'Sign in to Google apps' is enabled.
     * Set once the context is available.
     */
    @Nullable
    private static volatile Boolean REMOTE_AUTH_ENABLED;

    /**
     * Whether {@link #GMS_CORE_REMOTE_AUTH_ACTIVITY_CLASS} is exported.
     * Set once the context is available.
     */
    @Nullable
    private static volatile Boolean REMOTE_AUTH_SUPPORTED;

    @SuppressWarnings("SameReturnValue")
    private static String getOriginalPackageName() {
        return null; // Modified during patching.
    }

    /**
     * @return Package names of other apps that some ROMs turn on features for, separated by commas.
     */
    @SuppressWarnings("SameReturnValue")
    private static String getRomPackageNames() {
        return ""; // Modified during patching.
    }

    /**
     * Account capabilities of child, supervised and teen accounts, as Base32 of "303-cap", "1242-cap",
     * "1786-cap" and "322-cap". GmsCore allows the capabilities it can not look up, so every account got
     * the defaults of a supervised or teen account, such as the bedtime, break and Shorts feed limit
     * reminders turned on, which are set again for each account that is used for the first time,
     * such as after switching account or clearing the app data.
     * Google Play services denies them for other accounts.
     */
    private static final List<String> SUPERVISED_ACCOUNT_CAPABILITIES = List.of(
            "gmydglldmfya",
            "gezdimrnmnqxa",
            "ge3tqnrnmnqxa",
            "gmzdelldmfya"
    );

    /**
     * Injection point.
     *
     * @return If the account capability check is denied without asking GmsCore.
     */
    public static boolean denySupervisedAccountCapability(@Nullable String[] capabilities) {
        if (capabilities != null) {
            for (String capability : capabilities) {
                if (SUPERVISED_ACCOUNT_CAPABILITIES.contains(capability)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return If `MicroG support` was included during patching. A root installation does not have it,
     *         but an app with the original package name can.
     */
    public static boolean isPatchIncluded() {
        return getOriginalPackageName() != null;
    }

    /**
     * @return If the current package name is the same as the original unpatched app.
     *         If `MicroG support` was not included during patching, this returns true;
     */
    public static boolean isPackageNameOriginal() {
        String originalPackageName = getOriginalPackageName();
        return originalPackageName == null
                || originalPackageName.equals(Utils.getContext().getPackageName());
    }

    /**
     * @return If Morphe MicroG provides its own services to the current package name.
     */
    public static boolean isPackageNameSupported() {
        if (isPackageNameOriginal()) {
            return true;
        }
        String packageName = Utils.getContext().getPackageName();
        return packageName.startsWith(MORPHE_PACKAGE_NAME_PREFIX)
                || Arrays.asList(getRomPackageNames().split(",")).contains(packageName);
    }

    /**
     * Injection point.
     * <p>
     * A push token only works with the GmsCore install that issued it, but Firebase keeps using the
     * cached one until the app is updated. Saving the install with the app version makes Firebase
     * request another token after GmsCore was replaced.
     */
    public static String getPushTokenVersion(String appVersion) {
        if (!Utils.isContextSet()) return appVersion;

        PackageInfo gmsCore = getPackageInfoForUser(
                Utils.getContext(), GMS_CORE_PACKAGE_NAME, currentUserId(), null);
        // Unlike the update time, the install time stays the same when GmsCore is updated.
        return gmsCore == null
                ? appVersion
                : appVersion + PUSH_TOKEN_VERSION_SEPARATOR + gmsCore.firstInstallTime;
    }

    /**
     * Injection point.
     *
     * @param cachedVersion Version the token was saved with. Null if saved by an old Firebase version.
     * @return If the cached push token was issued to this app version by the installed GmsCore.
     */
    public static boolean isPushTokenVersionCurrent(String appVersion, @Nullable String cachedVersion) {
        if (cachedVersion == null) return false;

        // Firebase can start before the extension. GmsCore is compared the next time Firebase checks.
        if (!Utils.isContextSet()) {
            return cachedVersion.equals(appVersion)
                    || cachedVersion.startsWith(appVersion + PUSH_TOKEN_VERSION_SEPARATOR);
        }

        final boolean current = cachedVersion.equals(getPushTokenVersion(appVersion));
        if (!current) Logger.printDebug(() -> "Push token is outdated, saved with version: " + cachedVersion);
        return current;
    }

    /**
     * @return If the installed GmsCore can give out tokens of other Google apps.
     */
    public static boolean isRemoteAuthSupported() {
        Boolean supported = REMOTE_AUTH_SUPPORTED;
        if (supported == null) {
            if (!Utils.isContextSet()) {
                // Checked again once the context is available.
                return false;
            }

            supported = false;
            if (isPatchIncluded()) {
                try {
                    supported = Utils.getContext().getPackageManager().getActivityInfo(
                            new ComponentName(GMS_CORE_PACKAGE_NAME, GMS_CORE_REMOTE_AUTH_ACTIVITY_CLASS), 0
                    ).exported;
                } catch (PackageManager.NameNotFoundException ex) {
                    Logger.printDebug(() -> "GmsCore remote auth activity not found", ex);
                }
            }
            REMOTE_AUTH_SUPPORTED = supported;
        }

        return supported;
    }

    /**
     * @return If 'Sign in to Google apps' is enabled and supported by the installed GmsCore.
     */
    public static boolean isRemoteAuthEnabled() {
        Boolean enabled = REMOTE_AUTH_ENABLED;
        if (enabled == null) {
            if (!Utils.isContextSet()) {
                Logger.printInfo(() -> "Cannot check isRemoteAuthEnabled, context is not set");
                return false;
            }

            enabled = MICROG_REMOTE_AUTH.get() && isRemoteAuthSupported();
            REMOTE_AUTH_ENABLED = enabled;
        }

        return enabled;
    }

    private static void open(Activity context, String queryOrLink) {
        Logger.printInfo(() -> "Opening link: " + queryOrLink);

        Intent intent;
        try {
            // Check if queryOrLink is a valid URL.
            new URL(queryOrLink);

            intent = new Intent(Intent.ACTION_VIEW, Uri.parse(queryOrLink));
        } catch (MalformedURLException e) {
            intent = new Intent(Intent.ACTION_WEB_SEARCH);
            intent.putExtra(SearchManager.QUERY, queryOrLink);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);

        // Gracefully exit, otherwise the broken app will continue to run.
        System.exit(0);
    }

    private static void showBatteryOptimizationDialog(Activity context,
                                                      String dialogMessageRef,
                                                      String positiveButtonTextRef,
                                                      DialogInterface.OnClickListener onPositiveClickListener) {
        // Use a delay to allow the activity to finish initializing.
        // Otherwise, if device is in dark mode the dialog is shown with wrong color scheme.
        Utils.runOnMainThreadDelayed(() -> {
            if (!ActivityUtils.isActive(context)) {
                return;
            }

            // Create the custom dialog.
            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("microg_dialog_title"))
                    .setMessage(str(dialogMessageRef))
                    .setOkButton(str(positiveButtonTextRef), () -> onPositiveClickListener.onClick(null, 0))
                    .build();

            Dialog dialog = customDialog.getDialog();

            // Do not set cancelable too false to allow using back button to skip the action,
            // just in case the battery change can never be satisfied.
            dialog.setCancelable(true);

            // Show the dialog
            dialog.show();
        }, 100);
    }

    /**
     * Injection point.
     */
    public static void checkGmsCore(Activity context) {
        try {
            // Verify the user has not included GmsCore for a root installation.
            // MicroG Support changes the package name, but with a mounted installation
            // all manifest changes are ignored and the original package name is used.
            // Must check both original package name and if resources load correctly
            // to allow changing to original package name with YT Music.
            if (isPackageNameOriginal() && ResourceUtils.getIdentifier(
                    ResourceType.STRING, "microg_dialog_title") == 0) {
                Logger.printInfo(() -> "App is mounted with root, but GmsCore patch was included");
                // Cannot use localize text here, since the app will load resources
                // from the unpatched app and all patch strings are missing.
                Utils.showToastLong("Do not include 'MicroG support' patch with root install");

                // Do not exit. If the app exits before launch completes (and without
                // opening another activity), then on some devices such as Pixel phone Android 10
                // no toast will be shown and the app will continually relaunch
                // with the appearance of a hung app.
                open(context, "https://morphe.software");
                return;
            }

            // Users of MicroG 7 and older already have MicroG, so tell them why they must install
            // it again. Checked before conflicting installs, because those do not keep Morphe MicroG
            // from being installed, and the app closes itself while no usable MicroG is installed.
            if (isOnlyOldMicroGInstalled()) {
                Logger.printInfo(() -> "Only the old MicroG is installed");
                OldMicroGActivity.replaceApp(context);
                return;
            }

            // Find every MicroG install and verify the installed Morphe MicroG is signed by the
            // official key, since an installation signed by another key cannot be updated.
            List<VariantPackage> variants = findMicroGVariants(context);
            List<VariantPackage> conflicts = new ArrayList<>();
            boolean officialGmsCoreInstalled = false;
            for (VariantPackage variant : variants) {
                if (variant.officialMicroG) {
                    if (variant.userId == currentUserId()) {
                        officialGmsCoreInstalled = true;
                    }
                } else {
                    conflicts.add(variant);
                }
            }

            // A conflicting install (Morphe MicroG signed by a different key, or another MicroG
            // under a different package name) prevents Morphe MicroG from being installed or
            // working, and should be removed first. The user can also keep using the app with
            // the conflicting installs, which is remembered until they change.
            boolean conflictsIgnored = false;
            if (!conflicts.isEmpty()) {
                String conflictsSignature = conflictSignature(conflicts);
                conflictsIgnored = conflictsSignature.equals(GMS_CORE_IGNORED_CONFLICTS.get());

                if (!conflictsIgnored) {
                    showMicroGConflictDialog(context, conflicts, conflictsSignature);
                    return;
                }
            }

            // Verify Morphe MicroG is installed. Conflicting installs that were ignored are
            // accepted as well, since they still provide GmsCore.
            if (!officialGmsCoreInstalled && !conflictsIgnored) {
                Logger.printInfo(() -> "GmsCore was not found");

                // Ask to uninstall only MicroG packages that are installed for any user,
                // so we don't trigger "App not found" warnings for uninstalled packages.
                List<String> installedPackageNames = new ArrayList<>();
                for (VariantPackage variant : variants) {
                    if (!installedPackageNames.contains(variant.packageName)) {
                        installedPackageNames.add(variant.packageName);
                    }
                }

                for (int i = installedPackageNames.size() - 1; i >= 0; i--) {
                    uninstallForAllUsers(context, installedPackageNames.get(i));
                }

                // Cannot show a dialog and must show a toast,
                // because on some installations the app crashes before a dialog can be displayed.
                Utils.showToastLong(str("microg_toast_not_installed_message"));

                // The download page is opened only after every confirmation dialog was sent to the
                // user. Opening it earlier would put the page in front of the dialogs and leave the
                // uninstallation requests unconfirmed.
                Utils.runOnMainThreadDelayed(() -> openGmsCoreDownload(context),
                        UNINSTALL_PROMPT_DELAY_MILLIS * (installedPackageNames.size() + 1));
                return;
            }

            // Check if GmsCore is outdated. An installation signed by a different key cannot be
            // updated by installing a Morphe MicroG release, so it is not asked to update.
            if (officialGmsCoreInstalled) {
                checkForMicroGUpdate(context);
            }

            // Check if GmsCore is whitelisted from battery optimizations.
            if (context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) {
                // Ignore Android Automotive devices (Google built-in),
                // as there is no way to disable battery optimizations.
                Logger.printDebug(() -> "Device is Android Automotive");
            } else if (batteryOptimizationsEnabled(context)) {
                Logger.printInfo(() -> "GmsCore is not whitelisted from battery optimizations");

                if (SharedSettings.MICROG_BATTERY_OPTIMIZATION_DIALOG.get()) {
                    showBatteryOptimizationDialog(context,
                            "microg_dialog_not_whitelisted_using_battery_optimizations_message",
                            "morphe_settings_continue",
                            (dialog, id) -> openGmsCoreDisableBatteryOptimizationsIntent(context));
                    return;
                }
            }

            // Check if GmsCore is currently running in the background.
            try (var client = context.getContentResolver().acquireContentProviderClient(GMS_CORE_PROVIDER)) {
                if (client == null) {
                    Logger.printInfo(() -> "GmsCore is not running in the background");

                    if (SharedSettings.MICROG_BATTERY_OPTIMIZATION_DIALOG.get()) {
                        checkIfDontKillMyAppSupportsManufacturer();

                        showBatteryOptimizationDialog(context,
                                "microg_dialog_not_whitelisted_not_allowed_in_background_message",
                                "microg_dialog_open_website_text",
                                (dialog, id) -> openDontKillMyApp(context));
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "checkGmsCore failure", ex);
        }
    }

    /**
     * @return If this app needs Morphe MicroG, but only MicroG 7 or older is installed.
     *         If `MicroG support` was not included during patching, this returns false.
     */
    public static boolean isOnlyOldMicroGInstalled() {
        if (!isPatchIncluded()) return false;

        Context context = Utils.getContext();
        final int userId = currentUserId();
        return getPackageInfoForUser(context, GMS_CORE_PACKAGE_NAME, userId, null) == null
                && getPackageInfoForUser(context, OLD_MICROG_PACKAGE_NAME, userId, null) != null;
    }

    /**
     * Finds every MicroG / Google Play services install that could conflict with Morphe MicroG.
     * The current user is always scanned, and so is every profile of it the app is allowed to
     * query (such as the work profile).
     */
    private static List<VariantPackage> findMicroGVariants(Context context) {
        List<VariantPackage> variants = new ArrayList<>();
        final int currentUserId = currentUserId();

        scanUser(context, currentUserId, null, variants);

        try {
            // noinspection WrongConstant
            UserManager userManager = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (userManager != null) {
                List<UserHandle> profiles = userManager.getUserProfiles();
                for (UserHandle handle : profiles) {
                    int userId = userHandleIdentifier(handle);
                    if (userId < 0 || userId == currentUserId) continue;
                    scanUser(context, userId, handle, variants);
                }
            }
        } catch (Exception ex) {
            // A profile that cannot be listed has no installs that can be found.
            Logger.printInfo(() -> "Could not check for MicroG variants", ex);
        }

        return variants;
    }

    /**
     * @return Every package name that can hold a MicroG install, without duplicates.
     */
    private static String[] getMicroGPackageNames() {
        List<String> packageNames = new ArrayList<>();
        addPackageName(packageNames, GMS_CORE_PACKAGE_NAME);
        for (String packageName : CONFLICTING_GMS_PACKAGE_NAMES) {
            addPackageName(packageNames, packageName);
        }
        return packageNames.toArray(new String[0]);
    }

    private static void addPackageName(List<String> packageNames, @Nullable String packageName) {
        if (packageName != null && !packageNames.contains(packageName)) {
            packageNames.add(packageName);
        }
    }

    /**
     * Records every candidate package that is installed for the given user.
     *
     * @param handle The user handle of that user, or null when it is not known.
     */
    private static void scanUser(Context context, int userId, @Nullable UserHandle handle,
                                 List<VariantPackage> variants) {
        for (String packageName : getMicroGPackageNames()) {
            PackageInfo info = getPackageInfoForUser(context, packageName, userId, handle);
            if (info == null) continue;

            final boolean officialMicroG = packageName.equals(GMS_CORE_PACKAGE_NAME)
                    // Signed by the official Morphe MicroG signing key.
                    && matchesSigningCert(info);

            variants.add(new VariantPackage(packageName, userId, info.versionName, officialMicroG));
        }
    }

    /**
     * @return The user id of the current process.
     */
    private static int currentUserId() {
        return Process.myUid() / 100000;
    }

    /**
     * Queries a package for the given user. The current user is queried directly, other users are
     * queried through a context scoped to that user when the device allows it, and otherwise
     * through the hidden {@code PackageManager.getPackageInfoAsUser}.
     *
     * @return The package information, or null when the package is not installed for that user
     *         or when that user cannot be queried at all.
     */
    @Nullable
    private static PackageInfo getPackageInfoForUser(Context context, String packageName, int userId,
                                                     @Nullable UserHandle handle) {
        if (userId == currentUserId()) {
            try {
                // Direct call; available in every SDK.
                return context.getPackageManager().getPackageInfo(packageName, signatureFlags());
            } catch (PackageManager.NameNotFoundException ex) {
                return null;
            }
        }

        // Public API: use a context scoped to the other user.
        if (handle != null && CREATE_CONTEXT_AS_USER != null) {
            try {
                Context userContext = (Context) CREATE_CONTEXT_AS_USER.invoke(context, handle, 0);
                if (userContext != null) {
                    return userContext.getPackageManager()
                            .getPackageInfo(packageName, signatureFlags());
                }
            } catch (PackageManager.NameNotFoundException ex) {
                return null;
            } catch (InvocationTargetException | IllegalAccessException ex) {
                if (ex.getCause() instanceof PackageManager.NameNotFoundException) return null;
            }
        }

        // Hidden API fallback, not available to every app.
        if (PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER == null) {
            return null;
        }
        try {
            return (PackageInfo) PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER.invoke(
                    context.getPackageManager(), packageName, signatureFlags(), userId);
        } catch (InvocationTargetException | IllegalAccessException ex) {
            Logger.printInfo(() -> "Could not get package info of user: " + userId, ex);
            return null;
        }
    }

    /**
     * @return The id of the given user handle, or -1 if it cannot be resolved.
     */
    private static int userHandleIdentifier(UserHandle handle) {
        try {
            if (USER_HANDLE_GET_IDENTIFIER == null) return -1;
            Object result = USER_HANDLE_GET_IDENTIFIER.invoke(handle);
            return result instanceof Integer ? (Integer) result : -1;
        } catch (InvocationTargetException | IllegalAccessException ex) {
            Logger.printInfo(() -> "Could not get user id", ex);
            return -1;
        }
    }

    /**
     * Public API since API 24, but missing from some compile SDKs. Resolved lazily at runtime.
     */
    @Nullable
    private static final Method CREATE_CONTEXT_AS_USER = getCreateContextAsUserMethod();

    /**
     * Hidden API, resolved lazily at runtime and skipped when it is not available.
     */
    @Nullable
    private static final Method PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER = getPackageInfoAsUserMethod();

    /**
     * Hidden API, resolved lazily at runtime and skipped when it is not available.
     */
    @Nullable
    private static final Method USER_HANDLE_GET_IDENTIFIER = getUserHandleIdentifierMethod();

    @Nullable
    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method getCreateContextAsUserMethod() {
        try {
            return Context.class.getMethod("createContextAsUser", UserHandle.class, int.class);
        } catch (NoSuchMethodException ex) {
            return null;
        }
    }

    @Nullable
    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method getPackageInfoAsUserMethod() {
        try {
            return PackageManager.class.getMethod(
                    "getPackageInfoAsUser", String.class, int.class, int.class);
        } catch (NoSuchMethodException ex) {
            return null;
        }
    }

    @Nullable
    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method getUserHandleIdentifierMethod() {
        try {
            return UserHandle.class.getMethod("getIdentifier");
        } catch (NoSuchMethodException ex) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static int signatureFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return PackageManager.GET_SIGNING_CERTIFICATES;
        }
        return PackageManager.GET_SIGNATURES;
    }

    /**
     * @return If any certificate of the package, including the certificates of a signing key
     *         rotation, matches the expected SHA-256 digest.
     */
    @SuppressWarnings("deprecation")
    private static boolean matchesSigningCert(PackageInfo packageInfo) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (packageInfo.signingInfo == null) return false;
                if (matchesAnySigningCert(packageInfo.signingInfo.getApkContentsSigners())) {
                    return true;
                }
                // A rotated signing key keeps the old certificate in the history.
                return matchesAnySigningCert(packageInfo.signingInfo.getSigningCertificateHistory());
            }
            return matchesAnySigningCert(packageInfo.signatures);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not check signature", ex);
            return false;
        }
    }

    private static boolean matchesAnySigningCert(@Nullable Signature[] signatures) {
        if (signatures == null) return false;
        for (Signature signature : signatures) {
            if (MicroGSupportPatch.OFFICIAL_MICROG_SIGNING_CERT_SHA256.equalsIgnoreCase(
                    HashUtils.toHex(HashUtils.hash(HashUtils.SHA_256, signature.toByteArray())))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return A value that identifies the conflicting installs, used to remember which installs
     *         the user chose to ignore. Installing or updating a MicroG variant changes it,
     *         which asks again.
     */
    private static String conflictSignature(List<VariantPackage> conflicts) {
        List<String> entries = new ArrayList<>();
        for (VariantPackage variant : conflicts) {
            entries.add(variant.packageName + "@" + variant.userId + "@" + variant.versionName);
        }
        Collections.sort(entries);

        StringBuilder signature = new StringBuilder();
        for (String entry : entries) {
            if (Utils.isNotEmpty(signature)) signature.append(';');
            signature.append(entry);
        }
        return signature.toString();
    }

    /**
     * Shows a dialog listing every conflicting MicroG install, with an action to uninstall them
     * all before installing Morphe MicroG, and an action to keep using the app as it is.
     */
    private static void showMicroGConflictDialog(Activity context, List<VariantPackage> conflicts,
                                                 String conflictsSignature) {
        // Use a delay to allow the activity to finish initializing.
        // Otherwise, if device is in dark mode the dialog is shown with wrong color scheme.
        Utils.runOnMainThreadDelayed(() -> {
            if (!ActivityUtils.isActive(context)) {
                return;
            }

            StringBuilder list = new StringBuilder();
            for (VariantPackage variant : conflicts) {
                if (Utils.isNotEmpty(list)) list.append('\n');
                list.append(variant);
            }

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("microg_dialog_title"))
                    .setMessage(str("microg_dialog_conflict_message", list))
                    .setOkButton(str("microg_dialog_uninstall_text"),
                            () -> uninstallConflictingMicroG(context, conflicts))
                    // Remember which installs were ignored, and only ask again when they change.
                    .setNeutralButton(str("microg_dialog_ignore_text"),
                            () -> GMS_CORE_IGNORED_CONFLICTS.save(conflictsSignature))
                    .build();

            Dialog dialog = customDialog.getDialog();
            dialog.setCancelable(true);
            dialog.show();
        }, 100);
    }

    /**
     * Starts the system uninstall flow for every conflicting package, spacing out the
     * confirmation prompts so each one can appear. Every copy of the package is removed,
     * including copies installed for other users. After all are removed, reopening the app
     * will prompt to install the official Morphe MicroG.
     */
    private static void uninstallConflictingMicroG(Activity context, List<VariantPackage> conflicts) {
        // Ask to uninstall each package only once, even when it is installed for several users,
        // since uninstalling removes it for every user at once.
        List<String> packageNames = new ArrayList<>();
        for (VariantPackage variant : conflicts) {
            if (!packageNames.contains(variant.packageName)) {
                packageNames.add(variant.packageName);
            }
        }

        for (int i = 0, size = packageNames.size(); i < size; i++) {
            String packageName = packageNames.get(i);
            Utils.runOnMainThreadDelayed(() -> uninstallForAllUsers(context, packageName),
                    UNINSTALL_PROMPT_DELAY_MILLIS * i);
        }
    }

    /**
     * Asks the system uninstaller to remove the package for every user, since copies that are
     * installed for another user cannot be removed from here, but still keep Morphe MicroG from being
     * installed or working.
     */
    @SuppressWarnings("deprecation")
    private static void uninstallForAllUsers(Context context, String packageName) {
        try {
            Intent intent = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                    Uri.parse("package:" + packageName));
            intent.putExtra(EXTRA_UNINSTALL_ALL_USERS, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception ex) {
            // The system uninstaller is part of every device, so this cannot normally happen.
            Logger.printInfo(() -> "Could not uninstall: " + packageName, ex);
        }
    }

    /**
     * A MicroG / Google Play services install found on the device.
     *
     * @param officialMicroG True if this is Morphe MicroG signed by the official key.
     */
    private record VariantPackage(String packageName, int userId, @Nullable String versionName,
                                  boolean officialMicroG) {

        @NonNull
        @Override
        public String toString() {
            // Uninstall removes the package for every user,
            // so the user it belongs to does not have to be stated here.
            return str("microg_dialog_conflict_entry",
                    (versionName == null) ? packageName : versionName);
        }
    }

    private static void showOutdatedMicroGDialog(Activity context, String installedVersion, String latestVersion) {
        // Use a delay to allow the activity to finish initializing.
        // Otherwise, if device is in dark mode the dialog is shown with wrong color scheme.
        Utils.runOnMainThreadDelayed(() -> {
            if (!ActivityUtils.isActive(context)) {
                return;
            }

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("microg_dialog_title"))
                    .setMessage(str("microg_dialog_outdated_message", installedVersion, latestVersion))
                    .setOkButton(str("morphe_settings_update"), () -> updateMicroG(context, installedVersion))
                    // Dismiss. The dialog is shown again after the update dialog interval.
                    .setNeutralButton(str("microg_dialog_ignore_text"), () -> {})
                    .build();

            Dialog dialog = customDialog.getDialog();
            dialog.setCancelable(true);
            dialog.show();
        }, 100);
    }

    /**
     * Opens the update dialog of Morphe MicroG if it can update itself,
     * otherwise opens the MicroG download page.
     */
    private static void updateMicroG(Activity context, String installedVersion) {
        if (canMicroGSelfUpdate(installedVersion)) {
            try {
                Logger.printInfo(() -> "Opening MicroG update");
                Intent intent = new Intent()
                        .setClassName(GMS_CORE_PACKAGE_NAME, MICROG_SETTINGS_ACTIVITY)
                        .putExtra(MICROG_EXTRA_CHECK_UPDATE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(intent);

                // Exit, since updating MicroG stops the GmsCore connections of this app.
                System.exit(0);
                return;
            } catch (ActivityNotFoundException ex) {
                Logger.printException(() -> "Could not open MicroG update", ex);
            }
        }

        openGmsCoreDownload(context);
    }

    /**
     * @return If the installed Morphe MicroG can update itself. Only called for Morphe MicroG
     *         signed by the official key.
     */
    private static boolean canMicroGSelfUpdate(String installedVersion) {
        MicroGVersion version = MicroGVersion.parse(installedVersion);
        return version != null && version.canSelfUpdate();
    }

    /**
     * Compares the installed MicroG version against the latest stable version fetched from GitHub,
     * and shows the update dialog when the installed version is older. Runs in the background.
     */
    private static void checkForMicroGUpdate(Activity context) {
        Utils.runOnBackgroundThread(() -> {
            try {
                String installedVersionName = context.getPackageManager()
                        .getPackageInfo(GMS_CORE_PACKAGE_NAME, 0).versionName;
                MicroGVersion installedVersion = MicroGVersion.parse(installedVersionName);
                if (installedVersion == null) {
                    // Unknown installed version format, do not nag the user.
                    return;
                }

                String latestVersionName = fetchLatestMicroGVersion();
                MicroGVersion latestVersion = MicroGVersion.parse(latestVersionName);
                if (latestVersion == null || !installedVersion.isOutdated(latestVersion)) {
                    // Version could not be fetched, or MicroG is already up to date.
                    return;
                }

                final long now = System.currentTimeMillis();
                final long lastShown = GMS_CORE_UPDATE_DIALOG_LAST_SHOWN.get();
                if (now >= lastShown && now - lastShown < MICROG_UPDATE_DIALOG_INTERVAL_MILLIS) {
                    // The user was already asked recently.
                    return;
                }
                GMS_CORE_UPDATE_DIALOG_LAST_SHOWN.save(now);

                Utils.runOnMainThread(() -> showOutdatedMicroGDialog(context, installedVersionName, latestVersionName));
            } catch (Exception ex) {
                // MicroG keeps working, so a failed check is only informational.
                Logger.printInfo(() -> "Could not check for MicroG update", ex);
            }
        });
    }

    /**
     * @return The latest stable MicroG version name from the main branch of the MicroG repository,
     *         or null if it could not be fetched or parsed.
     */
    @Nullable
    private static String fetchLatestMicroGVersion() throws IOException {
        HttpURLConnection connection = Requester.openConnection(MICROG_LATEST_RELEASE_URL);
        connection.setFixedLengthStreamingMode(0);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        final int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            connection.disconnect();
            return null;
        }
        try {
            String version = Requester.parseJSONObjectAndDisconnect(connection).optString("version");
            // Merging the dev branch into main briefly brings a dev release file to main.
            if (version.isEmpty() || version.contains("-")) {
                return null;
            }
            return version;
        } catch (JSONException ex) {
            Logger.printInfo(() -> "Could not parse release", ex);
            return null;
        }
    }

    @SuppressLint("BatteryLife") // Permission is part of GmsCore
    private static void openGmsCoreDisableBatteryOptimizationsIntent(Activity activity) {
        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        intent.setData(Uri.fromParts("package", GMS_CORE_PACKAGE_NAME, null));
        activity.startActivityForResult(intent, 0);
    }

    private static void checkIfDontKillMyAppSupportsManufacturer() {
        Utils.runOnBackgroundThread(() -> {
            try {
                final long start = System.currentTimeMillis();
                HttpURLConnection connection = Requester.getConnectionFromRoute(
                        DONT_KILL_MY_APP_URL, DONT_KILL_MY_APP_MANUFACTURER_API, BUILD_MANUFACTURER);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);

                final boolean supported = connection.getResponseCode() == 200;
                Logger.printInfo(() -> "Manufacturer is " + (supported ? "" : "NOT ")
                        + "listed on DontKillMyApp: " + BUILD_MANUFACTURER
                        + " fetch took: " + (System.currentTimeMillis() - start) + "ms");
                DONT_KILL_MY_APP_MANUFACTURER_SUPPORTED = supported;
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not check if manufacturer is listed on DontKillMyApp: "
                        + BUILD_MANUFACTURER, ex);
                DONT_KILL_MY_APP_MANUFACTURER_SUPPORTED = null;
            }
        });
    }

    private static void openDontKillMyApp(Activity activity) {
        Boolean manufacturerSupported = DONT_KILL_MY_APP_MANUFACTURER_SUPPORTED;

        String manufacturerPageToOpen;
        if (manufacturerSupported == null) {
            // Fetch has not completed yet. Only happens on extremely slow internet connections
            // and the user spends less than 1 second reading what's on screen.
            // Instead of waiting for the fetch (which may time out),
            // open the website without a vendor.
            manufacturerPageToOpen = "";
        } else if (manufacturerSupported) {
            manufacturerPageToOpen = BUILD_MANUFACTURER;
        } else {
            // No manufacturer specific page exists. Open the general page.
            manufacturerPageToOpen = "general";
        }

        open(activity, DONT_KILL_MY_APP_URL + manufacturerPageToOpen + DONT_KILL_MY_APP_NAME_PARAMETER);
    }

    /**
     * @return If GmsCore is not whitelisted from battery optimizations.
     */
    private static boolean batteryOptimizationsEnabled(Context context) {
        var powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return !powerManager.isIgnoringBatteryOptimizations(GMS_CORE_PACKAGE_NAME);
    }

    /**
     * Opens the MicroG download page and closes the app.
     */
    static void openGmsCoreDownload(Activity context) {
        open(context, getGmsCoreDownload());
    }

    private static String getGmsCoreDownload() {
        //noinspection SwitchStatementWithTooFewBranches
        return switch (getGmsCoreVendorGroupId()) {
            case "app.morphe" -> "https://morphe.software/microg";
            default -> getGmsCoreVendorGroupId() + ".android.gms";
        };
    }

    @SuppressWarnings("SameReturnValue")
    public static String getGmsCoreVendorGroupId() {
        return "app.morphe"; // Modified during patching.
    }
}
