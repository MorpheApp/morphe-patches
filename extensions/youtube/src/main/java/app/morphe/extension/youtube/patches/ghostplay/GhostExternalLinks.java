/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5545
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.OpenSharedLinksActivity;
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

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{11}");

    /**
     * The activity of the link that waits for the choice. It must not open the app.
     */
    private static WeakReference<Activity> askingActivityRef = new WeakReference<>(null);

    /**
     * Time the link of a choice opens without asking again.
     */
    private static final long CHOSEN_LINK_WINDOW_MILLISECONDS = 10_000;

    /**
     * Link of the last choice. It opens again with the intent of the other app, which can name that app
     * as the referrer, and YouTube drops unknown extras, so it is kept here.
     */
    @Nullable
    private static volatile String chosenLink;
    private static volatile long chosenLinkTime;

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
            String url = link == null ? null : link.toString();
            if (consumeChosenLink(url)) {
                return true;
            }
            String videoId = parseVideoId(url);
            if (videoId == null || !isFromOtherApp(activity, link)) {
                return true;
            }
            if (GhostPlayPatch.isSessionGhostActive()
                    || (isShortsLink(url) && Settings.GHOST_PLAY_AUTO_SHORTS.get())) {
                // Plays in Ghost mode anyway.
                return true;
            }

            if (mode == Mode.GHOST) {
                Logger.printDebug(() -> "Opening link of another app in Ghost mode: " + videoId);
                GhostPlayPatch.prepareGhostLaunch(videoId);
                return true;
            }

            Logger.printDebug(() -> "Asking how to open link of another app: " + videoId);
            askingActivityRef = new WeakReference<>(activity);
            activity.startActivity(new Intent(activity, GhostLinkActivity.class)
                    .putExtra(GhostLinkActivity.EXTRA_LINK, new Intent(intent)));
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "onResolveLink failure", ex);
            return true;
        }
    }

    /**
     * Injection point. The activity that opens the links of other apps opens the app.
     * Some versions open the app even if the link is not resolved.
     *
     * @return If the app must not open, as the link waits for the choice.
     */
    public static boolean shouldBlockStart(Activity activity, Intent intent) {
        if (askingActivityRef.get() != activity) {
            return false;
        }
        ComponentName component = intent.getComponent();
        return component == null || !GhostLinkActivity.class.getName().equals(component.getClassName());
    }

    /**
     * The link opens next without asking, as it was chosen how to open it.
     */
    static void setChosenLink(String url) {
        chosenLink = url;
        chosenLinkTime = System.currentTimeMillis();
    }

    private static boolean consumeChosenLink(@Nullable String url) {
        String chosen = chosenLink;
        if (url == null || !url.equals(chosen)) {
            return false;
        }
        chosenLink = null;
        return System.currentTimeMillis() - chosenLinkTime < CHOSEN_LINK_WINDOW_MILLISECONDS;
    }

    /**
     * The app also opens links with this activity, such as the links that other apps send to the share menu.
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
            if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
                return null;
            }

            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (host.equals("youtu.be")) {
                return toVideoId(firstSegment(path));
            }
            if (!host.equals("youtube.com") && !host.equals("www.youtube.com") && !host.equals("m.youtube.com")) {
                return null;
            }
            if (path.equals("/watch") || path.equals("/watch/")) {
                return toVideoId(queryParameter(uri.getRawQuery(), "v"));
            }
            for (String prefix : new String[]{"/shorts/", "/live/", "/embed/", "/v/"}) {
                if (path.startsWith(prefix)) {
                    return toVideoId(firstSegment(path.substring(prefix.length())));
                }
            }
            return null;
        } catch (URISyntaxException ex) {
            Logger.printDebug(() -> "Could not parse link: " + url);
            return null;
        }
    }

    static boolean isShortsLink(@Nullable String url) {
        try {
            URI uri = new URI(url);
            return uri.getPath() != null && uri.getPath().startsWith("/shorts/") && parseVideoId(url) != null;
        } catch (Exception ex) {
            return false;
        }
    }

    @Nullable
    private static String toVideoId(@Nullable String value) {
        return value != null && VIDEO_ID_PATTERN.matcher(value).matches() ? value : null;
    }

    /**
     * @return The text up to the first '/', '?' or '#', after any leading slashes.
     */
    @Nullable
    private static String firstSegment(@Nullable String value) {
        if (value == null) {
            return null;
        }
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

    @Nullable
    private static String queryParameter(@Nullable String query, String key) {
        if (query == null) {
            return null;
        }
        String prefix = key + "=";
        for (String part : query.split("&")) {
            if (part.startsWith(prefix)) {
                return part.substring(prefix.length());
            }
        }
        return null;
    }
}
