/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static kotlin.coroutines.intrinsics.CoroutineSingletons.COROUTINE_SUSPENDED;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;
import com.reddit.domain.model.SearchPost;
import com.reddit.domain.model.search.Query;
import com.reddit.search.domain.model.FilterValues;
import com.reddit.search.domain.model.SearchSortType;
import com.reddit.type.FeedLayout;
import com.reddit.type.ProfileNoContentType;

import java.lang.ref.WeakReference;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import kotlin.Result;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.jvm.internal.ContinuationImpl;

/**
 * Fills the Posts and Comments tabs of a profile whose owner has hidden them.
 * <p>
 * Reddit answers those tabs with a banner saying the posts are hidden, but its search still
 * returns them for the author. When the banner arrives, that search is run and the results
 * are returned as native feed elements, page by page.
 */
@SuppressWarnings("unused")
public final class ShowHiddenProfileActivityPatch {

    /**
     * Data source of the profile Comments tab. Added during patching.
     */
    public interface ProfileFeed {
        /**
         * Calls the original page loader.
         */
        Object patch_loadPage(PageParams params, Object continuation);

        /**
         * Removes the elements that earlier pages of the list already have, and remembers the others.
         */
        Page patch_removeDuplicates(Page page, int feedSize, @Nullable String correlationId);
    }

    /**
     * Data source of the profile Posts tab. Added during patching.
     */
    public interface ProfilePostsFeed extends ProfileFeed {
        @Nullable
        FeedLayout patch_getLayout();
    }

    /**
     * Parameters of a page request. Added during patching.
     */
    public interface PageParams {
        /**
         * @return Null for the first page.
         */
        @Nullable
        String patch_getKey();

        int patch_getFeedSize();
    }

    /**
     * A loaded page. Added during patching.
     */
    public interface Page {
        List<?> patch_getElements();

        /**
         * @return A page with the same sort settings, holding other elements.
         */
        Page patch_copy(List<?> elements, @Nullable String nextKey);
    }

    /**
     * Banner shown in place of the posts or comments. Added during patching.
     */
    public interface NoContentBanner {
        ProfileNoContentType patch_getType();

        String patch_getUsername();
    }

    /**
     * Dependency component that creates the data sources of the profile tabs. Added during patching.
     */
    public interface Dependencies {
        SearchDataSource patch_getSearch();

        FeedElementMapper patch_getMapper();
    }

    /**
     * Reddit's search. Added during patching.
     * <p>
     * A suspend method of the app takes its own state object as the continuation,
     * which is made with the 'State' method next to it.
     */
    public interface SearchDataSource {
        Object patch_createSearchContext(String searchId);

        Object patch_createSearchPostsState(Object continuation);

        Object patch_searchPosts(String query, Object searchContext, FilterValues filters,
                                 @Nullable String cursor, Integer pageSize, Object state);

        Object patch_createSearchCommentsState(Object continuation);

        Object patch_searchComments(String query, Object searchContext, FilterValues filters,
                                    @Nullable String cursor, Object state);
    }

    /**
     * Result of a search that did not fail. Added during patching.
     */
    public interface SearchSuccess {
        Object patch_getSearchData();
    }

    /**
     * Data of a successful search. Added during patching.
     */
    public interface SearchResults {
        List<?> patch_getResults();

        @Nullable
        String patch_getCursor();
    }

    /**
     * A comment found by search. Added during patching.
     */
    public interface SearchComment {
        String patch_getId();

        long patch_getCreatedAtSeconds();

        int patch_getScore();

        boolean patch_isScoreHidden();

        @Nullable
        SearchCommentContent patch_getContent();

        SearchCommentPost patch_getPost();

        /**
         * @return Element of the profile Comments tab.
         */
        Object patch_createFeedElement(String commentId, Instant createdAt, @Nullable Float score,
                                       @Nullable String markdown, String subreddit, String postId,
                                       String postTitle);
    }

    /**
     * Content of a comment found by search. Added during patching.
     */
    public interface SearchCommentContent {
        String patch_getMarkdown();
    }

    /**
     * Post of a comment found by search. Added during patching.
     */
    public interface SearchCommentPost {
        String patch_getPostId();

        String patch_getTitle();

        String patch_getSubreddit();
    }

    /**
     * Turns posts into feed elements. Added during patching.
     */
    public interface FeedElementMapper {
        Object patch_createState(Object continuation);

        Object patch_getFeedElements(List<Link> links, FeedLayout layout, Object state);
    }

    /**
     * Kotlin's ContinuationImpl. Added during patching.
     */
    public interface ResumableContinuation {
        /**
         * Resumes the coroutine using its own dispatcher.
         */
        void patch_resume(@Nullable Object result);
    }

    /**
     * Start of the page keys of search results. The rest of the key is the search cursor.
     */
    private static final String SEARCH_KEY_PREFIX = "morphe:";
    private static final String COMMENT_ID_PREFIX = "t1_";
    private static final int SEARCH_POSTS_PAGE_SIZE = 25;

    private static volatile WeakReference<Dependencies> dependenciesRef = new WeakReference<>(null);

    /**
     * The page with the banner, of each profile tab that is hidden.
     */
    private static final Map<ProfileFeed, Page> hiddenPages = Collections.synchronizedMap(new WeakHashMap<>());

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
    public static void setDependencies(Dependencies dependencies) {
        dependenciesRef = new WeakReference<>(dependencies);
    }

    /**
     * Injection point.
     *
     * @param params Null if Reddit resumes a load that was suspended.
     * @return Null to run the original loader, otherwise the value the loader must return.
     * @throws Throwable The failure of the original loader.
     */
    @Nullable
    public static Object loadPage(ProfileFeed feed, @Nullable PageParams params,
                                  Object continuation) throws Throwable {
        // The original loader is called below with a continuation of this patch.
        if (params == null || continuation instanceof ResultContinuation) {
            return null;
        }
        if (!(continuation instanceof ContinuationImpl caller)) {
            Logger.printInfo(() -> "Unexpected continuation: " + continuation);
            return null;
        }

        String key = params.patch_getKey();
        if (key == null) {
            if (!Settings.SHOW_HIDDEN_PROFILE_ACTIVITY.get()) {
                return null;
            }

            PageLoad load = new PageLoad(feed, params, caller, null);
            load.loadFirstPage();
            return load.getResult();
        }

        // A list that shows search results continues, even if the setting was turned off since then.
        Page hiddenPage = key.startsWith(SEARCH_KEY_PREFIX) ? hiddenPages.get(feed) : null;
        if (hiddenPage == null) {
            return null;
        }

        PageLoad load = new PageLoad(feed, params, caller, hiddenPage);
        load.loadNextPage(key.substring(SEARCH_KEY_PREFIX.length()));
        return load.getResult();
    }

    /**
     * @return The banner of a page if another user hides the posts or comments, or null if the page
     *         has content, there is nothing to show, or the content belongs to the current user.
     */
    @Nullable
    private static NoContentBanner findHiddenBanner(Page page) {
        for (Object element : page.patch_getElements()) {
            if (element instanceof NoContentBanner) {
                NoContentBanner banner = (NoContentBanner) element;
                ProfileNoContentType type = banner.patch_getType();
                if (type == ProfileNoContentType.POST_VISITOR_FILTERED
                        || type == ProfileNoContentType.COMMENT_VISITOR_FILTERED) {
                    return banner;
                }
            }
        }
        return null;
    }

    private static Object createCommentElement(SearchComment comment) {
        String id = comment.patch_getId();
        SearchCommentContent content = comment.patch_getContent();
        SearchCommentPost post = comment.patch_getPost();

        return comment.patch_createFeedElement(
                id.startsWith(COMMENT_ID_PREFIX) ? id : COMMENT_ID_PREFIX + id,
                Instant.ofEpochSecond(comment.patch_getCreatedAtSeconds()),
                comment.patch_isScoreHidden() ? null : (float) comment.patch_getScore(),
                content == null ? null : content.patch_getMarkdown(),
                post.patch_getSubreddit(),
                PostIds.withPrefix(post.patch_getPostId()),
                post.patch_getTitle()
        );
    }

    /**
     * Load of one page of a profile tab.
     * <p>
     * The loader is a suspend method. It either returns the page, or it returns
     * {@code COROUTINE_SUSPENDED} and its continuation is resumed with the page later.
     */
    private static final class PageLoad {
        private final ProfileFeed feed;
        private final PageParams params;
        private final ContinuationImpl caller;

        /**
         * The page with the banner. Null until the first page is loaded.
         */
        @Nullable
        private Page hiddenPage;

        /**
         * What to return if the search fails or finds nothing.
         */
        private Object fallback;

        private Object result;
        private boolean finished;
        private boolean suspended;

        PageLoad(ProfileFeed feed, PageParams params, ContinuationImpl caller, @Nullable Page hiddenPage) {
            this.feed = feed;
            this.params = params;
            this.caller = caller;
            this.hiddenPage = hiddenPage;
        }

        void loadFirstPage() {
            call(continuation -> feed.patch_loadPage(params, continuation), page -> {
                fallback = page;

                // Can also be a failure, which is passed on.
                NoContentBanner banner = page instanceof Page ? findHiddenBanner((Page) page) : null;
                if (banner == null) {
                    finish(page);
                    return;
                }

                hiddenPage = (Page) page;
                hiddenPages.put(feed, hiddenPage);
                search(banner, null);
            });
        }

        void loadNextPage(String cursor) {
            // Ends the list.
            fallback = hiddenPage.patch_copy(Collections.emptyList(), null);
            search(findHiddenBanner(hiddenPage), cursor);
        }

        private void search(NoContentBanner banner, @Nullable String cursor) {
            Dependencies dependencies = dependenciesRef.get();
            if (dependencies == null) {
                Logger.printDebug(() -> "No dependencies to search with");
                finish(fallback);
                return;
            }

            call(continuation -> {
                SearchDataSource search = dependencies.patch_getSearch();
                String query = SearchHiddenProfilesPatch.getAuthorQuery(banner.patch_getUsername());
                Object searchContext = search.patch_createSearchContext(UUID.randomUUID().toString());
                FilterValues filters = new FilterValues(Query.from(query), SearchSortType.NEW, null, false,
                        Collections.emptyList(), Collections.emptyList(), null,
                        Collections.emptyMap(), Collections.emptyList());

                return feed instanceof ProfilePostsFeed
                        ? search.patch_searchPosts(query, searchContext, filters, cursor,
                                SEARCH_POSTS_PAGE_SIZE, search.patch_createSearchPostsState(continuation))
                        : search.patch_searchComments(query, searchContext, filters, cursor,
                                search.patch_createSearchCommentsState(continuation));
            }, searchResult -> {
                Object data = searchResult instanceof SearchSuccess
                        ? ((SearchSuccess) searchResult).patch_getSearchData()
                        : null;
                if (!(data instanceof SearchResults)) {
                    finishWithFallback(searchResult);
                    return;
                }

                List<?> found = ((SearchResults) data).patch_getResults();
                Logger.printDebug(() -> "Search results: " + found.size());
                if (cursor == null && found.isEmpty()) {
                    finish(fallback);
                    return;
                }

                String nextCursor = ((SearchResults) data).patch_getCursor();
                String nextKey = nextCursor == null || nextCursor.isEmpty() || nextCursor.equals(cursor)
                        ? null
                        : SEARCH_KEY_PREFIX + nextCursor;

                if (feed instanceof ProfilePostsFeed) {
                    showPosts((ProfilePostsFeed) feed, dependencies.patch_getMapper(), found, nextKey);
                } else {
                    showComments(found, nextKey);
                }
            });
        }

        private void showPosts(ProfilePostsFeed postsFeed, FeedElementMapper mapper,
                               List<?> found, @Nullable String nextKey) {
            List<Link> links = new ArrayList<>(found.size());
            for (Object post : found) {
                if (post instanceof SearchPost) {
                    links.add(((SearchPost) post).getLink());
                }
            }

            // Null if the user did not choose a layout.
            FeedLayout layout = postsFeed.patch_getLayout() == FeedLayout.CLASSIC
                    ? FeedLayout.CLASSIC
                    : FeedLayout.CARD;

            call(continuation -> mapper.patch_getFeedElements(links, layout, mapper.patch_createState(continuation)),
                    elements -> {
                        if (elements instanceof List) {
                            show((List<?>) elements, nextKey);
                        } else {
                            finishWithFallback(elements);
                        }
                    });
        }

        private void showComments(List<?> found, @Nullable String nextKey) {
            List<Object> elements = new ArrayList<>(found.size());
            for (Object comment : found) {
                if (comment instanceof SearchComment) {
                    elements.add(createCommentElement((SearchComment) comment));
                }
            }

            show(elements, nextKey);
        }

        private void show(List<?> elements, @Nullable String nextKey) {
            Page page = feed.patch_removeDuplicates(
                    hiddenPage.patch_copy(elements, nextKey), params.patch_getFeedSize(), null);

            if (params.patch_getKey() == null && Settings.SHOW_HIDDEN_PROFILE_NOTICE.get()) {
                // Added last, because the original loader already remembered the banner as shown.
                List<Object> withBanner = new ArrayList<>();
                withBanner.add(findHiddenBanner(hiddenPage));
                withBanner.addAll(page.patch_getElements());
                page = page.patch_copy(withBanner, nextKey);
            }

            finish(page);
        }

        private void finishWithFallback(Object unexpectedResult) {
            if (unexpectedResult instanceof Result.Failure) {
                Logger.printException(() -> "Could not show hidden profile activity",
                        ((Result.Failure) unexpectedResult).exception);
            } else {
                // Reddit returns the error of a failed request as an object.
                Logger.printInfo(() -> "Could not show hidden profile activity: " + unexpectedResult);
            }
            finish(fallback);
        }

        /**
         * Calls a suspend method of the app, and handles its result now or when the method resumes.
         */
        private void call(SuspendMethod method, ResultHandler handler) {
            ResultContinuation continuation = new ResultContinuation(this, handler);
            Object returned;
            try {
                returned = method.call(continuation);
            } catch (Exception ex) {
                returned = new Result.Failure(ex);
            }

            if (returned != COROUTINE_SUSPENDED) {
                continuation.resumeWith(returned);
            }
        }

        private void finish(Object result) {
            synchronized (this) {
                if (finished) return;
                finished = true;
                this.result = result;
                if (!suspended) return;
            }

            ((ResumableContinuation) caller).patch_resume(result);
        }

        /**
         * @return The value the loader must return.
         * @throws Throwable The failure of the original loader, if it did not suspend.
         */
        synchronized Object getResult() throws Throwable {
            if (!finished) {
                suspended = true;
                return COROUTINE_SUSPENDED;
            }
            if (result instanceof Result.Failure) {
                throw ((Result.Failure) result).exception;
            }
            return result;
        }
    }

    private interface SuspendMethod {
        Object call(ResultContinuation continuation);
    }

    private interface ResultHandler {
        void onResult(Object result);
    }

    /**
     * Receives the result of a suspend method.
     * The renamed Kotlin Continuation interface of the app is added during patching.
     */
    public static final class ResultContinuation {
        private final PageLoad load;
        private final ResultHandler handler;

        private ResultContinuation(PageLoad load, ResultHandler handler) {
            this.load = load;
            this.handler = handler;
        }

        /**
         * The context of the caller cancels the method if the profile is closed or refreshed.
         */
        public CoroutineContext getContext() {
            return load.caller.getContext();
        }

        public void resumeWith(Object result) {
            if (result instanceof Result.Failure
                    && ((Result.Failure) result).exception instanceof CancellationException) {
                load.finish(result);
                return;
            }

            try {
                handler.onResult(result);
            } catch (Exception ex) {
                Logger.printException(() -> "resumeWith failure", ex);
                load.finish(load.fallback);
            }
        }
    }
}
