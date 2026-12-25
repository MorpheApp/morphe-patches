/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.oauth2.requests;

import static app.morphe.extension.shared.StringRef.str;

import android.net.Uri;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.oauth2.object.AccessTokenData;
import app.morphe.extension.shared.oauth2.object.ActivationCodeData;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

public class OAuth2Requester {
    /**
     * Response code of a failed API call.
     */
    private static final int HTTP_STATUS_CODE_FAILED = 400;

    /**
     * The client id of the Android YouTube VR client.
     * This value is unique and does not change.
     */
    private static final String CLIENT_ID =
            "652469312169-4lvs9bnhr9lpns9v451j5oivd81vjvu1.apps.googleusercontent.com";

    /**
     * The client secret of the Android YouTube VR client.
     * This value is unique and does not change.
     */
    private static final String CLIENT_SECRET = "3fTWrBJI5Uojm1TK7_iJCW5Z";

    /**
     * Device model enum name for the Android YouTube VR app.
     * <p>
     * Available values are [UNKNOWN], [QUEST1], [QUEST2], [QUEST_PRO],
     * [MOOHAN], [PICO4], [QUEST3], [QUEST3S], [PICO4_ULTRA], and [ANDROID_XR].
     */
    private static final String DEVICE_MODEL = "PICO4";

    /**
     * Access token scope.
     * Permissions are granted only for YouTube.
     */
    private static final String OAUTH2_SCOPE =
            "https://www.googleapis.com/auth/youtube";

    /**
     * Used when issuing an access token without a refresh token.
     * An unexpired device code is required.
     */
    private static final String GRANT_TYPE_DEFAULT =
            "http://oauth.net/grant_type/device/1.0";

    /**
     * Used when issuing an access token with a refresh token.
     */
    private static final String GRANT_TYPE_REFRESH = "refresh_token";

    /**
     * Set with the class lock held. Volatile, so the main thread reads it without the lock,
     * which the requests hold while they wait for the network.
     */
    @Nullable
    private static volatile ActivationCodeData lastFetchedActivationCodeData;

    @Nullable
    @GuardedBy("OAuth2Requester.class")
    private static AccessTokenData lastFetchedAccessTokenData;

    /**
     * The value of 'Authorization' in the header.
     * Bearer token is used on mobile devices.
     */
    @GuardedBy("OAuth2Requester.class")
    private static String authorization = "";

    private OAuth2Requester() {
    }

    public static void setAuthorization(AccessTokenData accessTokenData) {
        synchronized (OAuth2Requester.class) {
            // Bearer y29.xxx...
            authorization = accessTokenData.tokenType + " " + accessTokenData.accessToken;
        }
    }

    private static void handleConnectionError(String toastMessage, @Nullable Exception ex, boolean showToast) {
        if (showToast && BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
            Utils.showToastLong(toastMessage);
        }
        if (ex != null) {
            Logger.printInfo(() -> toastMessage, ex);
        } else if (!showToast) {
            Logger.printDebug(() -> toastMessage);
        }
    }

    private interface OAuth2Call<T> {
        @Nullable
        T send() throws Exception;
    }

    /**
     * @param name           Name of the call, used only for logging.
     * @param showErrorToast If a connection error is shown.
     * @return The result of the call, or null if it failed.
     */
    @Nullable
    private static <T> T sendCall(String name, boolean showErrorToast, OAuth2Call<T> call) {
        Utils.verifyOffMainThread();
        try {
            return call.send();
        } catch (SocketTimeoutException ex) {
            handleConnectionError(str("morphe_oauth2_connection_failure_timeout"), ex, showErrorToast);
        } catch (IOException ex) {
            handleConnectionError(str("morphe_oauth2_connection_failure_generic"), ex, showErrorToast);
        } catch (Exception ex) {
            Logger.printException(() -> name + " failure", ex);
        }
        return null;
    }

    private static HttpURLConnection postJson(Route route, JSONObject body) throws IOException {
        HttpURLConnection connection = OAuth2Routes.getJsonConnectionFromRoute(route);
        Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));
        return connection;
    }

    private static void clearAll(boolean clearedByUser) {
        if (!clearedByUser) {
            Utils.showToastShort(str("morphe_oauth2_toast_invalid"));
        }

        synchronized (OAuth2Requester.class) {
            SharedYouTubeSettings.OAUTH2_REFRESH_TOKEN.resetToDefault();
            lastFetchedActivationCodeData = null;
            lastFetchedAccessTokenData = null;
            authorization = "";
        }

        Utils.showToastShort(str("morphe_oauth2_toast_reset"));
    }

    private static boolean isActivationCodeDataAvailable(ActivationCodeData activationCodeData) {
        return activationCodeData != null && !activationCodeData.isExpired();
    }

    public static boolean isActivationCodeDataAvailable() {
        return isActivationCodeDataAvailable(lastFetchedActivationCodeData);
    }

    /**
     * Check the validity of the access token before the video starts.
     * Blocking call, and must be made off the main thread.
     *
     * @param showErrorToast If a connection error is shown. A sign in that is no longer valid is always shown.
     */
    public static synchronized String getAndUpdateAccessTokenIfNeeded(boolean showErrorToast) {
        Utils.verifyOffMainThread();

        synchronized (OAuth2Requester.class) {
            String refreshToken = SharedYouTubeSettings.OAUTH2_REFRESH_TOKEN.get();

            // Refresh token is empty, the user has not signed in to VR.
            if (refreshToken.isEmpty()) {
                return authorization;
            }

            // Access token has not expired, do nothing.
            AccessTokenData accessTokenData = lastFetchedAccessTokenData;
            if (accessTokenData != null && !accessTokenData.isExpired()) {
                return authorization;
            }

            // Access token has expired, so reissue it.
            updateAccessTokenData(refreshToken, showErrorToast);

            return authorization;
        }
    }

    /**
     * Revoke token using OAuth2 API.
     * Safe to call from any thread.
     */
    public static void revokeToken(String refreshToken) {
        Utils.runOnBackgroundThread(() -> {
            synchronized (OAuth2Requester.class) {
                if (!refreshToken.isEmpty()) {
                    if (!OAuth2Requester.revokeRefreshToken(refreshToken)) {
                        Logger.printException(() -> "Failed to revoke refresh token");
                    }
                }
                clearAll(true);
            }
        });
    }

    @Nullable
    public static ActivationCodeData getActivationCodeData() {
        Utils.verifyOffMainThread();

        synchronized (OAuth2Requester.class) {
            return sendCall("getActivationCodeData", true, () -> {
                JSONObject body = new JSONObject();
                body.put("client_id", CLIENT_ID);
                body.put("scope", OAUTH2_SCOPE);
                // Android YouTube VR app also uses random UUIDs.
                body.put("device_id", UUID.randomUUID().toString());
                body.put("device_model", DEVICE_MODEL);

                HttpURLConnection connection = postJson(OAuth2Routes.DEVICE_CODE, body);
                final int responseCode = connection.getResponseCode();
                if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
                    handleConnectionError(str("morphe_oauth2_connection_failure_status", responseCode), null, true);
                    return null;
                }

                ActivationCodeData fetchedActivationCodeData = new ActivationCodeData(Requester.parseJSONObjectAndDisconnect(connection));
                Logger.printDebug(() -> "deviceCode: " + fetchedActivationCodeData);
                lastFetchedActivationCodeData = fetchedActivationCodeData;
                return fetchedActivationCodeData;
            });
        }
    }

    @Nullable
    public static AccessTokenData getRefreshTokenData(boolean showErrorToastIfAccessNotApproved) {
        Utils.verifyOffMainThread();

        synchronized (OAuth2Requester.class) {
            return sendCall("getRefreshTokenData", true,
                    () -> fetchRefreshTokenData(showErrorToastIfAccessNotApproved));
        }
    }

    @Nullable
    @GuardedBy("OAuth2Requester.class")
    private static AccessTokenData fetchRefreshTokenData(boolean showErrorToastIfAccessNotApproved)
            throws IOException, JSONException {
        ActivationCodeData activationCodeData = lastFetchedActivationCodeData;
        if (!isActivationCodeDataAvailable(activationCodeData)) {
            Logger.printDebug(() -> "Activation code has expired");
            clearAll(false);
            return null;
        }

        JSONObject body = new JSONObject();
        body.put("client_id", CLIENT_ID);
        body.put("client_secret", CLIENT_SECRET);
        body.put("code", activationCodeData.deviceCode);
        body.put("grant_type", GRANT_TYPE_DEFAULT);

        HttpURLConnection connection = postJson(OAuth2Routes.ACCESS_TOKEN, body);
        final int responseCode = connection.getResponseCode();
        if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
            handleConnectionError(str("morphe_oauth2_connection_failure_status", responseCode), null, true);
            return null;
        }

        JSONObject json = Requester.parseJSONObjectAndDisconnect(connection);
        String errorKey = "error";
        if (json.has(errorKey)) {
            String error = json.getString(errorKey);
            Logger.printDebug(() -> "getRefreshTokenData error:" + error);
            if (!error.equalsIgnoreCase("authorization_pending")) {
                Utils.showToastLong(str("morphe_oauth2_connection_failure_auth_error", error));
            } else if (showErrorToastIfAccessNotApproved) {
                Utils.showToastLong(str("morphe_oauth2_connection_failure_auth_not_approved"));
            }
            return null;
        }

        AccessTokenData fetchedAccessTokenData = new AccessTokenData(json);
        Logger.printDebug(() -> "getRefreshTokenData updated lastFetchedAccessTokenData");
        lastFetchedAccessTokenData = fetchedAccessTokenData;
        return fetchedAccessTokenData;
    }

    private static void updateAccessTokenData(String refreshToken, boolean showErrorToast) {
        Objects.requireNonNull(refreshToken);

        sendCall("updateAccessTokenData", showErrorToast, () -> {
            JSONObject body = new JSONObject();
            body.put("client_id", CLIENT_ID);
            body.put("client_secret", CLIENT_SECRET);
            body.put("refresh_token", refreshToken);
            body.put("grant_type", GRANT_TYPE_REFRESH);

            HttpURLConnection connection = postJson(OAuth2Routes.ACCESS_TOKEN, body);
            final int responseCode = connection.getResponseCode();

            if (responseCode == Requester.HTTP_STATUS_CODE_SUCCESS) {
                synchronized (OAuth2Requester.class) {
                    AccessTokenData fetchedAccessTokenData = new AccessTokenData(refreshToken,
                            Requester.parseJSONObjectAndDisconnect(connection));
                    // Access token expires after 1 hour. Value is mostly safe to
                    // disclose in a log file, but it's still not logged.
                    Logger.printDebug(() -> "updateAccessTokenData updated lastFetchedAccessTokenData");

                    lastFetchedAccessTokenData = fetchedAccessTokenData;
                    setAuthorization(fetchedAccessTokenData);
                }
            } else if (responseCode == HTTP_STATUS_CODE_FAILED) {
                // Tokens are revoked for the following reasons:
                // 1. The user changes their password
                // 2. The user logs out of the session in their Google Account settings
                // 3. The refresh token has not been used for 6 months
                //
                // In this case, a response code of 400 is returned
                // Since the refresh token is no longer valid, all locally stored tokens are removed.
                Logger.printDebug(() -> "Invalid token, clear all");
                handleConnectionError(str("morphe_oauth2_connection_failure_status_400", responseCode), null, true);
                clearAll(false);
            } else {
                handleConnectionError(str("morphe_oauth2_connection_failure_status", responseCode), null, showErrorToast);
            }
            return null;
        });
    }

    private static boolean revokeRefreshToken(String refreshToken) {
        return Boolean.TRUE.equals(sendCall("revokeRefreshToken", true, () -> {
            HttpURLConnection connection = OAuth2Routes.getUrlConnectionFromRoute(OAuth2Routes.REVOKE_TOKEN);

            Uri bodyUri = new Uri.Builder()
                    .appendQueryParameter("token", refreshToken)
                    .build();
            String query = Objects.toString(bodyUri.getEncodedQuery());
            Requester.writeBody(connection, query.getBytes(StandardCharsets.UTF_8));

            final int responseCode = connection.getResponseCode();
            if (responseCode == Requester.HTTP_STATUS_CODE_SUCCESS) {
                return true;
            }
            handleConnectionError(str("morphe_oauth2_connection_failure_status", responseCode), null, true);
            return false;
        }));
    }
}
