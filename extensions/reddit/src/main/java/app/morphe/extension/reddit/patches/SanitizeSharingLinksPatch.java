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

    private static final Pattern DOMAIN_PATTERN = Pattern.compile(
            "^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     */
    @Nullable
    public static String changeShareDomain(@Nullable String url) {
        try {
            if (url == null) {
                return null;
            }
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

    @Nullable
    private static String getShareDomain() {
        ShareLinkDomain selected = Settings.SHARE_LINK_DOMAIN.get();
        if (selected == ShareLinkDomain.CUSTOM) {
            return normalize(Settings.SHARE_LINK_CUSTOM_DOMAIN.get());
        }
        return selected.domain;
    }

    @Nullable
    private static String normalize(@Nullable String text) {
        if (text == null) {
            return null;
        }
        String s = text.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("https://")) {
            s = s.substring("https://".length());
        } else if (s.startsWith("http://")) {
            s = s.substring("http://".length());
        }
        int cut = s.length();
        final int slash = s.indexOf('/');
        if (slash >= 0 && slash < cut) {
            cut = slash;
        }
        final int query = s.indexOf('?');
        if (query >= 0 && query < cut) {
            cut = query;
        }
        final int hash = s.indexOf('#');
        if (hash >= 0 && hash < cut) {
            cut = hash;
        }
        s = s.substring(0, cut);
        if (!DOMAIN_PATTERN.matcher(s).matches() || isRedditHost(s)) {
            return null;
        }
        return s;
    }

    private static boolean isRedditHost(String host) {
        return "reddit.com".equals(host) || host.endsWith(".reddit.com");
    }
}
