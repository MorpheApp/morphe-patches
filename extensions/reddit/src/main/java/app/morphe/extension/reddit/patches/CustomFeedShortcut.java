/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
 * Storage and feed-list capture for the Custom feed navigation bar shortcut.
 */
@SuppressWarnings("unused")
public final class CustomFeedShortcut {

    public static final class FeedEntry {
        public final String path;
        public final String displayName;

        FeedEntry(String path, String displayName) {
            this.path = path;
            this.displayName = displayName;
        }
    }

    private static final int MAX_KNOWN_FEEDS = 50;

    private static final Pattern PATH_PATTERN = Pattern.compile(
            "^(?:(?:https?://)?(?:(?:www|old|new|sh)\\.)?reddit\\.com/+|/*)(?:(?:u|user)/([A-Za-z0-9_-]{3,20})|(me))/m/([A-Za-z0-9_]{1,50})/*(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE);

    @Nullable
    private static volatile Class<?> cachedMultiredditClass;
    @Nullable
    private static volatile Method getPathMethod;
    @Nullable
    private static volatile Field pathField;
    @Nullable
    private static volatile Method getDisplayNameMethod;

    private CustomFeedShortcut() {}

    /**
     * Injection point.
     */
    public static void rememberFeeds(@Nullable List<?> feeds) {
        try {
            if (feeds == null || feeds.isEmpty()) {
                return;
            }
            List<FeedEntry> merged = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Object item : feeds) {
                if (item == null) {
                    continue;
                }
                FeedEntry entry = readFeedEntry(item);
                if (entry == null) {
                    continue;
                }
                String key = entry.path.toLowerCase(Locale.ROOT);
                if (seen.add(key)) {
                    merged.add(entry);
                    if (merged.size() >= MAX_KNOWN_FEEDS) {
                        break;
                    }
                }
            }
            if (merged.isEmpty()) {
                return;
            }
            synchronized (CustomFeedShortcut.class) {
                for (FeedEntry existing : getKnownFeeds()) {
                    if (merged.size() >= MAX_KNOWN_FEEDS) {
                        break;
                    }
                    String key = existing.path.toLowerCase(Locale.ROOT);
                    if (seen.add(key)) {
                        merged.add(existing);
                    }
                }
                String encoded = encodeEntries(merged);
                String previous = Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.get();
                if (!encoded.equals(previous)) {
                    Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.save(encoded);
                }
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "rememberFeeds failure", ex);
        }
    }

    @Nullable
    private static FeedEntry readFeedEntry(Object item) throws Exception {
        Class<?> cls = item.getClass();
        Method pathMethod = getPathMethod;
        Field resolvedPathField = pathField;
        Method nameMethod = getDisplayNameMethod;
        if (cachedMultiredditClass != cls || (pathMethod == null && resolvedPathField == null) || nameMethod == null) {
            pathMethod = resolvePathMethod(cls);
            resolvedPathField = pathMethod == null ? resolvePathField(cls) : null;
            nameMethod = cls.getMethod("getDisplayName");
            getPathMethod = pathMethod;
            pathField = resolvedPathField;
            getDisplayNameMethod = nameMethod;
            cachedMultiredditClass = cls;
        }
        Object rawPath = pathMethod != null ? pathMethod.invoke(item) : resolvedPathField.get(item);
        if (!(rawPath instanceof String)) {
            return null;
        }
        String path = normalizePath((String) rawPath);
        if (path == null) {
            return null;
        }
        Object rawName = nameMethod.invoke(item);
        String name = rawName instanceof String ? sanitizeName((String) rawName) : "";
        if (name.isEmpty()) {
            name = nameFromPath(path);
        }
        return new FeedEntry(path, name);
    }

    @Nullable
    private static Method resolvePathMethod(Class<?> cls) {
        for (Method method : cls.getMethods()) {
            if (method.getParameterTypes().length != 0 || method.getReturnType() != String.class) {
                continue;
            }
            String name = method.getName();
            if ("getPath".equals(name) || name.startsWith("getPath-")) {
                return method;
            }
        }
        return null;
    }

    private static Field resolvePathField(Class<?> cls) throws NoSuchFieldException {
        Field field = cls.getDeclaredField("path");
        field.setAccessible(true);
        return field;
    }

    public static synchronized List<FeedEntry> getKnownFeeds() {
        String raw = Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.get();
        if (raw.isEmpty()) {
            return new ArrayList<>();
        }
        List<FeedEntry> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            int tab = line.indexOf('\t');
            String rawPath = tab >= 0 ? line.substring(0, tab) : line;
            String path = normalizePath(rawPath);
            if (path == null) {
                continue;
            }
            String key = path.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                continue;
            }
            String name = tab >= 0 ? sanitizeName(line.substring(tab + 1)) : "";
            if (name.isEmpty()) {
                name = nameFromPath(path);
            }
            result.add(new FeedEntry(path, name));
            if (result.size() >= MAX_KNOWN_FEEDS) {
                break;
            }
        }
        return result;
    }

    public static synchronized void forgetFeed(String path) {
        String target = normalizePath(path);
        if (target == null) {
            return;
        }
        List<FeedEntry> known = getKnownFeeds();
        List<FeedEntry> kept = new ArrayList<>(known.size());
        boolean removed = false;
        for (FeedEntry entry : known) {
            if (entry.path.equalsIgnoreCase(target)) {
                removed = true;
            } else {
                kept.add(entry);
            }
        }
        if (removed) {
            Settings.NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN.save(encodeEntries(kept));
        }
    }

    @Nullable
    public static String normalizePath(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Matcher matcher = PATH_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return null;
        }
        String owner = matcher.group(1);
        String name = matcher.group(3);
        return owner != null ? "user/" + owner + "/m/" + name : "me/m/" + name;
    }

    public static String nameFromPath(@Nullable String path) {
        if (path == null) {
            return "";
        }
        int idx = path.lastIndexOf("/m/");
        return idx >= 0 ? path.substring(idx + 3) : path;
    }

    public static String formatShortPath(@Nullable String path) {
        if (path == null) {
            return "";
        }
        if (path.startsWith("user/")) {
            return "u/" + path.substring(5);
        }
        if (path.startsWith("me/m/")) {
            return path.substring(3);
        }
        return path;
    }

    @Nullable
    public static String getChosenPath() {
        return normalizePath(Settings.NAVIGATION_BAR_CUSTOM_FEED.get());
    }

    @Nullable
    public static String getChosenName() {
        String path = getChosenPath();
        if (path == null) {
            return null;
        }
        String name = sanitizeName(Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.get());
        return name.isEmpty() ? nameFromPath(path) : name;
    }

    public static void setChosen(@Nullable String path, @Nullable String name) {
        String normalized = normalizePath(path);
        if (normalized == null) {
            return;
        }
        String cleanName = sanitizeName(name);
        if (cleanName.isEmpty()) {
            cleanName = nameFromPath(normalized);
        }
        Settings.NAVIGATION_BAR_CUSTOM_FEED.save(normalized);
        Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.save(cleanName);
    }

    public static void clearChosen() {
        Settings.NAVIGATION_BAR_CUSTOM_FEED.resetToDefault();
        Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.resetToDefault();
    }

    @Nullable
    static String getLink() {
        String path = getChosenPath();
        return path != null ? "reddit://reddit/" + path : null;
    }

    private static String sanitizeName(@Nullable String name) {
        if (name == null) {
            return "";
        }
        return name.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String encodeEntries(List<FeedEntry> entries) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            FeedEntry entry = entries.get(i);
            sb.append(entry.path).append('\t').append(sanitizeName(entry.displayName));
        }
        return sb.toString();
    }
}
