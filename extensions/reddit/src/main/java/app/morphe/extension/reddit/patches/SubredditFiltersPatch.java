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
 * Hides feed posts from subreddits whose names match a regular expression.
 * <p>
 * Modern feeds are lists of feed elements. A post element contains child elements that show
 * its community, such as the metadata header, and those exist before the feed is processed,
 * so the community is read from them. The community is also saved by link id when Reddit
 * creates the post model, as a fallback for elements without a community child.
 * <p>
 * Posts are not hidden inside the community itself, or in personal lists such as saved posts.
 * The community is recorded even while no filter is set, because the setting can be changed
 * without restarting the app.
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
        List<?> patch_getCommunityChildren();
    }

    /**
     * Added to Reddit's metadata header element during patching.
     */
    public interface CommunityElement {
        @Nullable
        String patch_getAuthorName();

        @Nullable
        String patch_getDetails();
    }

    /**
     * Added to Reddit's classic view post element during patching.
     */
    public interface ClassicPostElement {
        @Nullable
        String patch_getSubredditName();
    }

    private static final String POST_ID_PREFIX = "t3_";

    /**
     * Number of posts to keep the communities of. More than the posts of a feed that are kept loaded.
     */
    private static final int MAX_POSTS = 1000;

    /**
     * The most recently created feed posts, by link id.
     */
    private static final Map<String, String> POSTS
            = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    private static final RegexFilters REGEX_FILTERS =
            new RegexFilters(Settings.SUBREDDIT_FILTERS, "subreddit filter");

    private SubredditFiltersPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * @return The community name without an {@code r/} prefix, or {@code null} if there is no
     * community, such as for a user profile.
     */
    @Nullable
    private static String normalizeCommunity(@Nullable String community) {
        if (community == null) return null;

        community = community.trim();
        if (community.startsWith("/")) {
            community = community.substring(1).trim();
        }

        if (community.regionMatches(true, 0, "r/", 0, 2)) {
            community = community.substring(2).trim();
        }

        // User profiles are not communities.
        if (community.regionMatches(true, 0, "u/", 0, 2)
                || community.regionMatches(true, 0, "u_", 0, 2)) {
            return null;
        }

        return community.isEmpty() ? null : community;
    }

    private static boolean matches(List<Pattern> patterns, @Nullable String community) {
        if (community == null) return false;

        // Allow filters to include, or omit, the r/ prefix.
        return RegexFilters.matchesAny(patterns, community)
                || RegexFilters.matchesAny(patterns, "r/" + community)
                || RegexFilters.matchesAny(patterns, "/r/" + community);
    }

    @Nullable
    private static String getCommunity(Link link) {
        // Posts of user profiles have the bare user name as subreddit, and only the prefixed
        // name shows that the post is not from a community.
        String prefixed = link.getSubredditNamePrefixed();
        if (prefixed != null && !prefixed.isEmpty()) {
            return normalizeCommunity(prefixed);
        }
        return normalizeCommunity(link.getSubreddit());
    }

    /**
     * The community of a feed element, from its child elements if it has any, otherwise
     * from the post model saved by link id.
     */
    @Nullable
    private static String getCommunity(Object element) {
        if (element instanceof ClassicPostElement classicPost) {
            String community = normalizeCommunity(classicPost.patch_getSubredditName());
            if (community != null) return community;
        }

        if (element instanceof PostElement post) {
            List<?> children = post.patch_getCommunityChildren();
            if (children != null) {
                for (Object child : children) {
                    String community = null;
                    if (child instanceof ClassicPostElement classicChild) {
                        community = normalizeCommunity(classicChild.patch_getSubredditName());
                    } else if (child instanceof CommunityElement header) {
                        community = getCommunity(header);
                    }
                    if (community != null) return community;
                }
            }
        }

        if (element instanceof FeedElement feedElement) {
            return getCommunity(feedElement.getLinkId());
        }
        return null;
    }

    @Nullable
    private static String getCommunity(CommunityElement header) {
        String details = header.patch_getDetails();
        String authorName = header.patch_getAuthorName();

        if (details != null) {
            details = stripBulletDetails(details);
            String community = normalizeCommunity(details);
            if (community != null) {
                if (isCommunityPrefixed(details)) return community;

                // A header without a prefix shows the author in some feeds. The details are
                // a community only when they differ from the author name.
                if (authorName == null
                        || !stripIdentityPrefix(details).equalsIgnoreCase(
                                stripIdentityPrefix(stripBulletDetails(authorName)))) {
                    return community;
                }
            }
            // The details show the author instead of the community.
        }

        if (authorName != null) {
            authorName = stripBulletDetails(authorName);
            if (isCommunityPrefixed(authorName)) {
                return normalizeCommunity(authorName);
            }
        }
        return null;
    }

    private static String stripBulletDetails(String value) {
        value = value.trim();
        int detailsStart = value.indexOf(" • ");
        return detailsStart >= 0 ? value.substring(0, detailsStart).trim() : value;
    }

    private static boolean isCommunityPrefixed(String value) {
        value = value.trim();
        return value.regionMatches(true, 0, "r/", 0, 2)
                || value.regionMatches(true, 0, "/r/", 0, 3);
    }

    private static String stripIdentityPrefix(String value) {
        value = value.trim();
        if (value.startsWith("/")) {
            value = value.substring(1).trim();
        }
        if (value.regionMatches(true, 0, "r/", 0, 2)
                || value.regionMatches(true, 0, "u/", 0, 2)
                || value.regionMatches(true, 0, "u_", 0, 2)) {
            value = value.substring(2).trim();
        }
        return value;
    }

    private static String getFullId(String linkId) {
        return linkId.startsWith(POST_ID_PREFIX) ? linkId : POST_ID_PREFIX + linkId;
    }

    /**
     * Injection point. Called when Reddit creates a post model.
     */
    public static void setLink(Link link) {
        try {
            String community = getCommunity(link);
            String linkId = link.getKindWithId();
            if (community == null || linkId == null) return;

            synchronized (POSTS) {
                POSTS.put(getFullId(linkId), community);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLink failure", ex);
        }
    }

    /**
     * Injection point. Filters the posts of modern feeds.
     *
     * @param feedType Reddit's FeedType enum.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            if (!isFilteredFeed(feedType)) return elements;

            List<Pattern> patterns = REGEX_FILTERS.getPatterns();
            if (patterns.isEmpty()) return elements;

            List<Object> filtered = null;
            for (int i = 0, size = elements.size(); i < size; i++) {
                Object element = elements.get(i);
                String community = getCommunity(element);
                if (matches(patterns, community)) {
                    Logger.printDebug(() -> "Hiding post from " + community);
                    if (filtered == null) {
                        filtered = new ArrayList<>(elements.subList(0, i));
                    }
                    continue;
                }
                if (filtered != null) filtered.add(element);
            }
            return filtered == null ? elements : filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isFilteredFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) return false;

        return switch (type.name()) {
            // A community page only shows posts of that community. Hiding all of them would
            // leave the page empty, and the user is already browsing that community.
            case "SUBREDDIT", "ENTITY_DETAIL", "ENTITY_CATEGORY", "ARTICLE",
                 // Post details, such as a post opened from a notification.
                 "PDP", "POST_PERSPECTIVES",
                 // Personal and moderation lists, where hiding posts would make them inaccessible.
                 "QUEUE", "SAVED_POSTS", "SAVED_COMMENTS", "HISTORY",
                 "SUBMITTED_POSTS", "SUBMITTED_COMMENTS" -> false;
            default -> true;
        };
    }

    @Nullable
    private static String getCommunity(@Nullable String linkId) {
        if (linkId == null) return null;

        synchronized (POSTS) {
            return POSTS.get(getFullId(linkId));
        }
    }
}
