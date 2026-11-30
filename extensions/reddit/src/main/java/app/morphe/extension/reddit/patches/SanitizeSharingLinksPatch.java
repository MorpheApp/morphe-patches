/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;

@SuppressWarnings("unused")
public final class SanitizeSharingLinksPatch {

    public enum ShareLinkDomain {
        REDDIT(null),
        VXREDDIT("vxreddit.com"),
        REDDITEZ("redditez.com"),
        CUSTOM(null);

        @Nullable
        final String domain;

        ShareLinkDomain(@Nullable String domain) {
            this.domain = domain;
        }
    }

    public static final class CustomShareLinkDomainAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.SHARE_LINK_DOMAIN.get() == ShareLinkDomain.CUSTOM;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.SHARE_LINK_DOMAIN);
        }
    }

    /**
     * Lowercase domain with at least two labels, such as "example.com".
     */
    private static final Pattern DOMAIN_PATTERN = Pattern.compile(
            "[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @return The link with its Reddit host replaced by the selected share link domain.
     */
    public static String changeShareDomain(String url) {
        try {
            String domain = getShareDomain();
            if (domain == null) {
                return url;
            }

            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            if (host != null && isRedditHost(host.toLowerCase(Locale.ROOT))) {
                return uri.buildUpon().authority(domain).build().toString();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "changeShareDomain failure", ex);
        }

        return url;
    }

    /**
     * Injection point.
     */
    public static boolean stripQueryParameters() {
        return Settings.SANITIZE_SHARING_LINKS.get();
    }

    /**
     * Injection point.
     * Short links (/r/subreddit/s/id) redirect to the full link with a unique share_id.
     */
    public static boolean disableShortLinks() {
        return Settings.SANITIZE_SHARING_LINKS.get() || getShareDomain() != null;
    }

    /**
     * @return The domain shared links use, or null to keep the Reddit domain.
     */
    @Nullable
    private static String getShareDomain() {
        ShareLinkDomain selected = Settings.SHARE_LINK_DOMAIN.get();
        if (selected == ShareLinkDomain.CUSTOM) {
            return parseCustomDomain(Settings.SHARE_LINK_CUSTOM_DOMAIN.get());
        }
        return selected.domain;
    }

    /**
     * @param text A domain such as "example.com". A scheme and a path are allowed and ignored.
     * @return The lowercase domain, or null if the text is not a domain or is a Reddit domain.
     */
    @Nullable
    private static String parseCustomDomain(String text) {
        String value = text.trim();
        if (!value.contains("://")) {
            value = "https://" + value;
        }

        String host = Uri.parse(value).getHost();
        if (host != null) {
            host = host.toLowerCase(Locale.ROOT);
            if (DOMAIN_PATTERN.matcher(host).matches() && !isRedditHost(host)) {
                return host;
            }
        }

        Logger.printDebug(() -> "Ignoring invalid custom share link domain: " + text);
        return null;
    }

    private static boolean isRedditHost(String host) {
        return "reddit.com".equals(host) || host.endsWith(".reddit.com");
    }
}
