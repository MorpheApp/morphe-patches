/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;

/**
 * Loads the full posts of a modern feed before the feed is shown, for the filters.
 * <p>
 * A modern feed only has the texts it shows, and the home feed has no flairs. Reddit loads
 * the full posts after a page is shown, which is too late to hide a post: it stays visible
 * until the feed is processed again. This loads them with Reddit's own request for posts by id.
 * The request creates a {@link com.reddit.domain.model.Link} for each post,
 * and the filters read the text and the flair from there.
 */
@SuppressWarnings("unused")
public final class PostDetailsPatch {
    /**
     * Added to Reddit's post data source during patching.
     */
    public interface PostSource {
        /**
         * @return If the request suspended, and the completion is resumed when it finishes.
         */
        boolean patch_fetchPosts(ArrayList<String> ids, PostCompletion completion);
    }

    /**
     * Completion of the coroutine that loads posts.
     * The renamed Kotlin Continuation interface of the app is added during patching.
     */
    public static final class PostCompletion {
        private final CompletableFuture<Void> done;

        private PostCompletion(CompletableFuture<Void> done) {
            this.done = done;
        }

        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        public void resumeWith(@Nullable Object result) {
            done.complete(null);
        }
    }

    /**
     * Longest time the feed waits for the posts. After this the posts are shown.
     */
    private static final long TIMEOUT_MILLISECONDS = 2000;
    private static final int MAX_POSTS_PER_REQUEST = 50;
    /**
     * Number of requested posts to remember. The same as the posts the filters keep.
     */
    private static final int MAX_POSTS = 1000;
    private static final Pattern POST_ID = Pattern.compile("t3_[0-9a-z]+");

    private static final class Request {
        final CompletableFuture<Void> done = new CompletableFuture<>();
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MILLISECONDS);
    }

    private static final Map<String, Request> REQUESTS
            = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "morphe-reddit-posts");
        thread.setDaemon(true);
        return thread;
    });

    @Nullable
    private static volatile PostSource postSource;

    private PostDetailsPatch() {
    }

    /**
     * Injection point. Called when Reddit creates the post data source.
     */
    public static void setPostSource(PostSource source) {
        postSource = source;
    }

    /**
     * Waits until the full posts of the feed elements are loaded, or the time is over.
     * A post is only requested once.
     *
     * @param linkIds Link ids of the feed elements. Can have duplicates.
     */
    static void load(List<String> linkIds) {
        try {
            PostSource source = postSource;
            if (source == null || linkIds.isEmpty()) return;

            // Never block the UI.
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper != null && Looper.myLooper() == mainLooper) return;

            Set<Request> waitFor = new LinkedHashSet<>();
            ArrayList<String> ids = new ArrayList<>();
            Request request = new Request();

            synchronized (REQUESTS) {
                for (String linkId : linkIds) {
                    String id = PostIds.withPrefix(linkId);
                    // Not all feed elements are a post.
                    if (!POST_ID.matcher(id).matches()) continue;

                    Request previous = REQUESTS.get(id);
                    if (previous != null) {
                        waitFor.add(previous);
                    } else {
                        REQUESTS.put(id, request);
                        ids.add(id);
                    }
                }
            }

            if (!ids.isEmpty()) {
                waitFor.add(request);
                EXECUTOR.execute(() -> fetch(source, ids, request));
            }

            for (Request pending : waitFor) {
                try {
                    // A request that already timed out does not delay the feed again.
                    pending.done.get(Math.max(0, pending.deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (TimeoutException ex) {
                    Logger.printDebug(() -> "Timed out loading posts");
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            Logger.printException(() -> "load posts failure", ex);
        }
    }

    private static void fetch(PostSource source, ArrayList<String> ids, Request request) {
        try {
            final int size = ids.size();
            List<CompletableFuture<Void>> batches = new ArrayList<>();
            for (int i = 0; i < size; i += MAX_POSTS_PER_REQUEST) {
                CompletableFuture<Void> batch = new CompletableFuture<>();
                batches.add(batch);

                final boolean suspended = source.patch_fetchPosts(
                        new ArrayList<>(ids.subList(i, Math.min(size, i + MAX_POSTS_PER_REQUEST))),
                        new PostCompletion(batch));
                if (!suspended) {
                    batch.complete(null);
                }
            }
            CompletableFuture.allOf(batches.toArray(new CompletableFuture<?>[0]))
                    .whenComplete((ignored, error) -> request.done.complete(null));
        } catch (Exception ex) {
            Logger.printException(() -> "fetch posts failure", ex);
            // Try again the next time the feed is processed.
            synchronized (REQUESTS) {
                ids.forEach(REQUESTS::remove);
            }
            request.done.complete(null);
        }
    }
}
