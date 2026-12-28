/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.Looper;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;

/**
 * Loads the full posts of a modern feed page before the page is shown.
 * <p>
 * A modern feed only has the texts it shows, and the home feed has no flairs. Reddit loads
 * the full posts after a page is shown, which is too late to hide a post: it stays visible
 * until the feed is processed again. This loads them earlier, with the request Reddit itself uses
 * for the home feed. The request creates a {@link Link} for each post, and the patches that use
 * the full posts hook the creation of a Link.
 * <p>
 * Nothing is loaded before Reddit 2026.24.0.
 */
@SuppressWarnings("unused")
public final class PostDetailsPatch {
    /**
     * Added to Reddit's repository of feed posts during patching.
     */
    public interface FeedLinkRepository {
        /**
         * Reddit creates the link repository the first time it is used.
         */
        LinkRepository patch_getLinkRepository();
    }

    /**
     * Added to Reddit's repository of posts during patching.
     */
    public interface LinkRepository {
        /**
         * @param completion Gets the result if the request suspends.
         * @return The result, or null if the request suspended and the result goes to the completion.
         */
        @Nullable
        Object patch_fetchPosts(List<String> postIds, PostsCompletion completion);
    }

    /**
     * Added to the successful result of a repository call during patching.
     */
    public interface SuccessResult {
    }

    /**
     * Completion of the coroutine that loads posts.
     * The renamed Kotlin Continuation interface of the app is added during patching.
     */
    public static final class PostsCompletion {
        private final Request request;

        private PostsCompletion(Request request) {
            this.request = request;
        }

        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        public void resumeWith(@Nullable Object result) {
            request.finish(result);
        }
    }

    /**
     * Longest time a feed page waits for the full posts. After this the page is shown without them.
     */
    private static final long MAX_WAIT_MILLISECONDS = 2000;

    /**
     * Same as Reddit uses for this request.
     */
    private static final int MAX_POSTS_PER_REQUEST = 35;

    /**
     * Number of requested posts to remember. The same as the posts the filters keep.
     */
    private static final int MAX_POSTS = 1000;

    /**
     * Feed elements that are not a post have other ids.
     */
    private static final Pattern POST_ID = Pattern.compile("t3_[0-9a-z]+");

    private static final class Request {
        final List<String> postIds = new ArrayList<>(MAX_POSTS_PER_REQUEST);
        private final CountDownLatch finished = new CountDownLatch(1);
        private final long deadline = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(MAX_WAIT_MILLISECONDS);
        private volatile boolean failed;

        void start(FeedLinkRepository repository) {
            try {
                Object result = repository.patch_getLinkRepository()
                        .patch_fetchPosts(postIds, new PostsCompletion(this));
                if (result != null) {
                    finish(result);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to request posts", ex);
                finish(null);
            }
        }

        void finish(@Nullable Object result) {
            if (!(result instanceof SuccessResult)) {
                Logger.printDebug(() -> "Could not load posts: " + result);
                failed = true;
            }
            finished.countDown();
        }

        /**
         * Waits until the request finished or the time is over.
         * A request that is already out of time does not delay another feed page.
         */
        void await() throws InterruptedException {
            if (!finished.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                Logger.printDebug(() -> "Timed out loading posts");
            }
        }

        /**
         * A failed request, such as without a network connection, is only tried again after its time
         * is over. Otherwise each patch that processes the same feed page tries it again.
         */
        boolean canRetry() {
            return failed && deadline - System.nanoTime() < 0;
        }
    }

    /**
     * Most recently requested posts, by link id. A post that Reddit does not return is not requested again.
     */
    private static final Map<String, Request> REQUESTS
            = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    @Nullable
    private static volatile FeedLinkRepository feedLinkRepository;

    private PostDetailsPatch() {
    }

    /**
     * Injection point. Called when Reddit creates the repository, before it loads a feed.
     */
    public static void setFeedLinkRepository(@Nullable FeedLinkRepository repository) {
        feedLinkRepository = repository;
    }

    /**
     * Loads the full posts of a feed page, and waits a limited time until they are loaded.
     * Each post is only requested once. Must be called only if a feature that uses the posts is on.
     *
     * @param elements Feed elements of the page.
     * @param getLinkId Link id of a feed element, or null if its post is not needed.
     */
    static void load(List<?> elements, Function<Object, String> getLinkId) {
        try {
            FeedLinkRepository repository = feedLinkRepository;
            if (repository == null) return;

            // Reddit processes feed pages on background threads, which have no looper.
            // Never block the main thread if that changes.
            if (Looper.myLooper() != null) return;

            Set<Request> requests = new LinkedHashSet<>();
            List<Request> newRequests = new ArrayList<>();

            synchronized (REQUESTS) {
                Request newRequest = null;
                for (Object element : elements) {
                    String linkId = getLinkId.apply(element);
                    if (linkId == null) continue;

                    String postId = PostIds.withPrefix(linkId);
                    if (!POST_ID.matcher(postId).matches()) continue;

                    Request request = REQUESTS.get(postId);
                    if (request == null || request.canRetry()) {
                        if (newRequest == null || newRequest.postIds.size() == MAX_POSTS_PER_REQUEST) {
                            newRequest = new Request();
                            newRequests.add(newRequest);
                        }
                        request = newRequest;
                        request.postIds.add(postId);
                        REQUESTS.put(postId, request);
                    }
                    requests.add(request);
                }
            }

            // Not started on this thread, so the time limit also applies if a request blocks.
            for (Request request : newRequests) {
                Utils.runOnBackgroundThread(() -> request.start(repository));
            }

            for (Request request : requests) {
                request.await();
            }
        } catch (InterruptedException ex) {
            Logger.printDebug(() -> "Interrupted while loading posts", ex);
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            Logger.printException(() -> "load failure", ex);
        }
    }
}
