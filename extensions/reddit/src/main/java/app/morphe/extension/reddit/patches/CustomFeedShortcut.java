/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Chosen feed of the Custom feed navigation bar shortcut, and the custom feeds the app loaded.
 */
@SuppressWarnings("unused")
public final class CustomFeedShortcut {

    /**
     * Interface to read custom feed fields, added to the app custom feed model.
     */
    public interface CustomFeedInterface {
        // Methods are added during patching.
        String patch_getPath();

        String patch_getDisplayName();

        @Nullable
        String patch_getIconUrl();
    }

    public static final class FeedEntry {
        public final String path;
        public final String displayName;
        @Nullable
        public final String iconUrl;

        FeedEntry(String path, @Nullable String displayName) {
            this(path, displayName, null);
        }

        FeedEntry(String path, @Nullable String displayName, @Nullable String iconUrl) {
            this.path = path;
            String name = sanitizeName(displayName);
            this.displayName = name.isEmpty() ? nameFromPath(path) : name;
            String sanitizedIconUrl = sanitizeName(iconUrl);
            this.iconUrl = sanitizedIconUrl.isEmpty() ? null : sanitizedIconUrl;
        }
    }

    private static final int MAX_KNOWN_FEEDS = 50;
    private static final char ENTRY_SEPARATOR = '\n';
    private static final char NAME_SEPARATOR = '\t';

    /**
     * A feed path, such as user/name/m/feed, or a link to the feed.
     */
    private static final Pattern PATH_PATTERN = Pattern.compile(
            "^(?:(?:https?://)?(?:(?:www|old|new|sh)\\.)?reddit\\.com/+|/*)(?:(?:u|user)/([A-Za-z0-9_-]{3,20})|(me))/m/([A-Za-z0-9_]{1,50})/*(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE);

    private CustomFeedShortcut() {
    }

    /**
     * Injection point.
     *
     * @param feeds Custom feeds the app loaded for the signed-in user.
     */
    public static void rememberFeeds(@Nullable List<?> feeds) {
        try {
            if (feeds == null || feeds.isEmpty()) {
                return;
            }

            List<FeedEntry> entries = new ArrayList<>(feeds.size());
            for (Object feed : feeds) {
                if (feed instanceof CustomFeedInterface customFeed) {
                    String path = normalizePath(customFeed.patch_getPath());
                    if (path != null) {
                        entries.add(new FeedEntry(
                                path,
                                customFeed.patch_getDisplayName(),
                                customFeed.patch_getIconUrl()
                        ));
                    }
                }
            }
            if (!entries.isEmpty()) {
                saveLoadedFeeds(entries);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "rememberFeeds failure", ex);
        }
    }

    private static synchronized void saveLoadedFeeds(List<FeedEntry> entries) {
        saveSidebarFeeds(entries);

        // Newly loaded feeds go first, and replace the saved entries of the same feeds.
        List<FeedEntry> feeds = new ArrayList<>(entries);
        feeds.addAll(getKnownFeeds());
        saveKnownFeeds(feeds);
    }

    private static void saveSidebarFeeds(List<FeedEntry> entries) {
        StringBuilder builder = new StringBuilder();
        Set<String> savedPaths = new HashSet<>();
        for (FeedEntry entry : entries) {
            if (savedPaths.size() >= MAX_KNOWN_FEEDS) {
                break;
            }
            if (savedPaths.add(entry.path.toLowerCase(Locale.ROOT))) {
                if (builder.length() > 0) {
                    builder.append(ENTRY_SEPARATOR);
                }
                builder.append(entry.path)
                        .append(NAME_SEPARATOR)
                        .append(entry.displayName)
                        .append(NAME_SEPARATOR)
                        .append(entry.iconUrl != null ? entry.iconUrl : "");
            }
        }

        String value = builder.toString();
        if (!value.equals(Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS.get())) {
            Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS.save(value);
        }
    }

    /**
     * @return Custom feeds for the sidebar, in the order last loaded by the app.
     */
    public static synchronized List<FeedEntry> getSidebarFeeds() {
        List<FeedEntry> feeds = new ArrayList<>();
        String saved = Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS.get();
        if (saved.isEmpty()) {
            return feeds;
        }

        Set<String> seenPaths = new HashSet<>();
        for (String line : saved.split(String.valueOf(ENTRY_SEPARATOR))) {
            int firstSeparator = line.indexOf(NAME_SEPARATOR);
            String path = normalizePath(firstSeparator < 0 ? line : line.substring(0, firstSeparator));
            if (path == null || !seenPaths.add(path.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String rest = firstSeparator < 0 ? "" : line.substring(firstSeparator + 1);
            int secondSeparator = rest.indexOf(NAME_SEPARATOR);
            String name = secondSeparator < 0 ? rest : rest.substring(0, secondSeparator);
            String iconUrl = secondSeparator < 0 ? null : rest.substring(secondSeparator + 1);
            feeds.add(new FeedEntry(path, name, iconUrl));
            if (feeds.size() >= MAX_KNOWN_FEEDS) {
                break;
            }
        }
        return feeds;
    }

    /**
     * @return Custom feeds the app loaded, most recently loaded first.
     */
    public static synchronized List<FeedEntry> getKnownFeeds() {
        List<FeedEntry> feeds = new ArrayList<>();
        String saved = Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.get();
        if (saved.isEmpty()) {
            return feeds;
        }

        for (String line : saved.split(String.valueOf(ENTRY_SEPARATOR))) {
            int separator = line.indexOf(NAME_SEPARATOR);
            String path = normalizePath(separator < 0 ? line : line.substring(0, separator));
            if (path != null) {
                feeds.add(new FeedEntry(path, separator < 0 ? null : line.substring(separator + 1)));
            }
        }
        return feeds;
    }

    public static synchronized void forgetFeed(String path) {
        List<FeedEntry> feeds = getKnownFeeds();
        feeds.removeIf(entry -> entry.path.equalsIgnoreCase(path));
        saveKnownFeeds(feeds);
    }

    private static void saveKnownFeeds(List<FeedEntry> feeds) {
        StringBuilder builder = new StringBuilder();
        Set<String> savedPaths = new HashSet<>();
        for (FeedEntry entry : feeds) {
            if (savedPaths.size() >= MAX_KNOWN_FEEDS) {
                break;
            }
            if (savedPaths.add(entry.path.toLowerCase(Locale.ROOT))) {
                if (builder.length() > 0) {
                    builder.append(ENTRY_SEPARATOR);
                }
                builder.append(entry.path).append(NAME_SEPARATOR).append(entry.displayName);
            }
        }

        String value = builder.toString();
        if (!value.equals(Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.get())) {
            Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.save(value);
        }
    }

    /**
     * @return The feed path as user/name/m/feed or me/m/feed, or null if it is not a custom feed.
     */
    @Nullable
    public static String normalizePath(@Nullable String path) {
        if (path == null) {
            return null;
        }
        Matcher matcher = PATH_PATTERN.matcher(path.trim());
        if (!matcher.matches()) {
            return null;
        }
        String owner = matcher.group(1);
        String name = matcher.group(3);
        return owner != null ? "user/" + owner + "/m/" + name : "me/m/" + name;
    }

    /**
     * @param path Normalized feed path.
     */
    public static String nameFromPath(String path) {
        return path.substring(path.lastIndexOf("/m/") + 3);
    }

    /**
     * @param path Normalized feed path.
     * @return The path as u/name/m/feed or m/feed.
     */
    public static String formatShortPath(String path) {
        if (path.startsWith("user/")) {
            return "u/" + path.substring("user/".length());
        }
        return path.substring("me/".length());
    }

    @Nullable
    public static String getChosenPath() {
        return normalizePath(Settings.NAVIGATION_BAR_CUSTOM_FEED.get());
    }

    @Nullable
    public static String getChosenName() {
        String path = getChosenPath();
        return path == null ? null : new FeedEntry(path, Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.get()).displayName;
    }

    /**
     * Saves the chosen feed, or clears it if the path is null or not a custom feed.
     */
    public static void setChosen(@Nullable String path, @Nullable String name) {
        String normalized = normalizePath(path);
        if (normalized == null) {
            Settings.NAVIGATION_BAR_CUSTOM_FEED.resetToDefault();
            Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.resetToDefault();
        } else {
            Settings.NAVIGATION_BAR_CUSTOM_FEED.save(normalized);
            Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.save(new FeedEntry(normalized, name).displayName);
        }
    }

    @Nullable
    static String getLink() {
        String path = getChosenPath();
        return path == null ? null : "reddit://reddit/" + path;
    }

    private static String sanitizeName(@Nullable String name) {
        if (name == null) {
            return "";
        }
        return name.replace(NAME_SEPARATOR, ' ').replace('\r', ' ').replace(ENTRY_SEPARATOR, ' ').trim();
    }
}
