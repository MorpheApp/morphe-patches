/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.spoof;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import android.os.Build;
import android.webkit.WebSettings;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.spoof.js.JavaScriptManager;

@SuppressWarnings("ConstantLocale")
public enum ClientType {
    /**
     * Video not playable: None.
     * For YouTube Music only.
     */
    ANDROID_MUSIC_REEL(
            21,
            "ANDROID_MUSIC",
            "com.google.android.apps.youtube.music",
            Build.MANUFACTURER,
            Build.MODEL,
            "Android",
            Build.VERSION.RELEASE,
            String.valueOf(Build.VERSION.SDK_INT),
            Build.ID,
            "9.05.52",
            null,
            IS_YOUTUBE_MUSIC,
            IS_YOUTUBE_MUSIC,
            false,
            false,
            false,
            true,
            false,
            "Android Music Reel"
    ),
    ANDROID_MUSIC_NO_SDK(
            21,
            "ANDROID_MUSIC",
            ANDROID_MUSIC_REEL.deviceMake,
            ANDROID_MUSIC_REEL.deviceModel,
            ANDROID_MUSIC_REEL.osName,
            ANDROID_MUSIC_REEL.osVersion,
            "7.12.52",
            null,
            "com.google.android.apps.youtube.music/7.12.52 (Linux; U; Android " + Build.VERSION.RELEASE + ") gzip",
            IS_YOUTUBE_MUSIC,
            IS_YOUTUBE_MUSIC,
            false,
            false,
            false,
            false,
            false,
            "Android Music No SDK"
    ),
    /**
     * Video not playable: Kids.
     * AV1 codec not available.
     */
    ANDROID_VR_SABR(
            28,
            "ANDROID_VR",
            "com.google.android.apps.youtube.vr.pico",
            "Pico",
            "A8110", // PICO 4.
            "Android",
            "10",
            "29",
            "5.13.7",
            "1.73.21",
            null,
            false,
            true,
            true,
            true,
            true,
            true,
            true,
            "Android VR"
    ),
    /**
     * Same as {@code ANDROID_VR_SABR} but supports dash streams.
     */
    ANDROID_VR_DASH(
            ANDROID_VR_SABR.id,
            ANDROID_VR_SABR.clientName,
            ANDROID_VR_SABR.packageName,
            ANDROID_VR_SABR.deviceMake,
            ANDROID_VR_SABR.deviceModel,
            ANDROID_VR_SABR.osName,
            ANDROID_VR_SABR.osVersion,
            ANDROID_VR_SABR.androidSdkVersion,
            ANDROID_VR_SABR.buildID,
            "1.64.34",
            ANDROID_VR_SABR.clientPlatform,
            ANDROID_VR_SABR.canLogin,
            ANDROID_VR_SABR.requireLogin,
            false,
            ANDROID_VR_SABR.supportsOAuth2,
            ANDROID_VR_SABR.supportsVRImmersiveMode,
            false,
            ANDROID_VR_SABR.usePlayerEndpoint,
            "Android VR Downgraded"
    ),
    /**
     * Same as {@code ANDROID_VR_SABR} but uses the latest app version.
     * The server can send another player config to a newer app version,
     * so it is experimental and the version of {@code ANDROID_VR_SABR} is not updated.
     * AV1 codec not available.
     */
    ANDROID_VR_EXPERIMENTAL(
            ANDROID_VR_SABR.id,
            ANDROID_VR_SABR.clientName,
            ANDROID_VR_SABR.packageName,
            ANDROID_VR_SABR.deviceMake,
            ANDROID_VR_SABR.deviceModel,
            ANDROID_VR_SABR.osName,
            ANDROID_VR_SABR.osVersion,
            ANDROID_VR_SABR.androidSdkVersion,
            ANDROID_VR_SABR.buildID,
            "1.91.10",
            ANDROID_VR_SABR.clientPlatform,
            ANDROID_VR_SABR.canLogin,
            ANDROID_VR_SABR.requireLogin,
            ANDROID_VR_SABR.supportsMultiAudioTracks,
            ANDROID_VR_SABR.supportsOAuth2,
            ANDROID_VR_SABR.supportsVRImmersiveMode,
            ANDROID_VR_SABR.requireSABR,
            ANDROID_VR_SABR.usePlayerEndpoint,
            "Android VR Experimental"
    ),
    /**
     * Same as {@code ANDROID_VR_SABR} but supports AV1 codec.
     */
    ANDROID_XR_SABR(
            ANDROID_VR_SABR.id,
            ANDROID_VR_SABR.clientName,
            "com.google.android.apps.youtube.xr",
            "Samsung",
            "SM-I610", // Galaxy XR.
            ANDROID_VR_SABR.osName,
            "14",
            "34",
            "UML1.250710.002.A1",
            "1.73.21",
            ANDROID_VR_SABR.clientPlatform,
            ANDROID_VR_SABR.canLogin,
            ANDROID_VR_SABR.requireLogin,
            ANDROID_VR_SABR.supportsMultiAudioTracks,
            ANDROID_VR_SABR.supportsOAuth2,
            ANDROID_VR_SABR.supportsVRImmersiveMode,
            ANDROID_VR_SABR.requireSABR,
            ANDROID_VR_SABR.usePlayerEndpoint,
            "Android XR"
    ),
    /**
     * Same as {@code ANDROID_XR_SABR} but supports dash streams.
     */
    ANDROID_XR_DASH(
            ANDROID_XR_SABR.id,
            ANDROID_XR_SABR.clientName,
            ANDROID_XR_SABR.packageName,
            ANDROID_XR_SABR.deviceMake,
            ANDROID_XR_SABR.deviceModel,
            ANDROID_XR_SABR.osName,
            ANDROID_XR_SABR.osVersion,
            ANDROID_XR_SABR.androidSdkVersion,
            ANDROID_XR_SABR.buildID,
            "1.69.27",
            ANDROID_XR_SABR.clientPlatform,
            ANDROID_XR_SABR.canLogin,
            ANDROID_XR_SABR.requireLogin,
            false,
            ANDROID_XR_SABR.supportsOAuth2,
            ANDROID_XR_SABR.supportsVRImmersiveMode,
            false,
            ANDROID_XR_SABR.usePlayerEndpoint,
            "Android XR Downgraded"
    ),
    /**
     * Same as {@code ANDROID_VR_EXPERIMENTAL} but with the device of {@code ANDROID_XR_SABR}.
     * The server sends AV1 streams only to this device, whatever the app version.
     */
    ANDROID_XR_EXPERIMENTAL(
            ANDROID_XR_SABR.id,
            ANDROID_XR_SABR.clientName,
            ANDROID_XR_SABR.packageName,
            ANDROID_XR_SABR.deviceMake,
            ANDROID_XR_SABR.deviceModel,
            ANDROID_XR_SABR.osName,
            ANDROID_XR_SABR.osVersion,
            ANDROID_XR_SABR.androidSdkVersion,
            ANDROID_XR_SABR.buildID,
            ANDROID_VR_EXPERIMENTAL.clientVersion,
            ANDROID_XR_SABR.clientPlatform,
            ANDROID_XR_SABR.canLogin,
            ANDROID_XR_SABR.requireLogin,
            ANDROID_XR_SABR.supportsMultiAudioTracks,
            ANDROID_XR_SABR.supportsOAuth2,
            ANDROID_XR_SABR.supportsVRImmersiveMode,
            ANDROID_XR_SABR.requireSABR,
            ANDROID_XR_SABR.usePlayerEndpoint,
            "Android XR Experimental"
    ),
    /**
     * Video not playable: Live stream.
     * AV1 codec and HDR codec are not available, and the maximum resolution is 720p.
     */
    // https://dumps.tadiphone.dev/dumps/google/mustang
    ANDROID_CREATOR(
            14,
            "ANDROID_CREATOR",
            "com.google.android.apps.youtube.creator",
            "Google",
            "Pixel 10 Pro XL",
            "Android",
            "16",
            "36",
            "BD3A.251005.003.W3",
            "26.10.000",
            null,
            true,
            true,
            false,
            false,
            false,
            false,
            true,
            "Android Studio"
    ),
    /**
     * Plain ANDROID client used for caption / transcript fetching.
     */
    ANDROID(
            3,
            "ANDROID",
            "com.google.android.youtube",
            Build.MANUFACTURER,
            Build.MODEL,
            "Android",
            Build.VERSION.RELEASE,
            String.valueOf(Build.VERSION.SDK_INT),
            Build.ID,
            "20.10.38",
            null,
            true,
            true,
            false,
            false,
            false,
            false,
            true,
            "Android"
    ),
    /**
     * Video not playable: None.
     * AV1 codec available.
     */
    TV_SABR(
            7,
            "TVHTML5",
            "Sony",
            "PS4",
            "PlayStation 4",
            "",
            "7.20261007.13.00",
            "GAME_CONSOLE",
            "Mozilla/5.0 (PS4; Leanback Shell) Gecko/20100101 Firefox/65.0 LeanbackShell/01.00.01.75 Sony PS4/ (PS4, , no, CH)",
            true,
            false,
            true,
            false,
            true,
            false,
            true,
            "TV"
    ),
    /**
     * Same as {@code TV_SABR} but uses another device.
     * This client cannot be selected in the settings and is used only if {@code TV_SABR} fails.
     * <p>
     * User agent: <a href="https://console.maban.co.uk/device/wiiu">console.maban.co.uk/device/wiiu</a>.
     * Keep "WiiU" without a space, YouTube reads "Nintendo Wii U" as a Wii and asks it for a PoToken.
     */
    TV_SABR_WII_U(
            TV_SABR.id,
            TV_SABR.clientName,
            "Nintendo",
            "Wii U",
            "Nintendo WiiU",
            TV_SABR.osVersion,
            TV_SABR.clientVersion,
            TV_SABR.clientPlatform,
            "Mozilla/5.0 (Nintendo WiiU) AppleWebKit/534.52 (KHTML, like Gecko) NX/2.1.0.8.23 NintendoBrowser/1.1.0.7579.EU",
            TV_SABR.canLogin,
            TV_SABR.requireLogin,
            TV_SABR.supportsMultiAudioTracks,
            TV_SABR.supportsVRImmersiveMode,
            TV_SABR.requireJS,
            TV_SABR.requirePoToken,
            TV_SABR.requireSABR,
            "TV Wii U"
    ),
    /**
     * Same as {@code TV_SABR} but supports dash streams instead of SABR streams.
     * Also used as the live-stream fallback for {@code TV_SABR} and for downloads.
     */
    TV_DASH(
            TV_SABR.id,
            TV_SABR.clientName,
            "Samsung",
            "SmartTV",
            "Tizen",
            "2.4.0",
            "5.20150304",
            "TV",
            "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
            TV_SABR.canLogin,
            TV_SABR.requireLogin,
            TV_SABR.supportsMultiAudioTracks,
            TV_SABR.supportsVRImmersiveMode,
            TV_SABR.requireJS,
            TV_SABR.requirePoToken,
            false,
            "TV Downgraded"
    ),
    /**
     * Video not playable: None.
     * AV1 codec available.
     */
    TV_SIMPLY(
            75,
            "TVHTML5_SIMPLY",
            TV_SABR.deviceMake,
            TV_SABR.deviceModel,
            TV_SABR.osName,
            TV_SABR.osVersion,
            "1.1",
            TV_SABR.clientPlatform,
            TV_SABR.userAgent,
            true,
            // This client requires a PoToken for logout.
            false,
            TV_SABR.supportsMultiAudioTracks,
            TV_SABR.supportsVRImmersiveMode,
            TV_SABR.requireJS,
            true,
            false,
            "TV Simply"
    ),
    /**
     * Mobile web (m.youtube.com), as the Chrome browser of the device.
     * The user agent is of the current version of Chrome (see {@link #getUserAgent()}).
     * Uses the web sign in if there is one (see {@link WebsiteSignIn}), and is used signed out otherwise.
     * Its SABR media requests use the PoToken and the streaming session that the website makes for the video
     * (see {@link WebsiteStream}), so the player request has no PoToken.
     */
    MWEB(
            2,
            "MWEB",
            "Google",
            "K",
            "Android",
            "10",
            "2.20261110.07.00",
            "MOBILE",
            String.format(Locale.ENGLISH, ClientType.WEB_USER_AGENT_FORMAT, ClientType.DEFAULT_CHROME_MAJOR_VERSION),
            // Uses the cookies of the web sign in, and not the access token of the app.
            false,
            false,
            true,
            false,
            true,
            false,
            true,
            "Mobile Web"
    ),
    /**
     * Desktop web (www.youtube.com), as the Edge browser of a Linux computer.
     * Same as {@code MWEB} but with the desktop website, which also plays videos the mobile website does not,
     * such as movies. The desktop website rotates the cookies of the web sign in, see {@link WebsiteSession}.
     */
    WEB(
            1,
            "WEB",
            "",
            "",
            "X11",
            "",
            "2.20261119.07.00",
            "DESKTOP",
            String.format(Locale.ENGLISH, ClientType.DESKTOP_USER_AGENT_FORMAT, ClientType.DEFAULT_CHROME_MAJOR_VERSION),
            MWEB.canLogin,
            MWEB.requireLogin,
            MWEB.supportsMultiAudioTracks,
            true,
            MWEB.requireJS,
            MWEB.requirePoToken,
            MWEB.requireSABR,
            "Web"
    ),
    /**
     * Video not playable: Kids, Paid, Movie, Private, Age-restricted.
     * AV1 codec not available.
     * May stop working at any time.
     */
    VISIONOS_1_02(
            101,
            "VISIONOS",
            "Apple",
            "RealityDevice14,1",
            "visionOS",
            "26.6.1",
            "1.02",
            null,
            "com.google.visionosyoutube/1.02 (RealityDevice14,1; U; CPU visionOS 26_6_1 like Mac OS X; en_US) gzip",
            false,
            false,
            true,
            true,
            false,
            false,
            false,
            "visionOS 1.02"
    );

    /**
     * YouTube
     * <a href="https://github.com/zerodytrash/YouTube-Internal-Clients?tab=readme-ov-file#clients">client type</a>
     */
    public final int id;

    public final String clientName;

    /**
     * App package name.
     * Field is empty if not applicable.
     */
    private final String packageName;

    /**
     * Player user-agent.
     */
    public final String userAgent;

    /**
     * Device model, equivalent to {@link Build#MANUFACTURER} (System property: ro.product.vendor.manufacturer)
     */
    public final String deviceMake;

    /**
     * Device model, equivalent to {@link Build#MODEL} (System property: ro.product.vendor.model)
     */
    public final String deviceModel;

    /**
     * Device OS name.
     */
    public final String osName;

    /**
     * Device OS version.
     */
    public final String osVersion;

    /**
     * Android SDK version, equivalent to {@code Build.VERSION.SDK} (System property: ro.build.version.sdk)
     * Field is empty if not applicable.
     */
    public final String androidSdkVersion;

    /**
     * Device Build id.
     */
    public final String buildID;

    /**
     * App version.
     */
    public final String clientVersion;

    /**
     * Client platform enum.
     */
    public final String clientPlatform;

    /**
     * If the client can access the API logged in.
     */
    public final boolean canLogin;

    /**
     * If the client should use authentication if available.
     */
    public final boolean requireLogin;

    /**
     * If the client supports oauth2.0 for limited-input device.
     */
    public final boolean supportsOAuth2;

    /**
     * If the client supports multiple audio tracks.
     */
    public final boolean supportsMultiAudioTracks;

    /**
     * If the client supports 360-degree VR immersive mode.
     */
    public final boolean supportsVRImmersiveMode;

    /**
     * The streaming url has an obfuscated 'n' parameter.
     * If true, JavaScript must be fetched to decrypt the 'n' parameter.
     */
    public final boolean requireJS;

    /**
     * If the client requires PoToken.
     */
    public final boolean requirePoToken;

    /**
     * If the client require SABR.
     */
    public final boolean requireSABR;

    /**
     * Whether to use the '/player' endpoint.
     */
    public final boolean usePlayerEndpoint;

    /**
     * Friendly name displayed in stats for nerds.
     */
    public final String friendlyName;

    /**
     * User agent of Chrome on Android, with the version and the device hidden as Chrome sends it.
     */
    private static final String WEB_USER_AGENT_FORMAT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/%s.0.0.0 Mobile Safari/537.36";

    /**
     * User agent of Edge on Linux, with the version hidden as Edge sends it.
     * The server does not attest the playback of a WebView that names Windows, as the WebView runs on Linux.
     */
    private static final String DESKTOP_USER_AGENT_FORMAT = "Mozilla/5.0 (X11; Linux x86_64)"
            + " AppleWebKit/537.36 (KHTML, like Gecko) Chrome/%1$s.0.0.0 Safari/537.36 Edg/%1$s.0.0.0";

    /**
     * A recent major version of Chrome, used if the version of the WebView is not known.
     */
    private static final String DEFAULT_CHROME_MAJOR_VERSION = "142";

    /**
     * The releases of the stable channel of Edge, published by Microsoft.
     */
    private static final String EDGE_RELEASES_URL = "https://edgeupdates.microsoft.com/api/products/stable";

    /**
     * The newest release of the stable channel of WebView that at least half of the devices get, published by Google.
     * Chrome on Android has the same versions.
     */
    private static final String WEBVIEW_RELEASES_URL = "https://versionhistory.googleapis.com/v1/chrome/platforms/webview"
            + "/channels/stable/versions/all/releases?filter=endtime=none,fraction%3E=0.5&order_by=version%20desc&pageSize=1";

    /**
     * The configuration of the service worker of the website, which has the version of its client.
     * It is the same for the desktop and the mobile website.
     */
    private static final String WEBSITE_CONFIG_URL = "https://www.youtube.com/sw.js_data";

    private static final Pattern WEBSITE_CLIENT_VERSION_PATTERN = Pattern.compile("(?<=\")2\\.\\d{8}\\.\\d{2}\\.\\d{2}(?=\")");

    private static final Pattern BROWSER_VERSION_PATTERN = Pattern.compile("\\d+(\\.\\d+){3}");

    private static final long WEBSITE_VERSIONS_EXPIRATION_MILLISECONDS = 24 * 60 * 60 * 1000L;

    /**
     * If the versions were fetched since the app started.
     */
    private static final AtomicBoolean websiteVersionsUpdated = new AtomicBoolean();

    /**
     * The last saved versions, or an empty string if they were never fetched.
     * Read once, so the website session and all the requests name the same versions until the app is closed.
     */
    private static final class WebsiteVersions {
        static final String EDGE = SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_EDGE_VERSION.get();
        static final String WEBVIEW = SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBVIEW_VERSION.get();
        static final String CLIENT = SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBSITE_VERSION.get();
    }

    private static final Pattern CHROME_MAJOR_VERSION_PATTERN = Pattern.compile("Chrome/(\\d+)");

    private static final String DESKTOP_WEBSITE_ORIGIN = "https://www.youtube.com";

    /**
     * The major version of Chrome of the WebView, or null if it was not read yet.
     */
    @Nullable
    private static volatile String webViewChromeMajorVersion;

    /**
     * The user agent of the client.
     * <p>
     * A web client is the current Chrome browser of a device, or the current Edge browser of a computer
     * for {@code WEB}. Until their versions are fetched (see {@link #updateWebsiteVersions()}),
     * they have the Chrome version of the installed WebView.
     * The website opens in the WebView, so the requests name the same browser as the website session.
     */
    public String getUserAgent() {
        if (!isWebClient()) {
            return userAgent;
        }
        String userAgentFormat = this == WEB ? DESKTOP_USER_AGENT_FORMAT : WEB_USER_AGENT_FORMAT;
        String browserVersion = this == WEB ? WebsiteVersions.EDGE : WebsiteVersions.WEBVIEW;
        if (!browserVersion.isEmpty()) {
            return String.format(Locale.ENGLISH, userAgentFormat,
                    browserVersion.substring(0, browserVersion.indexOf('.')));
        }
        String version = webViewChromeMajorVersion;
        if (version == null) {
            version = DEFAULT_CHROME_MAJOR_VERSION;
            try {
                Matcher matcher = CHROME_MAJOR_VERSION_PATTERN
                        .matcher(WebSettings.getDefaultUserAgent(Utils.getContext()));
                if (matcher.find()) {
                    version = matcher.group(1);
                }
            } catch (Exception ex) {
                // WebView is missing or broken.
                Logger.printInfo(() -> "Could not read the WebView user agent", ex);
            }
            webViewChromeMajorVersion = version;
        }
        return String.format(Locale.ENGLISH, userAgentFormat, version);
    }

    /**
     * @return The full version of the current Edge browser for Linux, or an empty string if it is not known yet.
     */
    static String getEdgeVersion() {
        return WebsiteVersions.EDGE;
    }

    /**
     * @return The full version of the current WebView, or an empty string if it is not known yet.
     */
    static String getWebViewVersion() {
        return WebsiteVersions.WEBVIEW;
    }

    /**
     * The version of the client. For a web client it is the one the website uses now.
     */
    public String getClientVersion() {
        return isWebClient() && !WebsiteVersions.CLIENT.isEmpty()
                ? WebsiteVersions.CLIENT
                : clientVersion;
    }

    /**
     * Fetches the current versions of Edge, of WebView and of the client of the website once a day.
     * They are used the next time the app starts, see {@link WebsiteVersions}.
     */
    public static void updateWebsiteVersions() {
        final long now = System.currentTimeMillis();
        final long age = now - SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBSITE_VERSION_SAVED_MILLISECONDS.get();
        if ((age >= 0 && age < WEBSITE_VERSIONS_EXPIRATION_MILLISECONDS)
                || websiteVersionsUpdated.getAndSet(true)) {
            return;
        }

        Utils.runOnBackgroundThread(() -> {
            final boolean edgeUpdated = updateWebsiteVersion(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_EDGE_VERSION,
                    EDGE_RELEASES_URL, BROWSER_VERSION_PATTERN, response -> {
                        JSONArray releases = new JSONArray(response).getJSONObject(0).getJSONArray("Releases");
                        for (int i = 0, length = releases.length(); i < length; i++) {
                            JSONObject release = releases.getJSONObject(i);
                            if (release.getString("Platform").equals("Linux")) {
                                return release.getString("ProductVersion");
                            }
                        }
                        return "";
                    });
            final boolean webViewUpdated = updateWebsiteVersion(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBVIEW_VERSION,
                    WEBVIEW_RELEASES_URL, BROWSER_VERSION_PATTERN, response -> new JSONObject(response)
                            .getJSONArray("releases").getJSONObject(0).getString("version"));
            final boolean clientUpdated = updateWebsiteVersion(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBSITE_VERSION,
                    WEBSITE_CONFIG_URL, WEBSITE_CLIENT_VERSION_PATTERN, response -> response);
            if (edgeUpdated && webViewUpdated && clientUpdated) {
                // Otherwise try again the next time the app starts.
                SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBSITE_VERSION_SAVED_MILLISECONDS.save(now);
            }
        });
    }

    private interface VersionParser {
        String parse(String response) throws JSONException;
    }

    /**
     * Each version is fetched on its own, so a source that does not answer does not keep the others from updating.
     *
     * @return If the version was fetched.
     */
    private static boolean updateWebsiteVersion(StringSetting setting, String url, Pattern pattern, VersionParser parser) {
        try {
            String response = JavaScriptManager.downloadUrl(url);
            if (response == null) {
                return false;
            }
            Matcher matcher = pattern.matcher(parser.parse(response));
            if (!matcher.find()) {
                Logger.printInfo(() -> "No version in the response: " + url);
                return false;
            }
            String version = matcher.group();
            setting.save(version);
            Logger.printDebug(() -> "Fetched website version: " + setting.key + " " + version);
            return true;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not fetch the version: " + url, ex);
            return false;
        }
    }

    /**
     * If the client is a client of the YouTube website. A web client signs in with the cookies of the website
     * (see {@link WebsiteSignIn}), and its PoTokens are made by the website (see {@link WebsiteSession}).
     */
    public boolean isWebClient() {
        return this == MWEB || this == WEB;
    }

    /**
     * The origin of the website of a web client: the mobile website, or the desktop website for {@code WEB}.
     */
    public String getWebsiteOrigin() {
        return this == WEB ? DESKTOP_WEBSITE_ORIGIN : WebsiteSignIn.MOBILE_ORIGIN;
    }

    /**
     * Android constructor.
     */
    ClientType(int id,
               String clientName,
               String packageName,
               String deviceMake,
               String deviceModel,
               String osName,
               String osVersion,
               String androidSdkVersion,
               String buildId,
               String clientVersion,
               String clientPlatform,
               boolean canLogin,
               boolean requireLogin,
               boolean supportsMultiAudioTracks,
               boolean supportsOAuth2,
               boolean supportsVRImmersiveMode,
               boolean requireSABR,
               boolean usePlayerEndpoint,
               String friendlyName) {
        this.id = id;
        this.clientName = clientName;
        this.packageName = packageName;
        this.deviceMake = deviceMake;
        this.deviceModel = deviceModel;
        this.osName = osName;
        this.osVersion = osVersion;
        this.androidSdkVersion = androidSdkVersion;
        this.buildID = buildId;
        this.clientVersion = clientVersion;
        this.clientPlatform = clientPlatform;
        this.canLogin = canLogin;
        this.requireLogin = requireLogin;
        this.requireSABR = requireSABR;
        this.supportsMultiAudioTracks = supportsMultiAudioTracks;
        this.supportsOAuth2 = supportsOAuth2;
        this.supportsVRImmersiveMode = supportsVRImmersiveMode;
        this.usePlayerEndpoint = usePlayerEndpoint;
        this.friendlyName = friendlyName;

        Locale defaultLocale = Locale.getDefault();
        this.userAgent = String.format(Locale.ENGLISH,
                "%s/%s (Linux; U; Android %s; %s; %s Build/%s)",
                packageName,
                clientVersion,
                osVersion,
                defaultLocale,
                deviceModel,
                buildId
        );
        Logger.printDebug(() -> "userAgent: " + this.userAgent);

        requireJS = false;
        requirePoToken = false;
    }

    ClientType(int id,
               String clientName,
               String deviceMake,
               String deviceModel,
               String osName,
               String osVersion,
               String clientVersion,
               String clientPlatform,
               String userAgent,
               boolean canLogin,
               boolean requireLogin,
               boolean supportsMultiAudioTracks,
               boolean supportsVRImmersiveMode,
               boolean requireJS,
               boolean requirePoToken,
               boolean requireSABR,
               String friendlyName) {
        this.id = id;
        this.clientName = clientName;
        this.deviceMake = deviceMake;
        this.deviceModel = deviceModel;
        this.osName = osName;
        this.osVersion = osVersion;
        this.clientVersion = clientVersion;
        this.clientPlatform = clientPlatform;
        this.userAgent = userAgent;
        this.canLogin = canLogin;
        this.requireLogin = requireLogin;
        this.supportsMultiAudioTracks = supportsMultiAudioTracks;
        this.supportsVRImmersiveMode = supportsVRImmersiveMode;
        this.requireJS = requireJS;
        this.requirePoToken = requirePoToken;
        this.requireSABR = requireSABR;
        this.friendlyName = friendlyName;

        androidSdkVersion = "";
        buildID = null;
        packageName = "";
        supportsOAuth2 = false;
        usePlayerEndpoint = true;
    }
}
