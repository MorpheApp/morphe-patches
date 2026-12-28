/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Comment;
import com.reddit.domain.model.RichTextResponse;
import com.reddit.domain.model.mod.CommentRemovalCategory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.patches.BlockedCommentBrowser.Reply;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.DaemonThreads;

/**
 * Shows the comments of users who blocked you.
 * <p>
 * Reddit sends those comments as deleted. They are looked up again on reddit.com without any login:
 * by their id on the public embed page, or, when the server sent them without an id, among the replies
 * on their parent's page. If the author and the text are still there, the comment was only hidden
 * from this account, and it is filled in.
 * <p>
 * The app loads comments on background threads, sometimes the same post twice at once, and also before a post
 * is opened. A list of comments is changed before the app shows it.
 */
@SuppressWarnings("unused")
public final class ShowBlockedCommentsPatch {

    /**
     * Added to Reddit's comment model during patching.
     */
    public interface HiddenComment {
        /**
         * Sets the text, and removes everything that marks the comment as deleted.
         */
        void patch_setText(String body, String preview, RichTextResponse richText);

        void patch_setAuthor(String author, String flair);
    }

    /**
     * Added to the event of a tap on a link in a comment.
     */
    public interface LinkClick {
        @Nullable
        String patch_getUrl();
    }

    /**
     * Only handled by the app. The reserved .invalid domain cannot be opened by anything else.
     */
    private static final String BUTTON_URL = "https://morphe.invalid/blocked/";
    /**
     * Id of the post, then the id of the comment, or the id of its parent and the creation time of the comment.
     * Any comment can have such a link, so only valid ids are used.
     */
    private static final Pattern BUTTON_PATH =
            Pattern.compile("(t3_[a-z0-9]{1,16})/(t[13]_[a-z0-9]{1,16})(?:/([0-9]{1,12}))?");
    private static final Pattern COMMENT_ID = Pattern.compile("t1_[a-z0-9]{1,16}");
    private static final Pattern POST_ID = Pattern.compile("t3_[a-z0-9]{1,16}");

    private static final String UNAVAILABLE = "[unavailable]";
    private static final String REMOVED = "[removed]";

    /**
     * How many comments and pages are looked up while a post opens. The others get a button.
     */
    private static final int MAX_COMMENT_LOOKUPS = 20;
    private static final int MAX_PAGE_LOOKUPS = 4;
    private static final int COMMENT_LOOKUP_THREADS = 4;
    private static final long COMMENT_LOOKUPS_TIMEOUT_SECONDS = 10;

    private static final int MAX_REMEMBERED_COMMENTS = 500;
    private static final int MAX_REMEMBERED_PAGES = 100;
    /**
     * How long a comment that was found is shown without looking it up again.
     */
    private static final long FOUND_MILLISECONDS = 60 * 60 * 1000;
    /**
     * A comment that was not found, or could not be loaded, is looked up again after this time.
     */
    private static final long RETRY_MILLISECONDS = 5 * 60 * 1000;

    /**
     * Logged-out view of one comment. Null if the comment is gone there too.
     */
    private record Found(@Nullable BlockedCommentEmbed comment, long time) {
        boolean isExpired() {
            return isOlderThan(time, comment == null ? RETRY_MILLISECONDS : FOUND_MILLISECONDS);
        }
    }

    /**
     * Logged-out replies to one parent. Null if the page could not be read.
     */
    private record Page(@Nullable List<Reply> replies, long time) {
        boolean isRecent() {
            return !isOlderThan(time, RETRY_MILLISECONDS);
        }
    }

    /**
     * The replies to one parent, as the app loaded them.
     *
     * @param created Creation times of the replies the server sent without an id.
     * @param visible Ids of the comments the server sent with an id.
     */
    private record HiddenReplies(List<Long> created, Set<String> visible) {
    }

    /**
     * By the id of the comment.
     */
    private static final Map<String, Found> FOUND =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_REMEMBERED_COMMENTS, true));
    /**
     * By the id of the parent.
     */
    private static final Map<String, Page> PAGES =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_REMEMBERED_PAGES, true));
    /**
     * The last loaded replies by the id of the parent, used when a button is tapped.
     */
    private static final Map<String, HiddenReplies> HIDDEN_REPLIES =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_REMEMBERED_PAGES, true));
    /**
     * Ids Reddit made up for comments the server sent without one. They cannot be looked up.
     */
    private static final Map<String, Boolean> PLACEHOLDERS =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(MAX_REMEMBERED_COMMENTS));

    private static final ExecutorService COMMENT_LOOKUPS = Executors.newFixedThreadPool(
            COMMENT_LOOKUP_THREADS, DaemonThreads.factory("morphe-blocked-comments"));

    /**
     * Only one hidden browser is open at a time. Fair, so an opened post does not wait for all others.
     */
    private static final ReentrantLock BROWSER_LOCK = new ReentrantLock(true);

    /**
     * If a comment is loading after its button was tapped.
     */
    private static final AtomicBoolean LOADING = new AtomicBoolean();

    private static volatile long lookupsPausedTime;

    private ShowBlockedCommentsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Called with each comment Reddit creates for one the server sent without an id.
     */
    public static void addPlaceholder(Object comment) {
        try {
            if (!Settings.SHOW_BLOCKED_COMMENTS.get()) return;

            if (comment instanceof Comment placeholder) {
                PLACEHOLDERS.put(placeholder.getKindWithId(), true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addPlaceholder failure", ex);
        }
    }

    /**
     * Injection point. Called with a loaded list of comments, before it is shown.
     */
    public static void showBlockedComments(List<?> comments) {
        try {
            if (!Settings.SHOW_BLOCKED_COMMENTS.get()) return;

            List<Comment> withId = new ArrayList<>();
            // By the id of the parent.
            Map<String, List<Comment>> withoutId = new LinkedHashMap<>();
            Set<String> visible = new HashSet<>();

            for (Object item : comments) {
                if (!(item instanceof Comment comment)) continue;

                String id = comment.getKindWithId();
                final boolean isPlaceholder = PLACEHOLDERS.containsKey(id);
                if (!isPlaceholder) visible.add(id);

                if (isRemoved(comment) || !POST_ID.matcher(comment.getLinkKindWithId()).matches()) continue;

                if (isPlaceholder) {
                    String parent = getParent(comment);
                    // A hidden parent has no page to look on.
                    if (!PLACEHOLDERS.containsKey(parent) && (COMMENT_ID.matcher(parent).matches()
                            || POST_ID.matcher(parent).matches())) {
                        withoutId.computeIfAbsent(parent, key -> new ArrayList<>()).add(comment);
                    }
                } else if (COMMENT_ID.matcher(id).matches() && isHidden(comment)) {
                    withId.add(comment);
                }
            }

            if (!withId.isEmpty()) showComments(withId);
            if (!withoutId.isEmpty()) showReplies(withoutId, visible);
        } catch (InterruptedException ex) {
            Logger.printInfo(() -> "showBlockedComments interrupted", ex);
            Thread.currentThread().interrupt(); // Restore interrupt status flag.
        } catch (Exception ex) {
            Logger.printException(() -> "showBlockedComments failure", ex);
        }
    }

    /**
     * Injection point. Called before Reddit handles a tap on a link in a comment.
     *
     * @return If the link was a button of this patch.
     */
    public static boolean onCommentLinkClick(Object event) {
        try {
            if (!Settings.SHOW_BLOCKED_COMMENTS.get()) return false;
            if (!(event instanceof LinkClick click)) return false;

            String url = click.patch_getUrl();
            if (url == null || !url.startsWith(BUTTON_URL)) return false;

            Matcher path = BUTTON_PATH.matcher(url.substring(BUTTON_URL.length()));
            if (path.matches()) {
                String created = path.group(3);
                loadTapped(path.group(1), path.group(2), created == null ? null : Long.valueOf(created));
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onCommentLinkClick failure", ex);
            return false;
        }
    }

    /**
     * Lookups that nobody asked for with a tap stop for a while, such as when Reddit has too many requests.
     */
    static void pauseLookups(String reason) {
        Logger.printInfo(() -> "Pausing the lookups of hidden comments: " + reason);
        lookupsPausedTime = System.currentTimeMillis();
    }

    /**
     * @return If comments can be looked up while their post opens.
     */
    private static boolean canLookUp() {
        return !Settings.SHOW_BLOCKED_COMMENTS_ON_TAP.get()
                && !Utils.isCurrentlyOnMainThread()
                && isOlderThan(lookupsPausedTime, RETRY_MILLISECONDS)
                && Utils.isNetworkConnected();
    }

    private static boolean isOlderThan(long time, long milliseconds) {
        return System.currentTimeMillis() - time > milliseconds;
    }

    /**
     * @return If the app shows that moderators or Reddit removed the comment. It is not a hidden comment.
     */
    private static boolean isRemoved(Comment comment) {
        CommentRemovalCategory category = comment.getRemovedByCategory();
        return comment.isRemoved()
                || category == CommentRemovalCategory.MODERATOR
                || category == CommentRemovalCategory.REDDIT
                || REMOVED.equals(comment.getBody());
    }

    /**
     * Comments of deleted accounts have no author, but still have their text.
     *
     * @return If a comment with an id can be a hidden comment.
     */
    private static boolean isHidden(Comment comment) {
        return UNAVAILABLE.equals(comment.getAuthor()) || isGone(comment.getBody());
    }

    private static boolean isGone(@Nullable String text) {
        if (text == null) return true;
        return switch (text) {
            case "", "[deleted]", UNAVAILABLE, REMOVED, "u/[deleted]" -> true;
            default -> false;
        };
    }

    private static String getParent(Comment comment) {
        String parent = comment.getParentKindWithId();
        return parent == null || parent.isEmpty() ? comment.getLinkKindWithId() : parent;
    }

    /**
     * Fills in comments that have an id. Comments that were not looked up get a button.
     */
    private static void showComments(List<Comment> comments) throws InterruptedException, JSONException {
        if (canLookUp()) {
            // Id of the comment, and of its post.
            Map<String, String> missing = new LinkedHashMap<>();
            for (Comment comment : comments) {
                String id = comment.getKindWithId();
                if (missing.size() < MAX_COMMENT_LOOKUPS && getFound(id) == null) {
                    missing.put(id, comment.getLinkKindWithId());
                }
            }
            lookUpComments(missing);
        }

        for (Comment comment : comments) {
            String id = comment.getKindWithId();
            Found found = getFound(id);
            if (found == null) {
                addButton(comment, id);
            } else if (found.comment() != null) {
                Logger.printDebug(() -> "Showing comment: " + id);
                fill(comment, found.comment().author(), found.comment().body());
            }
        }
    }

    /**
     * Fills in comments that have no id, by matching each with a logged-out reply to the same parent.
     * Comments whose parent was not looked up get a button.
     *
     * @param comments The comments, by the id of their parent.
     * @param visible  Ids of the comments the server sent with an id.
     */
    private static void showReplies(Map<String, List<Comment>> comments, Set<String> visible)
            throws InterruptedException, JSONException {
        // The same post can load on another thread, with other comments.
        Map<String, HiddenReplies> hiddenReplies = new HashMap<>();
        // Id of the parent, and of its post.
        Map<String, String> missing = new LinkedHashMap<>();
        for (Map.Entry<String, List<Comment>> entry : comments.entrySet()) {
            String parent = entry.getKey();
            List<Long> created = new ArrayList<>();
            for (Comment comment : entry.getValue()) {
                created.add(comment.getCreatedUtc());
            }
            HiddenReplies hidden = new HiddenReplies(created, visible);
            hiddenReplies.put(parent, hidden);
            HIDDEN_REPLIES.put(parent, hidden);

            Page page = PAGES.get(parent);
            if (missing.size() < MAX_PAGE_LOOKUPS && (page == null || !page.isRecent())
                    && getMatches(page, hidden).size() < created.size()) {
                missing.put(parent, entry.getValue().get(0).getLinkKindWithId());
            }
        }

        if (!missing.isEmpty() && canLookUp()) {
            loadPages(missing, false);
        }

        for (Map.Entry<String, List<Comment>> entry : comments.entrySet()) {
            String parent = entry.getKey();
            Page page = PAGES.get(parent);
            Map<Long, Reply> matches = getMatches(page, hiddenReplies.get(parent));
            // Then the comments that are not on the page were deleted, and stay as they are.
            final boolean isPageRead = page != null && page.replies() != null && page.isRecent();

            for (Comment comment : entry.getValue()) {
                final long created = comment.getCreatedUtc();
                Reply reply = matches.get(created);
                if (reply != null) {
                    Logger.printDebug(() -> "Showing reply: " + reply.id());
                    fill(comment, reply.author(), reply.body());
                } else if (!isPageRead) {
                    addButton(comment, parent + "/" + created);
                }
            }
        }
    }

    /**
     * @return Null if the comment was not looked up, or too long ago.
     */
    @Nullable
    private static Found getFound(String id) {
        Found found = FOUND.get(id);
        return found == null || found.isExpired() ? null : found;
    }

    /**
     * @return The replies that are known for the hidden replies to a parent, by their creation time.
     */
    private static Map<Long, Reply> getMatches(@Nullable Page page, HiddenReplies hidden) {
        if (page == null || page.replies() == null || isOlderThan(page.time(), FOUND_MILLISECONDS)) {
            return Collections.emptyMap();
        }
        return match(hidden.created(), page.replies(), hidden.visible());
    }

    /**
     * Matches hidden replies with the logged-out replies to the same parent by their creation time in seconds,
     * as nothing else is known about them. The times can differ by a second.
     * If more than one can be meant, none is used, so a comment is never shown as another one.
     *
     * @param created Creation times of the hidden replies.
     * @param replies The logged-out replies.
     * @param visible Ids of the comments that are not hidden.
     * @return The replies that were found, by the creation time of the hidden reply.
     */
    static Map<Long, Reply> match(List<Long> created, List<Reply> replies, Set<String> visible) {
        List<Reply> candidates = new ArrayList<>();
        for (Reply reply : replies) {
            if (!visible.contains(reply.id()) && !isGone(reply.author()) && !isGone(reply.body())) {
                candidates.add(reply);
            }
        }

        Map<Long, Reply> matches = new HashMap<>();
        for (int difference = 0; difference <= 1; difference++) {
            for (Long time : created) {
                if (matches.containsKey(time) || Collections.frequency(created, time) > 1) continue;

                Reply match = null;
                int count = 0;
                for (Reply reply : candidates) {
                    if (Math.abs(reply.created() - time) <= difference) {
                        match = reply;
                        count++;
                    }
                }
                if (count == 1) {
                    matches.put(time, match);
                    candidates.remove(match);
                }
            }
        }
        return matches;
    }

    /**
     * @param comments Id of each comment, and of its post.
     */
    private static void lookUpComments(Map<String, String> comments) throws InterruptedException {
        List<Callable<Void>> lookups = new ArrayList<>();
        comments.forEach((id, post) -> lookups.add(() -> {
            try {
                lookUpComment(post, id);
            } catch (Exception ex) {
                RequestErrors.log("Hidden comment " + id, ex);
            }
            return null;
        }));

        for (Future<Void> lookup : COMMENT_LOOKUPS.invokeAll(
                lookups, COMMENT_LOOKUPS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            if (lookup.isCancelled()) {
                Logger.printInfo(() -> "Not all hidden comments were looked up in time");
                return;
            }
        }
    }

    /**
     * @return Null if the comment is gone when logged out too.
     */
    @Nullable
    private static BlockedCommentEmbed lookUpComment(String post, String id) throws Exception {
        BlockedCommentEmbed comment = BlockedCommentEmbed.load(post, id);
        if (comment != null && isGone(comment.body())) comment = null;

        FOUND.put(id, new Found(comment, System.currentTimeMillis()));
        return comment;
    }

    /**
     * @param created Creation time of the reply.
     * @return Null if no reply matches.
     */
    @Nullable
    private static BlockedCommentEmbed lookUpReply(String post, String parent, long created) throws Exception {
        loadPages(Collections.singletonMap(parent, post), true);

        Page page = PAGES.get(parent);
        if (page == null || page.replies() == null) {
            throw new IOException("Could not read the page of " + parent);
        }

        HiddenReplies hidden = HIDDEN_REPLIES.get(parent);
        if (hidden == null || !hidden.created().contains(created)) {
            // The app shows comments it saved before.
            hidden = new HiddenReplies(Collections.singletonList(created), Collections.emptySet());
        }
        Reply reply = match(hidden.created(), page.replies(), hidden.visible()).get(created);
        return reply == null ? null : new BlockedCommentEmbed(reply.author(), reply.body());
    }

    /**
     * Loads the pages that were not loaded recently.
     *
     * @param parents     Id of each parent, and of its post.
     * @param retryFailed If pages that could not be read recently are loaded again.
     */
    private static void loadPages(Map<String, String> parents, boolean retryFailed) throws InterruptedException {
        if (!BROWSER_LOCK.tryLock(BlockedCommentBrowser.TOTAL_MILLISECONDS, TimeUnit.MILLISECONDS)) {
            Logger.printInfo(() -> "Hidden browser is still busy with other comments");
            return;
        }
        try {
            // Another thread may have loaded the same pages while this thread waited.
            Map<String, String> missing = new LinkedHashMap<>();
            parents.forEach((parent, post) -> {
                Page page = PAGES.get(parent);
                if (page == null || !page.isRecent() || (retryFailed && page.replies() == null)) {
                    missing.put(parent, post);
                }
            });
            if (missing.isEmpty()) return;

            Map<String, List<Reply>> loaded = BlockedCommentBrowser.load(missing);
            if (loaded.isEmpty()) {
                // Such as a captcha. Do not let every post wait for it.
                pauseLookups("No page could be read");
            }
            for (String parent : missing.keySet()) {
                PAGES.put(parent, new Page(loaded.get(parent), System.currentTimeMillis()));
            }
        } finally {
            BROWSER_LOCK.unlock();
        }
    }

    /**
     * Loads one comment after its button is tapped, and shows it in a dialog.
     *
     * @param id      Id of the comment, or of its parent if the comment has no id.
     * @param created Creation time of the comment, or null if the comment has an id.
     */
    private static void loadTapped(String post, String id, @Nullable Long created) {
        if (!LOADING.compareAndSet(false, true)) return;

        Utils.showToastShort(str("morphe_show_blocked_comments_loading"));

        Utils.runOnBackgroundThread(() -> {
            try {
                BlockedCommentEmbed comment = created == null
                        ? lookUpComment(post, id)
                        : lookUpReply(post, id, created);
                if (comment == null) {
                    showDialog(str("morphe_show_blocked_comments_dialog_title"),
                            str("morphe_show_blocked_comments_not_found"));
                } else {
                    showDialog("u/" + comment.author(),
                            comment.body() + "\n\n" + str("morphe_show_blocked_comments_refresh"));
                }
            } catch (Exception ex) {
                RequestErrors.log("Hidden comment", ex);
                showDialog(str("morphe_show_blocked_comments_dialog_title"),
                        str("morphe_show_blocked_comments_failed"));
            } finally {
                LOADING.set(false);
            }
        });
    }

    private static void showDialog(String title, String message) {
        Utils.runOnMainThread(() -> {
            Activity activity = Utils.getActivity();
            if (activity == null || activity.isFinishing()) return;

            new CustomDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message)
                    .setMessageSelectable()
                    .setOkButton()
                    .show();
        });
    }

    private static void fill(Comment comment, String author, String body) throws JSONException {
        JSONArray paragraphs = new JSONArray();
        for (String line : body.split("\n")) {
            if (!line.trim().isEmpty()) {
                paragraphs.put(createParagraph(new JSONObject().put("e", "text").put("t", line)));
            }
        }
        setText(comment, body, body, paragraphs);

        // The label is shown next to the name. It repeats the name,
        // because some comment headers still say "Deleted".
        ((HiddenComment) (Object) comment).patch_setAuthor(
                author, str("morphe_show_blocked_comments_label", author));
    }

    /**
     * @param path What to load, as the last part of {@link #BUTTON_PATH}.
     */
    private static void addButton(Comment comment, String path) throws JSONException {
        String url = BUTTON_URL + comment.getLinkKindWithId() + "/" + path;
        String text = str("morphe_show_blocked_comments_button");
        JSONObject link = new JSONObject().put("e", "link").put("t", text).put("u", url);
        setText(comment, "[" + text + "](" + url + ")", text,
                new JSONArray().put(createParagraph(link)));
    }

    private static JSONObject createParagraph(JSONObject content) throws JSONException {
        return new JSONObject().put("e", "par").put("c", new JSONArray().put(content));
    }

    private static void setText(Comment comment, String body, String preview,
                                JSONArray paragraphs) throws JSONException {
        String richText = new JSONObject().put("document", paragraphs).toString();
        ((HiddenComment) (Object) comment).patch_setText(body, preview, new RichTextResponse(richText));
        comment.patch_setCollapsed(false);
    }
}
