/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class InnerTubeAuthCache {
    static volatile String baseUrl = "https://music.youtube.com";
    @Nullable static volatile String authorization;
    @Nullable static volatile String cookie;
    static volatile String authUser = "0";
    @Nullable static volatile String visitorId;
    static volatile String clientName = "21";
    static volatile String clientVersion = "7.03.52";
    @Nullable static volatile String apiKey;
    @Nullable static volatile String userAgent;
    private static volatile boolean sessionTriggered;

    private InnerTubeAuthCache() {}

    public static void captureUrl(@Nullable String url) {
        if (url == null) return;
        if (url.startsWith("https://youtubei.googleapis.com")) baseUrl = "https://youtubei.googleapis.com";
        else if (url.startsWith("https://music.youtube.com")) baseUrl = "https://music.youtube.com";
    }

    public static void captureHeader(@Nullable String name, @Nullable String value) {
        if (name == null || value == null || value.isEmpty()) return;
        switch (name.toLowerCase()) {
            case "authorization":
                authorization = value;
                if (!sessionTriggered && Settings.SMART_DOWNLOADS.get()
                        && Settings.SMART_DOWNLOADS_CLOUD_SYNC.get() && Utils.getContext() != null) {
                    sessionTriggered = true;
                    SmartDownloadsManager.getInstance().onCloudSessionReady();
                }
                break;
            case "cookie": cookie = value; break;
            case "x-goog-authuser": authUser = value; break;
            case "x-goog-visitor-id": visitorId = value; break;
            case "x-youtube-client-name": clientName = value; break;
            case "x-youtube-client-version": clientVersion = value; break;
            case "x-goog-api-key": apiKey = value; break;
            case "user-agent": userAgent = value; break;
        }
    }

    public static boolean isAuthenticated() {
        return authorization != null && !authorization.isEmpty();
    }

    static String resolveClientNameString() {
        return switch (clientName) {
            case "67" -> "WEB_REMIX";
            case "3" -> "ANDROID";
            case "1" -> "WEB";
            default -> "ANDROID_MUSIC";
        };
    }
}
