/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Reads the replies to a comment (or post) from reddit.com in an invisible browser that has no login. A reply
 * the server sends to this account without an id can only be found through its parent, and only a real
 * browser gets past the check in front of those pages.
 */
final class BlockedCommentBrowser {
    private static final int PAGE_LIMIT = 4;
    private static final long TOTAL_MILLIS = 20000, PAGE_MILLIS = 12000, SETTLE_MILLIS = 6000, POLL_MILLIS = 400;

    /** Called with the parent's id, the page path and whether to stop waiting for late content. */
    private static final String SCRIPT = """
        (function (parent, path, settle) {
            if (document.title.indexOf('Prove your humanity') >= 0) return JSON.stringify({ captcha: true });
            if (location.pathname.indexOf(path) < 0) return null;
            var post = parent.indexOf('t3_') === 0;
            // The page being left may still be the one answering.
            if (post && location.pathname.indexOf('/comment/') >= 0) return null;
            var old = window.morpheRead;
            if (old) return old.parent === parent && old.done ? JSON.stringify(old) : null;
            var links = Array.from(document.querySelectorAll('[src*="more-comments"]'))
                .map(function (e) { return e.getAttribute('src'); })
                .filter(function (s) { return !post && s.indexOf('commentId=' + parent) >= 0; });
            var replyTo = function (e) {
                return post ? e.getAttribute('depth') === '0' : e.getAttribute('parentid') === parent;
            };
            var present = Array.from(document.querySelectorAll('shreddit-comment[thingid]'));
            var ready = post ? present.length > 0 && document.readyState === 'complete'
                : links.length > 0 || present.some(replyTo);
            if (!ready && !settle) return null;
            var app = document.querySelector('shreddit-app');
            var state = window.morpheRead = {
                parent: parent, done: false, replies: [], loaded: present.length,
                loggedIn: !!app && app.getAttribute('user-logged-in') === 'true'
            };
            var seen = {};
            var collect = function (root) {
                root.querySelectorAll('shreddit-comment[thingid]').forEach(function (e) {
                    var id = e.getAttribute('thingid');
                    if (seen[id] || !replyTo(e)) return;
                    var body = e.querySelector('[id="' + id + '-post-rtjson-content"], [id="' + id + '-comment-rtjson-content"]');
                    if (!body) return;
                    seen[id] = true;
                    var lines = Array.from(body.querySelectorAll('p, li, pre, h1, h2, h3, h4, h5, h6'))
                        .map(function (l) { return l.textContent.trim(); }).filter(Boolean);
                    state.replies.push({
                        id: id,
                        author: e.getAttribute('author'),
                        created: Math.floor(Date.parse(e.getAttribute('created')) / 1000),
                        body: lines.length ? lines.join(String.fromCharCode(10)) : body.textContent.trim()
                    });
                });
            };
            collect(document);
            var token = (document.cookie.match(/csrf_token=([^;]+)/) || [])[1] || '';
            Promise.all(links.map(function (link) {
                return fetch(link, {
                    method: 'POST',
                    body: new URLSearchParams({ csrf_token: token }),
                    headers: { accept: 'text/vnd.reddit.partial+html, text/html' }
                }).then(function (r) {
                    if (!r.ok) throw new Error('HTTP ' + r.status);
                    return r.text();
                }).then(function (text) {
                    collect(new DOMParser().parseFromString(text, 'text/html'));
                });
            })).catch(function (e) { state.error = String(e.message || e); })
                .then(function () { state.done = true; });
            return null;
        })""";

    record Reply(String id, String author, String body, long created) {
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CountDownLatch finished = new CountDownLatch(1);
    private final Map<String, List<Reply>> results = new LinkedHashMap<>();
    private final Map<String, String> notes;
    private final List<Map.Entry<String, String>> pages;
    private final long deadline = SystemClock.uptimeMillis() + TOTAL_MILLIS;
    private WebView view;
    private int page;
    private long pageStarted;
    private boolean closed;

    private BlockedCommentBrowser(Map<String, String> parents, Map<String, String> notes) {
        this.notes = notes;
        pages = new ArrayList<>(parents.entrySet());
        if (pages.size() > PAGE_LIMIT) pages.subList(PAGE_LIMIT, pages.size()).clear();
    }

    /**
     * Blocks the calling thread, which must not be the main one. {@code parents} maps a parent's t1_/t3_ id to
     * its post's t3_ id. Parents whose page could not be read are missing from the result; {@code notes} says
     * what happened to each.
     */
    static Map<String, List<Reply>> replies(Map<String, String> parents,
                                            Map<String, String> notes) throws InterruptedException {
        if (Utils.isCurrentlyOnMainThread()) {
            Logger.printInfo(() -> "Comments were created on the main thread");
            return new LinkedHashMap<>();
        }
        BlockedCommentBrowser browser = new BlockedCommentBrowser(parents, Collections.synchronizedMap(notes));
        for (String parent : parents.keySet()) notes.put(parent, "not reached");
        browser.main.post(() -> browser.open(Utils.getContext()));
        try {
            browser.finished.await(TOTAL_MILLIS + 1000, TimeUnit.MILLISECONDS);
        } finally {
            browser.main.post(browser::close);
        }
        synchronized (browser.results) {
            return new LinkedHashMap<>(browser.results);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void open(Context context) {
        try {
            view = new WebView(context);
            WebSettings settings = view.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setBlockNetworkImage(true);
            settings.setMediaPlaybackRequiresUserGesture(true);
            view.setWebViewClient(new WebViewClient());
            // Never shown, but pages expect to have a size.
            view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, 1080, 2400);
            load();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not create the browser", ex);
            for (Map.Entry<String, String> entry : pages)
                note(entry.getKey(), ex.getClass().getSimpleName());
            close();
        }
    }

    private void load() {
        if (closed) return;
        if (page >= pages.size() || SystemClock.uptimeMillis() >= deadline) {
            close();
            return;
        }
        String parent = pages.get(page).getKey();
        pageStarted = SystemClock.uptimeMillis();
        view.loadUrl("https://www.reddit.com" + path(parent, pages.get(page).getValue()));
        main.postDelayed(this::poll, POLL_MILLIS);
    }

    private static String path(String parent, String post) {
        String path = "/comments/" + post.substring(3) + "/";
        return parent.startsWith("t3_") ? path : path + "comment/" + parent.substring(3) + "/";
    }

    private void poll() {
        if (closed) return;
        String parent = pages.get(page).getKey();
        long age = SystemClock.uptimeMillis() - pageStarted;
        // Reddit adds the subreddit to the address, so only the end of the path is compared.
        String marker = parent.substring(3);
        view.evaluateJavascript(SCRIPT + "(" + JSONObject.quote(parent) + "," + JSONObject.quote(marker) + ","
            + (age > SETTLE_MILLIS) + ")", value -> {
            if (closed) return;
            try {
                if (value != null && !"null".equals(value)) {
                    read(parent, (String) new JSONTokener(value).nextValue());
                    page++;
                    load();
                    return;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Could not read the page", ex);
                note(parent, "failed: " + ex.getMessage());
            }
            if (SystemClock.uptimeMillis() - pageStarted > PAGE_MILLIS) {
                view.evaluateJavascript("document.title", title -> {
                    if (closed) return;
                    note(parent, "timed out on page " + title);
                    page++;
                    load();
                });
            } else {
                main.postDelayed(this::poll, POLL_MILLIS);
            }
        });
    }

    private void read(String parent, String json) throws JSONException {
        JSONObject state = new JSONObject(json);
        if (state.optBoolean("captcha")) {
            note(parent, "Reddit asked for a captcha");
            // Asking again would only make that worse.
            page = pages.size();
            return;
        }
        if (state.optBoolean("loggedIn")) {
            note(parent, "the hidden browser is logged in");
            return;
        }
        JSONArray array = state.getJSONArray("replies");
        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject reply = array.getJSONObject(i);
            replies.add(new Reply(reply.getString("id"), reply.isNull("author") ? null : reply.getString("author"),
                reply.getString("body"), reply.optLong("created")));
        }
        // Nothing on the page at all means it was not the comment page, so it is not remembered as an answer.
        if (state.optInt("loaded") == 0 && replies.isEmpty()) {
            note(parent, "the page had no comments");
            return;
        }
        synchronized (results) {
            results.put(parent, replies);
        }
        note(parent, "page had " + state.optInt("loaded") + " comments, " + replies.size() + " replies"
            + (state.has("error") ? ", " + state.getString("error") : ""));
    }

    private void note(String parent, String outcome) {
        notes.put(parent, outcome);
        Logger.printDebug(() -> parent + ": " + outcome);
    }

    private void close() {
        if (closed) return;
        closed = true;
        if (view != null) {
            view.stopLoading();
            view.destroy();
            view = null;
        }
        finished.countDown();
    }
}
