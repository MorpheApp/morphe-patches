/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import com.reddit.domain.model.SearchPost;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Fills the Posts and Comments tabs of a profile whose owner has hidden them.
 * <p>
 * Reddit answers those tabs with a banner saying the posts are hidden, but its search still
 * returns them for the author. When the banner arrives, that search is run and the results
 * are returned as native feed elements, page by page.
 */
@SuppressWarnings("unused")
public final class ShowHiddenProfileActivityPatch {

    /** Added to the data sources of the profile Posts and Comments tabs. */
    public interface ProfileFeed {
        /** Calls the original page loader. */
        Object patch_load(Object params, Object continuation);
    }

    /** Added to the parameters of a feed page request. */
    public interface PageParams {
        @Nullable
        String patch_getKey();
    }

    /** Added to a loaded feed page. */
    public interface Page {
        List<?> patch_getElements();

        /** A page with the same sort settings, holding other elements. */
        Object patch_copy(List<?> elements, @Nullable String nextKey);
    }

    /** Added to the banner shown in place of hidden posts or comments. */
    public interface NoContentBanner {
        Enum<?> patch_getType();

        String patch_getUsername();
    }

    /** Added to the dependency component that creates the profile tabs. */
    public interface Dependencies {
        Object patch_getSearch();

        Object patch_getMapper();
    }

    /** Added to Reddit's search data source. The continuation is a {@link ResultContinuation}. */
    public interface SearchDataSource {
        Object patch_searchPosts(String query, String searchId, @Nullable String cursor,
                                 Integer pageSize, Object continuation);

        Object patch_searchComments(String query, String searchId, @Nullable String cursor,
                                    Object continuation);
    }

    /** Added to the result of a search that did not fail. */
    public interface SearchSuccess {
        Object patch_getSearchData();
    }

    /** Added to the data of a successful search. */
    public interface SearchResults {
        List<?> patch_getResults();

        @Nullable
        String patch_getCursor();
    }

    /** Added to a comment found by search. */
    public interface SearchComment {
        /** The comment as an element of the profile Comments tab. */
        Object patch_toFeedElement();
    }

    /** Added to the mapper that turns posts into feed elements. */
    public interface FeedElementMapper {
        Object patch_getFeedElements(List<?> links, Object continuation);
    }

    /** Added to Kotlin's ContinuationImpl. */
    public interface Interceptable {
        /** The continuation that resumes on the dispatcher of this one. */
        Object patch_intercepted();
    }

    /** Prefix of the page keys made here: {@code morphe:<name>:<search cursor>}. */
    private static final String KEY = "morphe:";
    private static final int PAGE_SIZE = 25;

    @Nullable
    private static volatile Dependencies dependencies;
    /** The first page Reddit returned for a name. Later pages copy its sort settings. */
    private static final Map<String, Page> FIRST_PAGES = new ConcurrentHashMap<>();

    /**
     * @return If this patch was included during patching.
     */
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * @return Kotlin's COROUTINE_SUSPENDED.
     */
    private static Object coroutineSuspended() {
        return null;  // Modified during patching.
    }

    /**
     * Calls resumeWith of Reddit's obfuscated kotlin.coroutines.Continuation.
     */
    private static void resume(Object continuation, Object value) {
        // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static void setDependencies(Dependencies component) {
        dependencies = component;
    }

    /**
     * Injection point.
     *
     * @return Null to run the original loader, otherwise the value it must return.
     */
    @Nullable
    public static Object loadPosts(ProfileFeed feed, PageParams params, Object continuation) {
        return load(true, feed, params, continuation);
    }

    /**
     * Injection point.
     *
     * @return Null to run the original loader, otherwise the value it must return.
     */
    @Nullable
    public static Object loadComments(ProfileFeed feed, PageParams params, Object continuation) {
        return load(false, feed, params, continuation);
    }

    @Nullable
    private static Object load(boolean posts, ProfileFeed feed, PageParams params, Object continuation) {
        try {
            // The call made below goes to the original code. Resumed loads never get here.
            if (continuation instanceof ResultContinuation) {
                return null;
            }

            String key = params.patch_getKey();
            // A list already showing search results keeps paging after the setting is turned off.
            boolean ourPage = key != null && key.startsWith(KEY);
            if (!ourPage && !Settings.SHOW_HIDDEN_PROFILE_ACTIVITY.get()) {
                return null;
            }

            Completion completion = new Completion(continuation);

            if (ourPage) {
                String[] parts = key.split(":", 3);
                Page template = FIRST_PAGES.get(parts[1]);
                if (template == null) {
                    return null;
                }
                search(posts, parts[1], parts[2], continuation, template, false, completion);
                return completion.result();
            }

            Object result = feed.patch_load(params, new ResultContinuation(continuation,
                    value -> loaded(posts, value, continuation, completion)));
            if (result != coroutineSuspended()) {
                loaded(posts, result, continuation, completion);
            }
            return completion.result();
        } catch (Exception ex) {
            Logger.printException(() -> "load failure", ex);
            return null;
        }
    }

    /** Replaces a page holding the "hidden" banner. Anything else, including failures, passes through. */
    private static void loaded(boolean posts, Object value, Object caller, Completion completion) {
        try {
            if (value instanceof Page) {
                Page page = (Page) value;
                String name = hiddenName(page);
                if (name != null) {
                    FIRST_PAGES.put(name, page);
                    search(posts, name, null, caller, page, true, completion);
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "loaded failure", ex);
        }
        completion.finish(value);
    }

    /** The profile name, if the page is the banner for another user's hidden content. */
    @Nullable
    private static String hiddenName(Page page) {
        for (Object element : page.patch_getElements()) {
            if (element instanceof NoContentBanner) {
                NoContentBanner banner = (NoContentBanner) element;
                String name = banner.patch_getUsername();
                if (banner.patch_getType().name().contains("_VISITOR_")
                        && name.matches("[A-Za-z0-9_-]{1,32}")) {
                    return name;
                }
            }
        }
        return null;
    }

    /**
     * Finishes with one page of the author's activity.
     *
     * @param first If this replaces the banner. On failure the banner is then kept,
     *              and otherwise the list ends.
     */
    private static void search(boolean posts, String name, @Nullable String cursor, Object caller,
                               Page template, boolean first, Completion completion) {
        Runnable failed = () -> completion.finish(first
                ? template
                : template.patch_copy(new ArrayList<>(), null));
        try {
            Dependencies component = dependencies;
            if (component == null) {
                Logger.printDebug(() -> "No dependencies to search with");
                failed.run();
                return;
            }

            SearchDataSource search = (SearchDataSource) component.patch_getSearch();
            String query = "author:\"" + name + "\"";
            String searchId = UUID.randomUUID().toString();

            ResultContinuation results = new ResultContinuation(caller, value -> {
                try {
                    Object success = value instanceof SearchSuccess
                            ? ((SearchSuccess) value).patch_getSearchData()
                            : null;
                    if (!(success instanceof SearchResults)) {
                        Logger.printDebug(() -> "Search failed: " + value);
                        failed.run();
                        return;
                    }
                    SearchResults data = (SearchResults) success;

                    String next = data.patch_getCursor();
                    String key = next != null && !next.isEmpty() && !next.equals(cursor)
                            ? KEY + name + ":" + next
                            : null;
                    List<?> found = data.patch_getResults();
                    Logger.printDebug(() -> "Found " + found.size() + (posts ? " posts" : " comments"));

                    // An empty first page keeps the banner.
                    if (found.isEmpty() && first) {
                        completion.finish(template);
                        return;
                    }

                    // The banner stays above the first page, so a hidden profile can be told apart.
                    List<Object> elements = new ArrayList<>();
                    if (first && Settings.SHOW_HIDDEN_PROFILE_NOTICE.get()) {
                        for (Object element : template.patch_getElements()) {
                            if (element instanceof NoContentBanner) elements.add(element);
                        }
                    }

                    if (posts) {
                        addPosts(found, key, caller, template, elements, failed, completion);
                    } else {
                        for (Object hit : found) {
                            if (hit instanceof SearchComment) {
                                elements.add(((SearchComment) hit).patch_toFeedElement());
                            }
                        }
                        completion.finish(template.patch_copy(elements, key));
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "search result failure", ex);
                    failed.run();
                }
            });

            Object result = posts
                    ? search.patch_searchPosts(query, searchId, cursor, PAGE_SIZE, results)
                    : search.patch_searchComments(query, searchId, cursor, results);
            if (result != coroutineSuspended()) results.resumeWith(result);
        } catch (Exception ex) {
            Logger.printException(() -> "search failure", ex);
            failed.run();
        }
    }

    /** Turns search results into the same post cards other feeds use. */
    private static void addPosts(List<?> found, @Nullable String key, Object caller, Page template,
                                 List<Object> elements, Runnable failed, Completion completion) {
        List<Object> links = new ArrayList<>();
        for (Object hit : found) {
            if (hit instanceof SearchPost) links.add(((SearchPost) hit).getLink());
        }

        ResultContinuation mapped = new ResultContinuation(caller, value -> {
            if (value instanceof List) {
                elements.addAll((List<?>) value);
                completion.finish(template.patch_copy(elements, key));
            } else {
                Logger.printDebug(() -> "Could not create post cards: " + value);
                failed.run();
            }
        });
        FeedElementMapper mapper = (FeedElementMapper) dependencies.patch_getMapper();
        Object result = mapper.patch_getFeedElements(links, mapped);
        if (result != coroutineSuspended()) mapped.resumeWith(result);
    }

    // Coroutine handling.

    private interface Callback {
        void done(@Nullable Object value);
    }

    /**
     * Receives the result of a suspend method of the app. The patch makes this a Continuation
     * of the app, and adds getContext() returning the context of the caller.
     */
    private static final class ResultContinuation {
        private final Object caller;
        private final Callback callback;

        ResultContinuation(Object caller, Callback callback) {
            this.caller = caller;
            this.callback = callback;
        }

        public void resumeWith(Object value) {
            callback.done(value);
        }
    }

    /** Hands a value back to the caller of a loader, whether or not it was told to wait yet. */
    private static final class Completion {
        private final Object caller;
        private Object value;
        private boolean done;
        private boolean waiting;

        Completion(Object caller) {
            this.caller = caller;
        }

        /** The value the loader must return. */
        synchronized Object result() {
            if (done) return value;
            waiting = true;
            return coroutineSuspended();
        }

        void finish(Object result) {
            synchronized (this) {
                if (done) return;
                done = true;
                value = result;
                if (!waiting) return;
            }
            try {
                // Resume on the dispatcher of the caller rather than on a network thread.
                resume(caller instanceof Interceptable
                        ? ((Interceptable) caller).patch_intercepted()
                        : caller, result);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not resume the profile tab", ex);
            }
        }
    }
}
