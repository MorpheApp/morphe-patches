/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.patches.AutoTranslatePatch.Click;
import app.morphe.extension.reddit.patches.AutoTranslatePatch.Queue;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;
import kotlin.jvm.functions.Function0;

public class AutoTranslatePatchTest {
    private enum State { ClickableTranslate, ClickableRevert, None }

    private static final String POST = "t3_post";
    private static final Function0<Object> CLICK = () -> null;

    private final Queue queue = new Queue();

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void enable() {
        Settings.AUTO_TRANSLATE_POSTS.save(true);
    }

    @After
    public void restore() {
        Settings.AUTO_TRANSLATE_POSTS.save(false);
    }

    private static Click feed(String id) {
        return new Click(id, CLICK, true, false, false);
    }

    private static Click detail(String id) {
        return new Click(id, CLICK, true, true, false);
    }

    @Test
    public void failedTranslationIsRetriedOnceAfterTheDelay() {
        queue.add(feed(POST));
        assertEquals(feed(POST), queue.next(0));

        queue.add(feed(POST));
        assertNull(queue.next(Queue.RETRY_MILLISECONDS - 1));
        // Reddit hides the button after a failure, and shows it again later.
        queue.remove(feed(POST), false);
        queue.add(feed(POST));
        assertEquals(feed(POST), queue.next(Queue.RETRY_MILLISECONDS));

        queue.add(feed(POST));
        assertNull(queue.next(Long.MAX_VALUE));

        queue.remove(feed(POST), true);
        queue.add(feed(POST));
        assertEquals(feed(POST), queue.next(Queue.RETRY_MILLISECONDS * 2));
    }

    @Test
    public void openedPostIsFirstAndReplacesTheFeed() {
        queue.add(feed("t1_comment"));
        queue.add(feed(POST));
        queue.add(detail(POST));
        queue.add(feed(POST));
        // The feed below the opened post must not cancel it.
        queue.remove(feed(POST), true);

        assertEquals(detail(POST), queue.next(0));
        assertEquals(feed("t1_comment"), queue.next(0));
        assertNull(queue.next(0));
    }

    @Test
    public void openedPostIsTranslatedAfterTheFeedWas() {
        queue.add(feed(POST));
        queue.next(0);
        queue.add(detail(POST));
        assertEquals(detail(POST), queue.next(1));
    }

    @Test
    public void fastScrollingKeepsTheOpenedPostAndTheNewestButtons() {
        queue.add(detail(POST));
        for (int i = 0; i < Queue.MAX_WAITING; i++) {
            queue.add(feed("t1_" + i));
        }
        assertEquals(detail(POST), queue.next(0));
        assertEquals(feed("t1_1"), queue.next(0));
    }

    @Test
    public void showOriginalIsKeptUntilTheUserTranslatesAgain() {
        queue.add(detail(POST));
        queue.clickedByUser(new Click(POST, CLICK, true, false, true), 0);
        queue.add(feed(POST));
        queue.add(detail(POST));
        assertNull(queue.next(Long.MAX_VALUE));

        queue.clickedByUser(feed(POST), 0);
        queue.remove(feed(POST), true);
        queue.add(feed(POST));
        assertEquals(feed(POST), queue.next(1));
    }

    @Test
    public void handlerIsNotNestedWhenDrawnAgain() {
        AutoTranslatePatch.Item item = () -> "post";
        Click translate = (Click) AutoTranslatePatch.postDetail(item, State.ClickableTranslate, CLICK);
        assertEquals(detail(POST), translate);

        Click revert = (Click) AutoTranslatePatch.post(State.ClickableRevert, translate);
        assertEquals(new Click(POST, CLICK, true, true, true), revert);
        assertSame(CLICK, AutoTranslatePatch.post(State.None, revert));
    }

    @Test
    public void handlerIsOriginalIfTurnedOffOrWithoutId() {
        AutoTranslatePatch.Item item = () -> POST;
        assertSame(CLICK, AutoTranslatePatch.post(State.ClickableTranslate, CLICK));
        assertSame(CLICK, AutoTranslatePatch.creditBarButton(false, CLICK));

        Function0<?> bound = AutoTranslatePatch.feedCreditBarClick(item, CLICK);
        assertEquals(feed(POST), bound);
        Settings.AUTO_TRANSLATE_POSTS.save(false);
        assertSame(CLICK, AutoTranslatePatch.creditBarButton(false, bound));
        assertSame(CLICK, AutoTranslatePatch.feedCreditBarClick(item, CLICK));
        assertSame(CLICK, AutoTranslatePatch.postDetail(item, State.ClickableTranslate, CLICK));
    }

    @Test
    public void languageOnlyReplacesAnEnabledHeader() {
        assertEquals("enabled, seo, ja", AutoTranslatePatch.withLanguage("enabled", "ja"));
        assertEquals("enabled, seo, pt-BR", AutoTranslatePatch.withLanguage("enabled, initiated", "pt-br"));
        assertEquals("enabled", AutoTranslatePatch.withLanguage("enabled", ""));
        assertEquals("enabled", AutoTranslatePatch.withLanguage("enabled", "ja, \n"));
        assertEquals("disabled", AutoTranslatePatch.withLanguage("disabled", "ja"));
        assertEquals("enabled, seo, fr", AutoTranslatePatch.withLanguage("enabled, seo, fr", "ja"));
    }
}
