/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.reddit.patches.BlockedCommentBrowser.Reply;

public class ShowBlockedCommentsPatchTest {

    private static Reply reply(String id, long created) {
        return new Reply(id, "author_" + id, "text", created);
    }

    private static Map<Long, String> match(List<Long> created, Set<String> visible, Reply... replies) {
        Map<Long, String> ids = new HashMap<>();
        ShowBlockedCommentsPatch.match(created, List.of(replies), visible)
                .forEach((time, reply) -> ids.put(time, reply.id()));
        return ids;
    }

    @Test
    public void repliesAreMatchedByCreationTime() {
        assertEquals(Map.of(100L, "t1_a", 200L, "t1_b"),
                match(List.of(200L, 100L), Set.of(), reply("t1_a", 100), reply("t1_b", 200), reply("t1_c", 300)));
        assertEquals(Map.of(), match(List.of(100L), Set.of(), reply("t1_a", 102)));
    }

    @Test
    public void sameSecondIsPreferredToANearSecond() {
        assertEquals(Map.of(100L, "t1_b"),
                match(List.of(100L), Set.of(), reply("t1_a", 99), reply("t1_b", 100)));
        // The reply of the deleted comment at 100 is not on the page.
        assertEquals(Map.of(101L, "t1_b"),
                match(List.of(100L, 101L), Set.of(), reply("t1_b", 101)));
        assertEquals(Map.of(100L, "t1_a"), match(List.of(100L), Set.of(), reply("t1_a", 101)));
    }

    @Test
    public void ambiguousRepliesAreNotMatched() {
        assertEquals(Map.of(), match(List.of(100L), Set.of(), reply("t1_a", 100), reply("t1_b", 100)));
        assertEquals(Map.of(), match(List.of(100L), Set.of(), reply("t1_a", 99), reply("t1_b", 101)));
        assertEquals(Map.of(), match(List.of(100L, 100L), Set.of(), reply("t1_a", 100)));
    }

    @Test
    public void visibleAndDeletedRepliesAreNotMatched() {
        assertEquals(Map.of(100L, "t1_b"),
                match(List.of(100L), Set.of("t1_a"), reply("t1_a", 100), reply("t1_b", 100)));
        assertEquals(Map.of(), match(List.of(100L), Set.of(),
                new Reply("t1_a", null, "text", 100),
                new Reply("t1_b", "[deleted]", "text", 100),
                new Reply("t1_c", "author", "[removed]", 100)));
    }

    @Test
    public void embedPageHasAuthorAndText() {
        String page = """
                <a data-testid="user-name" href="/user/some_user"> some_user </a>
                <div class="md" id="t1_abc-post-rtjson-content">
                    <div><p>One &amp;lt; two &#39;quoted&#x27;</p><ul><li>Item</li></ul></div>
                    <p>Last</p>
                </div>
                <div>Other</div>
                """;
        assertEquals(new BlockedCommentEmbed("some_user", "One &lt; two 'quoted'\n• Item\nLast"),
                BlockedCommentEmbed.parse(page, "t1_abc"));
        assertNull(BlockedCommentEmbed.parse(page, "t1_ab"));
        assertNull(BlockedCommentEmbed.parse("<div>Not supported comment</div>", "t1_abc"));
    }
}
