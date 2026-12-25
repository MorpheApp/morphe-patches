/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import android.app.Activity;
import android.os.Bundle;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.MicroGSupportPatch;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.ui.ReminderDialog;

/**
 * Gets the tokens of the app from Morphe MicroG, so its own video streams work without spoofing them.
 */
@SuppressWarnings("unused")
public class MicroGStreamSpoofingPatch {
    private static final String PO_TOKEN_SERVICE_SUFFIX = ".potokens.service.START";

    /**
     * How Morphe MicroG gets the tokens of the app.
     */
    public enum MicroGStreamSpoofing {
        DISABLED(null, null),
        /**
         * Made on the device. Does not work with YouTube Music.
         */
        LOCAL("app.morphe.microg.local", "Local token"),
        /**
         * Made by Morphe.
         */
        API("app.morphe.microg.api", "API token");

        /**
         * The service of Morphe MicroG, which all other apps do not use. Null to not change the service.
         */
        @Nullable
        private final String serviceAction;

        /**
         * Friendly name displayed in stats for nerds.
         */
        @Nullable
        private final String friendlyName;

        MicroGStreamSpoofing(@Nullable String servicePrefix, @Nullable String friendlyName) {
            this.serviceAction = servicePrefix == null ? null : servicePrefix + PO_TOKEN_SERVICE_SUFFIX;
            this.friendlyName = friendlyName;
        }

        public static MicroGStreamSpoofing getDefault() {
            if (!isMicroGSpoofingSupported()) {
                return DISABLED;
            }
            return IS_YOUTUBE_MUSIC ? API : LOCAL;
        }
    }

    public static final class MicroGStreamSpoofingAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isMicroGSpoofingSupported();
        }
    }

    public static final class SpoofVideoStreamsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !useMicroGSpoofing();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.MICROG_STREAM_SPOOFING);
        }
    }

    public static final class StatsForNerdsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return useMicroGSpoofing() || SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.MICROG_STREAM_SPOOFING, SharedYouTubeSettings.SPOOF_VIDEO_STREAMS);
        }
    }

    private static final String MORPHE_PACKAGE_NAME_PREFIX = "app.morphe.";

    private static final String API_STATEMENT_KEY = "app.morphe.microg.api.statement";
    /**
     * Forks and derivative works must change this statement, because it is not true for them.
     * <p>
     * The terms of the NOTICE file (GPLv3 Section 7c) prohibit misrepresenting the origin of this code,
     * and require that modified versions are marked as different from the original. A fork or derivative work
     * that keeps this text claims to be the official Morphe patches, which these terms do not allow.
     * <p>
     * The Morphe token API is not part of this code and has no open source license. It is a private service that
     * only the official Morphe patches may use. Forks and derivative works must use local spoofing or
     * 'Spoof video streams' instead.
     */
    private static final String API_STATEMENT = "This app was patched with the official patches of "
            + "https://github.com/MorpheApp/morphe-patches, and not with a fork or derivative work. "
            + "I understand that the Morphe token API is a private service, is not open source, "
            + "and must not be used by any other project.";

    /**
     * Error of the player if YouTube stops sending the video, because the app has no token that works.
     */
    private static final String TOKEN_REJECTED_ERROR = "ump.spsrejectfailure";

    /**
     * Less than the minute the app plays without a token.
     */
    private static final int TOKEN_TIMEOUT_MILLISECONDS = 30_000;

    /**
     * Tokens that work are longer. The app uses a short placeholder if it has no token.
     */
    private static final int MIN_TOKEN_LENGTH = 100;

    /**
     * The last token the app received, or null if it has none.
     */
    @Nullable
    private static volatile byte[] currentToken;

    /**
     * The last token that YouTube rejected.
     */
    @Nullable
    private static volatile byte[] rejectedToken;

    /**
     * If the installed MicroG does not have the services of {@link MicroGStreamSpoofing}.
     */
    static volatile boolean microGIncompatible;

    /**
     * Injection point.
     */
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     */
    @Nullable
    public static String overrideServiceAction(@Nullable String serviceAction) {
        String overriddenAction = getOverriddenServiceAction(serviceAction);
        if (overriddenAction != null && !overriddenAction.equals(serviceAction)) {
            checkIfMicroGCompatible(overriddenAction);
        }
        return overriddenAction;
    }

    @Nullable
    static String getOverriddenServiceAction(@Nullable String serviceAction) {
        if (serviceAction == null || !serviceAction.endsWith(PO_TOKEN_SERVICE_SUFFIX)) {
            return serviceAction;
        }
        String microGServiceAction = SharedYouTubeSettings.MICROG_STREAM_SPOOFING.get().serviceAction;
        return microGServiceAction == null ? serviceAction : microGServiceAction;
    }

    /**
     * With an incompatible MicroG the app gets no token and no error, and playback stops after a minute.
     * Checked each time the app connects, in case MicroG is updated.
     */
    private static synchronized void checkIfMicroGCompatible(String serviceAction) {
        try {
            boolean wasIncompatible = microGIncompatible;
            microGIncompatible = !MicroGSupportPatch.hasService(Utils.getContext(), serviceAction);
            if (microGIncompatible && !wasIncompatible) {
                Logger.printInfo(() -> "The installed MicroG does not have the service: " + serviceAction);
                Utils.showToastLong(str("morphe_microg_stream_spoofing_unsupported_toast"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "checkIfMicroGCompatible failure", ex);
        }
    }

    /**
     * Injection point.
     * Called each time the app connects to a service of Google Play services.
     *
     * @param serviceAction Original action of the service.
     * @param extras        What the app sends to the service.
     */
    public static void addApiStatement(@Nullable String serviceAction, Bundle extras) {
        try {
            if (isApiUsed(serviceAction)) {
                extras.putString(API_STATEMENT_KEY, API_STATEMENT);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addApiStatement failure", ex);
        }
    }

    static boolean isApiUsed(@Nullable String serviceAction) {
        return MicroGStreamSpoofing.API.serviceAction.equals(getOverriddenServiceAction(serviceAction));
    }

    /**
     * Injection point.
     * The app does not wait long enough for its first token.
     */
    public static int overrideTokenTimeout(int timeoutMilliseconds) {
        return useMicroGSpoofing()
                ? Math.max(timeoutMilliseconds, TOKEN_TIMEOUT_MILLISECONDS)
                : timeoutMilliseconds;
    }

    /**
     * Not supported by a root installation, which uses Google Play services,
     * or with a package name that Morphe MicroG does not allow.
     */
    private static boolean isMicroGSpoofingSupported() {
        return isPatchIncluded()
                && MicroGSupportPatch.isPatchIncluded()
                && (MicroGSupportPatch.isPackageNameOriginal()
                || Utils.getContext().getPackageName().startsWith(MORPHE_PACKAGE_NAME_PREFIX));
    }

    public static boolean useMicroGSpoofing() {
        return SharedYouTubeSettings.MICROG_STREAM_SPOOFING.get() != MicroGStreamSpoofing.DISABLED;
    }

    public static boolean isToken(@Nullable byte[] token) {
        return token != null && token.length >= MIN_TOKEN_LENGTH;
    }

    /**
     * Injection point.
     * Called off the main thread.
     */
    public static void onTokenReceived(@Nullable byte[] token) {
        currentToken = isToken(token) ? token : null;
    }

    /**
     * Playback stopped because YouTube does not accept the token, or the app has none.
     * Safe to call from any thread, and often.
     */
    public static void onTokenRejected() {
        rejectedToken = currentToken;
        showFailingDialog();
    }

    /**
     * @return The type of the token and if it works, or null if Morphe MicroG is not used.
     */
    @Nullable
    static String getStatsForNerds() {
        String friendlyName = SharedYouTubeSettings.MICROG_STREAM_SPOOFING.get().friendlyName;
        if (friendlyName == null) {
            return null;
        }
        byte[] token = currentToken;
        String status;
        if (token == null) {
            status = microGIncompatible ? "none: incompatible MicroG" : "none";
        } else {
            status = Arrays.equals(token, rejectedToken) ? "rejected" : "active";
        }
        return friendlyName + " " + status;
    }

    static boolean isTokenRejected(@Nullable String errorCode) {
        return TOKEN_REJECTED_ERROR.equals(errorCode);
    }

    /**
     * Injection point.
     * Called off the main thread when playback stops with an error. Not called for errors the player recovers from.
     */
    public static void onPlaybackFailed(@Nullable String errorCode) {
        try {
            if (!useMicroGSpoofing()) {
                return;
            }
            Logger.printDebug(() -> "Playback failed: " + errorCode);

            if (isTokenRejected(errorCode)) {
                onTokenRejected();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaybackFailed failure", ex);
        }
    }

    /**
     * Playback does not work without a token, so offer to turn on 'Spoof video streams'.
     * It is shown once an hour at most.
     */
    private static synchronized void showFailingDialog() {
        Activity activity = Utils.getActivity();
        if (activity == null || !ReminderDialog.isDue(SharedYouTubeSettings.MICROG_STREAM_SPOOFING_DIALOG_LAST_SHOWN)) {
            return;
        }
        ReminderDialog.show(
                activity,
                SharedYouTubeSettings.MICROG_STREAM_SPOOFING_DIALOG_LAST_SHOWN,
                str("morphe_microg_stream_spoofing_dialog_title"),
                str("morphe_microg_stream_spoofing_dialog_message"),
                str("morphe_microg_stream_spoofing_dialog_turn_on"),
                () -> {
                    SharedYouTubeSettings.MICROG_STREAM_SPOOFING.save(MicroGStreamSpoofing.DISABLED);
                    SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.save(true);
                    Utils.restartApp(activity);
                }
        );
    }
}
