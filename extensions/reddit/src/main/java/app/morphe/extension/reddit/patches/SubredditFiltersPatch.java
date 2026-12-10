/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6212
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.RegexFilters;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Hides feed posts from subreddits with a name that matches a subreddit filter.
 * <p>
 * Modern feeds are lists of feed elements. The subreddit name of a post is in its header
 * element (card view) or classic post element (classic view), which are created before the feed
 * is processed. Posts without these get the subreddit name of the post model ({@link Link}),
 * which Reddit creates after the feed is processed, so they are hidden the next time
 * the feed is processed.
 * <p>
 * Posts are not hidden in the feed of their own subreddit, or in personal lists such as saved posts.
 */
@SuppressWarnings("unused")
public final class SubredditFiltersPatch {
    /**
     * Added to Reddit's feed element base class during patching. The class already has this method.
     */
    public interface FeedElement {
        String getLinkId();
    }

    /**
     * Added to Reddit's post feed element during patching.
     */
    public interface PostElement {
        @Nullable
        List<?> patch_getSubredditFilterChildren();
    }

    /**
     * Added to Reddit's post header element of the card view during patching.
     */
    public interface MetadataHeaderElement {
        @Nullable
        String patch_getAuthorName();

        @Nullable
        String patch_getDetails();
    }

    /**
     * Added to Reddit's post element of the classic view during patching.
     */
    public interface ClassicPostElement {
        @Nullable
        String patch_getSubredditName();
    }

    private static final String POST_ID_PREFIX = "t3_";

    private static final String SUBREDDIT_PREFIX = "r/";
    private static final String USER_PREFIX = "u/";
    /**
     * Prefix of the subreddit name of a user profile.
     */
    private static final String USER_SUBREDDIT_PREFIX = "u_";
    /**
     * Separates a name from more details in a post header.
     */
    private static final String DETAILS_SEPARATOR = " • ";
    private static final String[] NAME_PREFIXES = {SUBREDDIT_PREFIX, USER_PREFIX, USER_SUBREDDIT_PREFIX};

    /**
     * Number of posts to keep the subreddit names of. More than the posts of a feed that are kept loaded.
     */
    private static final int MAX_POSTS = 1000;

    /**
     * Subreddit names of the most recently created post models, by link id.
     */
    private static final Map<String, String> SUBREDDIT_NAMES
            = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    private static final RegexFilters FILTERS = new RegexFilters(Settings.SUBREDDIT_FILTERS);

    private SubredditFiltersPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    private static String getFullId(String linkId) {
        return linkId.startsWith(POST_ID_PREFIX) ? linkId : POST_ID_PREFIX + linkId;
    }

    /**
     * Injection point. Called when Reddit creates a post model.
     */
    public static void setLink(Link link) {
        try {
            if (FILTERS.getPatterns().isEmpty()) return;

            String linkId = link.getKindWithId();
            if (linkId == null) return;

            // Posts of user profiles have the user name as subreddit,
            // and only the prefixed name shows that it is not a subreddit.
            String prefixedName = link.getSubredditNamePrefixed();
            String subredditName = getSubredditName(prefixedName == null || prefixedName.isEmpty()
                    ? link.getSubreddit()
                    : prefixedName);
            if (subredditName == null) return;

            synchronized (SUBREDDIT_NAMES) {
                SUBREDDIT_NAMES.put(getFullId(linkId), subredditName);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLink failure", ex);
        }
    }

    /**
     * Injection point. Filters the posts of modern feeds.
     *
     * @param feedType Reddit's FeedType enum.
     * @param elements Feed elements of the page.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            List<Pattern> patterns = FILTERS.getPatterns();
            if (patterns.isEmpty() || !isFilteredFeed(feedType)) return elements;

            List<Object> filtered = new ArrayList<>(elements.size());
            for (Object element : elements) {
                String subredditName = getSubredditName(element);
                if (subredditName != null && isFiltered(patterns, subredditName)) {
                    Logger.printDebug(() -> "Hiding post from subreddit: " + subredditName);
                    continue;
                }
                filtered.add(element);
            }
            return filtered.size() == elements.size() ? elements : filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isFilteredFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) return false;

        return switch (type.name()) {
            // Feeds of a subreddit, where all posts are from that subreddit.
            case "SUBREDDIT", "ENTITY_DETAIL", "ENTITY_CATEGORY", "ARTICLE",
                 // Post details, such as a post opened from a notification.
                 "PDP", "POST_PERSPECTIVES",
                 // Personal and moderation lists, where hidden posts can not be found anymore.
                 "QUEUE", "SAVED_POSTS", "SAVED_COMMENTS", "HISTORY",
                 "SUBMITTED_POSTS", "SUBMITTED_COMMENTS" -> false;
            default -> true;
        };
    }

    private static boolean isFiltered(List<Pattern> patterns, String subredditName) {
        // Filters can include the r/ prefix, with or without a leading slash.
        String prefixedName = SUBREDDIT_PREFIX + subredditName;
        return RegexFilters.matches(patterns, subredditName)
                || RegexFilters.matches(patterns, prefixedName)
                || RegexFilters.matches(patterns, "/" + prefixedName);
    }

    /**
     * @return The subreddit name of a feed element, without the r/ prefix,
     * or null if it is not known or the post is from a user profile.
     */
    @Nullable
    private static String getSubredditName(Object element) {
        String subredditName;
        if (element instanceof ClassicPostElement classicPost) {
            subredditName = getSubredditName(classicPost.patch_getSubredditName());
            if (subredditName != null) return subredditName;
        }

        if (element instanceof PostElement post) {
            List<?> children = post.patch_getSubredditFilterChildren();
            if (children != null) {
                for (Object child : children) {
                    subredditName = getChildSubredditName(child);
                    if (subredditName != null) return subredditName;
                }
            }
        }

        if (element instanceof FeedElement feedElement) {
            String linkId = feedElement.getLinkId();
            if (linkId != null) {
                synchronized (SUBREDDIT_NAMES) {
                    return SUBREDDIT_NAMES.get(getFullId(linkId));
                }
            }
        }

        return null;
    }

    @Nullable
    private static String getChildSubredditName(Object element) {
        if (element instanceof ClassicPostElement classicPost) {
            return getSubredditName(classicPost.patch_getSubredditName());
        }
        if (element instanceof MetadataHeaderElement header) {
            return getSubredditName(header);
        }
        return null;
    }

    /**
     * The header shows the subreddit name in its details, unless the details are the author,
     * the same check Reddit does to choose the header label. Some headers show the
     * subreddit name in the author name instead.
     */
    @Nullable
    private static String getSubredditName(MetadataHeaderElement header) {
        String details = header.patch_getDetails();
        String authorName = header.patch_getAuthorName();

        if (details != null) {
            String name = getHeaderName(details);
            if (hasPrefix(name, SUBREDDIT_PREFIX) || authorName == null
                    || !removePrefix(name).equalsIgnoreCase(removePrefix(getHeaderName(authorName)))) {
                String subredditName = getSubredditName(name);
                if (subredditName != null) return subredditName;
            }
        }

        if (authorName != null) {
            String name = getHeaderName(authorName);
            if (hasPrefix(name, SUBREDDIT_PREFIX)) {
                return getSubredditName(name);
            }
        }

        return null;
    }

    /**
     * @return The subreddit name without the r/ prefix, or null if the name is empty or
     * is a user profile.
     */
    @Nullable
    private static String getSubredditName(@Nullable String name) {
        if (name == null) return null;

        name = getHeaderName(name);
        if (hasPrefix(name, USER_PREFIX) || hasPrefix(name, USER_SUBREDDIT_PREFIX)) return null;

        if (hasPrefix(name, SUBREDDIT_PREFIX)) {
            name = name.substring(SUBREDDIT_PREFIX.length()).trim();
        }
        return name.isEmpty() ? null : name;
    }

    /**
     * @return The name before any further details, without a leading slash.
     */
    private static String getHeaderName(String text) {
        int separatorIndex = text.indexOf(DETAILS_SEPARATOR);
        if (separatorIndex >= 0) {
            text = text.substring(0, separatorIndex);
        }
        text = text.trim();
        return text.startsWith("/") ? text.substring(1).trim() : text;
    }

    /**
     * @return The name without an r/, u/ or u_ prefix.
     */
    private static String removePrefix(String name) {
        for (String prefix : NAME_PREFIXES) {
            if (hasPrefix(name, prefix)) {
                return name.substring(prefix.length()).trim();
            }
        }
        return name;
    }

    private static boolean hasPrefix(String name, String prefix) {
        return name.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
