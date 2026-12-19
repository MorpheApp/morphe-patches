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
import app.morphe.extension.shared.settings.StringSetting;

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
            String url = sanitizeName(iconUrl);
            this.iconUrl = url.isEmpty() ? null : url;
        }
    }

    private static final int MAX_KNOWN_FEEDS = 50;
    // Versions without navigation shortcuts can still offer the list Reddit just loaded.
    private static List<FeedEntry> sessionFeeds = new ArrayList<>();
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
     * @return If the Custom feed navigation bar button is included, which offers the loaded feeds.
     */
    @SuppressWarnings("SameReturnValue")
    private static boolean isShortcutIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param feeds Custom feeds the signed-in user created.
     */
    public static void rememberFeeds(@Nullable List<?> feeds) {
        try {
            if (feeds != null && isShortcutIncluded()) {
                addKnownFeeds(getEntries(feeds));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "rememberFeeds failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param feeds All custom feeds of the signed-in user.
     */
    public static void rememberAllFeeds(@Nullable List<?> feeds) {
        try {
            final boolean startPage = ChangeStartPagePatch.isPatchIncluded();
            final boolean sidebar = CustomFeedsSidebarRowPatch.isSectionEnabled();
            if (feeds == null || (!startPage && !sidebar && !isShortcutIncluded())) {
                return;
            }
            List<FeedEntry> entries = getEntries(feeds);
            if (startPage && !Settings.CHANGE_START_PAGE.isSetToDefault()) {
                updateStartFeedAvailability(entries);
            }
            if (isShortcutIncluded()) {
                addKnownFeeds(entries);
            } else if (startPage) {
                synchronized (CustomFeedShortcut.class) {
                    sessionFeeds = entries;
                }
            }
            if (sidebar) {
                // Replaced, so feeds the user removed are no longer shown.
                saveFeeds(Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS, entries);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "rememberAllFeeds failure", ex);
        }
    }

    /**
     * Only the complete list can tell us a previously listed feed disappeared. A pasted link
     * can point to a public feed the user never followed, so absence alone is not enough.
     */
    private static void updateStartFeedAvailability(List<FeedEntry> entries) {
        String path = normalizePath(Settings.CHANGE_START_PAGE.get());
        if (path == null) {
            return;
        }
        if (entries.stream().anyMatch(feed -> path.equalsIgnoreCase(feed.path))) {
            if (!path.equalsIgnoreCase(Settings.LISTED_START_FEED.get())) {
                Settings.LISTED_START_FEED.save(path);
            }
            if (!Settings.UNAVAILABLE_START_FEED.isSetToDefault()) {
                Settings.UNAVAILABLE_START_FEED.resetToDefault();
            }
        } else if (!path.equalsIgnoreCase(Settings.UNAVAILABLE_START_FEED.get())
                && (path.equalsIgnoreCase(Settings.LISTED_START_FEED.get()) || isKnownFeed(path))) {
            Settings.UNAVAILABLE_START_FEED.save(path);
        }
    }

    private static List<FeedEntry> getEntries(List<?> feeds) {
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
        return entries;
    }

    private static synchronized void addKnownFeeds(List<FeedEntry> entries) {
        // Newly loaded feeds go first, and replace the saved entries of the same feeds.
        List<FeedEntry> feeds = new ArrayList<>(entries);
        feeds.addAll(getKnownFeeds());
        saveFeeds(Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN, feeds);
    }

    /**
     * @return Custom feeds the app loaded, most recently loaded first.
     */
    public static synchronized List<FeedEntry> getKnownFeeds() {
        return isShortcutIncluded() ? readFeeds(Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN)
                : new ArrayList<>(sessionFeeds);
    }

    public static boolean isKnownFeed(String path) {
        return getKnownFeeds().stream().anyMatch(feed -> path.equalsIgnoreCase(feed.path));
    }

    /**
     * @return All custom feeds of the user, in the order the app last loaded them.
     */
    public static synchronized List<FeedEntry> getSidebarFeeds() {
        return readFeeds(Settings.CUSTOM_FEEDS_SIDEBAR_FEEDS);
    }

    public static synchronized void forgetFeed(String path) {
        if (!isShortcutIncluded()) {
            sessionFeeds.removeIf(entry -> entry.path.equalsIgnoreCase(path));
            return;
        }
        List<FeedEntry> feeds = getKnownFeeds();
        feeds.removeIf(entry -> entry.path.equalsIgnoreCase(path));
        saveFeeds(Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN, feeds);
    }

    /**
     * Each line of the setting is the path, name and icon url of a feed. The icon url is optional.
     */
    private static List<FeedEntry> readFeeds(StringSetting setting) {
        List<FeedEntry> feeds = new ArrayList<>();
        String saved = setting.get();
        if (saved.isEmpty()) {
            return feeds;
        }

        for (String line : saved.split(String.valueOf(ENTRY_SEPARATOR))) {
            String[] fields = line.split(String.valueOf(NAME_SEPARATOR), 3);
            String path = normalizePath(fields[0]);
            if (path != null) {
                feeds.add(new FeedEntry(
                        path,
                        fields.length > 1 ? fields[1] : null,
                        fields.length > 2 ? fields[2] : null
                ));
            }
        }
        return feeds;
    }

    private static synchronized void saveFeeds(StringSetting setting, List<FeedEntry> feeds) {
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
                if (entry.iconUrl != null) {
                    builder.append(NAME_SEPARATOR).append(entry.iconUrl);
                }
            }
        }

        String value = builder.toString();
        if (!value.equals(setting.get())) {
            setting.save(value);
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
        return path == null ? null : getLink(path);
    }

    /**
     * @param path Normalized feed path.
     */
    static String getLink(String path) {
        return "reddit://reddit/" + path;
    }

    private static String sanitizeName(@Nullable String name) {
        if (name == null) {
            return "";
        }
        return name.replace(NAME_SEPARATOR, ' ').replace('\r', ' ').replace(ENTRY_SEPARATOR, ' ').trim();
    }
}
