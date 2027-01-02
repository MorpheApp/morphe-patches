/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.patches.AutoTranslatePatch.targetHeader;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.patches.AutoTranslatePatch.Action;
import app.morphe.extension.reddit.patches.AutoTranslatePatch.Queue;
import app.morphe.extension.reddit.patches.AutoTranslatePatch.Requests;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;

public class AutoTranslatePatchTest {
    private static final String POST = "t3_post";
    private static final String COMMENT = "t1_reply";
    private final Requests requests = new Requests();
    private final List<String> clicks = new ArrayList<>();
    private final Action post = new Action(POST, () -> clicks.add("feed"), true, false);
    private final Action reply = new Action(COMMENT, () -> clicks.add("reply"), false, false);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void enable() {
        Queue.scheduled = false;
        Queue.requests.pending.clear();
        Settings.AUTO_TRANSLATE_POSTS.save(true);
        Settings.AUTO_TRANSLATE_COMMENTS.save(true);
    }

    @After
    public void restore() {
        Settings.AUTO_TRANSLATE_POSTS.save(false);
        Settings.AUTO_TRANSLATE_COMMENTS.save(false);
    }

    @Test
    public void recentlyReboundCommentCanStillRetryAfterMoreCommentsLoad() {
        requests.enqueue(reply, 0);
        requests.dispatch(10);
        var retry = requests.enqueue(reply, 20);
        for (int i = 0; i < Requests.MAX_PENDING; i++) {
            if (i == Requests.MAX_PENDING - 1) requests.enqueue(reply, 50);
            requests.enqueue(new Action("t1_" + i, reply.original, false, false), 50);
        }
        requests.retry(retry);
        assertSame(reply, requests.pending.get(COMMENT));
    }

    @Test
    public void backgroundFeedCannotReplaceAFailedDetailOrCancelItsRetry() {
        Action broken = new Action(POST, () -> { throw new IllegalStateException("Detached"); }, true, false, true);
        requests.enqueue(broken, 0);
        var retry = requests.dispatch(10);
        requests.enqueue(post, 20);
        requests.cancel(POST, false);
        requests.retry(retry);
        assertSame(broken, requests.pending.get(POST));
        requests.cancel(POST, true);
        assertTrue(requests.pending.isEmpty());
    }

    @Test
    public void commentsCannotEvictTheOpenPostOrItsRetry() {
        Action detail = new Action(POST, () -> clicks.add("detail"), true, false, true);
        requests.enqueue(detail, 0);
        requests.dispatch(10);
        var retry = requests.enqueue(detail, 20);
        for (int i = 0; i < Requests.MAX_PENDING; i++) {
            requests.enqueue(new Action("t1_" + i, reply.original, false, false), 50);
        }
        requests.retry(retry);
        assertSame(detail, requests.pending.get(POST));
        assertEquals(Requests.MAX_PENDING, requests.pending.size());
        for (int i = 0; i < Requests.MAX_PENDING; i++) {
            requests.enqueue(new Action("t1_next" + i, reply.original, false, false), 5050);
        }
        requests.dispatch(5100);
        assertEquals(List.of("detail", "detail"), clicks);
    }

    @Test
    public void completedDetailsAndOpeningAnotherPostDiscardDelayedRetries() {
        Action detail = new Action(POST, post.original, true, false, true);
        requests.enqueue(detail, 0);
        requests.dispatch(10);
        var retry = requests.enqueue(detail, 20);
        requests.cancel(POST, true);
        requests.retry(retry);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(detail, 30);
        requests.dispatch(40);
        var old = requests.enqueue(detail, 50);
        requests.enqueue(new Action("t3_next", post.original, true, false, true), 60);
        requests.retry(old);
        assertFalse(requests.pending.containsKey(POST));
    }

    @Test
    public void retriesRequireTheSameFocusedActivity() {
        Activity focused = new Activity() {
            @Override
            public boolean hasWindowFocus() {
                return true;
            }
        };
        Activity background = new Activity();
        assertTrue(Queue.canRetry(focused, focused));
        assertFalse(Queue.canRetry(focused, background));
        assertFalse(Queue.canRetry(background, background));
        assertFalse(Queue.canRetry(null, null));
    }

    @Test
    public void detailHooksKeepTheirPriorityWhenTheFeedUpdates() {
        AutoTranslatePatch.Item item = () -> "hook";
        Action detail = (Action) AutoTranslatePatch.detail(item, State.ClickableTranslate, post.original);
        assertTrue(detail.detail);
        AutoTranslatePatch.post(item, State.ClickableRevert, reply.original);
        assertSame(detail, Queue.requests.pending.get("t3_hook"));
        AutoTranslatePatch.rememberDetailId("t3_detail", reply.original);
        Action credit = (Action) AutoTranslatePatch.creditBar(false, reply.original);
        assertTrue(credit.detail);
        assertSame(credit, Queue.requests.pending.get("t3_detail"));
    }

    @Test
    public void failedClickGetsOneAutomaticRetryUnlessScrolledAway() {
        Action broken = new Action(COMMENT, () -> { throw new IllegalStateException("Detached"); }, false, false);
        requests.enqueue(broken, 0);
        var retry = requests.dispatch(10);
        requests.retry(retry);
        assertSame(broken, requests.pending.get(COMMENT));
        assertSame(null, requests.dispatch(5010));
        requests.enqueue(post, 6000);
        requests.dispatch(6010);
        var stale = requests.enqueue(post, 6020);
        for (int i = 0; i < Requests.MAX_PENDING; i++) {
            requests.enqueue(new Action("t1_" + i, reply.original, false, false), 6030);
        }
        requests.retry(stale);
        assertFalse(requests.pending.containsKey(POST));
    }

    @Test
    public void openingDetailsAfterFeedDispatchBypassesOnlyTheFeedCooldown() {
        Action detail = new Action(POST, () -> clicks.add("detail"), true, false, true);
        requests.enqueue(post, 0);
        requests.dispatch(0);
        requests.enqueue(reply, 100);
        requests.enqueue(detail, 300);
        requests.enqueue(post, 310);
        requests.dispatch(320);
        requests.enqueue(detail, 350);
        requests.dispatch(420);
        assertEquals(List.of("feed", "detail", "reply"), clicks);
        assertTrue(requests.pending.isEmpty());
        requests.manual(POST, true, 500);
        requests.enqueue(detail, 600);
        assertTrue(requests.pending.isEmpty());
    }

    @Test
    public void refreshingAnItemMovesItOutOfTheEvictionSlot() {
        for (int i = 0; i < Requests.MAX_PENDING; i++) {
            requests.enqueue(new Action("t1_" + i, reply.original, false, false), i);
        }
        Action fresh = new Action("t1_0", reply.original, false, false);
        requests.enqueue(fresh, 20);
        requests.enqueue(post, 21);
        assertSame(fresh, requests.pending.get("t1_0"));
        assertFalse(requests.pending.containsKey("t1_1"));
    }

    @Test
    public void retryOnlyOnceWithFreshTranslateButtonAndNeverAfterRevert() {
        requests.enqueue(reply, 0);
        requests.dispatch(10);
        var retry = requests.enqueue(reply, 50);
        assertTrue(retry != null);
        Action fresh = new Action(COMMENT, () -> clicks.add("fresh"), false, false);
        assertSame(null, requests.enqueue(fresh, 60));
        requests.retry(retry);
        assertSame(fresh, requests.pending.get(COMMENT));
        requests.dispatch(5010);
        assertSame(null, requests.enqueue(fresh, 5020));
        assertTrue(requests.pending.isEmpty());
        assertEquals(List.of("reply", "fresh"), clicks);
        requests.enqueue(post, 5100);
        requests.dispatch(5110);
        var stale = requests.enqueue(post, 5200);
        requests.manual(POST, true, 5300);
        requests.retry(stale);
        assertTrue(requests.pending.isEmpty());
    }

    @Test
    public void translationAndNewScreenInvalidateStaleRetries() {
        requests.enqueue(post, 0);
        requests.dispatch(5);
        var retry = requests.enqueue(post, 15);
        requests.cancel(POST, false);
        requests.retry(retry);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(post, 20);
        requests.dispatch(30);
        var old = requests.enqueue(post, 40);
        Action detail = new Action(POST, () -> clicks.add("detail"), true, false, true);
        requests.enqueue(detail, 50);
        requests.retry(old);
        assertSame(detail, requests.pending.get(POST));
    }

    @Test
    public void latestHandlerWinsWhenOpeningPostBeforeDispatch() {
        Action detail = new Action(POST, () -> clicks.add("detail"), true, false);
        requests.enqueue(post, 0);
        requests.enqueue(detail, 5);
        requests.enqueue(reply, 6);
        requests.dispatch(10);
        requests.dispatch(20);
        assertEquals(List.of("detail", "reply"), clicks);
        assertTrue(requests.pending.isEmpty());
    }

    @Test
    public void translatedStateDoesNotMeanShowOriginal() {
        requests.enqueue(post, 0);
        requests.cancel(POST, false);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(post, 20);
        requests.dispatch(30);
        requests.cancel(POST, false);
        requests.enqueue(post, 40);
        requests.dispatch(50);
        assertEquals(List.of("feed", "feed"), clicks);
    }

    @Test
    public void showOriginalSurvivesRecompositionUntilManualTranslate() {
        requests.enqueue(post, 0);
        requests.manual(POST, true, 10);
        assertTrue(requests.pending.isEmpty());
        requests.cancel(POST, false);
        requests.enqueue(post, 100000);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(reply, 100000);
        requests.dispatch(100001);
        requests.manual(POST, false, 100001);
        requests.enqueue(post, 100002);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(post, 100001 + Requests.RETRY_MS);
        requests.dispatch(110000);
        assertEquals(List.of("reply", "feed"), clicks);
    }

    @Test
    public void retryWindowStartsAtDispatchAndDoesNotExtendOnRecomposition() {
        requests.enqueue(reply, 0);
        requests.dispatch(200);
        requests.enqueue(reply, 199 + Requests.RETRY_MS);
        assertTrue(requests.pending.isEmpty());
        requests.enqueue(reply, 200 + Requests.RETRY_MS);
        assertSame(reply, requests.pending.get(COMMENT));
    }

    @Test
    public void settingsAreCheckedAgainAtDispatch() {
        requests.enqueue(post, 0);
        requests.enqueue(reply, 0);
        Settings.AUTO_TRANSLATE_POSTS.save(false);
        requests.dispatch(10);
        requests.dispatch(20);
        assertEquals(List.of("reply"), clicks);
        requests.cancel(COMMENT, false);
        requests.enqueue(reply, 30);
        Settings.AUTO_TRANSLATE_COMMENTS.save(false);
        requests.dispatch(40);
        assertEquals(List.of("reply"), clicks);
    }

    @Test
    public void fastScrollingKeepsTheLatestItems() {
        for (int i = 0; i <= Requests.MAX_PENDING; i++) {
            requests.enqueue(new Action("t1_" + i, reply.original, false, false), 0);
        }
        assertEquals(Requests.MAX_PENDING, requests.pending.size());
        assertFalse(requests.pending.containsKey("t1_0"));
        assertTrue(requests.pending.containsKey("t1_" + Requests.MAX_PENDING));
    }

    @Test
    public void recentManualChoicesSurviveCacheEviction() {
        requests.manual(POST, true, 0);
        for (int i = 1; i < Requests.MAX_ITEMS; i++) requests.manual("t1_" + i, true, 0);
        requests.enqueue(post, 1);
        assertTrue(requests.pending.isEmpty());
        requests.manual(COMMENT, true, 2);
        requests.enqueue(post, 3);
        assertTrue(requests.pending.isEmpty());
    }

    @Test
    public void missingIdKeepsTheNativeButton() {
        for (String id : new String[]{null, ""}) {
            assertSame(post.original, AutoTranslatePatch.post(
                    (AutoTranslatePatch.Item) () -> id, State.ClickableTranslate, post.original));
        }
        assertTrue(Queue.requests.pending.isEmpty());
    }

    @Test
    public void disabledPatchLeavesOriginalCallbacksAlone() {
        restore();
        assertFalse(AutoTranslatePatch.isPatchIncluded());
        assertSame(post.original, AutoTranslatePatch.post((AutoTranslatePatch.Item) () -> POST, State.ClickableTranslate, post.original));
        assertSame(reply.original, AutoTranslatePatch.comment((AutoTranslatePatch.Item) () -> COMMENT, State.ClickableTranslate, reply.original));
    }

    private enum State { ClickableTranslate, ClickableRevert, Translated }

    @Test
    public void indicatorUsesTheCorrectSettingAndRespectsManualRevert() {
        Settings.AUTO_TRANSLATE_COMMENTS.save(false);
        AutoTranslatePatch.Item id = () -> "post";
        var click = AutoTranslatePatch.post(id, State.ClickableTranslate, post.original);
        assertTrue(click instanceof Action);
        assertEquals(POST, ((Action) click).key);
        assertTrue(((Action) click).post);
        assertTrue(Queue.scheduled);
        assertSame(click, Queue.requests.pending.get(POST));
        assertSame(reply.original, AutoTranslatePatch.comment(id, State.ClickableTranslate, reply.original));

        var undo = AutoTranslatePatch.post(id, State.ClickableRevert, click);
        assertTrue(((Action) undo).revert);
        assertTrue(Queue.requests.pending.isEmpty());
        undo.invoke();
        assertEquals(List.of("feed"), clicks);
        assertSame(post.original, AutoTranslatePatch.post(id, State.Translated, undo));
    }

    private static final class CommentClick implements AutoTranslatePatch.Item, kotlin.jvm.functions.Function0<Object> {
        @Override
        public String patch_getTranslationId() {
            return COMMENT;
        }

        @Override
        public Object invoke() {
            return null;
        }
    }

    @Test
    public void creditBarSharesTheFeedHandlerAndManualChoiceWithDetails() {
        var click = post.original;
        AutoTranslatePatch.Item model = () -> "credit";
        assertSame(click, AutoTranslatePatch.creditBar(false, click));
        AutoTranslatePatch.rememberCreditBarId("t3_credit", click);
        assertTrue(Queue.requests.pending.isEmpty());
        var wrapped = AutoTranslatePatch.creditBar(false, click);
        assertTrue(wrapped instanceof Action);
        assertSame(wrapped, AutoTranslatePatch.creditBar(false, wrapped));
        assertSame(wrapped, Queue.requests.pending.get("t3_credit"));
        assertSame(wrapped, AutoTranslatePatch.post(model, State.ClickableTranslate, click));
        var revert = AutoTranslatePatch.creditBar(true, click);
        assertTrue(((Action) revert).revert);
        revert.invoke();
        Queue.scheduled = false;
        AutoTranslatePatch.post(model, State.ClickableTranslate, reply.original);
        assertTrue(Queue.requests.pending.isEmpty());
        assertFalse(Queue.scheduled);
        AutoTranslatePatch.creditBar(false, click).invoke();
        assertEquals(List.of("feed", "feed"), clicks);
    }

    @Test
    public void creditBarUsesTheCurrentPostAndIgnoresMissingOrDisabledIds() {
        var click = post.original;
        Settings.AUTO_TRANSLATE_POSTS.save(false);
        AutoTranslatePatch.rememberCreditBarId("first", click);
        Settings.AUTO_TRANSLATE_POSTS.save(true);
        assertSame(click, AutoTranslatePatch.creditBar(false, click));
        AutoTranslatePatch.rememberCreditBarId("second", click);
        assertEquals("t3_second", ((Action) AutoTranslatePatch.creditBar(true, click)).key);
        AutoTranslatePatch.rememberCreditBarId("third", click);
        assertEquals("t3_third", ((Action) AutoTranslatePatch.creditBar(true, click)).key);
        AutoTranslatePatch.rememberCreditBarId(null, click);
        assertSame(click, AutoTranslatePatch.creditBar(false, click));
        assertTrue(Queue.requests.pending.isEmpty());
    }

    @Test
    public void onlyCreditBarClicksUseTheRememberedId() {
        var click = post.original;
        AutoTranslatePatch.rememberCreditBarId("bar", click);
        assertSame(click, AutoTranslatePatch.comment(null, State.ClickableTranslate, click));
        assertSame(click, AutoTranslatePatch.post(new Object(), State.ClickableTranslate, click));
        assertSame(null, AutoTranslatePatch.post((AutoTranslatePatch.Item) () -> "other", State.ClickableTranslate, null));
        assertTrue(Queue.requests.pending.isEmpty());
    }

    @Test
    public void emptyQueueCanRestartAfterLastDispatch() {
        Queue.scheduled = true;
        Queue.dispatch();
        assertFalse(Queue.scheduled);
        AutoTranslatePatch.post((AutoTranslatePatch.Item) () -> "restart", State.ClickableTranslate, post.original);
        assertTrue(Queue.scheduled);
    }

    @Test
    public void restartingTheSameGroupDoesNotNestClickHandlers() {
        CommentClick click = new CommentClick();
        var wrapped = AutoTranslatePatch.comment(click, State.ClickableTranslate, click);
        assertTrue(wrapped instanceof Action);
        assertFalse(((Action) wrapped).post);
        var next = AutoTranslatePatch.comment(wrapped, State.ClickableRevert, wrapped);
        assertTrue(next instanceof Action);
        assertTrue(((Action) next).revert);
        assertSame(click, ((Action) next).original);
    }

    @Test
    public void aFailingClickCanBeRetriedImmediatelyOnRebind() {
        requests.enqueue(new Action(COMMENT, () -> {
            throw new IllegalStateException("Detached");
        }, false, false), 0);
        requests.dispatch(10);
        requests.enqueue(reply, 11);
        requests.dispatch(12);
        assertEquals(List.of("reply"), clicks);
    }

    @Test
    public void selectedLanguageNeverForcesTranslationOfDisabledItems() {
        Settings.TRANSLATION_LANGUAGE.save("ja");
        try {
            assertEquals("enabled, seo, ja", AutoTranslatePatch.translationHeader("enabled"));
            Settings.AUTO_TRANSLATE_POSTS.save(false);
            assertEquals("enabled", AutoTranslatePatch.translationHeader("enabled"));
            Settings.AUTO_TRANSLATE_COMMENTS.save(false);
            assertEquals("enabled", AutoTranslatePatch.translationHeader("enabled"));
            Settings.AUTO_TRANSLATE_POSTS.save(true);
            assertEquals("enabled, initiated", AutoTranslatePatch.translationHeader("enabled, initiated"));
        } finally {
            Settings.TRANSLATION_LANGUAGE.save("");
        }
    }

    @Test
    public void languageOnlyOverridesEligibleTranslationHeaders() {
        assertEquals("enabled, seo, ja", targetHeader("enabled", "ja"));
        assertEquals("enabled, seo, pt-BR", targetHeader("enabled, initiated", " pt-br "));
        assertEquals("enabled", targetHeader("enabled", ""));
        assertEquals("enabled", targetHeader("enabled", "ja, bad"));
        assertEquals("enabled", targetHeader("enabled", "und"));
        assertEquals("disabled", targetHeader("disabled", "ja"));
        assertEquals("enabled, seo, fr", targetHeader("enabled, seo, fr", "ja"));
    }
}
