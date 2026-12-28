/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Comment;
import com.reddit.domain.model.RichTextResponse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Shows the comments of users who blocked you.
 * <p>
 * Reddit sends those comments as deleted. They are looked up again on reddit.com without any login:
 * by their id on the public embed page, or, when the server sent them without an id, among the replies
 * on their parent's page. If the author and the text are still there, the comment was only hidden
 * from this account, and it is filled in.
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
    private static final int MAX_LOOKUPS = 20;
    private static final int MAX_REMEMBERED = 500;
    private static final int MAX_PAGES = 100;
    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 5000;
    private static final long LOOKUP_TIMEOUT_SECONDS = 10;
    private static final long MAIN_THREAD_LOOKUP_TIMEOUT_SECONDS = 4;
    /**
     * A comment that was not found is looked up again after this time.
     */
    private static final long RETRY_MILLISECONDS = 5 * 60 * 1000;

    /**
     * Logged-out view of one comment. The author is null if it is gone there too.
     */
    private record Found(@Nullable String author, @Nullable String body, long time) {
    }

    /**
     * Logged-out replies to one parent.
     */
    private record Page(List<BlockedCommentBrowser.Reply> replies, long time) {
    }

    private static final Map<String, Found> FOUND = Utils.createSizeRestrictedMap(MAX_REMEMBERED, true);
    private static final Map<String, Page> PAGES = Utils.createSizeRestrictedMap(MAX_PAGES, true);
    /**
     * Ids Reddit made up for comments the server sent without one. They cannot be looked up.
     */
    private static final Map<String, Boolean> PLACEHOLDERS = Utils.createSizeRestrictedMap(MAX_REMEMBERED);

    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task, "morphe-blocked-comments");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile boolean loading;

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

            // Deleted-looking comments by their id.
            Map<String, List<Comment>> named = new LinkedHashMap<>();
            Map<String, String> posts = new LinkedHashMap<>();
            List<Comment> unnamed = new ArrayList<>();
            Set<String> visible = new HashSet<>();

            for (Object item : comments) {
                if (!(item instanceof Comment comment)) continue;

                String id = comment.getKindWithId();
                if (PLACEHOLDERS.containsKey(id)) {
                    unnamed.add(comment);
                    continue;
                }
                visible.add(id);

                String post = comment.getLinkKindWithId();
                if (id.startsWith("t1_") && post.startsWith("t3_")
                        && (isGone(comment.getAuthor()) || isGone(comment.getBody()))) {
                    posts.put(id, post.substring(3));
                    named.computeIfAbsent(id, key -> new ArrayList<>()).add(comment);
                }
            }

            if (!named.isEmpty()) {
                Map<String, Found> found = lookup(posts);
                named.forEach((id, hidden) -> {
                    Found result = found.get(id);
                    if (result == null || result.author() == null) return;

                    Logger.printDebug(() -> "Showing comment: " + id);
                    for (Comment comment : hidden) {
                        fill(comment, result.author(), result.body());
                    }
                });
            }

            if (!unnamed.isEmpty()) {
                showReplies(unnamed, visible);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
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
            if (!(event instanceof LinkClick click)) return false;

            String url = click.patch_getUrl();
            if (url == null || !url.startsWith(BUTTON_URL)) return false;

            // Post id, parent id and creation time of the comment.
            String[] parts = url.substring(BUTTON_URL.length()).split("/");
            if (parts.length == 3) {
                load(parts[0], parts[1], Long.parseLong(parts[2]));
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onCommentLinkClick failure", ex);
            return false;
        }
    }

    /**
     * Fills in comments that have no id, by matching each with a logged-out reply to the same parent
     * posted at the same second. When loading on tap, comments that are not yet known get a button.
     */
    private static void showReplies(List<Comment> comments, Set<String> visible)
            throws InterruptedException, JSONException {
        final boolean onTap = Settings.SHOW_BLOCKED_COMMENTS_ON_TAP.get();
        final long now = System.currentTimeMillis();
        // Parent id to post id of the pages to load.
        Map<String, String> parents = new LinkedHashMap<>();
        Map<String, List<BlockedCommentBrowser.Reply>> replies = new LinkedHashMap<>();
        List<Comment> matchable = new ArrayList<>();

        for (Comment comment : comments) {
            String post = comment.getLinkKindWithId();
            if (!post.startsWith("t3_")) continue;

            String parent = getParent(comment);
            // A hidden parent has no page to look on.
            if (!(parent.startsWith("t1_") || parent.startsWith("t3_"))
                    || PLACEHOLDERS.containsKey(parent)) continue;

            matchable.add(comment);
            Page page = PAGES.get(parent);
            if (page != null && (onTap || now - page.time() <= RETRY_MILLISECONDS)) {
                replies.put(parent, page.replies());
            } else {
                parents.put(parent, post);
            }
        }

        if (!onTap && !parents.isEmpty()) {
            BlockedCommentBrowser.replies(parents, new LinkedHashMap<>()).forEach((parent, loaded) -> {
                PAGES.put(parent, new Page(loaded, System.currentTimeMillis()));
                replies.put(parent, loaded);
            });
        }

        Set<String> used = new HashSet<>(visible);
        for (Comment comment : matchable) {
            String parent = getParent(comment);
            final long created = comment.getCreatedUtc();
            List<BlockedCommentBrowser.Reply> candidates = replies.get(parent);
            if (candidates == null) {
                if (onTap) addButton(comment, parent, created);
                continue;
            }

            BlockedCommentBrowser.Reply reply = find(candidates, created, used);
            if (reply != null) {
                Logger.printDebug(() -> "Showing reply: " + reply.id());
                used.add(reply.id());
                fill(comment, reply.author(), reply.body());
            }
        }
    }

    private static String getParent(Comment comment) {
        String parent = comment.getParentKindWithId();
        return parent == null || parent.isEmpty() ? comment.getLinkKindWithId() : parent;
    }

    @Nullable
    private static BlockedCommentBrowser.Reply find(List<BlockedCommentBrowser.Reply> replies,
                                                    long created, Set<String> used) {
        for (BlockedCommentBrowser.Reply reply : replies) {
            if (!used.contains(reply.id()) && !isGone(reply.author()) && !isGone(reply.body())
                    && Math.abs(reply.created() - created) <= 1) {
                return reply;
            }
        }
        return null;
    }

    private static boolean isGone(@Nullable String text) {
        if (text == null) return true;
        return switch (text) {
            case "", "[deleted]", "[unavailable]", "[removed]", "u/[deleted]" -> true;
            default -> false;
        };
    }

    private static void fill(Comment comment, String author, String body) {
        try {
            JSONArray paragraphs = new JSONArray();
            for (String line : body.split("\n")) {
                if (!line.trim().isEmpty()) {
                    paragraphs.put(paragraph(new JSONObject().put("e", "text").put("t", line)));
                }
            }
            setText(comment, body, body, paragraphs);

            // The label is shown next to the name. It repeats the name,
            // because some comment headers still say "Deleted".
            ((HiddenComment) (Object) comment).patch_setAuthor(
                    author, str("morphe_show_blocked_comments_label", author));
        } catch (JSONException ex) {
            Logger.printException(() -> "fill failure", ex);
        }
    }

    private static void addButton(Comment comment, String parent, long created) throws JSONException {
        String url = BUTTON_URL + comment.getLinkKindWithId() + "/" + parent + "/" + created;
        String text = str("morphe_show_blocked_comments_button");
        JSONObject link = new JSONObject().put("e", "link").put("t", text).put("u", url);
        setText(comment, "[" + text + "](" + url + ")", text,
                new JSONArray().put(paragraph(link)));
    }

    private static JSONObject paragraph(JSONObject content) throws JSONException {
        return new JSONObject().put("e", "par").put("c", new JSONArray().put(content));
    }

    private static void setText(Comment comment, String body, String preview,
                                JSONArray paragraphs) throws JSONException {
        String richText = new JSONObject().put("document", paragraphs).toString();
        ((HiddenComment) (Object) comment).patch_setText(body, preview, new RichTextResponse(richText));
        comment.patch_setCollapsed(false);
    }

    /**
     * @param posts Comment id to post id.
     */
    private static Map<String, Found> lookup(Map<String, String> posts) throws InterruptedException {
        Map<String, Found> result = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        final long now = System.currentTimeMillis();
        for (String id : posts.keySet()) {
            Found found = FOUND.get(id);
            if (found != null && (found.author() != null || now - found.time() <= RETRY_MILLISECONDS)) {
                result.put(id, found);
            } else if (missing.size() < MAX_LOOKUPS) {
                missing.add(id);
            }
        }
        if (missing.isEmpty()) return result;

        // The list can be created on any thread, so the requests run on their own.
        List<Callable<Found>> requests = new ArrayList<>();
        for (String id : missing) {
            requests.add(() -> fetch(posts.get(id), id.substring(3)));
        }
        List<Future<Found>> answers = NETWORK.invokeAll(requests, Utils.isCurrentlyOnMainThread()
                ? MAIN_THREAD_LOOKUP_TIMEOUT_SECONDS
                : LOOKUP_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        for (int i = 0; i < answers.size(); i++) {
            Future<Found> answer = answers.get(i);
            String id = missing.get(i);
            if (answer.isCancelled()) {
                Logger.printInfo(() -> "Timed out looking up: " + id);
                continue;
            }
            try {
                Found found = answer.get();
                FOUND.put(id, found);
                result.put(id, found);
            } catch (ExecutionException ex) {
                Logger.printInfo(() -> "Could not look up: " + id, ex);
            }
        }
        return result;
    }

    private static Found fetch(String post, String comment) throws Exception {
        URL url = new URL(BlockedCommentEmbed.address(post, comment));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", userAgent());

        BlockedCommentEmbed page = BlockedCommentEmbed.parse(read(connection), comment);
        final boolean visible = page != null && !isGone(page.author()) && !isGone(page.body());
        return new Found(visible ? page.author() : null, visible ? page.body() : null,
                System.currentTimeMillis());
    }

    private static String userAgent() throws Exception {
        Context context = Utils.getContext();
        PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        return "Reddit/Version " + info.versionName + "/Build " + info.getLongVersionCode()
                + "/Android " + Build.VERSION.RELEASE;
    }

    private static String read(HttpURLConnection connection) throws Exception {
        try {
            final int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + status);
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) >= 0; ) {
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Loads one comment after its button is tapped, and shows it in a dialog.
     */
    private static void load(String post, String parent, long created) {
        if (loading) return;
        loading = true;
        Utils.showToastShort(str("morphe_show_blocked_comments_loading"));

        NETWORK.execute(() -> {
            String title = str("morphe_show_blocked_comments_dialog_title");
            String message;
            try {
                Map<String, String> notes = new LinkedHashMap<>();
                Map<String, String> parents = new LinkedHashMap<>();
                parents.put(parent, post);
                List<BlockedCommentBrowser.Reply> replies =
                        BlockedCommentBrowser.replies(parents, notes).get(parent);

                if (replies == null) {
                    message = str("morphe_show_blocked_comments_failed", String.valueOf(notes.get(parent)));
                } else {
                    PAGES.put(parent, new Page(replies, System.currentTimeMillis()));
                    BlockedCommentBrowser.Reply reply = find(replies, created, new HashSet<>());
                    if (reply == null) {
                        message = str("morphe_show_blocked_comments_not_found");
                    } else {
                        title = "u/" + reply.author();
                        message = reply.body() + "\n\n" + str("morphe_show_blocked_comments_refresh");
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "load failure", ex);
                message = str("morphe_show_blocked_comments_failed", String.valueOf(ex.getMessage()));
            }

            loading = false;
            showDialog(title, message);
        });
    }

    private static void showDialog(String title, String message) {
        Utils.runOnMainThread(() -> {
            try {
                Activity activity = Utils.getActivity();
                if (activity == null || activity.isFinishing()) return;

                new AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            } catch (Exception ex) {
                Logger.printException(() -> "showDialog failure", ex);
            }
        });
    }
}
