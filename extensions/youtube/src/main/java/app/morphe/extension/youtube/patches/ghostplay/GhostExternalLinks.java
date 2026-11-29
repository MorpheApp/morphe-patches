/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5545
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.OpenSharedLinksActivity;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Opens the video links of other apps in Ghost mode, or asks how to open them.
 */
@SuppressWarnings("unused")
public final class GhostExternalLinks {

    /**
     * How to open the video links of other apps.
     */
    public enum Mode {
        NORMAL,
        ASK,
        GHOST
    }

    private static final List<String> YOUTUBE_HOSTS = Arrays.asList(
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com"
    );

    private static final String SHORTS_PATH_PREFIX = "/shorts/";

    /**
     * Paths that are followed by the video id.
     */
    private static final List<String> VIDEO_PATH_PREFIXES = Arrays.asList(
            SHORTS_PATH_PREFIX,
            "/live/",
            "/embed/",
            "/v/"
    );

    /**
     * Link activity that waits for the choice. It must not open the app.
     */
    private static WeakReference<Activity> askingActivityRef = new WeakReference<>(null);

    private GhostExternalLinks() {
    }

    /**
     * Injection point. The activity that opens the links of other apps is about to resolve its link,
     * before it requests anything for the link and before it opens the app.
     *
     * @return If the link opens now. Otherwise the activity closes without opening the app.
     */
    public static boolean onResolveLink(Activity activity) {
        try {
            if (!GhostPlayPatch.isEnabled()) {
                return true;
            }
            Mode mode = Settings.GHOST_PLAY_EXTERNAL_LINKS.get();
            if (mode == Mode.NORMAL) {
                return true;
            }
            Intent intent = activity.getIntent();
            Uri link = intent.getData();
            String videoId = parseVideoId(link == null ? null : link.toString());
            if (videoId == null || !isFromOtherApp(activity, link)) {
                return true;
            }
            String path = link.getPath();
            if (GhostPlayPatch.isSessionGhostActive() || (Settings.GHOST_PLAY_AUTO_SHORTS.get()
                    && path != null && path.startsWith(SHORTS_PATH_PREFIX))) {
                // Plays in Ghost mode anyway.
                return true;
            }

            if (mode == Mode.GHOST) {
                Logger.printDebug(() -> "Opening link of another app in Ghost mode: " + videoId);
                GhostPlayPatch.prepareGhostLaunch(videoId);
                return true;
            }

            Logger.printDebug(() -> "Asking how to open link of another app: " + videoId);
            activity.startActivity(new Intent(activity, GhostLinkActivity.class)
                    .putExtra(GhostLinkActivity.EXTRA_LINK, new Intent(intent)));
            askingActivityRef = new WeakReference<>(activity);
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "onResolveLink failure", ex);
            return true;
        }
    }

    /**
     * Injection point. The activity that opens the links of other apps opens the app.
     * Some app versions open the app even if the link is not resolved.
     *
     * @return If the app must not open, as the link waits for the choice.
     */
    public static boolean shouldBlockStart(Activity activity) {
        return askingActivityRef.get() == activity;
    }

    /**
     * The links that the app opens itself come from this app, except the links
     * that other apps send to the share menu.
     */
    private static boolean isFromOtherApp(Activity activity, Uri link) {
        Uri referrer = activity.getReferrer();
        String referrerPackage = referrer != null && "android-app".equals(referrer.getScheme())
                ? referrer.getHost()
                : null;
        return !activity.getPackageName().equals(referrerPackage)
                || OpenSharedLinksActivity.consumeSharedLink(link);
    }

    /**
     * @return The id of the video the link opens, or null if the link does not open a video.
     */
    @Nullable
    static String parseVideoId(@Nullable String url) {
        if (url == null) {
            return null;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (scheme.equals("vnd.youtube")) {
                // vnd.youtube:VIDEO_ID or vnd.youtube://VIDEO_ID
                return toVideoId(firstSegment(uri.getSchemeSpecificPart()));
            }

            String host = uri.getHost();
            if (!scheme.equals("http") && !scheme.equals("https") || host == null) {
                return null;
            }
            host = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (host.equals("youtu.be")) {
                return toVideoId(firstSegment(path));
            }
            if (!YOUTUBE_HOSTS.contains(host)) {
                return null;
            }
            if (path.equals("/watch") || path.equals("/watch/")) {
                return toVideoId(GhostPlayPatch.extractQueryParam(url, "v"));
            }
            for (String prefix : VIDEO_PATH_PREFIXES) {
                if (path.startsWith(prefix)) {
                    return toVideoId(firstSegment(path.substring(prefix.length())));
                }
            }
            return null;
        } catch (URISyntaxException ex) {
            Logger.printDebug(() -> "Could not parse link: " + url, ex);
            return null;
        }
    }

    @Nullable
    private static String toVideoId(@Nullable String value) {
        return VideoInformation.isVideoId(value) ? value : null;
    }

    /**
     * @return The text up to the first '/', '?' or '#', after any leading slashes.
     */
    private static String firstSegment(String value) {
        int start = 0;
        while (start < value.length() && value.charAt(start) == '/') {
            start++;
        }
        int end = start;
        while (end < value.length() && "/?#".indexOf(value.charAt(end)) < 0) {
            end++;
        }
        return value.substring(start, end);
    }
}
