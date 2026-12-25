/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4764
 * https://github.com/MorpheApp/morphe-patches/pull/5208
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.DaemonThreads;

/**
 * The streaming session of a video made by the official website of a web client:
 * the mobile website for Mobile Web, and the desktop website for Web.
 * <p>
 * A hidden WebView opens the watch page of the video, with the web sign in of the user if there is one,
 * and the player of the website makes its PoToken and its streaming session itself.
 * A SABR request of the page gives them, and the media requests of the page are then held,
 * so the page never downloads the media.
 * <p>
 * The session is taken only with the PoToken of the video, so the server sends the media from the first request.
 * A new page starts BotGuard, which makes the first PoToken in several seconds, and sends a placeholder PoToken
 * until then. The next videos are loaded in the player of the same page, which makes their PoTokens at once,
 * so a page is opened while the app starts, before the first video is played.
 * <p>
 * The page also never reports the playback (watch history, statistics), never loads ads,
 * and never loads images or fonts.
 * <p>
 * The desktop website also rotates the cookies of the web sign in, see {@link #rotateCookiesIfDue()}.
 */
public final class WebsiteSession {

    private static final String JS_INTERFACE = "MorpheWebsite";

    private static final String WATCH_PATH = "/watch?v=";

    /**
     * The page of an age-restricted video shows a warning ("I understand and wish to proceed"),
     * and its player does not start. With these parameters the page is opened as the website opens it
     * after the warning: 'has_verified' for the age check and 'bpctr' for the content check.
     * Other videos are not changed.
     */
    private static final String WATCH_URL_VERIFIED_PARAMETERS = "&has_verified=1&bpctr=9999999999";

    /**
     * Playability statuses of the age and content checks, which the watch page opens past
     * ({@link #WATCH_URL_VERIFIED_PARAMETERS}), or which the account cannot pass.
     */
    private static final Set<String> CHECK_PLAYABILITY_STATUSES = Set.of(
            "LOGIN_REQUIRED", "AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED", "CONTENT_CHECK_REQUIRED");

    /**
     * The desktop website opens its page again with this parameter when the dark theme of the browser
     * is not the theme of the page, which loses the video loading in the page. With it the page is never opened again.
     */
    private static final String DESKTOP_THEME_REFRESH_PARAMETER = "&themeRefresh=1";

    /**
     * The cookie of the cookie consent of YouTube, with all cookies rejected, as the "Reject all" button sets it.
     * Without a consent, the page shows the consent dialog, and its player does not start.
     */
    private static final String CONSENT_REJECTED_COOKIE =
            "SOCS=CAE; Domain=.youtube.com; Path=/; Secure; SameSite=Lax; Max-Age=34128000";

    /**
     * How often the player of the page is checked while a session is made.
     */
    private static final long WATCHDOG_INTERVAL_MILLISECONDS = 1000;

    /**
     * If the player of the page has made no SABR request this long after the video was opened,
     * it is started, as it does not always start by itself in a hidden page.
     */
    private static final long START_PLAYER_DELAY_MILLISECONDS = 3000;

    /**
     * If the player of the page has made no SABR request for this long, without the PoToken yet,
     * it has stopped making them again, so the video is loaded again in the player.
     * The player usually sends the PoToken about 5 seconds after its first requests.
     */
    private static final long STALLED_PLAYER_MILLISECONDS = 7000;

    /**
     * The player of the page, and the video of the page address: the 'v' parameter of a watch page,
     * or the path of a Shorts page.
     */
    private static final String PLAYER_FUNCTIONS =
            "function player(){return document.getElementById('movie_player')||document.querySelector('.html5-video-player');}"
            + "function pageVideoId(){try{var u=new URL(location.href);var v=u.searchParams.get('v');if(v)return v;"
            + "var m=u.pathname.match(/^\\/shorts\\/([\\w-]{11})/);return m?m[1]:'';}catch(e){return '';}}";

    /**
     * Sets the page address to a video, and keeps {@link #DESKTOP_THEME_REFRESH_PARAMETER} in a page
     * of the desktop website. The video id is added with String.format.
     */
    private static final String SET_PAGE_ADDRESS_SCRIPT = "try{history.replaceState(history.state,'','/watch?v=%s'"
            + "+(window.__morpheDesktop?'" + DESKTOP_THEME_REFRESH_PARAMETER + "':''));}catch(e){}";

    /**
     * Loads a video in the player of a page that has already made a session. The player makes the PoToken
     * of the new video at once, while a new page makes it in several seconds, since BotGuard starts again.
     * The held media requests are given up first, so the player does not wait for them.
     * The page address gets the new video, as the requests of the player are checked with it,
     * and keeps {@link #DESKTOP_THEME_REFRESH_PARAMETER} in a page of the desktop website.
     * The video id (twice) is added with String.format.
     */
    private static final String LOAD_IN_PAGE_SCRIPT = "(function(){" + PLAYER_FUNCTIONS + "var p=player();"
            + "if(!window.__morpheRelease||!p||!p.loadVideoById)return 'no player';"
            + "window.__morphePlay=false;window.__morpheRelease();"
            + SET_PAGE_ADDRESS_SCRIPT
            + "p.loadVideoById('%s');return 'ok';})();";

    /**
     * Result of {@link #LOAD_IN_PAGE_SCRIPT} when the video is loaded, as evaluateJavascript gives it.
     */
    private static final String LOAD_IN_PAGE_RESULT_OK = "\"ok\"";

    /**
     * Start of the address of the page about unusual traffic, which Google shows instead of the watch page.
     */
    private static final String UNUSUAL_TRAFFIC_PAGE = "www.google.com/sorry/";

    /**
     * Google can block the page of every video for a while, so the user is told once.
     */
    private static final AtomicBoolean unusualTrafficShown = new AtomicBoolean();

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("[\\w-]{11}");

    /**
     * Starts the player of the page, or reports a video that the player of the page cannot play.
     * The player response may be older than the last player request, so it is not blamed on the ad rule
     * of that request: the hook of the page reports a player response of an ad rule that is not playable.
     * The player of a page of the desktop website can fetch the media before the hook of the page is installed,
     * and a short video then plays with no more requests, so it is loaded again in the player.
     */
    private static final String START_PLAYER_SCRIPT = "(function(){" + PLAYER_FUNCTIONS + "var p=player();"
            + "var r=null;try{r=p&&p.getPlayerResponse&&p.getPlayerResponse();}catch(e){}"
            + "var s=r&&r.playabilityStatus&&r.playabilityStatus.status;"
            + "if(s&&s!=='OK'){" + JS_INTERFACE + ".onUnplayable(String(s),pageVideoId(),'');}"
            + "else if(window.__morpheDesktop&&p&&p.getPlayerState&&p.getPlayerState()===1&&p.loadVideoById){"
            + "p.loadVideoById(pageVideoId());" + JS_INTERFACE + ".onLog('player plays without requests, loading the video again');}"
            + "else if(p&&p.playVideo){p.playVideo();" + JS_INTERFACE + ".onLog('player started');}"
            + "else{" + JS_INTERFACE + ".onLog('no player in the page');}})();";

    /**
     * Loads the video again in the player of the page. The video id is added with String.format.
     */
    private static final String RELOAD_PLAYER_SCRIPT = "(function(){" + PLAYER_FUNCTIONS + "var p=player();"
            + "if(p&&p.loadVideoById){p.loadVideoById('%s');" + JS_INTERFACE + ".onLog('player loaded the video again');}})();";


    /**
     * The website makes a session in about 6 seconds, so a longer wait means it does not make it,
     * for example when the app is in the background and the page is paused.
     * The app waits for the streams of a video for 20 seconds in all,
     * so the next client still has time to fetch them.
     */
    private static final long TIMEOUT_MILLISECONDS = 12 * 1000;

    /**
     * How long the player of a reused visible page is given to make a request after it is started,
     * see {@link Page#checkPlayer()}.
     */
    private static final long REUSED_PAGE_START_GRACE_MILLISECONDS = 2 * WATCHDOG_INTERVAL_MILLISECONDS;

    /**
     * The longest time a reused page whose player makes no request for the video is waited for, see
     * {@link Page#checkPlayer()}. That time is not counted in {@link #TIMEOUT_MILLISECONDS}, since a new page
     * needs all of it to make the session (<a href="https://github.com/MorpheApp/morphe-patches/issues/6523">issue 6523</a>).
     */
    private static final long REUSED_PAGE_MAX_MILLISECONDS = START_PLAYER_DELAY_MILLISECONDS
            + REUSED_PAGE_START_GRACE_MILLISECONDS;

    /**
     * How long the session of a video is waited for.
     */
    private static final long SESSION_WAIT_MILLISECONDS = TIMEOUT_MILLISECONDS + REUSED_PAGE_MAX_MILLISECONDS;

    /**
     * Pages opened for the session of a video. A page that fails, such as when its renderer is gone,
     * or it cannot be loaded, is replaced by a new page, in the time of {@link #TIMEOUT_MILLISECONDS}.
     */
    private static final int MAX_PAGE_ATTEMPTS = 3;

    /**
     * A started fetch is used by the fetch of the streams of its video only for this long.
     */
    private static final long STARTED_FETCH_MAX_AGE_MILLISECONDS = 60 * 1000;

    /**
     * Pages not used for this long are closed, unless the server has attested a stream of the page.
     * The server does not attest most new pages, but once it has attested one, the videos loaded in its player
     * are attested as well, and start at once, so that page is kept until a session of it fails,
     * or its renderer is gone.
     */
    private static final long IDLE_CLOSE_MILLISECONDS = 5 * 60 * 1000;

    /**
     * Videos whose sessions are made at the same time, as the app fetches the streams of more than one video
     * at a time. Each has its own page.
     */
    private static final int MAX_PAGES = 2;

    /**
     * A PoToken made by BotGuard is about 90 bytes or more. The placeholder of a cold start is about 10 bytes:
     * the player sends it while BotGuard has not made the PoToken yet.
     */
    private static final int MIN_PO_TOKEN_LENGTH = 50;

    /**
     * Video opened by the page made while the app starts. A short video that is always available,
     * whose session is not used, and the page never reports the playback.
     */
    private static final String WARM_UP_VIDEO_ID = "jNQXAC9IVRw";

    /**
     * Errors of the page logged for each video.
     */
    private static final int MAX_LOGGED_ERRORS = 5;

    /**
     * Requests of the page that are answered with an empty response.
     * Playback reports (watch history, statistics), logs, ads, images and fonts.
     */
    private static final String[] BLOCKED_URL_PARTS = {
            "/api/stats/",
            "/ptracking",
            "/youtubei/v1/log_event",
            "/youtubei/v1/feedback",
            "/youtubei/v1/player/ad_break",
            "/generate_204",
            "/csi_204",
            "/pagead/",
            "/get_midroll_",
            "play.google.com/log",
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "i.ytimg.com",
            "yt3.ggpht.com",
            "yt3.googleusercontent.com",
            "fonts.gstatic.com",
            "fonts.googleapis.com",
    };

    /**
     * Frame of the accounts site that rotates the cookies of the web sign in. The desktop website adds it,
     * hidden, to each of its pages while it is signed in, unless the browser is of a phone or a tablet,
     * so the mobile website never rotates them. 'yt_pid' is the id of the client of the website.
     */
    private static final String ROTATE_COOKIES_PAGE = "<html><body><iframe style=\"display:none\""
            + " src=\"https://accounts.youtube.com/RotateCookiesPage?origin=" + ClientType.WEB.getWebsiteOrigin()
            + "&yt_pid=" + ClientType.WEB.id + "\"></iframe></body></html>";

    /**
     * Cookies of the web sign in that the frame of {@link #ROTATE_COOKIES_PAGE} renews.
     */
    private static final String[] ROTATED_COOKIES = {"__Secure-1PSIDTS", "__Secure-3PSIDTS"};

    /**
     * The desktop website rotates the cookies with each page it opens, so they are rotated at most this often.
     */
    private static final long ROTATE_COOKIES_INTERVAL_MILLISECONDS = 10 * 60 * 1000;

    /**
     * How long the frame is given to rotate the cookies.
     */
    private static final long ROTATE_COOKIES_TIMEOUT_MILLISECONDS = 15 * 1000;

    /**
     * How often the cookies are checked while they are rotated.
     */
    private static final long ROTATE_COOKIES_CHECK_INTERVAL_MILLISECONDS = 500;

    /**
     * Video of the player response of the page while the player has no response,
     * such as right after a video is loaded in the player of the page.
     */
    private static final String NO_PLAYER_RESPONSE = "none";

    /**
     * Parameters of a player request whose response has no ads,
     * with the same formats as the response of a request without parameters.
     * Otherwise, the server keeps the ads of the video in the streaming session, and its first
     * media response tells the player to wait for most of their length (4 to 24 seconds) before asking again.
     */
    private static final String NO_ADS_PLAYER_PARAMETERS = "eAFgAQ";

    /**
     * Other parameters of a player request whose response has no ads, see {@link #NO_ADS_PLAYER_PARAMETERS}.
     */
    private static final String OTHER_NO_ADS_PLAYER_PARAMETERS = "YAF4AaIGAS4";

    /**
     * Ad rule with the parameters of a player request, which follow it.
     */
    private static final String AD_RULE_PARAMETERS = "params:";

    /**
     * Ad rule of a player request for the playback of a video ad (playbackContext.adPlaybackContext.pyv).
     * The desktop website answers it with an unplayable video.
     */
    private static final String AD_RULE_VIDEO_AD = "pyv";

    /**
     * Ad rule of a player request of a user who has not used the page for a long time
     * (playbackContext.contentPlaybackContext.lactMilliseconds, the time since the last activity).
     */
    private static final String AD_RULE_INACTIVE_USER = "lact";

    /**
     * The ways the player requests of the desktop website ask for no ads (the ad rules), in the order they are tried.
     * Adblockers of the website ask for no ads the same ways. An ad rule only makes the stream start sooner,
     * and the server can honor one and not another, or stop honoring one: it then puts ads in the session,
     * or refuses the stream (the stream is not attested, or the video is unplayable).
     * So the next rule is tried, and the last one that worked is used first, see {@link #adRuleIndexes}.
     * After all were tried the video is loaded without one, which plays the stream as the website does,
     * after the server waits for its ads. The ad rules are then left out until the app is restarted,
     * unless the page also fails without them.
     */
    private static final String[] DESKTOP_AD_RULES = {
            AD_RULE_PARAMETERS + NO_ADS_PLAYER_PARAMETERS,
            AD_RULE_PARAMETERS + OTHER_NO_ADS_PLAYER_PARAMETERS,
            AD_RULE_INACTIVE_USER,
    };

    /**
     * The ad rules of the mobile website, see {@link #DESKTOP_AD_RULES}.
     */
    private static final String[] MOBILE_AD_RULES = {
            AD_RULE_VIDEO_AD,
            AD_RULE_PARAMETERS + NO_ADS_PLAYER_PARAMETERS,
            AD_RULE_PARAMETERS + OTHER_NO_ADS_PLAYER_PARAMETERS,
            AD_RULE_INACTIVE_USER,
    };

    /**
     * How long before {@link #TIMEOUT_MILLISECONDS} a page that has a session with ads can still load the video again
     * with the next ad rule, instead of giving that session. A page that has made a session makes the next one
     * in about a second. A page without a session loads the video again while there is time.
     */
    private static final long AD_RULE_RETRY_MARGIN_MILLISECONDS = 3000;

    /**
     * Requests the page makes once BotGuard has run, after which its player can make the PoTokens:
     * the request of the integrity token of the desktop website, and the request with the BotGuard response
     * of the mobile website. JavaScript regular expression.
     */
    private static final String BOTGUARD_DONE_REQUEST_PATTERN = "\\/api\\/jnn\\/v1\\/GenerateIT|\\/youtubei\\/v1\\/att\\/log";

    /**
     * How long after BotGuard has run the video is loaded again in the player of the page,
     * so the player has made the PoToken.
     */
    private static final long BOTGUARD_DONE_DELAY_MILLISECONDS = 300;

    /**
     * How long after the video was loaded again it is loaded once more, if the player has not sent the PoToken.
     */
    private static final long BOTGUARD_DONE_RETRY_MILLISECONDS = 1500;

    /**
     * State of a page of the desktop website when it makes the request of a session, logged with the stream
     * protection status of the session. It has no identifier of the visitor or of the account.
     */
    private static final String PAGE_STATE_FUNCTION = "function pageState(){var o={};"
            + "try{o.loggedIn=ytcfg.get('LOGGED_IN');o.dataSyncId=!!ytcfg.get('DATASYNC_ID');"
            + "o.clientVersion=ytcfg.get('INNERTUBE_CLIENT_VERSION');"
            + "var j=ytcfg.get('PLAYER_JS_URL')||'';var m=j.match(/\\/player\\/(\\w+)\\//);o.playerJs=m?m[1]:j?'?':'';}catch(e){o.ytcfg=String(e);}"
            + "try{var p=player();o.playerState=p&&p.getPlayerState?p.getPlayerState():'none';"
            + "var r=p&&p.getPlayerResponse&&p.getPlayerResponse();"
            + "o.playability=r&&r.playabilityStatus?r.playabilityStatus.status:'';o.attestation=!!(r&&r.attestation);"
            + "o.sabr=!!(r&&r.streamingData&&r.streamingData.serverAbrStreamingUrl);}catch(e){o.player=String(e);}"
            + "o.visibility=document.visibilityState;o.focus=document.hasFocus();o.window=innerWidth+'x'+innerHeight;"
            + "var c=navigator.userAgent.match(/Chrome\\/(\\d+)/);o.chrome=c?c[1]:'';"
            + "return JSON.stringify(o);}";

    /**
     * Wraps fetch and XMLHttpRequest of the page, and sends its SABR requests to Java.
     * The media requests of the page fail, so the player makes them again, until the session is taken.
     * Then they are held, so the player waits and makes no more requests, until the next video is loaded
     * in the page, which gives them up.
     * <p>
     * The player requests of the page ask for no ads with an ad rule, see {@link #DESKTOP_AD_RULES}.
     * Otherwise, the server puts the ads of the video in the streaming session, and as they are
     * never played, the streams wait for most of their length (4 to 24 seconds) before the server sends any media.
     * The page sends its requests as JSON compressed with gzip, so the request is changed when it is turned
     * into JSON. Premium accounts of the web sign in have no ads, and these requests would not get their Premium
     * formats, so the requests are not changed when the page names a Premium membership, as the website reads it.
     * A request that has its own parameters keeps them. The player requests of the desktop website also confirm
     * the age and content checks, as {@link #WATCH_URL_VERIFIED_PARAMETERS} do for the watch page,
     * so an age-restricted video loaded in the player of the page plays without opening its watch page.
     * The page remembers the ad rule its last player request had.
     * <p>
     * The ads are removed from the player responses of the page, and from the one the watch page has in its HTML:
     * the media requests of the page fail, so an ad would never end and the player would never ask for the video.
     * Without the ad rules nearly every player response has ads. When the page shows an ad anyway,
     * the video is loaded again in the player of the page.
     * <p>
     * A new page sends the placeholder PoToken until BotGuard has run ({@link #BOTGUARD_DONE_REQUEST_PATTERN}),
     * and its media requests fail, so its player waits 4 to 5 seconds before it asks for the video again,
     * even though it can make the PoToken as soon as BotGuard has run. So the video is loaded again
     * in the player then, unless the page has made its session, and once more if the player still has not sent
     * the PoToken.
     * <p>
     * It runs with evaluateJavascript, which the content security policy of the page does not limit.
     * The player loads after the page has started, so it uses the wrapped functions.
     */
    private static final String HOOK_SCRIPT = "(function(){"
            + "if(window.__morpheHook)return;window.__morpheHook=1;window.__morpheHold=false;window.__morpheHeld=[];"
            + "window.__morpheRelease=function(){window.__morpheHold=false;var h=window.__morpheHeld;window.__morpheHeld=[];"
            + "for(var i=0;i<h.length;i++){try{h[i]();}catch(e){}}};"
            + "function b64(u8){var s='';for(var i=0;i<u8.length;i+=32768){s+=String.fromCharCode.apply(null,u8.subarray(i,i+32768));}return btoa(s);}"
            + "function premiumMembership(){try{var o=[window.ytInitialPlayerResponse,window.ytInitialData];"
            + "for(var i=0;i<o.length;i++){var t=o[i]&&o[i].responseContext&&o[i].responseContext.serviceTrackingParams;"
            + "if(!t)continue;for(var j=0;j<t.length;j++){var q=t[j].params||[];"
            + "for(var k=0;k<q.length;k++){if(q[k].key==='premium_membership')return String(q[k].value);}}}}catch(e){}return '';}"
            + "function isPremium(){var m=premiumMembership();return m!==''&&!/^non/i.test(m);}"
            + "var oj=JSON.stringify;JSON.stringify=function(v){var a=Array.prototype.slice.call(arguments);"
            + "try{var pc=v&&v.context&&v.videoId&&v.playbackContext;"
            + "if(pc&&pc.contentPlaybackContext){var rule=isPremium()?'':" + JS_INTERFACE + ".adRule();"
            + "var d=Object.assign({},v);window.__morpheAdRule='';"
            + "if(window.__morpheDesktop){d.contentCheckOk=true;d.racyCheckOk=true;}"
            + "if(rule.indexOf('" + AD_RULE_PARAMETERS + "')===0){if(!v.params){d.params=rule.substring(" + AD_RULE_PARAMETERS.length() + ");window.__morpheAdRule=rule;}}"
            + "else if(rule==='" + AD_RULE_VIDEO_AD + "'){if(!pc.adPlaybackContext){"
            + "d.playbackContext=Object.assign({},pc,{adPlaybackContext:{pyv:true}});window.__morpheAdRule=rule;}}"
            + "else if(rule==='" + AD_RULE_INACTIVE_USER + "'){d.playbackContext=Object.assign({},pc,{contentPlaybackContext:"
            + "Object.assign({},pc.contentPlaybackContext,{lactMilliseconds:String(Date.now())})});window.__morpheAdRule=rule;}"
            + "a[0]=d;}}catch(e){}"
            + "return oj.apply(this,a);};"
            + "function isMedia(url){return typeof url==='string'&&url.indexOf('googlevideo.com/videoplayback')>=0;}"
            + "function isPlayerRequest(url){return typeof url==='string'&&/\\/youtubei\\/v1\\/player(\\?|$)/.test(url);}"
            + "function hasAds(j){return !!(j&&(j.adPlacements||j.playerAds||j.adSlots));}"
            + "function pruneAds(j){if(hasAds(j)){"
            + "delete j.adPlacements;delete j.playerAds;delete j.adSlots;}return j;}"
            // A player response of a request with an ad rule that is not playable, which the server can answer
            // to an ad rule, is reported at once: the player may not ask for the video again.
            + "function checkPlayable(j){var rule=window.__morpheAdRule||'';var s=j&&j.playabilityStatus&&j.playabilityStatus.status;"
            + "if(rule&&s&&s!=='OK'){" + JS_INTERFACE + ".onUnplayable(String(s),pageVideoId(),rule);}}"
            + "function withoutAds(r){return r.clone().json().then(function(j){checkPlayable(j);if(!hasAds(j))return r;pruneAds(j);"
            + "var h=new Headers(r.headers);h.delete('content-length');"
            + "return new Response(JSON.stringify(j),{status:r.status,statusText:r.statusText,headers:h});"
            + "}).catch(function(){return r;});}"
            // The player response the watch page has in its HTML, which the player reads when the page loads.
            + "try{var ipr=pruneAds(window.ytInitialPlayerResponse);Object.defineProperty(window,'ytInitialPlayerResponse',"
            + "{configurable:true,get:function(){return ipr;},set:function(x){ipr=pruneAds(x);}});}catch(e){}"
            + PLAYER_FUNCTIONS
            + "function isBotGuardDoneRequest(url){return typeof url==='string'&&/" + BOTGUARD_DONE_REQUEST_PATTERN + "/.test(url);}"
            + "function loadAfterBotGuard(retries){if(window.__morphePlay||window.__morpheHold)return;"
            + "var p=player(),v=pageVideoId();if(p&&p.loadVideoById&&v){p.loadVideoById(v);"
            + JS_INTERFACE + ".onLog('BotGuard has run, loading the video again');}"
            + "if(retries>0)setTimeout(function(){loadAfterBotGuard(retries-1);}," + BOTGUARD_DONE_RETRY_MILLISECONDS + ");}"
            + "function botGuardDone(){setTimeout(function(){loadAfterBotGuard(1);}," + BOTGUARD_DONE_DELAY_MILLISECONDS + ");}"
            // The status of the request that ends BotGuard is logged: without it the page cannot make the PoToken.
            + "function botGuardResult(url,s,ok){" + JS_INTERFACE + ".onLog('BotGuard request '"
            + "+(String(url).match(/" + BOTGUARD_DONE_REQUEST_PATTERN + "/)||[''])[0]+' status: '+s);if(ok)botGuardDone();}"
            + "function adShowing(){var p=player();return !!(p&&p.classList&&(p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting')));}"
            + "function playerVideoId(){try{var p=player();var d=p&&p.getVideoData&&p.getVideoData();return (d&&d.video_id)||'';}catch(e){return '';}}"
            + "function playerResponse(){var p=player();if(!p||!p.getPlayerResponse)return undefined;"
            + "try{return p.getPlayerResponse()||null;}catch(e){return null;}}"
            + "function responseVideoId(r){return r===undefined?'':((r&&r.videoDetails&&r.videoDetails.videoId)||'"
            + NO_PLAYER_RESPONSE + "');}"
            + "function responseStreamId(r){try{var u=r&&r.streamingData&&r.streamingData.serverAbrStreamingUrl;"
            + "return u?(new URL(u).searchParams.get('id')||''):'';}catch(e){return '';}}"
            + "function visitorData(){try{return ytcfg.get('INNERTUBE_CONTEXT').client.visitorData||'';}catch(e){return '';}}"
            + PAGE_STATE_FUNCTION
            + "function send(url,body){try{var u8=body instanceof Uint8Array?body:new Uint8Array(body instanceof ArrayBuffer?body:body.buffer);"
            + "var r=playerResponse();"
            + JS_INTERFACE + ".onSabrRequest(url,b64(u8),pageVideoId(),playerVideoId(),responseVideoId(r),responseStreamId(r),adShowing(),visitorData(),"
            + "window.__morpheAdRule||'',window.__morpheDesktop?pageState():'');}catch(e){"
            + JS_INTERFACE + ".onLog('send failed: '+e);}}"
            // The media response of the page is given to Java while it streams in, until Java has read its stream
            // status, and its end.
            + "function watch(f){return f.then(function(r){try{if(r.body&&" + JS_INTERFACE + ".watchesResponse()){"
            + "var rd=r.clone().body.getReader(),parts=[],n=0;var step=function(){rd.read().then(function(x){"
            + "if(x.done||!" + JS_INTERFACE + ".watchesResponse()){rd.cancel().catch(function(){});"
            + "if(x.done)" + JS_INTERFACE + ".onPageResponseEnd();return;}"
            + "parts.push(x.value);n+=x.value.length;var all=new Uint8Array(n),o=0;"
            + "for(var i=0;i<parts.length;i++){all.set(parts[i],o);o+=parts[i].length;}"
            + "if(!" + JS_INTERFACE + ".onPageResponse(b64(all))){rd.cancel().catch(function(){});return;}"
            + "step();}).catch(function(){});};step();}}"
            + "catch(e){}return r;});}"
            + "function plays(){if(!" + JS_INTERFACE + ".playsUntilAttested())return false;"
            + "window.__morphePlay=true;try{var p=player();if(p&&p.mute)p.mute();}catch(e){}return true;}"
            + "function refuse(){return window.__morpheHold"
            + "?new Promise(function(res,rej){window.__morpheHeld.push(function(){rej(new TypeError('blocked'));});})"
            + ":Promise.reject(new TypeError('blocked'));}"
            + "var of=window.fetch;window.fetch=function(input,init){"
            + "var url=input instanceof Request?input.url:String(input);"
            + "if(isMedia(url)){"
            + "if(window.__morphePlay&&!window.__morpheHold){return watch(of.apply(this,arguments));}"
            + "if(!window.__morpheHold){"
            + "if(init&&init.body){send(url,init.body);if(plays()){return watch(of.apply(this,arguments));}}"
            // The player of the desktop website sends a request object, whose body can only be read later.
            + "else if(input instanceof Request&&window.__morpheDesktop){var self=this;return input.clone().arrayBuffer()"
            + ".then(function(a){if(a.byteLength){send(url,a);}return plays()?watch(of.call(self,input)):refuse();});}"
            + "else if(input instanceof Request){input.clone().arrayBuffer().then(function(a){if(a.byteLength)send(url,a);});}}"
            + "return refuse();}"
            + "if(isPlayerRequest(url)){return of.apply(this,arguments).then(withoutAds);}"
            + "if(isBotGuardDoneRequest(url)){var t=of.apply(this,arguments);"
            + "t.then(function(r){botGuardResult(url,r.status,r.ok);},function(e){botGuardResult(url,'failed: '+e,false);});return t;}"
            + "return of.apply(this,arguments);};"
            + "var oo=XMLHttpRequest.prototype.open,os=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,url){this.__u=String(url);return oo.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(body){if(isMedia(this.__u)){"
            + "if(window.__morphePlay&&!window.__morpheHold){return os.apply(this,arguments);}"
            + "if(window.__morpheHold){var x=this;window.__morpheHeld.push(function(){x.abort();});}"
            + "else{if(body){send(this.__u,body);if(plays()){return os.apply(this,arguments);}}this.abort();}return;}"
            + "if(isBotGuardDoneRequest(this.__u)){var bu=this.__u;this.addEventListener('load',function(){botGuardResult(bu,this.status,this.status===200);});"
            + "this.addEventListener('error',function(){botGuardResult(bu,'failed',false);});}"
            + "return os.apply(this,arguments);};"
            + JS_INTERFACE + ".onLog('hook installed');"
            + "})();";

    /**
     * JavaScript code of the user, run in each page after {@link #HOOK_SCRIPT}.
     */
    private static final String SCRIPTLETS =
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_WEBSITE_SCRIPTLETS.get().trim();

    private static final String SCRIPTLETS_DONE = "done";

    /**
     * Runs {@link #SCRIPTLETS} once in a page, as the hook script runs more than once. The code is part of the
     * script and not given to eval, which the content security policy of the page can refuse.
     * The script gives {@link #SCRIPTLETS_DONE}, the error the code threw in the page, also when it runs again,
     * or null if the code cannot be parsed.
     */
    private static final String SCRIPTLETS_SCRIPT = "if(!window.__morpheScriptlets){window.__morpheScriptlets=1;try{\n"
            + SCRIPTLETS
            + "\n}catch(e){window.__morpheScriptletError=String(e);}}"
            + "window.__morpheScriptletError||'" + SCRIPTLETS_DONE + "';";

    /**
     * The scriptlets are the same in every page, so their error is shown once.
     */
    private static final AtomicBoolean scriptletsFailureShown = new AtomicBoolean();

    /**
     * Runs before {@link #HOOK_SCRIPT} in the pages of the desktop website. Their player requests ask for no ads
     * in another way, and the request that gives the session is made, see {@link #ATTESTATION_REPORT_PATH}.
     */
    private static final String DESKTOP_PAGE_SCRIPT = "window.__morpheDesktop=true;";

    /**
     * Report of the desktop website with the attestation of a playback. The server keeps the streams of a video
     * only if the playback is attested: without it, the stream protection status is pending, then required,
     * and the server stops the stream. The player of the website makes the attestation one second after
     * the playback has started, so a page of the desktop website plays the video, muted,
     * from the request that gives the session until it sends this report.
     */
    private static final String ATTESTATION_REPORT_PATH = "/api/stats/atr";

    /**
     * The server does not attest the playback of some pages of the desktop website, whatever they send,
     * and the website itself then gets a pending stream protection status, and the stream stops.
     * Another page, with another visitor, is usually attested. So the session of a page of the desktop website
     * is given only when the media responses of the page have an OK stream protection status,
     * and otherwise the page fails, and another page is opened. The page also fails if it gives no status
     * in this time, unless the server waits for the ads of the session, see {@link Bridge#onPageResponseEnd()}.
     * <p>
     * The first media responses of a stream can have the pending status, which turns OK once the player
     * has sent the attestation of the playback ({@link #ATTESTATION_REPORT_PATH}), one second after the playback
     * has started. So after a pending status the page keeps playing, and fails if the status is not OK in this time.
     */
    private static final long PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS = 5000;

    /**
     * How long a page of the desktop website plays the video at most, if it does not send the attestation.
     */
    private static final long ATTESTATION_TIMEOUT_MILLISECONDS = 10 * 1000;

    /**
     * Stops the playback of a page after its attestation. The player of the page waits, and makes no more requests.
     */
    private static final String HOLD_AFTER_ATTESTATION_SCRIPT = "(function(){" + PLAYER_FUNCTIONS
            + "window.__morphePlay=false;window.__morpheHold=true;"
            + "var p=player();if(p&&p.pauseVideo)p.pauseVideo();})();";

    /**
     * The streaming session of the website for a video.
     */
    public static final class Session {
        public final String serverAbrStreamingUrl;
        /**
         * The 'id' parameter of the stream url.
         */
        @Nullable
        final String streamId;
        @Nullable
        final byte[] clientInfo;
        @Nullable
        final byte[] poToken;
        @Nullable
        final byte[] ustreamerConfig;
        /**
         * The visitor of the page, or null if the page has none.
         */
        @Nullable
        final String visitorData;
        /**
         * The page that made the session. A stream is kept for hours, so the page is not kept by the session.
         */
        private final WeakReference<Page> page;
        private final ClientType client;
        /**
         * The ad rule of the player request of the session, or empty, see {@link #DESKTOP_AD_RULES}.
         */
        private final String adRule;

        /**
         * @param page        The page that made the session.
         * @param requestUrl  Url of a SABR request of the website.
         * @param requestBody Body of a SABR request of the website.
         * @param visitorData The visitor of the page, or empty.
         */
        Session(Page page, String requestUrl, byte[] requestBody, String visitorData) throws IOException {
            this.page = new WeakReference<>(page);
            this.client = page.client;
            this.adRule = page.sessionAdRule;
            this.visitorData = visitorData.isEmpty() ? null : visitorData;
            // The number of the request is added by each player to its own requests.
            Uri uri = Uri.parse(requestUrl);
            Uri.Builder builder = uri.buildUpon().clearQuery();
            for (String name : uri.getQueryParameterNames()) {
                if (!"rn".equals(name)) {
                    builder.appendQueryParameter(name, uri.getQueryParameter(name));
                }
            }
            this.serverAbrStreamingUrl = builder.build().toString();
            this.streamId = uri.getQueryParameter("id");
            this.ustreamerConfig = ProtoFields.readBytes(requestBody,
                    SabrRequestBody.REQUEST_USTREAMER_CONFIG_FIELD);
            byte[] streamerContext = ProtoFields.readBytes(requestBody,
                    SabrRequestBody.REQUEST_STREAMER_CONTEXT_FIELD);
            this.clientInfo = streamerContext == null ? null : ProtoFields.readBytes(streamerContext,
                    SabrRequestBody.STREAMER_CONTEXT_CLIENT_INFO_FIELD);
            this.poToken = streamerContext == null ? null : ProtoFields.readBytes(streamerContext,
                    SabrRequestBody.STREAMER_CONTEXT_PO_TOKEN_FIELD);
        }
    }

    /**
     * The page failed, and another page can make the session.
     */
    private static final class PageFailedException extends Exception {
        /**
         * If the page was reused and its player made no request for the video, see {@link Page#checkPlayer()}.
         */
        final boolean reusedPage;

        PageFailedException(String message) {
            this(message, false);
        }

        PageFailedException(String message, boolean reusedPage) {
            super(message);
            this.reusedPage = reusedPage;
        }
    }

    /**
     * The index of the ad rule each web client uses first, 0 if absent, see {@link #DESKTOP_AD_RULES}.
     * The number of ad rules if all failed, and the player requests have none.
     */
    private static final Map<ClientType, Integer> adRuleIndexes = new ConcurrentHashMap<>();

    private record StartedFetch(Future<Session> future, long startTime) {
    }

    private record PageLoad(Page page, CompletableFuture<Session> session) {
    }

    private static final ExecutorService executor = Executors.newFixedThreadPool(MAX_PAGES, DaemonThreads.factory("WebsiteSession"));

    /**
     * Fetches started before the player request of their video, by video.
     */
    private static final Map<String, StartedFetch> startedFetches =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(10));

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final Runnable closeIdlePages = WebsiteSession::closeUnattestedFreePages;

    /**
     * Pages that are open and not used.
     */
    @GuardedBy("freePages")
    private static final ArrayDeque<Page> freePages = new ArrayDeque<>();

    /**
     * Pages made before a reset are closed when they are no longer used.
     */
    private static final AtomicInteger generation = new AtomicInteger();

    /**
     * Page opened while the app starts, until a video is loaded in it, or it is free. Main thread only.
     */
    private static final AtomicReference<Page> warmUpPage = new AtomicReference<>();

    /**
     * Page that rotates the cookies of the web sign in, while it rotates them. Main thread only.
     * Held weakly to prevent leaking the activity context while rotation is in progress.
     */
    @Nullable
    private static WeakReference<WebView> cookieRotationViewRef;

    /**
     * {@link SystemClock#elapsedRealtime()} when the cookies were last rotated. Main thread only.
     */
    private static long lastCookieRotationTime = -ROTATE_COOKIES_INTERVAL_MILLISECONDS;

    /**
     * The number of the last page made, which names the page in the logs.
     */
    private static final AtomicInteger pageCount = new AtomicInteger();

    /**
     * The visitor of the last page of a web client that gave a stream protection status, as a hash that is never
     * logged, so the logs tell if a new page has another visitor.
     */
    private record PageVisitor(int pageNumber, int visitorHash) {
    }

    private static final Map<ClientType, PageVisitor> lastPageVisitors = new ConcurrentHashMap<>();

    /**
     * @return The package and version of the WebView of the device, for the logs.
     */
    private static String getWebViewVersion() {
        try {
            PackageInfo info = WebView.getCurrentWebViewPackage();
            return info == null ? "none" : info.packageName + " " + info.versionName;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not get WebView version", ex);
            return "unknown";
        }
    }

    private WebsiteSession() {
    }

    /**
     * Client hints of Edge on Linux, as the user agent of the desktop website names it
     * (see {@link ClientType#getUserAgent()}). The WebView names itself Android WebView on a phone
     * in navigator.userAgentData and in the Sec-CH-UA headers, whatever its user agent is.
     * They are set through the WebView support library of the WebView, as androidx.webkit does,
     * since the app does not have androidx.webkit under a known name.
     */
    private static void setDesktopUserAgentMetadata(WebSettings settings) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        try {
            String fullVersion = ClientType.getWebViewVersion();
            if (fullVersion.isEmpty()) {
                PackageInfo info = WebView.getCurrentWebViewPackage();
                fullVersion = info == null ? null : info.versionName;
            }
            if (fullVersion == null || !fullVersion.matches("\\d+(\\.\\d+){3}")) {
                Logger.printDebug(() -> "Website session: unknown WebView version, the client hints are not set");
                return;
            }
            String edgeVersion = ClientType.getEdgeVersion();
            if (edgeVersion.isEmpty()) {
                edgeVersion = fullVersion.substring(0, fullVersion.indexOf('.')) + ".0.0.0";
            }
            // Edge has the major version of its Chromium.
            String majorVersion = edgeVersion.substring(0, edgeVersion.indexOf('.'));
            if (!fullVersion.startsWith(majorVersion + '.')) {
                fullVersion = majorVersion + ".0.0.0";
            }
            Map<String, Object> metadata = new HashMap<>();
            // Chromium changes the name and the version of its placeholder brand, and the order of the brands,
            // with each major version.
            final int seed = Integer.parseInt(majorVersion);
            String[] placeholderVersions = {"8", "99", "24"};
            String placeholderVersion = placeholderVersions[seed % placeholderVersions.length];
            String placeholderCharacters = " (:-./);=?_";
            String placeholderBrand = "Not" + placeholderCharacters.charAt(seed % placeholderCharacters.length())
                    + "A" + placeholderCharacters.charAt((seed + 1) % placeholderCharacters.length()) + "Brand";
            int[][] brandOrders = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
            int[] brandOrder = brandOrders[seed % brandOrders.length];
            String[][] brands = new String[3][];
            brands[brandOrder[0]] = new String[]{placeholderBrand, placeholderVersion, placeholderVersion + ".0.0.0"};
            brands[brandOrder[1]] = new String[]{"Chromium", majorVersion, fullVersion};
            brands[brandOrder[2]] = new String[]{"Microsoft Edge", majorVersion, edgeVersion};
            Logger.printDebug(() -> "Website session: brands " + Arrays.deepToString(brands));
            metadata.put("BRAND_VERSION_LIST", brands);
            metadata.put("FULL_VERSION", fullVersion);
            metadata.put("PLATFORM", "Linux");
            metadata.put("PLATFORM_VERSION", "");
            metadata.put("ARCHITECTURE", "x86");
            metadata.put("MODEL", "");
            metadata.put("MOBILE", false);
            metadata.put("BITNESS", 64);
            metadata.put("WOW64", false);
            metadata.put("FORM_FACTORS", new String[]{"Desktop"});

            ClassLoader loader = WebView.getWebViewClassLoader();
            InvocationHandler factory = (InvocationHandler) Class.forName(
                            "org.chromium.support_lib_glue.SupportLibReflectionUtil", false, loader)
                    .getMethod("createWebViewProviderFactory").invoke(null);
            Class<?> factoryInterface = Class.forName(
                    "org.chromium.support_lib_boundary.WebViewProviderFactoryBoundaryInterface", false, loader);
            String[] features = (String[]) factory.invoke(null,
                    factoryInterface.getMethod("getSupportedFeatures"), null);
            if (features == null || !Arrays.asList(features).contains("USER_AGENT_METADATA")) {
                Logger.printDebug(() -> "Website session: the WebView cannot set the client hints");
                return;
            }
            InvocationHandler converter = (InvocationHandler) factory.invoke(null,
                    factoryInterface.getMethod("getWebkitToCompatConverter"), null);
            Class<?> converterInterface = Class.forName(
                    "org.chromium.support_lib_boundary.WebkitToCompatConverterBoundaryInterface", false, loader);
            InvocationHandler compatSettings = (InvocationHandler) converter.invoke(null,
                    converterInterface.getMethod("convertSettings", WebSettings.class), new Object[]{settings});
            Class<?> settingsInterface = Class.forName(
                    "org.chromium.support_lib_boundary.WebSettingsBoundaryInterface", false, loader);
            compatSettings.invoke(null, settingsInterface.getMethod("setUserAgentMetadataFromMap", Map.class),
                    new Object[]{metadata});
        } catch (Throwable ex) {
            Logger.printInfo(() -> "Website session: could not set the client hints", new Exception(ex));
        }
    }

    /**
     * Forgets the sessions and closes the pages, for example after a sign in or a sign-out.
     */
    static void reset() {
        generation.incrementAndGet();
        WebsiteStream.clear();
        startedFetches.clear();
        // The server can honor an ad rule for one account and not for another.
        adRuleIndexes.clear();
        Utils.runOnMainThread(() -> {
            closeFreePages();
            Page page = warmUpPage.getAndSet(null);
            if (page != null) {
                page.close();
            }
            if (cookieRotationViewRef != null) {
                WebView v = cookieRotationViewRef.get();
                if (v != null) {
                    finishCookieRotation(v, false);
                }
                cookieRotationViewRef = null;
            }
        });
    }

    /**
     * Opens a page while the app starts, so BotGuard of the website has started when the first video
     * is played, and the player of the page makes the PoToken of the video at once.
     *
     * @param client The web client of the page.
     */
    public static void warmUp(ClientType client) {
        if (client == ClientType.WEB) {
            rotateCookiesIfDue();
        }
        warmUp(client, 1);
    }

    /**
     * The server does not attest the playback of some pages of the desktop website
     * ({@link #PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS}), so another page is made while the app starts,
     * up to {@link #MAX_PAGE_ATTEMPTS} pages.
     *
     * @param attempt The number of the page made while the app starts.
     */
    private static void warmUp(ClientType client, int attempt) {
        Utils.runOnMainThread(() -> {
            if (warmUpPage.get() != null) {
                return;
            }
            synchronized (freePages) {
                if (!freePages.isEmpty()) {
                    return;
                }
            }
            try {
                Logger.printDebug(() -> "Website session: making a page while the app starts");
                Page page = new Page(generation.get(), client);
                attachToCurrentActivity(page.webView);
                CompletableFuture<Session> future = page.load(WARM_UP_VIDEO_ID,
                        SystemClock.elapsedRealtime() + TIMEOUT_MILLISECONDS);
                page.warmUp = true;
                warmUpPage.set(page);
                future.whenComplete((session, ex) -> Utils.runOnMainThread(() -> {
                    if (!warmUpPage.compareAndSet(page, null)) {
                        // A video was loaded in the page, or the page was closed.
                        return;
                    }
                    page.warmUp = false;
                    page.finishLoad();
                    // A page that is only slow, as on a slow device, has started BotGuard and its player,
                    // so the next video is loaded in it. A new page would start the renderer of the WebView again,
                    // which can take most of the time the session of the video is waited for.
                    final boolean keep = ex == null || ex instanceof TimeoutException;
                    if (ex != null) {
                        Logger.printInfo(() -> "Website session: the page made while the app starts"
                                + " gave no session: " + ex + (keep ? ", the page is kept for the next video" : ""));
                    }
                    addToFreePagesOrClose(page, keep);
                    if (client == ClientType.WEB && ex instanceof PageFailedException
                            && attempt < MAX_PAGE_ATTEMPTS && page.generation == generation.get()) {
                        warmUp(client, attempt + 1);
                    }
                }));
                mainHandler.postDelayed(() -> future.completeExceptionally(
                        new TimeoutException("No session of the page made while the app starts")),
                        TIMEOUT_MILLISECONDS);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Website session: could not make a page while the app starts", ex);
            }
        });
    }

    /**
     * Starts the fetch of the session of a video, so it runs while the player request is made.
     *
     * @param client The web client of the session.
     */
    public static void start(String videoId, ClientType client) {
        synchronized (startedFetches) {
            StartedFetch started = startedFetches.get(videoId);
            if (started != null && !isTooOld(started)) {
                return;
            }
            startedFetches.put(videoId, new StartedFetch(executor.submit(() -> load(videoId, client)),
                    SystemClock.elapsedRealtime()));
        }
    }

    private static boolean isTooOld(StartedFetch started) {
        return SystemClock.elapsedRealtime() - started.startTime > STARTED_FETCH_MAX_AGE_MILLISECONDS;
    }

    /**
     * Waits for the session of a video, and starts its fetch if it was not started.
     * Each fetch of the streams uses a new session, as the website does when the video is opened again.
     * Blocking call, and must be made off the main thread.
     *
     * @param client The web client of the session.
     * @return The session, or null if the website did not give one.
     */
    @Nullable
    public static Session fetch(String videoId, ClientType client) {
        Utils.verifyOffMainThread();
        StartedFetch started;
        synchronized (startedFetches) {
            started = startedFetches.remove(videoId);
            if (started == null || isTooOld(started)) {
                started = new StartedFetch(executor.submit(() -> load(videoId, client)),
                        SystemClock.elapsedRealtime());
            }
        }
        try {
            return started.future.get(SESSION_WAIT_MILLISECONDS, TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not get the website session of " + videoId, ex);
            return null;
        }
    }

    /**
     * The desktop website chooses the formats of a stream for the visitor of the page that made its session,
     * and each new page has its own visitor, so the player request of the video is made with that visitor.
     * Waits for the session of a video that was started, and keeps it for {@link #fetch(String, ClientType)}.
     * Blocking call, and must be made off the main thread.
     *
     * @return The visitor of the page that made the session of the video, or null if there is none.
     */
    @Nullable
    public static String getVisitorData(String videoId) {
        Utils.verifyOffMainThread();
        StartedFetch started = startedFetches.get(videoId);
        if (started == null) {
            return null;
        }
        try {
            Session session = started.future.get(SESSION_WAIT_MILLISECONDS, TimeUnit.MILLISECONDS);
            return session == null ? null : session.visitorData;
        } catch (Exception ex) {
            // The fetch of the streams reports it.
            return null;
        }
    }

    /**
     * Opens the video in a page and waits for a SABR request of its player. Runs on the executor.
     */
    @Nullable
    private static Session load(String videoId, ClientType client) {
        final long start = System.currentTimeMillis();
        // Start of the time of the pages, see TIMEOUT_MILLISECONDS.
        long timeoutStart = start;
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MILLISECONDS;
        for (int attempt = 1; ; attempt++) {
            final long pageDeadline = deadline;
            CompletableFuture<PageLoad> pageLoadFuture = new CompletableFuture<>();
            Utils.runOnMainThread(() -> {
                Page page = null;
                try {
                    page = takePage(client);
                    pageLoadFuture.complete(new PageLoad(page, page.load(videoId, pageDeadline)));
                } catch (Exception ex) {
                    if (page != null) {
                        releasePage(page, false);
                    }
                    pageLoadFuture.completeExceptionally(ex);
                }
            });
            Page page = null;
            boolean pageWorks = false;
            try {
                PageLoad pageLoad = pageLoadFuture.get(Math.max(TIMEOUT_MILLISECONDS
                        - (System.currentTimeMillis() - timeoutStart), 0), TimeUnit.MILLISECONDS);
                page = pageLoad.page;
                final long remaining = TIMEOUT_MILLISECONDS - (System.currentTimeMillis() - timeoutStart);
                Session session = pageLoad.session.get(Math.max(remaining, 0), TimeUnit.MILLISECONDS);
                pageWorks = true;
                final int blocked = page.blockedRequests.getAndSet(0);
                final boolean inPage = page.loadedInPage;
                String adRule = session.adRule;
                final long backoffMs = page.sessionBackoffMs;
                String pageName = page.logName();
                final int pageAttempt = attempt;
                Logger.printDebug(() -> "Website session of " + videoId + " in "
                        + (System.currentTimeMillis() - start) + " ms" + (inPage ? " (loaded in the page)" : "")
                        + ", PoToken bytes: "
                        + (session.poToken == null ? 0 : session.poToken.length)
                        + ", ustreamer config: " + (session.ustreamerConfig != null)
                        + ", client: " + (session.clientInfo != null)
                        + ", ad rule: " + (adRule.isEmpty() ? "none" : adRule)
                        + (backoffMs > 0 ? ", server waits for ads: " + backoffMs + " ms" : "")
                        + ", blocked page requests: " + blocked + ", " + pageName + ", attempt: " + pageAttempt);
                return session;
            } catch (Exception ex) {
                Logger.printInfo(() -> "The website gave no session for " + videoId + " in "
                        + (System.currentTimeMillis() - start) + " ms", ex);
                // A page that showed an ad is not stuck, and its player can load the next video.
                pageWorks = page != null && page.adShown;
                if (ex.getCause() instanceof PageFailedException failed && failed.reusedPage) {
                    // The new page has the time the reused page took, see REUSED_PAGE_MAX_MILLISECONDS.
                    final long newTimeoutStart = Math.min(System.currentTimeMillis(),
                            start + REUSED_PAGE_MAX_MILLISECONDS);
                    deadline += newTimeoutStart - timeoutStart;
                    timeoutStart = newTimeoutStart;
                }
                if (attempt >= MAX_PAGE_ATTEMPTS || !(ex.getCause() instanceof PageFailedException)
                        || System.currentTimeMillis() - timeoutStart >= TIMEOUT_MILLISECONDS) {
                    return null;
                }
            } finally {
                if (page != null) {
                    Page usedPage = page;
                    final boolean keep = pageWorks;
                    // A page that gave no session can be stuck, so it is closed.
                    Utils.runOnMainThread(() -> releasePage(usedPage, keep));
                } else {
                    // The page was not ready in time, and it is closed when it is.
                    pageLoadFuture.thenAccept(pageLoad ->
                            Utils.runOnMainThread(() -> releasePage(pageLoad.page, false)));
                }
            }
            final int nextAttempt = attempt + 1;
            final long timeLeft = TIMEOUT_MILLISECONDS - (System.currentTimeMillis() - timeoutStart);
            Logger.printDebug(() -> "Website session: loading the video again for " + videoId + ", attempt: "
                    + nextAttempt + ", time left: " + timeLeft + " ms");
        }
    }

    private static String[] getAdRules(ClientType client) {
        return client == ClientType.WEB ? DESKTOP_AD_RULES : MOBILE_AD_RULES;
    }

    /**
     * The server honored an ad rule of a web client, which is then used first.
     */
    private static void onAdRuleWorked(ClientType client, String adRule) {
        final int index = Arrays.asList(getAdRules(client)).indexOf(adRule);
        if (index >= 0 && adRuleIndexes.getOrDefault(client, 0) != index) {
            adRuleIndexes.put(client, index);
            Logger.printInfo(() -> "Website session: the ad rule " + adRule + " works, it is used first");
        }
    }

    /**
     * The server did not honor an ad rule of a web client, or refused it, so the next one is used first.
     * If the player requests had no ad rule, the server refused the stream for another reason,
     * so the ad rules are used again if they were left out.
     */
    private static void onAdRuleFailed(ClientType client, String adRule, String reason) {
        String[] adRules = getAdRules(client);
        if (adRule.isEmpty()) {
            if (adRuleIndexes.remove(client, adRules.length)) {
                Logger.printInfo(() -> "Website session: " + reason + " without an ad rule, the ad rules are used again");
            }
            return;
        }
        final int index = Arrays.asList(adRules).indexOf(adRule);
        if (index >= 0 && adRuleIndexes.getOrDefault(client, 0) == index) {
            String next = adRules[(index + 1) % adRules.length];
            adRuleIndexes.put(client, (index + 1) % adRules.length);
            Logger.printInfo(() -> "Website session: " + reason + " with the ad rule " + adRule
                    + ", the ad rule " + next + " is used first");
        }
    }

    /**
     * Called with the first stream protection status of the stream of a session.
     *
     * @param attested If the status is OK.
     */
    static void onSessionStatus(Session session, boolean attested) {
        if (attested) {
            onAdRuleWorked(session.client, session.adRule);
        } else {
            onAdRuleFailed(session.client, session.adRule, "the stream is not attested");
        }
    }

    /**
     * Called when the server attests the stream of a session, so the page that made it is kept,
     * see {@link #IDLE_CLOSE_MILLISECONDS}.
     */
    static void onSessionAttested(Session session) {
        Utils.runOnMainThread(() -> {
            Page page = session.page.get();
            if (page != null && !page.attested) {
                Logger.printDebug(() -> "Website session: the server attests the streams of "
                        + page.logName() + ", the page is kept");
                page.attested = true;
            }
        });
    }

    /**
     * Called when the server waits for the ads of the session of a stream before it sends any media,
     * so it did not honor the ad rule of the session. A page of the mobile website gives its session
     * without a media response, so this is how it finds that out.
     */
    static void onSessionAds(Session session) {
        // Without an ad rule, the server puts ads in nearly every session.
        if (!session.adRule.isEmpty()) {
            onAdRuleFailed(session.client, session.adRule, "the server put ads in the session");
        }
    }

    /**
     * Main thread only.
     */
    private static Page takePage(ClientType client) {
        mainHandler.removeCallbacks(closeIdlePages);
        Page page = null;
        synchronized (freePages) {
            for (Iterator<Page> iterator = freePages.iterator(); iterator.hasNext(); ) {
                Page free = iterator.next();
                // The renderer is shared by all pages, so pages that are not used can be gone as well.
                if (free.rendererGone) {
                    iterator.remove();
                    free.close();
                } else if (page == null || (free.attested && !page.attested)) {
                    // A page whose streams the server attests is used first.
                    page = free;
                }
            }
            if (page != null) {
                freePages.remove(page);
            }
        }
        if (page == null) {
            Page warmUp = warmUpPage.get();
            if (warmUp != null && !warmUp.rendererGone && warmUpPage.compareAndSet(warmUp, null)) {
                // The page made while the app starts, which loads the video in its player
                // even if BotGuard has not made its first PoToken yet.
                page = warmUp;
            }
        }
        if (page == null) {
            Logger.printDebug(() -> "Website session: making a new page");
            page = new Page(generation.get(), client);
        }
        attachToCurrentActivity(page.webView);
        return page;
    }

    /**
     * Main thread only.
     */
    private static void releasePage(Page page, boolean keep) {
        page.finishLoad();
        addToFreePagesOrClose(page, keep);
    }

    /**
     * Main thread only.
     */
    private static void addToFreePagesOrClose(Page page, boolean keep) {
        if (keep && !page.sessionFailed && page.generation == generation.get() && !page.rendererGone) {
            page.madeSession = true;
            synchronized (freePages) {
                freePages.add(page);
            }
        } else {
            page.close();
        }
        mainHandler.removeCallbacks(closeIdlePages);
        mainHandler.postDelayed(closeIdlePages, IDLE_CLOSE_MILLISECONDS);
    }

    /**
     * Called when the stream of a session cannot be played. The page that made the session is not used again,
     * since its sessions can keep failing, for example after the server stopped attesting its playback.
     * Then the next session of the web client is made by a new page, as when the app starts again.
     */
    static void onSessionFailed(Session session) {
        Utils.runOnMainThread(() -> {
            Page page = session.page.get();
            if (page == null || page.sessionFailed) {
                return;
            }
            Logger.printDebug(() -> "Website session: the page of a failed session is not used again");
            page.sessionFailed = true;
            final boolean free;
            synchronized (freePages) {
                free = freePages.remove(page);
            }
            // A page in use is closed when it's released.
            if (free) {
                page.close();
            }
        });
    }

    /**
     * Closes the pages that are not used, except those whose streams the server attests,
     * see {@link #IDLE_CLOSE_MILLISECONDS}. Main thread only.
     */
    private static void closeUnattestedFreePages() {
        synchronized (freePages) {
            for (Iterator<Page> iterator = freePages.iterator(); iterator.hasNext(); ) {
                Page page = iterator.next();
                if (!page.attested || page.rendererGone) {
                    iterator.remove();
                    page.close();
                }
            }
        }
    }

    /**
     * Main thread only.
     */
    private static void closeFreePages() {
        mainHandler.removeCallbacks(closeIdlePages);
        synchronized (freePages) {
            for (Page page; (page = freePages.poll()) != null; ) {
                page.close();
            }
        }
    }

    /**
     * A WebView not in a window does not count towards the priority of its renderer,
     * which then can be frozen. Main thread only.
     */
    private static void attachToCurrentActivity(WebView webView) {
        Activity activity = Utils.getActivity();
        if (!ActivityUtils.isActive(activity)) {
            Logger.printDebug(() -> "Website session: no activity, the page is not in a window");
            return;
        }
        ViewGroup decorView = (ViewGroup) activity.getWindow().getDecorView();
        if (webView.getParent() == decorView) {
            return;
        }
        if (webView.getParent() instanceof ViewGroup parent) {
            parent.removeView(webView);
        }
        decorView.addView(webView, new ViewGroup.LayoutParams(1, 1));
    }

    /**
     * Rotates the cookies of the web sign in as the desktop website does, if they were not rotated recently.
     * Google ends a desktop session whose cookies are not rotated, while the mobile website never rotates them.
     * <p>
     * The frame that the desktop website adds to its pages is added to a page of the desktop website made here,
     * and the frame rotates the cookies in the cookie store of the WebView. It does not wait for the rotation,
     * and the next requests use the rotated cookies.
     * <p>
     * The web sign in is checked on the main thread: off it, the cookies are read only after the main thread
     * has found the profile of the WebView, which can take too long while the app starts,
     * and the cookies were then rotated by the first video, while its page makes the session.
     */
    @SuppressLint("SetJavaScriptEnabled")
    static void rotateCookiesIfDue() {
        Utils.runOnMainThread(() -> {
            final long start = SystemClock.elapsedRealtime();
            WebView activeView = cookieRotationViewRef != null ? cookieRotationViewRef.get() : null;
            if (activeView != null || start - lastCookieRotationTime < ROTATE_COOKIES_INTERVAL_MILLISECONDS
                    || !WebsiteSignIn.of(ClientType.WEB).isSignedIn()) {
                return;
            }
            lastCookieRotationTime = start;
            try {
                WebView webView = new WebView(Utils.getContext());
                WebViewProfiles.setProfile(webView, ClientType.WEB);
                WebSettings settings = webView.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setLoadsImagesAutomatically(false);
                settings.setUserAgentString(ClientType.WEB.getUserAgent());
                setDesktopUserAgentMetadata(settings);
                webView.setVisibility(View.INVISIBLE);
                webView.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                        // All WebViews of the app share the renderer, which Android can stop to free memory.
                        finishCookieRotation(v, false);
                        return true;
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        // Never leave the website, for example to open the app.
                        return !"https".equals(request.getUrl().getScheme());
                    }

                    @Nullable
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                        Uri uri = request.getUrl();
                        if (isCookieRotationUrl(uri)) {
                            // Only the host and the path, since the query can name the account.
                            Logger.printDebug(() -> "Cookie rotation request: " + uri.getHost() + uri.getPath()
                                    + " after " + (SystemClock.elapsedRealtime() - start) + " ms");
                        }
                        return null;
                    }

                    @Override
                    public void onReceivedHttpError(WebView v, WebResourceRequest request,
                                                    WebResourceResponse response) {
                        Uri uri = request.getUrl();
                        if (isCookieRotationUrl(uri)) {
                            Logger.printDebug(() -> "Cookie rotation: HTTP status " + response.getStatusCode()
                                    + " of " + uri.getHost() + uri.getPath());
                        }
                    }

                    @Override
                    public void onReceivedError(WebView v, WebResourceRequest request, WebResourceError error) {
                        Uri uri = request.getUrl();
                        if (isCookieRotationUrl(uri)) {
                            Logger.printDebug(() -> "Cookie rotation: error " + error.getErrorCode()
                                    + " of " + uri.getHost() + uri.getPath());
                        }
                    }
                });
                attachToCurrentActivity(webView);
                cookieRotationViewRef = new WeakReference<>(webView);

                String cookiesBefore = getRotatedCookies();
                Logger.printDebug(() -> "Rotating the cookies of the web sign in, cookies present: "
                        + getRotatedCookieNames());
                webView.loadDataWithBaseURL(ClientType.WEB.getWebsiteOrigin() + "/", ROTATE_COOKIES_PAGE,
                        "text/html", "utf-8", null);
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (cookieRotationViewRef == null || cookieRotationViewRef.get() != webView) {
                            return;
                        }
                        final boolean rotated = !cookiesBefore.equals(getRotatedCookies());
                        if (rotated || SystemClock.elapsedRealtime() - start >= ROTATE_COOKIES_TIMEOUT_MILLISECONDS) {
                            finishCookieRotation(webView, rotated);
                        } else {
                            mainHandler.postDelayed(this, ROTATE_COOKIES_CHECK_INTERVAL_MILLISECONDS);
                        }
                    }
                }, ROTATE_COOKIES_CHECK_INTERVAL_MILLISECONDS);
            } catch (Exception ex) {
                // WebView is missing or broken.
                Logger.printInfo(() -> "Could not rotate the cookies of the web sign in", ex);
            }
        });
    }

    /**
     * @return The values of the cookies that are rotated, which are never logged.
     */
    private static String getRotatedCookies() {
        String cookies = WebsiteSignIn.of(ClientType.WEB).getCookies();
        StringBuilder values = new StringBuilder();
        for (String name : ROTATED_COOKIES) {
            values.append(WebsiteSignIn.getCookieValue(cookies, name)).append(';');
        }
        return values.toString();
    }

    /**
     * @return The names of the cookies that are rotated that the web sign in has, for the logs.
     */
    private static String getRotatedCookieNames() {
        String cookies = WebsiteSignIn.of(ClientType.WEB).getCookies();
        StringBuilder names = new StringBuilder();
        for (String name : ROTATED_COOKIES) {
            if (WebsiteSignIn.getCookieValue(cookies, name) != null) {
                names.append(names.length() == 0 ? "" : ", ").append(name);
            }
        }
        return names.length() == 0 ? "none" : names.toString();
    }

    /**
     * @return If a request of the page that rotates the cookies is logged: the requests of the accounts site.
     */
    private static boolean isCookieRotationUrl(Uri uri) {
        String host = uri.getHost();
        return host != null && host.startsWith("accounts.");
    }

    /**
     * Main thread only.
     */
    private static void finishCookieRotation(WebView webView, boolean rotated) {
        if (cookieRotationViewRef == null || cookieRotationViewRef.get() != webView) {
            return;
        }
        cookieRotationViewRef = null;
        final long elapsed = SystemClock.elapsedRealtime() - lastCookieRotationTime;
        Logger.printDebug(() -> (rotated
                ? "Cookies of the web sign in rotated"
                : "Cookies of the web sign in were not rotated") + " after " + elapsed + " ms,"
                + " cookies present: " + getRotatedCookieNames());
        if (webView.getParent() instanceof ViewGroup parent) {
            parent.removeView(webView);
        }
        webView.destroy();
        CookieManager cookieManager = WebViewProfiles.getCookieManager(ClientType.WEB);
        if (cookieManager != null) {
            cookieManager.flush();
        }
    }

    /**
     * @return The value of a header of a request, whatever the case of its name, or null if it has none.
     */
    @Nullable
    private static String getHeader(@Nullable Map<String, String> headers, String name) {
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (name.equalsIgnoreCase(header.getKey())) {
                    return header.getValue();
                }
            }
        }
        return null;
    }

    private static boolean isBlocked(String url) {
        for (String part : BLOCKED_URL_PARTS) {
            if (url.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A hidden page of the website, which makes the session of one video at a time.
     */
    private static final class Page {
        final int generation;
        final ClientType client;
        final WebView webView;

        /**
         * {@link #HOOK_SCRIPT} as the website of the client of the page needs it.
         */
        final String hookScript;

        /**
         * If the page plays the video of the last session until it sends the attestation of the playback,
         * see {@link #ATTESTATION_REPORT_PATH}.
         */
        volatile boolean playsUntilAttested;

        /**
         * Session of a page of the desktop website, until its first media response gives the stream protection status,
         * see {@link #PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS}.
         */
        @Nullable
        volatile Session unconfirmedSession;

        /**
         * If a media response of the page gave the pending stream protection status for {@link #unconfirmedSession},
         * so the page plays until the server attests its playback, see {@link #PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS}.
         */
        volatile boolean attestationPending;

        /**
         * If the page has sent the attestation of the playback for {@link #unconfirmedSession}, for the logs.
         */
        volatile boolean attestationReportSent;

        /**
         * The ad rule of the player request of the last session of the page, or empty.
         */
        volatile String sessionAdRule = "";

        /**
         * How long the server waits for the ads of the session of a page of the desktop website, as the last
         * media response of the page without the stream protection status gave it, or 0.
         */
        volatile long pageResponseBackoffMs;

        /**
         * The ad rule of the player requests of the page for the pending video, or empty,
         * see {@link #DESKTOP_AD_RULES}.
         */
        volatile String adRule = "";

        /**
         * The index of the first ad rule tried for the pending video, and how many were tried.
         */
        volatile int firstAdRuleIndex;
        volatile int adRulesTried;

        /**
         * {@link SystemClock#elapsedRealtime()} when the session of the pending video is no longer waited for.
         */
        volatile long deadline;

        /**
         * How long the server waits for the ads of the session of the pending video before it sends the media,
         * or 0 if it does not wait.
         */
        volatile long sessionBackoffMs;

        /**
         * Fails the page if it gave no stream protection status in time. Main thread only.
         */
        final Runnable giveUnconfirmedSession = this::onPageStreamStatusTimeout;

        /**
         * Stops the playback of the page after its attestation, or after {@link #ATTESTATION_TIMEOUT_MILLISECONDS}.
         * Main thread only.
         */
        final Runnable holdAfterAttestation = this::stopPlaybackAfterAttestation;
        /**
         * Requests of the page answered with an empty response, since the last session.
         */
        final AtomicInteger blockedRequests = new AtomicInteger();

        @Nullable
        volatile CompletableFuture<Session> pending;
        @Nullable
        volatile String pendingVideoId;

        /**
         * Errors of the page logged for the pending video.
         */
        final AtomicInteger loggedErrors = new AtomicInteger();

        /**
         * If the player of the page has made a SABR request for the pending video.
         */
        volatile boolean sabrRequestSeen;

        /**
         * {@link SystemClock#elapsedRealtime()} when the pending video was opened,
         * and of the last SABR request of its player.
         */
        volatile long openTime;
        volatile long lastRequestTime;

        /**
         * If the renderer of the page is gone, so the page cannot be used again.
         */
        volatile boolean rendererGone;

        /**
         * If the page has made a session, so its player can load the next video. Main thread only.
         */
        boolean madeSession;

        /**
         * If the server has attested a stream of a session of the page, see {@link #IDLE_CLOSE_MILLISECONDS}.
         * Main thread only.
         */
        boolean attested;

        /**
         * If the stream of a session of the page could not be played, so the page is not used again.
         * Main thread only.
         */
        boolean sessionFailed;

        /**
         * If the pending video is loaded in the player of the page, instead of in a new page.
         */
        volatile boolean loadedInPage;

        /**
         * If {@link #checkPlayer()} has started the player for the pending video. Main thread only.
         */
        boolean playerStarted;

        /**
         * If the player of the page has shown an ad for the pending video.
         */
        volatile boolean adShown;

        /**
         * If the page was made while the app starts and opens its video. Main thread only.
         */
        boolean warmUp;

        /**
         * Checks the player of the page while a session is made. Main thread only.
         */
        final Runnable watchdog = this::checkPlayer;

        /**
         * The number of the page and {@link SystemClock#elapsedRealtime()} when it was made, for the logs.
         */
        final int number = pageCount.incrementAndGet();
        final long madeTime = SystemClock.elapsedRealtime();

        /**
         * {@link SystemClock#elapsedRealtime()} when the page made the request of its unconfirmed session,
         * and the state of the page then, for the logs.
         */
        volatile long unconfirmedSessionTime;
        volatile String unconfirmedSessionState = "";

        /**
         * @return The page in the logs: its number, and how long ago it was made.
         */
        String logName() {
            return "page " + number + " (" + (SystemClock.elapsedRealtime() - madeTime) + " ms)";
        }

        /**
         * Main thread only.
         */
        @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
        Page(int generation, ClientType client) {
            this.generation = generation;
            this.client = client;
            hookScript = client == ClientType.WEB ? DESKTOP_PAGE_SCRIPT + HOOK_SCRIPT : HOOK_SCRIPT;
            final boolean rotatingCookies = cookieRotationViewRef != null && cookieRotationViewRef.get() != null;
            final long sinceRotation = SystemClock.elapsedRealtime() - lastCookieRotationTime;
            Logger.printDebug(() -> "Website session: made page " + number + ", client: " + client
                    + ", WebView: " + getWebViewVersion() + ", rotating the cookies: " + rotatingCookies
                    + ", cookies last rotated: " + sinceRotation + " ms ago");
            webView = new WebView(Utils.getContext());
            WebViewProfiles.setProfile(webView, client);
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setLoadsImagesAutomatically(false);
            settings.setUserAgentString(client.getUserAgent());
            if (client == ClientType.WEB) {
                setDesktopUserAgentMetadata(settings);
            }
            webView.addJavascriptInterface(new Bridge(this), JS_INTERFACE);
            //noinspection WrongConstant
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            webView.setVisibility(View.INVISIBLE);
            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onConsoleMessage(ConsoleMessage message) {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                            && loggedErrors.incrementAndGet() <= MAX_LOGGED_ERRORS) {
                        Logger.printDebug(() -> "Website session: page error: " + message.message());
                    }
                    return true;
                }
            });
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageStarted(WebView v, String url, Bitmap favicon) {
                    // Only the host and the path, since the query can name the account.
                    Uri uri = Uri.parse(url);
                    String address = uri.getHost() + uri.getPath();
                    Logger.printDebug(() -> "Website session: " + logName() + ": loading " + address);
                    CompletableFuture<Session> future = pending;
                    if (future != null && address.startsWith(UNUSUAL_TRAFFIC_PAGE)) {
                        // This page has no player, and another page would be blocked as well,
                        // so the next client is used now, instead of after the timeout.
                        future.completeExceptionally(new IllegalStateException("Google blocks the page for unusual traffic"));
                        // The page made while the app starts is not for a video, which can still load in another page.
                        if (!warmUp && unusualTrafficShown.compareAndSet(false, true)) {
                            Utils.showToastLong(str("morphe_spoof_video_streams_website_unusual_traffic"));
                        }
                        return;
                    }
                    v.evaluateJavascript(hookScript, null);
                    runScriptlets(v, false);
                }

                @Override
                public void onPageFinished(WebView v, String url) {
                    Uri uri = Uri.parse(url);
                    Logger.printDebug(() -> "Website session: " + logName() + ": loaded " + uri.getHost() + uri.getPath());
                }

                @Override
                public void onPageCommitVisible(WebView v, String url) {
                    v.evaluateJavascript(hookScript, null);
                    runScriptlets(v, true);
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    // Never leave the website, for example to open the app.
                    return !"https".equals(request.getUrl().getScheme());
                }

                @Override
                public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                    // All WebViews of the app share the renderer, which Android can stop to free memory.
                    // The page is closed, and the next video opens a new one.
                    Logger.printInfo(() -> "Website session: the page renderer is gone, crashed: "
                            + detail.didCrash());
                    rendererGone = true;
                    CompletableFuture<Session> future = pending;
                    if (future != null) {
                        future.completeExceptionally(new PageFailedException("The page renderer is gone"));
                    }
                    return true;
                }

                @Override
                public void onReceivedError(WebView v, WebResourceRequest request, WebResourceError error) {
                    onMainFrameError(request, "error " + error.getErrorCode());
                }

                @Override
                public void onReceivedHttpError(WebView v, WebResourceRequest request,
                                                WebResourceResponse response) {
                    onMainFrameError(request, "HTTP status " + response.getStatusCode());
                }

                /**
                 * The watch page of the pending video cannot be loaded, for example without a network,
                 * so the session fails now, instead of after the timeout.
                 */
                private void onMainFrameError(WebResourceRequest request, String error) {
                    CompletableFuture<Session> future = pending;
                    String videoId = pendingVideoId;
                    // A page that is opened again stops the load of the page before it.
                    if (future == null || videoId == null || !request.isForMainFrame()
                            || !videoId.equals(request.getUrl().getQueryParameter("v"))) {
                        return;
                    }
                    Logger.printInfo(() -> "Website session: the watch page cannot be loaded, " + error);
                    future.completeExceptionally(new PageFailedException("The watch page cannot be loaded"));
                }

                @Nullable
                @Override
                public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                    String url = request.getUrl().toString();
                    if (client == ClientType.WEB && url.contains(ATTESTATION_REPORT_PATH)) {
                        attestationReportSent = true;
                        Logger.printDebug(() -> "Website session: " + logName() + ": attestation report sent,"
                                + " plays until attested: " + playsUntilAttested);
                        if (playsUntilAttested) {
                            Logger.printDebug(() -> "Website session: the playback of the page is attested");
                            mainHandler.post(holdAfterAttestation);
                        }
                        return null;
                    }
                    if (isBlocked(url)) {
                        blockedRequests.incrementAndGet();
                        // The page fetches some of them from its own origin, with credentials, such as the ad id
                        // request that the desktop website makes to find adblockers, and the browser refuses
                        // the wildcard origin for them: the request then fails as if an adblocker blocked it.
                        // So the empty response allows the origin of the request, its credentials, and the method
                        // and headers of its preflight. A request redirected from another origin has the origin
                        // 'null', which is allowed as well.
                        Map<String, String> requestHeaders = request.getRequestHeaders();
                        String origin = getHeader(requestHeaders, "Origin");
                        String method = getHeader(requestHeaders, "Access-Control-Request-Method");
                        String headers = getHeader(requestHeaders, "Access-Control-Request-Headers");
                        Map<String, String> responseHeaders = new HashMap<>();
                        responseHeaders.put("Access-Control-Allow-Origin",
                                origin == null ? client.getWebsiteOrigin() : origin);
                        responseHeaders.put("Access-Control-Allow-Credentials", "true");
                        responseHeaders.put("Access-Control-Allow-Methods",
                                method == null ? request.getMethod() : method);
                        if (headers != null) {
                            responseHeaders.put("Access-Control-Allow-Headers", headers);
                        }
                        responseHeaders.put("Vary", "Origin");
                        return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                                responseHeaders, new ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }
            });
        }

        /**
         * @param showFailure If the script runs in the new page for sure. When the page starts to load,
         *                    the script can still run in the page it replaces, and give no result.
         */
        private void runScriptlets(WebView view, boolean showFailure) {
            if (SCRIPTLETS.isEmpty()) {
                return;
            }
            view.evaluateJavascript(SCRIPTLETS_SCRIPT, result -> {
                // The result is JSON.
                if (!showFailure || ("\"" + SCRIPTLETS_DONE + "\"").equals(result)
                        || !scriptletsFailureShown.compareAndSet(false, true)) {
                    return;
                }
                String error = "null".equals(result) || result.length() < 2
                        ? "the code cannot be parsed"
                        : result.substring(1, result.length() - 1);
                Logger.printInfo(() -> "Website session: scriptlets failed: " + error);
                Utils.showToastLong(str("morphe_spoof_video_streams_website_scriptlets_failed", error));
            });
        }

        /**
         * Starts the player of the page if it has not started by itself,
         * and loads the video again if the player has stopped before it sent the PoToken.
         * <p>
         * The player of a page that has already made a session requests a video loaded in it at once.
         * A page hidden for minutes, as with the screen off, can make no request for it at all,
         * also when its player is started, while a new page still makes the session
         * (<a href="https://github.com/MorpheApp/morphe-patches/issues/6523">issue 6523</a>).
         * A visible page that was idle for a long time can also make no request for it, so its player is started
         * once and given {@link #REUSED_PAGE_START_GRACE_MILLISECONDS}
         * (<a href="https://github.com/MorpheApp/morphe-patches/issues/6698">issue 6698</a>).
         * The page is then given up, so the video opens in a new page, see {@link #REUSED_PAGE_MAX_MILLISECONDS}.
         */
        private void checkPlayer() {
            String videoId = pendingVideoId;
            CompletableFuture<Session> future = pending;
            if (future == null || videoId == null || rendererGone) {
                return;
            }
            final long now = SystemClock.elapsedRealtime();
            if (!sabrRequestSeen) {
                final long waited = now - openTime;
                if (loadedInPage && madeSession && !adShown) {
                    // A hidden page is given up instead of started, and a visible page after it was started.
                    final boolean started = playerStarted;
                    if (started ? waited >= REUSED_PAGE_START_GRACE_MILLISECONDS
                            : (waited >= START_PLAYER_DELAY_MILLISECONDS
                            && webView.getWindowVisibility() != View.VISIBLE)) {
                        Logger.printDebug(() -> "Website session: " + logName() + ": the player of the "
                                + (started ? "started" : "hidden") + " page made no request for the video loaded in it");
                        future.completeExceptionally(new PageFailedException("The player of the "
                                + (started ? "started" : "hidden") + " page made no request", true));
                        return;
                    }
                }
                if (waited >= START_PLAYER_DELAY_MILLISECONDS) {
                    playerStarted = true;
                    openTime = now;
                    webView.evaluateJavascript(START_PLAYER_SCRIPT, null);
                }
            } else if (now - lastRequestTime >= STALLED_PLAYER_MILLISECONDS) {
                lastRequestTime = now;
                webView.evaluateJavascript(String.format(RELOAD_PLAYER_SCRIPT, videoId), null);
            }
            mainHandler.postDelayed(watchdog, WATCHDOG_INTERVAL_MILLISECONDS);
        }

        /**
         * Loads a video in the player of the page if the page has made a session,
         * or opens the watch page of the video. Main thread only.
         *
         * @param deadline {@link SystemClock#elapsedRealtime()} when the session is no longer waited for.
         */
        CompletableFuture<Session> load(String videoId, long deadline) {
            adShown = false;
            playsUntilAttested = false;
            unconfirmedSession = null;
            attestationPending = false;
            pageResponseBackoffMs = 0;
            sessionBackoffMs = 0;
            String[] adRules = getAdRules(client);
            final int index = adRuleIndexes.getOrDefault(client, 0);
            final boolean withoutAdRules = index >= adRules.length;
            firstAdRuleIndex = withoutAdRules ? 0 : index;
            adRulesTried = withoutAdRules ? adRules.length : 0;
            adRule = withoutAdRules ? "" : adRules[index];
            this.deadline = deadline;
            mainHandler.removeCallbacks(holdAfterAttestation);
            mainHandler.removeCallbacks(giveUnconfirmedSession);
            CompletableFuture<Session> future = new CompletableFuture<>();
            pendingVideoId = videoId;
            pending = future;
            blockedRequests.set(0);
            sabrRequestSeen = false;
            loggedErrors.set(0);
            openTime = SystemClock.elapsedRealtime();
            mainHandler.removeCallbacks(watchdog);
            mainHandler.postDelayed(watchdog, WATCHDOG_INTERVAL_MILLISECONDS);

            // The page made while the app starts has the player of its video, or is loading it.
            final boolean hasPlayer = madeSession || warmUp;
            warmUp = false;
            if (!hasPlayer || !VIDEO_ID_PATTERN.matcher(videoId).matches()) {
                openWatchPage(videoId);
                return future;
            }

            loadInPage(videoId, false);
            return future;
        }

        /**
         * Loads the pending video in the player of the page, if it is still pending. Main thread only.
         * If the video is loaded again because the page showed an ad,
         * the watch page is not opened if the player cannot load it, as the watch page would show the ad again.
         *
         * @param adShown If the page showed an ad for the video.
         */
        void loadInPage(String videoId, boolean adShown) {
            CompletableFuture<Session> future = pending;
            if (future == null || !videoId.equals(pendingVideoId) || rendererGone) {
                return;
            }
            loadedInPage = true;
            sabrRequestSeen = false;
            openTime = SystemClock.elapsedRealtime();
            playerStarted = false;
            webView.evaluateJavascript(String.format(LOAD_IN_PAGE_SCRIPT, videoId, videoId), result -> {
                if (!LOAD_IN_PAGE_RESULT_OK.equals(result) && pending == future) {
                    Logger.printDebug(() -> "Website session: the video cannot be loaded in the page: " + result);
                    if (!adShown) {
                        openWatchPage(videoId);
                    }
                }
            });
        }

        /**
         * Opens the watch page of the pending video, if it is still pending. Main thread only.
         */
        void openWatchPage(String videoId) {
            if (pending == null || !videoId.equals(pendingVideoId) || rendererGone) {
                return;
            }
            loadedInPage = false;
            sabrRequestSeen = false;
            openTime = SystemClock.elapsedRealtime();
            playerStarted = false;
            // All cookies of YouTube are always rejected in the cookie consent.
            String origin = client.getWebsiteOrigin();
            CookieManager cookieManager = WebViewProfiles.getCookieManager(client);
            if (cookieManager != null) {
                cookieManager.setCookie(origin, CONSENT_REJECTED_COOKIE);
            }
            webView.loadUrl(origin + WATCH_PATH + Uri.encode(videoId) + WATCH_URL_VERIFIED_PARAMETERS
                    + (client == ClientType.WEB ? DESKTOP_THEME_REFRESH_PARAMETER : ""));
        }

        /**
         * The server did not honor the ad rule of the last player request of the page, or refused it.
         * Loads the pending video again in the player of the page with the next ad rule, or without one
         * after all were tried, if there is still time. The page has made the PoToken of the video,
         * so it makes the next session in about a second.
         *
         * @param hasSession If the page has a session with ads, which is given if the video is not loaded again.
         * @return If the video is loaded again.
         */
        boolean loadWithNextAdRule(String failedAdRule, String reason, boolean hasSession) {
            onAdRuleFailed(client, failedAdRule, reason);
            String videoId = pendingVideoId;
            final long retryDeadline = deadline - (hasSession ? AD_RULE_RETRY_MARGIN_MILLISECONDS : 0);
            if (failedAdRule.isEmpty() || !failedAdRule.equals(adRule) || pending == null || videoId == null
                    || rendererGone || SystemClock.elapsedRealtime() >= retryDeadline) {
                return false;
            }
            String[] adRules = getAdRules(client);
            final int tried = adRulesTried + 1;
            adRulesTried = tried;
            String next = tried < adRules.length ? adRules[(firstAdRuleIndex + tried) % adRules.length] : "";
            if (next.isEmpty()) {
                adRuleIndexes.put(client, adRules.length);
                Logger.printInfo(() -> "Website session: no ad rule works, they are left out until the app is restarted");
            }
            adRule = next;
            unconfirmedSession = null;
            attestationPending = false;
            playsUntilAttested = false;
            mainHandler.removeCallbacks(giveUnconfirmedSession);
            Logger.printDebug(() -> "Website session: " + reason + " with the ad rule " + failedAdRule
                    + ", loading the video again with the ad rule: " + (next.isEmpty() ? "none" : next));
            CompletableFuture<Session> future = pending;
            mainHandler.post(() -> {
                // The page may have been given another video meanwhile.
                if (pending == future && !future.isDone()) {
                    loadInPage(videoId, false);
                }
            });
            return true;
        }

        /**
         * Main thread only.
         */
        void finishLoad() {
            mainHandler.removeCallbacks(watchdog);
            mainHandler.removeCallbacks(giveUnconfirmedSession);
            unconfirmedSession = null;
            attestationPending = false;
            pending = null;
            pendingVideoId = null;
            if (rendererGone) {
                return;
            }
            if (playsUntilAttested) {
                // The player of the page plays the video only after the server has waited for the ads.
                mainHandler.postDelayed(holdAfterAttestation, ATTESTATION_TIMEOUT_MILLISECONDS + sessionBackoffMs);
                return;
            }
            // The player of the page waits, and makes no more requests.
            webView.evaluateJavascript("window.__morpheHold=true;", null);
        }

        /**
         * Main thread only.
         */
        private void onPageStreamStatusTimeout() {
            Session session = unconfirmedSession;
            CompletableFuture<Session> future = pending;
            final boolean wasPending = attestationPending;
            unconfirmedSession = null;
            attestationPending = false;
            if (session != null && future != null) {
                playsUntilAttested = false;
                if (wasPending) {
                    Logger.printDebug(() -> "Website session: " + logName()
                            + ": the server did not attest the playback of the page in time, attestation report sent: "
                            + attestationReportSent);
                    future.completeExceptionally(new PageFailedException("The playback of the page is not attested"));
                    return;
                }
                Logger.printDebug(() -> "Website session: the page gave no stream protection status");
                future.completeExceptionally(new PageFailedException("The page gave no stream protection status"));
            }
        }

        /**
         * Main thread only.
         */
        private void stopPlaybackAfterAttestation() {
            mainHandler.removeCallbacks(holdAfterAttestation);
            if (!playsUntilAttested) {
                return;
            }
            playsUntilAttested = false;
            if (!rendererGone && pending == null) {
                webView.evaluateJavascript(HOLD_AFTER_ATTESTATION_SCRIPT, null);
            }
        }

        /**
         * Main thread only.
         */
        void close() {
            Logger.printDebug(() -> "Website session: closing " + logName());
            mainHandler.removeCallbacks(watchdog);
            mainHandler.removeCallbacks(holdAfterAttestation);
            mainHandler.removeCallbacks(giveUnconfirmedSession);
            if (webView.getParent() instanceof ViewGroup parent) {
                parent.removeView(webView);
            }
            webView.destroy();
        }
    }

    @SuppressWarnings("unused")
    private record Bridge(Page page) {

        /**
             * @param pageVideoId      Video of the page address, or empty.
             * @param playerVideoId    Video of the player of the page, or empty.
             * @param responseVideoId  Video of the player response of the page, {@link #NO_PLAYER_RESPONSE}
             *                         if the player has no response yet, or empty if the player cannot give it.
             * @param responseStreamId The 'id' parameter of the stream url of the player response of the page,
             *                         or empty.
             * @param adShowing        If the player of the page shows an ad.
             * @param visitorData      The visitor of the page, or empty.
             * @param adRule           The ad rule of the last player request of the page, or empty.
             * @param pageState        The state of a page of the desktop website for the logs, or empty,
             *                         see {@link #PAGE_STATE_FUNCTION}.
             */
            @JavascriptInterface
            public void onSabrRequest(String url, String bodyBase64, String pageVideoId, String playerVideoId,
                                      String responseVideoId, String responseStreamId, boolean adShowing,
                                      String visitorData, String adRule, String pageState) {
                CompletableFuture<Session> future = page.pending;
                String videoId = page.pendingVideoId;
                if (future == null || future.isDone() || videoId == null) {
                    return;
                }
                page.sabrRequestSeen = true;
                page.lastRequestTime = SystemClock.elapsedRealtime();
                try {
                    if (adShowing) {
                        if (!page.adShown) {
                            page.adShown = true;
                            // The media requests of the page fail, so the ad never ends.
                            // The player of the page loads the video again, without the ads in its player response.
                            Logger.printDebug(() -> "Website session: the page shows an ad, loading the video again");
                            mainHandler.post(() -> page.loadInPage(videoId, true));
                        }
                        return;
                    }
                    // The page made while the app starts can still be starting when the video is loaded in its player,
                    // and the website then sets the page address back to the video the page opened.
                    // The address is set to the video again, as the player is started again with it.
                    final boolean addressChanged = !pageVideoId.isEmpty() && !pageVideoId.equals(videoId)
                            && page.loadedInPage && playerVideoId.equals(videoId) && responseVideoId.equals(videoId);
                    if (addressChanged) {
                        Logger.printDebug(() -> "Website session: the website changed the page address to: "
                                + pageVideoId + ", setting it again to: " + videoId);
                        mainHandler.post(() -> page.webView.evaluateJavascript(
                                String.format(SET_PAGE_ADDRESS_SCRIPT, videoId), null));
                    }
                    if ((!pageVideoId.isEmpty() && !pageVideoId.equals(videoId) && !addressChanged)
                            || (!playerVideoId.isEmpty() && !playerVideoId.equals(videoId))
                            || (!responseVideoId.isEmpty() && !responseVideoId.equals(videoId))) {
                        Logger.printDebug(() -> "Website session: ignoring a request of another video, page: "
                                + pageVideoId + " player: " + playerVideoId + " response: " + responseVideoId
                                + " wanted: " + videoId);
                        return;
                    }
                    // A request of the video loaded before in the page, which the player makes again when its held
                    // requests are given up, has the page address and the player of the new video already,
                    // but the stream of the earlier video. The server then sends the media of the earlier video.
                    String requestStreamId = Uri.parse(url).getQueryParameter("id");
                    if (!responseStreamId.isEmpty() && !responseStreamId.equals(requestStreamId)) {
                        Logger.printDebug(() -> "Website session: ignoring a request of an earlier stream, request: "
                                + requestStreamId + " response: " + responseStreamId + " video: " + videoId);
                        return;
                    }
                    page.sessionAdRule = adRule;
                    Session session = new Session(page, url, Base64.decode(bodyBase64, Base64.DEFAULT), visitorData);
                    final int poTokenLength = session.poToken == null ? 0 : session.poToken.length;
                    if (poTokenLength < MIN_PO_TOKEN_LENGTH) {
                        // No PoToken, or the placeholder that a new page sends until BotGuard makes the PoToken.
                        // The player sends the PoToken with the next requests,
                        // which it makes again since the media requests fail.
                        Logger.printDebug(() -> "Website session: " + page.logName()
                                + ": waiting for the PoToken, request PoToken bytes: " + poTokenLength);
                        return;
                    }
                    if (page.client == ClientType.WEB) {
                        if (page.attestationPending && page.unconfirmedSession != null) {
                            // The page plays until the server attests its playback, and its requests are of the
                            // same stream: the session is the one of the request that got the pending status.
                            return;
                        }
                        // The request is made, and the session is given with the first media response of the page.
                        page.attestationPending = false;
                        page.attestationReportSent = false;
                        page.unconfirmedSession = session;
                        page.unconfirmedSessionTime = SystemClock.elapsedRealtime();
                        page.unconfirmedSessionState = pageState;
                        page.pageResponseBackoffMs = 0;
                        page.playsUntilAttested = true;
                        mainHandler.postDelayed(page.giveUnconfirmedSession, PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS);
                        return;
                    }
                    future.complete(session);
                } catch (Exception ex) {
                    future.completeExceptionally(ex);
                }
            }

            /**
             * The player of the page cannot play the video, for example an age-restricted video
             * of an account whose age is not verified, so the website gives no session for it.
             * The session fails now, instead of after the timeout, and the next client is used.
             *
             * @param status      Playability status of the player of the page.
             * @param pageVideoId Video of the page address, or empty.
             * @param adRule      The ad rule of the last player request of the page, or empty.
             */
            @JavascriptInterface
            public void onUnplayable(String status, String pageVideoId, String adRule) {
                CompletableFuture<Session> future = page.pending;
                if (future == null || future.isDone() || !pageVideoId.equals(page.pendingVideoId)) {
                    return;
                }
                // The desktop website answers a player request that asks for no ads in another way
                // with an unplayable video, and the server can answer the ad rules the same way.
                // The age and content checks are not caused by them.
                if (!CHECK_PLAYABILITY_STATUSES.contains(status) && page.loadWithNextAdRule(adRule,
                        "the player of the page cannot play the video, status: " + status, false)) {
                    return;
                }
                if (page.loadedInPage) {
                    // The watch page opens the video with the parameters of the age and content checks,
                    // which the player of the page does not have.
                    Logger.printDebug(() -> "Website session: the player of the page cannot play the video, status: "
                            + status + ", opening its watch page");
                    page.loadedInPage = false;
                    mainHandler.post(() -> page.openWatchPage(pageVideoId));
                    return;
                }
                Logger.printDebug(() -> "Website session: the page cannot play the video, status: " + status);
                future.completeExceptionally(new IllegalStateException("The page cannot play the video: " + status));
            }

            /**
             * @return If the page plays the video of its session until the playback is attested,
             *         so its media requests are made.
             */
            @JavascriptInterface
            public boolean playsUntilAttested() {
                return page.playsUntilAttested;
            }

            /**
             * @return The ad rule of the player requests of the page, or empty, see {@link #DESKTOP_AD_RULES}.
             */
            @JavascriptInterface
            public String adRule() {
                return page.adRule;
            }

            /**
             * @return If the media responses of the page are given to {@link #onPageResponse(String)}.
             */
            @JavascriptInterface
            public boolean watchesResponse() {
                return page.unconfirmedSession != null;
            }

            /**
             * A media response of the page of the desktop website, which gives the session of the page
             * if the server attests its playback, see {@link #PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS}.
             *
             * @return If more of the response is wanted: the response has no stream protection status yet.
             *         Once it has one, the page stops reading it, and the next media responses give the next status.
             */
            @JavascriptInterface
            public boolean onPageResponse(String bodyBase64) {
                Session session = page.unconfirmedSession;
                CompletableFuture<Session> future = page.pending;
                if (session == null || future == null || future.isDone()) {
                    return false;
                }
                long[] backoffMs = {0};
                final int status = new SabrResponseReader((partType, part) -> {
                    try {
                        backoffMs[0] = ProtoFields.readVarint(
                                part, SabrReadaheadLimit.POLICY_BACKOFF_TIME_MS_FIELD, backoffMs[0]);
                    } catch (IOException ex) {
                        Logger.printInfo(() -> "Could not read the next request policy of the page", ex);
                    }
                }, SabrReadaheadLimit.PART_NEXT_REQUEST_POLICY).read(
                        ByteBuffer.wrap(Base64.decode(bodyBase64, Base64.DEFAULT)));
                if (status < 0) {
                    // The status is in a later response, or after the server has waited for the ads of the session.
                    page.pageResponseBackoffMs = backoffMs[0];
                    return true;
                }
                final boolean wasPending = page.attestationPending;
                if (status == WebsiteStream.STATUS_ATTESTATION_PENDING) {
                    if (wasPending) {
                        return false;
                    }
                    // The status turns OK once the player has sent the attestation of the playback,
                    // so the page keeps playing, and its next media responses are watched.
                    logPageState(session, status);
                    Logger.printDebug(() -> "Website session: " + page.logName()
                            + ": the attestation of the playback is pending, the page plays until it is attested");
                    page.attestationPending = true;
                    mainHandler.removeCallbacks(page.giveUnconfirmedSession);
                    mainHandler.postDelayed(page.giveUnconfirmedSession, PAGE_STREAM_STATUS_TIMEOUT_MILLISECONDS);
                    return false;
                }
                page.unconfirmedSession = null;
                page.attestationPending = false;
                mainHandler.removeCallbacks(page.giveUnconfirmedSession);
                if (wasPending) {
                    final long attestedMs = SystemClock.elapsedRealtime() - page.unconfirmedSessionTime;
                    Logger.printDebug(() -> "Website session: " + page.logName()
                            + ": stream protection status: " + status + " after the pending status, "
                            + attestedMs + " ms after the request of the session");
                } else {
                    logPageState(session, status);
                }
                if (status == WebsiteStream.STATUS_OK) {
                    future.complete(session);
                    return false;
                }
                Logger.printDebug(() -> "Website session: " + page.logName()
                        + ": the server does not attest the playback of the page,"
                        + " stream protection status: " + status + ", PoToken bytes: "
                        + (session.poToken == null ? 0 : session.poToken.length)
                        + ", ad rule: " + session.adRule);
                // The server does not attest a page whatever its ad rule is, with each of them and without one,
                // so the video is not loaded again in the page with the next one: another page makes the session.
                page.playsUntilAttested = false;
                future.completeExceptionally(new PageFailedException("The playback of the page is not attested"));
                return false;
            }

            /**
             * The end of a media response of the page of the desktop website that gave no stream protection status.
             * If the server put ads in the session, as when it does not honor the ad rules, it gives the status
             * only after it has waited for the ads (the backoff of the response), which can be longer than
             * the session is waited for. The session is then given now: the player of the app waits as well,
             * and its stream checks the status, see {@link WebsiteStream}. The stream starts later,
             * but with this client.
             */
            @JavascriptInterface
            public void onPageResponseEnd() {
                Session session = page.unconfirmedSession;
                CompletableFuture<Session> future = page.pending;
                final long backoffMs = page.pageResponseBackoffMs;
                // A pending status was given, so the server did not wait for ads.
                if (session == null || future == null || future.isDone() || backoffMs <= 0
                        || page.attestationPending) {
                    return;
                }
                // Without an ad rule, the server puts ads in nearly every session.
                if (!session.adRule.isEmpty()
                        && page.loadWithNextAdRule(session.adRule, "the server put ads in the session", true)) {
                    return;
                }
                page.unconfirmedSession = null;
                mainHandler.removeCallbacks(page.giveUnconfirmedSession);
                page.sessionBackoffMs = backoffMs;
                Logger.printDebug(() -> "Website session: the server waits " + backoffMs
                        + " ms for the ads of the session, ad rule: " + session.adRule);
                future.complete(session);
            }

            /**
             * Logs the stream protection status of the page, with the state of the page and if its visitor
             * is the one of the last page, as the server attests some pages and not others.
             */
            private void logPageState(Session session, int status) {
                final long statusMs = SystemClock.elapsedRealtime() - page.unconfirmedSessionTime;
                final int visitorHash = session.visitorData == null ? 0 : session.visitorData.hashCode();
                PageVisitor last = lastPageVisitors.put(page.client, new PageVisitor(page.number, visitorHash));
                String visitor = (session.visitorData == null ? "none" : "present")
                        + (last == null || last.pageNumber == page.number ? ""
                        : ", same as page " + last.pageNumber + ": " + (last.visitorHash == visitorHash));
                String state = page.unconfirmedSessionState;
                Logger.printDebug(() -> "Website session: " + page.logName()
                        + ": stream protection status: " + status + " after " + statusMs + " ms"
                        + ", loaded in the page: " + page.loadedInPage + ", visitor: " + visitor
                        + ", page state: " + state);
            }

            @JavascriptInterface
            public void onLog(String message) {
                Logger.printDebug(() -> "Website session: " + page.logName() + ": " + message);
            }
        }
}
