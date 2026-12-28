/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.os.SystemClock;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.WebViewProfile;

/**
 * Reads the replies to comments and posts from reddit.com, in an invisible browser that has no login.
 * <p>
 * A reply the server sends to this account without an id can only be found through its parent, and only
 * a real browser gets past the check in front of those pages. If the check asks for a captcha, nothing is read.
 * <p>
 * All fields are used on the main thread only, except the results.
 */
final class BlockedCommentBrowser {
    /**
     * A reply as it is visible without a login. The author is null if there is none.
     *
     * @param created Seconds since 1970.
     */
    record Reply(String id, @Nullable String author, String body, long created) {
    }

    private static final String WEBSITE = "https://www.reddit.com";
    private static final String WEBSITE_DOMAIN = "reddit.com";
    /**
     * The app copies its login to the cookies of the default profile, which all WebViews share, when it opens
     * a page of Reddit. With a profile of its own this browser never has that login, and does not replace it.
     */
    private static final String PROFILE_NAME = "MorpheLoggedOut";
    /**
     * Never shown, but pages expect to have a size.
     */
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 2400;

    /**
     * No other page is opened after this time.
     */
    static final long TOTAL_MILLISECONDS = 20_000;
    private static final long PAGE_MILLISECONDS = 12_000;
    /**
     * How long to wait for late content, before a page is read as it is.
     */
    private static final long SETTLE_MILLISECONDS = 6_000;
    private static final long POLL_MILLISECONDS = 400;

    /**
     * Called with the id of the parent, the text its page address has, and whether to stop waiting for late content.
     */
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
                .filter(function (s) {
                    return !post && s.indexOf('commentId=' + parent) >= 0
                        && new URL(s, location.href).origin === location.origin;
                });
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
                    var body = e.querySelector('[id="' + id + '-post-rtjson-content"], '
                        + '[id="' + id + '-comment-rtjson-content"]');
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

    /**
     * Id of each parent, and the id of its post.
     */
    private final List<Map.Entry<String, String>> parents;
    private final Map<String, List<Reply>> results = new ConcurrentHashMap<>();
    private final CountDownLatch finished = new CountDownLatch(1);
    private final long started = SystemClock.uptimeMillis();
    /**
     * Null before the browser is opened and after it is closed.
     */
    @Nullable
    private WebView view;
    private int page;
    private long pageStarted;

    private BlockedCommentBrowser(Map<String, String> parents) {
        this.parents = new ArrayList<>(parents.entrySet());
    }

    /**
     * Waits until the pages are read. Not for the main thread.
     *
     * @param parents Id of each comment or post to read the replies of, and the id of its post.
     * @return The replies to each parent. Parents whose page could not be read are missing.
     */
    static Map<String, List<Reply>> load(Map<String, String> parents) throws InterruptedException {
        Utils.verifyOffMainThread();

        BlockedCommentBrowser browser = new BlockedCommentBrowser(parents);
        Utils.runOnMainThread(browser::open);
        try {
            if (!browser.finished.await(TOTAL_MILLISECONDS, TimeUnit.MILLISECONDS)) {
                Logger.printInfo(() -> "Hidden browser timed out");
            }
        } finally {
            Utils.runOnMainThread(browser::close);
        }
        return new HashMap<>(browser.results);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void open() {
        try {
            WebView webView = new WebView(Utils.getContext());
            view = webView;

            WebViewProfile profile = WebViewProfile.getOrCreate(PROFILE_NAME);
            if (profile == null || !profile.setProfileOf(webView)) {
                Logger.printInfo(() -> "This WebView cannot open pages without the login of the app");
                close();
                return;
            }

            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setBlockNetworkImage(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            webView.setWebViewClient(new Client());
            webView.layout(0, 0, WIDTH, HEIGHT);
            openPage();
        } catch (Exception ex) {
            // The WebView is missing or broken.
            Logger.printException(() -> "Could not open the hidden browser", ex);
            close();
        }
    }

    private void openPage() {
        WebView webView = view;
        if (webView == null) return;

        if (page >= parents.size() || SystemClock.uptimeMillis() - started >= TOTAL_MILLISECONDS) {
            close();
            return;
        }

        String parent = parents.get(page).getKey();
        String address = WEBSITE + "/comments/" + parents.get(page).getValue().substring(3) + "/";
        if (parent.startsWith("t1_")) {
            address += "comment/" + parent.substring(3) + "/";
        }
        pageStarted = SystemClock.uptimeMillis();
        webView.loadUrl(address);
        Utils.runOnMainThreadDelayed(this::poll, POLL_MILLISECONDS);
    }

    private void openNextPage() {
        page++;
        openPage();
    }

    private void poll() {
        WebView webView = view;
        if (webView == null) return;

        String parent = parents.get(page).getKey();
        final boolean settled = SystemClock.uptimeMillis() - pageStarted > SETTLE_MILLISECONDS;
        // Reddit adds the subreddit and the title to the address, so only the id is looked for in it.
        webView.evaluateJavascript(SCRIPT + "(" + JSONObject.quote(parent) + ","
                + JSONObject.quote(parent.substring(3)) + "," + settled + ")", json -> onPolled(parent, json));
    }

    private void onPolled(String parent, @Nullable String json) {
        if (view == null) return;

        if (json != null && !json.equals("null")) {
            try {
                // The script returns a string, which is encoded again.
                read(parent, new JSONObject((String) new JSONTokener(json).nextValue()));
            } catch (Exception ex) {
                Logger.printException(() -> "Could not read the page of " + parent, ex);
            }
            openNextPage();
        } else if (SystemClock.uptimeMillis() - pageStarted > PAGE_MILLISECONDS) {
            Logger.printInfo(() -> "Timed out reading the page of " + parent);
            openNextPage();
        } else {
            Utils.runOnMainThreadDelayed(this::poll, POLL_MILLISECONDS);
        }
    }

    private void read(String parent, JSONObject state) throws JSONException {
        if (state.optBoolean("captcha")) {
            // The other pages would ask for it too.
            Logger.printInfo(() -> "Reddit asked for a captcha");
            close();
            return;
        }
        if (state.getBoolean("loggedIn")) {
            Logger.printInfo(() -> "The hidden browser has a login");
            return;
        }

        List<Reply> replies = new ArrayList<>();
        JSONArray array = state.getJSONArray("replies");
        for (int i = 0, length = array.length(); i < length; i++) {
            JSONObject reply = array.getJSONObject(i);
            replies.add(new Reply(
                    reply.getString("id"),
                    reply.isNull("author") ? null : reply.getString("author"),
                    reply.getString("body"),
                    reply.optLong("created")
            ));
        }

        String error = state.optString("error");
        final int loaded = state.getInt("loaded");
        Logger.printDebug(() -> parent + " has " + replies.size() + " replies, page has "
                + loaded + " comments, error: " + error);

        // Without any comment it is not the page of the parent, or the page did not load.
        if (replies.isEmpty() && (loaded == 0 || !error.isEmpty())) return;

        results.put(parent, replies);
    }

    private void close() {
        WebView webView = view;
        if (webView != null) {
            view = null;
            webView.stopLoading();
            webView.destroy();
        }
        finished.countDown();
    }

    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
            if (!request.isForMainFrame()) return false;

            // Do not leave the website.
            Uri uri = request.getUrl();
            String host = uri.getHost();
            return !"https".equals(uri.getScheme()) || host == null
                    || !(host.equals(WEBSITE_DOMAIN) || host.endsWith("." + WEBSITE_DOMAIN));
        }

        @Override
        public void onReceivedError(WebView webView, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) return;

            // Such as no network. The other pages would fail too.
            Logger.printInfo(() -> "Hidden browser error: " + error.getDescription());
            close();
        }

        @Override
        public boolean onRenderProcessGone(WebView webView, RenderProcessGoneDetail detail) {
            // Android can stop the renderer of a WebView that is not shown to free memory.
            // It closes the app too if this is not handled.
            Logger.printInfo(() -> "Hidden browser is gone, crashed: " + detail.didCrash());
            close();
            return true;
        }
    }
}
